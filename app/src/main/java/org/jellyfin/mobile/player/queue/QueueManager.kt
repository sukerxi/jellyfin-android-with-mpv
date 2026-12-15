package org.jellyfin.mobile.player.queue

import android.net.Uri
import androidx.annotation.CheckResult
import androidx.core.net.toUri
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.data.dao.DownloadDao
import org.jellyfin.mobile.downloads.DownloadFileType
import org.jellyfin.mobile.player.PlayerException
import org.jellyfin.mobile.player.PlayerViewModel
import org.jellyfin.mobile.player.deviceprofile.DeviceProfileBuilder
import org.jellyfin.mobile.player.interaction.PlayOptions
import org.jellyfin.mobile.player.interaction.PlayerWebPreferences
import org.jellyfin.mobile.player.source.ExternalSubtitleStream
import org.jellyfin.mobile.player.source.JellyfinMediaSource
import org.jellyfin.mobile.player.source.LocalJellyfinMediaSource
import org.jellyfin.mobile.player.source.MediaSourceResolver
import org.jellyfin.mobile.player.source.PlaybackDetails
import org.jellyfin.mobile.player.source.RemoteJellyfinMediaSource
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.systemApi
import org.jellyfin.sdk.api.client.extensions.tvShowsApi
import org.jellyfin.sdk.api.client.extensions.videosApi
import org.jellyfin.sdk.api.operations.VideosApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaProtocol
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamProtocol
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.request.GetEpisodesRequest
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.component.inject
import timber.log.Timber
import java.util.UUID
import kotlin.time.Duration

/**
 * 播放队列的可观察快照。Compose 只消费它，不再读取 [QueueManager] 的普通可变字段。
 *
 * size 由 ids 派生，index 与 ids 在同一次赋值里写入，避免出现「队列已展开成整季、
 * index 却还指向旧列表」的中间态。
 */
data class QueueSnapshot(
    val ids: List<UUID> = emptyList(),
    val index: Int = 0,
) {
    val size: Int get() = ids.size
}

class QueueManager(
    private val viewModel: PlayerViewModel,
) : KoinComponent {
    private val apiClient: ApiClient = get()
    private val videosApi: VideosApi = apiClient.videosApi
    private val itemsApi = apiClient.itemsApi
    private val tvShowsApi = apiClient.tvShowsApi
    private val mediaSourceResolver: MediaSourceResolver by inject()
    private val deviceProfileBuilder: DeviceProfileBuilder by inject()
    private val downloadDao: DownloadDao by inject()

    private val _queueState = MutableStateFlow(QueueSnapshot())
    val queueState: StateFlow<QueueSnapshot> = _queueState.asStateFlow()

    // 内部逻辑继续用这两个只读视图，避免把 ~20 处读取逐改成 StateFlow 取值；
    // 写入只能走 publishQueue/publishIndex，编译期就杜绝「改了字段却忘了通知 UI」。
    private val currentQueue: List<UUID>
        get() = _queueState.value.ids
    private val currentQueueIndex: Int
        get() = _queueState.value.index

    private fun publishQueue(ids: List<UUID>, index: Int) {
        _queueState.value = QueueSnapshot(ids = ids, index = index)
    }

    private fun publishIndex(index: Int) {
        _queueState.update { it.copy(index = index) }
    }

    private var playbackRetries = 0
    private var lastPlaybackError = 0L

    private val _currentMediaSource: MutableLiveData<JellyfinMediaSource> = MutableLiveData()
    val currentMediaSource: LiveData<JellyfinMediaSource>
        get() = _currentMediaSource

    fun getCurrentMediaSourceOrNull(): JellyfinMediaSource? = currentMediaSource.value

    /**
     * Handle initial playback options from fragment.
     * Start of a playback session that can contain one or multiple played videos.
     *
     * [maxStreamingBitrateOverride] 非空时优先于 web 偏好（移动网络播放确认会传入用户选择的
     * 低码率上限），使服务端转码到该码率以下；后续队列项与重试都会沿用该 media source 上的值。
     *
     * @return an error of type [PlayerException] or null on success.
     */
    suspend fun initializePlaybackQueue(
        playOptions: PlayOptions,
        preferences: PlayerWebPreferences? = null,
        maxStreamingBitrateOverride: Int? = null,
    ): PlayerException? {
        publishQueue(playOptions.ids, playOptions.startIndex)
        resetPlaybackFallback()

        val itemId = when {
            currentQueue.isNotEmpty() -> currentQueue[currentQueueIndex]
            else -> playOptions.mediaSourceId?.toUUIDOrNull()
        } ?: return PlayerException.InvalidPlayOptions()

        // Reaching playback without a player must not silently no-op: the caller shows the
        // error and leaves instead of leaving the user on a black screen.
        if (viewModel.playerOrNull == null) return PlayerException.PlayerNotAvailable()

        return coroutineScope {
            // The web client only queues the current episode and its successors; expand to the
            // full season so "previous" and the episode picker can also reach earlier episodes.
            // 展开只依赖 itemId，与后面的「端点信息 → PlaybackInfo」网络链互不依赖：并行发，
            // 并在 load 前等它完成（保持「队列先展开、再开始播放」的原有顺序），把串行的
            // 多次网络往返压到两条并行链。
            val expandDeferred = if (playOptions.playFromDownloads != true) {
                async { expandQueueToSeason(itemId) }
            } else {
                null
            }

            val maxStreamingBitrate = maxStreamingBitrateOverride ?: preferences?.let {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val endpoint by apiClient.systemApi.getEndpointInfo()
                        if (endpoint.isInNetwork) it.maxStreamingBitrateLocal
                        else it.maxStreamingBitrateRemote
                    }
                }.getOrNull()
            }

            val error = when (playOptions.playFromDownloads) {
                true -> playOptions.mediaSourceId?.let {
                    startDownloadPlayback(
                        itemId = itemId,
                        playWhenReady = true,
                    )
                }
                else -> startRemotePlayback(
                    itemId = itemId,
                    mediaSourceId = playOptions.mediaSourceId,
                    maxStreamingBitrate = maxStreamingBitrate,
                    startTime = playOptions.startPosition,
                    audioStreamIndex = playOptions.audioStreamIndex,
                    subtitleStreamIndex = playOptions.subtitleStreamIndex,
                    playWhenReady = true,
                    awaitBeforeLoad = expandDeferred?.let { { it.await() } },
                )
            }
            if (error != null) expandDeferred?.cancel()
            error
        }
    }

    private suspend fun startDownloadPlayback(
        itemId: UUID,
        startTime: Duration? = null,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
        playWhenReady: Boolean = true,
    ): PlayerException? {
        val download = withContext(Dispatchers.IO) {
            downloadDao.getDownloadByItemId(itemId)
        } ?: return PlayerException.UnsupportedContent()

        val files = withContext(Dispatchers.IO) {
            downloadDao.getFiles(download.id)
        }

        val mainFile = files.find { it.type == DownloadFileType.ITEM } ?: return PlayerException.NetworkFailure()

        val mediaSource = LocalJellyfinMediaSource(
            itemId = download.itemId,
            item = download.item,
            sourceInfo = download.item.mediaSources!!.first(),
            playSessionId = download.id.toString(),
            playbackDetails = PlaybackDetails(startTime, audioStreamIndex, subtitleStreamIndex),
            remoteFileUri = mainFile.uri,
        )
        startTime?.let { duration -> mediaSource.startTime = duration }
        audioStreamIndex?.let { index -> mediaSource.selectAudioStream(mediaSource.audioStreams[index]) }
        subtitleStreamIndex?.let { index -> mediaSource.selectSubtitleStream(mediaSource.subtitleStreams[index]) }

        _currentMediaSource.value = mediaSource

        // Load new media source
        viewModel.load(mediaSource, prepareStreams(mediaSource), playWhenReady)

        return null
    }

    /**
     * Play a specific media item specified by [itemId] and [mediaSourceId].
     *
     * @return an error of type [PlayerException] or null on success.
     */
    private suspend fun startRemotePlayback(
        itemId: UUID,
        mediaSourceId: String?,
        maxStreamingBitrate: Int?,
        startTime: Duration? = null,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
        playWhenReady: Boolean = true,
        enableDirectPlay: Boolean? = null,
        enableDirectStream: Boolean? = null,
        awaitBeforeLoad: (suspend () -> Unit)? = null,
    ): PlayerException? {
        mediaSourceResolver.resolveMediaSource(
            itemId = itemId,
            mediaSourceId = mediaSourceId,
            // This ViewModel is Activity-scoped and the player is a full-screen overlay, so
            // it survives trips to the settings screen. Ask the builder on every POST: it
            // serves a cached profile and only rebuilds when a profile-relevant preference
            // (player engine / SSA-ASS direct play) actually changed.
            deviceProfile = deviceProfileBuilder.getDeviceProfile(),
            maxStreamingBitrate = maxStreamingBitrate,
            startTime = startTime,
            audioStreamIndex = audioStreamIndex,
            subtitleStreamIndex = subtitleStreamIndex,
            enableDirectPlay = enableDirectPlay,
            enableDirectStream = enableDirectStream,
        ).onSuccess { jellyfinMediaSource ->
            // 串行初始化时队列展开发生在这里之前；并行化后放到 load 前等待，顺序不变。
            awaitBeforeLoad?.invoke()

            // Ensure transcoding of the current element is stopped
            getCurrentMediaSourceOrNull()?.let { oldMediaSource ->
                viewModel.stopTranscoding(oldMediaSource as RemoteJellyfinMediaSource)
            }

            _currentMediaSource.value = jellyfinMediaSource

            // Load new media source
            viewModel.load(jellyfinMediaSource, prepareStreams(jellyfinMediaSource), playWhenReady)
        }.onFailure { error ->
            // Should always be of this type, other errors are silently dropped
            return error as? PlayerException
        }
        return null
    }

    /**
     * Reinitialize current media source without changing settings
     */
    fun tryRestartPlayback() {
        with(getCurrentMediaSourceOrNull()) {
            when (this) {
                is LocalJellyfinMediaSource -> prepareStreams(this)
                is RemoteJellyfinMediaSource -> prepareStreams(this)
                null -> return
            }.let {
                viewModel.load(this, it, playWhenReady = true)
            }
        }
    }

    /**
     * Drops the media source of the finished playback session.
     *
     * The position is carried by the source object itself, so keeping it around would make
     * the next session resume where the last one ended; observers are also reset so the UI
     * for a new session starts blank instead of showing the previous item.
     */
    fun resetCurrentMediaSource() {
        _currentMediaSource.value = null
        resetPlaybackFallback()
    }

    private fun resetPlaybackFallback() {
        playbackRetries = 0
        lastPlaybackError = 0L
        viewModel.cancelFallbackRetry()
    }

    /**
     * Retry playback with progressively degraded settings to work around source errors.
     *
     * Retry 1: no constraints — lets the server decide freely.
     * Retry 2: disable direct play, allowing the server to fall back to direct stream.
     * Retry 3: disable direct stream too, forcing the server to transcode.
     *
     * @param startPosition The position at which to resume playback after the retry.
     * @return true if a retry was initiated, false if retries are exhausted or not applicable.
     */
    suspend fun restartPlaybackWithFallback(startPosition: Duration): Boolean {
        val currentMediaSource = getCurrentMediaSourceOrNull() as? RemoteJellyfinMediaSource ?: return false

        val now = System.currentTimeMillis()
        if (playbackRetries > 0 && now - lastPlaybackError > PLAYBACK_RETRY_RESET_MS) {
            Timber.i("Playback stabilized, resetting retry count from %d", playbackRetries)
            playbackRetries = 0
        }

        playbackRetries++
        lastPlaybackError = now

        if (playbackRetries > MAX_PLAYBACK_RETRIES) return false

        Timber.i("Retrying playback (attempt %d of %d)", playbackRetries, MAX_PLAYBACK_RETRIES)

        // If already transcoding, only retry once (for transient errors); flags are null on
        // retry 1 anyway, so no special-casing needed in the startRemotePlayback call.
        if (currentMediaSource.playMethod == PlayMethod.TRANSCODE && playbackRetries > 1) return false

        return startRemotePlayback(
            itemId = currentMediaSource.itemId,
            mediaSourceId = currentMediaSource.id,
            maxStreamingBitrate = currentMediaSource.maxStreamingBitrate,
            startTime = startPosition,
            audioStreamIndex = currentMediaSource.selectedAudioStreamIndex,
            subtitleStreamIndex = currentMediaSource.selectedSubtitleStreamIndex,
            playWhenReady = true,
            enableDirectPlay = if (playbackRetries > 1) false else null,
            enableDirectStream = if (playbackRetries > 2) false else null,
        ) == null
    }

    /**
     * 用户手动重试：先重置自动回退的计数，再从指定位置续播。
     *
     * 与 [restartPlaybackWithFallback] 的区别只在于计数：自动回退的次数是为「同一次故障
     * 连续重试」而设的，用户主动点重试时通常已经恢复了网络，不该被前面的次数挡住。
     */
    suspend fun retryPlaybackFrom(startPosition: Duration): Boolean {
        playbackRetries = 0
        lastPlaybackError = 0L
        return restartPlaybackWithFallback(startPosition)
    }

    /**
     * Change the maximum bitrate to the specified value.
     */
    suspend fun changeBitrate(bitrate: Int?): Boolean {
        val currentMediaSource = getCurrentMediaSourceOrNull() as? RemoteJellyfinMediaSource ?: return false

        // Bitrate didn't change, ignore
        if (currentMediaSource.maxStreamingBitrate == bitrate) return true

        val currentPlayState = viewModel.getStateAndPause() ?: return false

        return startRemotePlayback(
            itemId = currentMediaSource.itemId,
            mediaSourceId = currentMediaSource.id,
            maxStreamingBitrate = bitrate,
            startTime = currentPlayState.position,
            audioStreamIndex = currentMediaSource.selectedAudioStreamIndex,
            subtitleStreamIndex = currentMediaSource.selectedSubtitleStreamIndex,
            playWhenReady = currentPlayState.playWhenReady,
        ) == null
    }

    /**
     * The web client only queues the current episode and its successors — and for cross-season
     * entry points like "Next up" that queue mixes episodes from multiple seasons. Replace the
     * queue with the full season of the current episode only, so the episode picker always shows
     * exactly one season.
     *
     * Specials seasons often have no season number (parentIndexNumber == null); fall back to
     * the season id so those items can be expanded too.
     */
    private suspend fun expandQueueToSeason(itemId: UUID) {
        val current = withContext(Dispatchers.IO) {
            runCatching { itemsApi.getItems(ids = listOf(itemId)).content.items.firstOrNull() }
                .getOrNull()
        } ?: return
        if (current.type != BaseItemKind.EPISODE) return
        val seriesId = current.seriesId ?: return
        val season = current.parentIndexNumber
        val seasonId = current.seasonId
        if (season == null && seasonId == null) return

        val seasonIds = withContext(Dispatchers.IO) {
            runCatching {
                tvShowsApi
                    .getEpisodes(
                        GetEpisodesRequest(
                            seriesId = seriesId,
                            season = season,
                            seasonId = seasonId,
                        ),
                    )
                    .content.items
                    .map { it.id }
            }.getOrDefault(emptyList())
        }
        if (itemId !in seasonIds) return

        publishQueue(seasonIds, seasonIds.indexOf(itemId))

        Timber.d(
            "Expanded playback queue to season %s of %s: %d items, starting at %d",
            season?.toString() ?: seasonId,
            seriesId,
            currentQueue.size,
            currentQueueIndex,
        )
    }

    /** Ordered item ids of the current playback queue. */
    val queueIds: List<UUID>
        get() = currentQueue

    val queueSize: Int
        get() = currentQueue.size

    val currentIndex: Int
        get() = currentQueueIndex

    fun hasPrevious(): Boolean = currentQueue.isNotEmpty() && currentQueueIndex > 0

    fun hasNext(): Boolean = currentQueue.isNotEmpty() && currentQueueIndex < currentQueue.lastIndex

    /**
     * Fetch metadata for all items in the playback queue, keyed by item id.
     *
     * Falls back to the local download database when the server is unavailable,
     * so the episode picker also works for downloaded content.
     */
    suspend fun getQueueItemMap(): Map<UUID, BaseItemDto> = withContext(Dispatchers.IO) {
        if (currentQueue.isEmpty()) return@withContext emptyMap()
        runCatching {
            val response = itemsApi.getItems(ids = currentQueue)
            response.content.items.associateBy { it.id }
        }.getOrElse {
            runCatching {
                downloadDao.getDownloadsByItemIds(currentQueue).associate { it.itemId to it.item }
            }.getOrDefault(emptyMap())
        }
    }

    /**
     * Jump to the item at [index] in the playback queue.
     *
     * @return true if playback switched to the requested item.
     */
    suspend fun jumpTo(index: Int): Boolean {
        if (index !in currentQueue.indices || index == currentQueueIndex) return false

        val currentMediaSource = getCurrentMediaSourceOrNull() ?: return false

        resetPlaybackFallback()

        publishIndex(index)
        return when (currentMediaSource) {
            is LocalJellyfinMediaSource -> startDownloadPlayback(
                itemId = currentQueue[index],
                playWhenReady = true,
            ) == null
            is RemoteJellyfinMediaSource -> startRemotePlayback(
                itemId = currentQueue[index],
                mediaSourceId = null,
                maxStreamingBitrate = currentMediaSource.maxStreamingBitrate,
            ) == null
        }
    }

    suspend fun previous(): Boolean = jumpTo(currentQueueIndex - 1)

    suspend fun next(): Boolean {
        if (!hasNext()) return false

        resetPlaybackFallback()

        val currentMediaSource = getCurrentMediaSourceOrNull() ?: return false
        val nextIndex = currentQueueIndex + 1
        publishIndex(nextIndex)
        val itemId = currentQueue[nextIndex]
        when (currentMediaSource) {
            is LocalJellyfinMediaSource -> startDownloadPlayback(
                itemId = itemId,
                playWhenReady = true,
            )
            is RemoteJellyfinMediaSource -> startRemotePlayback(
                itemId = itemId,
                mediaSourceId = null,
                maxStreamingBitrate = currentMediaSource.maxStreamingBitrate,
            )
        }
        return true
    }

    /**
     * Builds the [MediaSource] to be played by ExoPlayer.
     *
     * @param source The [JellyfinMediaSource] object containing all necessary info about the item to be played.
     * @return A [MediaSource]. This can be the media stream of the correct type for the playback method or
     * a [MergingMediaSource] containing the mentioned media stream and all external subtitle streams.
     */
    @CheckResult
    private fun prepareStreams(source: LocalJellyfinMediaSource): MediaSource {
        return createDownloadVideoMediaSource(source.id, source.remoteFileUri)
    }

    private fun prepareStreams(source: RemoteJellyfinMediaSource): MediaSource {
        val subtitleConfigurations = createExternalSubtitleMediaSources(source)
        return createVideoMediaSource(source, subtitleConfigurations)
    }

    /**
     * Builds the [MediaSource] for the main media stream (video/audio/embedded subs).
     *
     * @param source The [JellyfinMediaSource] object containing all necessary info about the item to be played.
     * @return A [MediaSource]. The type of MediaSource depends on the playback method/protocol.
     */
    @CheckResult
    private fun createVideoMediaSource(
        source: JellyfinMediaSource,
        externalSubtitleConfigurations: List<MediaItem.SubtitleConfiguration>
    ): MediaSource {
        val sourceInfo = source.sourceInfo
        val (url, forcedMimeType) = when (source.playMethod) {
            PlayMethod.DIRECT_PLAY -> {
                when (sourceInfo.protocol) {
                    MediaProtocol.FILE -> {
                        val url = videosApi.getVideoStreamUrl(
                            itemId = source.itemId,
                            static = true,
                            playSessionId = source.playSessionId,
                            mediaSourceId = source.id,
                            deviceId = apiClient.deviceInfo.id,
                        )

                        url to null
                    }
                    MediaProtocol.HTTP -> {
                        val url = requireNotNull(sourceInfo.path)

                        url to MimeTypes.APPLICATION_M3U8
                    }
                    else -> throw IllegalArgumentException("Unsupported protocol ${sourceInfo.protocol}")
                }
            }
            PlayMethod.DIRECT_STREAM -> {
                val container = requireNotNull(sourceInfo.container) { "Missing direct stream container" }
                val url = videosApi.getVideoStreamByContainerUrl(
                    itemId = source.itemId,
                    container = container,
                    playSessionId = source.playSessionId,
                    mediaSourceId = source.id,
                    deviceId = apiClient.deviceInfo.id,
                )

                url to null
            }
            PlayMethod.TRANSCODE -> {
                val transcodingPath = requireNotNull(sourceInfo.transcodingUrl) { "Missing transcode URL" }
                val protocol = sourceInfo.transcodingSubProtocol
                require(protocol == MediaStreamProtocol.HLS) { "Unsupported transcode protocol '$protocol'" }
                val transcodingUrl = apiClient.createUrl(transcodingPath)

                transcodingUrl to MimeTypes.APPLICATION_M3U8
            }
        }

        // DefaultMediaSourceFactory
        val factory = get<MediaSource.Factory>()

        val mediaItem = MediaItem.Builder()
            .setMediaId(source.itemId.toString())
            .setUri(url)
            .setMimeType(forcedMimeType)
            .setSubtitleConfigurations(externalSubtitleConfigurations)
            .build()

        return factory.createMediaSource(mediaItem)
    }

    /**
     * Creates [MediaSource]s for all external subtitle streams in the [JellyfinMediaSource].
     *
     * @param source The [JellyfinMediaSource] object containing all necessary info about the item to be played.
     * @return The parsed MediaSources for the subtitles.
     */
    @CheckResult
    private fun createExternalSubtitleMediaSources(
        source: JellyfinMediaSource,
    ): List<MediaItem.SubtitleConfiguration> {
        return source.externalSubtitleStreams.map { stream ->
            val uri = apiClient.createUrl(stream.deliveryUrl).toUri()
            MediaItem.SubtitleConfiguration.Builder(uri).apply {
                setId("${ExternalSubtitleStream.ID_PREFIX}${stream.index}")
                setLabel(stream.displayTitle)
                setMimeType(stream.mimeType)
                setLanguage(stream.language)
            }.build()
        }.toList()
    }

    @CheckResult
    private fun createDownloadVideoMediaSource(mediaSourceId: String, fileUri: Uri): MediaSource {
        val factory: MediaSource.Factory = get()

        val mediaItem = MediaItem.Builder()
            .setMediaId(mediaSourceId)
            .setUri(fileUri)
            .setCustomCacheKey(fileUri.toString())
            .build()

        return factory.createMediaSource(mediaItem)
    }

    /**
     * Switch to the specified [audio stream][stream] and restart playback, for example while transcoding.
     *
     * @return true if playback was restarted with the new selection.
     */
    suspend fun selectAudioStreamAndRestartPlayback(stream: MediaStream): Boolean {
        require(stream.type == MediaStreamType.AUDIO)
        val currentPlayState = viewModel.getStateAndPause() ?: return false
        resetPlaybackFallback()

        when (val currentMediaSource = getCurrentMediaSourceOrNull()) {
            is LocalJellyfinMediaSource -> startDownloadPlayback(
                itemId = currentMediaSource.itemId,
                startTime = currentPlayState.position,
                audioStreamIndex = stream.index,
                subtitleStreamIndex = currentMediaSource.selectedSubtitleStreamIndex,
                playWhenReady = currentPlayState.playWhenReady,
            )
            is RemoteJellyfinMediaSource -> startRemotePlayback(
                itemId = currentMediaSource.itemId,
                mediaSourceId = currentMediaSource.id,
                maxStreamingBitrate = currentMediaSource.maxStreamingBitrate,
                startTime = currentPlayState.position,
                audioStreamIndex = stream.index,
                subtitleStreamIndex = currentMediaSource.selectedSubtitleStreamIndex,
                playWhenReady = currentPlayState.playWhenReady,
            )
            null -> return false
        }
        return true
    }

    /**
     * Switch to the specified [subtitle stream][stream] and restart playback,
     * for example because the selected subtitle has to be encoded into the video.
     *
     * @param stream The subtitle stream to select, or null to disable subtitles.
     * @return true if playback was restarted with the new selection.
     */
    suspend fun selectSubtitleStreamAndRestartPlayback(stream: MediaStream?): Boolean {
        require(stream == null || stream.type == MediaStreamType.SUBTITLE)
        val currentPlayState = viewModel.getStateAndPause() ?: return false
        resetPlaybackFallback()

        when (val mediaSource = getCurrentMediaSourceOrNull()) {
            is LocalJellyfinMediaSource -> startDownloadPlayback(
                itemId = mediaSource.itemId,
                startTime = currentPlayState.position,
                audioStreamIndex = mediaSource.selectedAudioStreamIndex,
                subtitleStreamIndex = stream?.index ?: -1, // -1 disables subtitles, null would select the default subtitle
                playWhenReady = currentPlayState.playWhenReady,
            )
            is RemoteJellyfinMediaSource -> startRemotePlayback(
                itemId = mediaSource.itemId,
                mediaSourceId = mediaSource.id,
                maxStreamingBitrate = mediaSource.maxStreamingBitrate,
                startTime = currentPlayState.position,
                audioStreamIndex = mediaSource.selectedAudioStreamIndex,
                subtitleStreamIndex = stream?.index ?: -1, // -1 disables subtitles, null would select the default subtitle
                playWhenReady = currentPlayState.playWhenReady,
            )
            null -> return false
        }
        return true
    }

    companion object {
        private const val MAX_PLAYBACK_RETRIES = 3
        private const val PLAYBACK_RETRY_RESET_MS = 30_000L
    }
}
