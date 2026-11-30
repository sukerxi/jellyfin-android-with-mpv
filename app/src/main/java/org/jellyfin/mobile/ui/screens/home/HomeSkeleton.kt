package org.jellyfin.mobile.ui.screens.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 首页加载骨架。
 *
 * 比一个居中转圈的优点：用户一进来就知道"这里会有几行、每行是海报还是库卡片"，
 * 内容回来时版面不跳。骨架只是灰块，不做位移/闪光动画 —— 一个 alpha 呼吸已经足够
 * 说明"正在加载"，多余的动画在低端机上是白付的绘制开销。
 */
@Composable
fun HomeSkeleton(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "home_skeleton")
    // 注意这里拿到的是 State 而不是 Float：呼吸动画每帧都会变，一旦在组合里
    // `by` 解包，整棵骨架（3 段 × 十余个灰块）就会每秒重组 60 次，而它实际
    // 只改了一个 alpha。把读取推迟到 graphicsLayer 的绘制块里，重组和布局都
    // 不再发生，只有绘制层被标记为脏。
    val alpha = transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "home_skeleton_alpha",
    )

    Column(modifier = modifier.fillMaxSize()) {
        // "我的媒体"：16:9 库卡片。
        SkeletonSection(alpha = alpha, cardWidth = 160.dp, cardHeight = 90.dp, count = 3)
        // 两行海报。
        SkeletonSection(alpha = alpha, cardWidth = 132.dp, cardHeight = 198.dp, count = 4)
        SkeletonSection(alpha = alpha, cardWidth = 132.dp, cardHeight = 198.dp, count = 4)
    }
}

@Composable
private fun SkeletonSection(
    alpha: State<Float>,
    cardWidth: Dp,
    cardHeight: Dp,
    count: Int,
) {
    SkeletonBlock(alpha = alpha, modifier = Modifier.padding(start = 16.dp, top = 20.dp).size(120.dp, 20.dp))
    Spacer(modifier = Modifier.height(10.dp))
    Row(
        modifier = Modifier.padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(count) {
            Column {
                SkeletonBlock(
                    alpha = alpha,
                    modifier = Modifier.size(width = cardWidth, height = cardHeight),
                    corner = 10.dp,
                )
                Spacer(modifier = Modifier.height(8.dp))
                SkeletonBlock(alpha = alpha, modifier = Modifier.size(width = cardWidth * 0.7f, height = 12.dp))
            }
        }
    }
}

@Composable
private fun SkeletonBlock(
    alpha: State<Float>,
    modifier: Modifier = Modifier,
    corner: Dp = 6.dp,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            // alpha 在绘制阶段读取：动画只让这一层重画，不触发重组/重新布局。
            .graphicsLayer { this.alpha = alpha.value },
    )
}
