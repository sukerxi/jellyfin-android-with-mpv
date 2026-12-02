package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ActionPermissions
import org.jellyfin.mobile.data.item.ActionTarget
import org.jellyfin.sdk.model.api.BaseItemKind

/**
 * 菜单上的一项。
 *
 * 做成数据而不是直接写一堆 if 的世界：哪些项该出现、出现在哪一组，是可以脱离
 * Compose 单独推导的（[buildItemActions]），UI 只负责把每一项画成一行。
 */
internal sealed interface ItemAction {
    data object AddToCollection : ItemAction
    data object AddToPlaylist : ItemAction
    data object Download : ItemAction
    data object CopyStreamUrl : ItemAction
    data object Delete : ItemAction
    data object EditMetadata : ItemAction
    data object EditImages : ItemAction
    data object EditSubtitles : ItemAction
    data object MediaInfo : ItemAction
    data object RefreshMetadata : ItemAction
}

/**
 * 两段式菜单：上半是"对这个条目做点什么"，下半是"管理它"。
 *
 * 老版就是一屏十项平铺，管理类动作和"播放/下载"混在一起，误点删除的概率不低。
 */
internal data class ItemActionGroups(
    val primary: List<ItemAction>,
    val management: List<ItemAction>,
) {
    val isEmpty: Boolean get() = primary.isEmpty() && management.isEmpty()
}

/** 能播放出流的类型：下载、复制串流地址、加进播放列表都只对它们有意义。 */
private val PlayableTypes = setOf(
    BaseItemKind.MOVIE,
    BaseItemKind.EPISODE,
    BaseItemKind.VIDEO,
    BaseItemKind.MUSIC_VIDEO,
    BaseItemKind.TRAILER,
    BaseItemKind.AUDIO,
)

/** 有视频轨的类型：字幕管理与媒体信息只对它们出现。 */
private val VideoTypes = setOf(
    BaseItemKind.MOVIE,
    BaseItemKind.EPISODE,
    BaseItemKind.VIDEO,
    BaseItemKind.MUSIC_VIDEO,
    BaseItemKind.TRAILER,
)

/**
 * 按条目类型和权限推导菜单项。纯函数：没有 Compose、没有网络，改菜单顺序不用开着模拟器。
 */
internal fun buildItemActions(type: BaseItemKind?, permissions: ActionPermissions): ItemActionGroups {
    val playable = type in PlayableTypes
    val video = type in VideoTypes
    return ItemActionGroups(
        primary = buildList {
            if (permissions.canManageCollections && type != BaseItemKind.BOX_SET) {
                add(ItemAction.AddToCollection)
            }
            if (playable) add(ItemAction.AddToPlaylist)
            if (playable && permissions.canDownload) add(ItemAction.Download)
            if (playable) add(ItemAction.CopyStreamUrl)
            if (permissions.canDelete) add(ItemAction.Delete)
        },
        management = buildList {
            if (permissions.canManageMetadata) add(ItemAction.EditMetadata)
            if (permissions.canManageImages) add(ItemAction.EditImages)
            if (video && permissions.canManageSubtitles) add(ItemAction.EditSubtitles)
            if (video) add(ItemAction.MediaInfo)
            if (permissions.canManageMetadata) add(ItemAction.RefreshMetadata)
        },
    )
}

@Composable
internal fun ItemActionsMenu(
    target: ActionTarget,
    permissions: ActionPermissions,
    onAction: (ItemAction) -> Unit,
) {
    // 每次重组都重新推导一遍没有意义：类型和权限不变时结果是同一份。
    val groups = remember(target.type, permissions) { buildItemActions(target.type, permissions) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = LocalSheetMaxHeight.current)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 8.dp),
    ) {
        Text(
            text = target.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        )
        groups.primary.forEach { action -> ItemActionRow(action = action, onClick = onAction) }
        if (groups.management.isNotEmpty()) {
            HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            groups.management.forEach { action -> ItemActionRow(action = action, onClick = onAction) }
        }
        Spacer(modifier = Modifier.navigationBarsPadding().height(8.dp))
    }
}

@Composable
private fun ItemActionRow(action: ItemAction, onClick: (ItemAction) -> Unit) {
    val danger = action == ItemAction.Delete
    val contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { onClick(action) }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = action.icon(),
            contentDescription = null,
            tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = stringResource(action.labelRes()), style = MaterialTheme.typography.bodyLarge, color = contentColor)
    }
}

private fun ItemAction.icon(): ImageVector = when (this) {
    ItemAction.AddToCollection -> Icons.Outlined.CollectionsBookmark
    ItemAction.AddToPlaylist -> Icons.AutoMirrored.Outlined.PlaylistAdd
    ItemAction.Download -> Icons.Outlined.Download
    ItemAction.CopyStreamUrl -> Icons.Outlined.ContentCopy
    ItemAction.Delete -> Icons.Outlined.Delete
    ItemAction.EditMetadata -> Icons.Outlined.Edit
    ItemAction.EditImages -> Icons.Outlined.Image
    ItemAction.EditSubtitles -> Icons.Outlined.Subtitles
    ItemAction.MediaInfo -> Icons.Outlined.Info
    ItemAction.RefreshMetadata -> Icons.Outlined.Refresh
}

private fun ItemAction.labelRes(): Int = when (this) {
    ItemAction.AddToCollection -> R.string.item_action_add_to_collection
    ItemAction.AddToPlaylist -> R.string.item_action_add_to_playlist
    ItemAction.Download -> R.string.item_action_download
    ItemAction.CopyStreamUrl -> R.string.item_action_copy_stream_url
    ItemAction.Delete -> R.string.item_action_delete
    ItemAction.EditMetadata -> R.string.item_action_edit_metadata
    ItemAction.EditImages -> R.string.item_action_edit_images
    ItemAction.EditSubtitles -> R.string.item_action_edit_subtitles
    ItemAction.MediaInfo -> R.string.item_action_media_info
    ItemAction.RefreshMetadata -> R.string.item_action_refresh_metadata
}
