package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ItemImage
import org.jellyfin.mobile.ui.image.rememberJellyfinImage
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

/** 固定开放这四种图：其余（Banner/Disc/Art）在手机端几乎不用，列出来只是噪音。 */
private val EditableImageTypes = listOf(
    ImageType.PRIMARY,
    ImageType.BACKDROP,
    ImageType.THUMB,
    ImageType.LOGO,
)

@Composable
internal fun ImageEditorPanel(
    editor: ImageEditor,
    itemId: UUID,
    itemName: String,
    onBack: () -> Unit,
) {
    val state by editor.state.collectAsStateWithLifecycle()
    // 选择器是异步回来的，得记住"这次是为哪一格选的图"。放在面板里而不是编辑器里：
    // 它只活在一次选择的过程中，面板关掉就该丢。
    var pendingType by remember { mutableStateOf<ImageType?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val type = pendingType
        pendingType = null
        if (uri != null && type != null) editor.upload(type, uri)
    }

    EditorScaffold(
        titleRes = R.string.image_editor_title,
        subtitle = itemName,
        onBack = onBack,
        busy = state.busy,
    ) {
        Text(
            text = stringResource(R.string.image_editor_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.loading) {
            PanelLoading()
        } else {
            EditableImageTypes.forEachIndexed { index, type ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
                ImageSlotRow(
                    itemId = itemId,
                    type = type,
                    image = state.images.firstOrNull { it.type == type },
                    busy = state.busy,
                    pending = state.pendingType == type,
                    onPick = {
                        pendingType = type
                        picker.launch("image/*")
                    },
                    onDelete = { image -> editor.remove(type, image.index) },
                )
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
    pending: Boolean,
    onPick: () -> Unit,
    onDelete: (ItemImage) -> Unit,
) {
    val wide = type != ImageType.PRIMARY
    val thumbWidth = if (wide) 112.dp else 56.dp
    val thumbHeight = if (wide) 63.dp else 84.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ImageThumb(itemId = itemId, type = type, image = image, width = thumbWidth, height = thumbHeight)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(text = stringResource(type.labelRes()), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = image?.let { "${it.width ?: "-"}×${it.height ?: "-"}" }
                    ?: stringResource(R.string.image_editor_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (pending) {
            // 只在这一行转圈：四行一起转会让人以为每张图都在重传。
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            TextButton(onClick = onPick, enabled = !busy) {
                Text(
                    text = stringResource(
                        if (image == null) R.string.image_editor_choose else R.string.image_editor_replace,
                    ),
                )
            }
        }
        if (image != null) {
            IconButton(onClick = { onDelete(image) }, enabled = !busy) {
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

private fun ImageType.labelRes(): Int = when (this) {
    ImageType.PRIMARY -> R.string.image_editor_primary
    ImageType.BACKDROP -> R.string.image_editor_backdrop
    ImageType.THUMB -> R.string.image_editor_thumb
    ImageType.LOGO -> R.string.image_editor_logo
    else -> R.string.image_editor_primary
}
