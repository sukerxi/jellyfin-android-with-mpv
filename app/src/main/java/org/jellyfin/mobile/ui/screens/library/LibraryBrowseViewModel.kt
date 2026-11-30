package org.jellyfin.mobile.ui.screens.library

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.item.libraryItemTypesFor
import org.jellyfin.mobile.ui.screens.browse.BrowseContent
import org.jellyfin.mobile.ui.screens.browse.BrowseUiState
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.ItemSortBy
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.util.UUID

/** 排序方式。顺序即菜单顺序：最常用的排在最前。 */
enum class LibrarySort(
    val sortBy: ItemSortBy,
    @StringRes val labelRes: Int,
) {
    NAME(ItemSortBy.SORT_NAME, R.string.browse_sort_name),
    DATE_ADDED(ItemSortBy.DATE_CREATED, R.string.browse_sort_date_added),
    YEAR(ItemSortBy.PRODUCTION_YEAR, R.string.browse_sort_year),
    RATING(ItemSortBy.COMMUNITY_RATING, R.string.browse_sort_rating),
}

/**
 * 媒体库网格。
 *
 * 分页是手写的：本地 Gradle 缓存里没有 Paging3，为一个"offset/limit 完全由服务端算好"
 * 的接口引一整套 Paging 反而是负担。这里只需要三件事 —— 记住已载入条数、别重复请求、
 * 排序变化时丢弃旧响应。
 */
class LibraryBrowseViewModel : ViewModel(), KoinComponent {
    private val repository: ItemRepository by inject()

    private val _state = MutableStateFlow<BrowseUiState>(BrowseUiState.Loading)
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    private val _sort = MutableStateFlow(LibrarySort.NAME)
    val sort: StateFlow<LibrarySort> = _sort.asStateFlow()

    private val _ascending = MutableStateFlow(true)
    val ascending: StateFlow<Boolean> = _ascending.asStateFlow()

    private var libraryId: UUID? = null
    private var collectionType: CollectionType? = null
    private var loadedCount = 0
    private var inFlight = false

    /**
     * 每次重载递增。排序切换时旧请求可能后到，不认这一代的响应一律丢弃 ——
     * 否则"切成年份排序"之后会先闪一下名称排序的结果。
     */
    private var generation = 0

    fun load(libraryId: UUID, collectionType: CollectionType?) {
        // 同一个库重新组合（旋转、返回）不重载：列表已经在内存里。
        if (this.libraryId == libraryId && _state.value is BrowseUiState.Content) return
        this.libraryId = libraryId
        this.collectionType = collectionType
        reload()
    }

    fun setSort(sort: LibrarySort) {
        if (_sort.value == sort) return
        _sort.value = sort
        reload()
    }

    fun toggleDirection() {
        _ascending.value = !_ascending.value
        reload()
    }

    fun reload() {
        val id = libraryId ?: return
        val gen = ++generation
        loadedCount = 0
        inFlight = true
        viewModelScope.launch {
            _state.value = BrowseUiState.Loading
            try {
                val page = fetch(id, startIndex = 0)
                if (gen != generation) return@launch
                loadedCount = page.items.size
                inFlight = false
                _state.value = BrowseUiState.Content(
                    BrowseContent(
                        items = page.items,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        endReached = page.items.isEmpty() || loadedCount >= page.totalCount,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                inFlight = false
                Timber.e(e, "Failed to load library $id")
                _state.value = BrowseUiState.Error
            }
        }
    }

    /**
     * 从详情页返回时静默重拉第一页。
     *
     * 详情页可以改三样东西：收藏、已看、续播位置 —— 网格里的进度条和已看标记都读这些
     * 字段。重拉会重置分页（loadedCount 归零），因为服务端排序可能在"已看"变化后
     * 也变了，继续用旧偏移拼接会错位。
     */
    fun refreshSilently() {
        val id = libraryId ?: return
        if (_state.value !is BrowseUiState.Content) return
        val gen = generation
        inFlight = true
        viewModelScope.launch {
            try {
                val page = fetch(id, startIndex = 0)
                if (gen != generation) return@launch
                loadedCount = page.items.size
                inFlight = false
                _state.value = BrowseUiState.Content(
                    BrowseContent(
                        items = page.items,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        endReached = page.items.isEmpty() || loadedCount >= page.totalCount,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                inFlight = false
                // 失败保留现有列表：用户滚到一半的位置和已加载的内容都比"重来一次"值钱。
                Timber.w(e, "Silent refresh of library $id failed")
            }
        }
    }

    fun loadMore() {
        val current = _state.value as? BrowseUiState.Content ?: return
        if (inFlight || current.content.endReached) return
        val id = libraryId ?: return
        val gen = generation
        val before = current.content
        inFlight = true
        _state.value = current.copy(content = before.copy(loadingMore = true))
        viewModelScope.launch {
            try {
                val page = fetch(id, startIndex = loadedCount)
                if (gen != generation) return@launch
                val merged = before.items + page.items
                loadedCount = merged.size
                inFlight = false
                _state.value = BrowseUiState.Content(
                    BrowseContent(
                        items = merged,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        // 服务端提前返回空页也要认：条数对不上时靠它兜底，否则会一直请求。
                        endReached = page.items.isEmpty() || merged.size >= page.totalCount,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                inFlight = false
                Timber.w(e, "Failed to load more of library $id")
                // 追加失败不清空已有内容，只把"加载中"收掉，滚动到底会再试一次。
                _state.value = BrowseUiState.Content(before.copy(loadingMore = false))
            }
        }
    }

    private suspend fun fetch(id: UUID, startIndex: Int) = repository.getLibraryItems(
        libraryId = id,
        startIndex = startIndex,
        limit = PAGE_SIZE,
        types = libraryItemTypesFor(collectionType),
        sortBy = _sort.value.sortBy,
        descending = !_ascending.value,
    )

    private companion object {
        /** 一屏大约 12 张海报，60 条足够撑过三次甩动，又不会让首屏等太久。 */
        const val PAGE_SIZE = 60
    }
}
