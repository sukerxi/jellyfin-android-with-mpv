package org.jellyfin.mobile.app

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.util.Util
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.TsExtractor
import androidx.work.WorkManager
import coil3.ImageLoader
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import org.jellyfin.mobile.MainViewModel
import org.jellyfin.mobile.bridge.MediaSegments
import org.jellyfin.mobile.bridge.NativePlayer
import org.jellyfin.mobile.data.content.ContentUriReader
import org.jellyfin.mobile.data.item.ItemActionsRepository
import org.jellyfin.mobile.data.item.ItemImageRepository
import org.jellyfin.mobile.data.item.ItemMediaRepository
import org.jellyfin.mobile.data.item.ItemMetadataRepository
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.playlist.PlaylistRepository
import org.jellyfin.mobile.downloads.DownloadManager
import org.jellyfin.mobile.downloads.DownloadNotificationManager
import org.jellyfin.mobile.downloads.DownloadProgressTracker
import org.jellyfin.mobile.downloads.DownloadQueue
import org.jellyfin.mobile.downloads.DownloadsViewModel
import org.jellyfin.mobile.downloads.FileDownloader
import org.jellyfin.mobile.events.ActivityEventHandler
import org.jellyfin.mobile.player.deviceprofile.DeviceProfileBuilder
import org.jellyfin.mobile.player.interaction.PlaybackController
import org.jellyfin.mobile.player.interaction.PlaybackLauncher
import org.jellyfin.mobile.player.interaction.PlayerEvent
import org.jellyfin.mobile.player.interaction.RemotePlaybackState
import org.jellyfin.mobile.player.mediasegments.MediaSegmentRepository
import org.jellyfin.mobile.player.mpv.bench.MpvSceneRenderer
import org.jellyfin.mobile.player.mpv.bench.MpvSceneRendererImpl
import org.jellyfin.mobile.player.qualityoptions.QualityOptionsProvider
import org.jellyfin.mobile.player.source.MediaSourceResolver
import org.jellyfin.mobile.setup.ConnectionHelper
import org.jellyfin.mobile.update.CnbReleaseSource
import org.jellyfin.mobile.update.GitHubReleaseSource
import org.jellyfin.mobile.update.UpdateChecker
import org.jellyfin.mobile.update.UpdateDialogStateHolder
import org.jellyfin.mobile.update.UpdateManager
import org.jellyfin.mobile.ui.dialog.DialogCoordinator
import org.jellyfin.mobile.ui.dialog.WebViewDialogState
import org.jellyfin.mobile.ui.image.JellyfinImageRequests
import org.jellyfin.mobile.ui.components.SnackbarController
import org.jellyfin.mobile.utils.Constants
import org.jellyfin.mobile.utils.PermissionRequestHelper
import org.jellyfin.mobile.utils.extractId
import org.jellyfin.mobile.utils.isLowRamDevice
import org.jellyfin.mobile.webapp.RemoteVolumeProvider
import org.jellyfin.mobile.webapp.WebCredentialsProvider
import org.jellyfin.mobile.webapp.WebappFunctionChannel
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.io.File

const val PLAYER_EVENT_CHANNEL = "PlayerEventChannel"
const val APP_SCOPE = "AppScope"
private const val TS_SEARCH_PACKETS = 1800

val applicationModule = module {
    single { AppPreferences(androidApplication()) }
    // Application-lifetime scope for work that must outlive a ViewModel: the playback
    // stop report runs when the ViewModel is already cleared (viewModelScope is
    // cancelled by then), and a fresh ad-hoc scope per call was the only way to
    // escape that cancellation.
    single<CoroutineScope>(named(APP_SCOPE)) { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
    single { OkHttpClient() }
    single { ImageLoader(androidApplication()) }
    single { PermissionRequestHelper() }
    single { RemoteVolumeProvider(get()) }
    single(named(PLAYER_EVENT_CHANNEL)) { Channel<PlayerEvent>() }
    factory { WorkManager.getInstance(get()) }
    single { AssHandler(AssRenderType.OVERLAY_OPEN_GL) }

    // Controllers
    single { ApiClientController(get(), get(), get(), get(), get()) }

    // 浏览界面的数据入口与图片请求构造
    single { ItemRepository(get(), get()) }
    // 详情页「更多」菜单：按领域拆成四个仓库，各自只管一件事
    single { ItemActionsRepository(get(), get()) }
    single { ItemMetadataRepository(get(), get()) }
    single { ItemImageRepository(get()) }
    single { ItemMediaRepository(get(), get()) }
    single { ContentUriReader(androidContext()) }
    // 播放列表：条目 id 语义与通用条目查询不同，单独一个仓库
    single { PlaylistRepository(get(), get()) }
    single { JellyfinImageRequests(get()) }

    // 兼容模式：把原生登录态交给网页
    single { WebCredentialsProvider(get()) }

    // Event handlers and channels
    single { PlaybackLauncher() }
    single { PlaybackController() }
    single { RemotePlaybackState() }
    single { ActivityEventHandler(get(), get(), get()) }
    single { WebappFunctionChannel() }

    // Bridge interfaces
    single { NativePlayer(get(), get(), get(named(PLAYER_EVENT_CHANNEL))) }
    single { MediaSegments(get()) }

    // ViewModels
    viewModel { MainViewModel(get(), get()) }
    viewModel { DownloadsViewModel() }

    // Connection helper
    single { ConnectionHelper(get(), get()) }

    // Media player helpers
    single { MediaSourceResolver(get()) }
    // mpv configuration comparison: renders frames on throwaway mpv instances (and, for the engine
    // comparison, on a throwaway ExoPlayer) so a comparison never touches the player's instance,
    // surface or config file.
    single<MpvSceneRenderer> { MpvSceneRendererImpl(androidApplication(), get()) }
    single { DeviceProfileBuilder(get()) }
    single { QualityOptionsProvider() }
    single { MediaSegmentRepository() }

    // ExoPlayer factories
    single<DatabaseProvider> {
        val dbProvider = StandaloneDatabaseProvider(get<Context>())
        dbProvider
    }
    single<Cache> {
        val downloadPath = File(get<Context>().filesDir, Constants.DOWNLOAD_PATH)
        if (!downloadPath.exists()) {
            downloadPath.mkdirs()
        }
        val cache = SimpleCache(downloadPath, NoOpCacheEvictor(), get())
        cache
    }

    single<DataSource.Factory> {
        val context: Context = get()
        val apiClient: ApiClient = get()

        val baseDataSourceFactory = DefaultHttpDataSource.Factory().apply {
            setUserAgent(Util.getUserAgent(context, Constants.APP_INFO_NAME))
        }

        val dataSourceFactory = DefaultDataSource.Factory(context, baseDataSourceFactory)

        // Add authorization header. This is needed as we don't pass the
        // access token in the URL for Android Auto.
        ResolvingDataSource.Factory(dataSourceFactory) { dataSpec: DataSpec ->
            // Only send authorization header if URI matches the jellyfin server
            val baseUrlAuthority = apiClient.baseUrl?.toUri()?.authority

            if (dataSpec.uri.authority == baseUrlAuthority) {
                val authorizationHeaderString = AuthorizationHeaderBuilder.buildHeader(
                    clientName = apiClient.clientInfo.name,
                    clientVersion = apiClient.clientInfo.version,
                    deviceId = apiClient.deviceInfo.id,
                    deviceName = apiClient.deviceInfo.name,
                    accessToken = apiClient.accessToken,
                )

                dataSpec.withRequestHeaders(hashMapOf("Authorization" to authorizationHeaderString))
            } else {
                dataSpec
            }
        }
    }

    single<CacheDataSource.Factory> {
        // Create a read-only cache data source factory using the download cache.
        CacheDataSource.Factory()
            .setCache(get())
            .setUpstreamDataSourceFactory(get<DataSource.Factory>())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setCacheWriteDataSinkFactory(null)
            .setCacheKeyFactory { spec ->
                spec.key ?: spec.uri.extractId()
            }
    }

    factory<MediaSource.Factory> {
        val context: Context = get()
        val extractorsFactory = DefaultExtractorsFactory().apply {
            // https://github.com/google/ExoPlayer/issues/8571
            setTsExtractorTimestampSearchBytes(
                when {
                    !context.isLowRamDevice -> TS_SEARCH_PACKETS * TsExtractor.TS_PACKET_SIZE // 3x default
                    else -> TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES
                },
            )
        }

        val appPreferences: AppPreferences = get()
        // Same scope as the device profile: announcing SSA/ASS support to the server is what
        // keeps the subtitles out of the video stream, and this parser only ever sees such a
        // track while the server sends it verbatim. The factory is built once, before the play
        // method of a request is known, so the preference alone decides here - a transcoded
        // request simply contains no ASS track for the parser to pick up.
        if (appPreferences.exoPlayerDirectPlayAss) {
            val assHandler: AssHandler = get()
            val assSubtitleParserFactory = AssSubtitleParserFactory(assHandler)
            val assExtractorsFactory = extractorsFactory.withAssMkvSupport(assSubtitleParserFactory, assHandler)
            DefaultMediaSourceFactory(get<CacheDataSource.Factory>(), assExtractorsFactory)
                .setSubtitleParserFactory(assSubtitleParserFactory)
        } else {
            DefaultMediaSourceFactory(get<CacheDataSource.Factory>(), extractorsFactory)
        }
    }

    // Deliberately not createdAtStart: its AppPreferences dependency reads the
    // DataStore from disk on construction, and an eager singleton would drag that
    // blocking read onto the main thread during startKoin (the singletons that are
    // expensive to build are prewarmed on a background thread instead, see
    // JellyfinApplication). Every consumer resolves it lazily anyway.
    single { StorageManager(get(), get()) }
    single { DownloadManager(get(), get(), get(), get(), get()) }
    single { DownloadNotificationManager(get()) }
    single { DownloadProgressTracker() }
    single { DownloadQueue(get(), get(), get(), get(), get(), get(), get()) }
    single { FileDownloader(get()) }

    // App updates
    single { GitHubReleaseSource(get()) }
    single { CnbReleaseSource(get()) }
    single { UpdateChecker(get(), get(), get()) }
    single { UpdateManager() }
    single { UpdateDialogStateHolder(get()) }
    single { WebViewDialogState() }
    single { DialogCoordinator() }
    single { SnackbarController() }
}
