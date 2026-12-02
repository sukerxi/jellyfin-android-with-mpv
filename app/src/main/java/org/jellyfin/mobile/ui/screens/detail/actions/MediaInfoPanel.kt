package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ItemMediaInfo
import org.jellyfin.mobile.data.item.MediaTrack
import org.jellyfin.mobile.data.item.SubtitleTrack
import org.jellyfin.mobile.utils.format.formatBitrateCompact
import org.jellyfin.mobile.utils.format.formatDurationCompact
import org.jellyfin.mobile.utils.format.formatFileSize

@Composable
internal fun MediaInfoPanel(editor: MediaInfoEditor, itemName: String, onBack: () -> Unit) {
    val state by editor.state.collectAsStateWithLifecycle()
    EditorScaffold(titleRes = R.string.media_info_title, subtitle = itemName, onBack = onBack) {
        when {
            state.loading -> PanelLoading()
            state.info == null -> Text(
                text = stringResource(R.string.media_info_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            else -> MediaInfoContent(state.info!!)
        }
    }
}

@Composable
private fun MediaInfoContent(info: ItemMediaInfo) {
    PanelSectionTitle(stringResource(R.string.media_info_file))
    info.container?.let { InfoRow(stringResource(R.string.media_info_container), it.uppercase()) }
    info.size?.let { InfoRow(stringResource(R.string.media_info_size), formatFileSize(it)) }
    info.bitrate?.takeIf { it > 0 }?.let {
        InfoRow(stringResource(R.string.media_info_bitrate), formatBitrateCompact(it))
    }
    info.runtimeTicks?.takeIf { it > 0 }?.let {
        InfoRow(stringResource(R.string.media_info_runtime), formatDurationCompact(it))
    }

    if (info.video.isNotEmpty()) {
        TrackSection(title = stringResource(R.string.media_info_video), tracks = info.video)
    }
    if (info.audio.isNotEmpty()) {
        TrackSection(title = stringResource(R.string.media_info_audio), tracks = info.audio)
    }
    if (info.subtitles.isNotEmpty()) {
        Spacer(modifier = Modifier.height(4.dp))
        PanelSectionTitle(stringResource(R.string.media_info_subtitles))
        info.subtitles.forEach { SubtitleInfoRow(it) }
    }
}

@Composable
private fun TrackSection(title: String, tracks: List<MediaTrack>) {
    Spacer(modifier = Modifier.height(4.dp))
    PanelSectionTitle(title)
    tracks.forEach { track ->
        Column(modifier = Modifier.padding(vertical = 2.dp)) {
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
}

@Composable
private fun SubtitleInfoRow(track: SubtitleTrack) {
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        Text(text = track.title, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = listOfNotNull(
                track.language?.takeIf { it.isNotBlank() },
                track.codec?.uppercase(),
                stringResource(
                    if (track.isExternal) R.string.media_info_external else R.string.media_info_embedded,
                ),
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
