package org.jellyfin.mobile.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.sdk.model.api.CollectionType
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

data class LatestSection(
    val library: LibraryView,
    val items: List<MediaCardItem>,
)

data class HomeContent(
    val resume: List<MediaCardItem>,
    val nextUp: List<MediaCardItem>,
    val libraries: List<LibraryView>,
    val latest: List<LatestSection>,
) {
    val isEmpty: Boolean
        get() = resume.isEmpty() && nextUp.isEmpty() && libraries.isEmpty() && latest.all { it.items.isEmpty() }
}

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data object Error : HomeUiState
    data class Content(val content: HomeContent) : HomeUiState
}

/**
 * 首页分区。
 *
 * 只拉三样东西：继续观看、接下来、各库最近添加。Jellyfin Web 首页还有"因为你看过"
 * 之类的推荐位，那些是服务端按用户历史算出来的多个独立请求，首屏收益很低 —— 先把
 * "能继续看、能发现新片"这条主路径做出来，推荐位等原生首页站住脚再加。
 */
class HomeViewModel : ViewModel(), KoinComponent {
    private val repository: ItemRepository by inject()

    private val _state = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    /** 正在进行的加载。静默刷新要能取消它，否则两次结果会互相覆盖。 */
    private var loadJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = HomeUiState.Loading
            try {
                _state.value = HomeUiState.Content(loadContent())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load home")
                _state.value = HomeUiState.Error
            }
        }
    }

    /**
     * 回到首页时刷新（从详情/播放器返回）。
     *
     * 与 [refresh] 的区别是不切 Loading：首页已经在屏幕上，为了"继续观看"那一行
     * 的新进度把整页清空再重建，比显示一行旧数据更糟。失败也不改状态 —— 旧内容
     * 仍然可点，下一次回来会再试。
     */
    fun refreshSilently() {
        // 首次加载还没结束，或停在错误态：交给 refresh() 的既有流程，不并发两份请求。
        if (_state.value !is HomeUiState.Content) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                _state.value = HomeUiState.Content(loadContent())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Silent home refresh failed, keeping previous content")
            }
        }
    }

    private suspend fun loadContent(): HomeContent = coroutineScope {
        // 三个首屏请求并发：任何一个都要等网络往返，串行会让首屏时间直接翻三倍。
        val resume = async { repository.getResume() }
        val nextUp = async { repository.getNextUp() }
        val views = async { repository.getViews() }

        val libraries = views.await().filter(::isVideoLibrary)
        val latest = latestSections(libraries)
        HomeContent(
            resume = resume.await(),
            nextUp = nextUp.await(),
            libraries = libraries,
            latest = latest,
        )
    }

    /**
     * 每个库一个"最近添加"行，最多三个。
     *
     * 单个库失败只让那一行消失：某个媒体库挂了（权限、插件返回 500）不应该把整个首页
     * 变成错误页。
     */
    private suspend fun latestSections(libraries: List<LibraryView>): List<LatestSection> = coroutineScope {
        libraries.take(MAX_LATEST_LIBRARIES).map { library ->
            async {
                try {
                    LatestSection(library, repository.getLatest(library.id))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Failed to load latest media for ${library.name}")
                    LatestSection(library, emptyList())
                }
            }
        }.awaitAll().filter { it.items.isNotEmpty() }
    }

    /**
     * 只保留能进详情页的库。音乐/书籍/照片在 v1 没有对应页面，把它们放进首页就是
     * 一排点不开的入口 —— 宁可先不显示。
     */
    private fun isVideoLibrary(library: LibraryView): Boolean = when (library.collectionType) {
        CollectionType.MOVIES,
        CollectionType.TVSHOWS,
        CollectionType.BOXSETS,
        CollectionType.HOMEVIDEOS,
        CollectionType.MUSICVIDEOS,
        null,
        -> true

        else -> false
    }

    private companion object {
        const val MAX_LATEST_LIBRARIES = 3
    }
}
