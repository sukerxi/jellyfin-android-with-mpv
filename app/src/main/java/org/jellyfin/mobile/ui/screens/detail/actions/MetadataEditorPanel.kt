package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.MetadataDraft

@Composable
internal fun MetadataEditorPanel(editor: MetadataEditor, onBack: () -> Unit) {
    val state by editor.state.collectAsStateWithLifecycle()
    SheetPanel(
        titleRes = R.string.metadata_editor_title,
        onBack = onBack,
        busy = state.saving,
    ) {
        val draft = state.draft
        when {
            state.loading -> SheetLoading()
            draft == null -> SheetRetry(onRetry = editor::retry)
            // key 用 draft：重新拉取后表单回到服务端的最新值；用户输入时 draft 不变，
            // 草稿不会被服务端的旧值覆盖。
            else -> MetadataForm(initial = draft, saving = state.saving, onSave = editor::save)
        }
    }
}

@Composable
private fun MetadataForm(
    initial: MetadataDraft,
    saving: Boolean,
    onSave: (MetadataDraft) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    // 什么都没改时禁用保存：原来的实现允许原样提交，一次误触就会把 updated 时间刷一遍。
    val dirty = draft != initial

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
            // 年份只留数字、最多四位：允许自由输入只会让服务端拒掉整次保存。
            onValueChange = { draft = draft.copy(productionYear = it.filter(Char::isDigit).take(4)) },
            label = { Text(stringResource(R.string.metadata_editor_year)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = draft.communityRating,
            onValueChange = { draft = draft.copy(communityRating = it.filter { c -> c.isDigit() || c == '.' }) },
            label = { Text(stringResource(R.string.metadata_editor_community_rating)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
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
    SheetPrimaryButton(
        text = stringResource(R.string.item_action_save),
        enabled = dirty,
        loading = saving,
        onClick = { onSave(draft) },
    )
}
