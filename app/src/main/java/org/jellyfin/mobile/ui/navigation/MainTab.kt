package org.jellyfin.mobile.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.vector.ImageVector
import org.jellyfin.mobile.R

/**
 * 一级入口。顺序即底栏顺序：浏览（首页）→ 找东西（搜索）→ 账号与全局设置。
 */
enum class MainTab(
    val route: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
) {
    HOME(Routes.HOME, R.string.nav_home, Icons.Outlined.Home, Icons.Filled.Home),
    SEARCH(Routes.SEARCH, R.string.nav_search, Icons.Outlined.Search, Icons.Filled.Search),
    PROFILE(Routes.PROFILE, R.string.nav_profile, Icons.Outlined.Person, Icons.Filled.Person),
    ;

    companion object {
        fun ofRoute(route: String?): MainTab? = entries.find { it.route == route }
    }
}
