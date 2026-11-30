package org.jellyfin.mobile.ui.screens.browse

import org.jellyfin.mobile.data.item.MediaCardItem

/**
 * 一个可分页的条目列表状态。
 *
 * 媒体库网格、继续观看的"全部"页用的是同一套：它们的差别只在"向谁要下一页"，
 * 加载/重试/到底的界面语义完全一致，没必要各写一份。
 */
data class BrowseContent(
    val items: List<MediaCardItem>,
    val totalCount: Int,
    val loadingMore: Boolean,
    val endReached: Boolean,
)

sealed interface BrowseUiState {
    data object Loading : BrowseUiState
    data object Error : BrowseUiState
    data class Content(val content: BrowseContent) : BrowseUiState
}
