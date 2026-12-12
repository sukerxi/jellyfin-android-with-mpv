package org.jellyfin.mobile.player.mpv

import android.app.Application
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.analytics.AnalyticsCollector
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.jellyfin.mobile.player.ui.DecoderType
import org.jellyfin.mobile.utils.Constants
import timber.log.Timber
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * Media3  [SimpleBasePlayer]  backed by native mpv via [MpvCore].
 *
 * @author dr
 */
class MpvPlayer(
    application: Application,
    looper: Looper,
    /**
     * demuxer 预读上限：预读时长（cache-secs，秒）与字节上限（demuxer-max-bytes，字节）。
     * 每次加载媒体前下发；为 null 的项不下发，保持 mpv.conf / 内置默认值。
     */
    private val bufferLimitsProvider: () -> Pair<Double?, Long?> = { null to null },
) : SimpleBasePlayer(looper) {

    /**
     * Pending/current subtitle selection, restored on every newly loaded file.
     */
    private sealed interface SubtitleSelection {
        /** No explicit selection yet, let mpv pick its default track. */
        data object Auto : SubtitleSelection

        /** User explicitly disabled subtitles. */
        data object Disabled : SubtitleSelection

        /**
         * Embedded subtitle, identified by its ordinal among the non-external mpv subtitle tracks.
         * Jellyfin re-indexes its streams once external subtitle files are present, so the Jellyfin
         * stream index cannot be matched against mpv's ff-index; both sides do, however, keep the
         * same container order for their internal tracks.
         */
        data class Embedded(val trackIndex: Int) : SubtitleSelection

        /** External subtitle, matched against mpv's external-filename. */
        data class External(val filename: String?) : SubtitleSelection

        /** Subtitles are burned into the video by the server. */
        data object Encoded : SubtitleSelection
    }

    private var playbackState: Int = STATE_IDLE
    private var durationMs: Long = 0

    /** Stable identity of the currently loaded item, kept constant across state refreshes. */
    private var mediaItemUid: Any = UUID.randomUUID()
    private var currentMediaItem: MediaItem? = null

    private var tracks: List<MpvCore.MediaTrack> = emptyList()
    private var selectedAudioTrackIndex: Int? = null
    private var subtitleSelection: SubtitleSelection = SubtitleSelection.Auto

    private var firstFrameRendered = false
    private var pendingFirstFrame = false

    /**
     * Target position of the latest explicit seek, kept until mpv's [time-pos] actually caught
     * up with it. While a seek is in flight mpv keeps reporting the pre-seek time-pos (network
     * seeks can take well over a second), whereas ExoPlayer exposes the seek target
     * immediately. The pending target is therefore reported from [currentPositionMs] during
     * the seek, matching ExoPlayer semantics — required e.g. by the upstream "press previous
     * twice to switch episodes" logic (see [org.jellyfin.mobile.player.PlayerViewModel]).
     */
    private var pendingSeekTargetMs: Long? = null

    /**
     * True while a new file is being loaded. The END_FILE of the previously playing file
     * that is emitted by mpv during replacement must not be treated as playback end.
     */
    private var loadingNewFile = false

    /**
     * Whether the current item ever reached FILE_LOADED. An END_FILE without a preceding
     * FILE_LOADED means mpv failed to open/decode the stream (e.g. a direct-play source the
     * codec-profile relaxation now allows but mpv itself cannot handle). In that case a
     * [pendingError] is reported so the ViewModel can fall back to direct stream / transcoding.
     */
    private var fileLoadedForCurrentItem = false

    /**
     * Error surfaced through [getState] to trigger the playback fallback in PlayerViewModel.
     * Reset whenever a new item starts loading.
     */
    private var pendingError: PlaybackException? = null

    /**
     * Set while an explicit stop was requested (handleStop / handleRelease), so the resulting
     * END_FILE is not misinterpreted as a failed load.
     */
    private var stopRequested = false

    private var decoderProvider: () -> DecoderType = { DecoderType.HARDWARE }
    private var decoderListener: (DecoderType) -> Unit = {}

    private val mainHandler = Handler(looper)

    /**
     * 播放停滞看门狗：播放中位置连续几秒不往前走，就当成连接已死。
     *
     * 判据不是「有没有在缓冲」—— 实测断流时 mpv 并不把 `paused-for-cache` 置真，画面冻住、
     * 音频 underrun，位置却仍以每秒几毫秒的速度爬（详见 [PlaybackStallWatchdog]）。这里只
     * 提供位置与倍速，报不报、怎么报由 [reportPlaybackStall] 决定。
     */
    private val playbackStallWatchdog = PlaybackStallWatchdog(
        scheduler = HandlerScheduler(mainHandler),
        checkIntervalMs = PLAYBACK_STALL_CHECK_INTERVAL_MS,
        maxStalledChecks = PLAYBACK_STALL_MAX_CHECKS,
        warmupChecks = PLAYBACK_STALL_WARMUP_CHECKS,
        positionMs = ::currentPositionMs,
        speed = { MpvCore.speed },
        onStall = ::reportPlaybackStall,
    )

    /** 上一次喂给看门狗的判定结果，只用于把重复的日志压掉。 */
    private var stallWatchdogActive = false

    /**
     * 片尾兜底：媒体时钟在片尾停住就按「播完」收尾。
     *
     * mpv 的 `eof-reached` 并不总会到达（seek 落在片尾、极短文件、部分容器/HLS 源），而
     * `keep-open=yes` 又保证文件不会被卸载 —— 只靠那个属性，播放器会永远停在最后一帧上
     * "继续播放"，进度条不满、播放页也收不到结束信号（见 [EndOfFileWatchdog]）。
     */
    private val endOfFileWatchdog = EndOfFileWatchdog(
        scheduler = HandlerScheduler(mainHandler),
        checkIntervalMs = END_OF_FILE_CHECK_INTERVAL_MS,
        settleChecks = END_OF_FILE_SETTLE_CHECKS,
        positionMs = ::currentPositionMs,
        durationMs = { durationMs },
        onEndOfFile = {
            finishPlayback("clock stopped at the end")
            // 看门狗不是 mpv 事件，走不到 [eventListener] 末尾那次收尾：状态变了必须自己
            // 发布出去。漏掉这两行的后果是 ENDED 只存在于这个字段里 —— 播放页继续以为
            // 在播（画面冻在最后一帧），既不会自动下一集，也不会退出播放页，
            // 正是「剧集卡在一集不动」的成因（见 [reportPlaybackStall] 的同类处理）。
            updatePlaybackWatchdogs()
            invalidateState()
        },
    )

    /**
     * 用户是否明确按了暂停。
     *
     * 只看 mpv 的 `pause` 不够：`keep-open` 在片尾会把 mpv 自己置成暂停，那种暂停不是用户
     * 意图，[endOfFileWatchdog] 不应因此收手。反过来，用户自己按下的暂停必须让它收手，
     * 否则「在片尾暂停」会被当成播完。
     */
    private var userPaused = false

    private val eventListener: (MpvEvent) -> Unit = { event ->
        when (event) {
            MpvEvent.StartFile -> {
                loadingNewFile = false
                fileLoadedForCurrentItem = false
                stopRequested = false
                durationMs = 0
                firstFrameRendered = false
                pendingSeekTargetMs = null
                // A new file invalidates any error reported for the previous file.
                pendingError = null
                playbackState = STATE_BUFFERING
            }
            MpvEvent.FileLoaded -> {
                fileLoadedForCurrentItem = true
                tracks = MpvCore.getTracks()
                durationMs = readDurationMs()
                applyAudioTrack()
                applySubtitleTrack()
                // ExoPlayer semantics: STATE_READY means "able to immediately play from the
                // current position", not "the file was opened". FILE_LOADED only reports that
                // the demuxer is open - with cache-pause-initial=yes the initial cache fill
                // still has to complete before playback can start, and the paused-for-cache
                // event arriving afterwards used to flip the state back to BUFFERING. That
                // BUFFERING -> READY -> BUFFERING flicker disposed and recreated the loading
                // indicator (restarting its spin) on every load. Staying in BUFFERING here
                // collapses the whole initial fill into a single transition to READY, exactly
                // like media3's load control reports READY only once enough is buffered.
                // A prepared player that is not asked to play is STATE_READY in media3 as
                // well, hence the pause check.
                if (MpvCore.pause) playbackState = STATE_READY
            }
            is MpvEvent.EndFile -> if (!loadingNewFile) handleEndFile(event)
            MpvEvent.PlaybackRestart -> {
                // 结束后 keep-open 仍会偶尔给出 PLAYBACK_RESTART（它就停在最后一帧上"重新开始"）。
                // 这里若无条件退回 READY，播放页会看到一个「还在播」的播放器：画面冻在片尾、
                // 进度条不满、既不再收到结束信号也不会退出。ENDED 是终态，只有 seek（见
                // [handleSeek]）能把它撤回来。
                if (playbackState != STATE_ENDED) {
                    playbackState = STATE_READY
                    // 画面重新开始（seek 出首帧 / 起播 / 恢复播放）。
                    Timber.d("PlaybackRestart: pos=%dms pause=%s", currentPositionMs(), MpvCore.pause)
                }
                // Note: the pending seek target is intentionally NOT cleared here. mpv emits
                // PLAYBACK_RESTART before time-pos reflects the new position, so clearing it
                // here made the position briefly fall back to the pre-seek value (the seek bar
                // jumped to the target, snapped back, then jumped again). It is cleared in
                // currentPositionMs() once time-pos has actually settled on the target.
                if (!firstFrameRendered) {
                    firstFrameRendered = true
                    pendingFirstFrame = true
                }
            }
            MpvEvent.Seek -> playbackState = STATE_BUFFERING
            // paused-for-cache is mpv's genuine "cannot proceed right now" signal - both the
            // initial fill (cache-pause-initial=yes) and rebuffering during playback. It is
            // the ExoPlayer-equivalent of the load control dropping back to STATE_BUFFERING,
            // and unlike the old FILE_LOADED-based READY it does not flicker.
            is MpvEvent.Caching -> {
                playbackState = when {
                    event.isCaching -> STATE_BUFFERING
                    // 缓存追上来只说明"能播了"，不能把已经结束的播放重新点亮：结束时 mpv
                    // 自己的收尾同样会给出这个事件，之前它会把 ENDED 悄悄改回 READY。
                    playbackState == STATE_ENDED -> STATE_ENDED
                    else -> STATE_READY
                }
            }
            is MpvEvent.EofReached -> {
                // keep-open=yes keeps the file loaded on the last frame: this is the primary
                // signal for natural playback completion, and seeking away clears it again.
                //
                // 但 eof-reached 并不等于"正常播完"：流被截断时 mpv 同样会把它置真（内嵌
                // ffmpeg 先报 `http: Stream ends prematurely`，再走 end-file）。只看这个标志
                // 会把"播放中途断网"当成播完 —— 播放页据此直接静默关闭退回详情页，用户
                // 完全不知道发生了什么。所以还要核对播放位置是否真的到了片尾。
                //
                // 置假（seek 离开片尾、文件卸载）不在这里改状态：seek 自己会把状态重置，
                // 卸载前播放已经结束，两者都不需要这个事件来判断。
                if (event.isEofReached) finishPlayback("eof-reached")
            }
            is MpvEvent.DurationChanged -> {
                // Duration may only become known (or grow) after loading started.
                if (event.durationMs > 0 && event.durationMs != durationMs) {
                    durationMs = event.durationMs
                }
            }
            MpvEvent.DecoderChanged -> reportDecoderState()
            MpvEvent.TrackListChanged -> {
                // External subtitle tracks, in particular network ones, may appear only after
                // FILE_LOADED. Refresh and re-apply the pending selection once they are known.
                tracks = MpvCore.getTracks()
                applyAudioTrack()
                applySubtitleTrack()
            }
            // pause/speed changed on mpv's side (e.g. an external pause): the new value is already
            // in MpvCore's cache, so only the state refresh below is needed.
            MpvEvent.HotPropertyChanged -> Unit
        }
        // 几乎所有事件都可能改变 playbackState（缓冲 / 就绪 / 结束），看门狗的计时跟着走。
        updatePlaybackWatchdogs()
        invalidateState()
    }

    init {
        MpvCore.initialize(application)
        MpvCore.subscribe(eventListener)
    }

    /**
     * The surface currently handed to mpv, or null when mpv holds none.
     *
     * media3's `PlayerView.setPlayer` calls `clearVideoSurfaceView` right before
     * `setVideoSurfaceView` on *every* invocation, and the Compose player screen recomposes
     * several times per second (its position poll). Acting on those two transitions literally -
     * detaching on the clear, re-attaching on the set - made the platform [Surface] be torn
     * down and recreated at that rate, which killed mpv's video output while its audio track
     * kept playing: a black picture with sound.
     *
     * [handleSetVideoOutput] / [handleClearVideoOutput] and the holder callbacks therefore all
     * go through [attachSurface] / [detachSurface], which only act on a real change of output.
     */
    private var attachedSurface: Surface? = null

    /** The view [surfaceHolderCallback] is currently registered on, or null. */
    private var attachedSurfaceView: SurfaceView? = null

    /** Pending teardown posted by [handleClearVideoOutput], cancelled by a matching set. */
    private var pendingDetach: Runnable? = null

    /**
     * mpv 卸载了当前文件：决定这次结束对 media3 状态意味着什么。
     *
     * libmpv-android 1.1.0 起事件里带着 mpv 自己给出的 reason（以及 ERROR 时的错误码），
     * 所以「有没有走到 FILE_LOADED」「是不是主动 stop」这两条反推逻辑退居兜底：mpv 的判定
     * 比我们从播放位置反推更准，尤其是它终于能把「文件打不开」和「播放中途失败」分开。
     */
    private fun handleEndFile(event: MpvEvent.EndFile) {
        // eof-reached 来自观察者缓存，绝不在这里同步读取（主线程，见 readDurationMs）。
        val eofReached = MpvCore.eofReached
        Timber.d(
            "mpv end-file: reason=%s error=%d eofReached=%b fileLoaded=%b stopRequested=%b",
            event.reason,
            event.error,
            eofReached,
            fileLoadedForCurrentItem,
            stopRequested,
        )
        when {
            // 主动 stop（切集 / 退出播放页）与实例退出都属正常收尾，不产生错误。
            stopRequested ||
                event.reason == MpvEvent.EndFileReason.STOP ||
                event.reason == MpvEvent.EndFileReason.QUIT -> playbackState = STATE_IDLE

            // mpv 明确报错。出过画面说明是播放中途失败（读取/连接断），否则就是根本打不开；
            // 两者都交给上层回退，但错误码不同：前者按网络中断，上层会立刻提示用户。
            event.reason == MpvEvent.EndFileReason.ERROR -> {
                pendingError = PlaybackException(
                    "mpv ended playback with error ${event.error}",
                    null,
                    if (fileLoadedForCurrentItem) {
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                    } else {
                        PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                    },
                )
                playbackState = STATE_IDLE
            }

            // 兜底：mpv 没给错误码又没走到 FILE_LOADED，仍按「打不开」处理 —— 直连源被放宽的
            // codec profile 放进来、mpv 自己却解不了时走的就是这条路，必须报错让上层回退，
            // 否则播放页会一直停在 STATE_IDLE。
            !fileLoadedForCurrentItem -> {
                pendingError = PlaybackException(
                    "mpv failed to open the media stream",
                    null,
                    PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                )
                playbackState = STATE_IDLE
            }

            // 其余情况是「文件自己播到了头」（keep-open 关掉时、或源本身结束）。END_FILE 的
            // EOF 结论就是 mpv 的最终判定，不再要求 eof-reached 也为真 —— 两者是同一个事实的
            // 两种报告方式，互相等待只会让「已经播完」悄悄退化成 IDLE：播放页既不退出，
            // 也不再收到任何信号。是否真的到了片尾由 [finishPlayback] 统一核对。
            else -> finishPlayback("end-file ${event.reason}")
        }
    }

    /**
     * 把当前播放收敛到「已播完」这一个终态。
     *
     * 三个入口共用：mpv 的 `eof-reached`、`end-file(EOF)`，以及片尾时钟停住的兜底判定
     * （[EndOfFileWatchdog]）。合到一处，是因为它们的后果完全一样：状态终态化、位置对齐到
     * 片尾、让上层收尾（上报停止 / 标记已看 / 关闭播放页）。
     *
     * 但不能无条件采信：流被截断时 mpv 同样报 EOF（日志 `http: Stream ends prematurely` →
     * `end-file`），那时位置距片尾还差一大截，报成播完等于让播放页静默退出。这种按断流报错，
     * 交给上层的回退链。
     *
     * @param signal 触发判定的信号，只进日志 —— 排查「为什么这次没退出」时先看这一行。
     */
    private fun finishPlayback(signal: String) {
        // 已经结束过（迟到的 eof / end-file）或已经报了错：一次播放只收尾一次。
        if (playbackState == STATE_ENDED || pendingError != null) return

        if (!isEndOfFileNearEnd()) {
            pendingError = PlaybackException(
                "mpv reported end of file well before the end of the stream (interrupted)",
                null,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            )
            playbackState = STATE_IDLE
            return
        }

        Timber.d(
            "mpv playback finished (%s): pos=%dms duration=%dms",
            signal,
            MpvCore.timePosMs,
            durationMs,
        )
        pendingSeekTargetMs = null
        // ENDED 之后位置按片尾上报（见 [currentPositionMs]），时钟不再前进，兜底判定收手。
        endOfFileWatchdog.update(watching = false)
        playbackState = STATE_ENDED
    }

    /**
     * 结束播放时的位置是否已经接近片尾。
     *
     * 时长未知（直播 / 时长还没读到的 HLS）时无法判断，一律按"已到结尾"处理 —— 宁可漏报
     * 一次断流，也不要把正常看到结尾误报成错误。
     */
    private fun isEndOfFileNearEnd(): Boolean {
        if (durationMs <= 0) return true
        // 用缓存里的 time-pos：END_FILE 之后 mpv 可能已经把它清零，而缓存保留着最后观测到的位置。
        return currentPositionMs() >= durationMs - END_OF_FILE_TOLERANCE_MS
    }

    /**
     * 把「此刻是否该盯着」喂给两个看门狗：断流判定与片尾判定。
     *
     * 两者看的是同一份状态，只是结论相反（「卡住了」/「播完了」），所以判定入口放在一起，
     * 调用点不必各自记住该更新谁。分开的只是判据：断流看门狗要「位置前进得够快」，
     * 片尾看门狗要「位置贴在片尾且不再前进」（见 [EndOfFileWatchdog]）。
     */
    private fun updatePlaybackWatchdogs() {
        updatePlaybackStallWatchdog()
        updateEndOfFileWatchdog()
    }

    /**
     * 把「此刻是否该盯着」喂给断流看门狗。
     *
     * 几个条件缺一不可，都是为了不误杀本来正常的播放：
     * - [fileLoadedForCurrentItem]：文件还没打开（loadfile 进行中）时位置随时会被清零，不参与判断。
     * - [firstFrameRendered]：第一帧出来之前位置本来就不动（`cache-pause-initial` 要先把缓存
     *   填满，实测这一停可以超过 15 秒，期间 mpv 在正常下载分片）。这段时间由播放页的
     *   加载提示负责（ACTIVE → SLOW → STUCK 九秒后给出重试），不归看门狗管 —— 少了这条，
     *   一次冷启动填充就会被判成断流。
     * - READY / BUFFERING：IDLE（还没起播或已停止）与 ENDED 下位置本来就不该动。
     * - 未暂停：用户主动按了暂停，位置不动是预期行为，恢复播放时重新计时。
     * - 未到片尾：keep-open 让 mpv 停在最后一帧，位置同样不动，但那是正常播完。
     * - 没有待上报的错误：已经判过一次就不再重复上报。
     *
     * 起播之后的一段（转码数据一阵一阵地来）不在这里排除 —— 那由看门狗自己处理：它要先
     * 攒够若干个健康周期，才开始把「位置不走」当回事（见 [PlaybackStallWatchdog]）。
     */
    private fun updatePlaybackStallWatchdog() {
        val active = playbackState == STATE_READY || playbackState == STATE_BUFFERING
        val watching = fileLoadedForCurrentItem &&
            firstFrameRendered &&
            active &&
            !MpvCore.pause &&
            !MpvCore.eofReached &&
            pendingError == null
        // 只在切换时打一行：排查「为什么断流了没报」时，这一行能直接指出是哪个条件不满足。
        if (watching != stallWatchdogActive) {
            stallWatchdogActive = watching
            Timber.d(
                "stall watchdog gate: watching=%b (state=%d loaded=%b frame=%b pause=%b eof=%b error=%b)",
                watching,
                playbackState,
                fileLoadedForCurrentItem,
                firstFrameRendered,
                MpvCore.pause,
                MpvCore.eofReached,
                pendingError != null,
            )
        }
        playbackStallWatchdog.update(watching)
    }

    /**
     * 把「此刻是否该盯着片尾」喂给 [endOfFileWatchdog]。
     *
     * 只在 READY（真正在播）时盯着，其余条件都是为了不在错误的前提下收尾：
     * - 出过画面：[firstFrameRendered] 之前位置还不代表任何东西。
     * - 用户没有暂停：在片尾按暂停是「停在最后一帧上看」，不是「播完了」。
     * - 没有待生效的 seek：seek 途中位置要么停在旧值、要么被 [pendingSeekTargetMs] 顶着，
     *   看起来都像「不动」，但那不是片尾（见 [handleSeek] 的 restart）。
     * - 时长已知：没有时长就无从判断是否贴到片尾，交给 mpv 自己的 eof/end-file。
     */
    private fun updateEndOfFileWatchdog() {
        val watching = playbackState == STATE_READY &&
            fileLoadedForCurrentItem &&
            firstFrameRendered &&
            !userPaused &&
            pendingSeekTargetMs == null &&
            durationMs > 0
        endOfFileWatchdog.update(watching)
    }

    /**
     * 播放停滞：把这次卡顿当成一次普通的 IO 失败交给上层。
     *
     * 不能就这么让它冻着 —— mpv 会一直重试那个拉不下来的分片，永远不会自己报错。这里复用
     * 现成的错误通路（[getState] 的 playerError → PlayerViewModel 的回退链）：先提示用户连接
     * 有问题，再按现有策略降档 / 转码从当前进度续播。
     *
     * 上报前必须把 mpv 的文件卸载掉，否则回退重新起播的同时，旧文件还在后台按固定间隔重试。
     */
    private fun reportPlaybackStall() {
        // 期间可能已经因为别的路径结束（stop / end-file / eof），那就什么都不用做。
        if (pendingError != null || playbackState == STATE_IDLE || playbackState == STATE_ENDED) return
        Timber.w(
            "mpv playback stalled: position barely advanced for %d checks of %d ms",
            PLAYBACK_STALL_MAX_CHECKS,
            PLAYBACK_STALL_CHECK_INTERVAL_MS,
        )
        pendingError = PlaybackException(
            "mpv playback stalled (position did not advance for about " +
                "${PLAYBACK_STALL_MAX_CHECKS * PLAYBACK_STALL_CHECK_INTERVAL_MS} ms)",
            null,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
        // 主动停止 → END_FILE 走 stopRequested 分支，只把状态收回到 IDLE，不会覆盖上面的错误。
        stopRequested = true
        playbackState = STATE_IDLE
        MpvCore.command(arrayOf("stop"))
        invalidateState()
    }

    private val surfaceHolderCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            attachSurface(holder.surface, attachedSurfaceView)
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            updateSurfaceSize(width, height)
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            // The handler is called with the surface it is destroying; only react if that is
            // still the one mpv is using.
            if (attachedSurface === holder.surface) swapToPlaceholderOutput()
        }
    }

    /**
     * 可见的 SurfaceView 没有 surface 时（切后台、窗口隐藏、进出小窗的过渡帧），交给 mpv 的
     * 1x1 占位输出。
     *
     * 不能像从前那样直接把 surface 抽走（`vid=no` + detach）：mpv 一旦失去视频输出，唯一能
     * 把它唤醒的动作是「重新选视频轨」，而重选会让 mpv 重建视频链并内部 seek 一次 —— 已经
     * 下载好的预读缓存（demuxer 缓存最多 64MB）会被整段丢弃，回来时进度不变、缓冲条清零、
     * 重新转圈重下。手机流量上这一下非常刺眼。
     *
     * 换上一块离屏 surface 顶住：mpv 的视频输出始终活着，真正的 surface 回来时只是换了个输出
     * 目标，解码链路和缓存都不动。
     */
    private var placeholderSurface: Surface? = null
    private var placeholderTexture: SurfaceTexture? = null

    private fun placeholderOutput(): Surface = placeholderSurface ?: run {
        val texture = SurfaceTexture(0).apply { setDefaultBufferSize(1, 1) }
        placeholderTexture = texture
        Surface(texture).also { placeholderSurface = it }
    }

    /** 把 mpv 的输出从即将销毁的 surface 换到占位输出上（不 detach，见 [placeholderOutput]）。 */
    private fun swapToPlaceholderOutput() {
        if (attachedSurface === placeholderSurface) return
        val placeholder = placeholderOutput()
        Timber.d("surface -> placeholder: pos=%dms cache=%dms", MpvCore.timePosMs, MpvCore.demuxerCacheMs)
        attachedSurface = placeholder
        MpvCore.attachSurface(placeholder)
    }

    /** 释放占位输出（播放器收尾时调用，否则 Surface/SurfaceTexture 留到 GC）。 */
    private fun releasePlaceholderOutput() {
        if (attachedSurface === placeholderSurface) attachedSurface = null
        placeholderSurface?.release()
        placeholderSurface = null
        placeholderTexture?.release()
        placeholderTexture = null
    }

    /** Hands [surface] to mpv. Repeated calls for the surface already attached are no-ops. */
    private fun attachSurface(surface: Surface?, surfaceView: SurfaceView?) {
        if (surface == null || attachedSurface === surface) return
        Timber.d(
            "surface attach: pos=%dms cache=%dms (previous=%b)",
            MpvCore.timePosMs,
            MpvCore.demuxerCacheMs,
            attachedSurface != null,
        )
        // mpv holds a single video output: drop the previous one before replacing it - except
        // for the placeholder, which is swapped out instead of detached so that the transition
        // back to the real surface never restarts the video chain (see [placeholderOutput]).
        if (attachedSurface != null && attachedSurface !== placeholderSurface) {
            MpvCore.detachSurface()
            attachedSurface = null
        }
        attachedSurface = surface
        MpvCore.attachSurface(surface)
        // 这里刻意不写 `vid=auto`：视频轨从没被取消过（见 [placeholderOutput]），再选一次就会
        // 触发上面说的重建视频链 + 内部 seek，把预读缓存整段丢掉。
        // Report the size on (re)attach instead of trusting the last surfaceChanged: that callback
        // is only guaranteed for size *changes*, and a stale android-surface-size changes the
        // aspect of the picture (mpv scales into the size it was told), it does not just blur it.
        // The output is being rebuilt from scratch here, so the size is not a change that could be
        // coalesced with an earlier one - forget what mpv was told and hand it over right away.
        reportedSurfaceWidth = -1
        reportedSurfaceHeight = -1
        surfaceView?.let { updateSurfaceSize(it.width, it.height) }
    }

    /** Size last requested by the platform, in pixels; -1 until the first callback. */
    private var requestedSurfaceWidth = -1
    private var requestedSurfaceHeight = -1

    /** Size last handed to mpv, in pixels; -1 until the first one is sent. */
    private var reportedSurfaceWidth = -1
    private var reportedSurfaceHeight = -1

    /**
     * Applies [requestedSurfaceWidth] x [requestedSurfaceHeight] to mpv, if it is still current.
     *
     * Runs only after the size has been quiet for [SURFACE_SIZE_SETTLE_MS] rather than on the
     * change itself, so a burst of callbacks from one rotation is folded into a single write.
     */
    private val commitSurfaceSize = Runnable {
        val width = requestedSurfaceWidth
        val height = requestedSurfaceHeight
        if (width <= 0 || height <= 0) return@Runnable
        if (width == reportedSurfaceWidth && height == reportedSurfaceHeight) return@Runnable
        reportedSurfaceWidth = width
        reportedSurfaceHeight = height
        MpvCore.setProperty("android-surface-size", "${width}x$height")
    }

    /**
     * Tells mpv how large the video surface currently is, in pixels.
     *
     * The value must be the surface size in pixels - never a layout size in dp: mpv renders into
     * the size it is told and the platform stretches that buffer onto the real surface.
     *
     * Neither the value nor the moment is taken literally. mpv reacts to a change of
     * `android-surface-size` by tearing down its video output - the EGL window surface, the
     * swapchain and, with hwdec, the interop - and it produces no frames until the new one is up.
     * One rotation produces several `surfaceChanged` callbacks within a frame or two (window
     * resize, then the system bars and insets settling, then a relayout of the container), and
     * applying each of them made mpv rebuild its output once per callback - the stutter during
     * rotation. Sizes are therefore held until they stop changing and applied once
     * ([commitSurfaceSize]); a size mpv already has is dropped instead of re-applied.
     */
    private fun updateSurfaceSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (width == requestedSurfaceWidth && height == requestedSurfaceHeight) return
        requestedSurfaceWidth = width
        requestedSurfaceHeight = height
        // Back at the size mpv is already rendering into (a rotation that was cancelled): the
        // pending update is not a change any more.
        if (width == reportedSurfaceWidth && height == reportedSurfaceHeight) {
            mainHandler.removeCallbacks(commitSurfaceSize)
            return
        }
        // First size after (re)attaching the surface: nothing to coalesce against, and delaying it
        // would only let mpv configure its output with the wrong size once more.
        if (reportedSurfaceWidth < 0) {
            commitSurfaceSize.run()
            return
        }
        // Restart the quiet window: only a size that survives it is worth a video output rebuild.
        mainHandler.removeCallbacks(commitSurfaceSize)
        mainHandler.postDelayed(commitSurfaceSize, SURFACE_SIZE_SETTLE_MS)
    }

    /** Takes the current surface away from mpv, if there is one. */
    private fun detachSurface() {
        if (attachedSurface == null) return
        Timber.d(
            "surface detach: pos=%dms cache=%dms",
            MpvCore.timePosMs,
            MpvCore.demuxerCacheMs,
        )
        attachedSurface = null
        // 只把 native surface 交回系统，**不**动 `vid`。
        // 设 `vid=no`（之后为恢复画面还得 `vid=auto`）是一次「取消视频轨 + 重新选轨」：mpv 会
        // 为此重建视频链并内部 seek 到当前时间点，已经下载完的预读缓存（demuxer 缓存）被整段
        // 丢弃，于是切后台 / 进小窗 / 灭屏回来都要重新下载，进度不变但缓冲条清零、重新转圈。
        // 只在播放器真正收尾时才会走到这里，此时的播放链路本来就要结束了。
        MpvCore.detachSurface()
    }

    /** Calls off the teardown [handleClearVideoOutput] posted, if one is still pending. */
    private fun cancelPendingDetach() {
        pendingDetach?.let { mainHandler.removeCallbacks(it) }
        pendingDetach = null
    }

    private val permanentAvailableCommands =
        Player.Commands.Builder()
            .addAll(
                COMMAND_PLAY_PAUSE,
                COMMAND_STOP,
                COMMAND_SET_SPEED_AND_PITCH,
                COMMAND_GET_CURRENT_MEDIA_ITEM,
                COMMAND_GET_TIMELINE,
                COMMAND_GET_METADATA,
                COMMAND_SET_PLAYLIST_METADATA,
                COMMAND_SET_MEDIA_ITEM,
                COMMAND_GET_AUDIO_ATTRIBUTES,
                COMMAND_SET_AUDIO_ATTRIBUTES,
                COMMAND_GET_VOLUME,
                COMMAND_SET_VOLUME,
                COMMAND_SET_VIDEO_SURFACE,
                COMMAND_GET_TEXT,
                COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                COMMAND_SET_TRACK_SELECTION_PARAMETERS,
                COMMAND_RELEASE,
                // COMMAND_SET_SHUFFLE_MODE,
                // COMMAND_SET_REPEAT_MODE,
                // COMMAND_CHANGE_MEDIA_ITEMS,
                // COMMAND_GET_TRACKS, tracks are managed via the Jellyfin UI and MpvPlayer methods,
                // not through media3's track information
                // COMMAND_PREPARE, mpv can use the start option to jump to a position while
                // loading, so an explicit prepare step is unnecessary
            )
            .build()

    override fun getState(): State {
        // Read from MpvCore's cache, never via a synchronous mpv property read: getState() runs
        // on the main thread (media3) on every state refresh, and during initial load such a read
        // can block on mpv's core lock long enough to stutter the loading spinner.
        val paused = MpvCore.pause
        val speed = MpvCore.speed.toFloat()

        val mediaItemData = MediaItemData.Builder(mediaItemUid)
            .setMediaItem(currentMediaItem ?: MediaItem.EMPTY)
            .setDurationUs(if (durationMs > 0) Util.msToUs(durationMs) else C.TIME_UNSET)
            .setIsSeekable(true)
            .build()

        // A reported player error is terminal for the current item. The fallback triggered
        // in PlayerViewModel is asynchronous, so while it runs, late property events of the
        // failed file (paused-for-cache / eof-reached) may move playbackState out of IDLE.
        // media3's State only permits a playerError in STATE_IDLE, so pin the reported state
        // to IDLE until StartFile of the next item clears pendingError.
        val effectivePlaybackState = if (pendingError != null) STATE_IDLE else playbackState

        return State.Builder()
            .setPlaylist(listOf(mediaItemData))
            .setAvailableCommands(permanentAvailableCommands)
            // keep-open leaves mpv internally paused on the last frame without changing the pause
            // property, so STATE_ENDED has to report playWhenReady=false explicitly (media3 semantics).
            .setPlayWhenReady(effectivePlaybackState != STATE_ENDED && !paused, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(effectivePlaybackState)
            .setPlayerError(pendingError)
            .setNewlyRenderedFirstFrame(consumePendingFirstFrame())
            .setPlaybackSuppressionReason(PLAYBACK_SUPPRESSION_REASON_NONE)
            .setContentPositionMs { currentPositionMs() }
            .setContentBufferedPositionMs { bufferedPositionMs() }
            .setPlaybackParameters(PlaybackParameters(speed))
            .build()
    }

    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> {
        val surfaceView = videoOutput as SurfaceView
        // media3 pairs this with a [handleClearVideoOutput] for the very same view: the pending
        // teardown of that clear is called off here.
        cancelPendingDetach()
        if (surfaceView !== attachedSurfaceView) {
            unregisterSurfaceHolder()
            attachedSurfaceView = surfaceView
            surfaceView.holder.addCallback(surfaceHolderCallback)
        }
        attachSurface(surfaceView.holder.surface, surfaceView)
        return Futures.immediateFuture(null)
    }

    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> {
        // Called *before* every [handleSetVideoOutput], usually for the very same view (see
        // [attachedSurface] for why reacting immediately broke video playback). The teardown is
        // therefore deferred by one main-loop turn and called off by the matching set: a pair
        // collapses into a no-op, while a clear that is not followed by a set still releases
        // mpv's output.
        val view = videoOutput as? SurfaceView
        cancelPendingDetach()
        val runnable = Runnable {
            pendingDetach = null
            // A null output means "drop whatever is attached"; a specific view only drops the
            // output if that view is still the one mpv renders into.
            if (view == null || attachedSurfaceView === view) {
                unregisterSurfaceHolder()
                // 播放器还活着，只是这个视图没了：换成占位输出，别把 mpv 的视频输出拆掉 ——
                // 拆掉之后只能靠重选视频轨唤醒，预读缓存会整段丢（见 [placeholderOutput]）。
                swapToPlaceholderOutput()
            }
        }
        pendingDetach = runnable
        mainHandler.post(runnable)
        return Futures.immediateFuture(null)
    }

    /** Unregisters [surfaceHolderCallback] from whatever view it was registered on. */
    private fun unregisterSurfaceHolder() {
        attachedSurfaceView?.holder?.removeCallback(surfaceHolderCallback)
        attachedSurfaceView = null
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        MpvCore.setProperty("pause", !playWhenReady)
        // 记住这是「用户的」暂停：mpv 在片尾自己按下的暂停不该让片尾判定收手。
        userPaused = !playWhenReady
        // 暂停时撤掉两个看门狗的计时（用户自己停的），恢复播放时重新开始计时。
        updatePlaybackWatchdogs()
        return Futures.immediateFuture(null)
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val wasEnded = playbackState == STATE_ENDED

        // Duration may only become known after FILE_LOADED (e.g. HLS transcodes); refresh it
        // so the EOF safety margin also works for those sources.
        val currentDurationMs = readDurationMs()
        if (currentDurationMs > 0) durationMs = currentDurationMs

        // Never let a user seek (double-tap fast forward, swipe gesture, progress bar) land
        // exactly on EOF: mpv would end playback immediately, mark the episode as watched and
        // advance to the next one. Keep a small margin and let playback finish naturally.
        val targetMs = if (durationMs > Constants.SEEK_TO_END_SAFETY_MARGIN_MS) {
            positionMs.coerceIn(0, durationMs - Constants.SEEK_TO_END_SAFETY_MARGIN_MS)
        } else {
            positionMs.coerceAtLeast(0)
        }

        // Report the target position immediately, even before mpv processed the command,
        // so callers reading currentPosition right after seekTo() (e.g. a quick second
        // press of "previous") don't observe the stale pre-seek position.
        pendingSeekTargetMs = targetMs
        // seek 期间位置本来就不动（网络源可能要好几秒），两个看门狗都从新位置重新计时：
        // 否则一次慢 seek 会被当成断流，或（seek 落在片尾时）被当成已经播完。
        playbackStallWatchdog.restart()
        endOfFileWatchdog.restart()

        val seconds = "%.3f".format(Locale.ROOT, targetMs / 1000.0)
        MpvCore.command(arrayOf("seek", seconds, "absolute+exact"))
        invalidateState()

        // With keep-open=yes mpv stays internally paused on the last frame at EOF.
        // Seeking away from it has to resume playback, matching ExoPlayer's seekTo()
        // behavior after STATE_ENDED.
        if (wasEnded) {
            // 从片尾往回拖：ENDED 立刻作废 —— 否则位置会一直被钳在时长上（见
            // [currentPositionMs]），进度条拖不动，兜底的片尾判定也不会重新武装。
            playbackState = STATE_BUFFERING
            userPaused = false
            MpvCore.setProperty("pause", false)
            updatePlaybackWatchdogs()
        }
        return Futures.immediateFuture(null)
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        MpvCore.setProperty("speed", playbackParameters.speed.toDouble())
        return Futures.immediateFuture(null)
    }

    override fun handleStop(): ListenableFuture<*> {
        stopRequested = true
        // 主动停止不是断流。END_FILE 要绕一圈才回来，若让计时继续跑，它可能在用户已经离开
        // 播放页之后抢先报错，把上层又拖进一次回退重播。片尾判定同理：用户自己退出时不该
        // 再补一次「播完了」。
        playbackStallWatchdog.update(false)
        endOfFileWatchdog.update(false)
        MpvCore.command(arrayOf("stop"))
        return Futures.immediateFuture(null)
    }

    override fun handleSetTrackSelectionParameters(
        trackSelectionParameters: TrackSelectionParameters,
    ): ListenableFuture<*> {
        this.trackSelectionParameters = trackSelectionParameters
        return Futures.immediateFuture(null)
    }

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        val mediaItem = mediaItems[0]
        val localConfiguration = mediaItem.localConfiguration
            ?: return Futures.immediateFuture(null)

        loadingNewFile = true
        fileLoadedForCurrentItem = false
        stopRequested = false
        pendingError = null
        mediaItemUid = UUID.randomUUID()
        currentMediaItem = mediaItem
        tracks = emptyList()
        durationMs = 0
        firstFrameRendered = false
        pendingFirstFrame = false
        // 换片：上一个文件「已起播」的结论、以及它未走完的计时都不能顺延过来。
        playbackStallWatchdog.reset()
        stallWatchdogActive = false
        endOfFileWatchdog.reset()
        userPaused = false

        // hwdec is a global runtime option, not a per-file loadfile option.
        MpvCore.setProperty(
            "hwdec",
            if (decoderProvider() == DecoderType.HARDWARE) "auto" else "no",
        )

        val options = mutableListOf<String>()
        val externalSubtitleFiles = localConfiguration.subtitleConfigurations.joinToString(":") { config ->
            // Escape list separators in mpv's path-list syntax.
            config.uri.toString().replace(":", "\\:")
        }
        if (externalSubtitleFiles.isNotEmpty()) {
            options += "sub-files-set=$externalSubtitleFiles"
        }
        options += "start=+%.3f".format(Locale.ROOT, startPositionMs / 1000.0)

        // 「播放缓冲区大小」设置：在文件加载前下发 demuxer 预读上限（排队先于下面的
        // loadfile 执行），蜂窝网络下已是降档后的值。
        bufferLimitsProvider().let { MpvCore.setDemuxerBufferLimits(it.first, it.second) }

        MpvCore.command(
            arrayOf(
                "loadfile",
                localConfiguration.uri.toString(),
                "replace",
                "0",
                options.joinToString(","),
            ),
        )
        return Futures.immediateFuture(null)
    }

    override fun handleRelease(): ListenableFuture<*> {
        stopRequested = true
        playbackStallWatchdog.update(false)
        endOfFileWatchdog.update(false)
        cancelPendingDetach()
        // A size that is still inside its settle window must not reach mpv after the stop below.
        mainHandler.removeCallbacks(commitSurfaceSize)
        unregisterSurfaceHolder()
        detachSurface()
        releasePlaceholderOutput()
        MpvCore.unsubscribe(eventListener)
        MpvCore.command(arrayOf("stop"))
        return Futures.immediateFuture(null)
    }

    override fun handleSetAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean): ListenableFuture<*> {
        return Futures.immediateFuture(null)
    }

    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> {
        return Futures.immediateFuture(null)
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> {
        return Futures.immediateFuture(null)
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        return Futures.immediateFuture(null)
    }

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        return Futures.immediateFuture(null)
    }

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        return Futures.immediateFuture(null)
    }

    /**
     * Attaches [analyticsCollector] to this player.
     *
     * Takes a non-null collector on purpose: attaching is what makes the collector releasable
     * ([AnalyticsCollector.release] must follow [AnalyticsCollector.setPlayer]), so the caller
     * has to hand over a usable instance rather than a nullable one the player then has to
     * assert away.
     */
    @UnstableApi
    fun setAnalyticsCollector(analyticsCollector: AnalyticsCollector) {
        analyticsCollector.setPlayer(this, applicationLooper)
    }

    fun disableSubTrack() {
        subtitleSelection = SubtitleSelection.Disabled
        MpvCore.setProperty("sid", "no")
    }

    fun setSubtitleEncodeTrack() {
        subtitleSelection = SubtitleSelection.Encoded
        MpvCore.setProperty("sid", "no")
    }

    fun setSubtitleEmbedTrack(trackIndex: Int) {
        subtitleSelection = SubtitleSelection.Embedded(trackIndex)
        applySubtitleTrack()
    }

    fun setSubtitleExternalTrack(filename: String?) {
        subtitleSelection = SubtitleSelection.External(filename)
        applySubtitleTrack()
    }

    fun setAudioTrack(trackIndex: Int) {
        selectedAudioTrackIndex = trackIndex
        applyAudioTrack()
    }

    fun setDecoderProcessor(decoderProvider: () -> DecoderType, decoderListener: (DecoderType) -> Unit) {
        this.decoderProvider = decoderProvider
        this.decoderListener = decoderListener
    }

    private fun readDurationMs(): Long {
        // From the cache maintained by MpvCore's property observer (the value arrives with the
        // change event, off the main thread). The previous synchronous read ran on the main
        // thread from the FILE_LOADED handler and could block on mpv's core lock while the
        // demuxer was busy - during the initial load that stalled the UI thread long enough
        // to visibly stutter the loading spinner.
        return MpvCore.durationMs
    }

    private fun currentPositionMs(): Long {
        // 播完之后 media3 的语义是「位置 == 时长」：进度条要走到头，上报给服务端的停止位置
        // 也该是片尾（ExoPlayer 就是这么报的）。mpv 的 time-pos 只会停在最后一帧上，比
        // duration 少几十到几百毫秒 —— 照搬的话，一个 1 秒的片子进度条永远停在 96%。
        if (playbackState == STATE_ENDED && durationMs > 0) return durationMs
        // From the cache (updated by mpv's observer), not a synchronous read: this feeds
        // getState()'s content-position supplier on the main thread.
        val timePosMs = MpvCore.timePosMs
        // While a seek is in flight mpv keeps reporting the pre-seek time-pos (for network
        // sources this can take more than a second). Return the seek target instead until mpv
        // actually caught up to it, matching ExoPlayer's immediate position update on seekTo().
        // Releasing the target as soon as playback "restarted" is not enough: PLAYBACK_RESTART
        // can fire while time-pos is still the old value, which made the position snap back
        // to the pre-seek point for a poll cycle before settling on the target.
        val pendingTarget = pendingSeekTargetMs
        if (pendingTarget != null) {
            if (abs(timePosMs - pendingTarget) > Constants.SEEK_POSITION_SETTLE_EPSILON_MS) {
                return pendingTarget
            }
            // mpv caught up (or the seek was smaller than the epsilon): time-pos is authoritative
            pendingSeekTargetMs = null
        }
        return timePosMs
    }

    private fun bufferedPositionMs(): Long {
        // From the cache, not a synchronous `demuxer-cache-time` read (see currentPositionMs).
        return MpvCore.demuxerCacheMs
    }

    private fun consumePendingFirstFrame(): Boolean {
        return pendingFirstFrame.also { pendingFirstFrame = false }
    }

    private fun applyAudioTrack() {
        val trackIndex = selectedAudioTrackIndex ?: return
        val trackId = tracks
            .filter { track ->
                track.getTrackType() == MpvCore.TrackType.AUDIO && !track.external
            }.getOrNull(trackIndex)?.id ?: return
        MpvCore.setProperty("aid", trackId)
    }

    private fun applySubtitleTrack() {
        val sid = when (val selection = subtitleSelection) {
            SubtitleSelection.Auto -> return // Let mpv choose its default track
            SubtitleSelection.Disabled, SubtitleSelection.Encoded -> "no"
            is SubtitleSelection.Embedded -> {
                tracks
                    .filter { track ->
                        track.getTrackType() == MpvCore.TrackType.SUBTITLE && !track.external
                    }.getOrNull(selection.trackIndex)?.id ?: "no"
            }
            is SubtitleSelection.External -> {
                tracks.firstOrNull { track ->
                    track.getTrackType() == MpvCore.TrackType.SUBTITLE &&
                        track.external &&
                        selection.filename?.let(track.externalFilename::contains) == true
                }?.id ?: "no"
            }
        }
        MpvCore.setProperty("sid", sid)
    }

    private fun reportDecoderState() {
        // hwdec-current comes from the observer cache: DecoderChanged is posted right after
        // the value was cached, so it is fresh here without a synchronous read on the main
        // thread (see readDurationMs for why that matters during the initial load).
        val hwdec = MpvCore.hwdecCurrent
        val decoderType = if (hwdec.isNullOrEmpty() || hwdec == "no") {
            DecoderType.SOFTWARE
        } else {
            DecoderType.HARDWARE
        }
        decoderListener(decoderType)
    }

    private companion object {
        /** 距结尾小于该时长时视为正常播完，不当作断流。 */
        const val END_OF_FILE_TOLERANCE_MS = 5_000L

        /**
         * 片尾兜底的检查周期（毫秒）。
         *
         * 比断流看门狗密得多：它只在「位置已经贴到片尾」时才可能真的收尾，误判面本来就窄，
         * 而用户对「播完就该退出」的等待以秒计 —— 250ms 一轮，最快半秒内就能收尾。
         */
        const val END_OF_FILE_CHECK_INTERVAL_MS = 250L

        /**
         * 位置在片尾连续多少个周期不动才算「播完」（250ms × 4 = 1 秒）。
         *
         * 留一秒的余量，是为了不把「最后一帧解码慢」「刚 seek 到片尾还在取帧」当成结束；
         * 真到了结尾，这一秒里位置本来也不会再前进。
         */
        const val END_OF_FILE_SETTLE_CHECKS = 4

        /**
         * 播放停滞的检查周期（毫秒）。
         *
         * 每 3 秒做一次位置比较 —— 播放期间这点开销可以忽略，比逐帧判断省得多，也比拿
         * mpv 的 `paused-for-cache` 可靠（断流时它并不置真，见 [PlaybackStallWatchdog]）。
         */
        const val PLAYBACK_STALL_CHECK_INTERVAL_MS = 3_000L

        /**
         * 连续多少个检查周期都没走够进度就判死（3s × 5 ≈ 15 秒）。
         *
         * 取 15 秒：Jellyfin 的 HLS 分片是 3 秒一个，健康连接上位置几乎严格跟着墙上时钟走；
         * 整整 15 秒只爬了不到一半，链路实际上已经不可用了。mpv 自己按 30 秒的节奏重试分片，
         * 等它报错意味着用户先盯着冻结的画面半分钟以上；这里提前判死交给上层回退（通常降档
         * 转码），恢复得更快。
         */
        const val PLAYBACK_STALL_MAX_CHECKS = 5

        /**
         * 连续多少个周期都走满进度，才算「播放稳定了」（3s × 5 = 15 秒）。
         *
         * 在此之前（起播、转码冷启动、断流后重试）数据是一阵一阵来的：位置可能先走一两秒，
         * 再停十几秒等转码追上来。把这些等待算成停滞，会把一次正常的慢启动误判成断流 ——
         * 实测就是这么误报的，所以宁可晚 15 秒开始判断。
         */
        const val PLAYBACK_STALL_WARMUP_CHECKS = 5

        /**
         * 尺寸变化后要静置多久才下发给 mpv（毫秒）。
         *
         * mpv 每收到一次新的 `android-surface-size` 都会重建视频输出，期间不出帧。一次旋转会
         * 连着产生几次 `surfaceChanged`（窗口 resize、系统栏 inset 落定、容器重排），彼此可能
         * 相隔一两帧；给一个约两帧的静置窗口，让这一串变化合并成一次重建。取值太小会漏合并，
         * 太大则旋转后画面会多维持几帧旧尺寸（被合成器拉伸）。
         */
        const val SURFACE_SIZE_SETTLE_MS = 32L
    }
}
