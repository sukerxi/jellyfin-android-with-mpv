package org.jellyfin.mobile.data.item

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.collectionApi
import org.jellyfin.sdk.api.client.extensions.itemRefreshApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.playlistsApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CreatePlaylistDto
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MetadataRefreshMode
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import java.util.UUID

/**
 * 详情页「更多」菜单里的**条目级动作**：权限、集合、播放列表、删除、刷新、串流地址。
 *
 * 拆成四个仓库而不是一个大而全的 ItemActionsRepository：元数据、图片、字幕各自要处理的
 * 协议完全不同（元数据要整包回传 DTO、图片上传要手写 Base64 HTTP、字幕要区分内外挂），
 * 混在一个类里时任何一处改动都要重新读一遍另外三块。这里只留下"对条目本身的操作"，
 * 每个方法都对应菜单上的一项。
 *
 * 所有方法都在 IO 线程执行；权限由服务端最终裁决，这里只负责把结果如实抛给调用方。
 */
class ItemActionsRepository(
    private val apiClient: ApiClient,
    private val apiClientController: ApiClientController,
) {
    private suspend fun requireUserId(): UUID =
        apiClientController.loadSavedUser()?.userId ?: error("No signed-in user")

    /** 当前账号的策略。取不到时按"什么都不能管"处理，菜单只剩普通动作。 */
    suspend fun loadPermissions(): ActionPermissions = withContext(Dispatchers.IO) {
        val policy = apiClient.userApi.getCurrentUser().content.policy ?: return@withContext ActionPermissions()
        ActionPermissions(
            canManageCollections = policy.isAdministrator || policy.enableCollectionManagement,
            canManageSubtitles = policy.isAdministrator || policy.enableSubtitleManagement,
            canManageMetadata = policy.isAdministrator,
            canManageImages = policy.isAdministrator,
            canDelete = policy.isAdministrator || policy.enableContentDeletion,
            canDownload = policy.enableContentDownloading,
        )
    }

    // ---------------------------------------------------------------- 集合

    suspend fun getCollections(): List<NamedOption> = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                recursive = true,
                includeItemTypes = setOf(BaseItemKind.BOX_SET),
                sortBy = listOf(ItemSortBy.SORT_NAME),
                fields = setOf(ItemFields.CHILD_COUNT),
                enableUserData = false,
            ),
        ).content.items.orEmpty().map { item ->
            NamedOption(id = item.id, name = item.name.orEmpty(), itemCount = item.childCount)
        }
    }

    /** 新建集合，并把当前条目直接放进去：先建空集合再添加会多一次往返，也容易出现空集合。 */
    suspend fun createCollection(name: String, itemId: UUID): UUID = withContext(Dispatchers.IO) {
        apiClient.collectionApi.createCollection(
            name = name,
            ids = listOf(itemId.toString()),
        ).content.id
    }

    suspend fun addToCollection(collectionId: UUID, itemId: UUID) = withContext(Dispatchers.IO) {
        apiClient.collectionApi.addToCollection(
            collectionId = collectionId,
            ids = listOf(itemId),
        )
        Unit
    }

    // -------------------------------------------------------------- 播放列表

    suspend fun getPlaylists(): List<NamedOption> = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                recursive = true,
                includeItemTypes = setOf(BaseItemKind.PLAYLIST),
                sortBy = listOf(ItemSortBy.SORT_NAME),
                fields = setOf(ItemFields.CHILD_COUNT),
                enableUserData = false,
            ),
        ).content.items.orEmpty().map { item ->
            NamedOption(id = item.id, name = item.name.orEmpty(), itemCount = item.childCount)
        }
    }

    suspend fun createPlaylist(name: String, itemId: UUID) = withContext(Dispatchers.IO) {
        apiClient.playlistsApi.createPlaylist(
            CreatePlaylistDto(
                name = name,
                ids = listOf(itemId),
                userId = requireUserId(),
                users = emptyList(),
                isPublic = false,
            ),
        )
        Unit
    }

    suspend fun addToPlaylist(playlistId: UUID, itemId: UUID) = withContext(Dispatchers.IO) {
        apiClient.playlistsApi.addItemToPlaylist(
            playlistId = playlistId,
            ids = listOf(itemId),
            userId = requireUserId(),
        )
        Unit
    }

    // ------------------------------------------------------------ 删除 / 刷新

    /**
     * 从服务器媒体库删除条目。
     *
     * 服务端文档写的是「deletes an item from the library and filesystem」——磁盘文件
     * 一起删掉，所以界面上必须先给一个明确的确认框。
     */
    suspend fun deleteItem(itemId: UUID) = withContext(Dispatchers.IO) {
        apiClient.libraryApi.deleteItem(itemId)
        Unit
    }

    suspend fun refreshMetadata(itemId: UUID, mode: MetadataRefresh) = withContext(Dispatchers.IO) {
        val options = when (mode) {
            // 只补空字段：默认模式，不动已有内容。
            MetadataRefresh.MISSING -> Triple(MetadataRefreshMode.DEFAULT, MetadataRefreshMode.DEFAULT, false)
            // 全量替换：元数据和图片都要覆盖，否则"替换"名不副实。
            MetadataRefresh.FULL -> Triple(MetadataRefreshMode.FULL_REFRESH, MetadataRefreshMode.FULL_REFRESH, true)
            // 只扫描文件：图片完全不碰，否则一次扫描会把外挂图重算一遍。
            MetadataRefresh.SCAN -> Triple(MetadataRefreshMode.VALIDATION_ONLY, MetadataRefreshMode.NONE, false)
        }
        val (metadataMode, imageMode, replaceAll) = options
        apiClient.itemRefreshApi.refreshItem(
            itemId = itemId,
            metadataRefreshMode = metadataMode,
            imageRefreshMode = imageMode,
            replaceAllMetadata = replaceAll,
            replaceAllImages = replaceAll,
        )
        Unit
    }

    // ------------------------------------------------------------ 串流地址

    /**
     * 直连串流地址。
     *
     * 和网页版「复制串流 URL」一致：`static=true` 表示不转码，`api_key` 让外部播放器
     * 无需额外带头。MediaSourceId 对单文件条目就是条目自己的 id。
     */
    fun streamUrl(itemId: UUID): String {
        val baseUrl = apiClient.baseUrl.orEmpty().trimEnd('/')
        return "$baseUrl/Videos/$itemId/stream?static=true&mediaSourceId=$itemId&api_key=${apiClient.accessToken}"
    }
}
