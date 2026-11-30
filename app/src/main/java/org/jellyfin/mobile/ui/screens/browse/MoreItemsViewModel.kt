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
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

/**
 * 首页横向行的"全部"页数据源。
 *
 * 只有两类：继续观看、接下来。剧库的"最近添加"没有 `startIndex`（服务端接口只给
 * `limit`），翻页无从谈起，所以那一行的"全部"直接进媒体库网格，不在这里。
 */
enum class MoreKind {
    RESUME,
    NEXT_UP,
    ;

    companion object {
        fun fromName(name: String?): MoreKind? = entries.firstOrNull { it.name == name }
    }
}

class MoreItemsViewModel : ViewModel(), KoinComponent {
    private val repository: ItemRepository by inject()

    private val _state = MutableStateFlow<BrowseUiState>(BrowseUiState.Loading)
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    private var kind: MoreKind? = null
    private var loadedCount = 0
    private var inFlight = false

    /** 重载代数：翻页途中换了 kind 时，旧响应直接丢弃。 */
    private var generation = 0

    fun load(kind: MoreKind) {
        if (this.kind == kind && _state.value is BrowseUiState.Content) return
        this.kind = kind
        reload()
    }

    fun reload() {
        val kind = kind ?: return
        val gen = ++generation
        loadedCount = 0
        inFlight = true
        viewModelScope.launch {
            _state.value = BrowseUiState.Loading
            try {
                val page = fetch(kind, startIndex = 0)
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
                Timber.e(e, "Failed to load $kind")
                _state.value = BrowseUiState.Error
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
                val page = fetch(kind, startIndex = loadedCount)
                if (gen != generation) return@launch
                val merged = before.items + page.items
                loadedCount = merged.size
                inFlight = false
                _state.value = BrowseUiState.Content(
                    BrowseContent(
                        items = merged,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        endReached = page.items.isEmpty() || merged.size >= page.totalCount,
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

    private suspend fun fetch(kind: MoreKind, startIndex: Int): ItemPage = when (kind) {
        MoreKind.RESUME -> repository.getResumePage(startIndex = startIndex, limit = PAGE_SIZE)
        MoreKind.NEXT_UP -> repository.getNextUpPage(startIndex = startIndex, limit = PAGE_SIZE)
    }

    private companion object {
        const val PAGE_SIZE = 60
    }
}
