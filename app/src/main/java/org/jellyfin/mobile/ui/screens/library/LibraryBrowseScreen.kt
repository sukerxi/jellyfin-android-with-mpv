package org.jellyfin.mobile.ui.screens.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.MediaGrid
import org.jellyfin.mobile.ui.screens.browse.BrowseUiState
import org.jellyfin.sdk.model.api.CollectionType
import java.util.UUID

/**
 * 媒体库网格：排序、筛选、库内搜索。
 *
 * 三者都是服务端参数（见 `ItemRepository.getLibraryItems`），页面只负责把用户的选择
 * 转成 ViewModel 调用 —— 本地过滤会让"第 2 页"变成第 1 页的子集。
 *
 * 筛选放在顶栏的按钮后面而不是常驻一排 chip：手机上常驻筛选条会吃掉一整行海报的
 * 高度，而筛选是"偶尔设一次"的操作，不是每次进库都要看一眼的状态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryBrowseScreen(
    libraryId: UUID,
    libraryName: String,
    collectionType: CollectionType?,
    onBack: () -> Unit,
    onItemClick: (MediaCardItem) -> Unit,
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
    val filters by viewModel.filters.collectAsStateWithLifecycle()
    val filterOptions by viewModel.filterOptions.collectAsStateWithLifecycle()

    var sortMenuOpen by remember { mutableStateOf(false) }
    var filterSheetOpen by rememberSaveable { mutableStateOf(false) }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var searchText by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(filterSheetOpen) {
        if (filterSheetOpen) viewModel.loadFilterOptions()
    }

    // 退出搜索：结果还原成筛选后的完整列表，而不是留在搜索词上。
    val closeSearch = {
        searchActive = false
        searchText = ""
        viewModel.setQuery("")
    }
    // 搜索态下系统返回先退出搜索。否则按返回会直接把整个媒体库弹掉，
    // 用户还要重新进来才能继续看刚才的库。
    BackHandler(enabled = searchActive, onBack = closeSearch)

    Scaffold(
        topBar = {
            if (searchActive) {
                SearchBar(
                    query = searchText,
                    onQueryChange = {
                        searchText = it
                        viewModel.setQuery(it)
                    },
                    onClose = closeSearch,
                )
            } else {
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
                        IconButton(onClick = { searchActive = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.browse_search),
                            )
                        }
                        Box {
                            BadgedBox(
                                badge = {
                                    if (filters.activeCount > 0) {
                                        Badge { Text(text = filters.activeCount.toString()) }
                                    }
                                },
                            ) {
                                IconButton(onClick = { filterSheetOpen = true }) {
                                    Icon(
                                        imageVector = Icons.Outlined.FilterList,
                                        contentDescription = stringResource(R.string.browse_filter),
                                    )
                                }
                            }
                        }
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
            }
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
                    // 有筛选条件时的空结果不是"这个库是空的"：分开说，否则用户会以为库没了。
                    if (filters.isActive) {
                        BrowseEmpty(
                            message = stringResource(R.string.browse_filter_no_results),
                            modifier = modifier,
                        )
                    } else {
                        BrowseEmpty(modifier = modifier)
                    }
                } else {
                    MediaGrid(
                        items = content.items,
                        loadingMore = content.loadingMore,
                        endReached = content.endReached,
                        onItemClick = onItemClick,
                        onLoadMore = viewModel::loadMore,
                        // 搜索时输入法占据屏幕下半截，网格底部要跟着抬起来。
                        modifier = modifier.imePadding(),
                        resetKey = filters,
                    )
                }
            }
        }
    }

    if (filterSheetOpen) {
        LibraryFilterSheet(
            applied = filters,
            options = filterOptions,
            onDismiss = { filterSheetOpen = false },
            onApply = {
                filterSheetOpen = false
                viewModel.applyFilters(it)
            },
        )
    }
}

/**
 * 搜索态顶栏。
 *
 * 用整条顶栏换成输入框，而不是弹一个搜索页：库内搜索是"在这个库里找"，离开这个库
 * 上下文（另开一页）反而会让人不确定搜的是全站还是本库。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }

    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.browse_clear),
                )
            }
        },
        title = {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(text = stringResource(R.string.browse_search_in_library)) },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        },
        actions = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.browse_clear),
                    )
                }
            }
        },
    )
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
