package org.jellyfin.mobile.ui.theme

import androidx.compose.ui.graphics.Color

// Brand colors, kept identical to the legacy M2 AppTheme
val JellyfinPrimary = Color(0xFF00A4DC)
val JellyfinPrimaryVariant = Color(0xFF202020)
val JellyfinBackground = Color(0xFF101010)

/**
 * 一层层加深的中性色。
 *
 * M3 的容器角色（surfaceContainer / surfaceContainerHigh……）如果不写，就会拿到
 * Material 默认的深紫灰（#211F26、#2B2930 一类）。在纯中性深色界面里，底栏、下拉菜单、
 * 对话框和播放器面板会一起泛紫，和 #101010 的页面背景拼不齐。这里按"越高越亮"排好，
 * 各组件只要用对应角色就能得到同一套色阶。
 */
val JellyfinSurface = Color(0xFF181818)
val JellyfinSurfaceDim = Color(0xFF101010)
val JellyfinSurfaceBright = Color(0xFF303030)
val JellyfinSurfaceContainerLowest = Color(0xFF0B0B0B)
val JellyfinSurfaceContainerLow = Color(0xFF141414)
val JellyfinSurfaceContainer = Color(0xFF1C1C1C)
val JellyfinSurfaceContainerHigh = Color(0xFF242424)
val JellyfinSurfaceContainerHighest = Color(0xFF2E2E2E)
// 图片/头像占位：只比容器亮一档，加载时的灰块不该比内容更显眼。
val JellyfinSurfaceVariant = Color(0xFF2A2A2A)
val JellyfinOnSurface = Color.White
val JellyfinOnSurfaceVariant = Color(0xFFB3B3B3)
val JellyfinOutline = Color(0xFF808080)
val JellyfinOutlineVariant = Color(0xFF3D3D3D)

val JellyfinPrimaryContainer = Color(0xFF003A4D)
val JellyfinOnPrimaryContainer = Color(0xFFBDEBFF)
// 选中态（筛选 chip、底栏指示器）用暗青而不是 Material 默认的紫。
val JellyfinSecondaryContainer = Color(0xFF0E3A4A)
val JellyfinOnSecondaryContainer = Color(0xFFA8E4FF)

val JellyfinError = Color(0xFFCF6679)
val JellyfinErrorContainer = Color(0xFF4E1F28)
val JellyfinOnErrorContainer = Color(0xFFFFD9DE)

val JellyfinOnPrimary = Color.White

/**
 * Snackbar 容器色（对应 M3 的 inverseSurface）。
 *
 * M3 深色方案默认把 inverseSurface 设成近白色（#E6E1E5），本应用是纯深色界面，
 * 底部弹出这样一条白底提示很突兀。改用比 surface 略深的灰，
 * 与整体深色风格一致。
 */
val JellyfinSnackbar = Color(0xFF303030)
