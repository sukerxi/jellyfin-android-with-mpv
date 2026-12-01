package org.jellyfin.mobile.player.mpv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [EndOfFileWatchdog] 的判定语义。
 *
 * 它守的是「mpv 没说自己播完了、但确实已经播完」这一种情况（`eof-reached` / `end-file` 都
 * 没来，文件被 keep-open 留在最后一帧）。判早了的代价是最后几帧被跳过、剧集被误标已看；
 * 判晚了的代价就是用户看到的故障：播放器停在片尾不动，进度条不满，也不退出。
 * 这里用虚拟时钟把边界钉住，不真的等秒。
 */
class EndOfFileWatchdogTest {

    /** 虚拟时钟：推进时间时执行到期的动作（动作本身会再排下一个）。 */
    private class FakeScheduler : Scheduler {
        var now = 0L
            private set

        private var dueAt: Long? = null
        private var action: Runnable? = null

        override fun schedule(delayMs: Long, action: Runnable) {
            dueAt = now + delayMs
            this.action = action
        }

        override fun cancel() {
            dueAt = null
            action = null
        }

        fun advanceBy(deltaMs: Long) {
            val target = now + deltaMs
            while (true) {
                val due = dueAt ?: break
                if (due > target) break
                now = due
                dueAt = null
                val pendingAction = action
                action = null
                pendingAction?.run()
            }
            now = target
        }
    }

    private class Harness(durationMs: Long) {
        val scheduler = FakeScheduler()
        var positionMs = 0L
        var durationMs = durationMs
        var ended = 0
            private set

        val watchdog = EndOfFileWatchdog(
            scheduler = scheduler,
            checkIntervalMs = TICK_MS,
            settleChecks = SETTLE_CHECKS,
            positionMs = { positionMs },
            durationMs = { durationMs },
            onEndOfFile = { ended++ },
        )

        /** 起播：从 [positionMs] 开始盯着。 */
        fun start() = watchdog.update(watching = true)

        /** 模拟 [ticks] 个周期：每个周期位置前进 [perTickMs]。 */
        fun play(ticks: Int, perTickMs: Long = 0L) {
            repeat(ticks) {
                positionMs += perTickMs
                scheduler.advanceBy(TICK_MS)
            }
        }
    }

    @Test
    fun `片尾时钟停住就收尾`() {
        // 实测 mpv 的 time-pos 停在最后一帧上（1 秒的片子是 966ms），不再前进
        val harness = Harness(durationMs = 1_000)
        harness.positionMs = 966
        harness.start()

        harness.scheduler.advanceBy(TICK_MS * (SETTLE_CHECKS - 1))
        assertEquals(0, harness.ended)

        harness.scheduler.advanceBy(TICK_MS)
        assertEquals(1, harness.ended)
    }

    @Test
    fun `正常播放不收尾`() {
        val harness = Harness(durationMs = 60_000)
        harness.start()

        harness.play(ticks = 100, perTickMs = TICK_MS)

        assertEquals(0, harness.ended)
    }

    @Test
    fun `位置在片尾附近仍在前进时不收尾`() {
        // 最后一两秒里 mpv 的位置还会跳（音频时钟/帧间隔），那不是停住
        val harness = Harness(durationMs = 1_000)
        harness.positionMs = 700
        harness.start()

        harness.play(ticks = 3, perTickMs = 100)

        assertEquals(0, harness.ended)
    }

    @Test
    fun `位置停在中间不算播完`() {
        // 断流也会让位置停住，但离片尾远得多 —— 那是断流看门狗的活，不能报成播完
        val harness = Harness(durationMs = 60_000)
        harness.positionMs = 30_000
        harness.start()

        harness.scheduler.advanceBy(TICK_MS * 100)

        assertEquals(0, harness.ended)
    }

    @Test
    fun `离片尾差一点点但还在窗口外时不收尾`() {
        // 1 小时的长片：窗口是 1.5 秒，停在片尾前 1.6 秒不归它管
        val harness = Harness(durationMs = 3_600_000)
        harness.positionMs = 3_600_000 - 1_600
        harness.start()

        harness.scheduler.advanceBy(TICK_MS * 100)
        assertEquals(0, harness.ended)

        // 真正贴到片尾（窗口内）并且停住，才收尾
        harness.positionMs = 3_600_000 - 1_400
        harness.scheduler.advanceBy(TICK_MS * (SETTLE_CHECKS + 1))
        assertEquals(1, harness.ended)
    }

    @Test
    fun `用户暂停在片尾时不收尾`() {
        val harness = Harness(durationMs = 1_000)
        harness.positionMs = 966
        harness.start()
        harness.scheduler.advanceBy(TICK_MS)

        harness.watchdog.update(watching = false)
        harness.scheduler.advanceBy(TICK_MS * 100)

        assertEquals(0, harness.ended)
    }

    @Test
    fun `seek 之后重新计时`() {
        val harness = Harness(durationMs = 60_000)
        harness.positionMs = 59_900
        harness.start()
        // 停住了三个周期，再一个周期就要收尾
        harness.scheduler.advanceBy(TICK_MS * (SETTLE_CHECKS - 1))

        // 用户把进度拖回中间：以新位置重新计时，不该立刻收尾
        harness.positionMs = 20_000
        harness.watchdog.restart()
        harness.scheduler.advanceBy(TICK_MS * (SETTLE_CHECKS - 1))
        assertEquals(0, harness.ended)

        harness.scheduler.advanceBy(TICK_MS * SETTLE_CHECKS)
        assertEquals(0, harness.ended)
    }

    @Test
    fun `时长未知时不收尾`() {
        // 直播 / HLS 还在读 playlists 时 duration 是 0，无法判断是否贴到片尾
        val harness = Harness(durationMs = 0)
        harness.positionMs = 5_000
        harness.start()

        harness.scheduler.advanceBy(TICK_MS * 100)

        assertEquals(0, harness.ended)
    }

    @Test
    fun `换片后重新计时`() {
        val harness = Harness(durationMs = 1_000)
        harness.positionMs = 966
        harness.start()

        harness.watchdog.reset()
        harness.positionMs = 0
        harness.durationMs = 120_000
        harness.start()
        harness.play(ticks = 10, perTickMs = TICK_MS)

        assertEquals(0, harness.ended)
    }

    @Test
    fun `只收尾一次`() {
        val harness = Harness(durationMs = 1_000)
        harness.positionMs = 966
        harness.start()
        harness.scheduler.advanceBy(TICK_MS * SETTLE_CHECKS)
        assertEquals(1, harness.ended)

        // 上层还没来得及改状态，事件仍在涌入：不能重复回调
        repeat(10) {
            harness.watchdog.update(watching = true)
            harness.scheduler.advanceBy(TICK_MS)
        }

        assertEquals(1, harness.ended)
    }

    private companion object {
        const val TICK_MS = 250L
        const val SETTLE_CHECKS = 4
    }
}
