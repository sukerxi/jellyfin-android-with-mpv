package org.jellyfin.mobile.ui.screens.player

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import androidx.media3.ui.compose.state.ProgressStateWithTickInterval
import org.jellyfin.mobile.R
import org.jellyfin.mobile.player.ui.ChapterMarkingState
import org.jellyfin.mobile.player.ui.DecoderType
import org.jellyfin.mobile.player.ui.TrickplayState
import org.jellyfin.mobile.settings.PlayerControlsLayout

/**
 * 阶段 5：播放器控件栏（替代 exo_player_control_view.xml 290 行布局与 media3 内置控制器）。
 *
 * 结构：顶部返回 + 标题 + 右上角「更多」、中部播放/上下集/上下章、底部进度区
 * （DefaultTimeBar + 章节标记 + trickplay）与功能按钮行（音轨/字幕/倍速/选集/转屏）。
 */

/** 全屏模态层（对比面板等）用的均匀压暗。 */
val ControlsScrim = Color(0x60000000)

/**
 * 控件层遮罩。
 *
 * 原先是一层平铺的 37.5% 黑：中间的通透度被白白吃掉，而顶部/底部的按钮区又不够暗 ——
 * 纯白图标压在一帧亮画面上时对比度可能低于 3:1。改成上下渐变压暗、中间保持通透：
 * 文字所在的区域更清楚，画面主体几乎不受影响。
 */
private val ControlsScrimBrush = Brush.verticalGradient(
    0.0f to Color(0xB3000000),
    0.20f to Color(0x59000000),
    0.42f to Color(0x00000000),
    0.62f to Color(0x33000000),
    1.0f to Color(0xB3000000),
)
private val ControlsText = Color.White
private val ChapterMarkingWatched = Color(0xFF00A4DC)
private val ChapterMarkingUnwatched = Color(0xFF333333)
private const val MILLIS_PER_SECOND = 1000L

/**
 * 控件栏渲染所需的低频状态。
 *
 * 播放位置 / 时长 / 缓冲、scrub 位置、章节标记与 trickplay 都是高频状态（200ms tick、
 * 拖动时每个触摸事件都会更新），它们不在这个类里：如果跟着控件状态一起在 PlayerScreen
 * 顶层读取，每 200ms 就会触发整个播放器的重组。这些值由 [PlayerProgressRow] 在自己的
 * 组合作用域内读取，只重组进度行本身；控件隐藏时则完全不读、不重组。
 */
data class PlayerControlsState(
    val title: String,
    val isFullscreen: Boolean,
    val hasChapters: Boolean,
    val hasNext: Boolean,
    val queueSize: Int,
    val currentQueueIndex: Int,
    val subtitleCount: Int,
    val subtitlesEnabled: Boolean,
    val qualityAvailable: Boolean,
    val isPlaying: Boolean,
    /**
     * 「播放信息」项要附带的状态标记（转码 / 直接播放 / 直接串流）；null 表示播放方式尚未确定
     * （起播前向服务端要播放信息的这段时间），此时标题保持原文案。
     *
     * 只在切换清晰度或换一集时变化，属于低频状态；计算放在宿主（PlayerScreen）而不是控件层
     * 内部，控件层就只负责渲染，也不必知道 mediaSource 长什么样。
     */
    val playbackStatusLabel: String? = null,
    /** Whether the configuration comparison entry should be offered (mpv engine, not switched off). */
    val mpvCompareEnabled: Boolean = false,
    /**
     * 「全屏」按钮实际会旋转设备（横屏视频），而不是切换沉浸式。文案与角标据此区分，
     * 否则同一个图标在两种视频上做两件事，用户无法预判。
     */
    val rotatesOnFullscreen: Boolean = false,
    /**
     * 控件布局：经典（画面正中一排播放控制）或精简（画面中部留空，播放控制落左下角）。
     *
     * 低频状态：只在设置里切换时变化。
     */
    val layout: PlayerControlsLayout = PlayerControlsLayout.CLASSIC,
    /**
     * 当前是否横屏，**按屏幕方向判定，不是「全屏」状态**。
     *
     * 竖屏视频点「全屏」走的是沉浸式，屏幕仍是竖屏；若用 [isFullscreen] 判定会把竖屏视频
     * 当成横屏，精简布局就会在窄竖屏上摆出横屏那套底排。
     */
    val isLandscapeConfiguration: Boolean = false,
    /**
     * 是否压住画面中央那排按钮（加载等待中，或控件层本身正在收起）。
     *
     * 等待为 true 时隐藏中央那排按钮：加载指示器就画在正中间，两者叠在一起时蓝色圆环会
     * 绕着播放键转，播放键还会在就绪的瞬间从「播放」变成「暂停」——看起来就像指示器
     * 突然跳了一下。让转圈独占画面中心，就绪后再把按钮淡回来。
     *
     * 起播完成会自动收起控件层，那一瞬间也保持隐藏：否则按钮会先淡入、再随整层淡出，
     * 看起来就是「就绪时闪了一下按钮」。
     */
    val loading: Boolean = false,
)

/** 下拉菜单渲染所需的全部状态。 */
data class PlayerMenusState(
    /**
     * 当前展开的菜单。**持有 State 而不是值**：展开状态在点按瞬间才变，若按值传进来，
     * 读取点会落在 PlayerScreen 那个上千行的组合作用域里，一次开关菜单就要整屏重组
     * （实测菜单弹出的那一帧 UI 线程 100ms 以上，手感就是「点了半天才弹、还卡一下」）。
     * 传 State 后只有真正读 `.value` 的菜单本身会重组。
     */
    val expanded: State<PlayerMenuType?>,
    val audioTracks: List<AudioTrackItem>,
    val subtitleTracks: List<SubtitleTrackItem>,
    val speeds: List<SpeedItem>,
    val qualities: List<QualityItem>,
    val decoders: List<DecoderItem>,
)

/** 控件栏交互回调。 */
class PlayerControlsActions(
    val onBack: () -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onPreviousChapter: () -> Unit,
    val onNextChapter: () -> Unit,
    val onLockScreen: () -> Unit,
    val onAudioTrackSelected: (Int) -> Unit,
    val onSubtitleTrackSelected: (Int) -> Unit,
    val onSpeedSelected: (Float) -> Unit,
    val onQualitySelected: (Int?) -> Unit,
    val onDecoderSelected: (DecoderType) -> Unit,
    val onShowInfo: () -> Unit,
    val onShowEpisodes: () -> Unit,
    val onShowCompare: () -> Unit,
    val onToggleFullscreen: () -> Unit,
    val onMenuExpand: (PlayerMenuType?) -> Unit,
    val onScrubStart: () -> Unit,
    val onScrubMove: (Long) -> Unit,
    val onScrubStop: (Long) -> Unit,
    /**
     * 控件层上发生的任意一次触摸。宿主用它重置自动隐藏计时：按下按钮后计时重新开始，
     * 不会出现「刚点完一个菜单，手指还停在屏幕上，控件已经淡出」。
     */
    val onUserInteraction: () -> Unit,
    /**
     * 手指是否仍按在控件层上。
     *
     * 只重置计时是不够的：调进度、拉音量、盯着菜单比较音轨都可能按得久一点，计时器到点
     * 照样把控件（连同正在操作的菜单）收走。按下期间挂起隐藏，抬手后再重新计时。
     */
    val onTouchActiveChanged: (Boolean) -> Unit,
)

/** DefaultTimeBar 的 scrub 监听转发（字段由 SideEffect 保持最新）。 */
private class TimeBarCallbacks {
    var onScrubStart: () -> Unit = {}
    var onScrubMove: (Long) -> Unit = {}
    var onScrubStop: (Long) -> Unit = {}
    var isScrubbing = false

    // 上次真正写进 TimeBar 的值。每个 setter 都会 update() + invalidate()，而暂停时位置、
    // 时长、缓冲都不变，控件可见时这些写入仍会随每次进度重组发生一遍。
    var lastPosition = Long.MIN_VALUE
    var lastDuration = Long.MIN_VALUE
    var lastBuffered = Long.MIN_VALUE
    var lastEnabled: Boolean? = null

    val listener = object : TimeBar.OnScrubListener {
        override fun onScrubStart(timeBar: TimeBar, position: Long) {
            isScrubbing = true
            onScrubStart()
        }

        override fun onScrubMove(timeBar: TimeBar, position: Long) {
            onScrubMove(position)
        }

        override fun onScrubStop(timeBar: TimeBar, position: Long, cancelled: Boolean) {
            isScrubbing = false
            // 让下一次 update 无条件回写位置：拖动/取消期间 TimeBar 内部位置可能与播放器
            // 不一致，去重缓存不能沿用拖动前的值。
            lastPosition = Long.MIN_VALUE
            onScrubStop(position)
        }
    }
}

@Composable
fun PlayerControls(
    state: PlayerControlsState,
    menus: PlayerMenusState,
    actions: PlayerControlsActions,
    /**
     * 进度行插槽。播放位置等高频状态在插槽自己的组合作用域内读取，因此 200ms tick
     * 与拖动只会重组进度行，不会波及上下两条控件栏。
     */
    progress: @Composable () -> Unit,
    /**
     * 空白处的手势处理。与手势层共用同一份实现：控件可见时命中测试只落到控件层，
     * 同级的手势层收不到任何事件（见 [playerGestureInput]）。
     */
    gestureHandler: PlayerGestureHandler,
    /**
     * 边缘控件（顶栏 / 底栏）的安全区（系统栏 / 刘海）。遮罩、空白点击层与中央控件排
     * 都不使用它：横屏时刘海只该把上下两条按钮栏推开，不该让压暗层跟着缩进一条，
     * 更不该把屏幕正中的播放键推离画面中心。
     */
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    // 宿主可能按需重建 actions（切换会话、控件层重新入场），用 rememberUpdatedState 取最新
    // 回调，pointerInput 的 key 保持稳定，避免手势进行中被取消重启。
    val onUserInteraction by rememberUpdatedState(actions.onUserInteraction)
    val onTouchActiveChanged by rememberUpdatedState(actions.onTouchActiveChanged)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ControlsScrimBrush)
            // 非消费型观察者：任何一次按下都算「用户还在操作」，交给宿主重置自动隐藏计时，
            // 并在按住期间挂起隐藏。不用 clickable，避免吞掉下面按钮/进度条的点击。
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    onUserInteraction()
                    onTouchActiveChanged(true)
                    try {
                        // 只等指针全部抬起，不用 waitForUpOrCancellation：后者在「位置变更被
                        // 其他手势消费」时也会返回，而空白处的拖拽手势恰好会消费位置变更——
                        // 那样按住滑动的过程中就会被误判成已抬手，自动隐藏计时恢复，控件可能
                        // 在手势进行到一半时被抽走（拖拽层随之销毁，seek 也不会落地）。
                        var pressed: Boolean
                        do {
                            pressed = awaitPointerEvent().changes.any { it.pressed }
                        } while (pressed)
                        onUserInteraction()
                    } finally {
                        // 控件层可能在被按住期间被移出组合（锁屏 / 进 PiP）而取消本协程，
                        // 「抬手」分支永远走不到：不复位的话 touchActive 会一直为真，
                        // 自动隐藏从此全部被抑制。
                        onTouchActiveChanged(false)
                    }
                }
            },
    ) {
        // 空白处的指针手势：单击收起控件、双击转发给手势处理器，以及横向 seek、
        // 纵向亮度/音量、捏合缩放、长按倍速（与手势层共用 playerGestureInput）。
        //
        // 单独一层、放在所有控件**下面**（同级后绘制者优先命中）：点按钮时事件根本不会到
        // 这里，点空白才由这一层收下。反过来说，这一层绝不能挂在父节点上——detectTapGestures
        // 会 consume 掉 DOWN，父节点的这个 consume 会让子按钮 clickable 的后续事件判定成
        // 「已被消费」而取消，整个控件栏就点不动了（第一版就踩了这个坑）。
        Box(
            modifier = Modifier
                .matchParentSize()
                .playerGestureInput(gestureHandler),
        )

        // 安全区内的边缘控件。外层（遮罩、按下观察者、空白点击层）始终铺满整屏，
        // 所以横屏的刘海只会把顶栏/底栏推开，压暗与可点区域都到边到角。
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(contentPadding),
        ) {
            TopBar(state = state, menus = menus, actions = actions)

            // Bottom: progress row + button bar
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(),
            ) {
                StatusSummary(menus = menus)
                progress()
                BottomBar(state = state, menus = menus, actions = actions)
            }
        }

        // Center controls: previous / previous chapter / play-pause / next chapter / next
        //
        // 只在经典布局下存在。精简布局把这一排整个撤掉：画面中部完全留空，播放暂停与下一集
        // 改由底排最左侧承担（见 [CompactBottomBar]），章节跳转在竖屏收进右上角「更多」。
        //
        // 这一排挂在**没有 padding 的顶层 Box** 上，不能放进上面的安全区 Box：加载转圈
        // 与视频画面都以整屏几何中心为基准，而横屏的 controlsPadding 只避单侧刘海、
        // 左右不对称，Alignment.Center 命中的会是「扣掉刘海后的安全区中心」，播放/暂停
        // 圆底因此相对转圈偏 (start - end) / 2，起播切换时看着像跳了一下。屏幕正中的按钮
        // 物理上够不到边缘的刘海，本来就不需要避让。
        //
        // 加载等待期间整排隐藏：加载指示器就画在正中，叠在一起等于让蓝圈绕着播放键转。
        // 用淡入淡出而不是 if：就绪那一帧整排按钮会凭空出现，与"起播不跳变"的观感相反。
        //
        // 交接按先后顺序走：转圈先退（140ms），按钮稍后再进（100ms 后开始、120ms 淡入），
        // 两个直径相近的圆不在同一帧叠在一起；进入也不再是"准备一好就抢镜"。
        if (state.layout == PlayerControlsLayout.CLASSIC) {
            AnimatedVisibility(
                visible = !state.loading,
                enter = fadeIn(tween(120, delayMillis = 100)),
                exit = fadeOut(tween(60)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerIconButton(
                        onClick = actions.onPrevious,
                        iconRes = R.drawable.ic_skip_previous_black_32dp,
                        contentDescription = stringResource(R.string.playback_previous),
                        backdrop = true,
                    )
                    if (state.hasChapters) {
                        PlayerIconButton(
                            onClick = actions.onPreviousChapter,
                            iconRes = R.drawable.ic_skip_previous_chapter_black_32dp,
                            contentDescription = stringResource(R.string.playback_previous_chapter),
                            backdrop = true,
                        )
                    }
                    PlayerIconButton(
                        onClick = actions.onTogglePlayPause,
                        iconRes = if (state.isPlaying) R.drawable.ic_pause_black_42dp else R.drawable.ic_play_black_42dp,
                        contentDescription = stringResource(
                            if (state.isPlaying) R.string.playback_pause else R.string.playback_play,
                        ),
                        buttonSize = 66.dp,
                        iconSize = 42.dp,
                        backdrop = true,
                    )
                    if (state.hasChapters) {
                        PlayerIconButton(
                            onClick = actions.onNextChapter,
                            iconRes = R.drawable.ic_skip_next_chapter_black_32dp,
                            contentDescription = stringResource(R.string.playback_next_chapter),
                            backdrop = true,
                        )
                    }
                    PlayerIconButton(
                        onClick = actions.onNext,
                        iconRes = R.drawable.ic_skip_next_black_32dp,
                        contentDescription = stringResource(R.string.playback_next),
                        enabled = state.hasNext,
                        backdrop = true,
                    )
                }
            }
        }
    }
}

/**
 * 顶部栏：返回、标题、右上角「更多」。
 *
 * 低频入口（清晰度/解码器/播放信息/对比/锁屏）从底栏收进右上角的菜单，因此底栏只剩
 * 音轨、字幕、倍速、选集、转屏五个高频按钮。菜单锚点就在屏幕右缘，向右展开会直接出屏，
 * 所以菜单宽度固定，并让右缘与按钮右缘对齐。
 */
@Composable
private fun TopBar(
    state: PlayerControlsState,
    menus: PlayerMenusState,
    actions: PlayerControlsActions,
) {
    val qualityLabel = menus.qualities.firstOrNull { it.selected }?.title
    val decoderLabel = menus.decoders.firstOrNull { it.selected }?.title
    // 精简布局的竖屏：底排放不下倍速 / 章节，收进「更多」；横屏底排已有这些入口，
    // 菜单不重复列出 —— 同一个功能出现两次会让人以为是两件不同的事。
    // 「选集」两边都在底排，不进菜单。
    val playbackGroup = if (
        state.layout == PlayerControlsLayout.COMPACT && !state.isLandscapeConfiguration
    ) {
        MoreMenuPlaybackGroup(
            speedLabel = formatSpeedLabel(menus.speeds.firstOrNull { it.selected }?.speed ?: 1f),
            chaptersAvailable = state.hasChapters,
            onOpenSpeed = { actions.onMenuExpand(PlayerMenuType.SPEED) },
            onPreviousChapter = actions.onPreviousChapter,
            onNextChapter = actions.onNextChapter,
        )
    } else {
        null
    }
    val menuWidth = 240.dp
    // 菜单右缘对齐按钮右缘（锚点浮在最右侧，向右展开会出屏）。
    val menuOffset = DpOffset(x = 48.dp - menuWidth, y = 4.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions.onBack, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
                modifier = Modifier.size(24.dp),
                tint = ControlsText,
            )
        }
        Text(
            text = state.title,
            color = ControlsText,
            fontSize = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp, end = 8.dp),
        )
        PlayerMenuAnchor(
            modifier = Modifier.size(48.dp),
            // 「更多」自己弹出的子菜单（清晰度/解码器）也从同一点展开，一并算作亮起。
            highlight = rememberMenuOpenState(
                menus.expanded,
                PlayerMenuType.MORE,
                PlayerMenuType.QUALITY,
                PlayerMenuType.DECODER,
            ),
        ) {
            PlayerIconButton(
                onClick = { actions.onMenuExpand(PlayerMenuType.MORE) },
                iconRes = R.drawable.ic_more_vert_white_24dp,
                contentDescription = stringResource(R.string.playback_more),
            )
            PlayerMenuSlot(menus.expanded, PlayerMenuType.MORE) { expanded ->
                MoreMenu(
                    expanded = expanded,
                    qualityLabel = qualityLabel.takeIf { state.qualityAvailable },
                    decoderLabel = decoderLabel,
                    playbackStatusLabel = state.playbackStatusLabel,
                    compareAvailable = state.mpvCompareEnabled,
                    playbackGroup = playbackGroup,
                    onOpenQuality = { actions.onMenuExpand(PlayerMenuType.QUALITY) },
                    onOpenDecoder = { actions.onMenuExpand(PlayerMenuType.DECODER) },
                    onShowInfo = actions.onShowInfo,
                    onShowCompare = actions.onShowCompare,
                    onLockScreen = actions.onLockScreen,
                    onDismiss = { actions.onMenuExpand(null) },
                    modifier = Modifier.width(menuWidth),
                    offset = menuOffset,
                )
            }
            PlayerMenuSlot(menus.expanded, PlayerMenuType.QUALITY) { expanded ->
                QualityMenu(
                    expanded = expanded,
                    items = menus.qualities,
                    onSelect = actions.onQualitySelected,
                    onDismiss = { actions.onMenuExpand(null) },
                    modifier = Modifier.width(menuWidth),
                    offset = menuOffset,
                )
            }
            PlayerMenuSlot(menus.expanded, PlayerMenuType.DECODER) { expanded ->
                DecoderMenu(
                    expanded = expanded,
                    items = menus.decoders,
                    onSelect = actions.onDecoderSelected,
                    onDismiss = { actions.onMenuExpand(null) },
                    modifier = Modifier.width(menuWidth),
                    offset = menuOffset,
                )
            }
        }
    }
}

/**
 * 底栏上方的状态摘要：只列「非默认值」，因此正常播放时它不存在。
 *
 * 倍速、清晰度、解码器切换之后图标本身不变化，菜单一关就无从确认当前状态 —— 用户想知道
 * 「我现在是不是 1.5 倍速」只能再把菜单打开一遍。这里把当前值一行摆出来，且只摆偏离默认
 * 的那些，避免常驻噪音。
 */
@Composable
private fun StatusSummary(menus: PlayerMenusState) {
    val speed = menus.speeds.firstOrNull { it.selected }?.speed
    val quality = menus.qualities.firstOrNull { it.selected && it.bitrate != 0 }?.title
    val softwareDecoder = menus.decoders.firstOrNull { it.selected }?.type == DecoderType.SOFTWARE

    val chips = buildList {
        if (speed != null && speed != 1f) add(formatSpeedLabel(speed))
        if (quality != null) add(quality)
        if (softwareDecoder) add(stringResource(R.string.playback_badge_software_decoder))
    }
    if (chips.isEmpty()) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 与进度行的时间文本同一条左边线（进度行 padding 12dp）：角标比时间数字缩进
            // 2dp 时，上下两行看起来像没对齐。
            .padding(start = 12.dp, end = 12.dp, bottom = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { label ->
            Text(
                text = label,
                color = ControlsText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    // 60% 黑在深色画面上几乎看不出边界，换成 70% 并稍微放大圆角，
                    // 让它在明亮画面上也读成一块「当前状态」而不是孤立的白字。
                    .background(Color(0xB3000000), RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
    }
}

/**
 * 进度行：播放位置、时间文本、进度条、章节标记与 trickplay 预览。
 *
 * 播放位置等高频值由这一层自己读取（调用方只传稳定对象与 [PlayerControlsActions]），
 * 200ms tick 与拖动因此不会向上传播成整条控件栏重组；章节标记再下沉一层，见
 * [ChapterMarkingsSlot]。
 */
@Composable
fun PlayerProgressRow(
    progressState: ProgressStateWithTickInterval,
    trickplay: TrickplayState,
    chapterMarkings: State<List<ChapterMarkingState>>,
    scrubPositionMs: Long?,
    pendingSeekPositionMs: Long?,
    actions: PlayerControlsActions,
    modifier: Modifier = Modifier,
) {
    val positionMs = progressState.currentPositionMs
    val durationMs = progressState.durationMs
    val bufferedMs = progressState.bufferedPositionMs
    val durationKnown = durationMs != C.TIME_UNSET && durationMs > 0
    val effectivePositionMs = scrubPositionMs ?: pendingSeekPositionMs ?: positionMs
    // 时长的格式化结果只在时长变化时才会变，没必要跟着 200ms tick 每帧算一遍 String.format。
    val durationText = remember(durationKnown, durationMs) {
        if (durationKnown) formatTime(durationMs) else "--:--"
    }
    // 时间文本以秒为粒度：200ms tick 中有 4 次秒数没变，不必重复 String.format。
    val positionText = remember(effectivePositionMs / MILLIS_PER_SECOND) {
        formatTime(effectivePositionMs)
    }

    Row(
        modifier = modifier.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = positionText,
            color = ControlsText,
            fontSize = 14.sp,
            // 等宽数字：秒数每秒变化时文本宽度不抖，进度条两端不会跟着左右晃动。
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        var seekBarWidthPx by remember { mutableStateOf(0) }
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp)
                .onGloballyPositioned { coordinates -> seekBarWidthPx = coordinates.size.width },
        ) {
            PlayerTimeBar(
                positionMs = effectivePositionMs,
                durationMs = durationMs,
                bufferedMs = bufferedMs,
                durationKnown = durationKnown,
                actions = actions,
                modifier = Modifier.fillMaxWidth(),
            )
            ChapterMarkingsSlot(markings = chapterMarkings)
            TrickplayPreview(state = trickplay, seekBarWidthPx = seekBarWidthPx)
        }
        Text(
            text = durationText,
            color = ControlsText,
            fontSize = 14.sp,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

/**
 * 章节标记槽：把 [State] 的读取收进独立的 restartable 作用域。
 *
 * 之前章节列表作为普通参数在 [PlayerProgressRow] 里读取时，200ms 的播放 tick 每次都会把
 * BoxWithConstraints 与每个标记一起重组一遍。章节状态本身每秒才由 ViewModel 刷新一次
 * （内容不变时 StateFlow 不会发射），读取下沉之后，进度 tick 与章节标记彻底解耦。
 */
@Composable
private fun BoxScope.ChapterMarkingsSlot(markings: State<List<ChapterMarkingState>>) {
    ChapterMarkingsOverlay(markings = markings.value)
}

@Composable
private fun PlayerTimeBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    durationKnown: Boolean,
    actions: PlayerControlsActions,
    modifier: Modifier = Modifier,
) {
    val callbacks = remember { TimeBarCallbacks() }
    SideEffect {
        callbacks.onScrubStart = actions.onScrubStart
        callbacks.onScrubMove = actions.onScrubMove
        callbacks.onScrubStop = actions.onScrubStop
    }

    AndroidView(
        factory = { context ->
            val timeBar = LayoutInflater.from(context)
                .inflate(R.layout.view_player_timebar, null, false) as DefaultTimeBar
            timeBar.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            timeBar.addListener(callbacks.listener)
            timeBar
        },
        update = { timeBar ->
            // Don't fight the user's finger while scrubbing
            if (!callbacks.isScrubbing && positionMs != callbacks.lastPosition) {
                callbacks.lastPosition = positionMs
                timeBar.setPosition(positionMs)
            }
            // 只在值真正变化时调用 setter：三个 setter 各自 update() + invalidate()，
            // 暂停时这些重绘完全是空转（播放中真正变化的是位置）。
            if (durationMs != callbacks.lastDuration) {
                callbacks.lastDuration = durationMs
                timeBar.setDuration(durationMs)
            }
            if (bufferedMs != callbacks.lastBuffered) {
                callbacks.lastBuffered = bufferedMs
                timeBar.setBufferedPosition(bufferedMs)
            }
            if (durationKnown != callbacks.lastEnabled) {
                callbacks.lastEnabled = durationKnown
                timeBar.isEnabled = durationKnown
            }
        },
        onRelease = { timeBar ->
            timeBar.removeListener(callbacks.listener)
        },
        modifier = modifier,
    )
}

/** 章节标记覆盖层：与原 chapter_marking_container 一致（水平 11dp 缩进，垂直居中）。 */
@Composable
private fun BoxScope.ChapterMarkingsOverlay(markings: List<ChapterMarkingState>) {
    if (markings.isEmpty()) return
    BoxWithConstraints(
        modifier = Modifier
            .matchParentSize()
            .padding(horizontal = 11.dp),
    ) {
        val markingWidth = 3.dp
        markings.forEach { marking ->
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    // ConstraintLayout biased positioning: left = bias * (parentWidth - viewWidth)
                    .offset(x = (maxWidth - markingWidth) * marking.bias)
                    .size(width = markingWidth, height = 15.dp)
                    .background(
                        if (marking.watched) ChapterMarkingWatched else ChapterMarkingUnwatched,
                        // 圆头：方角小竖条在圆角进度条上像一根刺，1dp 半径就够读成刻度。
                        RoundedCornerShape(1.dp),
                    ),
            )
        }
    }
}

/**
 * 底排：按布局分派。经典布局的行为与外观原样保留（[ClassicBottomBar]），
 * 精简布局见 [CompactBottomBar]。
 */
@Composable
private fun BottomBar(
    state: PlayerControlsState,
    menus: PlayerMenusState,
    actions: PlayerControlsActions,
    modifier: Modifier = Modifier,
) {
    when (state.layout) {
        PlayerControlsLayout.CLASSIC -> ClassicBottomBar(state, menus, actions, modifier)
        PlayerControlsLayout.COMPACT -> CompactBottomBar(state, menus, actions, modifier)
    }
}

@Composable
private fun ClassicBottomBar(
    state: PlayerControlsState,
    menus: PlayerMenusState,
    actions: PlayerControlsActions,
    modifier: Modifier = Modifier,
) {
    // 底栏只保留高频入口：音轨、字幕（有字幕时）、倍速、选集（有多集时）、转屏。
    //
    // 入口数量随「有字幕 / 有队列」变化（3~5 个），所以用等分权重而不是固定宽度的顺序排列：
    // 固定宽度在 320~360dp 的竖屏上会把末尾按钮压成 0 宽——既看不见也点不到。等分之后
    // 每个入口至少拿到「可用宽度 / 5」，最窄的竖屏也能保持 ≥48dp 的触控宽度。
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerMenuAnchor(
            modifier = Modifier.weight(1f),
            highlight = rememberMenuOpenState(menus.expanded, PlayerMenuType.AUDIO),
        ) {
            PlayerIconButton(
                onClick = { actions.onMenuExpand(PlayerMenuType.AUDIO) },
                iconRes = R.drawable.ic_music_note_outline_white_24dp,
                contentDescription = stringResource(R.string.playback_audio_streams),
                modifier = Modifier.fillMaxWidth(),
            )
            PlayerMenuSlot(menus.expanded, PlayerMenuType.AUDIO) { expanded ->
                AudioTracksMenu(
                    expanded = expanded,
                    items = menus.audioTracks,
                    onSelect = actions.onAudioTrackSelected,
                    onDismiss = { actions.onMenuExpand(null) },
                )
            }
        }
        if (state.subtitleCount > 0) {
            PlayerMenuAnchor(
                modifier = Modifier.weight(1f),
                highlight = rememberMenuOpenState(menus.expanded, PlayerMenuType.SUBTITLES),
            ) {
                PlayerIconButton(
                    // 字幕按钮永远打开菜单：只有一个字幕轨时「直接开关」、多轨时「打开菜单」，
                    // 同一个图标两种结果，点之前无法知道会发生什么。菜单第一项就是「无字幕」，
                    // 单轨场景也只多一次点按，换来行为可预测。
                    onClick = { actions.onMenuExpand(PlayerMenuType.SUBTITLES) },
                    iconRes = if (state.subtitlesEnabled) {
                        R.drawable.ic_subtitles_white_24dp
                    } else {
                        R.drawable.ic_subtitles_off_white_24dp
                    },
                    contentDescription = stringResource(R.string.playback_subtitles),
                    modifier = Modifier.fillMaxWidth(),
                )
                PlayerMenuSlot(menus.expanded, PlayerMenuType.SUBTITLES) { expanded ->
                    SubtitleTracksMenu(
                        expanded = expanded,
                        items = menus.subtitleTracks,
                        onSelect = actions.onSubtitleTrackSelected,
                        onDismiss = { actions.onMenuExpand(null) },
                    )
                }
            }
        }
        PlayerMenuAnchor(
            modifier = Modifier.weight(1f),
            highlight = rememberMenuOpenState(menus.expanded, PlayerMenuType.SPEED),
        ) {
            PlayerIconButton(
                onClick = { actions.onMenuExpand(PlayerMenuType.SPEED) },
                iconRes = R.drawable.ic_slow_motion_video_white_24dp,
                contentDescription = stringResource(R.string.playback_speed),
                modifier = Modifier.fillMaxWidth(),
            )
            PlayerMenuSlot(menus.expanded, PlayerMenuType.SPEED) { expanded ->
                SpeedMenu(
                    expanded = expanded,
                    items = menus.speeds,
                    onSelect = actions.onSpeedSelected,
                    onDismiss = { actions.onMenuExpand(null) },
                )
            }
        }
        if (state.queueSize > 1) {
            PlayerMenuAnchor(modifier = Modifier.weight(1f)) {
                PlayerIconButton(
                    onClick = actions.onShowEpisodes,
                    iconRes = R.drawable.ic_playlist,
                    contentDescription = stringResource(R.string.episode_picker_title),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        PlayerMenuAnchor(modifier = Modifier.weight(1f)) {
            FullscreenButton(state = state, actions = actions, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** 转屏 / 全屏按钮：两套底排共用同一份图标与文案判定。 */
@Composable
private fun FullscreenButton(
    state: PlayerControlsState,
    actions: PlayerControlsActions,
    modifier: Modifier = Modifier,
) {
    PlayerIconButton(
        onClick = actions.onToggleFullscreen,
        // 横屏视频时这个按钮实际是「旋转设备」：竖屏→横屏、横屏→竖屏。
        // 两个方向用**同一组**转屏图标（同一形状、方向相反），不掺全屏图标——
        // 之前竖屏是转屏图标、横屏变成「退出全屏」，动作没变图标却换了家族，
        // 看起来像换了个功能。图标内部已把内容缩到与其他底栏图标同一光学尺寸，
        // 不会比旁边的按钮显大。
        iconRes = when {
            state.rotatesOnFullscreen -> if (state.isFullscreen) {
                R.drawable.ic_rotate_to_portrait_white_24dp
            } else {
                R.drawable.ic_rotate_to_landscape_white_24dp
            }
            state.isFullscreen -> R.drawable.ic_fullscreen_exit_white_32dp
            else -> R.drawable.ic_fullscreen_enter_white_32dp
        },
        // 横屏视频时这个按钮其实是「转屏」，描述如实说明动作，避免用户以为
        // 点了会变成别的分辨率；竖屏视频才是真正的沉浸式切换。
        contentDescription = stringResource(
            when {
                state.rotatesOnFullscreen && state.isFullscreen ->
                    R.string.playback_rotate_portrait
                state.rotatesOnFullscreen -> R.string.playback_rotate_fullscreen
                state.isFullscreen -> R.string.playback_exit_fullscreen
                else -> R.string.playback_fullscreen
            },
        ),
        modifier = modifier,
    )
}

/**
 * 精简布局的底排：画面中部不留任何控件，播放控制落左下角。
 *
 * 竖屏 6 个入口（播放 / 下一集 / 音轨 / 字幕 / 选集 / 转屏），倍速与章节跳转收进右上角
 * 「更多」；横屏宽度充裕，左侧再加上一章 / 下一章，右侧多一个倍速。
 *
 * 两组都用固定 48dp 宽 + 中间 Spacer 撑开，而不是整行 weight 等分：等分在平板横屏上会把
 * 图标拉得相隔几百 dp；两组各自贴边时任何宽度下位置都稳定，也都保持 ≥48dp 的触控目标
 * （竖屏 6×48=288dp、横屏最多 9×48=432dp，最窄的手机横屏也放得下）。
 *
 * 「下一集」在最后一集时保留位置只置灰：左组按钮位置不该随队列长度跳动。
 */
@Composable
private fun CompactBottomBar(
    state: PlayerControlsState,
    menus: PlayerMenusState,
    actions: PlayerControlsActions,
    modifier: Modifier = Modifier,
) {
    val landscape = state.isLandscapeConfiguration
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左组：播放控制
        PlayerIconButton(
            onClick = actions.onTogglePlayPause,
            iconRes = if (state.isPlaying) R.drawable.ic_pause_black_42dp else R.drawable.ic_play_black_42dp,
            contentDescription = stringResource(
                if (state.isPlaying) R.string.playback_pause else R.string.playback_play,
            ),
            // 主操作比旁边的入口略大；不垫圆底 —— 底排本来就在渐变压暗里。
            iconSize = 28.dp,
        )
        PlayerIconButton(
            onClick = actions.onNext,
            iconRes = R.drawable.ic_skip_next_black_32dp,
            contentDescription = stringResource(R.string.playback_next),
            enabled = state.hasNext,
        )
        if (landscape && state.hasChapters) {
            PlayerIconButton(
                onClick = actions.onPreviousChapter,
                iconRes = R.drawable.ic_skip_previous_chapter_black_32dp,
                contentDescription = stringResource(R.string.playback_previous_chapter),
            )
            PlayerIconButton(
                onClick = actions.onNextChapter,
                iconRes = R.drawable.ic_skip_next_chapter_black_32dp,
                contentDescription = stringResource(R.string.playback_next_chapter),
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        // 右组：音轨、字幕（有字幕时）、倍速（仅横屏）、选集（有多集时）、转屏
        PlayerMenuAnchor(
            modifier = Modifier.size(48.dp),
            highlight = rememberMenuOpenState(menus.expanded, PlayerMenuType.AUDIO),
        ) {
            PlayerIconButton(
                onClick = { actions.onMenuExpand(PlayerMenuType.AUDIO) },
                iconRes = R.drawable.ic_music_note_outline_white_24dp,
                contentDescription = stringResource(R.string.playback_audio_streams),
            )
            PlayerMenuSlot(menus.expanded, PlayerMenuType.AUDIO) { expanded ->
                AudioTracksMenu(
                    expanded = expanded,
                    items = menus.audioTracks,
                    onSelect = actions.onAudioTrackSelected,
                    onDismiss = { actions.onMenuExpand(null) },
                )
            }
        }
        if (state.subtitleCount > 0) {
            PlayerMenuAnchor(
                modifier = Modifier.size(48.dp),
                highlight = rememberMenuOpenState(menus.expanded, PlayerMenuType.SUBTITLES),
            ) {
                // 字幕按钮永远打开菜单（与经典布局一致）：只有一个字幕轨时「直接开关」、多轨时
                // 「打开菜单」，同一个图标两种结果会让点之前无法预判。
                PlayerIconButton(
                    onClick = { actions.onMenuExpand(PlayerMenuType.SUBTITLES) },
                    iconRes = if (state.subtitlesEnabled) {
                        R.drawable.ic_subtitles_white_24dp
                    } else {
                        R.drawable.ic_subtitles_off_white_24dp
                    },
                    contentDescription = stringResource(R.string.playback_subtitles),
                )
                PlayerMenuSlot(menus.expanded, PlayerMenuType.SUBTITLES) { expanded ->
                    SubtitleTracksMenu(
                        expanded = expanded,
                        items = menus.subtitleTracks,
                        onSelect = actions.onSubtitleTrackSelected,
                        onDismiss = { actions.onMenuExpand(null) },
                    )
                }
            }
        }
        if (landscape) {
            PlayerMenuAnchor(
                modifier = Modifier.size(48.dp),
                highlight = rememberMenuOpenState(menus.expanded, PlayerMenuType.SPEED),
            ) {
                PlayerIconButton(
                    onClick = { actions.onMenuExpand(PlayerMenuType.SPEED) },
                    iconRes = R.drawable.ic_slow_motion_video_white_24dp,
                    contentDescription = stringResource(R.string.playback_speed),
                )
                PlayerMenuSlot(menus.expanded, PlayerMenuType.SPEED) { expanded ->
                    SpeedMenu(
                        expanded = expanded,
                        items = menus.speeds,
                        onSelect = actions.onSpeedSelected,
                        onDismiss = { actions.onMenuExpand(null) },
                    )
                }
            }
        }
        // 「选集」竖屏也留在底排：追剧时换集是高频操作，藏进右上角菜单要多点一次。
        // 多集队列才显示（单集电影没有可换的集）。
        if (state.queueSize > 1) {
            PlayerMenuAnchor(modifier = Modifier.size(48.dp)) {
                PlayerIconButton(
                    onClick = actions.onShowEpisodes,
                    iconRes = R.drawable.ic_playlist,
                    contentDescription = stringResource(R.string.episode_picker_title),
                )
            }
        }
        PlayerMenuAnchor(modifier = Modifier.size(48.dp)) {
            FullscreenButton(state = state, actions = actions)
        }
    }
}

@Composable
private fun PlayerIconButton(
    onClick: () -> Unit,
    iconRes: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    // 48dp 是 Material 的最小触控目标；旧值 42dp 在竖屏上点起来偏小
    buttonSize: Dp = 48.dp,
    iconSize: Dp = 26.dp,
    /**
     * 是否给按钮垫一层圆形暗底。
     *
     * 控件层的压暗是上下渐变的，画面中部刻意保持原样（不给整幅画面蒙灰）。中央那排按钮
     * 正好落在中间，白图标直接压在明亮画面上时几乎看不见——给它们一层 25% 的圆底，
     * 既保住画面，也保住对比度。
     */
    backdrop: Boolean = false,
) {
    // 按下时轻微缩小，抬手弹回。
    //
    // 控件层压在视频上，ripple 是白色的 12% 水波，在亮画面上几乎看不见 —— 点下去像
    // 「没有反应」。一层 0.9 的缩放与圆底一起收缩，按感立刻扎实；弹簧回弹而不是线性
    // 复位，短按也不会显得生硬。禁用态不缩：那一档本来就没有可执行的动作。
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.9f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "playerIconPress",
    )
    Box(
        modifier = modifier.size(buttonSize),
        contentAlignment = Alignment.Center,
    ) {
        // 缩放只挂在**绘制内容**（图标与圆底）上，触控目标始终是 48dp：
        // 手指按在边缘时，若命中区域跟着缩小，一次轻微的移动就会让按压被判定为取消，
        // 「按下 → 缩小 → 点击丢了」正是这类动效最容易引入的手感问题。
        val pressLayer = Modifier.graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
        }
        if (backdrop) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .then(pressLayer)
                    .background(Color(0x40000000), CircleShape),
            )
        }
        IconButton(
            onClick = onClick,
            modifier = Modifier.matchParentSize(),
            enabled = enabled,
            interactionSource = interactionSource,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                modifier = Modifier
                    .size(iconSize)
                    .then(pressLayer),
                // 禁用态置灰（Material 禁用内容透明度 0.38），与旧版 View isEnabled=false 时
                // textColorPrimary ColorStateList 的 disabled 态一致
                tint = if (enabled) ControlsText else ControlsText.copy(alpha = 0.38f),
            )
        }
    }
}
