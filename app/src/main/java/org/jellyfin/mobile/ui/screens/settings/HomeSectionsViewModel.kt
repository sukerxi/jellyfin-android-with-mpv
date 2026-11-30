package org.jellyfin.mobile.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.data.item.isSupportedOnHome
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

/** 设置页里"首页展示的媒体库"这一节的状态。 */
sealed interface HomeLibrariesUiState {
    data object Loading : HomeLibrariesUiState
    data class Content(val libraries: List<LibraryView>) : HomeLibrariesUiState
    data object Error : HomeLibrariesUiState
}

/**
 * 首页分区设置页的库列表。
 *
 * 页面本身只需要读写 [org.jellyfin.mobile.app.AppPreferences] 里的布局，但"能关哪些
 * 库"必须问服务端。放在 ViewModel 里而不是页面内直接请求：转屏、深浅色切换都会重建
 * Activity，页面内的协程会被取消重来，库列表没必要跟着重拉。
 *
 * 只列首页真的会画的库（[isSupportedOnHome]），否则设置里会出现一个开关，关了也
 * 看不出任何变化。
 */
class HomeSectionsViewModel : ViewModel(), KoinComponent {
    private val repository: ItemRepository by inject()

    private val _libraries = MutableStateFlow<HomeLibrariesUiState>(HomeLibrariesUiState.Loading)
    val libraries: StateFlow<HomeLibrariesUiState> = _libraries.asStateFlow()

    init {
        reload()
    }

    fun reload() {
        viewModelScope.launch {
            _libraries.value = HomeLibrariesUiState.Loading
            try {
                _libraries.value = HomeLibrariesUiState.Content(
                    repository.getViews().filter { it.isSupportedOnHome() },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load libraries for home settings")
                _libraries.value = HomeLibrariesUiState.Error
            }
        }
    }
}
