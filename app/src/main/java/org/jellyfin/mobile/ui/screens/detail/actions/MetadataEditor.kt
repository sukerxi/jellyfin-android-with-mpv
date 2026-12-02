package org.jellyfin.mobile.ui.screens.detail.actions

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ItemMetadataRepository
import org.jellyfin.mobile.data.item.MetadataDraft
import org.jellyfin.sdk.model.api.BaseItemDto
import java.util.Locale
import java.util.UUID

/**
 * 元数据编辑面板。
 *
 * 编辑的是"服务端原样 DTO 上改几个字段"，所以这里必须留着 [original]：只发改动字段会
 * 把服务端其余字段清空（见 [ItemMetadataRepository.updateMetadata]）。
 */
internal class MetadataEditor(
    private val repository: ItemMetadataRepository,
    private val session: ItemActionSession,
    private val onSaved: () -> Unit,
) {
    private val _state = MutableStateFlow(MetadataEditorState())
    val state: StateFlow<MetadataEditorState> = _state.asStateFlow()

    private var itemId: UUID? = null
    private var original: BaseItemDto? = null
    private var loadJob: Job? = null

    fun load(itemId: UUID) {
        this.itemId = itemId
        original = null
        loadJob?.cancel()
        _state.value = MetadataEditorState(loading = true)
        loadJob = session.load("Failed to load metadata for $itemId", reset = ::clear) {
            val dto = repository.getMetadata(itemId)
            original = dto
            _state.value = MetadataEditorState(draft = dto.toDraft())
        }
    }

    /** 加载失败后重试：面板上留一个"重试"比关掉菜单重新进要省事。 */
    fun retry() {
        itemId?.let(::load)
    }

    fun save(draft: MetadataDraft) {
        val id = itemId ?: return
        val dto = original ?: return
        if (_state.value.saving) return
        session.run(onBusy = { busy -> _state.value = _state.value.copy(saving = busy) }) {
            repository.updateMetadata(id, draft.applyTo(dto))
            original = draft.applyTo(dto)
            _state.value = _state.value.copy(draft = draft)
            session.changed()
            session.message(R.string.item_action_saved)
            onSaved()
        }
    }

    /** 面板关掉时取消未完成的请求：结果回来时表单已经不在屏上了。 */
    fun cancel() {
        loadJob?.cancel()
        loadJob = null
        original = null
        clear()
    }

    private fun clear() {
        _state.value = MetadataEditorState()
    }
}

/** 详情页 DTO → 表单草稿。空值统一成空串，输入框才有正常的光标位置。 */
internal fun BaseItemDto.toDraft(): MetadataDraft = MetadataDraft(
    name = name.orEmpty(),
    originalTitle = originalTitle.orEmpty(),
    overview = overview.orEmpty(),
    productionYear = productionYear?.toString().orEmpty(),
    officialRating = officialRating.orEmpty(),
    communityRating = communityRating?.let { formatRating(it) }.orEmpty(),
    genres = genres.orEmpty().joinToString(", "),
)

/** 表单草稿 → 只改这几个字段，其余原样带回给服务端。 */
internal fun MetadataDraft.applyTo(dto: BaseItemDto): BaseItemDto = dto.copy(
    name = name.trim().ifEmpty { dto.name },
    originalTitle = originalTitle.trim().ifBlank { null },
    overview = overview.trim().ifBlank { null },
    productionYear = productionYear.trim().toIntOrNull(),
    officialRating = officialRating.trim().ifBlank { null },
    communityRating = communityRating.trim().toFloatOrNull(),
    genres = genres.split(',', '，')
        .map { it.trim() }
        .filter { it.isNotEmpty() },
)

private fun formatRating(value: Float): String = "%.1f".format(Locale.US, value)
