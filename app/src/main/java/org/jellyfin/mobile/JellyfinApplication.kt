package org.jellyfin.mobile

import android.app.Application
import android.os.StrictMode
import android.webkit.WebView
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.app.apiModule
import org.jellyfin.mobile.app.applicationModule
import org.jellyfin.mobile.data.databaseModule
import org.jellyfin.mobile.player.deviceprofile.DeviceProfileBuilder
import org.jellyfin.mobile.player.mpv.MpvAssetInstaller
import org.jellyfin.mobile.utils.JellyTree
import org.jellyfin.mobile.utils.isWebViewSupported
import org.koin.android.ext.koin.androidContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.context.startKoin
import timber.log.Timber

@Suppress("unused")
class JellyfinApplication : Application(), KoinComponent, SingletonImageLoader.Factory {
    /**
     * Singletons that are expensive to build and would otherwise be constructed
     * lazily on the main thread during the first playback setup: [AppPreferences]
     * reads its DataStore snapshot from disk, [DeviceProfileBuilder] scans the
     * device's media codecs, [imageLoader] opens the image disk cache. All are
     * resolved on the prewarm thread below, never here.
     */
    private val appPreferences: AppPreferences by inject()
    private val deviceProfileBuilder: DeviceProfileBuilder by inject()
    private val imageLoader: ImageLoader by inject()

    /**
     * 全应用共用一个 Coil ImageLoader。
     *
     * 不实现这个接口时会出现两份：Compose 的 `AsyncImage` 走 Coil 自己的默认单例，
     * 而播放器通知、trickplay 走 Koin 里那份 —— 两套内存缓存（各占 25% 可用内存）
     * 和两套磁盘缓存，同一张海报在两个页面各解码一次。列表滚动时的 GC 压力有一半
     * 来自这里。
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader = imageLoader

    override fun onCreate() {
        super.onCreate()
        // WebView 初始化会在主线程摸磁盘、读配置，生产环境不能因此出问题，所以 release
        // 直接放行。但 debug 曾经也是 permitAll —— 等于把「主线程 I/O」这条最容易变成
        // 掉帧的线索一起静音了：以后谁写了主线程读盘，只会表现为偶发卡顿，且查不出来。
        // debug 改为「照常检测 + 只打日志」，不改变行为，但 Slog 里能看见。
        val policy: StrictMode.ThreadPolicy = StrictMode.ThreadPolicy.Builder()
            .apply {
                if (BuildConfig.DEBUG) {
                    detectDiskReads()
                    detectDiskWrites()
                    detectCustomSlowCalls()
                    penaltyLog()
                } else {
                    permitAll()
                }
            }
            .build()
        StrictMode.setThreadPolicy(policy)

        // Setup logging
        Timber.plant(JellyTree())

        if (BuildConfig.DEBUG) {
            // Enable WebView debugging
            if (isWebViewSupported()) {
                WebView.setWebContentsDebuggingEnabled(true)
            }
        }
        // Copy mpv assets (subfont.ttf, ...) off the main thread; MpvCore awaits completion.
        MpvAssetInstaller.start(this)
        startKoin {
            androidContext(this@JellyfinApplication)

            modules(
                applicationModule,
                apiModule,
                databaseModule,
            )
        }
        // Resolve the expensive singletons here, on a background thread, so their
        // construction cost (disk read, codec scan, image cache open) is paid during
        // app startup instead of on the main thread while the user waits for a frame.
        Thread {
            appPreferences
            deviceProfileBuilder
            imageLoader
        }.apply {
            name = "app-prewarm"
            isDaemon = true
            start()
        }
    }
}
