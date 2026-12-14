package org.jellyfin.mobile.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.jellyfin.mobile.R
import kotlin.math.PI
import kotlin.math.cos

/**
 * 加载等待期间指示器隐藏的滞回（毫秒）。
 *
 * 只用来吸收 mpv 在 seek / 起播末尾可能给出的短暂 READY 抖动：等待态消失后先挂这么久
 * 再看是否真的结束了。这段与淡出动画一起决定「首帧出来之后圈还留多久」——两段加起来
 * 仍控制在 300ms 以内，不会出现画面已经在动、圈还压在上面的拖沓感。
 */
private const val LOADING_INDICATOR_HIDE_DELAY_MS = 150L

/** 加载指示器淡入 / 淡出时长（毫秒）：入场略快，出场不拖尾。 */
private const val LOADING_INDICATOR_FADE_IN_MS = 120
private const val LOADING_INDICATOR_FADE_OUT_MS = 140

/**
 * 加载指示器入场前的静默期（毫秒）。
 *
 * 挡掉「瞬间抖一下缓冲」这类极短等待：不足这么久就恢复的等待本来就不该闪一个圈。
 * 它也顺带给出手势卡片留出退场时间（卡片 170ms），让位这件事读成「卡片收 → 转圈接管」
 * 的先后关系，而不是两个圈叠在画面中央。
 *
 * 注意首帧组合（进入播放器）不受它影响：那时指示器从一开始就是可见的，
 * `AnimatedVisibility` 不会为初始可见状态播放入场动画。
 */
private const val LOADING_INDICATOR_ENTER_DELAY_MS = 100

/**
 * 居中加载圈转一整圈的时长（毫秒）。
 *
 * 角度不靠 `rememberInfiniteTransition` 累积，而是由帧时钟取模得到（见
 * [rememberSpinPhase]），所以这个周期只决定转速，不决定「从哪一角度开始」。
 */
private const val LOADING_SPIN_PERIOD_MS = 1000L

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
internal enum class PlayerLoadingStage { ACTIVE, SLOW, STUCK }

/**
 * 加载浮层的完整快照。
 *
 * [overlayVisible] 已经把 seek 静默期算进去；[waiting] 是「真实处于等待」的滞回结果，
 * 控件层据此让出画面中心。
 */
@Immutable
internal data class PlayerLoadingUi(
    val overlayVisible: Boolean,
    val waiting: Boolean,
    val stage: PlayerLoadingStage,
    val preparing: Boolean,
)

/**
 * 加载指示器的时间线，全部收敛在这里：
 *
 * - 起播前（还在向服务端要播放信息，媒体源仍为空）立刻显示：此前这段时间只有一块黑屏，
 *   网络慢时用户完全不知道应用在做什么；
 * - 缓冲态走滞回（见 [LOADING_INDICATOR_HIDE_DELAY_MS]），mpv 状态机按 ExoPlayer
 *   语义修复后仍可能出现的 READY 闪烁不会让转圈反复重启；
 * - 3s 后补一句说明，12s 仍未就绪给「重试 / 退出」——长时间卡在网络上时，
 *   用户不必靠猜，也不用退出重进才能重来；
 * - 手势 seek 松手后的静默期（见 [SEEK_LOADING_GRACE_MS]）里不新增转圈。
 *
 * 「起播前」「播放器还没就绪」「缓冲中」合成同一条可见性状态：媒体源解析完成到播放器
 * 真正进入 BUFFERING 之间的空档不会把指示器销毁重建，同一个圈一路转到首帧。
 *
 * @param waitingForPlayback 真实等待态（不带滞回），来自宿主的派生状态。
 * @param preparingPlayback 是否仍在向服务端要播放信息（决定文案）。
 * @param seekTick 手势 seek 松手次数，每次自增触发一次静默期。
 * @param attempt 重试代次，变化时整条时间线从头开始。
 */
@Composable
internal fun rememberPlayerLoadingUi(
    waitingForPlayback: Boolean,
    preparingPlayback: Boolean,
    seekTick: Int,
    attempt: Int,
): PlayerLoadingUi {
    var waitingShown by remember { mutableStateOf(true) }
    LaunchedEffect(waitingForPlayback, attempt) {
        if (waitingForPlayback) {
            waitingShown = true
        } else {
            delay(LOADING_INDICATOR_HIDE_DELAY_MS)
            waitingShown = false
        }
    }

    var seekGraceActive by remember { mutableStateOf(false) }
    // 静默期里「真实等待」没出现（画面其实已经回来了），而滞回还挂着 waitingShown：
    // 静默期一到，它会凭空再冒一次 —— 「seek 之后圈闪一下」的另一半成因。记住这次被
    // 按掉的事实，直到滞回窗口走完为止都不许补显示。真正的缓冲不受它影响，照常显示。
    var suppressedDuringGrace by remember { mutableStateOf(false) }
    LaunchedEffect(seekTick) {
        if (seekTick == 0) return@LaunchedEffect
        seekGraceActive = true
        suppressedDuringGrace = false
        delay(SEEK_LOADING_GRACE_MS)
        seekGraceActive = false
    }
    LaunchedEffect(seekGraceActive, waitingForPlayback, waitingShown) {
        when {
            !waitingShown -> suppressedDuringGrace = false
            seekGraceActive && !waitingForPlayback -> suppressedDuringGrace = true
        }
    }

    var stage by remember { mutableStateOf(PlayerLoadingStage.ACTIVE) }
    LaunchedEffect(waitingShown, attempt) {
        stage = PlayerLoadingStage.ACTIVE
        if (!waitingShown) return@LaunchedEffect
        delay(LOADING_HINT_DELAY_MS)
        stage = PlayerLoadingStage.SLOW
        delay(LOADING_STUCK_DELAY_MS)
        stage = PlayerLoadingStage.STUCK
    }

    return PlayerLoadingUi(
        overlayVisible = waitingShown &&
            (waitingForPlayback || (!seekGraceActive && !suppressedDuringGrace)),
        waiting = waitingShown,
        stage = stage,
        preparing = preparingPlayback,
    )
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
 *   再按自己的节奏出现（入场另有静默期，见 [LOADING_INDICATOR_ENTER_DELAY_MS]）。
 */
@Composable
internal fun BoxScope.PlayerLoadingOverlay(
    ui: PlayerLoadingUi,
    seekHudVisible: () -> Boolean,
    onRetry: () -> Unit,
    onExit: () -> Unit,
) {
    // 画在控件层之上：超时后的「重试 / 退出」必须始终可点 —— 控件可见时，控件层的
    // 空白点击层会覆盖整屏，这一块若在下面就点不到，画面也会被底部按钮压住。
    Box(modifier = Modifier.matchParentSize()) {
        AnimatedVisibility(
            visible = ui.overlayVisible && !seekHudVisible(),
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
            // 与"起播不跳变"的目标相悖。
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
                        visible = ui.stage != PlayerLoadingStage.ACTIVE,
                        enter = fadeIn(tween(LOADING_INDICATOR_FADE_IN_MS)),
                        exit = fadeOut(tween(LOADING_INDICATOR_FADE_OUT_MS)),
                    ) {
                        // 与手势 HUD / 跳过按钮同一套玻璃语言：加载期间首帧可能已经
                        // 上屏，纯半透明底衬在亮画面上会糊成一片。
                        val hintShape = RoundedCornerShape(10.dp)
                        Text(
                            text = stringResource(
                                when {
                                    ui.stage == PlayerLoadingStage.STUCK ->
                                        R.string.player_loading_check_network
                                    ui.preparing -> R.string.player_loading_preparing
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
                        visible = ui.stage == PlayerLoadingStage.STUCK,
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
                            if (!ui.preparing) {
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
 * 滞回窗口一过，指示器就被 [AnimatedVisibility] 摘掉再重建 —— M3 的不确定态动画存在
 * Composable 自己的 remember 里，重建即从 0° 重新开始，用户看到的就是转圈突然跳回起点。
 * 改成取模之后，转到哪一角度只取决于「现在是第几毫秒」，与何时挂载无关，重建多少次都不会跳。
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

/** 弧长在整圈里的呼吸幅度（度）。 */
private const val LOADING_ARC_BREATH_DEGREES = 20f

/** 弧长的基准值（度）；与呼吸幅度相加即 240°..280°。 */
private const val LOADING_ARC_BASE_DEGREES = 260f

/**
 * 居中加载圈：6dp 圆头描边 + 24% 底环，观感对齐 M3 的 `CircularProgressIndicator`。
 *
 * 弧长只在 240°..280° 之间轻微呼吸，保证弧的头、尾在任意时刻都只向前走：
 * 之前用余弦把弧长在 29°..259° 间大幅涨落，收缩阶段弧头的角速度会变成负值（实测最大
 * 反向约 50°/圈），画面读起来像「转了半圈又缩回去」——这就是加载动画不干脆的来源。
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
        val p = phase.value
        val sweep = LOADING_ARC_BASE_DEGREES +
            LOADING_ARC_BREATH_DEGREES * cos(2f * PI.toFloat() * p)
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
