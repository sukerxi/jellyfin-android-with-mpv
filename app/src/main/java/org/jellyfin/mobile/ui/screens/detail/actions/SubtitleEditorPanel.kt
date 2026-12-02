package org.jellyfin.mobile.ui.screens.detail.actions

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.RemoteSubtitleOption
import org.jellyfin.mobile.data.item.SubtitleTrack

/**
 * 字幕文件常见的 MIME。
 *
 * 只写 text/plain 会漏掉 .ass（provider 常报 application/octet-stream），而放开成任意类型
 * 又会让人在几千张图片里翻字幕。这个列表是"都能选到"和"别太杂"之间的折中，真正的格式
 * 判断仍然在编辑器里按扩展名做。
 */
private val SubtitleMimeTypes = arrayOf(
    "text/*",
    "application/x-subrip",
    "application/octet-stream",
)

private val SubtitleLanguages = listOf("chi" to "中文", "eng" to "English", "jpn" to "日本語")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleEditorPanel(
    editor: SubtitleEditor,
    canDeleteTracks: Boolean,
    itemName: String,
    onBack: () -> Unit,
) {
    val state by editor.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var selectedName by remember { mutableStateOf("") }
    var uploadLanguage by remember { mutableStateOf("chi") }
    var searchLanguage by remember { mutableStateOf("chi") }

    // OpenDocument 而不是 GetContent：前者支持一次给多个 MIME，选择器直接过滤掉图片和视频。
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selectedUri = uri
        selectedName = ""
        if (uri != null) scope.launch { selectedName = editor.fileName(uri) }
    }

    EditorScaffold(
        titleRes = R.string.subtitle_editor_title,
        subtitle = itemName,
        onBack = onBack,
        busy = state.busy,
    ) {
        PanelSectionTitle(stringResource(R.string.subtitle_editor_current))
        when {
            state.loading -> PanelLoading()
            state.tracks.isEmpty() -> Text(
                text = stringResource(R.string.subtitle_editor_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            else -> state.tracks.forEach { track ->
                SubtitleTrackRow(
                    track = track,
                    canDelete = canDeleteTracks && track.isExternal,
                    busy = state.busy,
                    onDelete = { editor.remove(track.index) },
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        PanelSectionTitle(stringResource(R.string.subtitle_editor_upload))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { picker.launch(SubtitleMimeTypes) }) {
                Text(text = stringResource(R.string.subtitle_editor_choose_file))
            }
            Text(
                text = selectedName.ifEmpty { stringResource(R.string.subtitle_editor_no_file) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            )
            if (selectedUri != null) {
                IconButton(
                    onClick = {
                        selectedUri = null
                        selectedName = ""
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.subtitle_editor_clear_file),
                    )
                }
            }
        }
        LanguageChips(selected = uploadLanguage, onSelect = { uploadLanguage = it })
        PanelPrimaryButton(
            text = stringResource(R.string.subtitle_editor_upload_action),
            enabled = selectedUri != null,
            loading = state.busy,
            onClick = {
                val uri = selectedUri ?: return@PanelPrimaryButton
                // 上传成功才清空选择：失败时用户不用重新挑一遍同一个文件。
                editor.upload(uri, uploadLanguage) {
                    selectedUri = null
                    selectedName = ""
                }
            },
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        PanelSectionTitle(stringResource(R.string.subtitle_editor_search))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = searchLanguage,
                onValueChange = { searchLanguage = it.lowercase().take(3) },
                placeholder = { Text(stringResource(R.string.subtitle_editor_search_hint)) },
                singleLine = true,
                // 语言码永远是 ASCII：弹出中文键盘只会多一次切换。
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { editor.search(searchLanguage) },
                enabled = searchLanguage.isNotBlank() && !state.searching,
            ) {
                if (state.searching) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(text = stringResource(R.string.subtitle_editor_search_action))
                }
            }
        }
        LanguageChips(selected = searchLanguage, onSelect = { searchLanguage = it })

        when {
            state.searching -> PanelLoading()
            state.remoteResults.isNotEmpty() -> state.remoteResults.forEach { option ->
                RemoteSubtitleRow(
                    option = option,
                    busy = state.busy,
                    onClick = { editor.download(option) },
                )
            }

            state.remoteSearched -> Text(
                text = stringResource(R.string.subtitle_editor_no_results),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageChips(selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val location = stringResource(
                if (track.isExternal) R.string.media_info_external else R.string.media_info_embedded,
            )
            Text(
                text = listOfNotNull(
                    track.language?.takeIf { it.isNotBlank() },
                    track.codec?.uppercase(),
                    location,
                    "Forced".takeIf { track.isForced },
                ).joinToString(" · "),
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
            .clickable(role = Role.Button, enabled = !busy, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = option.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val downloads = option.downloadCount
                ?.let { stringResource(R.string.subtitle_editor_downloads, it) }
            val details = listOfNotNull(option.format?.uppercase(), downloads)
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
