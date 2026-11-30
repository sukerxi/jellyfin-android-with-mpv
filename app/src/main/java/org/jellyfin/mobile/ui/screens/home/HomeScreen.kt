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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.LibraryRow
import org.jellyfin.mobile.ui.components.MediaRow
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
    viewModel: HomeViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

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
                            MediaRow(
                                title = stringResource(R.string.browse_continue_watching),
                                items = content.resume,
                                onItemClick = { onItemClick(it.id) },
                            )
                        }
                        item(key = "next_up") {
                            MediaRow(
                                title = stringResource(R.string.browse_next_up),
                                items = content.nextUp,
                                onItemClick = { onItemClick(it.id) },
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
                            )
                        }
                    }
                }
            }
        }
    }
}
