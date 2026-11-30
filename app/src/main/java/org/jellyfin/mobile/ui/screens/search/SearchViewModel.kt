package org.jellyfin.mobile.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.item.MediaCardItem
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

sealed interface SearchUiState {
    /** 还没输入到能搜的长度。 */
    data object Idle : SearchUiState
    data object Loading : SearchUiState
    data class Results(val items: List<MediaCardItem>) : SearchUiState
    data object Error : SearchUiState
}

/**
 * 搜索。
 *
 * 用 `collectLatest` 代替 `debounce` 操作符：新输入进来时旧的协程直接被取消，
 * 连"先 loading 再被取消"的那一次状态跳变都不会发生。本地 coroutines 版本里
 * `debounce` 是否稳定随版本变化，这样写不依赖它。
 */
class SearchViewModel : ViewModel(), KoinComponent {
    private val repository: ItemRepository by inject()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<SearchUiState>(SearchUiState.Idle)
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _query.collectLatest { raw ->
                val term = raw.trim()
                if (term.length < MIN_QUERY_LENGTH) {
                    _state.value = SearchUiState.Idle
                    return@collectLatest
                }
                // 手打一个词会有十几次输入，每敲一个字母就发一次请求既浪费又会让
                // 结果闪烁；等 300ms 没有新输入再发。
                delay(DEBOUNCE_MS)
                _state.value = SearchUiState.Loading
                try {
                    _state.value = SearchUiState.Results(repository.search(term))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Search failed for %s", term)
                    _state.value = SearchUiState.Error
                }
            }
        }
    }

    fun updateQuery(value: String) {
        _query.value = value
    }

    fun retry() {
        // 触发一次重新搜索：collectLatest 只在值变化时重启，先清空再写回同一个词
        // 会让输入框闪一下，所以这里直接改状态并复用当前查询。
        val term = _query.value.trim()
        if (term.length < MIN_QUERY_LENGTH) return
        viewModelScope.launch {
            _state.value = SearchUiState.Loading
            try {
                _state.value = SearchUiState.Results(repository.search(term))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Search retry failed for %s", term)
                _state.value = SearchUiState.Error
            }
        }
    }

    private companion object {
        /** 单字符搜索在中文库里没有意义，还会把整个库捞回来。 */
        const val MIN_QUERY_LENGTH = 2
        const val DEBOUNCE_MS = 300L
    }
}
