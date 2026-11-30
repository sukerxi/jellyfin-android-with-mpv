package org.jellyfin.mobile.ui.screens.home

import org.jellyfin.mobile.settings.HomeLayout
import org.jellyfin.mobile.settings.HomeSection

/**
 * 当前内容下真正会占版面的分区。
 *
 * 两个过滤条件缺一不可：
 * - 被用户隐藏的分区不出现；
 * - 没有内容的分区也不出现 —— 否则"该不该显示空态"要另算一遍，页面里就会有两份
 *   关于"这行到底有没有东西"的判断。
 */
fun HomeContent.sectionsWithContent(layout: HomeLayout): List<HomeSection> =
    layout.visibleSections.filter { section ->
        when (section) {
            HomeSection.LIBRARIES -> libraries.isNotEmpty()
            HomeSection.RESUME -> resume.isNotEmpty()
            HomeSection.NEXT_UP -> nextUp.isNotEmpty()
            HomeSection.LATEST -> latest.any { it.items.isNotEmpty() }
        }
    }

/**
 * 按首页布局去掉被隐藏的库。
 *
 * 同一个库在首页占两处：一张「我的媒体」磁贴和一行「最近添加」。隐藏库必须两处一起
 * 去掉 —— 只关掉磁贴，用户还是会在下面看到这个库的最新内容，等于没关。
 *
 * 布局里没有隐藏库时直接返回原对象：首页每次重组都会走到这里，没必要为此复制一遍
 * 列表（也避免 Compose 因新实例而无谓重组）。
 */
fun HomeContent.withVisibleLibraries(layout: HomeLayout): HomeContent {
    if (layout.hiddenLibraries.isEmpty()) return this
    val visibleLibraries = libraries.filter { layout.isLibraryVisible(it.id.toString()) }
    if (visibleLibraries.size == libraries.size) return this
    return copy(
        libraries = visibleLibraries,
        latest = latest.filter { layout.isLibraryVisible(it.library.id.toString()) },
    )
}
