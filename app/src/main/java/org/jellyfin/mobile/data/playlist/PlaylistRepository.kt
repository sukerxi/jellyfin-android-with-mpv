package org.jellyfin.mobile.data.playlist

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.mobile.data.item.ItemPage
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.data.item.toCard
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.playlistsApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.jellyfin.sdk.model.api.request.GetPlaylistItemsRequest
import java.util.UUID

/**
 * 播放列表里的一条。
 *
 * [playlistItemId] 是"这一条在列表里的位置 id"，和媒体条目自己的 id 不是一回事：
 * 删除、排序都只认前者，同一个片在列表里出现两次时两者会不同。把它和
 * [MediaCardItem] 放在一起，是为了让调用方没法在删除时随手传成媒体 id。
 */
data class PlaylistEntry(
    val card: MediaCardItem,
    val playlistItemId: String?,
)

data class PlaylistPage(
    val entries: List<PlaylistEntry>,
    val totalCount: Int,
)

/**
 * 播放列表的数据入口。
 *
 * 单独于 [org.jellyfin.mobile.data.item.ItemRepository]：列表的展开与增删走
 * `PlaylistsApi`，返回的条目带 playlistItemId，是一套和 `Items` 查询不同的语义。
 * 混进通用条目查询里，每个调用点都得记住"这个 id 是哪种 id"。
 *
 * 列表本身仍然用 `Items?includeItemTypes=Playlist` 查：`PlaylistsApi` 没有"列出所有
 * 播放列表"的接口，播放列表在服务端就是一个普通条目。
 */
class PlaylistRepository(
    private val apiClient: ApiClient,
    private val apiClientController: ApiClientController,
) {
    private suspend fun requireUserId(): UUID =
        apiClientController.loadSavedUser()?.userId ?: error("No signed-in user")

    suspend fun getPlaylists(startIndex: Int, limit: Int): ItemPage = withContext(Dispatchers.IO) {
        val result = apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                recursive = true,
                includeItemTypes = setOf(BaseItemKind.PLAYLIST),
                sortBy = listOf(ItemSortBy.SORT_NAME),
                fields = emptySet(),
                startIndex = startIndex,
                limit = limit,
                enableUserData = true,
                imageTypeLimit = 1,
                enableImageTypes = setOf(ImageType.PRIMARY),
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
     * 列表内容，按用户排定的顺序返回。
     *
     * 不传 sortBy：服务端按 ListItemOrder 排好返回，任何二次排序都会把顺序打乱。
     */
    suspend fun getEntries(
        playlistId: UUID,
        startIndex: Int,
        limit: Int,
    ): PlaylistPage = withContext(Dispatchers.IO) {
        val result = apiClient.playlistsApi.getPlaylistItems(
            GetPlaylistItemsRequest(
                playlistId = playlistId,
                userId = requireUserId(),
                startIndex = startIndex,
                limit = limit,
                fields = emptySet(),
                enableImages = true,
                enableUserData = true,
                imageTypeLimit = 1,
                enableImageTypes = setOf(ImageType.PRIMARY),
            ),
        ).content
        PlaylistPage(
            entries = result.items.orEmpty().map { item ->
                PlaylistEntry(card = item.toCard(), playlistItemId = item.playlistItemId)
            },
            totalCount = result.totalRecordCount,
        )
    }

    /**
     * 从列表里移除条目。
     *
     * 只删"列表项"，不删媒体本身 —— 这正是必须传 playlistItemId 的原因。
     * 没有 playlistItemId 的条目（理论上不该出现）在调用侧就该被过滤掉，
     * 传空的 id 会让服务端 400。
     */
    suspend fun removeEntries(playlistId: UUID, playlistItemIds: Collection<String>) {
        if (playlistItemIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            apiClient.playlistsApi.removeItemFromPlaylist(
                playlistId.toString(),
                playlistItemIds,
            )
        }
    }
}
