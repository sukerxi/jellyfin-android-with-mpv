package org.jellyfin.mobile.data.item

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.collectionApi
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.itemRefreshApi
import org.jellyfin.sdk.api.client.extensions.itemUpdateApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.playlistsApi
import org.jellyfin.sdk.api.client.extensions.subtitleApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CreatePlaylistDto
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.MetadataRefreshMode
import org.jellyfin.sdk.model.api.UploadSubtitleDto
import org.jellyfin.sdk.model.api.VideoRangeType
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID

/**
 * 详情页「更多」菜单背后的服务端操作。
 *
 * 单独一个仓库而不是继续往 [ItemRepository] 里塞：那些方法全是「浏览时读数据」，
 * 这里是「对单个条目做写操作 + 管理动作」，失败语义、权限要求、刷新策略都不同，
 * 混在一起会让浏览仓库出现一堆只有管理界面才走的分支。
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

    // -------------------------------------------------------------- 元数据

    suspend fun getMetadata(itemId: UUID): BaseItemDto = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                ids = listOf(itemId),
                fields = setOf(ItemFields.GENRES, ItemFields.OVERVIEW, ItemFields.ORIGINAL_TITLE),
            ),
        ).content.items.orEmpty().firstOrNull() ?: error("Item not found: $itemId")
    }

    /**
     * 保存元数据。
     *
     * 必须提交完整 DTO：服务端的 UpdateItem 会把请求里的 Name/Overview/年份等字段
     * 直接赋给条目（空值就是清空），只发改动字段等于把其余字段全部抹掉。调用方拿到
     * 的是 [getMetadata] 的原样对象，只改用户编辑过的那几个字段。
     */
    suspend fun updateMetadata(itemId: UUID, dto: BaseItemDto) = withContext(Dispatchers.IO) {
        apiClient.itemUpdateApi.updateItem(itemId = itemId, data = dto)
        Unit
    }

    // ---------------------------------------------------------------- 图片

    suspend fun getImages(itemId: UUID): List<ItemImage> = withContext(Dispatchers.IO) {
        apiClient.imageApi.getItemImageInfos(itemId).content.map { info ->
            ItemImage(
                type = info.imageType,
                index = info.imageIndex ?: 0,
                tag = info.imageTag,
                width = info.width,
                height = info.height,
                size = info.size,
            )
        }
    }

    /**
     * 上传一张图替换指定类型。
     *
     * SDK 1.8 没有暴露这个接口（只有删除和"按 URL 设置"），而服务端 `POST
     * /Items/{id}/Images/{type}` 的约定是：Content-Type 必须是 image 类型，body 是图片
     * 字节的 **Base64 文本**。所以这里直接走一次 HTTP，不为了一个上传引入 multipart 依赖。
     */
    suspend fun uploadImage(itemId: UUID, type: ImageType, bytes: ByteArray, mimeType: String) =
        withContext(Dispatchers.IO) {
            val baseUrl = apiClient.baseUrl.orEmpty().trimEnd('/')
            val imageType = type.serialName
            val url = URL("$baseUrl/Items/$itemId/Images/$imageType?api_key=${apiClient.accessToken}")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", mimeType)
                connection.outputStream.use { output ->
                    output.write(Base64.encodeToString(bytes, Base64.NO_WRAP).toByteArray())
                }
                val code = connection.responseCode
                if (code !in 200..299) {
                    val message = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    throw IOException("Image upload failed: HTTP $code $message")
                }
            } finally {
                connection.disconnect()
            }
        }

    suspend fun deleteImage(itemId: UUID, type: ImageType, index: Int) = withContext(Dispatchers.IO) {
        apiClient.imageApi.deleteItemImage(itemId = itemId, imageType = type, imageIndex = index)
        Unit
    }

    // ---------------------------------------------------------------- 字幕

    /** 当前条目的字幕轨。合集/剧集没有媒体源，返回空表。 */
    suspend fun getSubtitles(itemId: UUID): List<SubtitleTrack> = withContext(Dispatchers.IO) {
        mediaSource(itemId)?.mediaStreams.orEmpty()
            .filter { it.type == MediaStreamType.SUBTITLE }
            .map { it.toSubtitleTrack() }
    }

    suspend fun uploadSubtitle(
        itemId: UUID,
        bytes: ByteArray,
        format: String,
        language: String,
    ) = withContext(Dispatchers.IO) {
        apiClient.subtitleApi.uploadSubtitle(
            itemId = itemId,
            data = UploadSubtitleDto(
                language = language,
                format = format,
                isForced = false,
                isHearingImpaired = false,
                data = Base64.encodeToString(bytes, Base64.NO_WRAP),
            ),
        )
        Unit
    }

    suspend fun deleteSubtitle(itemId: UUID, index: Int) = withContext(Dispatchers.IO) {
        apiClient.subtitleApi.deleteSubtitle(itemId = itemId, index = index)
        Unit
    }

    suspend fun searchRemoteSubtitles(itemId: UUID, language: String): List<RemoteSubtitleOption> =
        withContext(Dispatchers.IO) {
            apiClient.subtitleApi.searchRemoteSubtitles(
                itemId = itemId,
                language = language,
                isPerfectMatch = false,
            ).content.map { subtitle ->
                RemoteSubtitleOption(
                    id = subtitle.id.orEmpty(),
                    name = subtitle.name.orEmpty(),
                    format = subtitle.format,
                    downloadCount = subtitle.downloadCount,
                )
            }
        }

    suspend fun downloadRemoteSubtitle(itemId: UUID, subtitleId: String) = withContext(Dispatchers.IO) {
        apiClient.subtitleApi.downloadRemoteSubtitles(itemId = itemId, subtitleId = subtitleId)
        Unit
    }

    // ------------------------------------------------------------ 媒体信息

    suspend fun getMediaInfo(itemId: UUID): ItemMediaInfo? = withContext(Dispatchers.IO) {
        val source = mediaSource(itemId) ?: return@withContext null
        ItemMediaInfo(
            container = source.container,
            size = source.size,
            bitrate = source.bitrate,
            runtimeTicks = source.runTimeTicks,
            video = source.mediaStreams.orEmpty()
                .filter { it.type == MediaStreamType.VIDEO }
                .map { it.toVideoTrack() },
            audio = source.mediaStreams.orEmpty()
                .filter { it.type == MediaStreamType.AUDIO }
                .map { it.toAudioTrack() },
            subtitles = source.mediaStreams.orEmpty()
                .filter { it.type == MediaStreamType.SUBTITLE }
                .map { it.toSubtitleTrack() },
        )
    }

    /** 取第一个媒体源：手机上多版本片源是少数，需要区分时再扩展成版本选择。 */
    private suspend fun mediaSource(itemId: UUID): MediaSourceInfo? =
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                ids = listOf(itemId),
                fields = setOf(ItemFields.MEDIA_SOURCES),
            ),
        ).content.items.orEmpty()
            .firstOrNull()
            ?.mediaSources
            ?.firstOrNull()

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

    private fun MediaStream.toSubtitleTrack(): SubtitleTrack = SubtitleTrack(
        index = index,
        title = displayTitle ?: listOfNotNull(language, codec?.uppercase(Locale.ROOT))
            .joinToString(" · ")
            .ifBlank { "Subtitle $index" },
        language = language,
        codec = codec,
        isExternal = isExternal,
        isForced = isForced,
        isHearingImpaired = isHearingImpaired,
    )

    private fun MediaStream.toVideoTrack(): MediaTrack = MediaTrack(
        title = displayTitle ?: listOfNotNull(codec?.uppercase(Locale.ROOT), width?.let { "${it}p" })
            .joinToString(" · ")
            .ifBlank { "Video $index" },
        details = buildList {
            if (width != null && height != null) add("${width}×${height}")
            bitRate?.takeIf { it > 0 }?.let { add(formatBitrate(it)) }
            averageFrameRate?.takeIf { it > 0 }?.let { add("%.3f fps".format(Locale.US, it).trimEnd('0').trimEnd('.')) }
            bitDepth?.let { add("$it bit") }
            // SDR/未知没有信息量，只在真 HDR 时占一格。
            if (videoRangeType != VideoRangeType.UNKNOWN && videoRangeType != VideoRangeType.SDR) {
                add(videoRangeType.serialName)
            }
        },
    )

    private fun MediaStream.toAudioTrack(): MediaTrack = MediaTrack(
        title = displayTitle ?: listOfNotNull(codec?.uppercase(Locale.ROOT), language)
            .joinToString(" · ")
            .ifBlank { "Audio $index" },
        details = buildList {
            codec?.let { add(it.uppercase(Locale.ROOT)) }
            channelLayout?.takeIf { it.isNotBlank() }?.let { add(it) }
            bitRate?.takeIf { it > 0 }?.let { add(formatBitrate(it)) }
            language?.takeIf { it.isNotBlank() }?.let { add(it) }
        },
    )

    private fun formatBitrate(bitrate: Int): String = when {
        bitrate >= 1_000_000 -> "%.1f Mbps".format(Locale.US, bitrate / 1_000_000.0)
        bitrate >= 1_000 -> "%d kbps".format(Locale.US, bitrate / 1_000)
        else -> "$bitrate bps"
    }
}
