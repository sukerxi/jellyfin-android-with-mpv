package org.jellyfin.mobile.ui.screens.detail.actions

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jellyfin.mobile.data.item.ItemMediaRepository
import java.util.UUID

/** 媒体信息面板：只读，进入时拉一次媒体源。 */
internal class MediaInfoEditor(
    private val repository: ItemMediaRepository,
    private val session: ItemActionSession,
) {
    private val _state = MutableStateFlow(MediaInfoEditorState())
    val state: StateFlow<MediaInfoEditorState> = _state.asStateFlow()

    private var itemId: UUID? = null
    private var loadJob: Job? = null

    fun load(itemId: UUID) {
        this.itemId = itemId
        loadJob?.cancel()
        _state.value = MediaInfoEditorState(loading = true)
        loadJob = session.load("Failed to load media info for $itemId", reset = ::clear) {
            // null 也是有效结果（合集/剧集没有媒体源），页面据此显示"没有媒体信息"。
            _state.value = MediaInfoEditorState(info = repository.getMediaInfo(itemId))
        }
    }

    fun retry() {
        itemId?.let(::load)
    }

    fun cancel() {
        loadJob?.cancel()
        loadJob = null
        clear()
    }

    /** 刷新元数据可能改了文件信息，让缓存作废，下次打开面板重新读。 */
    fun invalidate() {
        itemId?.let(repository::invalidate)
    }

    private fun clear() {
        _state.value = MediaInfoEditorState()
    }
}
