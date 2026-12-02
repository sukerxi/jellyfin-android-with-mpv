package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jellyfin.mobile.data.item.ActionTarget

/**
 * 详情页「更多」。
 *
 * 分两种容器，各按各的交互语义来：
 * - 动作列表是一次**选择**，用底部面板：十个短选项弹出来最顺手，点错了收掉也毫无损失；
 * - 元数据/图片/字幕/媒体信息是一次**任务**，用整页：表单里有十几个输入框，底部面板的
 *   下拉收起手势会和"滚到顶继续往下拉"打架，半屏没保存的修改会被一起收走。整页没有下拉
 *   手势，只能显式返回，元数据还会先确认要不要放弃修改。
 *
 * 状态在这里自己订阅，不由详情页传进来：菜单里每敲一个字、每转一次圈都只需重组面板，
 * 整页（大图、简介、分集列表）不该跟着一起重组。
 */
@Composable
fun ItemActionsSheet(viewModel: ItemActionsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val target = state.target ?: return
    val panel = state.panel ?: return

    if (panel == ItemActionPanel.ACTIONS) {
        ActionMenuSheet(state = state, target = target, viewModel = viewModel)
        return
    }

    EditorPage {
        when (panel) {
            ItemActionPanel.METADATA -> MetadataEditorPanel(
                editor = viewModel.metadata,
                itemName = target.name,
                onBack = viewModel::backToActions,
            )

            ItemActionPanel.IMAGES -> ImageEditorPanel(
                editor = viewModel.images,
                itemId = target.id,
                itemName = target.name,
                onBack = viewModel::backToActions,
            )

            ItemActionPanel.SUBTITLES -> SubtitleEditorPanel(
                editor = viewModel.subtitles,
                canDeleteTracks = state.permissions.canManageSubtitles,
                itemName = target.name,
                onBack = viewModel::backToActions,
            )

            ItemActionPanel.MEDIA_INFO -> MediaInfoPanel(
                editor = viewModel.mediaInfo,
                itemName = target.name,
                onBack = viewModel::backToActions,
            )

            // 已经在上面的分支里处理过，这里只是让 when 穷尽。
            ItemActionPanel.ACTIONS -> Unit
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionMenuSheet(
    state: ItemActionsUiState,
    target: ActionTarget,
    viewModel: ItemActionsViewModel,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = viewModel::dismiss, sheetState = sheetState) {
        // 系统返回键：对话框开着就先关对话框，否则收起菜单。菜单没有可丢的编辑内容，
        // 直接收掉不会造成损失。
        BackHandler {
            if (state.dialog != null) viewModel.cancelDialog() else viewModel.dismiss()
        }
        CompositionLocalProvider(LocalSheetMaxHeight provides sheetMaxHeight()) {
            ItemActionsMenu(
                target = target,
                permissions = state.permissions,
                onAction = { action -> viewModel.perform(action) },
            )
        }
    }
}

/**
 * 进整页编辑时的过渡：轻微上浮 + 淡入。
 *
 * 菜单是另一个窗口，收起的瞬间没有可复用的退出动画；整页直接硬切会闪一下。给个 200ms
 * 的短过渡，视觉上就是"从菜单升上来"。
 */
@Composable
private fun EditorPage(content: @Composable () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(durationMillis = 180)) +
            slideInVertically(tween(durationMillis = 220)) { fullHeight -> fullHeight / 16 },
    ) {
        content()
    }
}

/** 菜单项 → 具体回调。放在 UI 层：ViewModel 不该知道"哪种图标该开哪个面板"。 */
private fun ItemActionsViewModel.perform(action: ItemAction) {
    when (action) {
        ItemAction.AddToCollection -> openDialog(ItemActionDialog.ADD_TO_COLLECTION)
        ItemAction.AddToPlaylist -> openDialog(ItemActionDialog.ADD_TO_PLAYLIST)
        ItemAction.Download -> download()
        ItemAction.CopyStreamUrl -> copyStreamUrl()
        ItemAction.Delete -> openDialog(ItemActionDialog.DELETE)
        ItemAction.EditMetadata -> openPanel(ItemActionPanel.METADATA)
        ItemAction.EditImages -> openPanel(ItemActionPanel.IMAGES)
        ItemAction.EditSubtitles -> openPanel(ItemActionPanel.SUBTITLES)
        ItemAction.MediaInfo -> openPanel(ItemActionPanel.MEDIA_INFO)
        ItemAction.RefreshMetadata -> openDialog(ItemActionDialog.REFRESH)
    }
}
