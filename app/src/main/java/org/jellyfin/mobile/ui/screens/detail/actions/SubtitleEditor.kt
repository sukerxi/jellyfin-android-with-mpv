package org.jellyfin.mobile.ui.screens.detail.actions

import android.net.Uri
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.content.ContentUriReader
import org.jellyfin.mobile.data.item.ItemMediaRepository
import org.jellyfin.mobile.data.item.RemoteSubtitleOption
import java.util.Locale
import java.util.UUID

/**
 * 字幕面板：现有字幕轨、本地上传、在线搜索。
 *
 * 上传格式按扩展名判断，而不是猜 MIME：服务端的 UploadSubtitleDto 要的就是 srt/ass
 * 这种格式串，provider 给的 application/x-subrip 反而对不上。
 */
internal class SubtitleEditor(
    private val repository: ItemMediaRepository,
    private val session: ItemActionSession,
    private val reader: ContentUriReader,
) {
    private val _state = MutableStateFlow(SubtitleEditorState())
    val state: StateFlow<SubtitleEditorState> = _state.asStateFlow()

    private var itemId: UUID? = null
    private var loadJob: Job? = null

    fun load(itemId: UUID) {
        this.itemId = itemId
        loadJob?.cancel()
        _state.value = SubtitleEditorState(loading = true)
        loadJob = session.load("Failed to load subtitles for $itemId", reset = ::clear) {
            val tracks = repository.getSubtitles(itemId)
            _state.value = SubtitleEditorState(tracks = tracks)
        }
    }

    fun retry() {
        itemId?.let(::load)
    }

    /** 面板要在文件选好后显示文件名，这里替它读一次（provider 查询走 IO）。 */
    suspend fun fileName(uri: Uri): String = reader.displayName(uri)

    /**
     * 上传一个本地字幕。[onSuccess] 让面板清掉已选文件——失败时保留，
     * 用户不用再选一遍同一个文件。
     */
    fun upload(uri: Uri, language: String, onSuccess: () -> Unit) {
        val id = itemId ?: return
        if (_state.value.busy) return
        session.run(onBusy = { busy -> _state.value = _state.value.copy(busy = busy) }) {
            val name = reader.displayName(uri)
            val format = reader.extension(name)
            if (format !in SubtitleFormats) {
                session.message(R.string.item_action_subtitle_unsupported)
                return@run
            }
            val bytes = reader.readBytes(uri) ?: error("Cannot read the selected subtitle")
            repository.uploadSubtitle(id, bytes, format, language)
            session.changed()
            session.message(R.string.item_action_subtitle_uploaded)
            refreshTracks(id)
            onSuccess()
        }
    }

    fun remove(index: Int) {
        val id = itemId ?: return
        if (_state.value.busy) return
        session.run(onBusy = { busy -> _state.value = _state.value.copy(busy = busy) }) {
            repository.deleteSubtitle(id, index)
            session.changed()
            session.message(R.string.item_action_subtitle_deleted)
            refreshTracks(id)
        }
    }

    fun search(language: String) {
        val id = itemId ?: return
        val code = language.trim().lowercase(Locale.ROOT)
        if (code.isEmpty() || _state.value.searching) return
        _state.value = _state.value.copy(searching = true, remoteResults = emptyList(), remoteSearched = false)
        session.load("Failed to search remote subtitles", reset = { _state.value = _state.value.copy(searching = false) }) {
            val results = repository.searchRemoteSubtitles(id, code)
            _state.value = _state.value.copy(searching = false, remoteResults = results, remoteSearched = true)
        }
    }

    fun download(option: RemoteSubtitleOption) {
        val id = itemId ?: return
        if (_state.value.busy) return
        session.run(onBusy = { busy -> _state.value = _state.value.copy(busy = busy) }) {
            repository.downloadRemoteSubtitle(id, option.id)
            session.changed()
            session.message(R.string.item_action_subtitle_uploaded)
            refreshTracks(id)
        }
    }

    fun cancel() {
        loadJob?.cancel()
        loadJob = null
        clear()
    }

    /** 增删字幕之后只换列表：整块切回加载态会让"搜索在线字幕"那半屏也一起闪。 */
    private suspend fun refreshTracks(itemId: UUID) {
        _state.value = _state.value.copy(tracks = repository.getSubtitles(itemId))
    }

    private fun clear() {
        _state.value = SubtitleEditorState()
    }

    private companion object {
        val SubtitleFormats = setOf("srt", "ass", "ssa", "vtt", "sub")
    }
}
