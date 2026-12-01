package org.jellyfin.mobile.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.data.item.isSupportedOnHome
import org.jellyfin.mobile.settings.HomeLayout
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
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
)

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data object Error : HomeUiState
    data class Content(val content: HomeContent) : HomeUiState
}

/** 一次性提示，文案留在页面里。 */
sealed interface HomeEvent {
    data object RefreshFailed : HomeEvent

    /**
     * 服务器明确拒绝了当前令牌（401/403）。
     *
     * 冷启动时的会话校验已经拦掉大部分情况，这里兜住"用着用着令牌被吊销"：
     * 页面除了报错，还要能把用户送回登录页，而不是让他对着一个永远加载不出来的首页。
     */
    data object SessionExpired : HomeEvent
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
    private val preferences: AppPreferences by inject()

    private val _state = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    /**
     * 首页布局（分区顺序与显隐）。
     *
     * 和内容分开：用户在设置里关了"继续观看"，只是少画一行，没必要重新拉一遍网络。
     * 布局变化由 DataStore 推过来，页面直接重组。
     */
    val layout: StateFlow<HomeLayout> = preferences.homeLayoutFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = preferences.homeLayout,
        )

    /** 下拉刷新进行中。和 [HomeUiState.Loading] 分开：后者是"整页还没有内容"。 */
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _events = Channel<HomeEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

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
                reportIfUnauthorized(e)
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

    /**
     * 用户下拉刷新。
     *
     * 与 [refresh] 的区别：清空整页再转圈是"首次加载"的语义，下拉时内容还在屏上，
     * 切成 Loading 会让版面整个跳一下。这里保留现有内容，只把刷新指示器转起来；
     * 失败也不清空 —— 一次网络抖动不该让首页变成错误页。
     */
    fun pullRefresh() {
        if (_refreshing.value) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _refreshing.value = true
            try {
                _state.value = HomeUiState.Content(loadContent())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Pull refresh failed")
                if (_state.value is HomeUiState.Content) {
                    _events.send(HomeEvent.RefreshFailed)
                } else {
                    _state.value = HomeUiState.Error
                }
                reportIfUnauthorized(e)
            } finally {
                _refreshing.value = false
            }
        }
    }

    /** 令牌被拒绝时通知页面：首页在这里没人能救，只能回登录页重新拿一张票。 */
    private fun reportIfUnauthorized(error: Throwable) {
        if (error is InvalidStatusException && (error.status == 401 || error.status == 403)) {
            _events.trySend(HomeEvent.SessionExpired)
        }
    }

    private suspend fun loadContent(): HomeContent = coroutineScope {
        // 三个首屏请求并发：任何一个都要等网络往返，串行会让首屏时间直接翻三倍。
        val resume = async { repository.getResume() }
        val nextUp = async { repository.getNextUp() }
        val views = async { repository.getViews() }

        val libraries = views.await().filter { it.isSupportedOnHome() }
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

    private companion object {
        const val MAX_LATEST_LIBRARIES = 3
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
