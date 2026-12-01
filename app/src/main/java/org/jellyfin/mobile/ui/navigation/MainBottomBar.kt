package org.jellyfin.mobile.ui.navigation

import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/**
 * 底部导航。
 *
 * 只有三个真正的一级页面才显示它；详情、库、设置这些"进去看/进去改"的页面是全屏的，
 * 底栏会让人误以为还能横着切走，同时白白吃掉 80dp 内容高度。
 */
@Composable
fun MainBottomBar(
    currentTab: MainTab,
    onSelect: (MainTab) -> Unit,
) {
    NavigationBar {
        MainTab.entries.forEach { tab ->
            val selected = tab == currentTab
            NavigationBarItem(
                selected = selected,
                // 已选中的 tab 也要回调：一级页据此回到顶部/重新聚焦，
                // 这是底栏最常见的一个"重按"手势。
                onClick = { onSelect(tab) },
                icon = {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.icon,
                        contentDescription = null,
                    )
                },
                label = { Text(text = stringResource(tab.labelRes)) },
            )
        }
    }
}
