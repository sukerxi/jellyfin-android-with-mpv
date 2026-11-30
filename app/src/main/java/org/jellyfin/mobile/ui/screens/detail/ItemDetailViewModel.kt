package org.jellyfin.mobile.ui.screens.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.data.item.ItemDetail
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.data.item.SeasonSummary
import org.jellyfin.mobile.events.ActivityEvent
import org.jellyfin.mobile.events.ActivityEventHandler
import org.jellyfin.mobile.player.interaction.PlayOptions
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.extensions.ticks
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.util.UUID

data class DetailContent(
    val detail: ItemDetail,
    val seasons: List<SeasonSummary>,
    val selectedSeasonId: UUID?,
    val episodes: List<MediaCardItem>,
    val episodesLoading: Boolean,
)

sealed interface DetailUiState {
    data object Loading : DetailUiState
    data object Error : DetailUiState
    data class Content(val content: DetailContent) : DetailUiState
}

/** 一次性提示。文案留在页面里，ViewModel 不拼 UI 字符串。 */
sealed interface DetailEvent {
    data object ActionFailed : DetailEvent
}

/**
 * 详情页状态。
 *
 * 剧集详情不是一个请求：主体、季列表、当前季的集列表是三次调用，而且集列表要跟着
 * 季选择变化。这里把它们合成一个状态，页面只负责画 —— 否则"切季时旧集还留在屏上"
 * 这种中间态会散在 UI 里。
 */
class ItemDetailViewModel : ViewModel(), KoinComponent {
    private val repository: ItemRepository by inject()
    private val activityEventHandler: ActivityEventHandler by inject()

    private val _state = MutableStateFlow<DetailUiState>(DetailUiState.Loading)
    val state: StateFlow<DetailUiState> = _state.asStateFlow()

    private val _events = Channel<DetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var loadedItemId: UUID? = null

    fun load(itemId: UUID) {
        if (loadedItemId == itemId) return
        loadedItemId = itemId
        viewModelScope.launch {
            _state.value = DetailUiState.Loading
            try {
                val detail = repository.getDetail(itemId)
                if (detail.type == BaseItemKind.SERIES) {
                    val seasons = repository.getSeasons(itemId)
                    // 默认落在第一个正片季。服务端会把"特别篇"（index 0）排在最前，
                    // 直接取 firstOrNull 会让大多数剧集一打开就是 SP。
                    val selected = seasons.firstOrNull { (it.indexNumber ?: 0) > 0 } ?: seasons.firstOrNull()
                    val episodes = selected?.let { repository.getEpisodes(itemId, it.id) }.orEmpty()
                    _state.value = DetailUiState.Content(
                        DetailContent(
                            detail = detail,
                            seasons = seasons,
                            selectedSeasonId = selected?.id,
                            episodes = episodes,
                            episodesLoading = false,
                        ),
                    )
                } else {
                    _state.value = DetailUiState.Content(
                        DetailContent(
                            detail = detail,
                            seasons = emptyList(),
                            selectedSeasonId = null,
                            episodes = emptyList(),
                            episodesLoading = false,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load item $itemId")
                _state.value = DetailUiState.Error
            }
        }
    }

    fun retry() {
        val itemId = loadedItemId ?: return
        loadedItemId = null
        load(itemId)
    }

    /**
     * 播放器关闭后重新拉一次。
     *
     * 播放会改三样东西：续播位置、是否已看、"从头播放"按钮该不该出现。详情页在
     * 播放器浮层下面一直没有销毁，不重拉就会停在起播之前的状态 —— 用户退出播放器
     * 看到的还是"播放"而不是"继续播放"。
     *
     * 不切 Loading：页面内容仍然有效，闪一下空白比旧数据更糟。
     */
    fun refreshSilently() {
        val itemId = loadedItemId ?: return
        val before = currentContent() ?: return
        viewModelScope.launch {
            try {
                val detail = repository.getDetail(itemId)
                // 期间又进了别的条目：结果已经过期。
                if (loadedItemId != itemId) return@launch
                val latest = currentContent() ?: return@launch
                val episodes = if (detail.type == BaseItemKind.SERIES) {
                    val seasonId = latest.selectedSeasonId
                    if (seasonId != null) {
                        repository.getEpisodes(itemId, seasonId)
                    } else {
                        latest.episodes
                    }
                } else {
                    latest.episodes
                }
                _state.value = DetailUiState.Content(latest.copy(detail = detail, episodes = episodes))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Silent refresh failed for $itemId, keeping previous state")
                // 失败不动状态：旧内容还能点，返回再进会重新加载。
                _state.value = DetailUiState.Content(before)
            }
        }
    }

    fun selectSeason(seasonId: UUID) {
        val content = (_state.value as? DetailUiState.Content)?.content ?: return
        if (content.selectedSeasonId == seasonId || content.episodesLoading) return
        val seriesId = content.detail.id
        _state.value = DetailUiState.Content(
            content.copy(selectedSeasonId = seasonId, episodes = emptyList(), episodesLoading = true),
        )
        viewModelScope.launch {
            try {
                val episodes = repository.getEpisodes(seriesId, seasonId)
                val latest = (_state.value as? DetailUiState.Content)?.content ?: return@launch
                // 期间又切了季：结果已经过期，丢弃。
                if (latest.selectedSeasonId != seasonId) return@launch
                _state.value = DetailUiState.Content(latest.copy(episodes = episodes, episodesLoading = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to load episodes for season $seasonId")
                val latest = (_state.value as? DetailUiState.Content)?.content ?: return@launch
                _state.value = DetailUiState.Content(latest.copy(episodesLoading = false))
            }
        }
    }

    private fun currentContent(): DetailContent? = (_state.value as? DetailUiState.Content)?.content

    private fun updateDetail(transform: (ItemDetail) -> ItemDetail) {
        val content = currentContent() ?: return
        _state.value = DetailUiState.Content(content.copy(detail = transform(content.detail)))
    }

    /**
     * 收藏。
     *
     * 先在本地翻状态再发请求：服务端往返几百毫秒，等回来再翻，按钮看起来像没点动。
     * 失败必须翻回去 —— 留着乐观状态会让人以为已经收藏成功。
     */
    fun toggleFavorite() {
        val detail = currentContent()?.detail ?: return
        val target = !detail.favorite
        updateDetail { it.copy(favorite = target) }
        viewModelScope.launch {
            try {
                repository.setFavorite(detail.id, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to toggle favorite for ${detail.id}")
                updateDetail { it.copy(favorite = !target) }
                _events.send(DetailEvent.ActionFailed)
            }
        }
    }

    /**
     * 标记已看 / 未看。
     *
     * 标已看时服务端会清掉续播位置，本地一起改：否则按钮已经变成"未看"，主按钮却
     * 还写着"继续播放"，点进去又是从头开始。
     */
    fun togglePlayed() {
        val detail = currentContent()?.detail ?: return
        val target = !detail.played
        val previousResume = detail.resumeTicks
        updateDetail {
            it.copy(played = target, resumeTicks = if (target) 0L else it.resumeTicks)
        }
        viewModelScope.launch {
            try {
                repository.setPlayed(detail.id, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to toggle played for ${detail.id}")
                updateDetail { it.copy(played = !target, resumeTicks = previousResume) }
                _events.send(DetailEvent.ActionFailed)
            }
        }
    }

    /**
     * 起播。
     *
     * 队列一次给全：播放器自身的"整季选集"依赖 PlayOptions.ids，只传单集的话
     * 下一集按钮就没了。起点优先选有进度的那一集，其次第一个没看过的。
     *
     * @param fromBeginning 忽略续播位置，从 0 开始。只对"有进度"的条目有意义。
     */
    fun play(episode: MediaCardItem? = null, fromBeginning: Boolean = false) {
        val content = (_state.value as? DetailUiState.Content)?.content ?: return
        val queue = content.episodes
        if (queue.isNotEmpty()) {
            val target = episode
                ?: queue.firstOrNull { it.resumeTicks > 0L }
                ?: queue.firstOrNull { !it.played }
                ?: queue.first()
            val index = queue.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
            emitPlay(queue.map { it.id }, index, if (fromBeginning) 0L else target.resumeTicks)
            return
        }
        // 剧集/季本身没有可播放的流，没有集列表时不能把它的 id 丢给播放器。
        if (content.detail.type == BaseItemKind.SERIES || content.detail.type == BaseItemKind.SEASON) return
        emitPlay(
            listOf(content.detail.id),
            0,
            if (fromBeginning) 0L else content.detail.resumeTicks,
        )
    }

    private fun emitPlay(ids: List<UUID>, startIndex: Int, resumeTicks: Long) {
        activityEventHandler.emit(
            ActivityEvent.LaunchNativePlayer(
                PlayOptions(
                    ids = ids,
                    mediaSourceId = null,
                    startIndex = startIndex,
                    startPosition = resumeTicks.takeIf { it > 0L }?.ticks,
                    audioStreamIndex = null,
                    subtitleStreamIndex = null,
                    playFromDownloads = false,
                ),
            ),
        )
    }
}
