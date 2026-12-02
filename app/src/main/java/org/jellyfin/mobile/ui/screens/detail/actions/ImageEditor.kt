package org.jellyfin.mobile.ui.screens.detail.actions

import android.net.Uri
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.content.ContentUriReader
import org.jellyfin.mobile.data.item.ItemImageRepository
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

/**
 * 图片面板。
 *
 * 图片是"传一张立刻生效"的：没有草稿、没有保存按钮，所以每次成功之后都要重新拉一次
 * 图片列表，否则缩略图还停在旧图上，用户会以为没传上去。
 */
internal class ImageEditor(
    private val repository: ItemImageRepository,
    private val session: ItemActionSession,
    private val reader: ContentUriReader,
) {
    private val _state = MutableStateFlow(ImageEditorState())
    val state: StateFlow<ImageEditorState> = _state.asStateFlow()

    private var itemId: UUID? = null
    private var loadJob: Job? = null

    fun load(itemId: UUID) {
        this.itemId = itemId
        loadJob?.cancel()
        _state.value = ImageEditorState(loading = true)
        loadJob = session.load("Failed to load images for $itemId", reset = ::clear) {
            val images = repository.getImages(itemId)
            _state.value = ImageEditorState(images = images)
        }
    }

    fun retry() {
        itemId?.let(::load)
    }

    fun upload(type: ImageType, uri: Uri) {
        val id = itemId ?: return
        if (_state.value.busy) return
        session.run(onBusy = { busy -> _state.value = _state.value.copy(busy = busy, pendingType = type.takeIf { busy }) }) {
            val name = reader.displayName(uri)
            val bytes = reader.readBytes(uri) ?: error("Cannot read the selected image")
            val mime = reader.imageMimeType(uri, name)
            repository.uploadImage(id, type, bytes, mime)
            session.changed()
            session.message(R.string.item_action_image_saved)
            refresh(id)
        }
    }

    fun remove(type: ImageType, index: Int) {
        val id = itemId ?: return
        if (_state.value.busy) return
        session.run(onBusy = { busy -> _state.value = _state.value.copy(busy = busy, pendingType = type.takeIf { busy }) }) {
            repository.deleteImage(id, type, index)
            session.changed()
            session.message(R.string.item_action_image_deleted)
            refresh(id)
        }
    }

    fun cancel() {
        loadJob?.cancel()
        loadJob = null
        clear()
    }

    /** 写操作之后只换列表，不切回加载态：否则四行缩略图会一起闪一下。 */
    private suspend fun refresh(itemId: UUID) {
        _state.value = _state.value.copy(images = repository.getImages(itemId))
    }

    private fun clear() {
        _state.value = ImageEditorState()
    }
}
