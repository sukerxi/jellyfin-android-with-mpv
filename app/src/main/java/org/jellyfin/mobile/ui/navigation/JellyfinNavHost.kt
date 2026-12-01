package org.jellyfin.mobile.ui.navigation

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import org.jellyfin.mobile.MainViewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.app.SessionState
import org.jellyfin.mobile.app.server
import org.jellyfin.mobile.app.user
import org.jellyfin.mobile.bridge.NativePlayer
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.events.ActivityEventHandler
import org.jellyfin.mobile.events.NavigationEvent
import org.jellyfin.mobile.ui.components.AppSnackbarHost
import org.jellyfin.mobile.ui.screens.browse.ItemListScreen
import org.jellyfin.mobile.ui.screens.browse.ItemListKind
import org.jellyfin.mobile.ui.screens.connect.ConnectScreen
import org.jellyfin.mobile.ui.screens.detail.ItemDetailScreen
import org.jellyfin.mobile.ui.screens.downloads.DownloadsScreen
import org.jellyfin.mobile.ui.screens.home.HomeScreen
import org.jellyfin.mobile.ui.screens.library.LibraryBrowseScreen
import org.jellyfin.mobile.ui.screens.login.LoginScreen
import org.jellyfin.mobile.ui.screens.player.PlayerScreen
import org.jellyfin.mobile.ui.screens.playlist.PlaylistDetailScreen
import org.jellyfin.mobile.ui.screens.profile.ProfileScreen
import org.jellyfin.mobile.ui.screens.search.SearchScreen
import org.jellyfin.mobile.ui.screens.settings.HomeSectionsScreen
import org.jellyfin.mobile.ui.screens.settings.MpvConfigEditorScreen
import org.jellyfin.mobile.ui.screens.settings.SettingsScreen
import org.jellyfin.mobile.ui.screens.web.WebViewHost
import org.jellyfin.mobile.ui.screens.web.WebViewHostState
import org.jellyfin.mobile.utils.koinInject
import org.jellyfin.mobile.webapp.WebCredentialsProvider
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.mobile.webapp.WebappFunctionChannel
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import java.util.UUID

object Routes {
    const val CONNECT = "connect"
    const val LOGIN = "login"
    const val HOME = "home"
    const val WEB = "web"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val HOME_SECTIONS = "home_sections"
    const val MPV_CONFIG_EDITOR = "mpv_config_editor"
    const val ITEM_DETAIL = "item/{itemId}"
    const val LIBRARY = "library/{libraryId}?title={title}&collectionType={collectionType}"
    const val MORE = "more/{kind}?title={title}"
    const val FAVORITES = "favorites"
    const val PLAYLISTS = "playlists"
    const val PLAYLIST_DETAIL = "playlist/{playlistId}?title={title}"
    const val SEARCH = "search"
    const val PROFILE = "profile"

    fun itemDetail(itemId: UUID): String = "item/$itemId"

    /** "全部"页只需要知道翻哪种列表，标题沿用入口那一行，避免两处各写一份文案。 */
    fun more(kind: ItemListKind, title: String): String =
        "more/${kind.name}?title=${Uri.encode(title)}"

    /**
     * 播放列表详情。
     *
     * 名字走查询参数：列表页手里已经有它，再打一次 `getPlaylist` 只为了顶栏那行字
     * 不划算。深链进来时为空，页面会退回通用标题。
     */
    fun playlist(playlistId: UUID, title: String): String =
        "playlist/$playlistId?title=${Uri.encode(title)}"

    /**
     * 库名走查询参数：进页面立刻要显示标题，为它多打一次 `getItem` 换不来什么。
     * collectionType 决定网格里该请求哪些条目类型，空值时按混合库处理。
     */
    fun library(library: LibraryView): String = buildString {
        append("library/").append(library.id)
        append("?title=").append(Uri.encode(library.name))
        append("&collectionType=").append(library.collectionType?.name.orEmpty())
    }
}

/**
 * 应用主框架：常驻网页宿主 + 导航层 + 播放器浮层。
 *
 * 层序（自下而上）：
 * 1. [WebViewHost]：网页与主界面同寿命，路由切换只切可见性，永不 detach；
 * 2. [NavHost]：`web` 是空壳目的地，只为占住返回栈位置；设置/下载等页面不透明，
 *    盖在网页之上；
 * 3. [MainBottomBar]：只在首页/搜索/我的三个一级页出现，其余页面让 NavHost 占满；
 * 4. [PlayerScreen]：全屏浮层，覆盖在一切之上。
 *
 * 返回键在整个应用只注册一次（本文件末尾），语义固定为：
 * 登记者（播放器浮层、下载页多选）→ webapp 内后退 → 导航栈弹出 → 系统。
 */
@Composable
fun JellyfinNavHost(
    mainViewModel: MainViewModel,
    activityEventHandler: ActivityEventHandler = koinInject(),
    webappFunctionChannel: WebappFunctionChannel = koinInject(),
    nativePlayer: NativePlayer = koinInject(),
    appPreferences: AppPreferences = koinInject(),
    webCredentialsProvider: WebCredentialsProvider = koinInject(),
) {
    val navController = rememberNavController()
    val sessionState by mainViewModel.state.collectAsStateWithLifecycle()
    // 开关是实验性质：关掉时完全走旧路径，行为与改造前一致。
    val nativeBrowseEnabled by appPreferences.nativeBrowseEnabledFlow
        .collectAsState(initial = appPreferences.nativeBrowseEnabled)

    // WebView 连接失败时，回到选服页并展示外部连接错误；"use different server" 不展示。
    var connectExternalError by rememberSaveable { mutableStateOf(false) }

    // 播放器以全屏浮层覆盖在当前界面之上，而非独立的导航目标（见下方 NavHost 注释）。
    var playerVisible by remember { mutableStateOf(false) }

    // 播放器每关一次加一。播放器是浮层，不产生路由变化，被它盖住的页面收不到任何
    // 生命周期回调 —— 靠这个计数通知"你的数据可能变了"（目前只有详情页需要）。
    var playbackRefreshTick by remember { mutableIntStateOf(0) }

    val server = sessionState.server

    // 常驻宿主的连接状态：与 WebView 实例同寿命（随 server.id 重建），
    // 返回键仲裁点用它判断"返回是否该交给 webapp"。
    val webViewState = remember(server?.id) { WebViewHostState() }

    // 返回键的唯一仲裁点，见 [BackNavigationDispatcher]。
    val backDispatcher = remember { BackNavigationDispatcher() }

    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route
    // 网页只在 web 路由位于栈顶时显示。播放器浮层不改变路由，页面因此保持可见：
    // 播放中 webapp 仍要上报进度，也不能吃 document.visibilityState=hidden 的节流。
    val webVisible = currentRoute == Routes.WEB

    // 设置页可以从网页的「客户端设置」打开，这时网页就压在设置页下面 —— 对用户而言
    // "现在用的是网页界面"。设置里的原生浏览开关要按这个显示，否则会出现开关说启用
    // 新版、眼前却是网页的割裂状态。
    val webInterfaceActive = currentRoute == Routes.SETTINGS &&
        navController.previousBackStackEntry?.destination?.route == Routes.WEB

    // 原生浏览下网页默认不挂载（省掉一整个 Chromium 渲染进程）。只有真的导航到 web
    // 路由 —— 也就是用户点了设置里的"打开网页界面" —— 才把它挂起来。挂上之后不卸载：
    // 来回切页面时重建 WebView 会从白屏重新加载整套 webapp。
    var webMounted by rememberSaveable(server?.id) { mutableStateOf(false) }
    LaunchedEffect(currentRoute) {
        if (currentRoute == Routes.WEB) webMounted = true
    }

    // 开关本身就是一次"换主界面"的请求，与登录态无关，所以单独一条 effect：
    // 切到关 → 直接回网页；切到开 → 回首页（或登录页）。
    // 首次组合时跳过 —— 冷启动的入口由下面那条 effect 按 server/user 状态决定。
    var nativeBrowseInitialized by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(nativeBrowseEnabled) {
        if (!nativeBrowseInitialized) {
            nativeBrowseInitialized = true
            return@LaunchedEffect
        }
        val target = when {
            !nativeBrowseEnabled -> {
                // 网页重新成为主界面：必须是挂载状态，否则 web 路由下没有 WebView。
                Routes.WEB
            }
            sessionState is SessionState.SignedIn -> {
                // 原生浏览接手：网页没有理由继续挂在窗口里（见 webMounted 的说明）。
                webMounted = false
                Routes.HOME
            }
            else -> Routes.LOGIN
        }
        navController.navigate(target) {
            popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
        }
    }

    // 兼容模式要把原生会话写进网页的 localStorage，而这份凭证需要服务器的 Id / Name
    // （只有服务器知道，原生库表里只存了 hostname），所以提前取一次。
    //
    // 放在这里而不是等 WebView 组合时：WebView 一开始加载主文档就要用凭证，等页面
    // 起来再补就只能"重载一次"——用户会看见登录页闪一下再消失。
    LaunchedEffect(nativeBrowseEnabled, server?.id, sessionState) {
        if (!nativeBrowseEnabled || sessionState !is SessionState.SignedIn) return@LaunchedEffect
        server?.let { webCredentialsProvider.prime(it) }
    }

    // 会话状态与开关共同决定入口：
    // - 关掉原生浏览：维持旧行为，直接进网页；
    // - 打开原生浏览且已登录：首页；
    // - 打开但还没有可用登录态：原生登录页。
    // Loading 阶段什么都不做 —— 冷启动时它代表"正在向服务器确认本地令牌"，
    // 抢跑会先闪一下首页再退回登录页。
    // 开关不在 key 里：切换开关有自己的 effect（上面那条），放进来会让两条 effect
    // 同时对同一个变化做出导航。
    LaunchedEffect(sessionState) {
        when (val state = sessionState) {
            SessionState.Loading -> Unit

            // 有服务器、没有可用登录态（首次登录、登出、令牌被服务器拒绝）。
            // 无论停在哪一层页面都要回登录页。
            is SessionState.NeedsLogin -> {
                val route = navController.currentDestination?.route
                val target = when {
                    !nativeBrowseEnabled -> Routes.WEB.takeIf { route != Routes.WEB }
                    route == Routes.LOGIN -> null
                    else -> Routes.LOGIN
                }
                if (target == null) return@LaunchedEffect
                if (target == Routes.LOGIN) {
                    // 登录页必须压在选服页之上：登录页的返回箭头就是"换服务器或手动输入地址"。
                    // 登出可能发生在任意一层页面，而登录成功时 CONNECT 已经被 inclusive 弹掉；
                    // popUpTo 找不到目标时不会弹任何东西，登录页就会直接压在「我的」这类页面上，
                    // 返回箭头落到业务页，用户再也回不到选服页。
                    // popUpTo 根图可以可靠清空整栈（根图条目始终在返回栈最底下），
                    // 再把 [选服页 → 登录页] 重新压成登录流程。
                    navController.navigate(Routes.CONNECT) {
                        popUpTo(navController.graph.id) { inclusive = true }
                    }
                    navController.navigate(Routes.LOGIN)
                } else {
                    navController.navigate(target) {
                        popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
                    }
                }
            }

            is SessionState.SignedIn -> {
                // 只在"入口页"上做重定向：兼容模式下网页会用 /Sessions/Capabilities
                // 反过来刷新会话，不限定页面的话，刚从设置进网页就会被拽回首页。
                val route = navController.currentDestination?.route
                val atEntry = route == null || route == Routes.CONNECT || route == Routes.LOGIN
                val target = when {
                    !nativeBrowseEnabled -> Routes.WEB.takeIf { atEntry }
                    else -> Routes.HOME.takeIf { atEntry }
                }
                if (target != null && route != target) {
                    navController.navigate(target) {
                        popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
                    }
                }
                connectExternalError = false
            }

            SessionState.NeedsServer -> {
                if (navController.currentDestination?.route != Routes.CONNECT) {
                    navController.navigate(Routes.CONNECT) {
                        popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
                    }
                }
            }
        }
    }

    // JS 桥 / Connect 屏发起的导航命令
    LaunchedEffect(activityEventHandler) {
        activityEventHandler.navigationEvents.collect { event ->
            when (event) {
                NavigationEvent.OpenSettings -> navController.navigate(Routes.SETTINGS)
                NavigationEvent.OpenDownloads -> navController.navigate(Routes.DOWNLOADS)
                NavigationEvent.CloseWeb -> {
                    // 网页退到自己首页了：关掉兼容模式，回原生界面。
                    // 这里卸载而不是只切可见性 —— 兼容模式是低频入口，离开后没有理由
                    // 继续养着一个 Chromium 渲染进程，那正是这次改造要省掉的开销。
                    webMounted = false
                    webViewState.connected = false
                    navController.popBackStack(Routes.WEB, inclusive = true)
                }
                NavigationEvent.LaunchPlayer -> {
                    // 防御：仅 ExoPlayer/mpv 两种内核会进入原生播放器
                    // （PlayerViewModel.setupPlayer() 对其他类型会抛 IllegalArgumentException；
                    // 外置播放器不经此事件，下载页直发 LaunchNativePlayer 时按偏好过滤）。
                    playerVisible = nativePlayer.isEnabled()
                }
            }
        }
    }

    // 一级页重按：页面已经在前台，导航栈不会再动，改用一条事件通知页面回到顶部
    // （搜索页则是重新聚焦输入框）。容量 1 且丢弃最旧：连点只保留最后一次，
    // 没必要排队放一串无意义的滚动动画。
    val tabReselects = remember {
        MutableSharedFlow<MainTab>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    val homeReselects = remember(tabReselects) {
        tabReselects.filter { it == MainTab.HOME }.map { Unit }
    }
    val searchReselects = remember(tabReselects) {
        tabReselects.filter { it == MainTab.SEARCH }.map { Unit }
    }
    val profileReselects = remember(tabReselects) {
        tabReselects.filter { it == MainTab.PROFILE }.map { Unit }
    }

    // 切一级页：先退回首页，再压入目标页。返回栈里一级页因此永远只有一层 ——
    // 否则「首页 → 搜索 → 我的 → 搜索」会堆出一串同级页面，返回键要按好几次
    // 才退得出去。
    val selectTab: (MainTab) -> Unit = { tab ->
        if (currentRoute != tab.route) {
            navController.popBackStack(Routes.HOME, inclusive = false)
            if (tab.route != Routes.HOME) {
                navController.navigate(tab.route) { launchSingleTop = true }
            }
        } else {
            tabReselects.tryEmit(tab)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 常驻网页宿主，位于导航层之下。路由切换只是切可见性（WebView 留在窗口里），
        // 这是"返回网页偶发全黑、点一下才恢复"在结构上的根治点，详见 [WebViewHost]。
        //
        // 原生浏览开启时不预挂载：WebView 一旦实例化就会下载整套 webapp、常驻一个
        // Chromium 渲染进程，那正是这次改造要省掉的开销。只有进入兼容模式才按需创建。
        if (server != null && (!nativeBrowseEnabled || webMounted)) {
            WebViewHost(
                server = server,
                state = webViewState,
                visible = webVisible,
                obscured = playerVisible,
                mainViewModel = mainViewModel,
                onSelectServer = { error ->
                    connectExternalError = error
                    // 离开网页：server 变为 null，宿主组合随之销毁并释放 WebView，
                    // 下次连接一定从新页面开始。
                    mainViewModel.resetServer()
                },
            )
        }

        // 一级页底部挂导航条，其余页面（详情/库/设置）让 NavHost 占满整屏。
        //
        // 这里刻意不用 Scaffold：Scaffold 的根节点是一层 Material3 Surface，而 Surface
        // 会在自己身上挂一个空 pointerInput 来「阻止触摸穿透到它后面的内容」。
        // 常驻网页宿主正好在它后面——网页画得出来（Surface 透明），但一个事件都收不到，
        // 表现就是「切回老版后点哪都没反应」。Column 只让出底栏高度，不铺任何会拦截
        // 触摸的容器，网页仍然是那个能点的网页。
        val currentTab = MainTab.ofRoute(currentRoute)
        Column(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // 底栏自己已经让出系统导航栏；把它标记为已消费，否则下方页面的
                    // Scaffold 会再让一条安全区，内容和底栏之间多出一道空白。
                    .consumeWindowInsets(
                        if (currentTab != null) {
                            WindowInsets.navigationBars
                        } else {
                            WindowInsets(0, 0, 0, 0)
                        },
                    ),
                startDestination = Routes.CONNECT,
                // 默认 700ms 淡入淡出必须关掉：web 已是空壳，转场只会让设置页在半透明
                // 阶段露出下方的网页，也把"路由切换"拉成一段可见性竞态窗口。
                enterTransition = { EnterTransition.None },
                exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None },
                popExitTransition = { ExitTransition.None },
            ) {
                composable(Routes.CONNECT) {
                    ConnectScreen(
                        mainViewModel = mainViewModel,
                        showExternalConnectionError = connectExternalError,
                        backDispatcher = backDispatcher,
                    )
                }
                // 空壳目的地：网页由 NavHost 下方的常驻宿主渲染。它仍然需要存在 ——
                // 它占住返回栈位置（设置/下载页 pop 回来就是它），也是"网页在栈顶"的依据。
                composable(Routes.WEB) { }
                composable(Routes.LOGIN) {
                    // 登录页只可能在"已选服务器、还没有可用登录态"时停留；服务器消失时
                    // 上层已经导航回 connect，这里给 null 兜底避免闪退。
                    (sessionState as? SessionState.NeedsLogin)?.let { state ->
                        LoginScreen(
                            server = state.server,
                            reason = state.reason,
                            mainViewModel = mainViewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
                composable(Routes.HOME) {
                    HomeScreen(
                        onItemClick = { itemId -> navController.navigate(Routes.itemDetail(itemId)) },
                        onLibraryClick = { library -> navController.navigate(Routes.library(library)) },
                        onOpenMore = { kind, title -> navController.navigate(Routes.more(kind, title)) },
                        onSessionExpired = mainViewModel::onSessionExpired,
                        reselectEvents = homeReselects,
                    )
                }
                composable(
                    route = Routes.MORE,
                    arguments = listOf(
                        navArgument("kind") { type = NavType.StringType },
                        navArgument("title") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                    ),
                ) { entry ->
                    // 解析不出 kind（手工拼的深链）就当作没有这个页面，不留一张空网格。
                    ItemListKind.fromName(entry.arguments?.getString("kind"))?.let { kind ->
                        ItemListScreen(
                            kind = kind,
                            title = entry.arguments?.getString("title").orEmpty(),
                            onBack = { navController.popBackStack() },
                            onItemClick = { item -> navController.navigate(Routes.itemDetail(item.id)) },
                        )
                    }
                }
                composable(Routes.SEARCH) {
                    SearchScreen(
                        onItemClick = { itemId -> navController.navigate(Routes.itemDetail(itemId)) },
                        reselectEvents = searchReselects,
                    )
                }
                composable(Routes.PROFILE) {
                    ProfileScreen(
                        serverHostname = server?.hostname.orEmpty(),
                        onOpenFavorites = { navController.navigate(Routes.FAVORITES) },
                        onOpenPlaylists = { navController.navigate(Routes.PLAYLISTS) },
                        onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                        // 兼容模式：挂载 WebView 并把栈顶切到 web 空壳目的地。
                        onOpenWebInterface = { navController.navigate(Routes.WEB) },
                        onSignOut = mainViewModel::logout,
                        reselectEvents = profileReselects,
                    )
                }
                // 收藏不挂在 more 路由下：它没有"入口行标题"可沿用，标题是固定的。
                composable(Routes.FAVORITES) {
                    ItemListScreen(
                        kind = ItemListKind.FAVORITES,
                        title = stringResource(R.string.browse_favorites),
                        onBack = { navController.popBackStack() },
                        onItemClick = { item -> navController.navigate(Routes.itemDetail(item.id)) },
                    )
                }
                composable(Routes.PLAYLISTS) {
                    ItemListScreen(
                        kind = ItemListKind.PLAYLISTS,
                        title = stringResource(R.string.browse_playlists),
                        onBack = { navController.popBackStack() },
                        // 播放列表点进去是"有序条目列表"，不是通用详情页：后者只会给
                        // 你一张海报和一段简介，恰好没有"里面有什么"。
                        onItemClick = { item -> navController.navigate(Routes.playlist(item.id, item.name)) },
                    )
                }
                composable(
                    route = Routes.PLAYLIST_DETAIL,
                    arguments = listOf(
                        navArgument("playlistId") { type = NavType.StringType },
                        navArgument("title") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                    ),
                ) { entry ->
                    entry.arguments?.getString("playlistId")?.toUUIDOrNull()?.let { playlistId ->
                        PlaylistDetailScreen(
                            playlistId = playlistId,
                            playlistName = entry.arguments?.getString("title")
                                ?.takeIf { it.isNotEmpty() }
                                ?: stringResource(R.string.browse_playlists),
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
                composable(
                    route = Routes.LIBRARY,
                    arguments = listOf(
                        navArgument("libraryId") { type = NavType.StringType },
                        navArgument("title") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                        navArgument("collectionType") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                    ),
                ) { entry ->
                    entry.arguments?.getString("libraryId")?.toUUIDOrNull()?.let { libraryId ->
                        LibraryBrowseScreen(
                            libraryId = libraryId,
                            libraryName = entry.arguments?.getString("title").orEmpty(),
                            collectionType = entry.arguments?.getString("collectionType")
                                ?.takeIf { it.isNotEmpty() }
                                ?.let { runCatching { CollectionType.valueOf(it) }.getOrNull() },
                            onBack = { navController.popBackStack() },
                            onItemClick = { item ->
                                // 播放列表库里的条目是列表本身，点进去要看到里面有什么；
                                // 其余类型仍然走通用详情页。
                                if (item.type == BaseItemKind.PLAYLIST) {
                                    navController.navigate(Routes.playlist(item.id, item.name))
                                } else {
                                    navController.navigate(Routes.itemDetail(item.id))
                                }
                            },
                        )
                    }
                }
                composable(
                    route = Routes.ITEM_DETAIL,
                    arguments = listOf(navArgument("itemId") { type = NavType.StringType }),
                ) { entry ->
                    entry.arguments?.getString("itemId")?.toUUIDOrNull()?.let { itemId ->
                        ItemDetailScreen(
                            itemId = itemId,
                            onBack = { navController.popBackStack() },
                            // 相似推荐点进去是同一个目的地：singleTop 只用来挡住
                            // "对着当前条目再点一次"这种重复压栈。
                            onItemClick = { target ->
                                navController.navigate(Routes.itemDetail(target)) {
                                    launchSingleTop = true
                                }
                            },
                            playbackRefreshTick = playbackRefreshTick,
                        )
                    }
                }
                composable(Routes.DOWNLOADS) {
                    DownloadsScreen(
                        onBackPressed = { navController.popBackStack() },
                        backDispatcher = backDispatcher,
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        onBack = { navController.popBackStack() },
                        onOpenMpvConfigEditor = { navController.navigate(Routes.MPV_CONFIG_EDITOR) },
                        onOpenHomeSections = { navController.navigate(Routes.HOME_SECTIONS) },
                        webInterfaceActive = webInterfaceActive,
                        onLeaveWebInterface = {
                            // 与 NavigationEvent.CloseWeb 一致：兼容模式是一次临时进入，
                            // 离开时就卸载 WebView，不继续养一个 Chromium 进程。
                            webMounted = false
                            webViewState.connected = false
                            navController.popBackStack(Routes.WEB, inclusive = true)
                        },
                    )
                }
                composable(Routes.HOME_SECTIONS) {
                    HomeSectionsScreen(
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Routes.MPV_CONFIG_EDITOR) {
                    MpvConfigEditorScreen(
                        onBack = { navController.popBackStack() },
                    )
                }
            }

            // 底栏跟 NavHost 同处一列：NavHost 拿剩余高度，底栏拿自己的自然高度。
            // 高度由 NavigationBar 自己决定（含系统导航栏安全区），这里不写死 80dp，
            // 免得分屏/横屏或改了 M3 令牌后对不上。
            if (currentTab != null) {
                MainBottomBar(currentTab = currentTab, onSelect = selectTab)
            }
        }

        if (playerVisible) {
            PlayerScreen(
                onClose = {
                    playerVisible = false
                    playbackRefreshTick++
                },
                backDispatcher = backDispatcher,
            )
        }

        // 全应用唯一的 BackHandler。
        //
        // 必须声明在 NavHost 与浮层之后：OnBackPressedDispatcher 里后注册者优先，
        // NavController 的返回回调是在组合 NavHost 时注册的，声明在前面会被它抢先。
        //
        // enabled 为 false 时不拦截，返回自然落到 NavController（弹栈）或系统（退出）。
        BackHandler(
            enabled = playerVisible ||
                backDispatcher.hasHandlers ||
                (webVisible && webViewState.connected),
        ) {
            // 优先级 1：界面自己登记的语义（播放器面板/关闭、下载页多选）。
            if (backDispatcher.dispatchBack()) return@BackHandler
            // 优先级 2：网页在栈顶且已连接 —— 交还 webapp 处理 SPA 内后退。
            if (webVisible && webViewState.connected) {
                webappFunctionChannel.goBack()
                return@BackHandler
            }
            // 优先级 3：没有可处理的语义（浮层刚组合、处理器尚未登记）——吞掉，
            // 不把按键误传给下方页面，也避免误退出应用。
        }

        // 全局提示宿主：放在这里（而不是 Activity）才能读到播放器浮层状态。
        // 播放器可见时抬到底栏之上，否则「播放信息已复制」这类提示会正好盖住
        // 进度条与操作按钮，反馈反而挡住了它正在反馈的控件。
        // 一级页同理：底栏 80dp，压在上面会让三个 tab 都点不到。
        AppSnackbarHost(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    bottom = when {
                        playerVisible -> 120.dp
                        currentTab != null -> 80.dp
                        else -> 0.dp
                    },
                ),
        )
    }
}
