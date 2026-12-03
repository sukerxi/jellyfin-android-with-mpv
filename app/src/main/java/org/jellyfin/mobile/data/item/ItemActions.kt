package org.jellyfin.mobile.data.item

import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

/**
 * 详情页「更多」菜单作用的目标。
 *
 * 只带画菜单需要的字段：条目 id、显示名、类型。类型决定哪些动作可用（剧集没有字幕流、
 * 合集不能塞进另一个合集），这样菜单不用回头去读页面状态。
 */
data class ActionTarget(
    val id: UUID,
    val name: String,
    val type: BaseItemKind?,
)

/**
 * 当前账号能做什么。
 *
 * 由 `/Users/Me` 的 policy 得出：管理类动作（编辑元数据/图片/刷新）只有管理员能发，
 * 删除还允许被单独授权的用户，字幕管理有独立的开关。菜单据此隐藏做不了的动作，
 * 而不是让用户点进去吃一个 403。
 */
data class ActionPermissions(
    val canManageCollections: Boolean = false,
    val canManageSubtitles: Boolean = false,
    val canManageMetadata: Boolean = false,
    val canManageImages: Boolean = false,
    val canDelete: Boolean = false,
    val canDownload: Boolean = true,
)

/** 集合 / 播放列表选择器里的一行。 */
data class NamedOption(
    val id: UUID,
    val name: String,
    val itemCount: Int?,
)

/** 服务器上已有的一张图。 */
data class ItemImage(
    val type: ImageType,
    val index: Int,
    val tag: String?,
    val width: Int?,
    val height: Int?,
    val size: Long,
)

/** 一条字幕轨（内嵌或外挂）。 */
data class SubtitleTrack(
    val index: Int,
    val title: String,
    val language: String?,
    val codec: String?,
    val isExternal: Boolean,
    val isForced: Boolean,
    val isHearingImpaired: Boolean,
)

/** 一条音轨 / 视频轨的展示信息。 */
data class MediaTrack(
    val title: String,
    val details: List<String>,
)

/** 「媒体信息」面板的数据。 */
data class ItemMediaInfo(
    val container: String?,
    val size: Long?,
    val bitrate: Int?,
    val runtimeTicks: Long?,
    val video: List<MediaTrack>,
    val audio: List<MediaTrack>,
    val subtitles: List<SubtitleTrack>,
)

/** 可下载的在线字幕（OpenSubtitles 等提供方返回）。 */
data class RemoteSubtitleOption(
    val id: String,
    val name: String,
    val format: String?,
    val downloadCount: Int?,
)

/** 刷新元数据时给用户的三种粒度。 */
enum class MetadataRefresh {
    /** 只补全空字段。 */
    MISSING,

    /** 重新抓取全部元数据与图片，覆盖现有内容。 */
    FULL,

    /** 只扫描媒体文件信息，不访问元数据提供方。 */
    SCAN,
}

/**
 * 编辑元数据时表单里的可编辑字段。
 *
 * 除了 [lockData] 全部用字符串存：输入框允许"16:"、"-"、"2026-1"这种中间态，解析统一
 * 放到保存那一刻做。中途做类型转换会把光标顶回去，输入体验立刻变差。
 *
 * 字段集合对齐网页版编辑器，但去掉了服务端会静默丢弃的那些：宣传语只留一行
 * （`ItemUpdateController` 只取 `Taglines.FirstOrDefault()`），时长和播放顺序只在剧集上出现
 * （`RunTimeTicks` 只对 `Series` 赋值，`DisplayOrder` 只对 `IHasDisplayOrder` 赋值）。
 */
data class MetadataDraft(
    val name: String,
    val originalTitle: String,
    /** 网页版叫 "Sort title"，服务端字段是 ForcedSortName。 */
    val forcedSortName: String,
    val overview: String,
    val tagline: String,
    val premiereDate: String,
    val endDate: String,
    /** 剧集的剧集排序方式（服务端 DisplayOrder），非剧集恒为空。 */
    val displayOrder: String,
    val productionYear: String,
    val officialRating: String,
    val customRating: String,
    val communityRating: String,
    val criticRating: String,
    val genres: String,
    val tags: String,
    val studios: String,
    val productionLocations: String,
    val runtimeMinutes: String,
    val aspectRatio: String,
    val lockData: Boolean,
)
