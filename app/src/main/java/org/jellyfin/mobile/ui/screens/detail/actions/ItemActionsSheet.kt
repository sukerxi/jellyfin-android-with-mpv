package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 详情页「更多」菜单。
 *
 * 用底部面板而不是下拉菜单：老版那一屏有十项，下拉菜单在手机上会顶到屏幕外，
 * 而且长按单集也要能打开同一套动作。面板内部再切到元数据/图片/字幕/媒体信息，
 * 切面板不重建窗口，避免"面板上再叠一层弹窗"的层级问题。
 *
 * 状态在这里自己订阅，不由详情页传进来：菜单里每敲一个字、每转一次圈都只需重组面板，
 * 整页（大图、简介、分集列表）不该跟着一起重组。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemActionsSheet(viewModel: ItemActionsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val panel = state.panel
    val target = state.target
    if (panel == null || target == null) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = viewModel::dismiss, sheetState = sheetState) {
        // 系统返回键：对话框开着就先关对话框，子面板里先回到动作列表，最后才关菜单。
        // 直接关掉整个菜单会让"点错了面板"变成"要从头再点一次"。
        BackHandler {
            if (state.dialog != null) viewModel.cancelDialog() else viewModel.backToActions()
        }

        CompositionLocalProvider(LocalSheetMaxHeight provides sheetMaxHeight()) {
            Crossfade(
                targetState = panel,
                animationSpec = tween(durationMillis = 160),
                label = "itemActionPanel",
            ) { current ->
                when (current) {
                    ItemActionPanel.ACTIONS -> ItemActionsMenu(
                        target = target,
                        permissions = state.permissions,
                        onAction = { action -> viewModel.perform(action) },
                    )

                    ItemActionPanel.METADATA -> MetadataEditorPanel(
                        editor = viewModel.metadata,
                        onBack = viewModel::backToActions,
                    )

                    ItemActionPanel.IMAGES -> ImageEditorPanel(
                        editor = viewModel.images,
                        itemId = target.id,
                        onBack = viewModel::backToActions,
                    )

                    ItemActionPanel.SUBTITLES -> SubtitleEditorPanel(
                        editor = viewModel.subtitles,
                        canDeleteTracks = state.permissions.canManageSubtitles,
                        onBack = viewModel::backToActions,
                    )

                    ItemActionPanel.MEDIA_INFO -> MediaInfoPanel(
                        editor = viewModel.mediaInfo,
                        onBack = viewModel::backToActions,
                    )
                }
            }
        }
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
