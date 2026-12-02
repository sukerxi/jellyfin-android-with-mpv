package org.jellyfin.mobile.ui.screens.detail.actions

import org.jellyfin.mobile.data.item.ActionPermissions
import org.jellyfin.mobile.data.item.ActionTarget
import org.jellyfin.mobile.data.item.ItemImage
import org.jellyfin.mobile.data.item.ItemMediaInfo
import org.jellyfin.mobile.data.item.MetadataDraft
import org.jellyfin.mobile.data.item.NamedOption
import org.jellyfin.mobile.data.item.RemoteSubtitleOption
import org.jellyfin.mobile.data.item.SubtitleTrack
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType

/** 「更多」菜单里的长内容面板。都放在同一个 ModalBottomSheet 里，互斥显示。 */
enum class ItemActionPanel {
    ACTIONS,
    METADATA,
    IMAGES,
    SUBTITLES,
    MEDIA_INFO,
}

/** 需要确认或选择的小对话框。 */
enum class ItemActionDialog {
    ADD_TO_COLLECTION,
    ADD_TO_PLAYLIST,
    DELETE,
    REFRESH,
}

/**
 * 菜单外壳的状态：谁被选中、当前在哪个面板、权限、以及对话框要用的选项。
 *
 * 每个面板的数据不在这里：它们各自有独立的 [MetadataEditorState] 之类，面板只订阅自己
 * 那一份。否则字幕搜索每敲一个字，动作列表和元数据表单都要跟着重组。
 */
data class ItemActionsUiState(
    val target: ActionTarget? = null,
    val panel: ItemActionPanel? = null,
    val dialog: ItemActionDialog? = null,
    val permissions: ActionPermissions = ActionPermissions(),
    val permissionsLoaded: Boolean = false,
    /** 菜单级动作（删除、刷新、建集合）正在进行，对话框按钮据此禁用。 */
    val busy: Boolean = false,
    val options: List<NamedOption> = emptyList(),
    val optionsLoading: Boolean = false,
)

/** 一次性结果。文案留在页面里，ViewModel 只给资源 id 与占位参数。 */
sealed interface ItemActionEvent {
    data class Message(val textRes: Int, val arg: String? = null) : ItemActionEvent

    /** 串流地址已生成，由页面写进剪贴板。 */
    data class Copied(val url: String) : ItemActionEvent

    /** 条目已被删除，页面需要退出详情。 */
    data class Deleted(val name: String) : ItemActionEvent

    /** 条目的元数据/图片/字幕变了，页面要重新拉一次详情。 */
    data object Changed : ItemActionEvent
}

/**
 * 元数据面板。`draft` 同时是"服务端当前值"，用来判断有没有真的改过。
 *
 * [type] 只影响显示哪些字段：时长与结束日期只有剧集能改（服务端也只在剧集上接受它们），
 * 电影上摆出来就是个改不动的输入框。
 */
data class MetadataEditorState(
    val loading: Boolean = false,
    val draft: MetadataDraft? = null,
    val saving: Boolean = false,
    val type: BaseItemKind? = null,
)

/** 图片面板。[pendingType] 让加载圈只出现在正在上传的那一行。 */
data class ImageEditorState(
    val loading: Boolean = false,
    val images: List<ItemImage> = emptyList(),
    val busy: Boolean = false,
    val pendingType: ImageType? = null,
)

/** 字幕面板。 */
data class SubtitleEditorState(
    val loading: Boolean = false,
    val tracks: List<SubtitleTrack> = emptyList(),
    val remoteResults: List<RemoteSubtitleOption> = emptyList(),
    /** 搜过一次之后才显示「没有找到字幕」：没搜过时那行字是误导。 */
    val remoteSearched: Boolean = false,
    val searching: Boolean = false,
    val busy: Boolean = false,
)

/** 媒体信息面板：只读，没有 busy。 */
data class MediaInfoEditorState(
    val loading: Boolean = false,
    val info: ItemMediaInfo? = null,
)
