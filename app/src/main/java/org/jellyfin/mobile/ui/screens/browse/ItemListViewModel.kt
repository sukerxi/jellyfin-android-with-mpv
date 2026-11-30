package org.jellyfin.mobile.ui.screens.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.data.item.ItemPage
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.playlist.PlaylistRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

/**
 * 可分页条目列表的种类。
 *
 * 继续观看、接下来来自首页的行；收藏来自「我的」—— 三者都是"一个平铺的条目网格"，
 * 差别只在数据源，所以共用同一个页面和状态机。
 *
 * 剧库的"最近添加"不在这里：`/Latest` 只接受 `limit`，翻页无从谈起，那一行的
 * "全部"直接进媒体库网格。
 */
enum class ItemListKind {
    RESUME,
    NEXT_UP,
    FAVORITES,

    /**
     * 账号下的全部播放列表。
     *
     * 入口在「我的」，数据源在 [PlaylistRepository] —— 但页面形态和收藏完全一样
     * （一行一张卡、可翻页），所以复用同一个屏幕和状态机，只有取数走不同的仓库。
     */
    PLAYLISTS,
    ;

    companion object {
        fun fromName(name: String?): ItemListKind? = entries.firstOrNull { it.name == name }
    }
}

class ItemListViewModel : ViewModel(), KoinComponent {
    private val repository: ItemRepository by inject()
    private val playlistRepository: PlaylistRepository by inject()

    private val _state = MutableStateFlow<BrowseUiState>(BrowseUiState.Loading)
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    private var kind: ItemListKind? = null
    private var nextStartIndex = 0
    private var inFlight = false

    /** 重载代数：翻页途中换了 kind 时，旧响应直接丢弃。 */
    private var generation = 0

    fun load(kind: ItemListKind) {
        if (this.kind == kind && _state.value is BrowseUiState.Content) return
        this.kind = kind
        reload()
    }

    fun reload() {
        val kind = kind ?: return
        val gen = ++generation
        nextStartIndex = 0
        inFlight = true
        viewModelScope.launch {
            _state.value = BrowseUiState.Loading
            try {
                val page = fetch(kind, startIndex = 0)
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
                Timber.e(e, "Failed to load $kind")
                _state.value = BrowseUiState.Error
            }
        }
    }

    /**
     * 从详情页返回时重拉第一页。
     *
     * 收藏页尤其需要：详情页可以取消收藏，不重拉的话刚取消的条目还留在"我的收藏"里。
     * 重拉会重置分页偏移 —— 列表内容变了，旧的偏移不再对应同一条目。
     */
    fun refreshSilently() {
        val kind = kind ?: return
        if (_state.value !is BrowseUiState.Content) return
        val gen = generation
        inFlight = true
        viewModelScope.launch {
            try {
                val page = fetch(kind, startIndex = 0)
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
                Timber.w(e, "Silent refresh of $kind failed")
            }
        }
    }

    fun loadMore() {
        val current = _state.value as? BrowseUiState.Content ?: return
        if (inFlight || current.content.endReached) return
        val kind = kind ?: return
        val gen = generation
        val before = current.content
        inFlight = true
        _state.value = current.copy(content = before.copy(loadingMore = true))
        viewModelScope.launch {
            try {
                val page = fetch(kind, startIndex = nextStartIndex)
                if (gen != generation) return@launch
                val merged = before.items + page.items
                nextStartIndex = page.nextStartIndex
                inFlight = false
                _state.value = BrowseUiState.Content(
                    BrowseContent(
                        items = merged,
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
                Timber.w(e, "Failed to load more of $kind")
                // 追加失败保留已有内容，收起"加载中"，滚动到底会再试。
                _state.value = BrowseUiState.Content(before.copy(loadingMore = false))
            }
        }
    }

    private suspend fun fetch(kind: ItemListKind, startIndex: Int): ItemPage = when (kind) {
        ItemListKind.RESUME -> repository.getResumePage(startIndex = startIndex, limit = PAGE_SIZE)
        ItemListKind.NEXT_UP -> repository.getNextUpPage(startIndex = startIndex, limit = PAGE_SIZE)
        ItemListKind.FAVORITES -> repository.getFavoritesPage(startIndex = startIndex, limit = PAGE_SIZE)
        ItemListKind.PLAYLISTS ->
            playlistRepository.getPlaylists(startIndex = startIndex, limit = PAGE_SIZE)
    }

    private companion object {
        const val PAGE_SIZE = 60
    }
}
