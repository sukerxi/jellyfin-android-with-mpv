package org.jellyfin.mobile.player.source

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.player.PlayerException
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.extensions.mediaInfoApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.api.operations.MediaInfoApi
import org.jellyfin.sdk.api.operations.UserLibraryApi
import org.jellyfin.sdk.model.api.DeviceProfile
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import org.jellyfin.sdk.model.extensions.inWholeTicks
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import timber.log.Timber
import java.util.UUID
import kotlin.time.Duration

class MediaSourceResolver(private val apiClient: ApiClient) {
    private val mediaInfoApi: MediaInfoApi = apiClient.mediaInfoApi
    private val userLibraryApi: UserLibraryApi = apiClient.userLibraryApi

    @Suppress("ReturnCount", "LongMethod")
    suspend fun resolveMediaSource(
        itemId: UUID,
        mediaSourceId: String? = null,
        deviceProfile: DeviceProfile? = null,
        maxStreamingBitrate: Int? = null,
        startTime: Duration? = null,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
        autoOpenLiveStream: Boolean = true,
        enableDirectPlay: Boolean? = null,
        enableDirectStream: Boolean? = null,
    ): Result<RemoteJellyfinMediaSource> {
        // 媒体源信息与条目元数据互不依赖：并行发出这两个请求，少等一整次网络往返。
        // 起播和切集都要走这里，串行时两端各多上一次 RTT 的等待是肉眼可见的。
        return coroutineScope {
            val itemDeferred = async(Dispatchers.IO) {
                try {
                    userLibraryApi.getItem(itemId).content
                } catch (e: ApiClientException) {
                    Timber.e(e, "Failed to load item for media source $itemId")
                    null
                }
            }

            val response = try {
                withContext(Dispatchers.IO) {
                    mediaInfoApi.getPostedPlaybackInfo(
                        itemId = itemId,
                        data = PlaybackInfoDto(
                            // The server filters media sources by this id and returns none when it matches
                            // nothing. For most items the media source id equals the item id, but for Live TV
                            // it is the tuner's stream id, so only substitute the item id when stream indices
                            // are actually requested - otherwise the response would come back empty.
                            // https://github.com/jellyfin/jellyfin/blob/9a35fd673203cfaf0098138b2768750f4818b3ab/Jellyfin.Api/Helpers/MediaInfoHelper.cs#L196-L201
                            mediaSourceId = mediaSourceId ?: itemId.toString().replace("-", "").takeIf {
                                audioStreamIndex != null || subtitleStreamIndex != null
                            },
                            deviceProfile = deviceProfile,
                            maxStreamingBitrate = maxStreamingBitrate,
                            startTimeTicks = startTime?.inWholeTicks,
                            audioStreamIndex = audioStreamIndex,
                            subtitleStreamIndex = subtitleStreamIndex,
                            autoOpenLiveStream = autoOpenLiveStream,
                            enableDirectPlay = enableDirectPlay,
                            enableDirectStream = enableDirectStream,
                        ),
                    ).content
                }
            } catch (e: ApiClientException) {
                itemDeferred.cancel()
                Timber.e(e, "Failed to load media source $itemId")
                return@coroutineScope Result.failure(PlayerException.NetworkFailure(e))
            }

            val playSessionId = response.playSessionId ?: run {
                itemDeferred.cancel()
                return@coroutineScope Result.failure(PlayerException.UnsupportedContent())
            }

            val mediaSourceInfo: MediaSourceInfo = response.mediaSources.let { sources ->
                sources.find { source -> source.id?.toUUIDOrNull() == itemId } ?: sources.firstOrNull()
            } ?: run {
                itemDeferred.cancel()
                return@coroutineScope Result.failure(PlayerException.UnsupportedContent())
            }

            // 条目信息只是附加数据：请求失败时同样降级为 null。
            val item = itemDeferred.await()

            try {
                val source = RemoteJellyfinMediaSource(
                    itemId = itemId,
                    item = item,
                    sourceInfo = mediaSourceInfo,
                    playSessionId = playSessionId,
                    liveStreamId = mediaSourceInfo.liveStreamId,
                    maxStreamingBitrate = maxStreamingBitrate,
                    playbackDetails = PlaybackDetails(startTime, audioStreamIndex, subtitleStreamIndex),
                )
                Result.success(source)
            } catch (e: IllegalArgumentException) {
                Timber.e(e, "Cannot create JellyfinMediaSource")
                Result.failure(PlayerException.UnsupportedContent(e))
            }
        }
    }
}
