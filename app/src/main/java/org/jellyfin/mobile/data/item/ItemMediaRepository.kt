package org.jellyfin.mobile.data.item

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.mobile.utils.format.formatBitrateCompact
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.subtitleApi
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.UploadSubtitleDto
import org.jellyfin.sdk.model.api.VideoRangeType
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import java.util.Locale
import java.util.UUID

/**
 * 条目背后的媒体文件：字幕轨与媒体信息。
 *
 * 两者都从同一个 MediaSource 读出来，而拉一次 MediaSource 要一次带 MEDIA_SOURCES 字段的
 * 请求。字幕面板和媒体信息面板通常会被同一个用户连着打开，所以这里留一个单条目缓存：
 * 上传/删除字幕、以及外部（元数据刷新）改了文件之后调 [invalidate]，缓存就作废。
 */
class ItemMediaRepository(
    private val apiClient: ApiClient,
    private val apiClientController: ApiClientController,
) {
    private var cachedSource: Pair<UUID, MediaSourceInfo?>? = null

    private suspend fun requireUserId(): UUID =
        apiClientController.loadSavedUser()?.userId ?: error("No signed-in user")

    /** 条目内容变了（字幕增删、元数据刷新）之后调用，下一次读会重新请求。 */
    fun invalidate(itemId: UUID) {
        if (cachedSource?.first == itemId) cachedSource = null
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
        invalidate(itemId)
        Unit
    }

    suspend fun deleteSubtitle(itemId: UUID, index: Int) = withContext(Dispatchers.IO) {
        apiClient.subtitleApi.deleteSubtitle(itemId = itemId, index = index)
        invalidate(itemId)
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
        invalidate(itemId)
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
    private suspend fun mediaSource(itemId: UUID): MediaSourceInfo? {
        cachedSource?.takeIf { it.first == itemId }?.let { return it.second }
        val source = apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                ids = listOf(itemId),
                fields = setOf(ItemFields.MEDIA_SOURCES),
            ),
        ).content.items.orEmpty()
            .firstOrNull()
            ?.mediaSources
            ?.firstOrNull()
        cachedSource = itemId to source
        return source
    }

    // ------------------------------------------------------------ 映射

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
            if (width != null && height != null) add("$width×$height")
            bitRate?.takeIf { it > 0 }?.let { add(formatBitrateCompact(it)) }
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
            bitRate?.takeIf { it > 0 }?.let { add(formatBitrateCompact(it)) }
            language?.takeIf { it.isNotBlank() }?.let { add(it) }
        },
    )
}
