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
import org.jellyfin.mobile.data.item.ArtworkShape
import org.jellyfin.mobile.data.item.MediaCardItem

/**
 * 海报网格，带"滚到底自动加载下一页"。
 *
 * 媒体库、继续观看的"全部"页、搜索结果的布局其实是同一个：同样的列宽、同样的
 * 预取阈值、同样的加载指示器。放在这里是为了这些数字只有一处 —— 复制一份出去，
 * 改列宽时必然漏掉另一个页面。
 *
 * 点击回调把整个 [MediaCardItem] 交出去而不是只有 id：目的地取决于条目类型
 * （播放列表要点进播放列表页，其他条目进详情页），路由判断留在导航层，
 * 网格本身不需要知道有哪些页面。
 */
@Composable
fun MediaGrid(
    items: List<MediaCardItem>,
    loadingMore: Boolean,
    endReached: Boolean,
    onItemClick: (MediaCardItem) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 变化时把网格滚回顶部。
     *
     * 筛选/搜索换了结果集之后，原来的滚动位置对应的是另一批内容 —— 不回顶会落在
     * 一片空白里（新结果比旧的短时尤其明显）。
     */
    resetKey: Any? = null,
    /** 整屏统一比例。继续观看 / 接下来传 [ArtworkShape.THUMB]，其余默认海报墙。 */
    cardShape: ArtworkShape = ArtworkShape.POSTER,
) {
    val gridState = rememberLazyGridState()

    LaunchedEffect(resetKey) {
        if (resetKey != null) gridState.scrollToItem(0)
    }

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
        // 海报墙用 92dp：360dp 宽的机器放下 3 列（(360-32-24)/3 ≈ 101dp）。
        // 16:9 横卡得再宽一倍才有意义 —— 92dp 宽只有 52dp 高，图看不清、标题全被截断，
        // 而且会挤出 5~6 列。按 160dp 算：手机 2 列、宽屏/平板 3~4 列。
        columns = GridCells.Adaptive(
            minSize = if (cardShape == ArtworkShape.THUMB) 160.dp else 92.dp,
        ),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(items = items, key = { it.id }, contentType = { "media_card:$cardShape" }) { item ->
            // 单元格宽度由列数决定，只有在这里量得出来 —— 图片要按这个宽度请求，
            // 否则 3 列屏会拉一张 4 列尺寸的图，滚动时解码开销白付。
            BoxWithConstraints {
                MediaCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    width = maxWidth,
                    fillWidth = true,
                    shape = cardShape,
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
