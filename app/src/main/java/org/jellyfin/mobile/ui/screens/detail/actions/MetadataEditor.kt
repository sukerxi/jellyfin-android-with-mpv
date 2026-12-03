package org.jellyfin.mobile.ui.screens.detail.actions

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.ItemMetadataRepository
import org.jellyfin.mobile.data.item.MetadataDraft
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.NameGuidPair
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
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
            _state.value = MetadataEditorState(draft = dto.toDraft(), type = dto.type)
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

/**
 * 详情页 DTO → 表单草稿。空值统一成空串，输入框才有正常的光标位置。
 *
 * 日期统一成 `yyyy-MM-dd`、时长统一成分钟：界面上给用户看的单位，不是服务端的 tick。
 */
internal fun BaseItemDto.toDraft(): MetadataDraft = MetadataDraft(
    name = name.orEmpty(),
    originalTitle = originalTitle.orEmpty(),
    forcedSortName = forcedSortName.orEmpty(),
    overview = overview.orEmpty(),
    tagline = taglines.orEmpty().firstOrNull().orEmpty(),
    premiereDate = premiereDate?.toLocalDate()?.format(DATE_FORMAT).orEmpty(),
    endDate = endDate?.toLocalDate()?.format(DATE_FORMAT).orEmpty(),
    displayOrder = displayOrder.orEmpty(),
    productionYear = productionYear?.toString().orEmpty(),
    officialRating = officialRating.orEmpty(),
    customRating = customRating.orEmpty(),
    communityRating = communityRating?.let(::formatRating).orEmpty(),
    criticRating = criticRating?.let(::formatRating).orEmpty(),
    genres = genres.orEmpty().joinToString(", "),
    tags = tags.orEmpty().joinToString(", "),
    studios = studios.orEmpty().mapNotNull { it.name }.joinToString(", "),
    productionLocations = productionLocations.orEmpty().joinToString(", "),
    runtimeMinutes = runTimeTicks?.takeIf { it > 0 }?.div(TICKS_PER_MINUTE)?.toString().orEmpty(),
    aspectRatio = aspectRatio.orEmpty(),
    lockData = lockData == true,
)

/**
 * 表单草稿 → 只改这些字段，其余原样带回给服务端。
 *
 * 服务端 `POST /Items/{id}` 的赋值逻辑（Jellyfin 10.9 `ItemUpdateController.UpdateItem`）
 * 决定了这里的写法：
 * - 宣传语整包只取 `Taglines.FirstOrDefault()`，所以只能传一条；
 * - `RunTimeTicks` 只在 `item is Series` 时赋值，电影写回去会被忽略——非剧集一律保留原值，
 *   免得界面上给了个改不动的框；
 * - `DisplayOrder` 只对 `IHasDisplayOrder`（剧集）生效，同样只在系列上写回；
 * - `Studios` 只取 `Name`，`Id` 被丢弃，所以新加的公司带空 Guid 就行。
 */
internal fun MetadataDraft.applyTo(dto: BaseItemDto): BaseItemDto {
    val seriesRuntime = runtimeMinutes.trim().toLongOrNull()?.takeIf { it > 0 }?.times(TICKS_PER_MINUTE)
    val isSeries = dto.type == BaseItemKind.SERIES
    return dto.copy(
        // 名字是服务端唯一要求非空的字段，清空就保留原名，否则整次保存会被拒。
        name = name.trim().ifEmpty { dto.name },
        originalTitle = originalTitle.trim().ifBlank { null },
        forcedSortName = forcedSortName.trim().ifBlank { null },
        overview = overview.trim().ifBlank { null },
        taglines = tagline.trim().ifBlank { null }?.let(::listOf),
        premiereDate = parseDate(premiereDate),
        endDate = if (isSeries) parseDate(endDate) else dto.endDate,
        displayOrder = if (isSeries) displayOrder.trim().ifBlank { null } else dto.displayOrder,
        productionYear = productionYear.trim().toIntOrNull(),
        officialRating = officialRating.trim().ifBlank { null },
        customRating = customRating.trim().ifBlank { null },
        communityRating = communityRating.trim().toFloatOrNull(),
        criticRating = criticRating.trim().toFloatOrNull(),
        genres = splitValues(genres),
        tags = splitValues(tags),
        studios = splitValues(studios).map { NameGuidPair(name = it, id = EMPTY_GUID) },
        productionLocations = splitValues(productionLocations),
        runTimeTicks = if (isSeries) seriesRuntime else dto.runTimeTicks,
        aspectRatio = aspectRatio.trim().ifBlank { null },
        lockData = lockData,
    )
}

/** 逗号分隔（中英文逗号都认）→ 列表；空串就是空列表，让服务端清掉这一项。 */
private fun splitValues(text: String): List<String> =
    text.split(',', '，').map(String::trim).filter(String::isNotEmpty)

/** 日期解析失败就当没填：宁可清空，也别把 "2026-1" 这种中间态发给服务端。 */
private fun parseDate(text: String): LocalDateTime? =
    runCatching { LocalDate.parse(text.trim(), DATE_FORMAT).atStartOfDay() }.getOrNull()

private fun formatRating(value: Float): String = "%.1f".format(Locale.US, value)

/** 服务端的时长单位是 .NET 的 tick：1 分钟 = 600,000,000。 */
private const val TICKS_PER_MINUTE = 600_000_000L

private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

/** 服务端只读 `NameGuidPair.Name`，id 无所谓；用空 Guid 表明"这条引用没有 id"。 */
private val EMPTY_GUID: UUID = UUID(0L, 0L)
