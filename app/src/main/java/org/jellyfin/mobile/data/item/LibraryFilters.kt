package org.jellyfin.mobile.data.item

/**
 * 媒体库筛选条件。
 *
 * 全部维度都是"与服务端请求参数一一对应"的：类型（genres）、年份、标签、观看状态、
 * 库内搜索词。不做本地过滤 —— 分页是按服务端过滤后的结果切片的，本地再筛一遍会让
 * "第 2 页"变成第 1 页的子集，页码和总数全对不上。
 *
 * 空集合表示"不限"，和"选中了空结果"不是一回事，所以这里不用 null。
 */
data class LibraryFilters(
    val genres: Set<String> = emptySet(),
    val years: Set<Int> = emptySet(),
    val tags: Set<String> = emptySet(),
    /** null = 全部；true = 只看已看；false = 只看未看。 */
    val played: Boolean? = null,
    val query: String = "",
) {
    val isActive: Boolean
        get() = genres.isNotEmpty() ||
            years.isNotEmpty() ||
            tags.isNotEmpty() ||
            played != null ||
            query.isNotBlank()

    /** 筛选按钮上的角标：每个选中项算一个，搜索词也算一个。 */
    val activeCount: Int
        get() = genres.size + years.size + tags.size +
            (if (played != null) 1 else 0) +
            (if (query.isNotBlank()) 1 else 0)

    companion object {
        val NONE = LibraryFilters()
    }
}

/**
 * 服务端为某个库提供的可选筛选项。
 *
 * 年份降序（新片在前）、其余按名称排序：用户找"2025 年的片"时不会想从 1950 年开始翻。
 * 标签可能非常多，界面侧负责折叠，不在数据层截断 —— 截断会让"我明明有这个标签"变成找不到。
 */
data class LibraryFilterOptions(
    val genres: List<String> = emptyList(),
    val years: List<Int> = emptyList(),
    val tags: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = genres.isEmpty() && years.isEmpty() && tags.isEmpty()
}
