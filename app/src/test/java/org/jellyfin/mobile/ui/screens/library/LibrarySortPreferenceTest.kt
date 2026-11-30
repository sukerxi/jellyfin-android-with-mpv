package org.jellyfin.mobile.ui.screens.library

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 排序偏好的落盘与跨版本容错。
 *
 * 用户明确要求「返回再进来排序不能被重置」，这里钉死的是它的存储格式：按枚举名存，
 * 读不认识的值回默认，而不是把老用户的选择解释成另一个排序。
 */
class LibrarySortPreferenceTest {

    @Test
    fun `round trip keeps sort and direction`() {
        val original = LibrarySortPreference(LibrarySort.DATE_ADDED, ascending = false)
        assertEquals(original, LibrarySortPreference.fromStored(original.stored))
    }

    @Test
    fun `default is name ascending when nothing was stored`() {
        val preference = LibrarySortPreference.fromStored(null)
        assertEquals(LibrarySort.NAME, preference.sort)
        assertTrue(preference.ascending)
    }

    @Test
    fun `blank value falls back to the default`() {
        assertEquals(LibrarySortPreference(), LibrarySortPreference.fromStored("   "))
    }

    @Test
    fun `unknown sort name falls back to the default`() {
        // 以后删掉一个排序项，或用户手动改过 DataStore：不能让页面崩，也不能乱套一个值。
        assertEquals(LibrarySortPreference(), LibrarySortPreference.fromStored("LEGACY_SORT:desc"))
    }

    @Test
    fun `unknown direction is treated as ascending`() {
        val preference = LibrarySortPreference.fromStored("YEAR:sideways")
        assertEquals(LibrarySort.YEAR, preference.sort)
        assertTrue(preference.ascending)
    }

    @Test
    fun `stored value uses names rather than positions`() {
        assertFalse(LibrarySortPreference(LibrarySort.RATING, true).stored.contains("3"))
        assertEquals("RATING:asc", LibrarySortPreference(LibrarySort.RATING, true).stored)
    }
}
