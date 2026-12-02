package org.jellyfin.mobile.ui.screens.detail

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ItemImage
import org.jellyfin.mobile.data.item.ItemMediaInfo
import org.jellyfin.mobile.data.item.MediaTrack
import org.jellyfin.mobile.data.item.MetadataDraft
import org.jellyfin.mobile.data.item.RemoteSubtitleOption
import org.jellyfin.mobile.data.item.SubtitleTrack
import org.jellyfin.mobile.ui.image.rememberJellyfinImage
import org.jellyfin.mobile.ui.screens.player.formatFileSize
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

/**
 * 详情页「更多」菜单。
 *
 * 用底部面板而不是下拉菜单：老版那一屏有十项，下拉菜单在手机上会顶到屏幕外，
 * 而且长按单集也要能打开同一套动作。面板内部再切到元数据/图片/字幕/媒体信息，
 * 切面板不重建窗口，避免"面板上再叠一层弹窗"的层级问题。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemActionsSheet(
    state: ItemActionsUiState,
    viewModel: ItemActionsViewModel,
) {
    val panel = state.panel ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = viewModel::dismiss, sheetState = sheetState) {
        when (panel) {
            ItemActionPanel.ACTIONS -> ActionList(state = state, viewModel = viewModel)
            ItemActionPanel.METADATA -> MetadataPanel(state = state, viewModel = viewModel)
            ItemActionPanel.IMAGES -> ImagePanel(state = state, viewModel = viewModel)
            ItemActionPanel.SUBTITLES -> SubtitlePanel(state = state, viewModel = viewModel)
            ItemActionPanel.MEDIA_INFO -> MediaInfoPanel(state = state, viewModel = viewModel)
        }
    }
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

@Composable
private fun ActionList(state: ItemActionsUiState, viewModel: ItemActionsViewModel) {
    val target = state.target ?: return
    val permissions = state.permissions
    val playable = target.type in PlayableTypes
    val video = target.type in VideoTypes
    Column(modifier = Modifier.padding(bottom = 16.dp)) {
        Text(
            text = target.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )

        // 顺序对齐老版菜单：常用动作在上，管理类动作单独一段。
        if (permissions.canManageCollections && target.type != BaseItemKind.BOX_SET) {
            ActionRow(
                icon = Icons.Outlined.CollectionsBookmark,
                label = stringResource(R.string.item_action_add_to_collection),
                onClick = { viewModel.openDialog(ItemActionDialog.ADD_TO_COLLECTION) },
            )
        }
        if (playable) {
            ActionRow(
                icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                label = stringResource(R.string.item_action_add_to_playlist),
                onClick = { viewModel.openDialog(ItemActionDialog.ADD_TO_PLAYLIST) },
            )
        }
        if (playable && permissions.canDownload) {
            ActionRow(
                icon = Icons.Outlined.Download,
                label = stringResource(R.string.item_action_download),
                onClick = viewModel::download,
            )
        }
        if (playable) {
            ActionRow(
                icon = Icons.Outlined.ContentCopy,
                label = stringResource(R.string.item_action_copy_stream_url),
                onClick = viewModel::copyStreamUrl,
            )
        }
        if (permissions.canDelete) {
            ActionRow(
                icon = Icons.Outlined.Delete,
                label = stringResource(R.string.item_action_delete),
                danger = true,
                onClick = { viewModel.openDialog(ItemActionDialog.DELETE) },
            )
        }

        val management = buildList {
            if (permissions.canManageMetadata) add(ManagementAction.EditMetadata)
            if (permissions.canManageImages) add(ManagementAction.EditImages)
            if (video && permissions.canManageSubtitles) add(ManagementAction.EditSubtitles)
            if (video) add(ManagementAction.MediaInfo)
            if (permissions.canManageMetadata) add(ManagementAction.RefreshMetadata)
        }
        if (management.isNotEmpty()) {
            HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            management.forEach { action ->
                when (action) {
                    ManagementAction.EditMetadata -> ActionRow(
                        icon = Icons.Outlined.Edit,
                        label = stringResource(R.string.item_action_edit_metadata),
                        onClick = { viewModel.openPanel(ItemActionPanel.METADATA) },
                    )

                    ManagementAction.EditImages -> ActionRow(
                        icon = Icons.Outlined.Image,
                        label = stringResource(R.string.item_action_edit_images),
                        onClick = { viewModel.openPanel(ItemActionPanel.IMAGES) },
                    )

                    ManagementAction.EditSubtitles -> ActionRow(
                        icon = Icons.Outlined.Subtitles,
                        label = stringResource(R.string.item_action_edit_subtitles),
                        onClick = { viewModel.openPanel(ItemActionPanel.SUBTITLES) },
                    )

                    ManagementAction.MediaInfo -> ActionRow(
                        icon = Icons.Outlined.Info,
                        label = stringResource(R.string.item_action_media_info),
                        onClick = { viewModel.openPanel(ItemActionPanel.MEDIA_INFO) },
                    )

                    ManagementAction.RefreshMetadata -> ActionRow(
                        icon = Icons.Outlined.Refresh,
                        label = stringResource(R.string.item_action_refresh_metadata),
                        onClick = { viewModel.openDialog(ItemActionDialog.REFRESH) },
                    )
                }
            }
        }
    }
}

private enum class ManagementAction {
    EditMetadata,
    EditImages,
    EditSubtitles,
    MediaInfo,
    RefreshMetadata,
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = contentColor)
    }
}

@Composable
private fun PanelHeader(titleRes: Int, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.item_action_back),
            )
        }
        Text(text = stringResource(titleRes), style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun PanelLoading() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.item_action_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 面板内滚动区的最大高度。
 *
 * 不能写死 520dp：小屏手机上「标题栏 + 520dp」会超过可用高度，保存按钮被顶到屏幕外；
 * 按屏高的比例给上限，短内容仍然只占自己需要的高度。
 */
@Composable
private fun panelMaxHeight(): Dp = LocalConfiguration.current.screenHeightDp.dp * 0.68f

// ------------------------------------------------------------------ 编辑元数据

@Composable
private fun MetadataPanel(state: ItemActionsUiState, viewModel: ItemActionsViewModel) {
    val metadata = state.metadata
    Column(modifier = Modifier.padding(bottom = 24.dp)) {
        PanelHeader(titleRes = R.string.metadata_editor_title, onBack = viewModel::backToActions)
        when {
            state.metadataLoading || metadata == null -> PanelLoading()

            else -> {
                // key 用 metadata：重新拉取后表单回到服务端的最新值；用户正在输入时
                // metadata 不变，草稿不会被覆盖。
                var draft by remember(metadata) { mutableStateOf(metadata) }
                Column(
                    modifier = Modifier
                        .heightIn(max = panelMaxHeight())
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it) },
                        label = { Text(stringResource(R.string.metadata_editor_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draft.originalTitle,
                        onValueChange = { draft = draft.copy(originalTitle = it) },
                        label = { Text(stringResource(R.string.metadata_editor_original_title)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draft.overview,
                        onValueChange = { draft = draft.copy(overview = it) },
                        label = { Text(stringResource(R.string.metadata_editor_overview)) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = draft.productionYear,
                            onValueChange = { draft = draft.copy(productionYear = it.filter(Char::isDigit).take(4)) },
                            label = { Text(stringResource(R.string.metadata_editor_year)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = draft.communityRating,
                            onValueChange = { draft = draft.copy(communityRating = it.filter { c -> c.isDigit() || c == '.' }) },
                            label = { Text(stringResource(R.string.metadata_editor_community_rating)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = draft.officialRating,
                        onValueChange = { draft = draft.copy(officialRating = it) },
                        label = { Text(stringResource(R.string.metadata_editor_rating)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draft.genres,
                        onValueChange = { draft = draft.copy(genres = it) },
                        label = { Text(stringResource(R.string.metadata_editor_genres)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { viewModel.saveMetadata(draft) },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = stringResource(R.string.item_action_save))
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------- 修改图片

/** 固定开放这四种图：其余（Banner/Disc/Art）在手机端几乎不用，列出来只是噪音。 */
private val EditableImageTypes = listOf(
    ImageType.PRIMARY,
    ImageType.BACKDROP,
    ImageType.THUMB,
    ImageType.LOGO,
)

@Composable
private fun ImagePanel(state: ItemActionsUiState, viewModel: ItemActionsViewModel) {
    val target = state.target ?: return
    var pendingType by remember { mutableStateOf<ImageType?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val type = pendingType
        if (uri != null && type != null) viewModel.uploadImage(type, uri)
        pendingType = null
    }

    Column(modifier = Modifier.padding(bottom = 24.dp)) {
        PanelHeader(titleRes = R.string.image_editor_title, onBack = viewModel::backToActions)
        Column(
            modifier = Modifier
                .heightIn(max = panelMaxHeight())
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Text(
                text = stringResource(R.string.image_editor_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            if (state.imagesLoading) {
                PanelLoading()
            } else {
                EditableImageTypes.forEach { type ->
                    val image = state.images.firstOrNull { it.type == type }
                    ImageSlotRow(
                        itemId = target.id,
                        type = type,
                        image = image,
                        busy = state.busy,
                        onPick = {
                            pendingType = type
                            picker.launch("image/*")
                        },
                        onDelete = { image?.let { viewModel.deleteImage(type, it.index) } },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Composable
private fun ImageSlotRow(
    itemId: UUID,
    type: ImageType,
    image: ItemImage?,
    busy: Boolean,
    onPick: () -> Unit,
    onDelete: () -> Unit,
) {
    val wide = type != ImageType.PRIMARY
    val thumbWidth = if (wide) 112.dp else 56.dp
    val thumbHeight = if (wide) 63.dp else 84.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ImageThumb(itemId = itemId, type = type, image = image, width = thumbWidth, height = thumbHeight)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(text = stringResource(imageTypeLabel(type)), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = image?.let { "${it.width ?: "-"}×${it.height ?: "-"}" }
                    ?: stringResource(R.string.image_editor_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onPick, enabled = !busy) {
            Text(
                text = stringResource(
                    if (image == null) R.string.image_editor_choose else R.string.image_editor_replace,
                ),
            )
        }
        if (image != null) {
            IconButton(onClick = onDelete, enabled = !busy) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.image_editor_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ImageThumb(
    itemId: UUID,
    type: ImageType,
    image: ItemImage?,
    width: Dp,
    height: Dp,
) {
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val request = rememberJellyfinImage(
            itemId = itemId,
            imageType = type,
            tag = image?.tag,
            width = width,
            height = height,
        )
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

private fun imageTypeLabel(type: ImageType): Int = when (type) {
    ImageType.PRIMARY -> R.string.image_editor_primary
    ImageType.BACKDROP -> R.string.image_editor_backdrop
    ImageType.THUMB -> R.string.image_editor_thumb
    ImageType.LOGO -> R.string.image_editor_logo
    else -> R.string.image_editor_primary
}

// -------------------------------------------------------------------- 修改字幕

private val SubtitleLanguages = listOf("chi" to "中文", "eng" to "English", "jpn" to "日本語")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitlePanel(state: ItemActionsUiState, viewModel: ItemActionsViewModel) {
    val context = LocalContext.current
    var subtitleUri by remember { mutableStateOf<Uri?>(null) }
    var subtitleName by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        subtitleUri = uri
        subtitleName = uri?.let { queryDisplayName(context, it) }.orEmpty()
    }
    var uploadLanguage by remember { mutableStateOf("chi") }
    var searchLanguage by remember { mutableStateOf("chi") }

    Column(modifier = Modifier.padding(bottom = 24.dp)) {
        PanelHeader(titleRes = R.string.subtitle_editor_title, onBack = viewModel::backToActions)
        Column(
            modifier = Modifier
                .heightIn(max = panelMaxHeight())
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Text(
                text = stringResource(R.string.subtitle_editor_current),
                style = MaterialTheme.typography.titleSmall,
            )
            if (state.subtitlesLoading) {
                PanelLoading()
            } else if (state.subtitleTracks.isEmpty()) {
                Text(
                    text = stringResource(R.string.subtitle_editor_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                state.subtitleTracks.forEach { track ->
                    SubtitleTrackRow(
                        track = track,
                        canDelete = state.permissions.canManageSubtitles && track.isExternal,
                        busy = state.busy,
                        onDelete = { viewModel.deleteSubtitle(track.index) },
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text(
                text = stringResource(R.string.subtitle_editor_upload),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = { picker.launch("*/*") }) {
                    Text(text = stringResource(R.string.subtitle_editor_choose_file))
                }
                Text(
                    text = subtitleName.ifEmpty { stringResource(R.string.subtitle_editor_no_file) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                )
            }
            LanguageChips(selected = uploadLanguage, onSelect = { uploadLanguage = it })
            Button(
                onClick = {
                    subtitleUri?.let {
                        viewModel.uploadSubtitle(it, uploadLanguage)
                        subtitleUri = null
                        subtitleName = ""
                    }
                },
                enabled = subtitleUri != null && !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.item_action_save))
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text(
                text = stringResource(R.string.subtitle_editor_search),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = searchLanguage,
                    onValueChange = { searchLanguage = it.lowercase().take(3) },
                    placeholder = { Text(stringResource(R.string.subtitle_editor_search_hint)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { viewModel.searchRemoteSubtitles(searchLanguage) },
                    enabled = !state.searchingSubtitles && searchLanguage.isNotBlank(),
                ) {
                    Text(text = stringResource(R.string.subtitle_editor_search_action))
                }
            }
            LanguageChips(selected = searchLanguage, onSelect = { searchLanguage = it })

            when {
                state.searchingSubtitles -> PanelLoading()
                state.remoteSubtitles.isEmpty() -> Unit
                else -> Column {
                    state.remoteSubtitles.forEach { option ->
                        RemoteSubtitleRow(
                            option = option,
                            busy = state.busy,
                            onClick = { viewModel.downloadRemoteSubtitle(option) },
                        )
                    }
                }
            }
            if (!state.searchingSubtitles && state.remoteSubtitles.isEmpty() && state.remoteSearched) {
                Text(
                    text = stringResource(R.string.subtitle_editor_no_results),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageChips(selected: String, onSelect: (String) -> Unit) {
    FlowRow(
        modifier = Modifier.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SubtitleLanguages.forEach { (code, label) ->
            FilterChip(
                selected = selected == code,
                onClick = { onSelect(code) },
                label = { Text(text = "$label · $code") },
            )
        }
    }
}

@Composable
private fun SubtitleTrackRow(
    track: SubtitleTrack,
    canDelete: Boolean,
    busy: Boolean,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = track.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            val location = stringResource(
                if (track.isExternal) R.string.media_info_external else R.string.media_info_embedded,
            )
            val details = buildList {
                track.language?.takeIf { it.isNotBlank() }?.let { add(it) }
                track.codec?.let { add(it.uppercase()) }
                add(location)
                if (track.isForced) add("Forced")
            }
            Text(
                text = details.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (canDelete) {
            IconButton(onClick = onDelete, enabled = !busy) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.subtitle_editor_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RemoteSubtitleRow(option: RemoteSubtitleOption, busy: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !busy, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = option.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            val details = buildList {
                option.format?.let { add(it.uppercase()) }
                option.downloadCount?.let { add(stringResource(R.string.subtitle_editor_downloads, it)) }
            }
            if (details.isNotEmpty()) {
                Text(
                    text = details.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            imageVector = Icons.Outlined.Download,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

// -------------------------------------------------------------------- 媒体信息

@Composable
private fun MediaInfoPanel(state: ItemActionsUiState, viewModel: ItemActionsViewModel) {
    Column(modifier = Modifier.padding(bottom = 24.dp)) {
        PanelHeader(titleRes = R.string.media_info_title, onBack = viewModel::backToActions)
        when {
            state.mediaInfoLoading -> PanelLoading()
            state.mediaInfo == null -> Text(
                text = stringResource(R.string.media_info_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )

            else -> Column(
                modifier = Modifier
                    .heightIn(max = panelMaxHeight())
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                MediaInfoContent(info = state.mediaInfo)
            }
        }
    }
}

@Composable
private fun MediaInfoContent(info: ItemMediaInfo) {
    Text(text = stringResource(R.string.media_info_file), style = MaterialTheme.typography.titleSmall)
    info.container?.let { InfoRow(stringResource(R.string.media_info_container), it.uppercase()) }
    info.size?.let { InfoRow(stringResource(R.string.media_info_size), formatFileSize(it)) }
    info.bitrate?.takeIf { it > 0 }?.let {
        InfoRow(stringResource(R.string.media_info_bitrate), formatCompactBitrate(it))
    }
    info.runtimeTicks?.takeIf { it > 0 }?.let {
        InfoRow(stringResource(R.string.media_info_runtime), formatTicks(it))
    }

    if (info.video.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(text = stringResource(R.string.media_info_video), style = MaterialTheme.typography.titleSmall)
        info.video.forEach { track -> TrackRow(track) }
    }
    if (info.audio.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(text = stringResource(R.string.media_info_audio), style = MaterialTheme.typography.titleSmall)
        info.audio.forEach { track -> TrackRow(track) }
    }
    if (info.subtitles.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(text = stringResource(R.string.media_info_subtitles), style = MaterialTheme.typography.titleSmall)
        info.subtitles.forEach { track ->
            val location = stringResource(
                if (track.isExternal) R.string.media_info_external else R.string.media_info_embedded,
            )
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Text(text = track.title, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = buildList {
                        track.language?.takeIf { it.isNotBlank() }?.let { add(it) }
                        track.codec?.let { add(it.uppercase()) }
                        add(location)
                    }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TrackRow(track: MediaTrack) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(text = track.title, style = MaterialTheme.typography.bodyMedium)
        if (track.details.isNotEmpty()) {
            Text(
                text = track.details.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.padding(vertical = 3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

private fun formatTicks(ticks: Long): String {
    val totalSeconds = ticks / 10_000_000L
    // 测试片、预告片不足一分钟：显示 "0 min" 像读错了元数据。
    if (totalSeconds < 60) return "$totalSeconds s"
    val minutes = (totalSeconds / 60L).toInt()
    return if (minutes >= 60) "%d h %d min".format(minutes / 60, minutes % 60) else "$minutes min"
}

/** 媒体信息里的码率：Mbps 保留一位，kbps 取整。 */
private fun formatCompactBitrate(bitrate: Int): String = when {
    bitrate >= 1_000_000 -> "%.1f Mbps".format(bitrate / 1_000_000.0)
    bitrate >= 1_000 -> "%d kbps".format(bitrate / 1_000)
    else -> "$bitrate bps"
}

private fun queryDisplayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}.getOrNull().orEmpty()
