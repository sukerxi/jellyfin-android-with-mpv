package org.jellyfin.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ArtworkShape
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.ui.image.rememberJellyfinImage
import org.jellyfin.sdk.model.api.ImageType

private val CardCorner = RoundedCornerShape(10.dp)

/** Lazy 列表的复用类型：卡片和库卡片的结构不同，别让它们互相复用槽位。 */
private const val MEDIA_CARD_TYPE = "media_card"
private const val LIBRARY_CARD_TYPE = "library_card"
private val PosterWidth = 132.dp
private val ThumbWidth = 208.dp

/**
 * 海报卡。
 *
 * 尺寸是固定的（不给父容器随意伸缩）：LazyRow/LazyGrid 里一张卡的宽度一变，
 * 图片请求的 cache key 就跟着变，滚动时缓存全废。固定宽度让同一张图只有一种尺寸。
 *
 * 网格里例外：[fillWidth] 为 true 时不写死宽度，由调用方用 [width] 告知单元格实际宽度
 * （用于请求对应尺寸的图），布局则撑满单元格。否则列数一变，卡就会在格子里飘。
 */
@Composable
fun MediaCard(
    item: MediaCardItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 整屏统一比例，必填。
     *
     * 不给默认值是刻意的：以前默认跟 [MediaCardItem] 里「这张图自己的形状」走，
     * 于是任何忘了传 shape 的页面都会把 2:3 海报和 16:9 截图混排、撑乱行高。现在
     * 数据层不再携带形状，少传一个参数直接编译不过。
     */
    shape: ArtworkShape,
    width: Dp = if (shape == ArtworkShape.POSTER) PosterWidth else ThumbWidth,
    fillWidth: Boolean = false,
) {
    val isPoster = shape == ArtworkShape.POSTER
    val aspect = if (isPoster) 2f / 3f else 16f / 9f
    val imageHeight = if (isPoster) width * 1.5f else width * 9f / 16f
    // 海报墙优先用所属剧集的竖海报（单集/季），横卡优先用条目真正的横图；
    // 都没有才回到主图，由 ContentScale.Crop 裁切。
    val image = if (isPoster) item.posterImage else item.landscapeImage

    Column(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(width))
            .clip(CardCorner)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(bottom = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                // 外层 Column 已经按圆角裁过整张卡，这里再裁一次只是多一个渲染层。
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            val request = rememberJellyfinImage(
                itemId = image?.itemId ?: item.imageItemId,
                imageType = image?.type ?: item.imageType,
                tag = image?.tag ?: item.imageTag,
                width = width,
                height = imageHeight,
            )
            if (request != null) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            resumeFraction(item)?.let { fraction ->
                // 自己画而不是用 LinearProgressIndicator：后者带最小高度、内边距和动画，
                // 压在 2px 的进度条上会变成一条 4dp 的灰带。
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.Black.copy(alpha = 0.45f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
            // 已看角标。没有它，"看过的"和"没看过的"在网格里长得完全一样，只能靠点进
            // 详情页确认 —— 而详情页的"标记已看"又正是会改变这个状态的地方。
            if (item.played) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(20.dp)
                        .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = item.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall,
        )
        item.subtitle?.let { subtitle ->
            Text(
                text = subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 0..1 的观看进度；已看完或没开始时返回 null（不画进度条）。 */
private fun resumeFraction(item: MediaCardItem): Float? {
    val duration = item.durationTicks ?: return null
    if (item.resumeTicks <= 0L || duration <= 0L) return null
    val fraction = (item.resumeTicks.toDouble() / duration.toDouble()).toFloat()
    return fraction.takeIf { it in 0.01f..0.98f }
}

/** 媒体库入口卡（16:9）。没有主图时留一个库图标，而不是一块空白。 */
@Composable
fun LibraryCard(
    library: LibraryView,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val width = 160.dp
    val height = 90.dp
    val request = rememberJellyfinImage(
        itemId = library.id,
        imageType = ImageType.PRIMARY,
        tag = library.imageTag,
        width = width,
        height = height,
    )
    Column(
        modifier = modifier
            .width(width)
            .clip(CardCorner)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.VideoLibrary,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (request != null) {
                AsyncImage(
                    model = request,
                    // 库封面通常已经把库名画在图里，图本身就是这张卡的名字；下面不再有文字，
                    // 读屏只能靠这条描述，所以不能留空。
                    contentDescription = library.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        // 有封面就不再在下面重复一遍库名：首页这一行里「动漫番剧」四个字出现两次，
        // 一次在图里、一次在图下，纯粹是噪音。只有没有封面时才用文字兜底 ——
        // 一行只剩库图标的卡片，谁也认不出是哪个库。
        if (request == null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = library.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
        }
    }
}

@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    onMoreClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            // 读屏可以按标题在长首页里逐段跳转，和设置页的分类标题一致。
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
        // 只有横向列表需要"全部"：一屏只能露 3~4 张，装不下就得有出口。
        // 没有这个回调时不留空白，标题照常左对齐。
        if (onMoreClick != null) {
            // 不写死高度：TextButton 自带 48dp 的最小触摸区，固定 32dp 会让"全部"
            // 比旁边的标题还难点中。
            TextButton(
                onClick = onMoreClick,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(text = stringResource(R.string.browse_see_all))
            }
        }
    }
}

@Composable
fun MediaRow(
    title: String,
    items: List<MediaCardItem>,
    onItemClick: (MediaCardItem) -> Unit,
    modifier: Modifier = Modifier,
    onMoreClick: (() -> Unit)? = null,
    /** 整行统一比例。继续观看 / 接下来传 [ArtworkShape.THUMB]。 */
    shape: ArtworkShape = ArtworkShape.POSTER,
) {
    if (items.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        SectionTitle(text = title, onMoreClick = onMoreClick)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = items, key = { it.id }, contentType = { "$MEDIA_CARD_TYPE:$shape" }) { item ->
                MediaCard(item = item, onClick = { onItemClick(item) }, shape = shape)
            }
        }
    }
}

@Composable
fun LibraryRow(
    title: String,
    libraries: List<LibraryView>,
    onLibraryClick: (LibraryView) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (libraries.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        SectionTitle(text = title)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = libraries, key = { it.id }, contentType = { LIBRARY_CARD_TYPE }) { library ->
                LibraryCard(library = library, onClick = { onLibraryClick(library) })
            }
        }
    }
}
