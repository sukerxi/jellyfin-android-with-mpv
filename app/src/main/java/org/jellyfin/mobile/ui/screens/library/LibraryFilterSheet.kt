package org.jellyfin.mobile.ui.screens.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.LibraryFilterOptions
import org.jellyfin.mobile.data.item.LibraryFilters

/**
 * 筛选面板。
 *
 * 编辑的是一份草稿，点"应用"才回到列表 —— 每勾一个类型就发一次请求，翻页状态会被
 * 反复打断，选三个条件就是三次全屏刷新。
 *
 * 选项（类型/年份/标签）可能很多，整段用滚动容器包住；标签不做截断，截断会让
 * "我明明有这个标签"变成找不到。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryFilterSheet(
    applied: LibraryFilters,
    options: LibraryFilterOptions?,
    onDismiss: () -> Unit,
    onApply: (LibraryFilters) -> Unit,
) {
    // key 用 applied：重新打开面板时草稿回到"当前生效的条件"，而不是上次没应用的改动。
    var draft by remember(applied) { mutableStateOf(applied) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.browse_filter),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        // 重置只清筛选维度，保留搜索词：搜索框是另一个入口，清掉会让人意外。
                        draft = LibraryFilters(query = applied.query)
                    },
                ) {
                    Text(text = stringResource(R.string.browse_filter_reset))
                }
            }

            Section(text = stringResource(R.string.browse_filter_watch_state)) {
                FilterChip(
                    selected = draft.played == null,
                    onClick = { draft = draft.copy(played = null) },
                    label = { Text(text = stringResource(R.string.browse_filter_all)) },
                )
                FilterChip(
                    selected = draft.played == false,
                    onClick = { draft = draft.copy(played = false) },
                    label = { Text(text = stringResource(R.string.browse_filter_unplayed)) },
                )
                FilterChip(
                    selected = draft.played == true,
                    onClick = { draft = draft.copy(played = true) },
                    label = { Text(text = stringResource(R.string.browse_filter_played)) },
                )
            }

            if (options == null) {
                Spacer(modifier = Modifier.height(24.dp))
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = 12.dp),
                )
            } else if (options.isEmpty) {
                Text(
                    text = stringResource(R.string.browse_filter_empty_options),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            } else {
                if (options.genres.isNotEmpty()) {
                    Section(text = stringResource(R.string.browse_filter_genres)) {
                        options.genres.forEach { genre ->
                            FilterChip(
                                selected = genre in draft.genres,
                                onClick = { draft = draft.toggleGenre(genre) },
                                label = { Text(text = genre) },
                            )
                        }
                    }
                }
                if (options.years.isNotEmpty()) {
                    Section(text = stringResource(R.string.browse_filter_years)) {
                        options.years.forEach { year ->
                            FilterChip(
                                selected = year in draft.years,
                                onClick = { draft = draft.toggleYear(year) },
                                label = { Text(text = year.toString()) },
                            )
                        }
                    }
                }
                if (options.tags.isNotEmpty()) {
                    Section(text = stringResource(R.string.browse_filter_tags)) {
                        options.tags.forEach { tag ->
                            FilterChip(
                                selected = tag in draft.tags,
                                onClick = { draft = draft.toggleTag(tag) },
                                label = { Text(text = tag) },
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = { onApply(draft) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (draft.activeCount > 0) {
                        stringResource(R.string.browse_filter_apply_count, draft.activeCount)
                    } else {
                        stringResource(R.string.browse_filter_apply)
                    },
                )
            }
        }
    }
}

@Composable
private fun Section(text: String, content: @Composable () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        content()
    }
}

private fun LibraryFilters.toggleGenre(genre: String): LibraryFilters =
    copy(genres = genres.toggle(genre))

private fun LibraryFilters.toggleYear(year: Int): LibraryFilters =
    copy(years = years.toggle(year))

private fun LibraryFilters.toggleTag(tag: String): LibraryFilters =
    copy(tags = tags.toggle(tag))

private fun <T> Set<T>.toggle(value: T): Set<T> =
    if (value in this) this - value else this + value
