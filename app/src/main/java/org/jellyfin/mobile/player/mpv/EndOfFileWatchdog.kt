package org.jellyfin.mobile.player.mpv

import timber.log.Timber

/**
 * 片尾兜底判定：媒体时钟在片尾停住了，就当播放已经结束。
 *
 * 为什么不能只信 mpv 的 `eof-reached`：它只是「mpv 认为自己到了 EOF」的一种报告方式，
 * 实测里并不总会出现（seek 落在片尾、极短的文件、某些容器/HLS 源上都会缺），而 `keep-open=yes`
 * 又保证文件不会被卸载 —— 两者凑在一起，播放器会永远停在最后一帧上「继续播放」：位置差
 * 最后几十毫秒，进度条不满，播放页收不到任何结束信号，也就不会退出。用户看到的就是
 * 「已经播完了，但一直停在那儿」。
 *
 * 判据刻意取得很窄，避免和 [PlaybackStallWatchdog] 抢活：
 * - **位置停在片尾**：`position >= duration - 窗口`。窗口随片长走（见 [endWindowMs]），
 *   因为最后一帧与容器时长之间的差值本来就不是固定的。
 * - **停住不动**：连续 [settleChecks] 个周期位置没有前进。片尾的最后一次停顿是「没有下一帧
 *   可播」，中途卡住的停顿是「下一帧还没来」—— 前者在这里收尾，后者交给断流看门狗。
 * 位置停在片尾之外的停滞不归它管：那可能是网络断了，报成「播完」会把一次可恢复的故障
 * 变成静默退出。
 *
 * 它不认识 mpv、不认识 media3：位置与时长由调用方以 lambda 提供（都是缓存读，不阻塞主线程），
 * 提醒的节奏走 [Scheduler]（与断流看门狗共用，可用虚拟时钟做单元测试）。
 */
internal class EndOfFileWatchdog(
    private val scheduler: Scheduler,
    private val checkIntervalMs: Long,
    private val settleChecks: Int,
    private val positionMs: () -> Long,
    private val durationMs: () -> Long,
    private val onEndOfFile: () -> Unit,
) {
    /** 是否正在看着（调用方说「此刻正在播，且还没结束」）。 */
    private var watching = false

    /** 本次播放是否已经报过「播完」：一次结束只通知一次，直到播放重新离开结束态。 */
    private var reported = false

    private var lastPositionMs = 0L
    private var frozenChecks = 0

    private val check = Runnable { checkClock() }

    /**
     * 喂入「此刻该不该盯着片尾」。重复调用是幂等的：计时只在 false → true 的那一次开始。
     */
    fun update(watching: Boolean) {
        if (!watching) {
            // 不能只判断 watching：上报之后它已经是 false，但「已上报」的闩锁还在 ——
            // 漏掉这里的话，下一次播放就再也盯不上片尾了。
            if (!this.watching && !reported) return
            this.watching = false
            reported = false
            frozenChecks = 0
            scheduler.cancel()
            return
        }
        if (this.watching || reported) return
        this.watching = true
        frozenChecks = 0
        lastPositionMs = positionMs()
        scheduler.schedule(checkIntervalMs, check)
    }

    /**
     * 位置刚发生过一次预期内的跳跃（seek）：以新位置为起点重新计时。
     *
     * seek 之后 mpv 要过一会儿才把 `time-pos` 挪到目标上，这段时间位置本来就不动；不重新
     * 计时的话，一次落在片尾附近的 seek 会被当成「停在片尾」而立刻收尾。
     */
    fun restart() {
        if (!watching) return
        frozenChecks = 0
        lastPositionMs = positionMs()
        scheduler.schedule(checkIntervalMs, check)
    }

    /** 换了一个媒体文件：之前的计时全部作废。 */
    fun reset() {
        watching = false
        reported = false
        frozenChecks = 0
        scheduler.cancel()
    }

    private fun checkClock() {
        if (!watching) return

        val duration = durationMs()
        val position = positionMs()
        // 时长未知（直播、HLS 还没读到）、或者还没走到片尾附近：不归它管。
        if (duration <= 0 || position < duration - endWindowMs(duration)) {
            frozenChecks = 0
            lastPositionMs = position
            scheduler.schedule(checkIntervalMs, check)
            return
        }

        if (position > lastPositionMs) {
            frozenChecks = 0
        } else {
            frozenChecks++
        }
        lastPositionMs = position

        if (frozenChecks >= settleChecks) {
            watching = false
            reported = true
            frozenChecks = 0
            Timber.d(
                "end-of-file watchdog: clock stopped at %dms of %dms for %d checks",
                position,
                duration,
                settleChecks,
            )
            onEndOfFile()
            return
        }
        scheduler.schedule(checkIntervalMs, check)
    }

    private companion object {
        /**
         * 「片尾附近」的窗口占片长的比例。
         *
         * 取 0.5%：最后一帧与容器时长之间通常只差一帧（几十毫秒），这个比例远远够宽；
         * 同时又不会把片尾几秒的停滞当成「播完」（那更可能是网络断了）。
         */
        const val END_WINDOW_DIVISOR = 200

        /** 窗口下限：短片段只有一两秒，按比例算出来的窗口会小到连最后一帧都盖不住。 */
        const val MIN_END_WINDOW_MS = 250L

        /** 窗口上限：长片也不需要更宽，贴边太久就该交给断流看门狗了。 */
        const val MAX_END_WINDOW_MS = 1_500L

        fun endWindowMs(durationMs: Long): Long =
            (durationMs / END_WINDOW_DIVISOR).coerceIn(MIN_END_WINDOW_MS, MAX_END_WINDOW_MS)
    }
}
