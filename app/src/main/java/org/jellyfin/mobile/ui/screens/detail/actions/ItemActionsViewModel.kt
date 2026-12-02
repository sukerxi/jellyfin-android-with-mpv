package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.content.ContentUriReader
import org.jellyfin.mobile.data.item.ActionPermissions
import org.jellyfin.mobile.data.item.ActionTarget
import org.jellyfin.mobile.data.item.ItemActionsRepository
import org.jellyfin.mobile.data.item.ItemImageRepository
import org.jellyfin.mobile.data.item.ItemMediaRepository
import org.jellyfin.mobile.data.item.ItemMetadataRepository
import org.jellyfin.mobile.data.item.MetadataRefresh
import org.jellyfin.mobile.data.item.NamedOption
import org.jellyfin.mobile.events.ActivityEvent
import org.jellyfin.mobile.events.ActivityEventHandler
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.component.inject
import timber.log.Timber

/**
 * 详情页「更多」菜单的外壳。
 *
 * 这里只做三件事：谁被选中（[ItemActionsUiState.target]）、当前显示哪一层、以及**不依赖
 * 条目内容**的动作（集合/播放列表/删除/刷新/复制地址）。元数据、图片、字幕、媒体信息
 * 各自有独立的编辑器，状态和请求都不经过这里 —— 否则打开字幕面板会让元数据表单跟着
 * 重组，一个 500 行的 ViewModel 也会变成谁都不敢改的地方。
 *
 * 权限在页面加载时就取（[prepare]），而不是等用户点开菜单才请求：菜单项按权限增减，
 * 等到展开才变会让一屏菜单跳一下。
 */
class ItemActionsViewModel : ViewModel(), KoinComponent {
    private val actionsRepository: ItemActionsRepository by inject()
    private val activityEventHandler: ActivityEventHandler by inject()

    private val _state = MutableStateFlow(ItemActionsUiState())
    val state: StateFlow<ItemActionsUiState> = _state.asStateFlow()

    private val _events = Channel<ItemActionEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val session = ItemActionSession(viewModelScope, _events)

    internal val metadata = MetadataEditor(
        repository = get<ItemMetadataRepository>(),
        session = session,
        onSaved = ::dismiss,
    )
    internal val images = ImageEditor(
        repository = get<ItemImageRepository>(),
        session = session,
        reader = get<ContentUriReader>(),
    )
    internal val subtitles = SubtitleEditor(
        repository = get<ItemMediaRepository>(),
        session = session,
        reader = get<ContentUriReader>(),
    )
    internal val mediaInfo = MediaInfoEditor(
        repository = get<ItemMediaRepository>(),
        session = session,
    )

    private var permissionsJob: Job? = null

    fun prepare() {
        if (_state.value.permissionsLoaded || permissionsJob?.isActive == true) return
        permissionsJob = viewModelScope.launch {
            val permissions = try {
                actionsRepository.loadPermissions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 权限取不到时保持保守默认值：普通动作仍可用，管理动作不显示。
                Timber.w(e, "Failed to load item action permissions")
                ActionPermissions()
            }
            _state.value = _state.value.copy(permissions = permissions, permissionsLoaded = true)
        }
    }

    fun showActions(target: ActionTarget) {
        prepare()
        resetEditors()
        _state.value = _state.value.copy(
            target = target,
            panel = ItemActionPanel.ACTIONS,
            dialog = null,
            options = emptyList(),
            optionsLoading = false,
        )
    }

    fun dismiss() {
        resetEditors()
        val current = _state.value
        _state.value = ItemActionsUiState(
            permissions = current.permissions,
            permissionsLoaded = current.permissionsLoaded,
        )
    }

    fun backToActions() {
        if (_state.value.panel == ItemActionPanel.ACTIONS) {
            dismiss()
            return
        }
        resetEditors()
        _state.value = _state.value.copy(panel = ItemActionPanel.ACTIONS, dialog = null)
    }

    /**
     * 关掉对话框、留在动作列表。
     *
     * 不复用 [dismiss]：取消删除之后用户多半想换个动作，退回详情页要重新点一次 ⋮。
     * busy 期间不许关——请求还在飞，关掉对话框就看不到失败了。
     */
    fun cancelDialog() {
        if (_state.value.busy) return
        _state.value = _state.value.copy(
            panel = _state.value.panel ?: ItemActionPanel.ACTIONS,
            dialog = null,
            options = emptyList(),
            optionsLoading = false,
        )
    }

    fun openPanel(panel: ItemActionPanel) {
        val target = _state.value.target ?: return
        if (panel == _state.value.panel) return
        _state.value = _state.value.copy(panel = panel, dialog = null)
        when (panel) {
            ItemActionPanel.METADATA -> metadata.load(target.id)
            ItemActionPanel.IMAGES -> images.load(target.id)
            ItemActionPanel.SUBTITLES -> subtitles.load(target.id)
            ItemActionPanel.MEDIA_INFO -> mediaInfo.load(target.id)
            ItemActionPanel.ACTIONS -> Unit
        }
    }

    /**
     * 打开确认/选择对话框。
     *
     * 面板保持原样（不置空）：对话框是叠在菜单上面的一层，关掉它应该回到刚才那个菜单，
     * 而不是把整个菜单一起收掉、让用户回到详情页重新点一次 ⋮。
     */
    fun openDialog(dialog: ItemActionDialog) {
        _state.value = _state.value.copy(dialog = dialog, options = emptyList())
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
        _state.value = _state.value.copy(options = emptyList(), optionsLoading = true)
        viewModelScope.launch {
            try {
                val options = if (collection) actionsRepository.getCollections() else actionsRepository.getPlaylists()
                _state.value = _state.value.copy(options = options, optionsLoading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load collection/playlist options")
                _state.value = _state.value.copy(optionsLoading = false)
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            }
        }
    }

    fun addToCollection(collection: NamedOption) {
        val target = _state.value.target ?: return
        runAction {
            actionsRepository.addToCollection(collection.id, target.id)
            _events.send(ItemActionEvent.Message(R.string.item_action_added_to_collection, collection.name))
            dismiss()
        }
    }

    fun createCollection(name: String) {
        val target = _state.value.target ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        runAction {
            actionsRepository.createCollection(trimmed, target.id)
            _events.send(ItemActionEvent.Message(R.string.item_action_created_collection, trimmed))
            dismiss()
        }
    }

    fun addToPlaylist(playlist: NamedOption) {
        val target = _state.value.target ?: return
        runAction {
            actionsRepository.addToPlaylist(playlist.id, target.id)
            _events.send(ItemActionEvent.Message(R.string.item_action_added_to_playlist, playlist.name))
            dismiss()
        }
    }

    fun createPlaylist(name: String) {
        val target = _state.value.target ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        runAction {
            actionsRepository.createPlaylist(trimmed, target.id)
            _events.send(ItemActionEvent.Message(R.string.item_action_created_playlist, trimmed))
            dismiss()
        }
    }

    // ---------------------------------------------------------------- 普通动作

    fun download() {
        val target = _state.value.target ?: return
        activityEventHandler.emit(ActivityEvent.DownloadItems(listOf(target.id)))
        viewModelScope.launch { _events.send(ItemActionEvent.Message(R.string.item_action_download_queued)) }
        dismiss()
    }

    fun copyStreamUrl() {
        val target = _state.value.target ?: return
        val url = actionsRepository.streamUrl(target.id)
        viewModelScope.launch { _events.send(ItemActionEvent.Copied(url)) }
        dismiss()
    }

    fun deleteItem() {
        val target = _state.value.target ?: return
        runAction {
            actionsRepository.deleteItem(target.id)
            _events.send(ItemActionEvent.Deleted(target.name))
            dismiss()
        }
    }

    fun refresh(mode: MetadataRefresh) {
        val target = _state.value.target ?: return
        runAction {
            actionsRepository.refreshMetadata(target.id, mode)
            // 刷新可能改写了文件信息，媒体信息面板里的缓存不能再用。
            mediaInfo.invalidate()
            _events.send(ItemActionEvent.Message(R.string.item_action_refresh_queued))
            dismiss()
        }
    }

    // ---------------------------------------------------------------- 内部

    private fun resetEditors() {
        metadata.cancel()
        images.cancel()
        subtitles.cancel()
        mediaInfo.cancel()
    }

    /** 菜单级动作统一 busy：对话框上的按钮要一起禁用，避免连点两次删除。 */
    private fun runAction(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true)
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Item action failed")
                _events.send(ItemActionEvent.Message(R.string.item_action_failed))
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }
}
