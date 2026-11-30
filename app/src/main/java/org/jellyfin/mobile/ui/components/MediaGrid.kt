package org.jellyfin.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jellyfin.mobile.data.item.MediaCardItem
import java.util.UUID

/**
 * 海报网格，带"滚到底自动加载下一页"。
 *
 * 媒体库、继续观看的"全部"页、搜索结果的布局其实是同一个：同样的列宽、同样的
 * 预取阈值、同样的加载指示器。放在这里是为了这些数字只有一处 —— 复制一份出去，
 * 改列宽时必然漏掉另一个页面。
 */
@Composable
fun MediaGrid(
    items: List<MediaCardItem>,
    loadingMore: Boolean,
    endReached: Boolean,
    onItemClick: (UUID) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()

    // 预取阈值按"剩下 2 行"算：一屏 4 行，滑到倒数第二行时下一页通常已经回来了。
    LaunchedEffect(gridState, items.size, endReached) {
        if (endReached) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last to info.totalItemsCount
        }.collect { (last, total) ->
            if (last >= total - 8) onLoadMore()
        }
    }

    LazyVerticalGrid(
        state = gridState,
        // 92dp 而不是 120dp：360dp 宽的机器放下 3 列（(360-32-24)/3 ≈ 101dp），
        // 411dp 宽也还是 3 列但每张更大。按 120dp 算这里只剩 2 列，海报大到像平板。
        columns = GridCells.Adaptive(minSize = 92.dp),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(items = items, key = { it.id }) { item ->
            // 单元格宽度由列数决定，只有在这里量得出来 —— 图片要按这个宽度请求，
            // 否则 3 列屏会拉一张 4 列尺寸的图，滚动时解码开销白付。
            BoxWithConstraints {
                MediaCard(
                    item = item,
                    onClick = { onItemClick(item.id) },
                    width = maxWidth,
                    fillWidth = true,
                )
            }
        }
        if (loadingMore) {
            item(span = { GridItemSpan(maxLineSpan) }) {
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
