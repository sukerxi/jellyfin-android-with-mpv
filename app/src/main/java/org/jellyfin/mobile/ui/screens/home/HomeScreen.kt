package org.jellyfin.mobile.ui.screens.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ArtworkShape
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.settings.HomeSection
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.LibraryRow
import org.jellyfin.mobile.ui.components.MediaRow
import org.jellyfin.mobile.ui.components.SnackbarController
import org.jellyfin.mobile.ui.screens.browse.ItemListKind
import org.jellyfin.mobile.utils.koinInject
import java.util.UUID

/**
 * 原生首页。
 *
 * 顶栏只留标题：搜索、下载、设置都是常驻入口，一个在底栏、一个在「我的」，
 * 再在首页放一排图标只是把它们变成两处入口，点哪边都显得多余。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onItemClick: (UUID) -> Unit,
    onLibraryClick: (LibraryView) -> Unit,
    onOpenMore: (ItemListKind, String) -> Unit,
    onSessionExpired: () -> Unit = {},
    reselectEvents: Flow<Unit> = emptyFlow(),
    viewModel: HomeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    // 底栏重按首页：回到顶部。已在顶部时不做动画，避免一次没有位移的"闪动"。
    LaunchedEffect(reselectEvents, listState) {
        reselectEvents.collect {
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0)
            }
        }
    }

    // 下拉刷新失败不清空页面，只提示一次：内容还在，下次下拉会再试。
    val snackbarController: SnackbarController = koinInject()
    val refreshFailedMessage = stringResource(R.string.browse_refresh_failed)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                HomeEvent.RefreshFailed -> snackbarController.show(refreshFailedMessage)
                // 令牌失效：交给会话层统一处理（清本地登录态并回登录页）。首页自己
                // 没法修——留在这里只能看到一个永远加载不出来的页面。
                HomeEvent.SessionExpired -> onSessionExpired()
            }
        }
    }

    // 从详情页 / 播放器返回时刷新：一次播放直接改变"继续观看"和"接下来"两行，
    // 而首页一直留在返回栈里不会重新组合，不刷新就永远显示播之前的进度。
    // 用 ON_RESUME 而不是进入组合：同一页面被盖住再露出时不会重新走 init。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshSilently() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.browse_home_title)) },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.padding(innerPadding)
        when (val current = state) {
            // 骨架而不是居中转圈：一进来就能看出"这里有几行、每行是海报还是库卡片"，
            // 内容回来时版面不跳。
            HomeUiState.Loading -> HomeSkeleton(modifier = contentModifier)
            HomeUiState.Error -> BrowseError(
                message = stringResource(R.string.browse_error),
                onRetry = viewModel::refresh,
                modifier = contentModifier,
            )

            is HomeUiState.Content -> {
                // 先按设置摘掉被隐藏的库，再判断分区有没有内容：否则「我的媒体」
                // 会把一个已经被用户关掉的库算作"有内容"，留一个人去楼空的分区。
                // 两段派生数据都只跟内容与布局有关，下拉刷新指示器变化时不必重算。
                val content = remember(current.content, layout) {
                    current.content.withVisibleLibraries(layout)
                }
                // 分区顺序与显隐来自设置页；这里只负责把"有内容且可见"的分区按顺序画出来。
                val sections = remember(content, layout) {
                    content.sectionsWithContent(layout)
                }
                if (sections.isEmpty()) {
                    // 空首页必须能自救：一个没有任何说明、也没有按钮的空白页，用户只能
                    // 卸载重装。区分"服务器上没有我能看的库"和"库有了但还没内容"，
                    // 两种都给一个重新加载的出口。
                    BrowseEmpty(
                        modifier = contentModifier,
                        message = stringResource(
                            if (content.libraries.isEmpty()) {
                                R.string.browse_empty_no_libraries
                            } else {
                                R.string.browse_empty
                            },
                        ),
                        actionLabel = stringResource(R.string.browse_retry),
                        onAction = viewModel::refresh,
                    )
                } else {
                    PullToRefreshBox(
                        isRefreshing = refreshing,
                        onRefresh = viewModel::pullRefresh,
                        modifier = contentModifier,
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            state = listState,
                            contentPadding = PaddingValues(bottom = 24.dp),
                        ) {
                            sections.forEach { section ->
                                when (section) {
                                    HomeSection.LIBRARIES -> item(key = "libraries", contentType = "libraries") {
                                        LibraryRow(
                                            title = stringResource(R.string.browse_my_media),
                                            libraries = content.libraries,
                                            onLibraryClick = onLibraryClick,
                                        )
                                    }

                                    HomeSection.RESUME -> item(key = "resume", contentType = "media_row:thumb") {
                                        val title = stringResource(R.string.browse_continue_watching)
                                        MediaRow(
                                            title = title,
                                            items = content.resume,
                                            onItemClick = { onItemClick(it.id) },
                                            onMoreClick = { onOpenMore(ItemListKind.RESUME, title) },
                                            shape = ArtworkShape.THUMB,
                                        )
                                    }

                                    HomeSection.NEXT_UP -> item(key = "next_up", contentType = "media_row:thumb") {
                                        val title = stringResource(R.string.browse_next_up)
                                        MediaRow(
                                            title = title,
                                            items = content.nextUp,
                                            onItemClick = { onItemClick(it.id) },
                                            onMoreClick = { onOpenMore(ItemListKind.NEXT_UP, title) },
                                            shape = ArtworkShape.THUMB,
                                        )
                                    }

                                    HomeSection.LATEST -> items(
                                        items = content.latest,
                                        key = { it.library.id },
                                        contentType = { "media_row:poster" },
                                    ) { latestSection ->
                                        MediaRow(
                                            // 标题先写「最近添加」，库名作为后缀：只写库名会让人
                                            // 以为这是「进入某个库」的入口，而不是一行最新入库的内容。
                                            title = stringResource(R.string.browse_latest) +
                                                " · " + latestSection.library.name,
                                            items = latestSection.items,
                                            onItemClick = { onItemClick(it.id) },
                                            // "最近添加"没有 startIndex，翻不了页；它的"全部"
                                            // 就是这个库本身，点过去正好是完整网格。
                                            onMoreClick = { onLibraryClick(latestSection.library) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
