package org.jellyfin.mobile.ui.screens.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.LibraryRow
import org.jellyfin.mobile.ui.components.MediaRow
import org.jellyfin.mobile.ui.screens.browse.ItemListKind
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
    viewModel: HomeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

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
            HomeUiState.Loading -> BrowseLoading(modifier = contentModifier)
            HomeUiState.Error -> BrowseError(
                message = stringResource(R.string.browse_error),
                onRetry = viewModel::refresh,
                modifier = contentModifier,
            )

            is HomeUiState.Content -> {
                val content = current.content
                if (content.isEmpty) {
                    BrowseEmpty(modifier = contentModifier)
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        item(key = "resume") {
                            val title = stringResource(R.string.browse_continue_watching)
                            MediaRow(
                                title = title,
                                items = content.resume,
                                onItemClick = { onItemClick(it.id) },
                                onMoreClick = { onOpenMore(ItemListKind.RESUME, title) },
                            )
                        }
                        item(key = "next_up") {
                            val title = stringResource(R.string.browse_next_up)
                            MediaRow(
                                title = title,
                                items = content.nextUp,
                                onItemClick = { onItemClick(it.id) },
                                onMoreClick = { onOpenMore(ItemListKind.NEXT_UP, title) },
                            )
                        }
                        // "我的媒体"放在推荐行之后：有续播的人先看到续播，
                        // 但库入口必须常驻 —— 服务端的"最近添加"对某些库可能是空的，
                        // 少了这一行，那个库在原生界面上就彻底没有入口。
                        item(key = "libraries") {
                            LibraryRow(
                                title = stringResource(R.string.browse_my_media),
                                libraries = content.libraries,
                                onLibraryClick = onLibraryClick,
                            )
                        }
                        items(items = content.latest, key = { it.library.id }) { section ->
                            MediaRow(
                                title = section.library.name,
                                items = section.items,
                                onItemClick = { onItemClick(it.id) },
                                // "最近添加"没有 startIndex，翻不了页；它的"全部"就是
                                // 这个库本身，点过去正好是完整网格。
                                onMoreClick = { onLibraryClick(section.library) },
                            )
                        }
                    }
                }
            }
        }
    }
}
