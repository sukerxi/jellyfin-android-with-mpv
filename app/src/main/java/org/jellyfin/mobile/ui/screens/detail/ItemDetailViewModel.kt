package org.jellyfin.mobile.ui.screens.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    /**
     * 起播。
     *
     * 队列一次给全：播放器自身的"整季选集"依赖 PlayOptions.ids，只传单集的话
     * 下一集按钮就没了。起点优先选有进度的那一集，其次第一个没看过的。
     */
    fun play(episode: MediaCardItem? = null) {
        val content = (_state.value as? DetailUiState.Content)?.content ?: return
        val queue = content.episodes
        if (queue.isNotEmpty()) {
            val target = episode
                ?: queue.firstOrNull { it.resumeTicks > 0L }
                ?: queue.firstOrNull { !it.played }
                ?: queue.first()
            val index = queue.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
            emitPlay(queue.map { it.id }, index, target.resumeTicks)
            return
        }
        // 剧集/季本身没有可播放的流，没有集列表时不能把它的 id 丢给播放器。
        if (content.detail.type == BaseItemKind.SERIES || content.detail.type == BaseItemKind.SEASON) return
        emitPlay(listOf(content.detail.id), 0, content.detail.resumeTicks)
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
