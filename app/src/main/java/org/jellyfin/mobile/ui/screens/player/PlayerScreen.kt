package org.jellyfin.mobile.ui.screens.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.Window
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.ViewCompat
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.compose.state.ProgressStateWithTickInterval
import androidx.media3.ui.compose.state.rememberProgressStateWithTickInterval
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.mobile.R
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.player.PlayerUiError
import org.jellyfin.mobile.player.PlayerViewModel
import org.jellyfin.mobile.player.interaction.PlaybackController
import org.jellyfin.mobile.player.interaction.PlaybackLauncher
import org.jellyfin.mobile.player.interaction.PlaybackRequest
import org.jellyfin.mobile.player.mpv.MpvPlayer
import org.jellyfin.mobile.player.mpv.bench.FrameCompareViewModel
import org.jellyfin.mobile.player.qualityoptions.QualityOptionsProvider
import org.jellyfin.mobile.player.source.JellyfinMediaSource
import org.jellyfin.mobile.player.source.RemoteJellyfinMediaSource
import org.jellyfin.mobile.player.source.TrackSelectionSnapshot
import org.jellyfin.mobile.player.ui.ChapterMarkingState
import org.jellyfin.mobile.player.ui.DecoderType
import org.jellyfin.mobile.player.ui.PlayerFullscreenHelper
import org.jellyfin.mobile.player.ui.TrickplayHelper
import org.jellyfin.mobile.ui.components.SnackbarController
import org.jellyfin.mobile.ui.navigation.BackNavigationDispatcher
import org.jellyfin.mobile.ui.navigation.RegisterBackHandler
import org.jellyfin.mobile.ui.screens.mpvcompare.InPlayerCompareOverlay
import org.jellyfin.mobile.utils.AndroidVersion
import org.jellyfin.mobile.utils.Constants
import org.jellyfin.mobile.utils.SmartOrientationListener
import org.jellyfin.mobile.utils.extensions.isLandscape
import org.jellyfin.mobile.utils.extensions.lockOrientation
import org.jellyfin.mobile.utils.isAutoRotateOn
import org.jellyfin.mobile.utils.koinInject
import org.jellyfin.mobile.webapp.WebappFunctionChannel
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.MediaSegmentDto
import org.jellyfin.sdk.model.api.MediaSegmentType
import org.jellyfin.sdk.model.api.PlayMethod

/**
 * 播放进度的媒体时钟 tick 间隔（毫秒），交给 media3-ui-compose 的
 * [rememberProgressStateWithTickInterval] 调度：播放时按媒体时钟对齐（并考虑倍速），
 * 位置向下取整到 tick 网格；暂停/未就绪时自动降频（库内 1s fallback），
 * seek / 时长变化等播放器事件会触发即时刷新。
 */
private const val POSITION_TICK_INTERVAL_MS = 200L

/** seek 后进度条保持目标位置的最长时间（毫秒）；超时后交还给播放器实时位置。 */
private const val SEEK_UI_SETTLE_TIMEOUT_MS = 1000L

/**
 * 加载指示器隐藏延迟（毫秒）。
 *
 * mpv 的状态机已按 ExoPlayer 语义修复（READY = 「现在就能播」，初始缓存填充期间保持
 * BUFFERING，见 MpvPlayer 的 FileLoaded 处理），正常情况下加载期间不再有状态抖动。
 * 这里保留一层滞回作为兜底：万一某条路径仍出现短暂的 READY 闪烁（如网络抖动导致
 * paused-for-cache 快速翻转），指示器保持挂载、旋转不中断——不确定态进度条一旦被
 * 销毁重建，旋转就会从 0° 重启，视觉上即是卡顿。
 *
 * 真正的连续性由「起播前 + 缓冲中」合成单条可见性状态保证（见 [PlayerScreen] 里
 * showLoadingIndicator 的注释），因此这里不需要长延迟；剩下的时间交给淡出动画，
 * 指示器不会在首帧上停留。
 */
private const val LOADING_INDICATOR_HIDE_DELAY_MS = 250L

/** 加载指示器淡入 / 淡出时长（毫秒）：入场要快，出场略慢，避免首帧上「啪」地消失。 */
private const val LOADING_INDICATOR_FADE_IN_MS = 150
private const val LOADING_INDICATOR_FADE_OUT_MS = 180

/**
 * 居中加载圈入场前的静默期（毫秒）。
 *
 * 它解决的是「交接」那一下：手势 HUD 卡片退场要 170ms，如果大圈在卡片刚开始淡出的
 * 同一帧就淡入，两个直径差 3 倍、位置差半个卡片的圈会在屏幕上共存几十毫秒，看起来
 * 像卡片里又长出一个圈。延后 120ms 让卡片先走到接近透明，交接就读成「卡片收 → 加载
 * 接管」的先后关系。
 *
 * 顺带把「瞬间抖一下缓冲」「本地文件 seek 秒回」这类极短等待也挡在门外：不足 120ms 的
 * 等待本来就不该闪一个圈。
 */
private const val LOADING_INDICATOR_ENTER_DELAY_MS = 120

/**
 * 居中加载圈转一整圈的时长（毫秒），与 M3 不确定态的 1333ms 保持一致。
 *
 * 角度不靠 `rememberInfiniteTransition` 累积，而是由帧时钟取模得到（见
 * [rememberSpinPhase]），所以这个周期只决定转速，不决定「从哪一角度开始」。
 */
private const val LOADING_SPIN_PERIOD_MS = 1333L

/** 控件层淡入 / 淡出时长（毫秒）：自动收起、点按收起、起播完成后的收起共用同一条过渡。 */
private const val CONTROLS_FADE_IN_MS = 120
private const val CONTROLS_FADE_OUT_MS = 140

/** 加载指示器补上说明文案的延迟（毫秒）：前几秒保持纯转圈，避免一闪而过的提示。 */
private const val LOADING_HINT_DELAY_MS = 3_000L

/** 加载指示器升级出「重试 / 退出」的二次延迟（毫秒，累计约 12s）。 */
private const val LOADING_STUCK_DELAY_MS = 9_000L

/**
 * 手势 seek 松手后，居中加载圈的静默期（毫秒）。
 *
 * 卡片是松手就收的（见 `PlayerGestureHandler.settleCenterHud`），画面则要等播放器跳到
 * 新位置并解出首帧——局域网实测 350ms 上下。这点空窗不值得一个 64dp 的圈：它出现在
 * 一次刚结束的拖动之后，看起来就是「卡片没了、圈闪了一下」。超过静默期还没回来，
 * 才说明这次 seek 真的变成了缓冲等待。
 */
private const val SEEK_LOADING_GRACE_MS = 450L

/** 加载指示器的阶段：静默转圈 → 文案说明 → 兜底操作。 */
private enum class PlayerLoadingStage { ACTIVE, SLOW, STUCK }

/**
 * 阶段 5：播放器界面（Compose 化）。
 *
 * 结构：
 * - [PlayerView] 通过 AndroidView 全屏渲染（factory 只创建一次，update 里绑定/解绑 player）；
 * - 覆盖层全部为 Compose：手势层、控件栏、播放信息/选集面板、锁屏、跳过分段、加载圈；
 * - 平台逻辑保留：`PlayerFullscreenHelper`（沉浸式）、`SmartOrientationListener`（方向）、
 *   PiP 经 [PlaybackController] 由 MainActivity 的 onUserLeaveHint 桥接；
 * - MpvPlayer 的 SurfaceView attach 与 AssSubtitleView 逻辑不变（同一个 PlayerView 实例）。
 */
/**
 * 播放失败的落地状态。
 *
 * 保留原始播放请求，重试时按同样的参数（含移动网络码率上限）再走一遍，
 * 不需要用户退回网页重新点一次播放。
 */
internal class PlaybackFailure(
    val messageRes: Int,
    val request: PlaybackRequest,
    val maxStreamingBitrateOverride: Int?,
)

/**
 * 自动隐藏计时器的观察输入：当前是否该计时，以及最近一次用户交互的序号。
 *
 * 两个字段一起作为 [snapshotFlow] 的输出，[interactionTick] 变化即重置倒计时；
 * 计时条件本身变化（菜单打开、手指按下、暂停……）则取消倒计时。
 */
private data class AutoHideSignal(
    val eligible: Boolean,
    val interactionTick: Int,
)

@Composable
fun PlayerScreen(
    onClose: () -> Unit,
    backDispatcher: BackNavigationDispatcher,
    viewModel: PlayerViewModel = viewModel(),
    compareViewModel: FrameCompareViewModel = viewModel(),
    playbackLauncher: PlaybackLauncher = koinInject(),
    playbackController: PlaybackController = koinInject(),
    appPreferences: AppPreferences = koinInject(),
    qualityOptionsProvider: QualityOptionsProvider = koinInject(),
    assHandler: AssHandler = koinInject(),
    snackbarController: SnackbarController = koinInject(),
    webappFunctionChannel: WebappFunctionChannel = koinInject(),
) {
    val context = LocalContext.current
    // MainActivity 为 ComponentActivity；PiP 监听注册 API 在 androidx ComponentActivity 上
    val activity = context as ComponentActivity
    val window = activity.window
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // ViewModel state
    val player by viewModel.player.observeAsState()
    val playerState by viewModel.playerState.observeAsState()
    val mediaSource by viewModel.queueManager.currentMediaSource.observeAsState()
    val decoderType by viewModel.decoderType.observeAsState()
    val detectedDecoderType by viewModel.detectedDecoderType.observeAsState()
    val transcodeReasons by viewModel.transcodeReasons.observeAsState()

    // 播放进度 state：media3 官方 Compose 实现，替代原先手写的 200ms while(delay) 轮询。
    // 库内部按媒体时钟调度（播放 200ms tick / 暂停 1s / 非 READY 不调度），
    // 并监听 seek、时长、播放态等事件立即重排，无需本屏维护轮询协程。
    //
    // 注意：这里只创建 state 对象，不读取 currentPositionMs / durationMs。
    // 这三个值每 200ms 变一次，若在本屏顶层读取，整个 PlayerScreen（包括视频 AndroidView、
    // 手势层、浮层）都会跟着 5Hz 重组；读取点下沉到 PlayerProgressRow 后，tick 只重组
    // 进度行，控件隐藏时甚至没有任何观察者。
    val isTranscoding = mediaSource?.playMethod == PlayMethod.TRANSCODE

    val progressState = rememberProgressStateWithTickInterval(
        player = player,
        tickIntervalMs = POSITION_TICK_INTERVAL_MS,
    )

    // UI state
    val controlsVisibleState = remember { mutableStateOf(true) }
    val controlsVisible by controlsVisibleState
    /**
     * 交互信号：控件层上每发生一次触摸就自增。
     *
     * 只在事件回调里写、在协程里读（见下方的自动隐藏计时）。若在组合期读取（例如当成
     * `LaunchedEffect` 的 key），用户每按一下屏幕都会让整个播放器界面重组一次，而它
     * 的语义仅仅是「重置一个计时器」。
     */
    val interactionTick = remember { mutableIntStateOf(0) }
    // 手指是否还按在控件层上：按住期间不隐藏，抬手后重新计时。
    val touchActiveState = remember { mutableStateOf(false) }
    val touchActive by touchActiveState
    // 自动隐藏时长由用户决定（3s / 5s / 10s / 永不），不再写死。
    val controlsTimeoutMs by appPreferences.controlsTimeoutFlow
        .collectAsState(initial = appPreferences.controlsTimeoutMs)
    // 控件布局（经典 / 精简）：低频，只在设置里切换时变化。
    val playerControlsLayout by appPreferences.playerControlsLayoutFlow
        .collectAsState(initial = appPreferences.playerControlsLayout)
    var locked by remember { mutableStateOf(false) }
    /**
     * 播放失败的落地状态。非 null 时播放器停在原位显示错误卡片，而不是
     * "toast 一句然后被踢回网页"——后者让用户看不到原因，也没有重试入口。
     */
    val playbackFailureState = remember { mutableStateOf<PlaybackFailure?>(null) }
    var playbackFailure by playbackFailureState
    var unlockButtonVisible by remember { mutableStateOf(false) }
    // 面板状态留在屏幕（remember + MutableState），抽出去的只是互斥与返回仲裁规则。
    // 需要「值」的地方才用 `val x by xState`；要下沉读取点的地方（如菜单展开状态）直接传 State。
    val expandedMenuState = remember { mutableStateOf<PlayerMenuType?>(null) }
    val infoPanelVisibleState = remember { mutableStateOf(false) }
    // mpv configuration comparison panel; only reachable while the mpv engine is playing and the
    // user keeps the entry enabled.
    val compareVisibleState = remember { mutableStateOf(false) }
    val mpvCompareEntryEnabled by appPreferences.mpvShowCompareEntryFlow
        .collectAsState(initial = appPreferences.mpvShowCompareEntry)
    val episodePickerVisibleState = remember { mutableStateOf(false) }
    val panels = remember {
        PlayerPanelArbitration(
            infoVisible = infoPanelVisibleState,
            episodeVisible = episodePickerVisibleState,
            compareVisible = compareVisibleState,
            menu = expandedMenuState,
        )
    }
    val isFullscreenState = remember { mutableStateOf(false) }
    var isFullscreen by isFullscreenState
    var gestureSurfaceSize by remember { mutableStateOf(IntSize.Zero) }
    val isPlayingState = remember { mutableStateOf(false) }
    var isPlaying by isPlayingState
    var scrubPositionMs by remember { mutableStateOf<Long?>(null) }
    // 拖动状态只关心「有没有在拖」：直接读 scrubPositionMs 会让整个屏幕在拖动时跟着
    // 每个触摸事件重组，用派生态把订阅收窄成布尔值（开始/结束各触发一次）。
    val isScrubbing by remember { derivedStateOf { scrubPositionMs != null } }
    // 松手后正在生效的 seek 目标位置：进度 state 的位置追上目标（或超时）后置空
    var pendingSeekPositionMs by remember { mutableStateOf<Long?>(null) }
    val pipModeState = remember { mutableStateOf(activity.isInPictureInPictureMode) }
    var pipMode by pipModeState
    val subtitlesEnabledState = remember { mutableStateOf(false) }
    var subtitlesEnabled by subtitlesEnabledState
    var episodeItemMap by remember { mutableStateOf<Map<UUID, BaseItemDto>?>(null) }
    var episodeItemsLoaded by remember { mutableStateOf(false) }
    var unlockHideJob by remember { mutableStateOf<Job?>(null) }
    // 移动网络播放确认：蜂窝网络下待用户选择的播放请求；非空时展示确认弹窗且尚未开始播放。
    val pendingMobileDataRequestState = remember { mutableStateOf<PlaybackRequest?>(null) }
    var pendingMobileDataRequest by pendingMobileDataRequestState

    val playerViewHolder = remember { arrayOfNulls<PlayerView>(1) }
    val trickplayHelper = remember(context) { TrickplayHelper(context) }
    val orientationListener = remember(activity) { SmartOrientationListener(activity) }
    val playerFullscreenHelper = remember(window) { PlayerFullscreenHelper(window) }
    val audioManager = remember(context) { context.getSystemService(android.media.AudioManager::class.java)!! }

    // region helpers

    // 控件显隐状态机（show / hide / toggle、单击去抖、延过一个双击窗口再显示、
    // 交互信号与按压状态）已搬到 PlayerControlsVisibility；这里只留薄封装，调用点不变。
    val controlsVisibility = remember {
        PlayerControlsVisibility(
            visible = controlsVisibleState,
            interactionTick = interactionTick,
            touchActive = touchActiveState,
            scope = scope,
            doubleTapTimeoutMs = Constants.PLAYER_DOUBLE_TAP_TIMEOUT_MS,
            toggleDebounceMs = Constants.CONTROLS_TOGGLE_DEBOUNCE_MS,
        )
    }

    fun cancelPendingControlsShow() = controlsVisibility.cancelPendingShow()
    fun showControls() = controlsVisibility.show()
    fun toggleControls() = controlsVisibility.toggle()

    // 读屏/开关控制开启时，控件栏与解锁入口都不自动收起：这类用户需要沿着可聚焦节点
    // 逐项浏览，几秒后把目标从手指底下抽走等于让他们重新摸索一遍。
    val accessibilityManager = remember(context) {
        context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    }
    fun isScreenReaderActive(): Boolean =
        accessibilityManager?.let { it.isEnabled && it.isTouchExplorationEnabled } == true

    // Set while the screen is being closed, so the "player == null" auto-close effect does
    // not dismiss the (newly started) player again right after it was closed.
    val closingSoon = remember { mutableStateOf(false) }

    // Set once a player instance has been attached during this session. The player starts
    // out null while the playback request is resolved, so "player == null" only means
    // "playback ended" after a player has existed to end.
    val playbackStartedState = remember { mutableStateOf(false) }
    var playbackStarted by playbackStartedState

    // Set (once) when this session is over, either because the user left the screen or
    // because playback ended on its own. Guards every other effect from running again and
    // keeps the closing paths idempotent.
    val playbackEnded = remember { mutableStateOf(false) }

    // 加载指示器。三段时间线：
    // - 起播前（还在向服务端要播放信息，mediaSource 仍为空）立刻显示：此前这段时间
    //   只有一块黑屏，网络慢时用户完全不知道应用在做什么；
    // - 缓冲态沿用滞回（见 LOADING_INDICATOR_HIDE_DELAY_MS），mpv 状态机按
    //   ExoPlayer 语义修复后仍可能出现的 READY 闪烁不会让转圈反复重启；
    // - 3s 后补一句说明，12s 仍未就绪给「重试 / 退出」——长时间卡在网络上时，
    //   用户不必靠猜，也不用退出重进才能重来。
    //
    // 关键：可见性由**一条**状态驱动，把「起播前」「播放器还没就绪」「缓冲中」合成同一个
    // 等待区间。之前几段各自驱动、最后 OR 起来，媒体源解析完成（preparingPlayback 立刻变假）
    // 到播放器真正进入 BUFFERING 之间存在一段空档（播放器正在创建 / 处于 IDLE）：指示器被
    // 销毁后马上重建，CircularProgressIndicator 的不确定态动画从 0° 重新开始——用户看到的
    // 就是「转圈突然跳一下」。合成之后这条空档不存在，同一个指示器一路转到首帧。
    val isBuffering = playerState == Player.STATE_BUFFERING
    val preparingPlayback = mediaSource == null && playbackFailure == null &&
        pendingMobileDataRequest == null && !closingSoon.value && !playbackEnded.value
    val waitingForPlayback = playbackFailure == null &&
        pendingMobileDataRequest == null &&
        !closingSoon.value && !playbackEnded.value &&
        (
            mediaSource == null ||
                isBuffering ||
                playerState == null ||
                playerState == Player.STATE_IDLE
            )

    var showLoadingIndicator by remember { mutableStateOf(true) }
    // 每次重试自增，让下面的计时序列从头开始
    var loadingAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(waitingForPlayback, loadingAttempt) {
        if (waitingForPlayback) {
            showLoadingIndicator = true
        } else {
            delay(LOADING_INDICATOR_HIDE_DELAY_MS)
            showLoadingIndicator = false
        }
    }

    // 手势 seek 松手后的一小段里不弹居中加载圈。
    //
    // 松手即收的手势卡片让开之后，画面还有 300–400ms 才回来（局域网实测 ≈350ms）。这段
    // 空窗里弹一个 64dp 的圈，读起来就是「卡片刚收、圈又闪一下」，比它要解释的那点等待
    // 更扎眼。静默期结束时再看一眼**真实**的等待态（waitingForPlayback，不带滞回）：
    // 画面已经回来就整段略过；还在等，才说明这次 seek 真的变成了缓冲，交给加载态
    // （它自带说明与重试）。
    //
    // 注意判据不能用 showLoadingIndicator：它比真实等待多挂 250ms（防抖），静默期结束时
    // 它还没落下去，圈会在画面恢复之后才冒出来。
    var gestureSeekCount by remember { mutableIntStateOf(0) }
    var seekGraceActive by remember { mutableStateOf(false) }
    // 静默期里「真实等待」没出现（画面其实已经回来了），而滞回还挂着 showLoadingIndicator：
    // 静默期一到，这行就会让圈凭空再冒一次 —— 「seek 之后圈闪一下」的另一半成因。记住
    // 这次被按掉的事实，直到滞回窗口走完（showLoadingIndicator 落下去）为止都不许补显示。
    // 真正的缓冲（waitingForPlayback 变真）不受它影响，照常显示。
    var suppressedDuringGrace by remember { mutableStateOf(false) }
    LaunchedEffect(gestureSeekCount) {
        if (gestureSeekCount == 0) return@LaunchedEffect
        seekGraceActive = true
        suppressedDuringGrace = false
        delay(SEEK_LOADING_GRACE_MS)
        seekGraceActive = false
    }
    LaunchedEffect(seekGraceActive, waitingForPlayback, showLoadingIndicator) {
        when {
            !showLoadingIndicator -> suppressedDuringGrace = false
            seekGraceActive && !waitingForPlayback -> suppressedDuringGrace = true
        }
    }
    val loadingOverlayVisible = showLoadingIndicator &&
        (waitingForPlayback || (!seekGraceActive && !suppressedDuringGrace))

    var loadingStage by remember { mutableStateOf(PlayerLoadingStage.ACTIVE) }
    LaunchedEffect(showLoadingIndicator, preparingPlayback, loadingAttempt) {
        loadingStage = PlayerLoadingStage.ACTIVE
        if (!showLoadingIndicator) return@LaunchedEffect
        delay(LOADING_HINT_DELAY_MS)
        loadingStage = PlayerLoadingStage.SLOW
        delay(LOADING_STUCK_DELAY_MS)
        loadingStage = PlayerLoadingStage.STUCK
    }

    // 控件层的 actions 只在首次组合时创建（见下方 remember），内部的 closePlayer() 会
    // 捕获当次组合的 onClose 参数。onClose 来自调用方，可能随上级重组换实例，
    // 用 rememberUpdatedState 保证事件触发时读到的是最新引用。
    val currentOnClose = rememberUpdatedState(onClose)

    // 会话规则（起播 / 关闭 / PiP / 方向 / 亮度）已搬到 PlayerSessionCoordinator。
    // 状态仍是本屏的 remember，副作用也仍挂在本屏的组合生命周期上；这里只组装一次。
    val sessionState = remember {
        PlayerSessionState(
            closingSoon = closingSoon,
            playbackEnded = playbackEnded,
            playbackStarted = playbackStartedState,
            pipMode = pipModeState,
            isPlaying = isPlayingState,
            isFullscreen = isFullscreenState,
            subtitlesEnabled = subtitlesEnabledState,
            playbackFailure = playbackFailureState,
            pendingMobileDataRequest = pendingMobileDataRequestState,
        )
    }
    val session = remember(activity) {
        PlayerSessionCoordinator(
            viewModel = viewModel,
            activity = activity,
            window = window,
            appPreferences = appPreferences,
            playbackLauncher = playbackLauncher,
            playerFullscreenHelper = playerFullscreenHelper,
            orientationListener = orientationListener,
            trickplayHelper = trickplayHelper,
            webappFunctionChannel = webappFunctionChannel,
            playerViewHolder = playerViewHolder,
            state = sessionState,
            onClose = currentOnClose,
        )
    }

    // 所有退出路径共用 session 里的同一条关闭规则，避免前台服务在 UI 后面继续播放。
    fun closePlayer() = session.closePlayer()

    fun hideUnlockButton() {
        unlockHideJob?.cancel()
        unlockButtonVisible = false
    }

    fun peekUnlockButton() {
        unlockHideJob?.cancel()
        unlockButtonVisible = true
        if (isScreenReaderActive()) return
        // 解锁按钮跟随同一个「自动隐藏」设置：选了「永不隐藏」的人，锁定后也不该被抽走
        // 唯一的出口。
        val timeout = controlsTimeoutMs
        if (timeout <= 0) return
        unlockHideJob = scope.launch {
            delay(timeout.toLong())
            unlockButtonVisible = false
        }
    }

    fun lockScreen() {
        locked = true
        controlsVisibility.setVisible(false)
        orientationListener.disable()
        activity.lockOrientation()
        peekUnlockButton()
        // 锁定后控件与解锁按钮都会按超时消失；没有任何提示时用户会以为应用卡死或触控失灵。
        snackbarController.show(
            context.getString(R.string.playback_locked_hint),
            duration = SnackbarDuration.Long,
        )
    }

    fun unlockScreen() {
        locked = false
        hideUnlockButton()
        if (activity.isAutoRotateOn()) {
            activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        orientationListener.enable()
        showControls()
    }

    fun isLandscapeOrientation(): Boolean = session.isLandscapeOrientation()

    // endregion

    // region effects

    suspend fun startPlayback(request: PlaybackRequest, maxStreamingBitrateOverride: Int?) =
        session.startPlayback(request, maxStreamingBitrateOverride)

    // Handle playback options and start playback (once per composition).
    // The ViewModel lives in the activity's store, so it outlives this screen; the player
    // does not (see closePlayer). Every session therefore has to build its own player -
    // the old per-fragment ViewModel did that from its lifecycle observer, and dropping it
    // is what left the second playback of a session without a player.
    LaunchedEffect(Unit) { session.resolveInitialPlayback() }

    // Automatically close the screen when playback ended, unless we're in PiP mode.
    LaunchedEffect(player) { session.onPlayerChanged(player) }

    // 播放过程中的运行期错误（解码失败、断流等）：走全局 Snackbar，可回溯、可复制，
    // 也不再与播放器底栏抢位置。断流这类「链路好了就能继续看」的错误附带重试动作，
    // 让用户不必退出播放器再重进（重进还会丢掉当前进度）。
    val errorObserver = remember(viewModel) {
        Observer<PlayerUiError> { error ->
            val safeMessage = error.message.ifEmpty {
                context.getString(R.string.player_error_unspecific_exception)
            }
            if (error.retryable) {
                snackbarController.show(
                    text = safeMessage,
                    actionLabel = context.getString(R.string.retry),
                    duration = SnackbarDuration.Long,
                    action = viewModel::retryPlayback,
                )
            } else {
                snackbarController.showLong(safeMessage)
            }
        }
    }
    DisposableEffect(viewModel, errorObserver, lifecycleOwner) {
        viewModel.error.observe(lifecycleOwner, errorObserver)
        onDispose { viewModel.error.removeObserver(errorObserver) }
    }

    // Remember brightness setting on player start
    LaunchedEffect(Unit) { session.rememberBrightness() }

    // 播放态事件驱动：官方 ProgressState 只含进度三要素，不含 isPlaying。
    // 原先它由 200ms 位置轮询顺带读取（暂停也空转），改为 Player.Listener 回调，
    // 同时驱动播放/暂停图标与屏幕常亮。
    DisposableEffect(player) {
        val currentPlayer = player
        if (currentPlayer == null) {
            session.onIsPlayingChanged(false)
            onDispose { }
        } else {
            session.onIsPlayingChanged(currentPlayer.isPlaying)
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    session.onIsPlayingChanged(playing)
                }
            }
            currentPlayer.addListener(listener)
            onDispose { currentPlayer.removeListener(listener) }
        }
    }
    LaunchedEffect(isPlaying) { session.applyKeepScreenOn() }

    // Queue item changes: update fullscreen state, trickplay, menus and subtitle state
    LaunchedEffect(mediaSource) { session.onMediaSourceChanged(mediaSource) }

    // Keep the fullscreen state in sync with the window insets (also covers transient
    // system-bar reveals), mirroring the old OnApplyWindowInsetsListener on the fragment root
    DisposableEffect(playerFullscreenHelper) {
        val listener = androidx.core.view.OnApplyWindowInsetsListener { _, insets ->
            session.onWindowInsetsChanged(insets)
        }
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView, listener)
        onDispose { ViewCompat.setOnApplyWindowInsetsListener(window.decorView, null) }
    }

    // Orientation / lifecycle: orientation listener, fullscreen on resume, close when stopped
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> session.onLifecycleEvent(event) }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Configuration changes (orientation) are handled below, once the gesture
    // handler exists (zoom mode has to be refreshed with the new orientation).

    // Picture-in-Picture mode changes
    DisposableEffect(Unit) {
        val listener = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { info ->
            session.onPictureInPictureModeChanged(info.isInPictureInPictureMode)
            if (info.isInPictureInPictureMode) {
                controlsVisibility.setVisible(false)
                panels.closeAll()
                hideUnlockButton()
            }
        }
        activity.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity.removeOnPictureInPictureModeChangedListener(listener) }
    }

    // Bridge onUserLeaveHint (Home/Recents) into PiP
    DisposableEffect(playbackController) {
        playbackController.onUserLeaveHint = { session.enterPictureInPicture() }
        onDispose { playbackController.onUserLeaveHint = null }
    }

    // Reset window state when leaving the player (equivalent of the old onDestroy), and make
    // sure playback is stopped even when the screen is dismissed without going through
    // closePlayer() (e.g. a server switch pops the web route while the overlay is open).
    // The player itself is torn down here too: a player that outlives its session would be
    // reused by the next one, still bound to the media source it was left with.
    DisposableEffect(Unit) {
        onDispose { session.onSessionDispose() }
    }

    // Controls auto-hide
    // 拖动进度条期间（scrubPositionMs != null）不自动隐藏：控件栏消失会中断 scrub，
    // 导致 DefaultTimeBar 被释放、onScrubStop 丢失，松手后无法 seek。
    //
    // 隐藏规则（按用户反馈重做）：
    // - 暂停时不隐藏 —— 暂停就是在读信息/做选择，此时抽走控件是干扰；
    // - 手指按在控件上时不隐藏 —— 只「重置计时」不够，按住超过计时长度照样会消失；
    // - 时长为 0 表示永不隐藏，完全交给用户的意愿；
    // - 菜单/面板/拖动进度条期间不隐藏（原有规则）。
    //
    // 这些抑制条件与「最近一次交互」全部由 snapshotFlow 在协程里观察，组合期一个都不读：
    // 否则按下/抬起手指、每拖一下进度条、开关一次菜单，都会让整个播放器界面（含视频
    // AndroidView 与两侧控件栏）重组一遍——而它们的作用只是「重置一个倒计时」。
    fun isControlsSuppressed(): Boolean = panels.hasOpenPanel || isScrubbing || touchActive

    LaunchedEffect(controlsTimeoutMs) {
        val timeout = controlsTimeoutMs
        if (timeout <= 0) return@LaunchedEffect
        snapshotFlow {
            AutoHideSignal(
                eligible = controlsVisible && !isControlsSuppressed() && isPlaying &&
                    !isScreenReaderActive(),
                interactionTick = interactionTick.intValue,
            )
        }.collectLatest { signal ->
            if (!signal.eligible) return@collectLatest
            delay(timeout.toLong())
            controlsVisibility.setVisible(false)
        }
    }

    // 起播完成即收起控件（每次会话只做一次）。
    //
    // 起播阶段控件是挂着的（用户需要知道「正在做什么」），一旦首帧出来、缓冲结束，
    // 画面本身才是主角 —— 这时候再让控件占满一个自动隐藏时长纯属干等。播放器类应用的
    // 通行做法是「加载完成 = 让出画面」。
    //
    // 只在本次会话第一次真正播起来时触发：中途缓冲（网络抖动）结束时，若用户正开着菜单
    // 或在看进度，收起控件反而是干扰。
    //
    // 抑制条件在协程里现读（不走 composition），触摸与菜单开关不再触发本屏重组。
    var initialLoadFinished by remember { mutableStateOf(false) }
    LaunchedEffect(showLoadingIndicator, isPlaying) {
        if (initialLoadFinished || showLoadingIndicator || !isPlaying) return@LaunchedEffect
        initialLoadFinished = true
        val timeout = controlsTimeoutMs
        if (controlsVisible && !isControlsSuppressed() && timeout > 0 && !isScreenReaderActive()) {
            controlsVisibility.setVisible(false)
        }
    }

    // Seek target hold-off: after a scrub-seek the progress bar keeps showing the target
    // position until the player's reported position reaches it. The official progress state
    // refreshes on POSITION_DISCONTINUITY, but mpv still reports the pre-seek time-pos until
    // the seek is actually applied, so handing control back immediately made the bar snap
    // back to the seek origin before jumping to the target again. The timeout is a safety
    // net so a seek that never settles cannot pin the bar forever.
    LaunchedEffect(pendingSeekPositionMs) {
        val target = pendingSeekPositionMs ?: return@LaunchedEffect
        withTimeoutOrNull(SEEK_UI_SETTLE_TIMEOUT_MS) {
            // 直接读官方 snapshot state：局部别名 positionMs 是普通 Long，
            // 在 lambda 中只会捕获当次组合的值，无法驱动 flow。
            snapshotFlow { progressState.currentPositionMs }.first { position ->
                abs(position - target) <= Constants.SEEK_POSITION_SETTLE_EPSILON_MS
            }
        }
        pendingSeekPositionMs = null
    }

    // endregion

    // region derived state

    // getName walks the item's metadata on every call, and the position tick
    // recomposes ~5x/second. The name only depends on the media source, so it is
    // computed once per source instead of per tick.
    val title = remember(mediaSource) { mediaSource?.getName(context).orEmpty() }
    val chapters = mediaSource?.item?.chapters
    val hasChapters = !chapters.isNullOrEmpty()
    // 队列改为订阅快照：切集 / 展开整季都会推新快照，UI 自动重组，
    // 不再依赖「普通 var + 把它们塞进 remember key」的补丁写法。
    val queueSnapshot by viewModel.queueManager.queueState.collectAsStateWithLifecycle()
    val queueSize = queueSnapshot.size
    val currentQueueIndex = queueSnapshot.index
    val videoStream = mediaSource?.selectedVideoStream
    val subtitleStreams = mediaSource?.subtitleStreams.orEmpty()
    val maxStreamingBitrate = (mediaSource as? RemoteJellyfinMediaSource)?.maxStreamingBitrate
    val effectiveDecoder = decoderType ?: detectedDecoderType

    val infoModel = rememberPlaybackInfoModel(
        mediaSource = mediaSource,
        player = player,
        decoderType = effectiveDecoder,
        appPreferences = appPreferences,
        transcodeReasons = transcodeReasons.orEmpty(),
    )

    // 「播放信息」项自带状态：用户最关心的是画面有没有被服务端重新编码，直连也明确写出来。
    val playbackStatusLabel = formatPlayMethodLabel(
        playMethod = mediaSource?.playMethod,
        directPlayLabel = stringResource(R.string.playback_info_play_method_direct_play),
        directStreamLabel = stringResource(R.string.playback_info_play_method_direct_stream),
        transcodeLabel = stringResource(R.string.playback_info_play_method_transcode),
    )

    val volumeTextFormat = stringResource(R.string.gesture_overlay_volume)
    val brightnessTextFormat = stringResource(R.string.gesture_overlay_brightness)
    val autoLabel = stringResource(R.string.menu_item_auto)
    val noneLabel = stringResource(R.string.menu_item_none)
    val hardwareLabel = stringResource(R.string.menu_item_hardware_decoding)
    val softwareLabel = stringResource(R.string.menu_item_software_decoding)

    // 选中轨由 TrackSelectionSnapshot 发布；读取快照即建立订阅，切轨后菜单选中态
    // 立刻刷新，不再需要把当前选中轨塞进 remember 的 key。列表很短，按快照直接算。
    val trackSelection = rememberTrackSelection(mediaSource)
    val audioTracks = mediaSource?.let { source ->
        val selected = trackSelection?.audioStream ?: source.audioStreams.firstOrNull()
        source.audioStreams.map { stream ->
            AudioTrackItem(
                index = stream.index,
                title = formatStreamTitle(stream.displayTitle, stream.language, stream.codec),
                selected = stream === selected,
            )
        }
    }.orEmpty()

    val subtitleTracks = mediaSource?.let { source ->
        buildList {
            add(
                SubtitleTrackItem(
                    index = -1,
                    title = noneLabel,
                    selected = trackSelection?.subtitleStream == null,
                ),
            )
            source.subtitleStreams.forEach { stream ->
                add(
                    SubtitleTrackItem(
                        index = stream.index,
                        title = formatStreamTitle(stream.displayTitle, stream.language, stream.codec),
                        selected = stream === trackSelection?.subtitleStream,
                    ),
                )
            }
        }
    }.orEmpty()

    val currentSpeed = player?.playbackParameters?.speed ?: 1f
    val speeds = remember(currentSpeed) {
        SPEED_MENU_STEPS.map { step -> SpeedItem(speed = step, selected = step == currentSpeed) }
    }

    val qualities = remember(mediaSource, maxStreamingBitrate, autoLabel) {
        val source = mediaSource
        if (source is RemoteJellyfinMediaSource) {
            // MediaStream 来自外部模块（jellyfin-sdk），公开属性无法智能转换，先取局部值
            val width = source.selectedVideoStream?.width
            val height = source.selectedVideoStream?.height
            if (width != null && height != null) {
                val options = qualityOptionsProvider.getApplicableQualityOptions(width, height)
                val selectedBitrate = maxStreamingBitrate?.takeIf { bitrate ->
                    options.any { option -> option.bitrate == bitrate }
                } ?: 0
                options.map { option ->
                    QualityItem(
                        bitrate = option.bitrate,
                        title = formatQualityTitle(option.maxHeight, option.bitrate, autoLabel),
                        selected = option.bitrate == selectedBitrate,
                    )
                }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
    }

    val decoders = remember(effectiveDecoder, hardwareLabel, softwareLabel) {
        DecoderType.values().map { type ->
            DecoderItem(
                type = type,
                title = decoderLabel(type, hardwareLabel, softwareLabel),
                selected = type == effectiveDecoder,
            )
        }
    }

    // ids 进 key：expandQueueToSeason 整体替换队列时 index 可能不变，只靠 index
    // 会让选集列表停留在旧队列；队列 id 也从同一个快照取，保证与 index 同源。
    val episodeItems = remember(episodeItemMap, currentQueueIndex, queueSnapshot.ids) {
        episodeItemMap?.let { map ->
            buildEpisodePickerItems(
                queueIds = queueSnapshot.ids,
                items = map,
                selectedPosition = currentQueueIndex,
            )
        }
    }

    // endregion

    // region insets

    val configuration = LocalConfiguration.current

    // 横屏恒为全屏（见 [updateFullscreenState]）。系统栏的隐藏是异步的：隐藏动画跑完、
    // insets 回调到达之前，isFullscreen 仍是 false。布局若跟着它走，竖屏切横屏后的头几帧
    // 里，画面和控件层都会按"系统栏还在"缩进一圈，看上去就是没铺满；而它是否出现，
    // 取决于旋转前是否已经处于沉浸模式，所以是"有几率"。横屏的留白因此只认刘海 ——
    // 这恰好等于系统栏隐藏完成后的结果。
    val isLandscapeConfiguration = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val systemBarsPadding = WindowInsets.systemBars.asPaddingValues()

    // 刘海留白。PaddingValues 没有 equals 实现，每次重组新建实例会破坏 Compose 的跳过逻辑
    // （位置轮询每秒触发约 5 次重组），按像素值 remember 复用同一个实例。
    val cutoutLeft = with(density) { WindowInsets.displayCutout.getLeft(density, layoutDirection) }
    val cutoutTop = with(density) { WindowInsets.displayCutout.getTop(density) }
    val cutoutRight = with(density) { WindowInsets.displayCutout.getRight(density, layoutDirection) }
    val cutoutBottom = with(density) { WindowInsets.displayCutout.getBottom(density) }
    val cutoutPadding = remember(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom) {
        PaddingValues(
            start = with(density) { cutoutLeft.toDp() },
            top = with(density) { cutoutTop.toDp() },
            end = with(density) { cutoutRight.toDp() },
            bottom = with(density) { cutoutBottom.toDp() },
        )
    }

    val controlsPadding = when {
        // 横屏不等系统栏真正隐藏：见上面的说明。
        isLandscapeConfiguration -> cutoutPadding
        isFullscreen -> {
            // 竖屏下的全屏（竖屏视频、或用户手动进入）：系统栏可能被临时划出，
            // 因此取系统栏与刘海的最大值，控件不会压到临时栏下面。
            val systemBars = WindowInsets.systemBars
            val barsLeft = with(density) { systemBars.getLeft(density, layoutDirection) }
            val barsTop = with(density) { systemBars.getTop(density) }
            val barsRight = with(density) { systemBars.getRight(density, layoutDirection) }
            val barsBottom = with(density) { systemBars.getBottom(density) }
            remember(
                cutoutLeft,
                cutoutTop,
                cutoutRight,
                cutoutBottom,
                barsLeft,
                barsTop,
                barsRight,
                barsBottom,
            ) {
                PaddingValues(
                    start = with(density) { max(cutoutLeft, barsLeft).toDp() },
                    top = with(density) { max(cutoutTop, barsTop).toDp() },
                    end = with(density) { max(cutoutRight, barsRight).toDp() },
                    bottom = with(density) { max(cutoutBottom, barsBottom).toDp() },
                )
            }
        }
        else -> systemBarsPadding
    }
    // The gesture surface is padded by the system bars unless we're in fullscreen, where it goes
    // edge to edge. The video surface deliberately does not follow this any more - see the
    // AndroidView below.
    val playerViewPadding =
        if (isLandscapeConfiguration || isFullscreen) PaddingValues(0.dp) else systemBarsPadding

    // endregion

    // region gesture handler

    val exclusionSizeVerticalPx = with(density) {
        Constants.SWIPE_GESTURE_EXCLUSION_SIZE_VERTICAL.dp.roundToPx()
    }
    val exclusionSizeHorizontalPx = with(density) {
        Constants.SWIPE_GESTURE_EXCLUSION_SIZE_HORIZONTAL.dp.roundToPx()
    }

    val gestureHandler = rememberPlayerGestureHandler(
        appPreferences = appPreferences,
        audioManager = audioManager,
        window = window,
        sizeProvider = { gestureSurfaceSize },
        volumeTextFormat = volumeTextFormat,
        brightnessTextFormat = brightnessTextFormat,
        isLandscape = { isLandscapeOrientation() },
        isLocked = { locked },
        getPlayer = { viewModel.playerOrNull },
        onToggleControls = { toggleControls() },
        onPeekUnlockButton = { peekUnlockButton() },
        onTogglePlayPause = { viewModel.togglePlayPause() },
        onSeekTo = { position ->
            // 只有手势 seek 走这里：先按一次「刚松手」的节拍，居中加载圈在接下来的一小段
            // 里让位（见 SEEK_LOADING_GRACE_MS）。进度条拖动、双击跳转不在此列——那些
            // 场景没有卡片要收，等待本来就该照常显示。
            gestureSeekCount++
            viewModel.seekTo(position)
        },
        onFastForward = { viewModel.fastForward() },
        onRewind = { viewModel.rewind() },
        onPressSpeedUp = { pressing ->
            viewModel.setPressSpeedUp(pressing, Constants.HOLD_SPEEDUP_MULTIPLIER)
        },
        onZoomChanged = { enabled ->
            playerViewHolder[0]?.resizeMode = if (enabled) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        },
        // 双击只做「跳转 / 暂停」这两件事：不再顺手把控件弹出来。以前每次双击都会
        // showControls()，控件可见时用户的第一次单击又只会把控件收起——于是「双击暂停」
        // 需要三下才生效。双击时顺手收起控件（画面让位给反馈图标），语义才对。
        // 控件隐藏时，第一击刚挂起的「稍后显示控件」也必须一并取消，否则它会在双击结束后
        // 约一个双击窗口自己弹出来——那正是「双击会呼出控件」的来源。
        onHideControls = { controlsVisibility.hide() },
        // 双击的第二击按下时，第一击挂起的「稍后显示控件」立刻作废（见 toggleControls）。
        onSecondTapStarted = { controlsVisibility.cancelPendingShow() },
        // 双击跳转量与快进/快退按钮共用服务端下发的步长，文案必须反映真实值，
        // 否则用户会以为自己跳的是固定 10 秒。
        seekStepLabel = { forward ->
            val seconds = viewModel.seekStepMs(forward) / 1000
            context.getString(
                if (forward) R.string.playback_seek_forward_step else R.string.playback_seek_back_step,
                seconds,
            )
        },
        exclusionSizeVerticalPx = exclusionSizeVerticalPx,
        exclusionSizeHorizontalPx = exclusionSizeHorizontalPx,
    )

    // endregion

    // Configuration changes (orientation): fullscreen state + zoom mode
    LaunchedEffect(configuration.orientation) {
        session.updateFullscreenState(configuration)
        gestureHandler.handleConfiguration()
    }

    // 系统返回与顶栏返回箭头共用这一套语义（见 PlayerControlsActions.onBack）：
    // 先关面板/菜单；锁屏时把解锁按钮叫出来；否则退出播放器。
    //
    // 「收起控件」不再由返回键承担：点画面就能收起，让返回键兼职收控件会让
    // 「按一次收控件、再按一次退出」和顶栏箭头「按一次退出」变成两套答案，
    // 用户无法预测同一个返回动作为什么结果不同。
    fun handlePlayerBack() {
        // 分支顺序与互斥规则搬进 PlayerPanelArbitration；本屏只提供锁屏与退出的具体动作。
        panels.handleBack(
            locked = locked,
            onPeekUnlock = ::peekUnlockButton,
            onClose = ::closePlayer,
        )
    }

    // 返回键交给宿主（唯一的仲裁点）派发，本屏只声明"按下返回时怎么处理"。
    backDispatcher.RegisterBackHandler { handlePlayerBack() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Video surface
        AndroidView(
            factory = { viewContext ->
                // 从 use_controller=false 的布局 inflate（见 view_player_surface.xml）：
                // 控件层是 Compose 悬浮层，用 PlayerView(context) 构造再事后关掉控制器，
                // 那套 exo_player_control_view 的 View 树早就建好了，白付一次初始化。
                val playerView = LayoutInflater.from(viewContext)
                    .inflate(R.layout.view_player_surface, null, false) as PlayerView
                playerView.apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    // Mirror the renderer setup: the subtitle view is only needed when this
                    // playback session actually renders SSA/ASS locally, and the device profile
                    // guarantees the server does not burn them in when that is the case.
                    if (appPreferences.resolveExoPlayerDirectPlayAss(isVideoTranscoding = isTranscoding)) {
                        subtitleView?.addView(AssSubtitleView(viewContext, assHandler))
                    }
                    playerViewHolder[0] = this
                }
            },
            // Only rebind when the player instance actually changes. `update` runs on *every*
            // recomposition - the position poll alone recomposes this screen ~5x/s - and
            // PlayerView.setPlayer() unconditionally calls clearVideoSurfaceView() followed by
            // setVideoSurfaceView() (see media3's PlayerView.setPlayer). For an ExoPlayer that
            // is a cheap no-op, but MpvPlayer implements the pair as
            // removeCallback()/addCallback() on the SurfaceHolder, which destroys and recreates
            // the platform Surface - and with it mpv's video output - every time. The audio
            // track is unaffected, so playback keeps running with a black picture.
            // Binding per player instance keeps that teardown to the one time it is meant to
            // happen.
            update = { playerView ->
                if (playerView.player !== player) playerView.player = player
            },
            onRelease = { playerView ->
                playerView.player = null
                playerView.subtitleView?.removeAllViews()
                playerViewHolder[0] = null
                // The video output is a SurfaceView: it punches a hole into the window and is
                // composited from its own SurfaceControl, outside the WebView's layer. Both
                // the hole and the Surface are only reclaimed by the *next* window traversal,
                // and a removal that happens while one is already running has its
                // requestLayout dropped by ViewRootImpl - the hole then stays on screen,
                // covered by an empty Surface, so returning to the (still alive) WebView
                // shows a black page until a touch forces another redraw. Ask for one more
                // traversal after the view is gone, which also repaints the WebView that was
                // sitting underneath the hole.
                forceWindowRedraw(window)
            },
            // The video surface always goes edge to edge, portrait included - playerViewPadding is
            // deliberately not applied here. mpv letterboxes the picture itself (a 16:9 film is
            // rendered as 1080x607 inside whatever surface it is given) and the window behind it
            // is black, so the inset bought no visual difference - but it did cost a second video
            // output rebuild per rotation: the system bars come back a few hundred milliseconds
            // *after* the window has resized, so the inset changed - and resized the surface -
            // again. Measured on the emulator, landscape -> portrait tore mpv's output down four
            // times in two bursts, the second one 523ms late. Full bleed leaves the window resize
            // as the only trigger, so a rotation is one size change.
            modifier = Modifier.fillMaxSize(),
        )

        // Double tap seek ripple. Sits below the gesture layer and does not take part in
        // gesture handling.
        SeekRippleLayer(
            handler = gestureHandler,
            modifier = Modifier
                .matchParentSize()
                .padding(playerViewPadding),
        )

        // Gesture layer (brightness/volume/seek/double tap/long press/zoom)
        GestureOverlay(
            handler = gestureHandler,
            onSurfaceSizeChanged = { size -> gestureSurfaceSize = size },
            modifier = Modifier
                .matchParentSize()
                .padding(playerViewPadding),
        )

        // Overlay layer for the unlock entry. Uses the same content padding as the controls so
        // a landscape display cutout cannot clip the only way out of the locked state.
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(controlsPadding),
        ) {
            // Unlock screen button
            AnimatedVisibility(
                visible = unlockButtonVisible,
                enter = fadeIn(tween(CONTROLS_FADE_IN_MS)) +
                    scaleIn(tween(CONTROLS_FADE_IN_MS), initialScale = 0.94f),
                exit = fadeOut(tween(CONTROLS_FADE_OUT_MS)) +
                    scaleOut(tween(CONTROLS_FADE_OUT_MS), targetScale = 0.96f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(start = 12.dp, top = 48.dp, end = 12.dp),
            ) {
                // 只画一个图标时用户要猜「这是不是解锁」；带上文字，并与其他浮层共用玻璃卡片。
                Row(
                    modifier = Modifier
                        .playerGlass(RoundedCornerShape(12.dp))
                        // 让按下的 ripple 也止步于圆角，而不是在圆角外面露出一圈方形水波
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { unlockScreen() }
                        // 20dp 图标加上下 12dp 内边距只有 44dp，补到 48dp 最小触控目标。
                        // 顺序必须是 heightIn 在外、padding 在内，否则 48dp 是内容高度、再加 24 会变成 72。
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_screen_unlock_white_24dp),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = PlayerGlassIconTint,
                    )
                    Text(
                        text = stringResource(R.string.playback_unlock_screen),
                        color = PlayerGlassTextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // Controls
        // 控件层：整层淡入淡出。自动收起、点按收起、起播完成后的收起共用同一条
        // 过渡，不再是「一帧之内整层消失/出现」。
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(CONTROLS_FADE_IN_MS)),
            exit = fadeOut(tween(CONTROLS_FADE_OUT_MS)),
            modifier = Modifier.matchParentSize(),
        ) {
            // 回调实例只建一次：内部捕获的都是 remember 的 MutableState 委托与稳定对象，
            // 在事件真正触发时读到的仍是最新值。若每次重组都新建 actions，控件层所有子
            // Composable 的入参都会"变"，进度 tick 就能穿透整棵控件树。
            val controlsActions = remember {
                PlayerControlsActions(
                    // 与系统返回同语义：面板/锁屏优先，最后才是退出播放。
                    onBack = { handlePlayerBack() },
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onPrevious = { viewModel.skipToPrevious() },
                    onNext = { viewModel.skipToNext() },
                    onPreviousChapter = { viewModel.previousChapter() },
                    onNextChapter = { viewModel.nextChapter() },
                    onLockScreen = { lockScreen() },
                    onAudioTrackSelected = { index ->
                        scope.launch {
                            viewModel.trackSelectionHelper.selectAudioTrack(index)
                        }
                    },
                    onSubtitleTrackSelected = { index ->
                        scope.launch {
                            if (viewModel.trackSelectionHelper.selectSubtitleTrack(index)) {
                                subtitlesEnabled = index >= 0
                            }
                        }
                    },
                    onSpeedSelected = { speed -> viewModel.setPlaybackSpeed(speed) },
                    onQualitySelected = { bitrate ->
                        scope.launch { viewModel.changeBitrate(bitrate) }
                    },
                    onDecoderSelected = { type -> viewModel.updateDecoderType(type) },
                    onShowInfo = { panels.toggleInfo() },
                    onShowCompare = { panels.toggleCompare() },
                    onShowEpisodes = {
                        panels.toggleEpisodes {
                            if (!episodeItemsLoaded) {
                                episodeItemsLoaded = true
                                scope.launch {
                                    episodeItemMap = viewModel.queueManager.getQueueItemMap()
                                }
                            }
                        }
                    },
                    onToggleFullscreen = {
                        // 读当前媒体源而不是组合时捕获的 videoStream：这个回调在控件显示期间
                        // 只会创建一次（remember），捕获值会停留在旧队列项上。
                        val videoTrack = viewModel.mediaSourceOrNull?.selectedVideoStream
                        if (videoTrack == null || videoTrack.isLandscape) {
                            val current = activity.resources.configuration.orientation
                            activity.requestedOrientation = when (current) {
                                Configuration.ORIENTATION_PORTRAIT ->
                                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            }
                            // No need to call playerFullscreenHelper in this case,
                            // since the configuration change triggers updateFullscreenState.
                        } else {
                            playerFullscreenHelper.toggleFullscreen()
                        }
                    },
                    onMenuExpand = { menu ->
                        val wasExpanded = panels.expandMenu(menu)
                        if (wasExpanded && menu == null && !AndroidVersion.isAtLeastR) {
                            session.updateFullscreenState(activity.resources.configuration)
                        }
                    },
                    onScrubStart = {
                        // 记录 scrub 起点，拖动期间位置文本显示 scrub 位置。
                        // 直接问播放器的实时位置：这里不再有 200ms tick 驱动的组合局部变量。
                        scrubPositionMs = viewModel.playerOrNull?.currentPosition
                            ?: progressState.currentPositionMs
                        showControls()
                    },
                    onScrubMove = { position ->
                        scrubPositionMs = position
                        trickplayHelper.onScrubMove(position)
                    },
                    onScrubStop = { position ->
                        scrubPositionMs = null
                        // 松手后执行 seek（旧版仅展示 trickplay，遗漏了 seek）
                        viewModel.seekTo(position)
                        trickplayHelper.onScrubStop()
                        // 进度条继续显示目标位置直到播放器上报位置追上：seek 生效前
                        // 位置上仍是旧值，直接置空会让进度条先跳回 seek 起点、再跳到目标。
                        pendingSeekPositionMs = position
                    },
                    // 只重置自动隐藏计时，不改变可见性：能走到这里说明控件本来就是可见的，
                    // 而空白处单击要能把它收起——旧的 showControls() 会在收起后立刻又弹回来。
                    onUserInteraction = { controlsVisibility.onUserInteraction() },
                    onTouchActiveChanged = { active -> controlsVisibility.setTouchActive(active) },
                )
            }
            PlayerControls(
                state = PlayerControlsState(
                    title = title,
                    isFullscreen = isFullscreen,
                    hasChapters = hasChapters,
                    hasNext = viewModel.queueManager.hasNext(),
                    queueSize = queueSize,
                    currentQueueIndex = currentQueueIndex,
                    subtitleCount = subtitleStreams.size,
                    subtitlesEnabled = subtitlesEnabled,
                    qualityAvailable = mediaSource is RemoteJellyfinMediaSource,
                    isPlaying = isPlaying,
                    playbackStatusLabel = playbackStatusLabel,
                    mpvCompareEnabled = mpvCompareEntryEnabled && player is MpvPlayer,
                    // 与下面 onToggleFullscreen 的判定保持一致：横屏（或未知）视频走转屏，
                    // 竖屏视频才是沉浸式切换。
                    rotatesOnFullscreen = videoStream == null || videoStream.isLandscape,
                    layout = playerControlsLayout,
                    // 精简布局按真实屏幕方向分两套底排，不能用 isFullscreen：竖屏视频点
                    // 「全屏」走沉浸式，屏幕仍是竖屏（见 PlayerControlsState.isLandscapeConfiguration）。
                    isLandscapeConfiguration = isLandscapeConfiguration,
                    // 加载等待期间中央那排按钮让位给转圈（见 PlayerControlsState.loading）。
                    loading = showLoadingIndicator,
                ),
                menus = PlayerMenusState(
                    // 传 State 本身：读取点下沉到真正显示菜单的 TopBar / BottomBar，
                    // 开关菜单不再让这一整个屏幕重组（见 PlayerMenusState.expanded）。
                    expanded = expandedMenuState,
                    audioTracks = audioTracks,
                    subtitleTracks = subtitleTracks,
                    speeds = speeds,
                    qualities = qualities,
                    decoders = decoders,
                ),
                actions = controlsActions,
                // 进度行自己读取 200ms tick / scrub / trickplay / 章节状态：这些高频值
                // 不进 PlayerControlsState。读取点还要再下沉一层（见 PlayerProgressSlot）：
                // 这个 lambda 不是 restartable 的，在 lambda 体内读状态会让整条控件栏
                // 一起重组——写上值在这里、读取在更里层，才算真正隔离。
                progress = {
                    PlayerProgressSlot(
                        progressState = progressState,
                        trickplayHelper = trickplayHelper,
                        chapterMarkingsFlow = viewModel.chapterMarkings,
                        scrubPositionMs = { scrubPositionMs },
                        pendingSeekPositionMs = { pendingSeekPositionMs },
                        actions = controlsActions,
                    )
                },
                gestureHandler = gestureHandler,
                // 刘海/系统栏只作用于顶栏与底栏，遮罩、点击区域和中央控件排仍铺满整屏
                // （见 PlayerControls 的 contentPadding 说明）。
                contentPadding = controlsPadding,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 手势反馈指示器（亮度/音量、横向 seek、长按倍速角标）。
        // 画在控件层之上：控件可见时滑动 seek / 调亮度音量已经可用（空白处的手势层），
        // 指示器若留在控件层下面，会被上下渐变压暗、被中央按钮盖住。
        GestureIndicatorsOverlay(
            handler = gestureHandler,
            modifier = Modifier
                .matchParentSize()
                .padding(playerViewPadding),
        )

        // Skip media segment button
        // 画在控件层之上：控件可见时，控件层的空白点击层会先吃掉按下事件，按钮放在下面
        // 就会被判成"点了没反应"——先收控件，再点才生效。位置在底栏上方，不与任何
        // 常驻按钮或进度条重叠。
        //
        // 锁定屏幕时隐藏：锁定就是为了防止误触，跳过分段同样是"会改变播放位置"的操作，
        // 不该在锁定后还能点。内边距与控件层一致（横屏只避刘海），免得被右侧刘海裁掉。
        //
        // 单独抽成一个 Composable：它订阅的「当前分段」状态每秒都会更新，若在 PlayerScreen
        // 顶层收集，播放中每秒都会整屏重组一次。
        SkipMediaSegmentLayer(
            viewModel = viewModel,
            controlsPadding = controlsPadding,
            locked = locked,
        )

        // Loading indicator - a Material3 spinner restyled to be thick enough to read at
        // this size and deliberately polished: 6dp stroke, 24%-alpha track, rounded caps.
        //
        // Visibility is driven by the single continuous state above, NOT by the raw
        // buffering state: mpv's state machine now follows ExoPlayer semantics (READY only
        // once playback can actually proceed), and the synthesised state absorbs any
        // residual flicker - disposing and recreating the indicator restarts its rotation
        // from 0 degrees, which is exactly what made it stutter.
        //
        // The fade keeps the unmount off-screen: the spinner leaves as a fade instead of
        // disappearing between two frames, so handing over to the first video frame reads
        // as one motion rather than a jump.
        //
        // 画在控件层之上：超时后的「重试 / 退出」必须始终可点 —— 控件可见时，控件层的
        // 空白点击层会覆盖整屏，这一块若在下面就点不到，画面也会被底部按钮压住。
        //
        // 刻意不加任何 inset padding：转圈、视频画面、中央播放键三者共用整屏几何中心。
        // 旧版这里用 systemBarsPadding —— 横屏系统栏隐藏是异步的（见上方 insets 注释），
        // 头几帧侧边导航栏 insets 左右不对称会把转圈一起推偏；竖屏时 top/bottom 不对称
        // 同样会让它与已改为整屏居中的播放键错开。文案与按钮都在屏幕中部，够不到系统栏。
        PlayerLoadingOverlay(
            // 静默期里只认真实的等待态：已经因为缓冲亮着圈的话不按掉（那会闪一次），
            // 只是「刚松手、画面还在路上」这一小段不新增；静默期结束后也不补显示
            // （见 suppressedDuringGrace）。
            visible = loadingOverlayVisible,
            // 传函数而不是 Boolean：手势拖动期间 seekIndicator 每个触摸事件都会变，在
            // PlayerScreen 顶层读它会把整屏（控件栏、面板、AndroidView 的 update lambda）
            // 按手势帧率一起重组；读取点留在浮层自己的作用域里（同 PlayerProgressSlot）。
            seekHudVisible = { gestureHandler.seekIndicator != null },
            loadingStage = loadingStage,
            preparingPlayback = preparingPlayback,
            onRetry = {
                loadingAttempt++
                viewModel.retryPlayback()
            },
            onExit = { closePlayer() },
        )

        // 播放失败卡片：盖住控件栏（此时也点不动它们），只留「重试 / 返回」两条出路。
        playbackFailure?.let { failure ->
            PlaybackErrorCard(
                message = stringResource(failure.messageRes),
                onRetry = {
                    playbackFailure = null
                    scope.launch {
                        startPlayback(failure.request, failure.maxStreamingBitrateOverride)
                    }
                },
                onExit = { closePlayer() },
            )
        }

        // Panels are drawn last so they stay above the controls layer: their cards must not
        // be covered by the title bar / control bar. Their own bounds match the controls
        // layer, so the bars on top of them keep working (the requirement is "the video
        // info card sits above the play button layer").
        // 读取点下沉到 PanelSlot 里：`if (infoPanelVisible)` 写在这个上千行的组合作用域中，
        // 一次开关面板就要整屏重组（实测那一帧 UI 线程 260ms 级）。Slot 只重组自己。
        PanelSlot(visible = infoPanelVisibleState) {
            PlaybackInfoPanel(
                model = infoModel,
                onDismiss = { panels.dismissInfo() },
                onCopy = {
                    val title = context.getString(R.string.playback_info_title)
                    val text = infoModel.toPlainText(title)
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText(title, text))
                    snackbarController.show(context.getString(R.string.playback_info_copied))
                },
                controlsBounds = controlsPadding,
            )
        }

        PanelSlot(visible = compareVisibleState) {
            InPlayerCompareOverlay(
                viewModel = viewModel,
                compareViewModel = compareViewModel,
                // The comparison renders the frame at the size the video is actually drawn at, in
                // pixels. The surface view is that size; the screen in dp is not.
                viewportSize = {
                    val surfaceView = playerViewHolder[0]?.videoSurfaceView
                    if (surfaceView == null) {
                        IntSize.Zero
                    } else {
                        IntSize(surfaceView.width, surfaceView.height)
                    }
                },
                onDismiss = { panels.dismissCompare() },
            )
        }

        PanelSlot(visible = episodePickerVisibleState) {
            EpisodePickerPanel(
                currentIndex = currentQueueIndex,
                queueSize = queueSize,
                items = episodeItems,
                onSelect = { position -> viewModel.selectQueueItem(position) },
                onDismiss = { panels.dismissEpisodes() },
                controlsBounds = controlsPadding,
            )
        }

        // 移动网络播放确认：默认推荐低码率播放，也可选择继续原画质或取消（退出播放器返回网页）。
        pendingMobileDataRequest?.let { request ->
            val mobileDataBitrate = appPreferences.mobileDataMaxBitrate
            // 每次弹窗都从未勾选开始，不沿用上一次的选择。
            var dontAskAgain by remember(request) { mutableStateOf(false) }
            val qualityLabel = stringResource(
                when (mobileDataBitrate) {
                    Constants.MOBILE_DATA_BITRATE_480P -> R.string.mobile_data_bitrate_480p
                    Constants.MOBILE_DATA_BITRATE_1080P -> R.string.mobile_data_bitrate_1080p
                    else -> R.string.mobile_data_bitrate_720p
                },
            )
            Dialog(
                // 三个选项都是「是否开始播放」的明确决策：误触外部或按返回不应等同于取消播放。
                onDismissRequest = {},
                properties = DialogProperties(
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false,
                ),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 420.dp),
                ) {
                    Column(modifier = Modifier.padding(24.dp)) {
                        Text(
                            text = stringResource(R.string.mobile_data_playback_dialog_title),
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = stringResource(
                                R.string.mobile_data_playback_dialog_message,
                                qualityLabel,
                                formatDataPerMinute(mobileDataBitrate),
                            ),
                            modifier = Modifier.padding(top = 12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        // 「不再提示」写回设置里的同一个开关，而不是只在本次弹窗里藏起来：
                        // 设置页还能再打开，用户下次遇到时也有据可查。
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .clickable { dontAskAgain = !dontAskAgain },
                        ) {
                            Checkbox(
                                checked = dontAskAgain,
                                onCheckedChange = null,
                            )
                            Text(
                                text = stringResource(R.string.mobile_data_playback_dont_ask_again),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        // 竖排按钮：三个 TextButton 平铺时看起来同等重要，窄屏还会换行挤压。
                        Button(
                            onClick = {
                                pendingMobileDataRequest = null
                                if (dontAskAgain) appPreferences.mobileDataPlaybackPrompt = false
                                scope.launch { startPlayback(request, mobileDataBitrate) }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 24.dp),
                        ) {
                            Text(stringResource(R.string.mobile_data_playback_play_low_bitrate))
                        }
                        OutlinedButton(
                            onClick = {
                                pendingMobileDataRequest = null
                                if (dontAskAgain) appPreferences.mobileDataPlaybackPrompt = false
                                scope.launch { startPlayback(request, null) }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                        ) {
                            Text(stringResource(R.string.mobile_data_playback_play_original))
                        }
                        TextButton(
                            onClick = {
                                pendingMobileDataRequest = null
                                closePlayer()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                        ) {
                            Text(stringResource(R.string.mobile_data_playback_cancel))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 加载浮层：转圈 + 阶段说明 + 兜底操作。
 *
 * 单独成一个 Composable 不是为了拆文件，而是为了隔离 [PlayerGestureHandler.seekIndicator]
 * 这条高频状态：手势拖动期间它每个触摸事件都会变一次，若在 [PlayerScreen] 顶层读它，
 * 整屏（控件栏、各面板、视频 AndroidView 的 update lambda）都会按手势帧率跟着重组。
 * [seekHudVisible] 因此以函数形式传入，读取发生在这一层自己的作用域里；不可见时根本
 * 不调用它，也就不会订阅这条状态。同类处理见 [PlayerProgressSlot]。
 *
 * @param seekHudVisible 手势 seek 的 HUD 卡片是否还开着（只在拖动期间为真）。开着时
 *   画面中央已被那块卡片占住，64dp 的圈再压上去会叠成一团；这里让位，等卡片淡出之后
 *   再按自己的节奏出现（入场另有静默期，见 LOADING_INDICATOR_ENTER_DELAY_MS）。
 */
@Composable
private fun BoxScope.PlayerLoadingOverlay(
    visible: Boolean,
    seekHudVisible: () -> Boolean,
    loadingStage: PlayerLoadingStage,
    preparingPlayback: Boolean,
    onRetry: () -> Unit,
    onExit: () -> Unit,
) {
    // 画在控件层之上：超时后的「重试 / 退出」必须始终可点 —— 控件可见时，控件层的
    // 空白点击层会覆盖整屏，这一块若在下面就点不到，画面也会被底部按钮压住。
    Box(modifier = Modifier.matchParentSize()) {
        AnimatedVisibility(
            visible = visible && !seekHudVisible(),
            // 入场自带一段静默期：既挡掉极短等待的闪烁，也让「从手势卡片接管」这一下
            // 有先后关系，不与卡片的 170ms 退场叠在一起（见 LOADING_INDICATOR_ENTER_DELAY_MS）。
            enter = fadeIn(
                tween(LOADING_INDICATOR_FADE_IN_MS, delayMillis = LOADING_INDICATOR_ENTER_DELAY_MS),
            ),
            exit = fadeOut(tween(LOADING_INDICATOR_FADE_OUT_MS)),
            modifier = Modifier.fillMaxSize(),
        ) {
            val indicatorColor = MaterialTheme.colorScheme.primary
                // 转圈锚定在画面正中，说明文案与按钮在它下方展开。
                // 如果把它们放进同一个居中的 Column，每多一行整列就被顶高一截（3s 的
                // 文案一次、12s 的按钮再一次），画面中心的转圈反而在"加载"过程中不断上移，
                // 与上一轮"起播不跳变"的目标相悖。
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    PlayerLoadingSpinner(
                        color = indicatorColor,
                        modifier = Modifier.align(Alignment.Center),
                    )
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = maxHeight / 2 + 44.dp)
                        .widthIn(max = 320.dp)
                        .padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AnimatedVisibility(
                        visible = loadingStage != PlayerLoadingStage.ACTIVE,
                        enter = fadeIn(tween(LOADING_INDICATOR_FADE_IN_MS)),
                        exit = fadeOut(tween(LOADING_INDICATOR_FADE_OUT_MS)),
                    ) {
                        // 与手势 HUD / 跳过按钮同一套玻璃语言：加载期间首帧可能已经
                        // 上屏，纯半透明底衬在亮画面上会糊成一片。
                        val hintShape = RoundedCornerShape(10.dp)
                        Text(
                            text = stringResource(
                                when {
                                    loadingStage == PlayerLoadingStage.STUCK ->
                                        R.string.player_loading_check_network
                                    preparingPlayback -> R.string.player_loading_preparing
                                    else -> R.string.player_loading_buffering
                                },
                            ),
                            color = PlayerGlassTextPrimary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                // 读屏用户看不到转圈：阶段文案变化要让 TalkBack 播报出来，
                                // 否则整个加载过程在他们的耳朵里是静默的。
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .playerGlass(hintShape, shadowElevation = 0.dp)
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    AnimatedVisibility(
                        visible = loadingStage == PlayerLoadingStage.STUCK,
                        enter = fadeIn(tween(LOADING_INDICATOR_FADE_IN_MS)),
                        exit = fadeOut(tween(LOADING_INDICATOR_FADE_OUT_MS)),
                    ) {
                        val actionShape = RoundedCornerShape(12.dp)
                        Row(
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .playerGlass(actionShape)
                                // 两个按钮的 ripple 都在卡片边缘，不裁剪会露出圆角外的方角水波。
                                .clip(actionShape)
                                .padding(horizontal = 4.dp),
                        ) {
                            // 起播阶段（还没有播放器/媒体源）没有可"续播"的位置，
                            // 重试只会重复同一条网络请求，不如直接退出回网页重新点播；
                            // 缓冲阶段走 viewModel 的重试链路，从当前位置重载媒体源。
                            if (!preparingPlayback) {
                                TextButton(onClick = onRetry) {
                                    Text(
                                        text = stringResource(R.string.retry),
                                        color = PlayerGlassTextPrimary,
                                    )
                                }
                            }
                            TextButton(onClick = onExit) {
                                Text(
                                    text = stringResource(R.string.player_loading_exit),
                                    color = PlayerGlassTextPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 居中加载圈的旋转相位（0f..1f，走满一圈回到 0f）。
 *
 * 相位是**帧时钟的纯函数**，不是挂在某个 Composable 上的 `rememberInfiniteTransition`。
 * 这一点是「seek 之后圈重置一下」的根治点：mpv 在一次 seek 里给出的是
 * SEEK(BUFFERING) → PLAYBACK_RESTART(READY) → paused-for-cache(BUFFERING) 这样的状态抖动，
 * 滞回窗口（[LOADING_INDICATOR_HIDE_DELAY_MS]）一过，指示器就被 [AnimatedVisibility]
 * 摘掉再重建 —— M3 的不确定态动画存在 Composable 自己的 remember 里，重建即从 0° 重新
 * 开始，用户看到的就是转圈突然跳回起点。改成取模之后，转到哪一角度只取决于「现在是第几
 * 毫秒」，与何时挂载无关，重建多少次都不会跳。
 *
 * 循环只在指示器挂载期间跑（不在屏幕上时整段不组合），不会在后台空转帧。
 */
@Composable
private fun rememberSpinPhase(periodMs: Long): State<Float> {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(periodMs) {
        // 先在 Long 上取模再转 Float：帧时钟的纳秒值开机久了会到 1e12 量级，直接转 Float
        // 只剩几十毫秒的精度，转起来会一格一格地跳。
        val periodNanos = periodMs * 1_000_000L
        while (true) {
            withFrameNanos { now ->
                phase.floatValue = (now % periodNanos).toFloat() / periodNanos.toFloat()
            }
        }
    }
    return phase
}

/**
 * 居中加载圈：6dp 圆头描边 + 24% 底环，观感对齐 M3 的 `CircularProgressIndicator`。
 *
 * 之所以不用 M3 那一个：它的旋转相位绑在自身的 Composable 生命周期上，被销毁重建就会从
 * 0° 重启（见 [rememberSpinPhase]）。这里自己画，相位来自帧时钟，任何时候接手都是连续的。
 */
@Composable
private fun PlayerLoadingSpinner(
    color: Color,
    modifier: Modifier = Modifier,
    diameter: Dp = 64.dp,
    strokeWidth: Dp = 6.dp,
) {
    val phase = rememberSpinPhase(LOADING_SPIN_PERIOD_MS)
    Canvas(modifier = modifier.size(diameter)) {
        val stroke = strokeWidth.toPx()
        val arcSize = Size(size.width - stroke, size.height - stroke)
        val topLeft = Offset(stroke / 2f, stroke / 2f)
        val style = Stroke(width = stroke, cap = StrokeCap.Round)
        // 底环：亮画面上也看得出圈在哪（与原先 trackColor = 24% alpha 一致）。
        drawArc(
            color = color.copy(alpha = 0.24f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = style,
        )
        // 弧长在一个周期里按余弦在 ~29°..~259° 之间涨落，旋转角线性走满一圈 —— 与 M3
        // 关键帧的观感接近，但相位连续。
        val p = phase.value
        val sweep = 360f * (0.4f - 0.32f * cos(2f * PI.toFloat() * p))
        drawArc(
            color = color,
            startAngle = -90f + p * 360f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = style,
        )
    }
}

/**
 * 跳过分段按钮层。
 *
 * 单独成一个 Composable 是为了隔离「当前分段」这条每秒更新的状态流：它的变化只应
 * 重组按钮本身，而不是把整块播放器画面（含视频 AndroidView）一起重组。
 */
@Composable
private fun SkipMediaSegmentLayer(
    viewModel: PlayerViewModel,
    controlsPadding: PaddingValues,
    locked: Boolean,
) {
    val activeSkipSegment by viewModel.activeAskToSkipSegment.collectAsStateWithLifecycle()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(controlsPadding),
    ) {
        AnimatedVisibility(
            visible = activeSkipSegment != null && !locked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 96.dp),
        ) {
            val segment: MediaSegmentDto? = activeSkipSegment
            val shape = RoundedCornerShape(12.dp)
            // 整块 48dp 高都可点：之前只有文字本身可点，18sp 的「跳过」实际
            // 触控高度约 34dp，低于最小触控目标。
            Box(
                modifier = Modifier
                    .playerGlass(shape)
                    .clip(shape)
                    .clickable(role = Role.Button) {
                        segment?.let { viewModel.skipMediaSegment(it) }
                    }
                    .padding(horizontal = 20.dp)
                    .heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    // 说明跳过的是什么（片头/片尾/…），只写「跳过」时用户不知道
                    // 这一下会跳到哪里。
                    text = stringResource(
                        segment?.let { skipSegmentLabelRes(it.type) } ?: R.string.skip_media_segment,
                    ),
                    color = PlayerGlassTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.2.sp,
                )
            }
        }
    }
}

/**
 * 跳过分段按钮的文案：按分段类型说明将要跳过什么，未知类型回退到通用的「跳过」。
 */
@StringRes
private fun skipSegmentLabelRes(type: MediaSegmentType): Int = when (type) {
    MediaSegmentType.INTRO -> R.string.skip_media_segment_intro
    MediaSegmentType.OUTRO -> R.string.skip_media_segment_outro
    MediaSegmentType.PREVIEW -> R.string.skip_media_segment_preview
    MediaSegmentType.RECAP -> R.string.skip_media_segment_recap
    MediaSegmentType.COMMERCIAL -> R.string.skip_media_segment_commercial
    else -> R.string.skip_media_segment
}

/**
 * 进度行插槽：把高频状态的全部读取收进一个 restartable 的组合作用域。
 *
 * 传给 [PlayerControls] 的 `progress` lambda 不是 restartable 的（编译器只为它生成
 * replace group），在 lambda 体内读快照状态会把失效上报给**外层** [PlayerControls]
 * 的重组作用域：一次 200ms tick、一个拖动触摸事件，重建的就是整条控件栏。读取移到这里
 * 之后，进度条、时间文本与 trickplay 预览的更新只重组这一行；章节标记再下沉一层
 * （见 PlayerControls 的 ChapterMarkingsSlot）。
 */
@Composable
private fun PlayerProgressSlot(
    progressState: ProgressStateWithTickInterval,
    trickplayHelper: TrickplayHelper,
    chapterMarkingsFlow: StateFlow<List<ChapterMarkingState>>,
    scrubPositionMs: () -> Long?,
    pendingSeekPositionMs: () -> Long?,
    actions: PlayerControlsActions,
) {
    // 章节标记以 State 下传而不是在这里读成列表：读取点越深，200ms tick 的重组范围越小
    // （见 PlayerControls 的 ChapterMarkingsSlot）。State 是稳定类型，进度行重组时这一层
    // 可以被跳过。
    val chapterMarkings = chapterMarkingsFlow.collectAsStateWithLifecycle()
    PlayerProgressRow(
        progressState = progressState,
        trickplay = trickplayHelper.state,
        chapterMarkings = chapterMarkings,
        scrubPositionMs = scrubPositionMs(),
        pendingSeekPositionMs = pendingSeekPositionMs(),
        actions = actions,
    )
}

/**
 * 双击 seek 涟漪层：把 [PlayerGestureHandler.ripple] 的读取收进独立的 restartable 作用域。
 *
 * 直接在 [PlayerScreen] 组合期读取时，双击一次会让整个播放器界面重组两次——
 * 包括视频 [AndroidView] 的 update 与其余所有浮层。下沉之后，涟漪的
 * 显示/消失只重组这一层。
 */
@Composable
private fun SeekRippleLayer(
    handler: PlayerGestureHandler,
    modifier: Modifier = Modifier,
) {
    SeekRippleOverlay(
        trigger = handler.ripple,
        onFinished = handler::hideRipple,
        modifier = modifier,
    )
}

/**
 * 在播放器浮层移除后补一次窗口遍历。
 *
 * 视频输出是 SurfaceView：它从窗口里挖洞，由独立 [android.view.SurfaceControl]
 * 直接合成，不经过 WebView 所在的绘制层。洞与 Surface 都要等窗口的**下一次**遍历
 * 才回收；若这次移除正好发生在一次遍历过程中，ViewRootImpl 会丢弃随之而来的
 * requestLayout，洞便留在原处，盖住底下（从未被销毁的）WebView —— 表现就是返回后
 * 全黑，碰一下屏幕触发重绘才恢复。
 *
 * 这里在视图已经离开窗口之后排一次遍历：SurfaceView 的洞被收回，原先被压住的
 * WebView 同时重绘一帧。
 */
private fun forceWindowRedraw(window: Window) {
    val decorView = window.decorView
    // 两次：第一次紧跟移除，覆盖"移除发生在遍历中途、requestLayout 被丢弃"的情况；
    // 第二次稍晚一点，兜住窗口此刻不可见 / 正在转场导致第一次遍历被跳过的情况。
    // 窗口已经干净时两者都只是空转。
    for (delayMs in longArrayOf(0L, WINDOW_REDRAW_RETRY_MS)) {
        decorView.postDelayed({
            decorView.requestLayout()
            decorView.invalidate()
        }, delayMs)
    }
}

/** [forceWindowRedraw] 的二次兜底延迟。 */
private const val WINDOW_REDRAW_RETRY_MS = 80L

/**
 * 订阅当前媒体源的选中轨快照。媒体源为空或尚未加载时返回 null；换集会重新订阅，
 * 首帧直接取 StateFlow 当前值，避免菜单先显示一帧旧选中态。
 */
@Composable
private fun rememberTrackSelection(mediaSource: JellyfinMediaSource?): TrackSelectionSnapshot? {
    val flow = mediaSource?.trackSelection
    return produceState(initialValue = flow?.value, key1 = flow) {
        flow?.collect { value = it }
    }.value
}

/**
 * LiveData → Compose State。
 *
 * lifecycle-runtime-compose 未提供 LiveData 版 `observeAsState`（仅有 Flow 版），
 * 且不引入已废弃的 `runtime-livedata` 工件，这里用 DisposableEffect 自行桥接，
 * 生命周期宿主取当前组合的 [LocalLifecycleOwner]（NavBackStackEntry）。
 */
@Composable
private fun <T> LiveData<T>.observeAsState(): State<T?> {
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = remember { mutableStateOf(value) }
    DisposableEffect(this, lifecycleOwner) {
        val observer = Observer<T> { value -> state.value = value }
        observe(lifecycleOwner, observer)
        onDispose { removeObserver(observer) }
    }
    return state
}

/**
 * 面板占位：把「面板是否可见」的读取下沉到这一层，避免开关面板时整个播放页重组。
 *
 * `if (visible) { HeavyPanel() }` 直接写在 PlayerScreen 里，读取点就落在那个上千行的
 * 组合作用域中 —— 状态一变，整屏连同控件栏、手势层一起重组。改成在独立的 composable
 * 里读，重组范围只剩这里，实测开关延时从 200ms+ 降到一帧的量级。
 *
 * [content] 只在可见时被调用，因此不会为隐藏的面板做任何组合工作。
 */
@Composable
private fun PanelSlot(
    visible: State<Boolean>,
    content: @Composable () -> Unit,
) {
    if (visible.value) content()
}
