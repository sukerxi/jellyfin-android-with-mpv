package org.jellyfin.mobile.settings

import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.ui.screens.home.HomeContent
import org.jellyfin.mobile.ui.screens.home.LatestSection
import org.jellyfin.mobile.ui.screens.home.sectionsWithContent
import org.jellyfin.mobile.ui.screens.home.withVisibleLibraries
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * 首页布局的纯逻辑：顺序、显隐、容错。
 *
 * 这些规则直接决定首页画几行、按什么顺序画，和 Compose 无关，所以全部在 JVM 上验证。
 */
class HomeLayoutTest {

    @Test
    fun `default layout shows every section in web order`() {
        val layout = HomeLayout()

        assertEquals(
            listOf(
                HomeSection.LIBRARIES,
                HomeSection.RESUME,
                HomeSection.NEXT_UP,
                HomeSection.LATEST,
            ),
            layout.visibleSections,
        )
    }

    @Test
    fun `hidden section drops out but stays in order`() {
        val layout = HomeLayout().withVisibility(HomeSection.RESUME, visible = false)

        assertFalse(layout.isVisible(HomeSection.RESUME))
        assertEquals(
            listOf(HomeSection.LIBRARIES, HomeSection.NEXT_UP, HomeSection.LATEST),
            layout.visibleSections,
        )
        // 顺序里仍然保留，重新打开时回到原来的位置。
        assertEquals(4, layout.order.size)
    }

    @Test
    fun `cannot hide the last visible section`() {
        var layout = HomeLayout()
        HomeSection.entries.drop(1).forEach { layout = layout.withVisibility(it, visible = false) }

        val unchanged = layout.withVisibility(HomeSection.LIBRARIES, visible = false)

        assertEquals(1, unchanged.visibleCount)
        assertTrue(unchanged.isVisible(HomeSection.LIBRARIES))
    }

    @Test
    fun `moving skips hidden neighbours`() {
        // 隐藏"继续观看"后，把"接下来"上移，应该和"我的媒体"交换，而不是和隐藏项交换。
        val layout = HomeLayout()
            .withVisibility(HomeSection.RESUME, visible = false)
            .moved(HomeSection.NEXT_UP, offset = -1)

        assertEquals(
            // 隐藏项"继续观看"保留在自己的槽位里，可见项之间的相对顺序变成
            // NEXT_UP → LIBRARIES → LATEST。
            listOf(HomeSection.NEXT_UP, HomeSection.RESUME, HomeSection.LIBRARIES, HomeSection.LATEST),
            layout.order,
        )
    }

    @Test
    fun `moving past the edge is a no-op`() {
        val layout = HomeLayout()
        assertEquals(layout, layout.moved(HomeSection.LIBRARIES, offset = -1))
        assertEquals(layout, layout.moved(HomeSection.LATEST, offset = 1))
    }

    @Test
    fun `stored layout round-trips`() {
        val layout = HomeLayout()
            .withVisibility(HomeSection.LIBRARIES, visible = false)
            .moved(HomeSection.LATEST, offset = -1)

        val restored = HomeLayout.fromStored(layout.storedOrder, layout.storedHidden)

        assertEquals(layout, restored)
    }

    @Test
    fun `unknown and missing keys are repaired`() {
        val layout = HomeLayout.fromStored(
            rawOrder = "resume,unknown,resume",
            rawHidden = "latestmedia,obsolete",
        )

        // 未知项丢弃、重复项去重、缺失项补到末尾。
        assertEquals(
            listOf(HomeSection.RESUME, HomeSection.LIBRARIES, HomeSection.NEXT_UP, HomeSection.LATEST),
            layout.order,
        )
        assertFalse(layout.isVisible(HomeSection.LATEST))
    }

    @Test
    fun `corrupted storage that hides everything still leaves one section`() {
        val layout = HomeLayout.fromStored(
            rawOrder = "resume,smalllibrarytiles,nextup,latestmedia",
            rawHidden = "resume,smalllibrarytiles,nextup,latestmedia",
        )

        assertEquals(1, layout.visibleCount)
    }

    @Test
    fun `hiding a library leaves sections untouched`() {
        val libraryId = UUID.randomUUID().toString()

        val hidden = HomeLayout().withLibraryVisibility(libraryId, visible = false)

        assertFalse(hidden.isLibraryVisible(libraryId))
        // 库的显隐比分区低一层：关一个库不等于关「我的媒体」。
        assertEquals(4, hidden.visibleCount)
        // 重复关同一个库、或恢复一个本来就没隐藏的库，都不该产生新状态。
        assertEquals(hidden, hidden.withLibraryVisibility(libraryId, visible = false))
        assertEquals(HomeLayout(), hidden.withLibraryVisibility(libraryId, visible = true))
    }

    @Test
    fun `stored hidden libraries round-trip`() {
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val layout = HomeLayout()
            .withLibraryVisibility(first, visible = false)
            .withLibraryVisibility(second, visible = false)

        val restored = HomeLayout.fromStored(
            rawOrder = layout.storedOrder,
            rawHidden = layout.storedHidden,
            rawHiddenLibraries = layout.storedHiddenLibraries,
        )

        assertEquals(layout, restored)
    }

    @Test
    fun `blank and duplicate library ids are repaired`() {
        val libraryId = UUID.randomUUID().toString()

        val layout = HomeLayout.fromStored(
            rawOrder = null,
            rawHidden = null,
            rawHiddenLibraries = " $libraryId , ,$libraryId,",
        )

        assertEquals(setOf(libraryId), layout.hiddenLibraries)
    }

    @Test
    fun `hidden library drops its tile and latest row`() {
        val movies = LibraryView(UUID.randomUUID(), "Movies", null, null)
        val shows = LibraryView(UUID.randomUUID(), "Shows", null, null)
        val content = HomeContent(
            resume = emptyList(),
            nextUp = emptyList(),
            libraries = listOf(movies, shows),
            latest = listOf(LatestSection(movies, emptyList()), LatestSection(shows, emptyList())),
        )

        val visible = content.withVisibleLibraries(
            HomeLayout().withLibraryVisibility(movies.id.toString(), visible = false),
        )

        assertEquals(listOf(shows), visible.libraries)
        // 库的「最近添加」要跟着走，否则首页上只是少了一张磁贴，内容还在。
        assertEquals(listOf(shows), visible.latest.map(LatestSection::library))
    }

    @Test
    fun `hiding every library empties the home`() {
        val movies = LibraryView(UUID.randomUUID(), "Movies", null, null)
        val shows = LibraryView(UUID.randomUUID(), "Shows", null, null)
        val content = HomeContent(
            resume = emptyList(),
            nextUp = emptyList(),
            libraries = listOf(movies, shows),
            latest = listOf(LatestSection(movies, emptyList()), LatestSection(shows, emptyList())),
        )
        val layout = HomeLayout()
            .withLibraryVisibility(movies.id.toString(), visible = false)
            .withLibraryVisibility(shows.id.toString(), visible = false)

        val visible = content.withVisibleLibraries(layout)

        assertTrue(visible.libraries.isEmpty())
        assertTrue(visible.latest.isEmpty())
        assertTrue(visible.sectionsWithContent(layout).isEmpty())
    }

    @Test
    fun `sections without content are not rendered`() {
        val content = HomeContent(
            resume = emptyList(),
            nextUp = emptyList(),
            libraries = listOf(
                LibraryView(
                    id = UUID.randomUUID(),
                    name = "Movies",
                    collectionType = null,
                    imageTag = null,
                ),
            ),
            latest = emptyList(),
        )

        assertEquals(
            listOf(HomeSection.LIBRARIES),
            content.sectionsWithContent(HomeLayout()),
        )
        assertEquals(
            emptyList<HomeSection>(),
            content.sectionsWithContent(HomeLayout().withVisibility(HomeSection.LIBRARIES, visible = false)),
        )
    }
}
