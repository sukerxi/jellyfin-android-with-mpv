package org.jellyfin.mobile.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/**
 * 完整的深色配色。
 *
 * 只覆写十几个角色时，其余角色会留在 Material 基线色上：底栏（surfaceContainer）、
 * 下拉菜单（surfaceContainer）、未选中开关（surfaceContainerHighest / outline）、
 * 筛选 chip（secondaryContainer）会一起泛紫，与 #101010 的中性背景不协调。
 * 所以这里把界面实际会用到的容器、描边和辅助色一次定完；以后新增组件不必再单独补色。
 */
private val JellyfinDarkColorScheme = darkColorScheme(
    primary = JellyfinPrimary,
    onPrimary = JellyfinOnPrimary,
    primaryContainer = JellyfinPrimaryContainer,
    onPrimaryContainer = JellyfinOnPrimaryContainer,
    // 动作文字（重试/确定、Snackbar 按钮）沿用品牌青；在 #303030 上对比度约 4.6:1，满足 AA。
    inversePrimary = JellyfinPrimary,
    secondary = JellyfinPrimary,
    onSecondary = JellyfinOnPrimary,
    secondaryContainer = JellyfinSecondaryContainer,
    onSecondaryContainer = JellyfinOnSecondaryContainer,
    background = JellyfinBackground,
    onBackground = JellyfinOnSurface,
    surface = JellyfinSurface,
    onSurface = JellyfinOnSurface,
    surfaceVariant = JellyfinSurfaceVariant,
    onSurfaceVariant = JellyfinOnSurfaceVariant,
    surfaceTint = JellyfinPrimary,
    surfaceDim = JellyfinSurfaceDim,
    surfaceBright = JellyfinSurfaceBright,
    surfaceContainerLowest = JellyfinSurfaceContainerLowest,
    surfaceContainerLow = JellyfinSurfaceContainerLow,
    surfaceContainer = JellyfinSurfaceContainer,
    surfaceContainerHigh = JellyfinSurfaceContainerHigh,
    surfaceContainerHighest = JellyfinSurfaceContainerHighest,
    outline = JellyfinOutline,
    outlineVariant = JellyfinOutlineVariant,
    error = JellyfinError,
    onError = JellyfinOnSurface,
    errorContainer = JellyfinErrorContainer,
    onErrorContainer = JellyfinOnErrorContainer,
    // Snackbar 用的是「反色」容器，M3 默认值在深色方案里是近白色，
    // 在纯深色界面上像一块贴纸；这里一并压成深色。
    inverseSurface = JellyfinSnackbar,
    inverseOnSurface = JellyfinOnSurface,
)

private val JellyfinShapes = Shapes(
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(0.dp),
)

/**
 * App-wide Material 3 theme. The app only ships a dark palette to match the legacy UI.
 */
@Composable
fun JellyfinTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = JellyfinDarkColorScheme,
        shapes = JellyfinShapes,
        content = content,
    )
}
