package org.jellyfin.mobile.ui.screens.library

import androidx.annotation.StringRes
import org.jellyfin.mobile.R
import org.jellyfin.sdk.model.api.ItemSortBy

/** 排序方式。顺序即菜单顺序：最常用的排在最前。 */
enum class LibrarySort(
    val sortBy: ItemSortBy,
    @StringRes val labelRes: Int,
) {
    NAME(ItemSortBy.SORT_NAME, R.string.browse_sort_name),
    DATE_ADDED(ItemSortBy.DATE_CREATED, R.string.browse_sort_date_added),
    YEAR(ItemSortBy.PRODUCTION_YEAR, R.string.browse_sort_year),
    RATING(ItemSortBy.COMMUNITY_RATING, R.string.browse_sort_rating),
}

/**
 * 落盘的媒体库排序偏好。
 *
 * 按库 ID 存在 DataStore 里（见 `AppPreferences.librarySort`），页面重建、进程重启都能
 * 恢复。存枚举名而不是序号：菜单里插入或调整一个排序项时，老用户的选择不会莫名其妙
 * 变成另一项。
 *
 * 纯值对象，不碰 Android 资源以外的东西，可以在 JVM 单测里直接验证跨版本容错。
 */
data class LibrarySortPreference(
    val sort: LibrarySort = LibrarySort.NAME,
    val ascending: Boolean = true,
) {
    val stored: String
        get() = "${sort.name}$SEPARATOR${if (ascending) ASCENDING else DESCENDING}"

    companion object {
        private const val SEPARATOR = ":"
        private const val ASCENDING = "asc"
        private const val DESCENDING = "desc"

        /**
         * 读不认识的值一律退回默认，而不是让页面崩在解析上：这个值会跨版本留在设备上，
         * 排序项以后可能被删掉或改名。
         */
        fun fromStored(raw: String?): LibrarySortPreference {
            if (raw.isNullOrBlank()) return LibrarySortPreference()
            val parts = raw.split(SEPARATOR)
            val sort = LibrarySort.entries.firstOrNull { it.name == parts[0] }
                ?: return LibrarySortPreference()
            return LibrarySortPreference(sort, parts.getOrNull(1) != DESCENDING)
        }
    }
}
