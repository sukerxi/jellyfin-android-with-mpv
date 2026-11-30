package org.jellyfin.mobile.data.item

import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.request.GetResumeItemsRequest
import java.util.UUID

/**
 * 能直接交给播放器的条目类型。
 *
 * 只列"本身就有媒体源"的：电影、单集、普通视频、音乐视频、预告片、录像。剧集
 * （Series）、季（Season）、合集（BoxSet）、文件夹只是容器，点开没有可播的东西。
 * 录像（Recording）也要收：它同样是 `MediaType.Video` 的实体文件，只是来源是
 * 电视卡而不是媒体库。
 */
internal val playableVideoKinds: Set<BaseItemKind> = setOf(
    BaseItemKind.MOVIE,
    BaseItemKind.EPISODE,
    BaseItemKind.VIDEO,
    BaseItemKind.MUSIC_VIDEO,
    BaseItemKind.TRAILER,
    BaseItemKind.RECORDING,
)

/**
 * 服务端侧的类型收窄。
 *
 * Jellyfin 的 `MediaTypes=Video` 与 [playableVideoKinds] 是同一组：电影、单集、
 * 普通视频、音乐视频、预告片、录像。所有"点开就该开始播"的查询都该带上它。
 */
internal val playableVideoMediaTypes: Set<MediaType> = setOf(MediaType.VIDEO)

/**
 * 只保留能直接播的条目。
 *
 * 为什么请求侧带了类型还要再筛一遍：`/Items/Resume` 会把 Series / Season 也算成
 * "有进度"——服务端用子项汇总出 `PlayedPercentage`，于是"继续观看"里混进一排
 * 点开没得播的合集（页面上表现为没有集数、副标题只有年份的卡）。请求参数是主闸，
 * 这里是兜底：老版本服务端、反代或插件忽略了 `MediaTypes` 时，界面也不会跟着错。
 *
 * 放在仓库层而不是各页面的 ViewModel 里，是为了让"能播的才进这两行"只有一份实现，
 * 新加页面不用重新想一遍。
 */
internal fun List<MediaCardItem>.playableVideosOnly(): List<MediaCardItem> =
    filter { card -> card.type?.let(playableVideoKinds::contains) == true }

/**
 * 「继续观看」在这一条基础上再排掉已看完的。
 *
 * 服务端的 `IsResumable` 只看"有没有播放进度"，不看"是否已看"：在详情页点过
 * "标记已看"、或其它客户端标记过之后，残留的 `PlaybackPositionTicks` 会让条目
 * 继续留在列表里 —— 界面上就是一张带着对勾的卡出现在"继续观看"，而"继续观看"
 * 本来就该是"还没看完"的清单。对勾和这个标题是矛盾的，以对勾为准。
 */
internal fun List<MediaCardItem>.resumableOnly(): List<MediaCardItem> =
    playableVideosOnly().filterNot(MediaCardItem::played)

/**
 * 「继续观看」的请求。
 *
 * `mediaTypes` 不能省。不传时 `/Items/Resume` 的 `IsResumable` 只按"有没有播放进度"
 * 筛，Series / Season 这类容器的 `PlayedPercentage` 来自子项，会被一并返回；
 * 分页总数也会跟着虚高，翻到后面全是点不开的卡。
 */
internal fun resumeItemsRequest(
    userId: UUID,
    startIndex: Int,
    limit: Int,
    imageTypes: Set<ImageType>,
): GetResumeItemsRequest = GetResumeItemsRequest(
    userId = userId,
    startIndex = startIndex,
    limit = limit,
    mediaTypes = playableVideoMediaTypes,
    enableUserData = true,
    imageTypeLimit = 1,
    enableImageTypes = imageTypes,
)
