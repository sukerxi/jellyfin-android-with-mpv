package org.jellyfin.mobile.data.item

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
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
import org.jellyfin.sdk.model.api.request.GetResumeItemsRequest
import org.jellyfin.sdk.model.api.request.GetSeasonsRequest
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
    private val cardImageTypes = setOf(ImageType.PRIMARY)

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
     */
    suspend fun getResumePage(startIndex: Int, limit: Int): ItemPage = withContext(Dispatchers.IO) {
        val result = apiClient.itemsApi.getResumeItems(
            GetResumeItemsRequest(
                userId = requireUserId(),
                startIndex = startIndex,
                limit = limit,
                enableUserData = true,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content
        ItemPage(
            items = result.items.orEmpty().map(BaseItemDto::toCard),
            totalCount = result.totalRecordCount,
        )
    }

    /** 接下来要看的剧集（下一集）。 */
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
        ItemPage(
            items = result.items.orEmpty().map(BaseItemDto::toCard),
            totalCount = result.totalRecordCount,
        )
    }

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
     * 收藏列表。
     *
     * SDK 1.8 的 `UserLibraryApi` 只有"标记/取消标记"，没有列表接口，列表走
     * `Items?isFavorite=true`。类型集和搜索一致：单集也能被收藏，把它排除掉会让
     * "我明明收藏了"变成找不到。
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
        ItemPage(
            items = result.items.orEmpty().map(BaseItemDto::toCard),
            totalCount = result.totalRecordCount,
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

    /** 全库搜索。一次拿 60 条：手机上没有"翻到第 10 页"的场景，够用且请求数最少。 */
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
     * 媒体库分页。第一版只被 P1 的网格用到，放在这里是为了让"排序/筛选参数怎么拼"
     * 只有一处实现；页面只负责把用户的选择传进来。
     */
    suspend fun getLibraryItems(
        libraryId: UUID,
        startIndex: Int,
        limit: Int,
        types: Set<BaseItemKind> = defaultLibraryItemTypes,
        sortBy: ItemSortBy = ItemSortBy.SORT_NAME,
        descending: Boolean = false,
        genres: Collection<String> = emptyList(),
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
                searchTerm = searchTerm,
                startIndex = startIndex,
                limit = limit,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
                enableUserData = true,
            ),
        ).content
        ItemPage(
            items = result.items.orEmpty().map(BaseItemDto::toCard),
            totalCount = result.totalRecordCount,
        )
    }

    private companion object {
        val videoLibraries = setOf(
            CollectionType.MOVIES,
            CollectionType.TVSHOWS,
            CollectionType.BOXSETS,
            CollectionType.HOMEVIDEOS,
            CollectionType.MUSICVIDEOS,
        )

        /**
         * 搜索不按库收窄，但必须收窄类型：不加限制时服务端会把单集、季、章节一起返回来，
         * 一条查询里既有"某剧"又有它下面的每一集，结果看上去像重复。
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
)
