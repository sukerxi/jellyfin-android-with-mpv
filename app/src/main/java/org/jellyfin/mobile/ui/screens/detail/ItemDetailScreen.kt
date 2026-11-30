package org.jellyfin.mobile.ui.screens.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ItemDetail
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.data.item.SeasonSummary
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.SectionTitle
import org.jellyfin.mobile.ui.image.rememberJellyfinImage
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

@Composable
fun ItemDetailScreen(
    itemId: UUID,
    onBack: () -> Unit,
    viewModel: ItemDetailViewModel = viewModel(),
) {
    LaunchedEffect(itemId) { viewModel.load(itemId) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        when (val current = state) {
            DetailUiState.Loading -> BrowseLoading()
            DetailUiState.Error -> BrowseError(
                message = stringResource(R.string.browse_error),
                onRetry = viewModel::retry,
            )

            is DetailUiState.Content -> DetailBody(
                content = current.content,
                onPlay = viewModel::play,
                onSeasonSelected = viewModel::selectSeason,
            )
        }

        // 标题图上直接叠返回键：详情页没有顶栏，独立一条 AppBar 会把大图挤下去。
        // 加一层半透明底：浅色背景图（雪景、白墙）上白色箭头会完全看不见。
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .statusBarsPadding()
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.35f), CircleShape),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun DetailBody(
    content: DetailContent,
    onPlay: (MediaCardItem?) -> Unit,
    onSeasonSelected: (UUID) -> Unit,
) {
    val detail = content.detail
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item(key = "backdrop") {
            Backdrop(detail)
        }
        item(key = "summary") {
            Summary(
                detail = detail,
                hasResume = content.episodes.any { it.resumeTicks > 0L } || detail.resumeTicks > 0L,
                onPlay = { onPlay(null) },
            )
        }
        if (content.seasons.isNotEmpty()) {
            item(key = "seasons") {
                SeasonRow(
                    seasons = content.seasons,
                    selectedSeasonId = content.selectedSeasonId,
                    onSeasonSelected = onSeasonSelected,
                )
            }
            item(key = "episodes_title") {
                SectionTitle(text = stringResource(R.string.browse_episodes))
            }
            items(items = content.episodes, key = { it.id }) { episode ->
                EpisodeRow(episode = episode, onClick = { onPlay(episode) })
            }
            if (content.episodes.isEmpty() && !content.episodesLoading) {
                item(key = "no_episodes") {
                    Text(
                        text = stringResource(R.string.browse_no_episodes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Backdrop(detail: ItemDetail) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val imageHeight = maxWidth * 9f / 16f
        val request = rememberJellyfinImage(
            itemId = detail.backdropItemId,
            imageType = ImageType.BACKDROP,
            tag = detail.backdropTag,
            width = maxWidth,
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
        // 渐变到页面背景色，让大图和下方文字之间没有一条硬边。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.45f to Color.Transparent,
                        1f to MaterialTheme.colorScheme.background,
                    ),
                ),
        )
    }
}

@Composable
private fun Summary(
    detail: ItemDetail,
    hasResume: Boolean,
    onPlay: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            text = detail.name,
            style = MaterialTheme.typography.headlineSmall,
        )
        // 先取好文案再拼 meta：buildList 的 lambda 不是 @Composable，里面不能调
        // stringResource。
        val runtimeText = detail.runTimeTicks?.let { formatRuntime(it) }
        val meta = buildList {
            detail.productionYear?.let { add(it.toString()) }
            if (detail.type != BaseItemKind.SERIES) {
                runtimeText?.let { add(it) }
            }
            detail.officialRating?.let { add(it) }
            if (detail.genres.isNotEmpty()) add(detail.genres.take(2).joinToString(" / "))
        }
        if (meta.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = meta.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = onPlay,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Icon(imageVector = Icons.Filled.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(
                    if (hasResume) R.string.browse_resume else R.string.browse_play,
                ),
            )
        }

        detail.overview?.takeIf { it.isNotBlank() }?.let { overview ->
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = overview,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun SeasonRow(
    seasons: List<SeasonSummary>,
    selectedSeasonId: UUID?,
    onSeasonSelected: (UUID) -> Unit,
) {
    if (seasons.size <= 1) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items = seasons, key = { it.id }) { season ->
            FilterChip(
                selected = season.id == selectedSeasonId,
                onClick = { onSeasonSelected(season.id) },
                label = { Text(text = season.name) },
            )
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: MediaCardItem,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(132.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            val request = rememberJellyfinImage(
                itemId = episode.imageItemId,
                imageType = episode.imageType,
                tag = episode.imageTag,
                width = 132.dp,
                height = 74.dp,
            )
            if (request != null) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val duration = episode.durationTicks
            if (duration != null && duration > 0 && episode.resumeTicks > 0) {
                val fraction = (episode.resumeTicks.toDouble() / duration.toDouble())
                    .toFloat()
                    .coerceIn(0f, 1f)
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
        }
        Column(
            modifier = Modifier
                .padding(start = 12.dp)
                .weight(1f),
        ) {
            Text(
                text = episode.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // 这里不重复"剧名 + 季集号"：整页都是同一部剧，每行再写一遍只是噪音，
            // 只留时长。
            episode.durationTicks?.let { duration ->
                val runtime = formatRuntime(duration) ?: return@let
                Text(
                    text = runtime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun formatRuntime(ticks: Long): String? {
    val seconds = ticks / 10_000_000L
    // 不足一分钟不显示："0 min"看着像读错了元数据，而测试片、预告片这类短内容
    // 本来就该用秒表达，v1 干脆不占那一格。
    if (seconds < 60) return null
    val minutes = (seconds / 60L).toInt()
    return if (minutes >= 60) {
        stringResource(R.string.browse_runtime_hours, minutes / 60, minutes % 60)
    } else {
        stringResource(R.string.browse_runtime_minutes, minutes)
    }
}
