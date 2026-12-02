package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.annotation.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import timber.log.Timber

/**
 * 面板编辑器共用的一点点基础设施：发提示、发"内容变了"、统一的失败处理。
 *
 * 没有做成基类：每个编辑器的状态形状都不一样（元数据是草稿、图片是列表、字幕有两份
 * 列表），抽象出模板方法反而要多写一层。这里只收敛真正重复的东西。
 */
internal class ItemActionSession(
    private val scope: CoroutineScope,
    private val events: SendChannel<ItemActionEvent>,
) {
    fun message(@StringRes textRes: Int, arg: String? = null) {
        scope.launch { events.send(ItemActionEvent.Message(textRes, arg)) }
    }

    /** 条目内容变了：详情页要重新拉一次，面板也要刷新自己那一块。 */
    fun changed() {
        scope.launch { events.send(ItemActionEvent.Changed) }
    }

    /**
     * 执行一次写操作。
     *
     * [onBusy] 由调用方决定往哪个状态里写：面板级的 busy 只锁住自己那块 UI，
     * 不会让整个菜单进入"什么都点不了"的状态。
     */
    fun run(onBusy: (Boolean) -> Unit = {}, block: suspend () -> Unit): Job = scope.launch {
        onBusy(true)
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Item action failed")
            events.send(ItemActionEvent.Message(R.string.item_action_failed))
        } finally {
            onBusy(false)
        }
    }

    /**
     * 执行一次读操作。[reset] 在失败时把加载态关掉——否则面板会一直转圈，
     * 用户只能关掉整个菜单才能重试。
     */
    fun load(tag: String, reset: () -> Unit, block: suspend () -> Unit): Job = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, tag)
            reset()
            events.send(ItemActionEvent.Message(R.string.item_action_failed))
        }
    }
}
