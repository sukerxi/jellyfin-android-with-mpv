package org.jellyfin.mobile.data.item

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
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
    suspend fun getResume(limit: Int = 20): List<MediaCardItem> = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getResumeItems(
            GetResumeItemsRequest(
                userId = requireUserId(),
                limit = limit,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content.items.orEmpty().map { it.toCard() }
    }

    /** 接下来要看的剧集（下一集）。 */
    suspend fun getNextUp(limit: Int = 20): List<MediaCardItem> = withContext(Dispatchers.IO) {
        apiClient.tvShowsApi.getNextUp(
            GetNextUpRequest(
                userId = requireUserId(),
                limit = limit,
                imageTypeLimit = 1,
                enableImageTypes = cardImageTypes,
            ),
        ).content.items.orEmpty().map { it.toCard() }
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
    ): LibraryPage = withContext(Dispatchers.IO) {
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
        LibraryPage(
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

data class LibraryPage(
    val items: List<MediaCardItem>,
    val totalCount: Int,
)
