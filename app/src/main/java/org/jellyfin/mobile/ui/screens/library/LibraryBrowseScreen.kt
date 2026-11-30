package org.jellyfin.mobile.ui.screens.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.MediaGrid
import org.jellyfin.mobile.ui.screens.browse.BrowseUiState
import org.jellyfin.sdk.model.api.CollectionType
import java.util.UUID

/**
 * 媒体库网格。
 *
 * 与网页版的差别是有意的：网页把排序/筛选放在顶栏的弹窗里，每次进库都要重新设一遍；
 * 这里只保留"排序 + 方向"两个最常用维度，筛选和字母索引等条目多到需要时再加 ——
 * 先上字母索引会让一屏 12 张海报的手机界面全是索引条，反而挡内容。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryBrowseScreen(
    libraryId: UUID,
    libraryName: String,
    collectionType: CollectionType?,
    onBack: () -> Unit,
    onItemClick: (UUID) -> Unit,
    viewModel: LibraryBrowseViewModel = viewModel(),
) {
    LaunchedEffect(libraryId) { viewModel.load(libraryId, collectionType) }

    // 从详情页返回时刷新：那边可能刚改过已看/收藏，网格上的标记不刷新就是错的。
    // ON_RESUME 只在真正回到这一页时触发（NavBackStackEntry 的生命周期），
    // 进详情、开播放器都不会误触。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshSilently() }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val ascending by viewModel.ascending.collectAsStateWithLifecycle()
    var sortMenuOpen by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = libraryName) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { sortMenuOpen = true }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Sort,
                                contentDescription = stringResource(R.string.browse_sort),
                            )
                        }
                        SortMenu(
                            expanded = sortMenuOpen,
                            current = sort,
                            ascending = ascending,
                            onDismiss = { sortMenuOpen = false },
                            onSortSelected = {
                                sortMenuOpen = false
                                viewModel.setSort(it)
                            },
                            onToggleDirection = {
                                sortMenuOpen = false
                                viewModel.toggleDirection()
                            },
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val modifier = Modifier.padding(innerPadding)
        when (val current = state) {
            BrowseUiState.Loading -> BrowseLoading(modifier = modifier)
            BrowseUiState.Error -> BrowseError(
                message = stringResource(R.string.browse_error),
                onRetry = viewModel::reload,
                modifier = modifier,
            )

            is BrowseUiState.Content -> {
                val content = current.content
                if (content.items.isEmpty()) {
                    BrowseEmpty(modifier = modifier)
                } else {
                    MediaGrid(
                        items = content.items,
                        loadingMore = content.loadingMore,
                        endReached = content.endReached,
                        onItemClick = onItemClick,
                        onLoadMore = viewModel::loadMore,
                        modifier = modifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun SortMenu(
    expanded: Boolean,
    current: LibrarySort,
    ascending: Boolean,
    onDismiss: () -> Unit,
    onSortSelected: (LibrarySort) -> Unit,
    onToggleDirection: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        LibrarySort.entries.forEach { option ->
            DropdownMenuItem(
                text = { Text(text = stringResource(option.labelRes)) },
                onClick = { onSortSelected(option) },
                trailingIcon = if (option == current) {
                    { Icon(imageVector = Icons.Outlined.Check, contentDescription = null) }
                } else {
                    null
                },
            )
        }
        HorizontalDivider()
        // 方向和排序放同一个菜单：两者都是"这一页怎么排"，分成两个按钮要点两次。
        DropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(
                            if (ascending) R.string.browse_sort_ascending else R.string.browse_sort_descending,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                }
            },
            leadingIcon = { Icon(imageVector = Icons.Outlined.SwapVert, contentDescription = null) },
            onClick = onToggleDirection,
        )
    }
}
