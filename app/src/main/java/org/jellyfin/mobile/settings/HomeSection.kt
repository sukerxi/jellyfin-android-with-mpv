package org.jellyfin.mobile.settings

/**
 * 首页分区。
 *
 * [key] 沿用 jellyfin-web `homesectionN` 的取值，将来若要把这份布局同步给服务端或
 * 与网页端对齐，不需要再做一层映射。
 *
 * 只列原生真的有对应界面的分区：音乐、书籍、直播那几段在原生侧没有落地页，列进设置
 * 里也只会得到一个"打开是空的"开关。
 */
enum class HomeSection(val key: String) {
    LIBRARIES("smalllibrarytiles"),
    RESUME("resume"),
    NEXT_UP("nextup"),
    LATEST("latestmedia"),
    ;

    companion object {
        fun fromKey(key: String): HomeSection? = entries.firstOrNull { it.key == key }
    }
}

/**
 * 首页布局：分区顺序 + 被隐藏的分区。
 *
 * 只记"隐藏"而不是"删除"：Jellyfin 网页版的首页设置也是勾选显示与否，一旦从设置里
 * 删掉某个分区，用户就没有任何入口把它加回来。保留完整枚举 + 一个隐藏集合，重置
 * 布局等同于清空这个集合，不需要额外维护默认值。
 *
 * 这是一个纯值对象，不依赖 Android 资源，顺序/显隐规则可以在 JVM 单测里直接验证。
 */
data class HomeLayout(
    val order: List<HomeSection> = DEFAULT_ORDER,
    val hidden: Set<HomeSection> = emptySet(),
    /**
     * 首页不展示的媒体库（按库 ID 记）。
     *
     * 比分区再细一层：关掉「我的媒体」是四块都不画，关掉某个库只影响它的磁贴和它那行
     * 「最近添加」。库是服务端下发的，数量与 ID 都会变，所以按 ID 存而不是按位置存 ——
     * 新增一个库不应该把原来的隐藏关系整体错位。
     */
    val hiddenLibraries: Set<String> = emptySet(),
) {
    /** 实际渲染的分区，已按 [order] 排好并剔除隐藏项。 */
    val visibleSections: List<HomeSection>
        get() = order.filterNot(hidden::contains)

    val visibleCount: Int
        get() = visibleSections.size

    fun isVisible(section: HomeSection): Boolean = section !in hidden

    /**
     * 某个库是否出现在首页。
     *
     * 允许把所有库都关掉：首页还有「继续观看」这些分区，不一定会空；真的一片空白时
     * 首页会落到空态，比强行留一个用户明确不想看的库更诚实。
     */
    fun isLibraryVisible(libraryId: String): Boolean = libraryId !in hiddenLibraries

    fun withLibraryVisibility(libraryId: String, visible: Boolean): HomeLayout = when {
        visible -> if (libraryId in hiddenLibraries) {
            copy(hiddenLibraries = hiddenLibraries - libraryId)
        } else {
            this
        }

        libraryId in hiddenLibraries -> this
        else -> copy(hiddenLibraries = hiddenLibraries + libraryId)
    }

    /**
     * 隐藏 / 显示某个分区。
     *
     * 不允许把最后一个可见分区也关掉：首页会变成一块空白，而"所有分区都被隐藏"这种
     * 状态在设置页里没有任何提示能解释清楚。调用方把开关的可用性绑在 [visibleCount]
     * 上，这里再做一次兜底。
     */
    fun withVisibility(section: HomeSection, visible: Boolean): HomeLayout = when {
        visible -> copy(hidden = hidden - section)
        section in hidden -> this
        visibleCount <= 1 -> this
        else -> copy(hidden = hidden + section)
    }

    /**
     * 在可见分区之间上移 / 下移。
     *
     * 交换对象是"相邻的可见分区"，不是 [order] 里相邻的那一项：隐藏的分区不占版面，
     * 如果和隐藏项交换，用户点一次箭头会发现界面上毫无变化。
     */
    fun moved(section: HomeSection, offset: Int): HomeLayout {
        val visible = visibleSections
        val from = visible.indexOf(section)
        val to = from + offset
        if (from < 0 || to !in visible.indices) return this
        val target = visible[to]
        val reordered = order.toMutableList()
        val fromIndex = reordered.indexOf(section)
        val toIndex = reordered.indexOf(target)
        reordered[fromIndex] = target
        reordered[toIndex] = section
        return copy(order = reordered)
    }

    /** 落盘用的顺序串，例如 `smalllibrarytiles,resume,nextup,latestmedia`。 */
    val storedOrder: String
        get() = order.joinToString(SEPARATOR) { it.key }

    /** 落盘用的隐藏串。按枚举顺序输出，保证同样的集合得到同样的字符串。 */
    val storedHidden: String
        get() = HomeSection.entries.filter(hidden::contains).joinToString(SEPARATOR) { it.key }

    /** 落盘用的隐藏库串。排序后输出，避免同一份集合因为加入顺序不同而反复重写。 */
    val storedHiddenLibraries: String
        get() = hiddenLibraries.sorted().joinToString(SEPARATOR)

    companion object {
        private const val SEPARATOR = ","

        val DEFAULT_ORDER: List<HomeSection> = listOf(
            // 顺序对齐 jellyfin-web 的 constants/homeSectionType.ts：默认是「我的媒体 →
            // 继续观看 → 继续听 → 继续读 → 直播 → 接下来 → 最近添加」。原生没有中间
            // 三段，保留的这四段照原顺序排。
            HomeSection.LIBRARIES,
            HomeSection.RESUME,
            HomeSection.NEXT_UP,
            HomeSection.LATEST,
        )

        /**
         * 从两段落盘字符串还原布局。
         *
         * 容错是必须的：这两个值会跨版本存在设备上，以后删掉某个分区、或用户手动改过
         * DataStore，都可能留下无法识别的 key。未知 key 丢弃、缺失的分区补到末尾，
         * 保证任何输入都能得到一份完整布局。
         */
        fun fromStored(
            rawOrder: String?,
            rawHidden: String?,
            rawHiddenLibraries: String? = null,
        ): HomeLayout {
            val parsedOrder = rawOrder
                ?.split(SEPARATOR)
                ?.mapNotNull(HomeSection::fromKey)
                ?.distinct()
                .orEmpty()
            val order = parsedOrder + DEFAULT_ORDER.filterNot(parsedOrder::contains)
            val accepted = order.toSet()
            val hidden = rawHidden
                ?.split(SEPARATOR)
                ?.mapNotNull(HomeSection::fromKey)
                ?.filter(accepted::contains)
                ?.toSet()
                .orEmpty()
            // 存储被改坏时兜底：至少留第一个可见，别让首页无条件空白。
            val safeHidden = if (hidden.size >= order.size) hidden - order.first() else hidden
            // 库 ID 不做格式校验：不认识的 ID 匹配不到任何库，等于没写，删库留下的残留
            // 也会因此自然失效；过滤空串只是为了不把空串当成一个"库"。
            val hiddenLibraries = rawHiddenLibraries
                ?.split(SEPARATOR)
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                ?.toSet()
                .orEmpty()
            return HomeLayout(order = order, hidden = safeHidden, hiddenLibraries = hiddenLibraries)
        }
    }
}
