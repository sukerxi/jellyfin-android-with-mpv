package org.jellyfin.mobile.ui.screens.detail

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ActionPermissions
import org.jellyfin.mobile.data.item.ActionTarget
import org.jellyfin.mobile.data.item.ItemActionsRepository
import org.jellyfin.mobile.data.item.ItemImage
import org.jellyfin.mobile.data.item.ItemMediaInfo
import org.jellyfin.mobile.data.item.MetadataDraft
import org.jellyfin.mobile.data.item.MetadataRefresh
import org.jellyfin.mobile.data.item.NamedOption
import org.jellyfin.mobile.data.item.RemoteSubtitleOption
import org.jellyfin.mobile.data.item.SubtitleTrack
import org.jellyfin.mobile.events.ActivityEvent
import org.jellyfin.mobile.events.ActivityEventHandler
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ImageType
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.component.inject
import timber.log.Timber
import java.util.Locale
import java.util.UUID

/** 「更多」菜单里的长内容面板。都放在同一个 [androidx.compose.material3.ModalBottomSheet] 里。 */
enum class ItemActionPanel {
    ACTIONS,
    METADATA,
    IMAGES,
    SUBTITLES,
    MEDIA_INFO,
}

/** 需要确认或选择的小对话框。 */
enum class ItemActionDialog {
    ADD_TO_COLLECTION,
    ADD_TO_PLAYLIST,
    DELETE,
    REFRESH,
}

data class ItemActionsUiState(
    val target: ActionTarget? = null,
    val panel: ItemActionPanel? = null,
    val dialog: ItemActionDialog? = null,
    val permissions: ActionPermissions = ActionPermissions(),
    val permissionsLoaded: Boolean = false,
    val busy: Boolean = false,
    val options: List<NamedOption> = emptyList(),
    val optionsLoading: Boolean = false,
    val mediaInfo: ItemMediaInfo? = null,
    val mediaInfoLoading: Boolean = false,
    val images: List<ItemImage> = emptyList(),
    val imagesLoading: Boolean = false,
    val subtitleTracks: List<SubtitleTrack> = emptyList(),
    val remoteSubtitles: List<RemoteSubtitleOption> = emptyList(),
    val subtitlesLoading: Boolean = false,
    val searchingSubtitles: Boolean = false,
    /** 搜过一次之后才显示「没有找到字幕」：没搜过时那行字是误导。 */
    val remoteSearched: Boolean = false,
    val metadata: MetadataDraft? = null,
    val metadataLoading: Boolean = false,
)

/** 一次性结果。文案留在页面里，ViewModel 只给资源 id 与占位参数。 */
sealed interface ItemActionEvent {
    data class Message(val textRes: Int, val arg: String? = null) : ItemActionEvent

    /** 串流地址已生成，由页面写进剪贴板。 */
    data class Copied(val url: String) : ItemActionEvent

    /** 条目已被删除，页面需要退出详情。 */
    data class Deleted(val name: String) : ItemActionEvent

    /** 条目的元数据/图片/字幕变了，页面要重新拉一次详情。 */
    data object Changed : ItemActionEvent
}

/**
 * 详情页「更多」菜单的状态与动作。
 *
 * 和 [ItemDetailViewModel] 分开：那边是「读详情」，这边是「对条目做写操作 + 管理面板」，
 * 状态生命周期也不同（菜单关掉就该清空图片/字幕草稿），放一起会让详情 VM 背一堆
 * 只服务于一个弹层的字段。
 *
 * 权限在页面加载时就取（[prepare]），而不是等用户点开菜单才请求：菜单项按权限增减，
 * 等到展开才变会让一屏菜单跳一下。
 */
class ItemActionsViewModel : ViewModel(), KoinComponent {
    private val repository: ItemActionsRepository by inject()
    private val activityEventHandler: ActivityEventHandler by inject()
    private val context: Context = get()

    private val _state = MutableStateFlow(ItemActionsUiState())
    val state: StateFlow<ItemActionsUiState> = _state.asStateFlow()

    private val _events = Channel<ItemActionEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** 元数据编辑器提交时要在原 DTO 上改，不能只发改动字段（见仓库注释）。 */
    private var editingDto: BaseItemDto? = null

    private fun update(transform: (ItemActionsUiState) -> ItemActionsUiState) {
        _state.value = transform(_state.value)
    }

    fun prepare() {
        if (_state.value.permissionsLoaded) return
        viewModelScope.launch {
            try {
                val permissions = repository.loadPermissions()
                update { it.copy(permissions = permissions, permissionsLoaded = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 权限取不到时保持保守默认值：普通动作仍可用，管理动作不显示。
                Timber.w(e, "Failed to load item action permissions")
                update { it.copy(permissionsLoaded = true) }
            }
        }
    }

    fun showActions(target: ActionTarget) {
        prepare()
        update {
            it.copy(
                target = target,
                panel = ItemActionPanel.ACTIONS,
                dialog = null,
                options = emptyList(),
                images = emptyList(),
                subtitleTracks = emptyList(),
                remoteSubtitles = emptyList(),
                metadata = null,
                mediaInfo = null,
            )
        }
    }

    fun dismiss() {
        update {
            it.copy(
                target = null,
                panel = null,
                dialog = null,
                busy = false,
                options = emptyList(),
                optionsLoading = false,
                mediaInfo = null,
                mediaInfoLoading = false,
                images = emptyList(),
                imagesLoading = false,
                subtitleTracks = emptyList(),
                remoteSubtitles = emptyList(),
                subtitlesLoading = false,
                searchingSubtitles = false,
                remoteSearched = false,
                metadata = null,
                metadataLoading = false,
            )
        }
        editingDto = null
    }

    fun backToActions() {
        update { it.copy(panel = ItemActionPanel.ACTIONS, dialog = null) }
    }

    fun openPanel(panel: ItemActionPanel) {
        update { it.copy(panel = panel, dialog = null) }
        when (panel) {
            ItemActionPanel.METADATA -> loadMetadataDraft()
            ItemActionPanel.IMAGES -> loadImages()
            ItemActionPanel.SUBTITLES -> loadSubtitles()
            ItemActionPanel.MEDIA_INFO -> loadMediaInfo()
            ItemActionPanel.ACTIONS -> Unit
        }
    }

    fun openDialog(dialog: ItemActionDialog) {
        update { it.copy(panel = null, dialog = dialog) }
        when (dialog) {
            ItemActionDialog.ADD_TO_COLLECTION -> loadOptions(collection = true)
            ItemActionDialog.ADD_TO_PLAYLIST -> loadOptions(collection = false)
            ItemActionDialog.DELETE,
            ItemActionDialog.REFRESH,
            -> Unit
        }
    }

    // ------------------------------------------------------------ 集合 / 列表

    private fun loadOptions(collection: Boolean) {
        update { it.copy(options = emptyList(), optionsLoading = true) }
        viewModelScope.launch {
            try {
                val options = if (collection) repository.getCollections() else repository.getPlaylists()
                update { it.copy(options = options, optionsLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load collection/playlist options")
                update { it.copy(optionsLoading = false) }
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            }
        }
    }

    fun addToCollection(collection: NamedOption) {
        val target = _state.value.target ?: return
        runAction {
            repository.addToCollection(collection.id, target.id)
            _events.send(
                ItemActionEvent.Message(R.string.item_action_added_to_collection, collection.name),
            )
            dismiss()
        }
    }

    fun createCollection(name: String) {
        val target = _state.value.target ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        runAction {
            repository.createCollection(trimmed, target.id)
            _events.send(ItemActionEvent.Message(R.string.item_action_created_collection, trimmed))
            dismiss()
        }
    }

    fun addToPlaylist(playlist: NamedOption) {
        val target = _state.value.target ?: return
        runAction {
            repository.addToPlaylist(playlist.id, target.id)
            _events.send(
                ItemActionEvent.Message(R.string.item_action_added_to_playlist, playlist.name),
            )
            dismiss()
        }
    }

    fun createPlaylist(name: String) {
        val target = _state.value.target ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        runAction {
            repository.createPlaylist(trimmed, target.id)
            _events.send(ItemActionEvent.Message(R.string.item_action_created_playlist, trimmed))
            dismiss()
        }
    }

    // ---------------------------------------------------------------- 普通动作

    fun download() {
        val target = _state.value.target ?: return
        activityEventHandler.emit(ActivityEvent.DownloadItems(listOf(target.id)))
        viewModelScope.launch {
            _events.send(ItemActionEvent.Message(R.string.item_action_download_queued))
        }
        dismiss()
    }

    fun copyStreamUrl() {
        val target = _state.value.target ?: return
        val url = repository.streamUrl(target.id)
        viewModelScope.launch { _events.send(ItemActionEvent.Copied(url)) }
        dismiss()
    }

    fun deleteItem() {
        val target = _state.value.target ?: return
        runAction {
            repository.deleteItem(target.id)
            _events.send(ItemActionEvent.Deleted(target.name))
            dismiss()
        }
    }

    fun refresh(mode: MetadataRefresh) {
        val target = _state.value.target ?: return
        runAction {
            repository.refreshMetadata(target.id, mode)
            _events.send(ItemActionEvent.Message(R.string.item_action_refresh_queued))
            dismiss()
        }
    }

    // ---------------------------------------------------------------- 元数据

    private fun loadMetadataDraft() {
        val target = _state.value.target ?: return
        update { it.copy(metadata = null, metadataLoading = true) }
        viewModelScope.launch {
            try {
                val dto = repository.getMetadata(target.id)
                editingDto = dto
                update { it.copy(metadata = dto.toDraft(), metadataLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load metadata for ${target.id}")
                update { it.copy(metadataLoading = false) }
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            }
        }
    }

    fun saveMetadata(draft: MetadataDraft) {
        val target = _state.value.target ?: return
        val dto = editingDto ?: return
        val updated = draft.applyTo(dto)
        runAction {
            repository.updateMetadata(target.id, updated)
            _events.send(ItemActionEvent.Changed)
            _events.send(ItemActionEvent.Message(R.string.item_action_saved))
            dismiss()
        }
    }

    // ---------------------------------------------------------------- 图片

    private fun loadImages() {
        val target = _state.value.target ?: return
        update { it.copy(images = emptyList(), imagesLoading = true) }
        viewModelScope.launch {
            try {
                val images = repository.getImages(target.id)
                update { it.copy(images = images, imagesLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load images for ${target.id}")
                update { it.copy(imagesLoading = false) }
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            }
        }
    }

    fun uploadImage(type: ImageType, uri: Uri) {
        val target = _state.value.target ?: return
        runAction {
            val bytes = readBytes(uri) ?: error("Cannot read selected image")
            val mime = withContext(Dispatchers.IO) {
                context.contentResolver.getType(uri) ?: mimeFromName(displayName(uri), "image/jpeg")
            }
            repository.uploadImage(target.id, type, bytes, mime)
            _events.send(ItemActionEvent.Changed)
            _events.send(ItemActionEvent.Message(R.string.item_action_image_saved))
            loadImages()
        }
    }

    fun deleteImage(type: ImageType, index: Int) {
        val target = _state.value.target ?: return
        runAction {
            repository.deleteImage(target.id, type, index)
            _events.send(ItemActionEvent.Changed)
            _events.send(ItemActionEvent.Message(R.string.item_action_image_deleted))
            loadImages()
        }
    }

    // ---------------------------------------------------------------- 字幕

    private fun loadSubtitles() {
        val target = _state.value.target ?: return
        update {
            it.copy(
                subtitleTracks = emptyList(),
                remoteSubtitles = emptyList(),
                remoteSearched = false,
                subtitlesLoading = true,
            )
        }
        viewModelScope.launch {
            try {
                val tracks = repository.getSubtitles(target.id)
                update { it.copy(subtitleTracks = tracks, subtitlesLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load subtitles for ${target.id}")
                update { it.copy(subtitlesLoading = false) }
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            }
        }
    }

    fun uploadSubtitle(uri: Uri, language: String) {
        val target = _state.value.target ?: return
        runAction {
            val name = displayName(uri)
            val format = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (format !in SubtitleFormats) {
                _events.send(ItemActionEvent.Message(R.string.item_action_subtitle_unsupported))
                return@runAction
            }
            val bytes = readBytes(uri) ?: error("Cannot read selected subtitle")
            repository.uploadSubtitle(target.id, bytes, format, language)
            _events.send(ItemActionEvent.Changed)
            _events.send(ItemActionEvent.Message(R.string.item_action_subtitle_uploaded))
            loadSubtitles()
        }
    }

    fun deleteSubtitle(index: Int) {
        val target = _state.value.target ?: return
        runAction {
            repository.deleteSubtitle(target.id, index)
            _events.send(ItemActionEvent.Changed)
            _events.send(ItemActionEvent.Message(R.string.item_action_subtitle_deleted))
            loadSubtitles()
        }
    }

    fun searchRemoteSubtitles(language: String) {
        val target = _state.value.target ?: return
        val code = language.trim().lowercase(Locale.ROOT)
        if (code.isEmpty()) return
        update { it.copy(searchingSubtitles = true, remoteSubtitles = emptyList(), remoteSearched = false) }
        viewModelScope.launch {
            try {
                val results = repository.searchRemoteSubtitles(target.id, code)
                update { it.copy(searchingSubtitles = false, remoteSubtitles = results, remoteSearched = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to search remote subtitles")
                update { it.copy(searchingSubtitles = false, remoteSearched = true) }
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            }
        }
    }

    fun downloadRemoteSubtitle(option: RemoteSubtitleOption) {
        val target = _state.value.target ?: return
        runAction {
            repository.downloadRemoteSubtitle(target.id, option.id)
            _events.send(ItemActionEvent.Changed)
            _events.send(ItemActionEvent.Message(R.string.item_action_subtitle_uploaded))
            loadSubtitles()
        }
    }

    // -------------------------------------------------------------- 媒体信息

    private fun loadMediaInfo() {
        val target = _state.value.target ?: return
        update { it.copy(mediaInfo = null, mediaInfoLoading = true) }
        viewModelScope.launch {
            try {
                val info = repository.getMediaInfo(target.id)
                update { it.copy(mediaInfo = info, mediaInfoLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load media info for ${target.id}")
                update { it.copy(mediaInfoLoading = false) }
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            }
        }
    }

    // ---------------------------------------------------------------- 辅助

    /** 统一处理 busy 与失败提示：每个动作都要的样板不该抄十遍。 */
    private fun runAction(block: suspend () -> Unit) {
        if (_state.value.busy) return
        update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Item action failed")
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            } finally {
                update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun readBytes(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    }

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull().orEmpty()

    private fun mimeFromName(name: String, fallback: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> fallback
    }

    private companion object {
        val SubtitleFormats = setOf("srt", "ass", "ssa", "vtt", "sub")
    }
}

/** 详情页 DTO → 表单草稿。空值统一成空串，输入框才有正常的光标位置。 */
internal fun BaseItemDto.toDraft(): MetadataDraft = MetadataDraft(
    name = name.orEmpty(),
    originalTitle = originalTitle.orEmpty(),
    overview = overview.orEmpty(),
    productionYear = productionYear?.toString().orEmpty(),
    officialRating = officialRating.orEmpty(),
    communityRating = communityRating?.let { formatRating(it) }.orEmpty(),
    genres = genres.orEmpty().joinToString(", "),
)

/** 表单草稿 → 只改这几个字段，其余原样带回给服务端。 */
internal fun MetadataDraft.applyTo(dto: BaseItemDto): BaseItemDto = dto.copy(
    name = name.trim().ifEmpty { dto.name },
    originalTitle = originalTitle.trim().ifBlank { null },
    overview = overview.trim().ifBlank { null },
    productionYear = productionYear.trim().toIntOrNull(),
    officialRating = officialRating.trim().ifBlank { null },
    communityRating = communityRating.trim().toFloatOrNull(),
    genres = genres.split(',', '，')
        .map { it.trim() }
        .filter { it.isNotEmpty() },
)

private fun formatRating(value: Float): String = "%.1f".format(Locale.US, value)
