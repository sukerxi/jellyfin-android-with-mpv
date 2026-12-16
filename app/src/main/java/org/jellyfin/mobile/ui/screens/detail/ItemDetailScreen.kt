package org.jellyfin.mobile.ui.screens.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ActionTarget
import org.jellyfin.mobile.data.item.ArtworkShape
import org.jellyfin.mobile.data.item.ItemDetail
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.data.item.PersonCard
import org.jellyfin.mobile.data.item.SeasonSummary
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.MediaCard
import org.jellyfin.mobile.ui.components.MediaRow
import org.jellyfin.mobile.ui.components.SectionTitle
import org.jellyfin.mobile.ui.components.SnackbarController
import org.jellyfin.mobile.ui.image.rememberJellyfinImage
import org.jellyfin.mobile.ui.screens.detail.actions.ItemActionDialogHost
import org.jellyfin.mobile.ui.screens.detail.actions.ItemActionEvent
import org.jellyfin.mobile.ui.screens.detail.actions.ItemActionsSheet
import org.jellyfin.mobile.ui.screens.detail.actions.ItemActionsViewModel
import org.jellyfin.mobile.utils.koinInject
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

@Composable
fun ItemDetailScreen(
    itemId: UUID,
    onBack: () -> Unit,
    /**
     * 打开另一个条目（相似推荐）。与播放分开：相似项点进去是"看看这部是什么"，
     * 而不是立刻起播。
     */
    onItemClick: (UUID) -> Unit = {},
    /**
     * 每次播放器关闭都会变。播放器是盖在详情页上的浮层，不改变路由，所以详情页
     * 拿不到"回到前台"的生命周期回调，只能靠这个计数知道该重新拉一次。
     */
    playbackRefreshTick: Int = 0,
    viewModel: ItemDetailViewModel = viewModel(),
    actionsViewModel: ItemActionsViewModel = viewModel(),
) {
    LaunchedEffect(itemId) { viewModel.load(itemId) }
    LaunchedEffect(playbackRefreshTick) {
        if (playbackRefreshTick > 0) viewModel.refreshSilently()
    }
    LaunchedEffect(itemId) { actionsViewModel.prepare() }
    val state by viewModel.state.collectAsStateWithLifecycle()

    // 收藏/已看是乐观更新：失败时 ViewModel 已经把状态翻回去了，这里只负责说明
    // "为什么按钮又弹回来了"。
    val snackbarController: SnackbarController = koinInject()
    val actionFailedMessage = stringResource(R.string.browse_action_failed)
    val nothingToPlayMessage = stringResource(R.string.browse_no_episodes)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                DetailEvent.ActionFailed -> snackbarController.show(actionFailedMessage)
                DetailEvent.NothingToPlay -> snackbarController.show(nothingToPlayMessage)
            }
        }
    }

    // 菜单动作的一次性结果：提示、剪贴板、删除后退出、改完后刷新详情。
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.item_action_copied)
    LaunchedEffect(actionsViewModel) {
        actionsViewModel.events.collect { event ->
            when (event) {
                is ItemActionEvent.Message -> snackbarController.show(
                    if (event.arg != null) {
                        context.getString(event.textRes, event.arg)
                    } else {
                        context.getString(event.textRes)
                    },
                )

                is ItemActionEvent.Copied -> {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("stream", event.url))
                    snackbarController.show(copiedMessage)
                }

                is ItemActionEvent.Deleted -> {
                    snackbarController.show(context.getString(R.string.item_action_deleted, event.name))
                    onBack()
                }

                ItemActionEvent.Changed -> viewModel.refreshSilently()
            }
        }
    }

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
                onPlay = { episode -> viewModel.play(episode = episode, fromBeginning = false) },
                onPlayFromStart = { viewModel.play(fromBeginning = true) },
                onToggleFavorite = viewModel::toggleFavorite,
                onTogglePlayed = viewModel::togglePlayed,
                onSeasonSelected = viewModel::selectSeason,
                onItemClick = onItemClick,
                onShowActions = actionsViewModel::showActions,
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

        ItemActionsSheet(viewModel = actionsViewModel)
        ItemActionDialogHost(viewModel = actionsViewModel)
    }
}

@Composable
private fun DetailBody(
    content: DetailContent,
    onPlay: (MediaCardItem?) -> Unit,
    onPlayFromStart: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTogglePlayed: () -> Unit,
    onSeasonSelected: (UUID) -> Unit,
    onItemClick: (UUID) -> Unit,
    onShowActions: (ActionTarget) -> Unit,
) {
    val detail = content.detail
    // 只有背景大图的条目才画大图。自建库（测试片、家庭视频、侧载的资源）往往只有海报，
    // 这时原来的 16:9 占位块会变成一整屏灰黑 —— 横屏手机屏幕本身就是 16:9，占位块高度
    // 正好等于视口高度，标题和播放按钮全被推到折叠线以下，页面看上去就是"空白"。
    // 没有大图时改用「海报 + 文字」的紧凑头部：一进页面就能看到这是什么、能不能播。
    val hasBackdrop = detail.backdropTag != null
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
    ) {
        // 大图再高也不给超过视口的一半：竖屏 16:9 通栏图约 202dp（屏高 640dp），碰不到这条线；
        // 横屏 16:9 通栏图正好等于屏高（360dp），必须拦下来，否则首屏全是图。
        val backdropHeight = minOf(maxWidth * 9f / 16f, maxHeight * BACKDROP_MAX_HEIGHT_FRACTION)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            if (hasBackdrop) {
                item(key = "backdrop") {
                    Backdrop(detail = detail, height = backdropHeight)
                }
            }
            item(key = "summary") {
                Summary(
                    detail = detail,
                    // 剧集（series）的续播在单集上、合集的续播在子项上：任一条有进度就算
                    // "有进度"，主按钮据此显示"继续播放"。
                    hasResume = content.episodes.any { it.resumeTicks > 0L } ||
                        content.children.any { it.resumeTicks > 0L } ||
                        detail.resumeTicks > 0L,
                    collectionCount = content.children.size,
                    showPoster = !hasBackdrop,
                    onPlay = { onPlay(null) },
                    onPlayFromStart = onPlayFromStart,
                    onToggleFavorite = onToggleFavorite,
                    onTogglePlayed = onTogglePlayed,
                    onMore = { onShowActions(ActionTarget(detail.id, detail.name, detail.type)) },
                )
            }
            // 演职人员紧跟简介：网页版也是这个位置，看完"这是什么"自然会想知道"谁演的"。
            // 没有数据（家庭视频、老片）时整段不出现，不留一个空标题。
            if (content.people.isNotEmpty()) {
                item(key = "cast") {
                    CastRow(people = content.people)
                }
            }
            if (content.children.isNotEmpty()) {
                item(key = "collection") {
                    CollectionSection(items = content.children, onItemClick = onPlay)
                }
            }
            if (content.seasons.isNotEmpty()) {
                item(key = "seasons") {
                    SeasonRow(
                        seasons = content.seasons,
                        selectedSeasonId = content.selectedSeasonId,
                        onSeasonSelected = onSeasonSelected,
                    )
                }
            }
            // 季详情没有季选择器，但同样要把集列表画出来：从「最近添加」的「第 N 季」
            // 卡片直接进来时，这里就是用户唯一能看到这一季有哪些集的地方。
            if (content.seasons.isNotEmpty() || content.episodes.isNotEmpty()) {
                item(key = "episodes_title") {
                    // 季信息只在季选择器被隐藏时补进标题：单季的剧（库里只入库了「第二季」这种）
                    // 没有 chip，只写「剧集」看不出是第几季。多季时上方 chip 已经把选中项写出来了，
                    // 标题再拼一遍（尤其是「特别篇」这种不带季号的）只会像两份重复的标签。
                    val selectedSeason = content.seasons.firstOrNull { it.id == content.selectedSeasonId }
                    val seasonLabel = if (content.seasons.size > 1 || selectedSeason == null) {
                        null
                    } else {
                        seasonTitle(selectedSeason).takeIf { it.isNotBlank() }
                    }
                    SectionTitle(
                        text = listOfNotNull(
                            stringResource(R.string.browse_episodes),
                            seasonLabel,
                        ).joinToString(" · "),
                    )
                }
                items(items = content.episodes, key = { it.id }, contentType = { "episode" }) { episode ->
                    EpisodeRow(
                        episode = episode,
                        onClick = { onPlay(episode) },
                        onLongClick = {
                            onShowActions(ActionTarget(episode.id, episode.name, episode.type))
                        },
                    )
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
            // 相似推荐放最后：它是"看完了，接下来看什么"，天然属于页面尾部。
            if (content.similar.isNotEmpty()) {
                item(key = "similar") {
                    MediaRow(
                        title = stringResource(R.string.browse_similar),
                        items = content.similar,
                        onItemClick = { onItemClick(it.id) },
                    )
                }
            }
        }
    }
}

/**
 * 顶部背景大图。
 *
 * 高度由调用方按视口算好传进来（见 [DetailBody]），不用 `aspectRatio`：横屏手机屏幕
 * 本身就是 16:9，通栏 16:9 的图会正好吃掉整屏，把下面的标题和按钮全部推到折叠线以下。
 */
@Composable
private fun Backdrop(detail: ItemDetail, height: Dp) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val request = rememberJellyfinImage(
            itemId = detail.backdropItemId,
            imageType = ImageType.BACKDROP,
            tag = detail.backdropTag,
            width = maxWidth,
            height = height,
            // 整页只有这一张图，淡入让它和背景色之间不出现硬切；列表里的缩略图不做。
            crossfadeMillis = 150,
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

/**
 * 没有背景大图时的头部海报。
 *
 * 比例跟着条目类型走：电影/剧集/合集的主图是 2:3 海报，单集、视频、音乐视频的主图是
 * 16:9 的截帧 —— 按固定比例裁，前者会被裁掉片名，后者会左右留一堆空。
 * 连主图都没有（侧载的原始文件）就退回首字占位，和演职人员头像一致。
 */
@Composable
private fun DetailPoster(detail: ItemDetail) {
    val wide = detail.type.let { it != null && it in WidePrimaryImageTypes }
    val aspect = if (wide) 16f / 9f else POSTER_ASPECT
    val posterHeight = PosterThumbWidth / aspect
    Box(
        modifier = Modifier
            .width(PosterThumbWidth)
            .height(posterHeight)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val request = rememberJellyfinImage(
            itemId = detail.primaryImageItemId,
            imageType = ImageType.PRIMARY,
            tag = detail.primaryImageTag,
            width = PosterThumbWidth,
            height = posterHeight,
        )
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = detail.name.take(1),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val CastAvatarSize = 64.dp
private val CastCardWidth = 76.dp

/** 头部海报宽度。2:3 时高度 144dp，和两行标题 + meta 差不多齐平。 */
private val PosterThumbWidth = 96.dp
private const val POSTER_ASPECT = 2f / 3f

/** 大图最高占视口的比例：再多就把首屏内容挤没了。 */
private const val BACKDROP_MAX_HEIGHT_FRACTION = 0.42f

/** 播放按钮那一行的最大宽度：横屏下不再横贯全屏。 */
private val ACTION_ROW_MAX_WIDTH = 420.dp

/** 主图是 16:9 截帧的条目类型；其余按 2:3 海报处理。 */
private val WidePrimaryImageTypes = setOf(
    BaseItemKind.EPISODE,
    BaseItemKind.VIDEO,
    BaseItemKind.MUSIC_VIDEO,
    BaseItemKind.TRAILER,
    BaseItemKind.RECORDING,
    BaseItemKind.PROGRAM,
)

/**
 * 演职人员。
 *
 * 横向滚动而不是分页网格：一屏露四个人，"瞄一眼有谁"比"翻完整份名单"更接近实际用法。
 * 头像用圆形：人物照基本都是方形的半身像，套 2:3 海报比例会把人脸裁掉一半。
 */
@Composable
private fun CastRow(people: List<PersonCard>) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionTitle(text = stringResource(R.string.browse_cast))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = people, key = { it.id }, contentType = { "person" }) { person ->
                CastCard(person)
            }
        }
    }
}

@Composable
private fun CastCard(person: PersonCard) {
    Column(
        modifier = Modifier.width(CastCardWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(CastAvatarSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val request = rememberJellyfinImage(
                itemId = person.id,
                imageType = ImageType.PRIMARY,
                tag = person.imageTag,
                width = CastAvatarSize,
                height = CastAvatarSize,
            )
            if (request != null) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // 没有头像的人不少（老片、纪录片）。用名字首字占位：一排相同的灰圈
                // 扫读时完全分不出谁是谁。
                Text(
                    text = person.name.take(1),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = person.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        person.role?.let { role ->
            Text(
                text = role,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Summary(
    detail: ItemDetail,
    hasResume: Boolean,
    collectionCount: Int,
    /** 没有背景大图时改用「海报 + 文字」的头部，见 [DetailBody]。 */
    showPoster: Boolean,
    onPlay: () -> Unit,
    onPlayFromStart: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTogglePlayed: () -> Unit,
    onMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            // 没有大图时这一段就是页面最顶部的内容，得自己让开状态栏和左上角的返回键 ——
            // 返回键是浮在内容上的，不占布局位置。
            .then(if (showPoster) Modifier.statusBarsPadding().padding(top = 56.dp) else Modifier)
            .padding(horizontal = 16.dp),
    ) {
        // 先取好文案再拼 meta：buildList 的 lambda 不是 @Composable，里面不能调
        // stringResource。
        val runtimeText = detail.runTimeTicks?.let { formatRuntime(it) }
        // 单集详情要把「第几季第几集」写出来：标题往往只是一个名字，光看标题不知道
        // 这一集在整部剧里的位置。列表页的集数见 EpisodeRow。
        val episodeLabel = if (detail.type == BaseItemKind.EPISODE) {
            val season = detail.parentIndexNumber
                ?.takeIf { it > 0 }
                ?.let { stringResource(R.string.browse_season_number, it) }
            val episode = detail.indexNumber?.let {
                if (it > 0) {
                    stringResource(R.string.browse_episode_number, it)
                } else {
                    stringResource(R.string.browse_special_episode)
                }
            }
            listOfNotNull(season, episode).joinToString(" · ").takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val collectionText = if (collectionCount > 0) {
            stringResource(R.string.browse_collection_count, collectionCount)
        } else {
            null
        }
        val meta = buildList {
            // 合集优先显示"几部影片"：它的年份/时长在服务端往往是空的，而类型
            // （Genres）会被服务端从子项里聚合出奇怪的结果（例如一整个合集只有
            // "Music"），反而误导。
            collectionText?.let { add(it) }
            episodeLabel?.let { add(it) }
            detail.productionYear?.let { add(it.toString()) }
            if (detail.type != BaseItemKind.SERIES) {
                runtimeText?.let { add(it) }
            }
            detail.officialRating?.let { add(it) }
            if (collectionCount == 0 && detail.genres.isNotEmpty()) {
                add(detail.genres.take(2).joinToString(" / "))
            }
        }

        // 文字块与海报垂直居中对齐：只有一行标题（没有年份/类型）时，底对齐会在海报
        // 右上角留出一大块空白，看起来像"少了半张图"。
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showPoster) {
                DetailPoster(detail = detail)
                Spacer(modifier = Modifier.width(14.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = detail.name,
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (meta.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = meta.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Row(
            // 横屏时整行按钮会被拉到一千多像素宽，"播放"变成一个横贯全屏的色块。
            // 给一个上限，让它保持"一个按钮"的视觉重量（竖屏本来也没到这条线）。
            // 顺序不能反：widthIn 必须先于 fillMaxWidth，否则父约束已经是"精确等于可用宽度"，
            // 再收窄会被 incoming 的下限顶回来，等于没设。
            modifier = Modifier
                .widthIn(max = ACTION_ROW_MAX_WIDTH)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onPlay,
                modifier = Modifier
                    .weight(1f)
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
            // 收藏/已看的图标本身就是状态（实心 = 已收藏/已看）。不再加文字：主操作
            // 只有一个"播放"，旁边并排三个同宽的按钮会把主次抹平。
            FilledTonalIconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = if (detail.favorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = stringResource(
                        if (detail.favorite) R.string.browse_unfavorite else R.string.browse_favorite,
                    ),
                )
            }
            FilledTonalIconButton(
                onClick = onTogglePlayed,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = if (detail.played) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                    contentDescription = stringResource(
                        if (detail.played) R.string.browse_mark_unplayed else R.string.browse_mark_played,
                    ),
                )
            }
            // 「更多」：老版把整屏动作放在长按菜单里，新版给一个可见入口，
            // 单集行同样支持长按打开同一套动作。
            FilledTonalIconButton(
                onClick = onMore,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.MoreVert,
                    contentDescription = stringResource(R.string.item_actions_more),
                )
            }
        }

        // 「从头播放」只在真有进度、且这个条目自己能播时出现：没有进度时主按钮
        // 本来就是从头播，多摆一个同义按钮只会让人以为两者不同；剧集（series）
        // 本身没有可播的流，从头播要先选一集，交给主按钮的选集逻辑。
        if (hasResume && detail.type != BaseItemKind.SERIES && detail.type != BaseItemKind.SEASON) {
            TextButton(
                onClick = onPlayFromStart,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(text = stringResource(R.string.browse_play_from_start))
            }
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

private const val COLLECTION_COLUMNS = 3

/**
 * 合集内容。
 *
 * 用网格而不是 [EpisodeRow]：合集里装的是电影，海报是 2:3 的；套用剧集的 16:9
 * 缩略图行会把海报裁成一条。
 *
 * 行内分块（chunked）而不是嵌套 LazyVerticalGrid：外层是 LazyColumn，同方向嵌套
 * 滚动容器会直接抛异常。合集条目数量有限，一次性组合没有性能问题。
 */
@Composable
private fun CollectionSection(
    items: List<MediaCardItem>,
    onItemClick: (MediaCardItem) -> Unit,
) {
    Column(modifier = Modifier.padding(top = 4.dp)) {
        SectionTitle(text = stringResource(R.string.browse_collection_items))
        items.chunked(COLLECTION_COLUMNS).forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { item ->
                    BoxWithConstraints(modifier = Modifier.weight(1f)) {
                        MediaCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            width = maxWidth,
                            fillWidth = true,
                            shape = ArtworkShape.POSTER,
                        )
                    }
                }
                // 末行不满时补空位：不补的话最后一张会占满整行宽度，比其它卡大一倍。
                repeat(COLLECTION_COLUMNS - row.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * 季的显示名。
 *
 * 服务端的季名不跟随 App 语言（中文界面里常出现 "Season 2"），有正片季号时一律用
 * 本地化的「第 N 季」；特别篇（index 0）没有正片编号，只能用服务端给的名字。
 * 季选择器和集列表标题共用这一处，避免两边一个写中文一个写英文。
 */
@Composable
private fun seasonTitle(season: SeasonSummary): String {
    val number = season.indexNumber
    return if (number != null && number > 0) {
        stringResource(R.string.browse_season_number, number)
    } else {
        season.name
    }
}

@Composable
private fun SeasonRow(
    seasons: List<SeasonSummary>,
    selectedSeasonId: UUID?,
    onSeasonSelected: (UUID) -> Unit,
) {
    // 单季不画选择器：只有一个 chip 且点了没反应，看起来像坏掉的控件。
    // 代价是季信息不能只靠这里 —— 集列表标题（「剧集 · 第 2 季」）必须写出来。
    if (seasons.size <= 1) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items = seasons, key = { it.id }) { season ->
            FilterChip(
                selected = season.id == selectedSeasonId,
                onClick = { onSeasonSelected(season.id) },
                label = { Text(text = seasonTitle(season)) },
            )
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: MediaCardItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    // 长按打开的是"这一集的管理菜单"，不是普通点击的连带动作：给一次触觉反馈，
    // 用户才知道自己压住的是整行而不是误触了播放。
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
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
            // 集数单独一行：只显示标题时，一屏十集全是名字，看不出看到第几集了。
            episode.indexNumber?.let { number ->
                Text(
                    text = if (number > 0) {
                        stringResource(R.string.browse_episode_number, number)
                    } else {
                        stringResource(R.string.browse_special_episode)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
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
