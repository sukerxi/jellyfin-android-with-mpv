package org.jellyfin.mobile.data.item

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.filterApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.playStateApi
import org.jellyfin.sdk.api.client.extensions.tvShowsApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.api.client.extensions.userViewsApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.request.GetEpisodesRequest
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.jellyfin.sdk.model.api.request.GetLatestMediaRequest
import org.jellyfin.sdk.model.api.request.GetNextUpRequest
import org.jellyfin.sdk.model.api.request.GetSeasonsRequest
import org.jellyfin.sdk.model.api.request.GetSimilarItemsRequest
import java.util.UUID

/**
 * 浏览界面的唯一数据入口。
 *
 * 为什么不做成每个页面一个 Repository：Jellyfin 的条目查询本质只有一条路径
 * （`Items` 的各种变体），拆开之后"继续观看该带哪些字段""剧集该回退到哪张图"这类
 * 判断会散落到各 ViewModel 里，最后每个页面的海报尺寸、副标题格式都不一致。
 *
 * 用户 id 不缓存：切换账号时单例不会重建，缓存下来的 id 会让新账号读到旧账号的
 * 观看进度。Room 查询在 IO 线程，代价远小于一次网络请求。
 */
class ItemRepository(
    private val apiClient: ApiClient,
    private val apiClientController: ApiClientController,
) {
    /**
     * 列表响应里要带回哪些图片 tag。
     *
     * 除了主图还要 Thumb / Backdrop：继续观看与「接下来」整屏用 16:9 横卡，
     * 电影/特别篇得能拿到真正的横图，否则只能把竖海报硬裁成一条。
     */
    private val cardImageTypes = setOf(ImageType.PRIMARY, ImageType.THUMB, ImageType.BACKDROP)

    private suspend fun requireUserId(): UUID =
        apiClientController.loadSavedUser()?.userId ?: error("No signed-in user")

    suspend fun getViews(): List<LibraryView> = withContext(Dispatchers.IO) {
        apiClient.userViewsApi.getUserViews(userId = requireUserId()).content
            .items.orEmpty()
            .map { it.toLibraryView() }
    }

    /** 继续观看。服务端按最后播放时间排序，这里不再二次排序。 */
    suspend fun getResume(limit: Int = 20): List<MediaCardItem> =
        getResumePage(startIndex = 0, limit = limit).items

    /**
     * 继续观看分页。
     *
     * 首页那一行只取前 20 条（横向滑动本身就不适合放更多），"全部"页则要能一路翻完，
     * 所以两个入口共用这一个实现，只有 startIndex/limit 不同。
     *
     * 返回值只含"还没看完、且能直接播"的条目，见 [resumeItemsRequest] 与
     * [resumableOnly]。滤掉条目后继续往后取，直到凑满一页或服务端见底：否则首页
     * 那一行会莫名少几条，"全部"页在遇到一整页容器时甚至会显示成空的。
     * [ItemPage.nextStartIndex] 记的是已经消费掉的服务端偏移，翻页必须用它，不能用显示条数。
     */
    suspend fun getResumePage(startIndex: Int, limit: Int): ItemPage = withContext(Dispatchers.IO) {
        val userId = requireUserId()
        val items = mutableListOf<MediaCardItem>()
        var offset = startIndex
        var total = 0
        var rounds = 0
        while (items.size < limit && rounds < MAX_RESUME_FETCHES) {
            rounds++
            val result = apiClient.itemsApi.getResumeItems(
                resumeItemsRequest(
                    userId = userId,
                    startIndex = offset,
                    limit = limit - items.size,
                    imageTypes = cardImageTypes,
                ),
            ).content
            val raw = result.items.orEmpty()
            total = result.totalRecordCount
            items += raw.map(BaseItemDto::toCard).resumableOnly()
            offset += raw.size
            // 服务端提前返回空页、或已经读到总数时收手，避免空转。
            if (raw.isEmpty() || offset >= total) break
        }
        ItemPage(items = items, totalCount = total, nextStartIndex = offset)
    }

    /** 接下来要看的剧集（下一集）。同样只保留能直接播的条目。 */
    suspend fun getNextUp(limit: Int = 20): List<MediaCardItem> =
        getNextUpPage(startIndex = 0, limit = limit).items

    suspend fun getNextUpPage(startIndex: Int, limit: Int): ItemPage = withContext(Dispatchers.IO) {
        val result = apiClient.tvShowsApi.getNextUp(
            GetNextUpRequest(
                userId = requireUserId(),
                startIndex = startIndex,
                limit = limit,
                enableUserData = true,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content
        val raw = result.items.orEmpty()
        ItemPage(
            items = raw.map(BaseItemDto::toCard).playableVideosOnly(),
            totalCount = result.totalRecordCount,
            nextStartIndex = startIndex + raw.size,
        )
    }

    /**
     * 每个库的「最近添加」。
     *
     * 刻意沿用 jellyfin-web 的行为：不带 IncludeItemTypes / GroupItems，服务端返回什么
     * 就展示什么 —— 新加的某一集（「第 9 集」）、某一季（「第 2 季」）和作品本身
     * （Series / Movie）会一起出现。这就是「最近添加」的语义：告诉用户库里刚进了什么，
     * 把单集过滤掉等于把最新入库的内容藏起来。
     *
     * 老版不会高矮不齐，靠的是整行统一竖海报 + `preferParentPoster`
     * （见 [MediaCardItem.posterImage]），不是靠过滤类型。所以这里只取数据，比例由页面
     * 整屏指定、图片由 `toCard()` 选好。
     */
    suspend fun getLatest(parentId: UUID, limit: Int = 16): List<MediaCardItem> = withContext(Dispatchers.IO) {
        apiClient.userLibraryApi.getLatestMedia(
            GetLatestMediaRequest(
                parentId = parentId,
                userId = requireUserId(),
                limit = limit,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content.map { it.toCard() }
    }

    suspend fun getDetail(itemId: UUID): ItemDetail = withContext(Dispatchers.IO) {
        apiClient.userLibraryApi.getItem(itemId = itemId, userId = requireUserId()).content.toDetail()
    }

    /**
     * 演职人员。
     *
     * `getItem` 不接受 `fields` 参数，服务端就不会返回 `People`，所以这里单独走一次
     * `Items?ids=`，只要这一个字段。没有演职人员不该让整个详情页失败，因此返回空表
     * 而不是抛异常由调用方兜底 —— 兜底逻辑写在这里一次，页面里就不用到处 try。
     */
    suspend fun getPeople(itemId: UUID): List<PersonCard> = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                ids = listOf(itemId),
                fields = setOf(ItemFields.PEOPLE),
            ),
        ).content.items.orEmpty()
            .firstOrNull()
            ?.people
            .orEmpty()
            .map { person -> person.toCard(person.id) }
            // 同一个人可能同时挂"演员/导演"两条，头像和名字重复出现只是噪音。
            .distinctBy { it.id }
            .take(MAX_PEOPLE)
    }

    /**
     * 相似推荐。
     *
     * 服务端按类型/标签/同系列算，我们没有同等信息，不本地兜底：结果为空就不显示
     * 这一行，而不是拿"同一分类的最新片"冒充相似。
     */
    suspend fun getSimilar(itemId: UUID, limit: Int = 12): List<MediaCardItem> =
        withContext(Dispatchers.IO) {
            apiClient.libraryApi.getSimilarItems(
                GetSimilarItemsRequest(
                    itemId = itemId,
                    userId = requireUserId(),
                    limit = limit,
                ),
            ).content.items.orEmpty().map(BaseItemDto::toCard)
        }

    /**
     * 收藏列表。
     *
     * SDK 1.8 的 `UserLibraryApi` 只有"标记/取消标记"，没有列表接口，列表走
     * `Items?isFavorite=true`。类型集和搜索一致：单集也能被收藏，把它排除掉会让
     * "我明明收藏了"变成找不到；网格整屏 2:3，单集卡用剧集海报不会撑乱行高。
     */
    suspend fun getFavoritesPage(startIndex: Int, limit: Int): ItemPage = withContext(Dispatchers.IO) {
        val result = apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                recursive = true,
                isFavorite = true,
                includeItemTypes = searchableTypes,
                sortBy = listOf(ItemSortBy.SORT_NAME),
                fields = emptySet(),
                startIndex = startIndex,
                limit = limit,
                enableUserData = true,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content
        val raw = result.items.orEmpty()
        ItemPage(
            items = raw.map(BaseItemDto::toCard),
            totalCount = result.totalRecordCount,
            nextStartIndex = startIndex + raw.size,
        )
    }

    /**
     * 收藏 / 取消收藏。
     *
     * 走 `/UserFavoriteItems/{itemId}`：一次只影响一个条目，返回的 UserItemDataDto 里
     * 就是最新的 isFavorite。剧集（series）上调用不会连带改单集，和网页端一致。
     */
    suspend fun setFavorite(itemId: UUID, favorite: Boolean) = withContext(Dispatchers.IO) {
        val userId = requireUserId()
        if (favorite) {
            apiClient.userLibraryApi.markFavoriteItem(itemId = itemId, userId = userId)
        } else {
            apiClient.userLibraryApi.unmarkFavoriteItem(itemId = itemId, userId = userId)
        }
        Unit
    }

    /**
     * 标记已看 / 未看。
     *
     * 标已看时服务端会把该条目的续播位置清零；标未看不会恢复旧进度，所以详情页
     * 在本地也要同步这两个字段，否则界面显示的按钮语义和服务端状态对不上。
     */
    suspend fun setPlayed(itemId: UUID, played: Boolean) = withContext(Dispatchers.IO) {
        val userId = requireUserId()
        if (played) {
            apiClient.playStateApi.markPlayedItem(itemId = itemId, userId = userId)
        } else {
            apiClient.playStateApi.markUnplayedItem(itemId = itemId, userId = userId)
        }
        Unit
    }

    /**
     * 全库搜索。一次拿 60 条：手机上没有"翻到第 10 页"的场景，够用且请求数最少。
     *
     * 类型含单集：搜一集的名字是合理诉求。结果整屏统一海报（SearchScreen 指定 shape），
     * 单集卡优先用所属剧集海报，所以不会像以前那样横图竖图混排。
     */
    suspend fun search(term: String, limit: Int = 60): List<MediaCardItem> = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                recursive = true,
                includeItemTypes = searchableTypes,
                searchTerm = term,
                limit = limit,
                sortBy = listOf(ItemSortBy.SORT_NAME),
                fields = emptySet(),
                enableUserData = true,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content.items.orEmpty().map { it.toCard() }
    }

    suspend fun getSeasons(seriesId: UUID): List<SeasonSummary> = withContext(Dispatchers.IO) {
        apiClient.tvShowsApi.getSeasons(
            GetSeasonsRequest(
                seriesId = seriesId,
                userId = requireUserId(),
                enableImages = false,
            ),
        ).content.items.orEmpty().map { season ->
            SeasonSummary(
                id = season.id,
                name = season.name.orEmpty(),
                indexNumber = season.indexNumber,
            )
        }
    }

    /**
     * 合集（BoxSet）的子项。
     *
     * 合集本身没有媒体流：把合集的 id 交给播放器只会得到一个"无法播放"。它下面的
     * 条目才是能播的东西，所以详情页要靠这份列表来建播放队列。
     *
     * 不传 sortBy：合集内的顺序是用户手动排的，服务端默认按它返回；套一套名称排序
     * 会把这个顺序打乱。
     */
    suspend fun getBoxSetItems(collectionId: UUID): List<MediaCardItem> = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                parentId = collectionId,
                recursive = false,
                fields = emptySet(),
                enableUserData = true,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content.items.orEmpty().map { it.toCard() }
    }

    suspend fun getEpisodes(seriesId: UUID, seasonId: UUID): List<MediaCardItem> = withContext(Dispatchers.IO) {
        apiClient.tvShowsApi.getEpisodes(
            GetEpisodesRequest(
                seriesId = seriesId,
                userId = requireUserId(),
                seasonId = seasonId,
                fields = emptySet(),
                enableImages = true,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
                sortBy = ItemSortBy.INDEX_NUMBER,
            ),
        ).content.items.orEmpty().map { it.toCard() }
    }

    /**
     * 某一季下的单集。
     *
     * 「最近添加」会把新入库的「第 N 季」直接摆在首页，点进去是季详情；它拿不到
     * seriesId 去走 /Shows/{seriesId}/Episodes，所以按 parentId 取季下的单集。
     * 排序与 [getEpisodes] 一致，否则详情页的集序和剧集详情里的不一致。
     */
    suspend fun getSeasonEpisodes(seasonId: UUID): List<MediaCardItem> = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                parentId = seasonId,
                includeItemTypes = setOf(BaseItemKind.EPISODE),
                sortBy = listOf(ItemSortBy.INDEX_NUMBER),
                fields = emptySet(),
                enableUserData = true,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content.items.orEmpty().map { it.toCard() }
    }

    /**
     * 媒体库分页。
     *
     * 排序/筛选参数怎么拼只在这一处实现，页面只负责把用户的选择传进来。
     * 筛选全部交给服务端：分页是服务端切好的，本地再筛一遍会让页码和总数对不上。
     */
    suspend fun getLibraryItems(
        libraryId: UUID,
        startIndex: Int,
        limit: Int,
        types: Set<BaseItemKind> = defaultLibraryItemTypes,
        sortBy: ItemSortBy = ItemSortBy.SORT_NAME,
        descending: Boolean = false,
        genres: Collection<String> = emptyList(),
        years: Collection<Int> = emptyList(),
        tags: Collection<String> = emptyList(),
        played: Boolean? = null,
        searchTerm: String? = null,
    ): ItemPage = withContext(Dispatchers.IO) {
        val result = apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                parentId = libraryId,
                recursive = true,
                includeItemTypes = types,
                sortBy = listOf(sortBy),
                sortOrder = listOf(if (descending) SortOrder.DESCENDING else SortOrder.ASCENDING),
                fields = emptySet(),
                genres = genres,
                years = years,
                tags = tags,
                // 三态：null 不传（服务端当"不限"），true/false 才是真的筛。
                isPlayed = played,
                searchTerm = searchTerm,
                startIndex = startIndex,
                limit = limit,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
                enableUserData = true,
            ),
        ).content
        val raw = result.items.orEmpty()
        ItemPage(
            items = raw.map(BaseItemDto::toCard),
            totalCount = result.totalRecordCount,
            nextStartIndex = startIndex + raw.size,
        )
    }

    /**
     * 某个库可用的筛选项（类型/年份/标签）。
     *
     * 走 `Items/Filters`（legacy 版）：新版 `QueryFilters` 只给类型和标签，年份在 legacy
     * 里才有 —— 而年份恰恰是媒体库最常用的一个筛选维度。
     */
    suspend fun getLibraryFilterOptions(
        libraryId: UUID,
        types: Set<BaseItemKind>,
    ): LibraryFilterOptions = withContext(Dispatchers.IO) {
        val result = apiClient.filterApi.getQueryFiltersLegacy(
            userId = requireUserId(),
            parentId = libraryId,
            includeItemTypes = types,
        ).content
        LibraryFilterOptions(
            genres = result.genres.orEmpty().sorted(),
            // 年份降序：找"今年的新片"是主要用法，从最早的年份开始翻没有意义。
            years = result.years.orEmpty().sortedDescending(),
            tags = result.tags.orEmpty().sorted(),
        )
    }

    private companion object {
        /** 详情页横向滚动，再多也没人翻到底；服务端返回的第一批通常正是主要演员。 */
        const val MAX_PEOPLE = 16

        /**
         * 继续观看一页最多补几次。
         *
         * 服务端返回的条目被 [playableVideosOnly] 滤掉时要往后补，但补的次数必须有上限：
         * 版本不匹配的服务端若忽略 `startIndex`，无限补就会变成死循环。
         */
        const val MAX_RESUME_FETCHES = 5

        val videoLibraries = setOf(
            CollectionType.MOVIES,
            CollectionType.TVSHOWS,
            CollectionType.BOXSETS,
            CollectionType.HOMEVIDEOS,
            CollectionType.MUSICVIDEOS,
        )

        /**
         * 搜索不按库收窄，但必须收窄类型：不加限制时服务端会把季、章节、合集文件夹
         * 一起返回来，一条查询里既有「某剧」又有它下面的每一集，结果看上去像重复。
         * 单集保留：它是可搜、可收藏、可播放的条目。
         */
        val searchableTypes = setOf(
            BaseItemKind.MOVIE,
            BaseItemKind.SERIES,
            BaseItemKind.EPISODE,
            BaseItemKind.BOX_SET,
            BaseItemKind.MUSIC_VIDEO,
            BaseItemKind.VIDEO,
            BaseItemKind.PLAYLIST,
        )
    }
}

/**
 * 一页条目。列表页只关心"画什么"和"还有没有下一页"，两者都在这里。
 *
 * 不叫 LibraryPage：继续观看、接下来这些行也在用同一套分页，它们的父级不是媒体库。
 */
data class ItemPage(
    val items: List<MediaCardItem>,
    val totalCount: Int,
    /**
     * 下一页在服务端的起点。
     *
     * 不能拿 `items.size` 累加：仓库层会过滤掉不可播/已看完的条目（见
     * [resumableOnly]），"显示的条数"和"已经消费的服务端条数"就不再相等。
     * 用显示条数当偏移会重复拉同一批，而网格用 id 作 key，重复项会直接崩。
     */
    val nextStartIndex: Int,
)
