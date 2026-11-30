package org.jellyfin.mobile.ui.screens.playlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.playlist.PlaylistEntry
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.SnackbarController
import org.jellyfin.mobile.ui.image.rememberJellyfinImage
import org.jellyfin.mobile.utils.koinInject
import java.util.UUID

private val ThumbWidth = 96.dp
private val ThumbHeight = 54.dp

/**
 * 播放列表详情：一列有序条目。
 *
 * 用竖向列表而不是海报网格，是因为播放列表的核心信息就是"顺序" —— 网格的 2:3 海报
 * 会把 20 条内容摊成两列，序号和"第几个播"的关系就丢了。
 *
 * 点一行 = 从这一条起播，整张列表进队列；长按式的溢出菜单里提供"从列表移除"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    playlistId: UUID,
    playlistName: String,
    onBack: () -> Unit,
    viewModel: PlaylistDetailViewModel = viewModel(),
) {
    LaunchedEffect(playlistId) { viewModel.load(playlistId) }
    // 从详情页返回时静默刷新：那边可以改已看状态，行上的对勾要跟着变。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshSilently() }

    val state by viewModel.state.collectAsStateWithLifecycle()
    var pendingRemoval by remember { mutableStateOf<PlaylistEntry?>(null) }

    val snackbarController: SnackbarController = koinInject()
    val removeFailedMessage = stringResource(R.string.playlist_remove_failed)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                PlaylistEvent.RemoveFailed -> snackbarController.show(removeFailedMessage)
            }
        }
    }

    val content = (state as? PlaylistUiState.Content)?.content

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = playlistName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (content != null && content.totalCount > 0) {
                            Text(
                                text = stringResource(R.string.playlist_item_count, content.totalCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.playFrom(0) },
                        enabled = content?.entries?.isNotEmpty() == true,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = stringResource(R.string.playlist_play_all),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val modifier = Modifier.padding(innerPadding)
        when (val current = state) {
            PlaylistUiState.Loading -> BrowseLoading(modifier = modifier)
            PlaylistUiState.Error -> BrowseError(
                message = stringResource(R.string.browse_error),
                onRetry = viewModel::reload,
                modifier = modifier,
            )

            is PlaylistUiState.Content -> {
                if (current.content.entries.isEmpty()) {
                    BrowseEmpty(modifier = modifier)
                } else {
                    EntryList(
                        content = current.content,
                        onPlay = viewModel::playFrom,
                        onRemoveRequest = { pendingRemoval = it },
                        onLoadMore = viewModel::loadMore,
                        modifier = modifier,
                    )
                }
            }
        }
    }

    pendingRemoval?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(text = stringResource(R.string.playlist_remove_title)) },
            text = { Text(text = stringResource(R.string.playlist_remove_message, entry.card.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRemoval = null
                        viewModel.removeEntry(entry)
                    },
                ) {
                    Text(
                        text = stringResource(R.string.playlist_remove_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text(text = stringResource(R.string.download_cancel))
                }
            },
        )
    }
}

@Composable
private fun EntryList(
    content: PlaylistContent,
    onPlay: (Int) -> Unit,
    onRemoveRequest: (PlaylistEntry) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    // 与海报网格同一套预取策略：剩下不到一屏时就开始拉下一页。
    LaunchedEffect(listState, content.entries.size, content.endReached) {
        if (content.endReached) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last to info.totalItemsCount
        }.collect { (last, total) ->
            if (last >= total - 3) onLoadMore()
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
    ) {
        itemsIndexed(
            items = content.entries,
            // 同一条媒体可以在列表里出现多次，key 必须用列表项 id。
            key = { _, entry -> entry.playlistItemId ?: entry.card.id.toString() },
        ) { index, entry ->
            EntryRow(
                index = index,
                entry = entry,
                onClick = { onPlay(index) },
                onRemove = { onRemoveRequest(entry) },
            )
        }
        if (content.loadingMore) {
            item(key = "loading_more") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun EntryRow(
    index: Int,
    entry: PlaylistEntry,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val card = entry.card
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = (index + 1).toString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(28.dp),
        )
        Box(
            modifier = Modifier
                .size(width = ThumbWidth, height = ThumbHeight)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.VideoLibrary,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            val request = rememberJellyfinImage(
                itemId = card.imageItemId,
                imageType = card.imageType,
                tag = card.imageTag,
                width = ThumbWidth,
                height = ThumbHeight,
            )
            if (request != null) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = card.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            card.subtitle?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // 已看标记：播放列表经常当"待看清单"用，能一眼分辨哪些已经看过。
        if (card.played) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .size(16.dp),
            )
        }
        EntryMenu(onRemove = onRemove)
    }
}

@Composable
private fun EntryMenu(onRemove: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = stringResource(R.string.playlist_item_menu),
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.playlist_remove_action)) },
                onClick = {
                    expanded = false
                    onRemove()
                },
            )
        }
    }
}
