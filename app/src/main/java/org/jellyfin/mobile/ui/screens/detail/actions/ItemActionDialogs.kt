package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.MetadataRefresh
import org.jellyfin.mobile.data.item.NamedOption

/**
 * 菜单里的小对话框：选集合/播放列表、删除确认、刷新粒度。
 *
 * 同一时间只存在一个（[ItemActionsUiState.dialog] 单值），避免两个弹窗叠在一起抢焦点。
 * 状态自己订阅，和面板一样不让详情页跟着重组。
 */
@Composable
fun ItemActionDialogHost(viewModel: ItemActionsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (state.dialog) {
        null -> Unit

        ItemActionDialog.ADD_TO_COLLECTION -> OptionPickerDialog(
            title = stringResource(R.string.item_action_add_to_collection),
            newOptionLabel = stringResource(R.string.item_action_new_collection_hint),
            emptyLabel = stringResource(R.string.item_action_empty_options),
            state = state,
            onPick = viewModel::addToCollection,
            onCreate = viewModel::createCollection,
            onDismiss = viewModel::cancelDialog,
        )

        ItemActionDialog.ADD_TO_PLAYLIST -> OptionPickerDialog(
            title = stringResource(R.string.item_action_add_to_playlist),
            newOptionLabel = stringResource(R.string.item_action_new_playlist_hint),
            emptyLabel = stringResource(R.string.item_action_empty_options),
            state = state,
            onPick = viewModel::addToPlaylist,
            onCreate = viewModel::createPlaylist,
            onDismiss = viewModel::cancelDialog,
        )

        ItemActionDialog.DELETE -> DeleteDialog(
            name = state.target?.name.orEmpty(),
            busy = state.busy,
            onConfirm = viewModel::deleteItem,
            onDismiss = viewModel::cancelDialog,
        )

        ItemActionDialog.REFRESH -> RefreshDialog(
            busy = state.busy,
            onSelect = viewModel::refresh,
            onDismiss = viewModel::cancelDialog,
        )
    }
}

@Composable
private fun OptionPickerDialog(
    title: String,
    newOptionLabel: String,
    emptyLabel: String,
    state: ItemActionsUiState,
    onPick: (NamedOption) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text(text = title) },
        text = {
            Column {
                when {
                    state.optionsLoading -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.size(10.dp))
                        Text(
                            text = stringResource(R.string.item_action_loading),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    state.options.isEmpty() -> Text(
                        text = emptyLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    else -> Column(
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        state.options.forEach { option ->
                            OptionRow(
                                option = option,
                                enabled = !state.busy,
                                onClick = { onPick(option) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(text = newOptionLabel) },
                    singleLine = true,
                    enabled = !state.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
                TextButton(
                    onClick = { onCreate(name) },
                    enabled = name.isNotBlank() && !state.busy,
                ) {
                    Text(text = stringResource(R.string.item_action_create_and_add))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !state.busy) {
                Text(text = stringResource(R.string.item_action_cancel))
            }
        },
    )
}

@Composable
private fun OptionRow(option: NamedOption, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = option.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        option.itemCount?.let { count ->
            Text(
                text = stringResource(R.string.item_action_option_count, count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeleteDialog(
    name: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(text = stringResource(R.string.item_action_delete_title, name)) },
        text = { Text(text = stringResource(R.string.item_action_delete_message)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !busy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(text = stringResource(R.string.item_action_delete_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(text = stringResource(R.string.item_action_cancel))
            }
        },
    )
}

@Composable
private fun RefreshDialog(
    busy: Boolean,
    onSelect: (MetadataRefresh) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(text = stringResource(R.string.metadata_refresh_title)) },
        text = {
            Column {
                RefreshOption(
                    title = stringResource(R.string.metadata_refresh_missing),
                    summary = stringResource(R.string.metadata_refresh_missing_summary),
                    enabled = !busy,
                    onClick = { onSelect(MetadataRefresh.MISSING) },
                )
                RefreshOption(
                    title = stringResource(R.string.metadata_refresh_full),
                    summary = stringResource(R.string.metadata_refresh_full_summary),
                    enabled = !busy,
                    onClick = { onSelect(MetadataRefresh.FULL) },
                )
                RefreshOption(
                    title = stringResource(R.string.metadata_refresh_scan),
                    summary = stringResource(R.string.metadata_refresh_scan_summary),
                    enabled = !busy,
                    onClick = { onSelect(MetadataRefresh.SCAN) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(text = stringResource(R.string.item_action_cancel))
            }
        },
    )
}

@Composable
private fun RefreshOption(
    title: String,
    summary: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
        Text(
            text = summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
