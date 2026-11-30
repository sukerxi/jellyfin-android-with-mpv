package org.jellyfin.mobile.ui.screens.browse

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ArtworkShape
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.MediaGrid

/**
 * 一个平铺的条目网格：首页横向行的"全部"（继续观看 / 接下来）、以及「我的收藏」。
 *
 * 标题由调用方给：首页那两行沿用行标题，收藏页给固定文案 —— 拿枚举再反查文案
 * 等于把同一个字符串维护两遍。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemListScreen(
    kind: ItemListKind,
    title: String,
    onBack: () -> Unit,
    onItemClick: (MediaCardItem) -> Unit,
    viewModel: ItemListViewModel = viewModel(),
) {
    LaunchedEffect(kind) { viewModel.load(kind) }
    // 从详情页返回时刷新：那边可以取消收藏 / 改已看，列表不重拉就会留着已经变了的条目。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshSilently() }
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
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
                        // 继续观看/接下来是「进度清单」，以剧集横图为主，整屏 16:9；
                        // 收藏/播放列表是海报墙，整屏 2:3。不让两种比例混在一格里。
                        cardShape = when (kind) {
                            ItemListKind.RESUME, ItemListKind.NEXT_UP -> ArtworkShape.THUMB
                            ItemListKind.FAVORITES, ItemListKind.PLAYLISTS -> ArtworkShape.POSTER
                        },
                    )
                }
            }
        }
    }
}
