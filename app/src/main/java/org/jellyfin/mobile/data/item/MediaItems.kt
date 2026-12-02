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
    /**
     * 海报墙（2:3）里优先用的图。
     *
     * 对齐 jellyfin-web 的 `preferParentPoster`：「最近添加」会返回新加的某一集 / 某一季，
     * 它们在海报墙里该显示所属剧集的竖海报，而不是把这一集的 16:9 截图裁成竖条。
     * 继续观看那种横卡不用它 —— 那里要的就是「这一集」的画面。
     */
    val posterImage: CardImage? = null,
    val played: Boolean,
    val resumeTicks: Long,
    val durationTicks: Long?,
    val playedPercentage: Double?,
    /**
     * 集数 / 季数。
     *
     * 详情页的剧集列表需要「第 N 集」这一行：只靠标题时，用户看不出这一集在季里的
     * 位置（服务端的集标题往往只是「界线与高墙」这种名字）。卡片副标题里虽然拼过
     * 「S1 E3」，但那是给列表页用的，详情页每行都重复剧名只是噪音。
     */
    val indexNumber: Int? = null,
    val parentIndexNumber: Int? = null,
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

/** 一张图在服务端的位置：横卡用横图、海报墙用剧集海报，避免把图硬裁成另一种比例。 */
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
    // 「最近添加」里混着新加的单集和季。海报墙沿用 web 的 preferParentPoster：显示
    // 所属剧集的竖海报，标题仍保留「第 9 集 / S2 E9 · 剧名」，既不撑乱行高也不丢信息。
    val isSeriesChild = isEpisode || type == BaseItemKind.SEASON
    // seriesId 是 SDK（另一个模块）的属性，编译器不允许对跨模块属性做 smart cast，
    // 先取到局部值再用。
    val parentSeriesId = seriesId
    val posterImage = if (isSeriesChild && parentSeriesId != null && seriesTag != null) {
        CardImage(parentSeriesId, ImageType.PRIMARY, seriesTag)
    } else {
        null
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
        posterImage = posterImage,
        played = user?.played ?: false,
        resumeTicks = user?.playbackPositionTicks ?: 0L,
        durationTicks = runTimeTicks,
        playedPercentage = user?.playedPercentage,
        indexNumber = indexNumber,
        parentIndexNumber = parentIndexNumber,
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
