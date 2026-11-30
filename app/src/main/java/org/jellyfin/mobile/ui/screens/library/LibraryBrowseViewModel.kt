package org.jellyfin.mobile.ui.screens.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.item.LibraryFilterOptions
import org.jellyfin.mobile.data.item.LibraryFilters
import org.jellyfin.mobile.data.item.libraryItemTypesFor
import org.jellyfin.mobile.ui.screens.browse.BrowseContent
import org.jellyfin.mobile.ui.screens.browse.BrowseUiState
import org.jellyfin.sdk.model.api.CollectionType
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.util.UUID

/**
 * 媒体库网格。
 *
 * 分页是手写的：本地 Gradle 缓存里没有 Paging3，为一个"offset/limit 完全由服务端算好"
 * 的接口引一整套 Paging 反而是负担。这里只需要三件事 —— 记住已载入条数、别重复请求、
 * 排序/筛选变化时丢弃旧响应。
 *
 * 筛选与搜索都下推给服务端（见 `ItemRepository.getLibraryItems`），本地不筛：
 * 分页是服务端切好的，本地再筛会让"第 2 页"变成第 1 页的子集。
 *
 * 排序按库 ID 持久化：ViewModel 随页面销毁重建时把选择读回来，返回再进、杀掉进程
 * 重开都不会退回默认名称排序。
 */
class LibraryBrowseViewModel : ViewModel(), KoinComponent {
    private val repository: ItemRepository by inject()
    private val preferences: AppPreferences by inject()

    private val _state = MutableStateFlow<BrowseUiState>(BrowseUiState.Loading)
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    private val _sort = MutableStateFlow(LibrarySort.NAME)
    val sort: StateFlow<LibrarySort> = _sort.asStateFlow()

    private val _ascending = MutableStateFlow(true)
    val ascending: StateFlow<Boolean> = _ascending.asStateFlow()

    private val _filters = MutableStateFlow(LibraryFilters.NONE)
    val filters: StateFlow<LibraryFilters> = _filters.asStateFlow()

    /**
     * 可选的类型/年份/标签。
     *
     * null 表示"还没查过"。不在进页面时拉：筛选面板是低频入口，为它多打一次
     * `Items/Filters`（大库要扫全表）会拖慢首屏。
     */
    private val _filterOptions = MutableStateFlow<LibraryFilterOptions?>(null)
    val filterOptions: StateFlow<LibraryFilterOptions?> = _filterOptions.asStateFlow()

    private var libraryId: UUID? = null
    private var collectionType: CollectionType? = null
    private var nextStartIndex = 0
    private var inFlight = false

    /** 搜索输入的去抖任务：每敲一个字都请求一次会把服务端打满。 */
    private var searchJob: Job? = null

    /**
     * 每次重载递增。排序/筛选切换时旧请求可能后到，不认这一代的响应一律丢弃 ——
     * 否则"切成年份排序"之后会先闪一下名称排序的结果。
     */
    private var generation = 0

    fun load(libraryId: UUID, collectionType: CollectionType?) {
        // 同一个库重新组合（旋转、返回）不重载：列表已经在内存里。
        if (this.libraryId == libraryId && _state.value is BrowseUiState.Content) return
        val switchedLibrary = this.libraryId != libraryId
        this.libraryId = libraryId
        this.collectionType = collectionType
        if (switchedLibrary) {
            // 排序从 DataStore 按库读回。顺手丢掉上一个库的筛选：否则进 B 库会带着
            // A 库的年份条件，看起来像「这个库是空的」。
            val saved = LibrarySortPreference.fromStored(preferences.librarySort(libraryId))
            _sort.value = saved.sort
            _ascending.value = saved.ascending
            _filters.value = LibraryFilters.NONE
            _filterOptions.value = null
        }
        reload()
    }

    fun setSort(sort: LibrarySort) {
        if (_sort.value == sort) return
        _sort.value = sort
        persistSort()
        reload()
    }

    fun toggleDirection() {
        _ascending.value = !_ascending.value
        persistSort()
        reload()
    }

    private fun persistSort() {
        val id = libraryId ?: return
        preferences.setLibrarySort(id, LibrarySortPreference(_sort.value, _ascending.value).stored)
    }

    /** 面板点"应用"时一次性生效，避免勾一个类型就发一次请求。 */
    fun applyFilters(filters: LibraryFilters) {
        if (_filters.value == filters) return
        _filters.value = filters
        reload()
    }

    fun clearFilters() {
        searchJob?.cancel()
        applyFilters(LibraryFilters.NONE)
    }

    /**
     * 库内搜索。输入即搜，带 350ms 去抖。
     *
     * 关键词与筛选条件叠加：在"2025 年 + 科幻"里搜"沙丘"是合理诉求，
     * 把搜索做成"清空筛选后再搜"反而要多点两次。
     */
    fun setQuery(query: String) {
        if (_filters.value.query == query) return
        _filters.value = _filters.value.copy(query = query)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            reload(showLoading = false)
        }
    }

    /** 首次打开筛选面板时拉选项；失败就当作"这个库没有可选项"，不阻塞筛选面板。 */
    fun loadFilterOptions() {
        val id = libraryId ?: return
        if (_filterOptions.value != null) return
        viewModelScope.launch {
            try {
                _filterOptions.value = repository.getLibraryFilterOptions(
                    libraryId = id,
                    types = libraryItemTypesFor(collectionType),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Failed to load filter options for library $id")
                _filterOptions.value = LibraryFilterOptions()
            }
        }
    }

    fun reload() {
        reload(showLoading = true)
    }

    /**
     * @param showLoading 是否先切到全屏加载态。输入即搜时关掉：每 350ms 闪一次
     *   加载圈比"结果晚半秒出现"更难受；结果回来时直接替换列表。
     */
    private fun reload(showLoading: Boolean) {
        val id = libraryId ?: return
        val gen = ++generation
        val filters = _filters.value
        nextStartIndex = 0
        inFlight = true
        viewModelScope.launch {
            if (showLoading) _state.value = BrowseUiState.Loading
            try {
                val page = fetch(id, startIndex = 0, filters = filters)
                if (gen != generation) return@launch
                nextStartIndex = page.nextStartIndex
                inFlight = false
                _state.value = BrowseUiState.Content(
                    BrowseContent(
                        items = page.items,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        endReached = page.items.isEmpty() || nextStartIndex >= page.totalCount,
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
     * 字段。重拉会重置分页（偏移归零），因为服务端排序可能在"已看"变化后
     * 也变了，继续用旧偏移拼接会错位。
     */
    fun refreshSilently() {
        val id = libraryId ?: return
        if (_state.value !is BrowseUiState.Content) return
        val gen = generation
        val filters = _filters.value
        inFlight = true
        viewModelScope.launch {
            try {
                val page = fetch(id, startIndex = 0, filters = filters)
                if (gen != generation) return@launch
                nextStartIndex = page.nextStartIndex
                inFlight = false
                _state.value = BrowseUiState.Content(
                    BrowseContent(
                        items = page.items,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        endReached = page.items.isEmpty() || nextStartIndex >= page.totalCount,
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
        val filters = _filters.value
        val before = current.content
        inFlight = true
        _state.value = current.copy(content = before.copy(loadingMore = true))
        viewModelScope.launch {
            try {
                val page = fetch(id, startIndex = nextStartIndex, filters = filters)
                if (gen != generation) return@launch
                val merged = before.items + page.items
                nextStartIndex = page.nextStartIndex
                inFlight = false
                _state.value = BrowseUiState.Content(
                    BrowseContent(
                        items = merged,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        // 服务端提前返回空页也要认：条数对不上时靠它兜底，否则会一直请求。
                        endReached = page.items.isEmpty() || nextStartIndex >= page.totalCount,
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

    private suspend fun fetch(id: UUID, startIndex: Int, filters: LibraryFilters) =
        repository.getLibraryItems(
            libraryId = id,
            startIndex = startIndex,
            limit = PAGE_SIZE,
            types = libraryItemTypesFor(collectionType),
            sortBy = _sort.value.sortBy,
            descending = !_ascending.value,
            genres = filters.genres,
            years = filters.years,
            tags = filters.tags,
            played = filters.played,
            searchTerm = filters.query.takeIf { it.isNotBlank() },
        )

    private companion object {
        /** 一屏大约 12 张海报，60 条足够撑过三次甩动，又不会让首屏等太久。 */
        const val PAGE_SIZE = 60

        const val SEARCH_DEBOUNCE_MS = 350L
    }
}
