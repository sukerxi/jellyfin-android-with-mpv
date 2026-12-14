package org.jellyfin.mobile.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 播放器浮层统一的「玻璃」视觉：深色渐变底 + 1dp 半透明描边 + 圆角 + 投影。
 *
 * 手势 HUD、跳过分段、解锁按钮此前各画各的（纯黑方块、不同圆角与底色），放在一起看
 * 不成体系。这里抽出同一组颜色与绘制顺序，浮层只需选一个 shape 和阴影，其余保持一致。
 */
internal val PlayerGlassBackground = Brush.verticalGradient(
    listOf(Color(0xF7010101), Color(0xDB010101)),
)
internal val PlayerGlassBorderColor = Color.White.copy(alpha = 0.10f)
internal val PlayerGlassTrackColor = Color.White.copy(alpha = 0.16f)
internal val PlayerGlassTextPrimary = Color.White.copy(alpha = 0.94f)
internal val PlayerGlassTextSecondary = Color.White.copy(alpha = 0.62f)
internal val PlayerGlassIconTint = Color.White.copy(alpha = 0.94f)

/**
 * 顶部标题栏（返回 + 标题）的高度。
 *
 * 视频信息/选集面板卡片要让出这一条；面板自己的「点外部关闭」层也要让出同一条，
 * 否则它盖在控件层之上时会把返回、播放/暂停等按钮的点击吞成「关闭面板」。
 */
internal val PlayerTopBarClearance = 56.dp

/** 底部进度条 + 功能按钮行的高度，用途同 [PlayerTopBarClearance]。 */
internal val PlayerBottomBarClearance = 112.dp

/**
 * 玻璃卡片背景（不含内容与内边距）。
 *
 * 只用于小面积浮层卡片。`Modifier.shadow` 会让这一层脱离直接绘制、每帧走一次
 * RenderNode 阴影合成；套在面板这种小卡片上没有感知，但如果哪天被套到全屏容器上
 * （例如整个控件层），每帧的阴影重绘会直接把 16ms 预算吃掉。要全屏模糊/阴影请另开
 * 一个专门的修饰符，不要复用这个——传 `shadowElevation = 0.dp` 可以复用底色与描边、
 * 不挂阴影（全屏面板就是这样做的）。
 */
internal fun Modifier.playerGlass(
    shape: Shape,
    shadowElevation: Dp = 8.dp,
): Modifier = (if (shadowElevation > 0.dp) shadow(shadowElevation, shape, clip = false) else this)
    .background(PlayerGlassBackground, shape)
    .border(1.dp, PlayerGlassBorderColor, shape)

/**
 * 面板（播放信息 / 选集 / 配置对比）统一的圆角。
 *
 * 与手势 HUD 的 20dp 同一曲率：面板是同一套浮层里最大的一块，用更小的圆角会显方。
 */
internal val PlayerPanelShape = RoundedCornerShape(20.dp)

/** 面板底色（全屏面板不挂阴影时用；与 [PlayerGlassBackground] 的观感一致）。 */
internal val PlayerPanelColor = Color(0xF20A0A0A)
