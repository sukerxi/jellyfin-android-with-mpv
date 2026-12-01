package org.jellyfin.mobile.ui.screens.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.data.item.ItemDetail
import org.jellyfin.mobile.data.item.ItemRepository
import org.jellyfin.mobile.data.item.MediaCardItem
import org.jellyfin.mobile.data.item.PersonCard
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
    /**
     * 合集（BoxSet）的子项。与 [episodes] 分开：剧集有季/集两层结构，合集只有一层，
     * 混在一个字段里要靠 type 判断"这批到底是集还是合集里的片"，页面会到处写分支。
     */
    val children: List<MediaCardItem> = emptyList(),
    /**
     * 演职人员与相似推荐。
     *
     * 两者都是"有就显示、没有就不占地方"的可选段落：服务端没有演职人员数据、
     * 或者条目太冷门算不出相似项，详情页仍然是一个完整可用的页面。
     */
    val people: List<PersonCard> = emptyList(),
    val similar: List<MediaCardItem> = emptyList(),
)

sealed interface DetailUiState {
    data object Loading : DetailUiState
    data object Error : DetailUiState
    data class Content(val content: DetailContent) : DetailUiState
}

/** 一次性提示。文案留在页面里，ViewModel 不拼 UI 字符串。 */
sealed interface DetailEvent {
    data object ActionFailed : DetailEvent

    /** 容器条目（剧集/季/合集）下面没有可播的内容，点了播放也不能一声不吭。 */
    data object NothingToPlay : DetailEvent
}

/**
 * 详情页状态。
 *
 * 剧集详情不是一个请求：主体、季列表、当前季的集列表是三次调用，而且集列表要跟着
 * 季选择变化；演职人员与相似推荐是另外两个独立请求。这里把它们合成一个状态，
 * 页面只负责画 —— 否则"切季时旧集还留在屏上"这种中间态会散在 UI 里。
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
                // 主体、演职人员、相似推荐互不依赖，三个请求并发；季/集要等主体回来
                // 才知道该不该拉，只能排在后面。
                val (detail, people, similar) = coroutineScope {
                    val detailDeferred = async { repository.getDetail(itemId) }
                    val peopleDeferred = async { optional("people") { repository.getPeople(itemId) } }
                    val similarDeferred = async { optional("similar") { repository.getSimilar(itemId) } }
                    Triple(detailDeferred.await(), peopleDeferred.await(), similarDeferred.await())
                }
                when (detail.type) {
                    BaseItemKind.SERIES -> {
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
                                people = people,
                                similar = similar,
                            ),
                        )
                    }

                    // 「最近添加」会把新入库的「第 N 季」直接摆到首页，点进来就是季详情。
                    // 季没有季选择器，但必须把它下面的单集拉出来 —— 否则页面只剩一张海报，
                    // 播放按钮也没有队列可建，表现就是点了没反应。
                    BaseItemKind.SEASON -> {
                        _state.value = DetailUiState.Content(
                            DetailContent(
                                detail = detail,
                                seasons = emptyList(),
                                selectedSeasonId = detail.id,
                                episodes = repository.getSeasonEpisodes(detail.id),
                                episodesLoading = false,
                                people = people,
                                similar = similar,
                            ),
                        )
                    }

                    else -> {
                        _state.value = DetailUiState.Content(
                            DetailContent(
                                detail = detail,
                                seasons = emptyList(),
                                selectedSeasonId = null,
                                episodes = emptyList(),
                                episodesLoading = false,
                                children = loadChildren(detail),
                                people = people,
                                similar = similar,
                            ),
                        )
                    }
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
                val episodes = when (detail.type) {
                    BaseItemKind.SERIES -> {
                        val seasonId = latest.selectedSeasonId
                        if (seasonId != null) {
                            repository.getEpisodes(itemId, seasonId)
                        } else {
                            latest.episodes
                        }
                    }

                    BaseItemKind.SEASON -> repository.getSeasonEpisodes(itemId)
                    else -> latest.episodes
                }
                // 合集的内容也可能变（往里加/减了片），一起重拉：队列是从这份列表建的。
                val children = if (detail.type == BaseItemKind.BOX_SET) {
                    repository.getBoxSetItems(itemId)
                } else {
                    latest.children
                }
                _state.value = DetailUiState.Content(
                    latest.copy(detail = detail, episodes = episodes, children = children),
                )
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

    private suspend fun loadChildren(detail: ItemDetail): List<MediaCardItem> = when (detail.type) {
        BaseItemKind.BOX_SET -> repository.getBoxSetItems(detail.id)
        // 播放列表走 PlaylistsApi 的展开接口，和 Items?parentId 不是同一条路径；
        // v1 没有播放列表库，等真要支持时再单独接。
        else -> emptyList()
    }

    private fun currentContent(): DetailContent? = (_state.value as? DetailUiState.Content)?.content

    /**
     * 可选段落：失败就当没有。
     *
     * 不能吞掉 [CancellationException] —— 离开页面时协程被取消，那不是"服务端没数据"；
     * 吞掉会让上层继续在一个已经取消的作用域里干活。
     */
    private suspend fun <T> optional(section: String, block: suspend () -> List<T>): List<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.w(e, "Failed to load %s for detail", section)
        emptyList()
    }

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
     * 下一集按钮就没了。合集同理 —— 点进去应该能把整套连播下去。
     * 起点优先选有进度的那条，其次第一个没看过的。
     *
     * @param fromBeginning 忽略续播位置，从 0 开始。只对"有进度"的条目有意义。
     */
    fun play(episode: MediaCardItem? = null, fromBeginning: Boolean = false) {
        val content = (_state.value as? DetailUiState.Content)?.content ?: return
        // 剧集用集列表，合集用子项列表；两者都是"这个详情页下能播的东西"。
        val queue = content.episodes.ifEmpty { content.children }
        if (queue.isNotEmpty()) {
            val target = episode
                ?: queue.firstOrNull { it.resumeTicks > 0L }
                ?: queue.firstOrNull { !it.played }
                ?: queue.first()
            val index = queue.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
            emitPlay(queue.map { it.id }, index, if (fromBeginning) 0L else target.resumeTicks)
            return
        }
        // 剧集/季/合集本身没有可播放的流，没有内容列表时不能把它们的 id 丢给播放器；
        // 但也不能一声不吭 —— 至少告诉用户"这里确实没有可播的集"。
        when (content.detail.type) {
            BaseItemKind.SERIES,
            BaseItemKind.SEASON,
            BaseItemKind.BOX_SET,
            BaseItemKind.PLAYLIST,
            -> {
                _events.trySend(DetailEvent.NothingToPlay)
                return
            }

            else -> Unit
        }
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
