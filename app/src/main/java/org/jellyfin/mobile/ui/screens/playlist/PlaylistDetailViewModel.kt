package org.jellyfin.mobile.ui.screens.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.jellyfin.mobile.data.playlist.PlaylistEntry
import org.jellyfin.mobile.data.playlist.PlaylistRepository
import org.jellyfin.mobile.events.ActivityEvent
import org.jellyfin.mobile.events.ActivityEventHandler
import org.jellyfin.mobile.player.interaction.PlayOptions
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.util.UUID

data class PlaylistContent(
    val entries: List<PlaylistEntry>,
    val totalCount: Int,
    val loadingMore: Boolean,
    val endReached: Boolean,
)

sealed interface PlaylistUiState {
    data object Loading : PlaylistUiState
    data object Error : PlaylistUiState
    data class Content(val content: PlaylistContent) : PlaylistUiState
}

/** 一次性反馈。文案留在页面里，ViewModel 不拼 UI 字符串。 */
sealed interface PlaylistEvent {
    data object RemoveFailed : PlaylistEvent
}

/**
 * 播放列表详情。
 *
 * 和媒体库网格同一套手写分页：列表顺序由服务端（ListItemOrder）给定，本页不提供
 * 排序，所以只需要"已载入多少、还有没有下一页、别重复请求"三件事。
 *
 * 起播要整队：播放器的下一集/上一集读的是 PlayOptions.ids。列表没翻完就起播的话，
 * 队列会缺尾部，播到第 60 条就停 —— 所以起播前先把没载入的部分补齐（有上限，
 * 见 [MAX_QUEUE_ENTRIES]）。
 */
class PlaylistDetailViewModel : ViewModel(), KoinComponent {
    private val repository: PlaylistRepository by inject()
    private val activityEventHandler: ActivityEventHandler by inject()

    private val _state = MutableStateFlow<PlaylistUiState>(PlaylistUiState.Loading)
    val state: StateFlow<PlaylistUiState> = _state.asStateFlow()

    private val _events = Channel<PlaylistEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var playlistId: UUID? = null
    private var loadedCount = 0
    private var inFlight = false

    /** 重载代数：换列表时旧响应直接丢弃。 */
    private var generation = 0

    fun load(playlistId: UUID) {
        if (this.playlistId == playlistId && _state.value is PlaylistUiState.Content) return
        this.playlistId = playlistId
        reload()
    }

    fun reload() {
        val id = playlistId ?: return
        val gen = ++generation
        loadedCount = 0
        inFlight = true
        viewModelScope.launch {
            _state.value = PlaylistUiState.Loading
            try {
                val page = repository.getEntries(id, startIndex = 0, limit = PAGE_SIZE)
                if (gen != generation) return@launch
                loadedCount = page.entries.size
                inFlight = false
                _state.value = PlaylistUiState.Content(
                    PlaylistContent(
                        entries = page.entries,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        endReached = page.entries.isEmpty() || loadedCount >= page.totalCount,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                inFlight = false
                Timber.e(e, "Failed to load playlist $id")
                _state.value = PlaylistUiState.Error
            }
        }
    }

    /**
     * 从别的页面返回时静默重拉。
     *
     * 详情页里可以改已看/续播，行上的对勾要跟着变；但失败时保留旧列表 ——
     * 用户滚到的位置比"最新的标记"更值钱。
     */
    fun refreshSilently() {
        val id = playlistId ?: return
        if (_state.value !is PlaylistUiState.Content) return
        val gen = generation
        inFlight = true
        viewModelScope.launch {
            try {
                val page = repository.getEntries(id, startIndex = 0, limit = PAGE_SIZE)
                if (gen != generation) return@launch
                loadedCount = page.entries.size
                inFlight = false
                _state.value = PlaylistUiState.Content(
                    PlaylistContent(
                        entries = page.entries,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        endReached = page.entries.isEmpty() || loadedCount >= page.totalCount,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                inFlight = false
                Timber.w(e, "Silent refresh of playlist $id failed")
            }
        }
    }

    fun loadMore() {
        val current = _state.value as? PlaylistUiState.Content ?: return
        if (inFlight || current.content.endReached) return
        val id = playlistId ?: return
        val gen = generation
        val before = current.content
        inFlight = true
        _state.value = current.copy(content = before.copy(loadingMore = true))
        viewModelScope.launch {
            try {
                val page = repository.getEntries(id, startIndex = loadedCount, limit = PAGE_SIZE)
                if (gen != generation) return@launch
                val merged = before.entries + page.entries
                loadedCount = merged.size
                inFlight = false
                _state.value = PlaylistUiState.Content(
                    PlaylistContent(
                        entries = merged,
                        totalCount = page.totalCount,
                        loadingMore = false,
                        endReached = page.entries.isEmpty() || merged.size >= page.totalCount,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                inFlight = false
                Timber.w(e, "Failed to load more of playlist $id")
                _state.value = PlaylistUiState.Content(before.copy(loadingMore = false))
            }
        }
    }

    /**
     * 从第 [index] 条开始播放，整张列表作为队列。
     *
     * 列表没翻完时先补齐剩余部分：队列短了，"下一集"会在半路消失。补齐失败就用
     * 已载入的部分起播 —— 能播比"因为翻页失败而什么都不播"重要。
     */
    fun playFrom(index: Int) {
        val content = (_state.value as? PlaylistUiState.Content)?.content ?: return
        if (index !in content.entries.indices) return
        viewModelScope.launch {
            val entries = if (content.endReached) {
                content.entries
            } else {
                fillRemainingEntries(content) ?: content.entries
            }
            val start = entries.indexOfFirst { it.card.id == content.entries[index].card.id }
                .coerceAtLeast(0)
            activityEventHandler.emit(
                ActivityEvent.LaunchNativePlayer(
                    PlayOptions(
                        ids = entries.map { it.card.id },
                        mediaSourceId = null,
                        startIndex = start,
                        startPosition = null,
                        audioStreamIndex = null,
                        subtitleStreamIndex = null,
                        playFromDownloads = false,
                    ),
                ),
            )
        }
    }

    /**
     * 移除一条。
     *
     * 先从列表里拿掉再发请求：列表项消失是用户操作后的直接预期。失败原样放回
     * （位置也对得上，因为只是从原列表里删掉一项），并提示失败。
     */
    fun removeEntry(entry: PlaylistEntry) {
        val id = playlistId ?: return
        val itemId = entry.playlistItemId ?: return
        val current = (_state.value as? PlaylistUiState.Content)?.content ?: return
        val originalIndex = current.entries.indexOfFirst { it.playlistItemId == itemId }
        if (originalIndex < 0) return
        val without = current.entries.filterNot { it.playlistItemId == itemId }
        _state.value = PlaylistUiState.Content(
            current.copy(
                entries = without,
                totalCount = (current.totalCount - 1).coerceAtLeast(without.size),
            ),
        )
        loadedCount = without.size
        viewModelScope.launch {
            try {
                repository.removeEntries(id, listOf(itemId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to remove $itemId from playlist $id")
                // 期间用户可能又删了别的：以最新列表为基准、按原下标插回。
                val base = (_state.value as? PlaylistUiState.Content)?.content ?: current
                val restored = base.entries.toMutableList().apply {
                    add(originalIndex.coerceIn(0, size), entry)
                }
                _state.value = PlaylistUiState.Content(
                    base.copy(entries = restored, totalCount = base.totalCount + 1, loadingMore = false),
                )
                loadedCount = restored.size
                _events.send(PlaylistEvent.RemoveFailed)
            }
        }
    }

    /** 补齐剩余条目；失败返回 null，调用方退回已载入的部分。 */
    private suspend fun fillRemainingEntries(current: PlaylistContent): List<PlaylistEntry>? {
        val id = playlistId ?: return null
        val gen = generation
        val all = current.entries.toMutableList()
        return try {
            while (all.size < current.totalCount && all.size < MAX_QUEUE_ENTRIES) {
                val page = repository.getEntries(id, startIndex = all.size, limit = PAGE_SIZE)
                if (gen != generation) return null
                if (page.entries.isEmpty()) break
                all += page.entries
            }
            val merged = all.toList()
            loadedCount = merged.size
            _state.value = PlaylistUiState.Content(
                current.copy(
                    entries = merged,
                    loadingMore = false,
                    endReached = merged.size >= current.totalCount,
                ),
            )
            merged
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Failed to fill playlist queue, playing loaded part only")
            null
        }
    }

    private companion object {
        /** 一屏约 7 行，60 条够划好几屏，又不至于让首屏等太久。 */
        const val PAGE_SIZE = 60

        /** 队列上限：再长的列表交给服务端按需播放，一次性灌几千个 id 只会拖慢起播。 */
        const val MAX_QUEUE_ENTRIES = 600
    }
}
