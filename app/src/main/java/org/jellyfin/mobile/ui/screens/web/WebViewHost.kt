package org.jellyfin.mobile.ui.screens.web

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.getSystemService
import androidx.core.view.doOnNextLayout
import androidx.webkit.WebViewAssetLoader.AssetsPathHandler
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.launch
import org.jellyfin.mobile.BuildConfig
import org.jellyfin.mobile.MainViewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.UserState
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.bridge.ExternalPlayer
import org.jellyfin.mobile.bridge.MediaSegments
import org.jellyfin.mobile.bridge.NativeInterface
import org.jellyfin.mobile.bridge.NativePlayer
import org.jellyfin.mobile.data.entity.ServerEntity
import org.jellyfin.mobile.ui.components.SnackbarController
import org.jellyfin.mobile.ui.dialog.WebViewDialogState
import org.jellyfin.mobile.utils.AndroidVersion
import org.jellyfin.mobile.utils.Constants
import org.jellyfin.mobile.utils.applyDefault
import org.jellyfin.mobile.utils.dip
import org.jellyfin.mobile.utils.fadeIn
import org.jellyfin.mobile.utils.isOutdated
import org.jellyfin.mobile.utils.koinInject
import org.jellyfin.mobile.webapp.JellyfinWebChromeClient
import org.jellyfin.mobile.webapp.JellyfinWebViewClient
import org.jellyfin.mobile.webapp.WebCredentialsProvider
import org.jellyfin.mobile.webapp.WebLoadFailure
import org.jellyfin.mobile.webapp.WebappFunctionChannel
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 常驻的网页宿主。
 *
 * 网页不再是某个导航目的地的内容，而是覆盖在导航层**之下**、与主界面同寿命的宿主：
 * 进入设置/下载页只是关掉它的可见性，返回时再打开。
 *
 * 为什么必须常驻：WebView 一旦脱离窗口（目的地销毁组合），Chromium 侧会停止出帧并
 * 丢掉最后一帧；重新挂回窗口时补帧请求又常常落在窗口还不可见的时刻被丢弃，于是停在
 * 空帧上 —— 表现就是"从设置页返回后网页全黑，点一下屏幕才恢复"。可见性变化
 * （[View.setVisibility]）是 Chromium 明确监听、能确定性恢复出帧的信号，所以路由
 * 进出只切可见性，绝不让 WebView detach/re-attach。
 *
 * 页面状态（SPA 路由、滚动位置、JS 上下文）也因此不需要"保留/复用"逻辑：实例与
 * 页面同寿命，只有切换服务器时才随 [server] 的 id 整体重建（旧实例在 onRelease 销毁）。
 *
 * @param obscured 网页被播放器等全屏不透明浮层完全盖住。此时 WebView 仍保持 VISIBLE
 * （保持 webapp 的定时器不被节流），但 alpha 压到 0，让 HWUI 跳过它的绘制。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewHost(
    server: ServerEntity,
    state: WebViewHostState,
    visible: Boolean,
    obscured: Boolean,
    mainViewModel: MainViewModel,
    onSelectServer: (error: Boolean) -> Unit,
    appPreferences: AppPreferences = koinInject(),
    webappFunctionChannel: WebappFunctionChannel = koinInject(),
    snackbarController: SnackbarController = koinInject(),
    webViewDialogState: WebViewDialogState = koinInject(),
    nativePlayer: NativePlayer = koinInject(),
    mediaSegments: MediaSegments = koinInject(),
    webCredentialsProvider: WebCredentialsProvider = koinInject(),
) {
    // WebView、已加载的页面和连接状态都属于当前这台服务器：换服必须整体重建，
    // 由旧组合的 onRelease 销毁旧实例。
    key(server.id) {
        WebViewHostContent(
            server = server,
            state = state,
            visible = visible,
            obscured = obscured,
            mainViewModel = mainViewModel,
            onSelectServer = onSelectServer,
            appPreferences = appPreferences,
            webappFunctionChannel = webappFunctionChannel,
            snackbarController = snackbarController,
            webViewDialogState = webViewDialogState,
            nativePlayer = nativePlayer,
            mediaSegments = mediaSegments,
            webCredentialsProvider = webCredentialsProvider,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebViewHostContent(
    server: ServerEntity,
    state: WebViewHostState,
    visible: Boolean,
    obscured: Boolean,
    mainViewModel: MainViewModel,
    onSelectServer: (error: Boolean) -> Unit,
    appPreferences: AppPreferences,
    webappFunctionChannel: WebappFunctionChannel,
    snackbarController: SnackbarController,
    webViewDialogState: WebViewDialogState,
    nativePlayer: NativePlayer,
    mediaSegments: MediaSegments,
    webCredentialsProvider: WebCredentialsProvider,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 在组合期读取，保证连接状态变化能驱动重组（AndroidView 的 update 不宜作为状态订阅点）。
    val connected = state.connected

    var showLoading by remember { mutableStateOf(false) }
    var showBatterySnackbar by remember { mutableStateOf(false) }
    // 主框架加载失败（断网/5xx/证书/超时）。非 null 时用覆盖层替代网页，
    // 可重试的错误原地重试，不可恢复的（证书）只给「换个服务器」。
    var loadFailure by remember { mutableStateOf<WebLoadFailure?>(null) }

    // Plain holder: written from AndroidView factory (must not touch snapshot state there)
    val webViewHolder = remember { arrayOfNulls<WebView>(1) }
    // 每个 WebView 实例只在首次出现（连接成功）时淡入一次；之后路由进出只切可见性，
    // 不再给 WebView 套 alpha 动画（alpha 层合成是另一类黑帧来源）。
    val shownOnce = remember { booleanArrayOf(false) }
    // 浮层遮挡期间是否把 WebView 的 alpha 压到 0（见 update 中的说明）。
    val alphaHidden = remember { booleanArrayOf(false) }
    // 遮挡开始那一刻的 WebView 尺寸（px），0 表示当前没有冻结（见 AndroidView 的 modifier）。
    val frozenSizePx = remember { IntArray(2) }

    // External file chooser
    var fileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val fileChooserLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        fileChooserCallback?.onReceiveValue(FileChooserParams.parseResult(result.resultCode, result.data))
        fileChooserCallback = null
    }

    // External video player apps
    lateinit var externalPlayerLauncher: ActivityResultLauncher<Intent>
    val externalPlayer = remember {
        ExternalPlayer(context) { intent -> externalPlayerLauncher.launch(intent) }
    }
    externalPlayerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        externalPlayer.onActivityResult(result.resultCode, result.data)
    }

    val assetsPathHandler = remember { AssetsPathHandler(context) }

    // 首屏是否已渲染。渲染前的脚本加载失败都会留下黑屏，由 JellyfinWebViewClient 上报；
    // 渲染后的失败属于 webapp 自己的运行时问题，不再整页替换。
    val webappRendered = remember { AtomicBoolean(false) }

    // 第几次主文档加载。失败回调与「清空页面」之间隔了一次 post，用它判断期间有没有
    // 发起新的加载（用户点了重试），避免把新加载的页面又清成空白。
    val loadGeneration = remember { intArrayOf(0) }

    /**
     * 把 WebView 里已经渲染出来的内容丢弃掉。
     *
     * 只在主文档本身被判定加载失败时调用（见 [WebLoadFailure.discardsDocument]：连不上、
     * 4xx/5xx、证书错误）。这时 WebView 里留着的是 Chromium 自己的错误页 —— 灰底、
     * Android 机器人图标、满屏 "Webpage not available / net::ERR_xxx"。它和我们自己的
     * 提示页只隔着一个 [WebViewHostState.connected] 标志：只要有一次晚到的"看起来成功"
     * 的信号（bundle 被拦截、渲染探测把错误页正文当成网页内容），标志翻回 true，
     * 用户看到的就是这张浏览器错误页。换成空白页，从根上让它不可能露面；
     * 用户能看到的错误提示只由 [WebViewLoadErrorOverlay] 提供。
     */
    fun discardLoadedDocument(webView: WebView) {
        webappRendered.set(false)
        webView.loadUrl(BLANK_PAGE)
    }

    val timeoutRunnable = remember {
        Runnable {
            state.connected = false
            // 超时后必须同时收掉加载圈。否则错误页与半透明加载态叠在屏幕正中：
            // 正文被按钮压住，还会看到两个「换服务器」按钮（各来自一层）。
            showLoading = false
            // 超时不再直接清服务器会话：先让用户就地重试。
            // 也不丢页面：超时只说明"还没回来"，慢服务器晚几秒仍可能把 bundle 送到，
            // 那时照常自愈（见 onConnectedToWebapp）。
            loadFailure = WebLoadFailure(WebLoadFailure.Kind.TIMEOUT)
        }
    }
    val showLoadingRunnable = remember { Runnable { showLoading = true } }

    /**
     * 首屏渲染完成。
     *
     * 主 bundle 请求被拦截不代表页面已可用：真正的 bundle 还要走网络下载，下载完
     * React 也才刚开始挂载。加载圈必须留到真正画出内容为止，否则中间那段就是黑屏。
     */
    fun markWebappRendered(webView: WebView) {
        // 页面已经被丢弃时，渲染信号只可能来自上一条已经作废的文档（JS 桥的排队回调）。
        // 认了它就会把空白页点亮、错误提示收掉，用户对着白屏不知道该干什么。
        if (loadFailure?.discardsDocument == true) return
        webappRendered.set(true)
        webView.post {
            webView.removeCallbacks(showLoadingRunnable)
            webView.removeCallbacks(timeoutRunnable)
            state.connected = true
            showLoading = false
            // 渲染成功说明之前判定失败的加载已经自愈（例如 bundle 最终下载完成）
            loadFailure = null
        }
    }

    fun handleLoadFailed(failure: WebLoadFailure) {
        val webView = webViewHolder[0]
        if (webView == null) {
            onSelectServer(failure.retryable)
            return
        }
        val generation = loadGeneration[0]
        webView.post {
            webView.removeCallbacks(timeoutRunnable)
            webView.removeCallbacks(showLoadingRunnable)
            state.connected = false
            showLoading = false
            loadFailure = failure
            // 只处理"文档没起来"这一类；WEBAPP（脚本失败但文档还在）和 TIMEOUT（还在等
            // 响应，页面并未报废）都不能清，页面还有救。
            if (failure.discardsDocument && generation == loadGeneration[0]) {
                discardLoadedDocument(webView)
            }
        }
    }

    // 原生侧兜底：注入脚本没上报渲染、页面又确实画不出内容时，限时给出可重试错误页，
    // 而不是让用户对着黑屏无限等待（WebView 自己的网络超时可能长达数分钟）。
    val renderCheckRunnable = remember {
        Runnable {
            val webView = webViewHolder[0] ?: return@Runnable
            if (webappRendered.get() || loadFailure != null) return@Runnable
            webView.evaluateJavascript(WEBAPP_READY_PROBE_JS) { result ->
                if (result == "true") {
                    markWebappRendered(webView)
                } else {
                    Timber.w("webapp did not render in time, showing retryable error")
                    handleLoadFailed(WebLoadFailure(WebLoadFailure.Kind.WEBAPP))
                }
            }
        }
    }

    fun reloadWebapp() {
        val webView = webViewHolder[0] ?: return
        loadGeneration[0]++
        loadFailure = null
        showLoading = false
        webappRendered.set(false)
        state.connected = false
        webView.removeCallbacks(timeoutRunnable)
        webView.removeCallbacks(showLoadingRunnable)
        webView.removeCallbacks(renderCheckRunnable)
        webView.loadUrl("${server.hostname.trimEnd('/')}/")
        webView.postDelayed(timeoutRunnable, Constants.INITIAL_CONNECTION_TIMEOUT)
        webView.postDelayed(showLoadingRunnable, Constants.SHOW_PROGRESS_BAR_DELAY)
    }

    // 注入脚本上报的加载信号，运行在 WebView 的 JS 桥线程，回调内部自行切主线程。
    val webappLoadListener = object : NativeInterface.WebappLoadListener {
        override fun onMainBundleLoaded() {
            Timber.i("webapp main bundle loaded")
            // 下载几乎用光了 [Constants.WEBAPP_RENDER_TIMEOUT] 时，渲染检测会在 bundle
            // 刚下载完就判超时、闪一下错误页。下载完成意味着接下来只剩挂载，
            // 从这里重新计时，判据才落在"React 有没有挂出来"上。
            val webView = webViewHolder[0] ?: return
            webView.post {
                if (loadFailure != null || webappRendered.get()) return@post
                webView.removeCallbacks(renderCheckRunnable)
                webView.postDelayed(renderCheckRunnable, Constants.WEBAPP_RENDER_GRACE)
            }
        }

        override fun onMainBundleFailed(url: String?) {
            handleLoadFailed(WebLoadFailure(WebLoadFailure.Kind.WEBAPP))
        }

        override fun onWebappRendered() {
            val webView = webViewHolder[0] ?: return
            markWebappRendered(webView)
        }
    }

    val jellyfinWebViewClient = remember {
        object : JellyfinWebViewClient(
            scope,
            server,
            assetsPathHandler,
            mainViewModel,
            credentialsScript = {
                // 只有「原生浏览 + 兼容模式」才接管网页身份。网页是主界面的那套流程里
                // 不能接管：用户可能在网页里主动登出，把凭证塞回去会让登出失效。
                if (!appPreferences.nativeBrowseEnabled) {
                    null
                } else {
                    // userState 是 StateFlow，可以直接读当前值；凭证必须在这里现取，
                    // 组合期缓存下来会在切换用户后继续用旧 token。
                    (mainViewModel.userState.value as? UserState.Available)
                        ?.user
                        ?.let { user -> webCredentialsProvider.toLocalStorageScript(server, user) }
                }
            },
        ) {
            override fun onConnectedToWebapp() {
                val webView = webViewHolder[0] ?: return
                // shouldInterceptRequest runs on a WebView background thread,
                // so all WebView/View calls and Compose state writes must be
                // dispatched to the main thread
                webView.post {
                    // 页面内容已经被丢弃时（连不上、4xx/5xx、证书），再来的 bundle 请求
                    // 一定属于上一条已死的文档、或者 service worker 的重新预取；
                    // 点亮只会把 Chromium 留下的错误页显示给用户。
                    // 恢复只认渲染信号（markWebappRendered）或用户点重试。
                    // TIMEOUT / WEBAPP 相反：文档还在（或还在路上），晚到的 bundle
                    // 就是它终于通了，照常放行。
                    if (loadFailure?.discardsDocument == true) return@post
                    webView.removeCallbacks(timeoutRunnable)
                    state.connected = true
                    loadFailure = null
                    showBatterySnackbar = true
                    // bundle 已开始下载：改由渲染检测兜底，超时仍然给可重试错误页
                    webView.removeCallbacks(renderCheckRunnable)
                    webView.postDelayed(renderCheckRunnable, Constants.WEBAPP_RENDER_TIMEOUT)
                }
            }

            override fun onWebappRendered() {
                val webView = webViewHolder[0] ?: return
                markWebappRendered(webView)
            }

            override fun isWebappRendered(): Boolean = webappRendered.get()

            override fun onLoadFailed(failure: WebLoadFailure) {
                handleLoadFailed(failure)
            }
        }
    }

    // 绑定客户端与 JS 桥
    fun WebView.setupClients() {
        webViewClient = jellyfinWebViewClient
        webChromeClient = JellyfinWebChromeClient(
            object : JellyfinWebChromeClient.FileChooserListener {
                override fun onShowFileChooser(intent: Intent, filePathCallback: ValueCallback<Array<Uri>>) {
                    fileChooserCallback = filePathCallback
                    fileChooserLauncher.launch(intent)
                }
            },
        )
        settings.applyDefault()
        addJavascriptInterface(NativeInterface(context, webappLoadListener), "NativeInterface")
        addJavascriptInterface(nativePlayer, "NativePlayer")
        addJavascriptInterface(externalPlayer, "ExternalPlayer")
        addJavascriptInterface(mediaSegments, "MediaSegments")
    }

    fun WebView.initialize() {
        if (!appPreferences.ignoreWebViewChecks && isOutdated()) { // Check WebView version
            // 由根 Compose 宿主渲染 M3 对话框
            val webView = this
            val webViewPackageName = WebViewCompat.getCurrentWebViewPackage(context)?.packageName
            webViewDialogState.showOutdatedWebViewDialog(webViewPackageName) {
                appPreferences.ignoreWebViewChecks = true
                // Re-initialize
                webView.initialize()
            }
            return
        }
        setupClients()
        loadGeneration[0]++
        loadUrl("${server.hostname.trimEnd('/')}/")
        postDelayed(timeoutRunnable, Constants.INITIAL_CONNECTION_TIMEOUT)
        postDelayed(showLoadingRunnable, Constants.SHOW_PROGRESS_BAR_DELAY)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                // 播放器遮挡期间冻结 WebView 的测量尺寸，只冻结尺寸、不冻结可见性。
                //
                // 旋转会改变窗口大小，而网页仍按 fillMaxSize 参与布局：不冻结的话，
                // 每次旋转都会让底下的 Jellyfin 网页按新视口整体重排一次（Chromium 的
                // onSizeChanged → 重新布局 → 重出新帧，WebViewFunctor 的绘制回调也还会
                // 被调度一次），而这几帧正是播放器浮层重组、视频输出重建最吃主线程和
                // 渲染线程的时刻。网页这时被不透明白底完全盖住，重排没有任何人看得到。
                //
                // 冻结的是 AndroidView 收到的约束；节点本身仍上报真实尺寸，所以父容器的
                // 布局不受影响。浮层关闭（obscured=false）后的第一次布局就用真实约束，
                // 尺寸在同一帧内归位，用户看到的是已经排好的页面。
                .layout { measurable, constraints ->
                    val width: Int
                    val height: Int
                    if (obscured) {
                        if (frozenSizePx[0] <= 0) {
                            frozenSizePx[0] = constraints.maxWidth
                            frozenSizePx[1] = constraints.maxHeight
                        }
                        width = frozenSizePx[0]
                        height = frozenSizePx[1]
                    } else {
                        frozenSizePx[0] = 0
                        width = constraints.maxWidth
                        height = constraints.maxHeight
                    }
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
                },
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    // 先隐藏，等 webapp 连接成功的第一次出现再淡入
                    visibility = View.INVISIBLE
                    webViewHolder[0] = this
                    setupGestureExclusions()
                    initialize()
                }
            },
            update = { webView ->
                // 只有 WEB 路由在栈顶、且页面已连接时才显示。播放器浮层不改变路由，
                // 网页保持可见：播放中 webapp 要继续上报进度，也不能吃
                // document.visibilityState=hidden 的定时器节流。
                //
                // INVISIBLE -> VISIBLE 是 Chromium 明确响应的信号（AwContents 收到后
                // 通知渲染侧 WasShown 并重出新帧），也是这里唯一依赖的补帧机制。
                val show = visible && connected
                when {
                    !show -> webView.visibility = View.INVISIBLE
                    !shownOnce[0] -> {
                        shownOnce[0] = true
                        webView.fadeIn()
                    }
                    else -> webView.visibility = View.VISIBLE
                }
                // 播放器浮层是不透明白底层，它盖住网页期间 WebView 仍必须是 VISIBLE
                // （见上），否则 webapp 会被 Chromium 按 hidden 页面节流。但「可见」
                // 不等于「需要绘制」：只要窗口出帧（200ms 位置 tick、手势 HUD、控件
                // 动画），底下这个 VISIBLE 的 WebView 就会跟着执行一次
                // WebViewFunctor::drawGl，实测单帧 20~50ms 的 RenderThread 开销。
                //
                // 用 alpha=0 而不是 INVISIBLE/移出屏幕：alpha 不参与可见性聚合，
                // Chromium 侧的 document.visibilityState 仍是 visible（已用 CDP 验证
                // 定时器不被节流），而 HWUI 会整段跳过 alpha 为 0 的 RenderNode，
                // 绘制回调一次都不会发生。浮层关闭时恢复 alpha=1，页面立即重绘。
                val covered = show && obscured
                if (covered) {
                    // 取消可能仍在进行的淡入动画，否则它的终态会把 alpha 拉回 1
                    webView.animate().cancel()
                    webView.alpha = 0f
                    alphaHidden[0] = true
                } else if (alphaHidden[0]) {
                    alphaHidden[0] = false
                    webView.animate().cancel()
                    webView.alpha = 1f
                }
            },
            onRelease = { webView ->
                webView.removeCallbacks(timeoutRunnable)
                webView.removeCallbacks(showLoadingRunnable)
                webViewHolder[0] = null
                // 常驻宿主只会在换服或应用退出时被释放，实例寿命到此为止。
                webView.destroy()
            },
        )

        // 浮层与提示只在宿主可见时挂载，否则会画在设置页/下载页上面。
        if (visible) {
            // 主框架加载失败：整屏替换，给出原因与出口
            loadFailure?.let { failure ->
                WebViewLoadErrorOverlay(
                    failure = failure,
                    onRetry = { reloadWebapp() },
                    onSelectOtherServer = { onSelectServer(false) },
                )
            }

            // Loading overlay
            // 错误页出现时不再画加载圈：两层都居中，叠起来会互相遮挡
            // （曾经的表现为正文被按钮压住、屏幕上出现两个「换服务器」按钮）。
            AnimatedVisibility(
                visible = showLoading && loadFailure == null,
                modifier = Modifier.align(Alignment.Center),
            ) {
                Column(
                    modifier = Modifier.systemBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = {
                        webViewHolder[0]?.let { webView ->
                            webView.removeCallbacks(timeoutRunnable)
                            webView.stopLoading()
                        }
                        showLoading = false
                        onSelectServer(false)
                    }) {
                        Text(text = stringResource(R.string.button_use_different_server))
                    }
                }
            }

        }
    }

    // Process JS functions called from other components (e.g. the PlayerService)
    DisposableEffect(webappFunctionChannel) {
        val job = scope.launch {
            for (function in webappFunctionChannel) {
                webViewHolder[0]?.evaluateJavascript(function, null)
            }
        }
        onDispose { job.cancel() }
    }

    // Battery optimization reminder after the webapp connected
    val batteryMessage = stringResource(R.string.battery_optimizations_message)
    val okLabel = stringResource(android.R.string.ok)
    LaunchedEffect(showBatterySnackbar) {
        if (!showBatterySnackbar) return@LaunchedEffect
        val powerManager = context.getSystemService(Activity.POWER_SERVICE) as? PowerManager
        if (
            appPreferences.ignoreBatteryOptimizations ||
            powerManager == null ||
            powerManager.isIgnoringBatteryOptimizations(BuildConfig.APPLICATION_ID)
        ) {
            showBatterySnackbar = false
            return@LaunchedEffect
        }
        showBatterySnackbar = false
        snackbarController.show(
            text = batteryMessage,
            actionLabel = okLabel,
            duration = SnackbarDuration.Indefinite,
            action = {
                try {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (e: ActivityNotFoundException) {
                    Timber.e(e)
                }

                // Ignore after the user interacted with the snackbar at least once
                appPreferences.ignoreBatteryOptimizations = true
            },
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewDialogState.dismiss()
        }
    }
}

/**
 * 网页加载失败整屏提示。
 *
 * 与旧的「一句 toast + 退回选服页」相比：
 * - 可重试的失败（断网、超时、5xx、部分 4xx）就地给「重试」，不必重新选服务器；
 * - 不可恢复的失败（证书）才引导换服务器，并明确说明原因；
 * - 保留服务器地址，用户能确认自己连的是哪台机器。
 */
@Composable
private fun WebViewLoadErrorOverlay(
    failure: WebLoadFailure,
    onRetry: () -> Unit,
    onSelectOtherServer: () -> Unit,
) {
    val message = when (failure.kind) {
        WebLoadFailure.Kind.TIMEOUT -> stringResource(R.string.web_error_message_timeout)
        WebLoadFailure.Kind.SSL -> stringResource(R.string.web_error_message_ssl)
        WebLoadFailure.Kind.HTTP -> stringResource(
            R.string.web_error_message_http,
            failure.httpStatus ?: 0,
        )
        WebLoadFailure.Kind.WEBAPP -> stringResource(R.string.web_error_message_webapp)
        WebLoadFailure.Kind.NETWORK -> stringResource(R.string.web_error_message_generic)
    }

    val title = when (failure.kind) {
        WebLoadFailure.Kind.WEBAPP -> stringResource(R.string.web_error_title_webapp)
        else -> stringResource(
            if (failure.retryable) R.string.web_error_title_retryable else R.string.web_error_title_fatal,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            // 200% 字号下「标题 + 原因 + 两个按钮」会高过一屏，居中布局会把首尾切掉；
            // fillMaxSize + 垂直滚动：空间够时仍然居中，不够时可以滚到底。
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!failure.description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = failure.description.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
            if (failure.retryable) {
                Button(onClick = onRetry) {
                    Text(text = stringResource(R.string.retry))
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
            TextButton(onClick = onSelectOtherServer) {
                Text(text = stringResource(R.string.button_use_different_server))
            }
        }
    }
}

/**
 * 主文档加载失败后用来替换页面的空白页。
 *
 * 目的是把 Chromium 自己的错误页从视图里彻底换掉（见 handleLoadFailed），
 * 用户能看到的错误提示只由 [WebViewLoadErrorOverlay] 提供。
 */
private const val BLANK_PAGE = "about:blank"

/**
 * 首屏渲染探测（与注入脚本里的探测同一判据）。
 *
 * index.html 的 #reactRoot 里只有一个静态 splashLogo；登录页/首页由 React 挂载后
 * 才会出现可见文字、输入框或按钮。没有 #reactRoot 的旧版 webapp 走 body 文本兜底。
 *
 * 必须先排除 Chromium 自己的错误页：它正文写着 "Webpage not available" 和
 * "net::ERR_xxx"，body 文本非空，会被后面的兜底判据当成"已渲染"，于是这张错误页
 * 就被当作正常页面亮出来了。
 */
private const val WEBAPP_READY_PROBE_JS =
    """(function(){""" +
        """var d=document.documentElement;""" +
        """if(d&&d.id==='main-frame-error')return false;""" +
        """if(document.querySelector('.error-code,#main-message'))return false;""" +
        """var b=document.body;""" +
        """if(b&&b.classList&&b.classList.contains('neterror'))return false;""" +
        """if(b&&(b.innerText||'').trim().length>0)return true;""" +
        """if(document.querySelector('input,button'))return true;""" +
        """var r=document.getElementById('reactRoot');""" +
        """return !!(r&&(r.children.length>1||!r.querySelector('.splashLogo')));})()"""

/**
 * 把屏幕左侧边缘的返回手势区域让给 app。
 *
 * 网页横向滚动与系统返回手势在左边缘上重叠，不作排除时右滑返回会误触发。
 */
private fun WebView.setupGestureExclusions() {
    if (!AndroidVersion.isAtLeastQ) return
    doOnNextLayout {
        // Maximum allowed exclusion rect height is 200dp,
        // offsetting 100dp from the center in both directions uses the maximum available space
        val verticalCenter = measuredHeight / 2
        val offset = resources.dip(100)

        // Arbitrary, currently 2x minimum touch target size
        val exclusionWidth = resources.dip(96)

        systemGestureExclusionRects = listOf(
            Rect(
                0,
                verticalCenter - offset,
                exclusionWidth,
                verticalCenter + offset,
            ),
        )
    }
}
