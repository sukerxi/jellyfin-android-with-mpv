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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.MediaGrid
import java.util.UUID

/**
 * 首页横向行的"全部"页。
 *
 * 标题由调用方给（路由参数）：这里是"继续观看"还是"接下来"取决于从哪一行进来，
 * 拿枚举再反查文案等于把同一个字符串维护两遍。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreItemsScreen(
    kind: MoreKind,
    title: String,
    onBack: () -> Unit,
    onItemClick: (UUID) -> Unit,
    viewModel: MoreItemsViewModel = viewModel(),
) {
    LaunchedEffect(kind) { viewModel.load(kind) }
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
                    )
                }
            }
        }
    }
}
