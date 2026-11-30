package org.jellyfin.mobile.data.item

import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.BaseItemPerson
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

/**
 * 卡片、行、网格需要的最小字段集。
 *
 * 刻意不把 [BaseItemDto] 直接交给 Compose：列表页只该看到"能画出来的东西"，
 * 图片取哪一张、副标题怎么拼这类判断集中在这里，页面里就不会各写一套、各错一处。
 */
data class MediaCardItem(
    val id: UUID,
    val name: String,
    val subtitle: String?,
    val type: BaseItemKind?,
    /** 图片实际所属的条目：剧集常常没有自己的主图，要回退到剧集（series）的。 */
    val imageItemId: UUID,
    val imageType: ImageType,
    val imageTag: String?,
    /**
     * 16:9 卡片要用的横图（Thumb / Backdrop / 剧集自己的截图）。
     *
     * 为空时回退到上面的主图，由客户端裁成 16:9。把候选图放在这里而不是在 Compose 里
     * 翻字段，是为了「一张卡用哪张图」只有一处判断。
     */
    val landscapeImage: CardImage? = null,
    val played: Boolean,
    val resumeTicks: Long,
    val durationTicks: Long?,
    val playedPercentage: Double?,
)

/**
 * 卡片外框比例：海报 2:3，剧集缩略图 16:9。
 *
 * 同一屏里绝不能混用两种比例：网格行高会被 2:3 的卡撑高，16:9 的卡下面留一大片
 * 空白（继续观看「全部」页曾经就是这样）。所以比例只由页面整屏指定，`MediaCard`
 * 的 shape 是必填参数；数据模型里刻意不再保存「这张卡自己是什么形状」—— 存了就会有
 * 页面拿它当默认值，混排迟早回来。
 */
enum class ArtworkShape { POSTER, THUMB }

/**
 * 海报墙里的「作品层」类型。
 *
 * 单集（EPISODE）和季（SEASON）不属于这一层：它们和 Series / Movie 并排时，既有
 * 16:9 截图又有 2:3 海报，语义上也变成「一部剧」和「这一集」挤在同一屏。服务端下推
 * 类型与仓库层兜底过滤共用这一个集合，避免两处各写一份、各漏一个。
 */
internal val topLevelItemTypes: Set<BaseItemKind> = setOf(
    BaseItemKind.MOVIE,
    BaseItemKind.SERIES,
    BaseItemKind.BOX_SET,
    BaseItemKind.PLAYLIST,
    BaseItemKind.MUSIC_VIDEO,
    BaseItemKind.VIDEO,
)

/** 收藏例外：单集也能被收藏，排除掉会让「我明明收藏了」变成找不到。 */
internal val favoriteItemTypes: Set<BaseItemKind> = topLevelItemTypes + BaseItemKind.EPISODE

/** 「最近添加」只展示作品本身；新加的一集或一季不该变成一张独立卡片。 */
internal val latestItemTypes: Set<BaseItemKind> = setOf(BaseItemKind.MOVIE, BaseItemKind.SERIES)

/**
 * 仓库层兜底：服务端版本或反代忽略 includeItemTypes 时，界面也不能跟着混排。
 * type 为空先保留 —— 插件条目可能不带类型，宁可多显示一张海报，也不要误删作品。
 */
internal fun List<MediaCardItem>.topLevelOnly(): List<MediaCardItem> =
    filter { it.type == null || it.type in topLevelItemTypes }

/** 一张图在服务端的位置。横卡优先用真正的横图，避免把竖海报裁成一条。 */
data class CardImage(
    val itemId: UUID,
    val type: ImageType,
    val tag: String?,
)

/** 媒体库（用户视图）。 */
data class LibraryView(
    val id: UUID,
    val name: String,
    val collectionType: CollectionType?,
    val imageTag: String?,
)

/**
 * 原生首页是否支持这个库。
 *
 * 音乐、书籍、照片在 v1 没有对应页面，放进首页就是"一排点不开的入口"。首页和设置页
 * 都按这一条判断，避免设置里能关掉一个首页根本没画出来的库。
 */
fun LibraryView.isSupportedOnHome(): Boolean = when (collectionType) {
    CollectionType.MOVIES,
    CollectionType.TVSHOWS,
    CollectionType.BOXSETS,
    CollectionType.HOMEVIDEOS,
    CollectionType.MUSICVIDEOS,
    null,
    -> true

    else -> false
}

/** 季选择器只需要这三个字段。 */
data class SeasonSummary(
    val id: UUID,
    val name: String,
    val indexNumber: Int?,
)

/**
 * 演职人员的一条。
 *
 * 只留画得出来的字段：详情页要的是"头像 + 名字 + 角色"，服务器返回的 `PersonKind`
 * （导演/编剧/嘉宾……）在这一版不参与排版，等真要做"按工种分组"时再加。
 */
data class PersonCard(
    val id: UUID,
    val name: String,
    val role: String?,
    val imageTag: String?,
)

/**
 * 详情页用到的完整字段。字段数比卡片多，但仍然是一个扁平结构 —— 详情页只有一块，
 * 没有复用列表模型的需要，硬套 [MediaCardItem] 反而要写一堆"这里为空那里不为空"。
 */
data class ItemDetail(
    val id: UUID,
    val name: String,
    val type: BaseItemKind?,
    val overview: String?,
    val tagline: String?,
    val productionYear: Int?,
    val officialRating: String?,
    val communityRating: Float?,
    val runTimeTicks: Long?,
    val genres: List<String>,
    val primaryImageItemId: UUID,
    val primaryImageTag: String?,
    val backdropItemId: UUID,
    val backdropTag: String?,
    val logoTag: String?,
    val played: Boolean,
    val favorite: Boolean,
    val resumeTicks: Long,
    val seriesId: UUID?,
    val seasonId: UUID?,
    val seriesName: String?,
    val seasonName: String?,
    val indexNumber: Int?,
    val parentIndexNumber: Int?,
)

fun BaseItemDto.toLibraryView(): LibraryView = LibraryView(
    id = id,
    name = name.orEmpty(),
    collectionType = collectionType,
    imageTag = imageTags?.get(ImageType.PRIMARY),
)

/**
 * 人物条目。
 *
 * 角色名（`role`）经常是空的 —— 纪录片、音乐视频尤其如此；空串当 null 处理，
 * 界面上就不会出现一条只有省略号的第二行。
 */
fun BaseItemPerson.toCard(id: UUID): PersonCard = PersonCard(
    id = id,
    name = name.orEmpty(),
    role = role?.takeIf { it.isNotBlank() },
    imageTag = primaryImageTag,
)

/**
 * 库的 collectionType 决定网格里该出现什么。
 *
 * 服务端的 `Items?parentId=<库>&recursive=true` 不带类型时会把单集（episode）、季（season）
 * 一起返回来 —— 电视库的网格会变成"剧集和海量单集混排"，看起来像重复内容。
 * 所以按库类型收窄，而不是用一套通用类型集。
 */
fun libraryItemTypesFor(collectionType: CollectionType?): Set<BaseItemKind> = when (collectionType) {
    CollectionType.MOVIES -> setOf(BaseItemKind.MOVIE)
    CollectionType.TVSHOWS -> setOf(BaseItemKind.SERIES)
    CollectionType.BOXSETS -> setOf(BaseItemKind.BOX_SET)
    CollectionType.PLAYLISTS -> setOf(BaseItemKind.PLAYLIST)
    CollectionType.MUSICVIDEOS -> setOf(BaseItemKind.MUSIC_VIDEO)
    CollectionType.HOMEVIDEOS -> setOf(BaseItemKind.VIDEO, BaseItemKind.FOLDER)
    // 混合库、插件库（collectionType 为空）只能用兜底集：宁可多显示，
    // 也不要因为猜错类型让整个库变成空页。
    else -> defaultLibraryItemTypes
}

internal val defaultLibraryItemTypes = setOf(
    BaseItemKind.MOVIE,
    BaseItemKind.SERIES,
    BaseItemKind.BOX_SET,
    BaseItemKind.PLAYLIST,
    BaseItemKind.MUSIC_VIDEO,
    BaseItemKind.VIDEO,
    BaseItemKind.FOLDER,
    BaseItemKind.COLLECTION_FOLDER,
)

fun BaseItemDto.toCard(): MediaCardItem {
    val ownPrimaryTag = imageTags?.get(ImageType.PRIMARY)
    // 剧集（episode）通常只有截图，没有竖版海报。没有自己的主图就回退到所属剧集，
    // 否则"接下来"那一行会出现一排灰块。
    val seriesTag = seriesPrimaryImageTag
    val tag = ownPrimaryTag ?: seriesTag
    val imageItemId = if (ownPrimaryTag != null) id else seriesId ?: id
    val isEpisode = type == BaseItemKind.EPISODE
    val thumbTag = imageTags?.get(ImageType.THUMB)
    val ownBackdropTag = backdropImageTags?.firstOrNull()
    val parentBackdropTag = parentBackdropImageTags?.firstOrNull()
    // 剧集自己的 Primary 就是 16:9 截图，别让剧集的 backdrop 把它顶掉 ——
    // 继续观看要看到的是「这一集」的画面。电影/特别篇没有截图时才依次找横图。
    val landscapeImage = when {
        isEpisode && ownPrimaryTag != null -> CardImage(id, ImageType.PRIMARY, ownPrimaryTag)
        thumbTag != null -> CardImage(id, ImageType.THUMB, thumbTag)
        ownBackdropTag != null -> CardImage(id, ImageType.BACKDROP, ownBackdropTag)
        parentBackdropTag != null ->
            CardImage(parentBackdropItemId ?: seriesId ?: id, ImageType.BACKDROP, parentBackdropTag)
        else -> null
    }

    val user = userData
    return MediaCardItem(
        id = id,
        name = name.orEmpty(),
        subtitle = subtitleFor(isEpisode),
        type = type,
        imageItemId = imageItemId,
        imageType = ImageType.PRIMARY,
        imageTag = tag,
        landscapeImage = landscapeImage,
        played = user?.played ?: false,
        resumeTicks = user?.playbackPositionTicks ?: 0L,
        durationTicks = runTimeTicks,
        playedPercentage = user?.playedPercentage,
    )
}

private fun BaseItemDto.subtitleFor(isEpisode: Boolean): String? = when {
    isEpisode -> {
        val number = buildString {
            if (parentIndexNumber != null) append("S").append(parentIndexNumber)
            if (indexNumber != null) {
                if (isNotEmpty()) append(" ")
                append("E").append(indexNumber)
            }
        }.trim()
        when {
            number.isNotEmpty() && seriesName != null -> "$number · $seriesName"
            seriesName != null -> seriesName
            number.isNotEmpty() -> number
            else -> productionYear?.toString()
        }
    }

    // 合集、播放列表这类没有年份的，用子项数量代替副标题，比一行空白有用。
    productionYear != null -> productionYear.toString()
    childCount != null -> "$childCount 项"
    else -> null
}

fun BaseItemDto.toDetail(): ItemDetail {
    val ownPrimary = imageTags?.get(ImageType.PRIMARY)
    val ownBackdrop = backdropImageTags?.firstOrNull()
    // 剧集的背景图基本都挂在所属剧集（series）上；自己不带的必须往上找一层。
    val backdropItemId = if (ownBackdrop != null) id else parentBackdropItemId ?: id
    val backdropTag = ownBackdrop ?: parentBackdropImageTags?.firstOrNull()

    return ItemDetail(
        id = id,
        name = name.orEmpty(),
        type = type,
        overview = overview,
        tagline = taglines?.firstOrNull(),
        productionYear = productionYear,
        officialRating = officialRating,
        communityRating = communityRating,
        runTimeTicks = runTimeTicks,
        genres = genres.orEmpty(),
        primaryImageItemId = if (ownPrimary != null) id else seriesId ?: id,
        primaryImageTag = ownPrimary ?: seriesPrimaryImageTag,
        backdropItemId = backdropItemId,
        backdropTag = backdropTag,
        logoTag = imageTags?.get(ImageType.LOGO),
        played = userData?.played ?: false,
        favorite = userData?.isFavorite ?: false,
        resumeTicks = userData?.playbackPositionTicks ?: 0L,
        seriesId = seriesId,
        seasonId = seasonId,
        seriesName = seriesName,
        seasonName = seasonName,
        indexNumber = indexNumber,
        parentIndexNumber = parentIndexNumber,
    )
}
