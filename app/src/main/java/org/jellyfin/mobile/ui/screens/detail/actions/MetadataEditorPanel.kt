package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collect
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.item.MetadataDraft
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
internal fun MetadataEditorPanel(editor: MetadataEditor, itemName: String, onBack: () -> Unit) {
    val state by editor.state.collectAsStateWithLifecycle()
    val initial = state.draft
    // 草稿提到面板这一层：顶栏的保存按钮要据此判断是否可点，返回时的"放弃修改"
    // 确认也要看它。放在表单里的话，这两处都只能隔着一条回调链去猜。
    var draft by remember(initial) { mutableStateOf(initial) }
    val dirty = initial != null && draft != initial
    var confirmDiscard by remember { mutableStateOf(false) }

    EditorScaffold(
        titleRes = R.string.metadata_editor_title,
        subtitle = itemName,
        onBack = { if (dirty) confirmDiscard = true else onBack() },
        busy = state.saving,
        actions = {
            // 保存放顶栏：二十个字段要滚到底才能保存，等于逼用户先滚一遍。
            TextButton(
                onClick = { draft?.let(editor::save) },
                enabled = dirty && !state.saving,
            ) {
                Text(text = stringResource(R.string.item_action_save))
            }
        },
    ) {
        val current = draft
        when {
            state.loading -> PanelLoading()
            current == null -> PanelRetry(onRetry = editor::retry)
            else -> MetadataForm(
                draft = current,
                series = state.type == BaseItemKind.SERIES,
                onChange = { draft = it },
            )
        }
    }

    if (confirmDiscard) {
        DiscardChangesDialog(
            onDiscard = {
                confirmDiscard = false
                onBack()
            },
            onKeepEditing = { confirmDiscard = false },
        )
    }
}

/** 表单本体：只按分组画字段并回报改动，保存、脏检查、退出确认都在外层。 */
@Composable
private fun MetadataForm(draft: MetadataDraft, series: Boolean, onChange: (MetadataDraft) -> Unit) {
    BasicsSection(draft, onChange)
    DatesSection(draft, series, onChange)
    RatingsSection(draft, onChange)
    OrganizeSection(draft, onChange)
    AdvancedSection(draft, onChange)
}

@Composable
private fun BasicsSection(draft: MetadataDraft, onChange: (MetadataDraft) -> Unit) {
    PanelSectionTitle(stringResource(R.string.metadata_editor_section_basic))
    DraftField(
        value = draft.name,
        onValueChange = { onChange(draft.copy(name = it)) },
        labelRes = R.string.metadata_editor_name,
    )
    DraftField(
        value = draft.originalTitle,
        onValueChange = { onChange(draft.copy(originalTitle = it)) },
        labelRes = R.string.metadata_editor_original_title,
    )
    DraftField(
        value = draft.forcedSortName,
        onValueChange = { onChange(draft.copy(forcedSortName = it)) },
        labelRes = R.string.metadata_editor_sort_title,
    )
    DraftField(
        value = draft.overview,
        onValueChange = { onChange(draft.copy(overview = it)) },
        labelRes = R.string.metadata_editor_overview,
        singleLine = false,
        minLines = 3,
        maxLines = 6,
    )
    DraftField(
        value = draft.tagline,
        onValueChange = { onChange(draft.copy(tagline = it)) },
        labelRes = R.string.metadata_editor_tagline,
    )
}

@Composable
private fun DatesSection(draft: MetadataDraft, series: Boolean, onChange: (MetadataDraft) -> Unit) {
    PanelSectionTitle(stringResource(R.string.metadata_editor_section_dates))
    DateField(
        value = draft.premiereDate,
        onValueChange = { onChange(draft.copy(premiereDate = it)) },
        labelRes = R.string.metadata_editor_premiere_date,
        clearLabelRes = R.string.metadata_editor_clear_premiere_date,
    )
    // 结束日期只有剧集有：单集/电影上它是空的，摆个框只会让人以为该填点什么。
    if (series) {
        DateField(
            value = draft.endDate,
            onValueChange = { onChange(draft.copy(endDate = it)) },
            labelRes = R.string.metadata_editor_end_date,
            clearLabelRes = R.string.metadata_editor_clear_end_date,
        )
        DisplayOrderField(
            value = draft.displayOrder,
            onValueChange = { onChange(draft.copy(displayOrder = it)) },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DraftField(
            value = draft.productionYear,
            // 年份只留数字、最多四位：允许自由输入只会让服务端拒掉整次保存。
            onValueChange = { onChange(draft.copy(productionYear = it.digitsOnly(YEAR_DIGITS))) },
            labelRes = R.string.metadata_editor_year,
            keyboardType = KeyboardType.Number,
            modifier = Modifier.weight(1f),
        )
        // 服务端只对 Series 接受 RunTimeTicks，电影时长来自 ffprobe。
        if (series) {
            DraftField(
                value = draft.runtimeMinutes,
                onValueChange = { onChange(draft.copy(runtimeMinutes = it.digitsOnly(MINUTES_DIGITS))) },
                labelRes = R.string.metadata_editor_runtime,
                keyboardType = KeyboardType.Number,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RatingsSection(draft: MetadataDraft, onChange: (MetadataDraft) -> Unit) {
    PanelSectionTitle(stringResource(R.string.metadata_editor_section_ratings))
    DraftField(
        value = draft.officialRating,
        onValueChange = { onChange(draft.copy(officialRating = it)) },
        labelRes = R.string.metadata_editor_rating,
        keyboardType = KeyboardType.Ascii,
    )
    DraftField(
        value = draft.customRating,
        onValueChange = { onChange(draft.copy(customRating = it)) },
        labelRes = R.string.metadata_editor_custom_rating,
        keyboardType = KeyboardType.Ascii,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DraftField(
            value = draft.communityRating,
            onValueChange = { onChange(draft.copy(communityRating = it.sanitizeRating())) },
            labelRes = R.string.metadata_editor_community_rating,
            keyboardType = KeyboardType.Decimal,
            modifier = Modifier.weight(1f),
        )
        DraftField(
            value = draft.criticRating,
            onValueChange = { onChange(draft.copy(criticRating = it.sanitizeRating())) },
            labelRes = R.string.metadata_editor_critic_rating,
            keyboardType = KeyboardType.Decimal,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun OrganizeSection(draft: MetadataDraft, onChange: (MetadataDraft) -> Unit) {
    PanelSectionTitle(stringResource(R.string.metadata_editor_section_organize))
    DraftField(
        value = draft.genres,
        onValueChange = { onChange(draft.copy(genres = it)) },
        labelRes = R.string.metadata_editor_genres,
    )
    DraftField(
        value = draft.tags,
        onValueChange = { onChange(draft.copy(tags = it)) },
        labelRes = R.string.metadata_editor_tags,
    )
    DraftField(
        value = draft.studios,
        onValueChange = { onChange(draft.copy(studios = it)) },
        labelRes = R.string.metadata_editor_studios,
    )
    DraftField(
        value = draft.productionLocations,
        onValueChange = { onChange(draft.copy(productionLocations = it)) },
        labelRes = R.string.metadata_editor_production_locations,
    )
}

@Composable
private fun AdvancedSection(draft: MetadataDraft, onChange: (MetadataDraft) -> Unit) {
    PanelSectionTitle(stringResource(R.string.metadata_editor_section_advanced))
    DraftField(
        value = draft.aspectRatio,
        onValueChange = { onChange(draft.copy(aspectRatio = it)) },
        labelRes = R.string.metadata_editor_aspect_ratio,
        keyboardType = KeyboardType.Ascii,
    )
    LockRow(checked = draft.lockData, onCheckedChange = { onChange(draft.copy(lockData = it)) })
}

/** 输入框模板：十几个字段只有标题、行数和键盘类型不同，各写一遍迟早漏掉一个。 */
@Suppress("LongParameterList") // Compose 模板函数靠默认参数收窄，调用点才干净
@Composable
private fun DraftField(
    value: String,
    onValueChange: (String) -> Unit,
    labelRes: Int,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(labelRes)) },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * 日期字段。
 *
 * 只读输入框 + 日期选择器：让用户手打 `2026-05-01` 既有格式风险（服务端会整次拒绝），
 * 又得在手机上切数字/符号键盘。点输入框即弹选择器，右边给一个清除按钮表示"没有日期"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(value: String, onValueChange: (String) -> Unit, labelRes: Int, clearLabelRes: Int) {
    var showPicker by remember { mutableStateOf(false) }
    // readOnly 的输入框自己吃掉点击（用来放光标），父级的 clickable 收不到，只能听交互源。
    // 听 Release 而不是 isPressed：选择器盖上来之后输入框收不到抬手事件，用 pressed 会在
    // 第二次点击时直接跳过（值一直是 true），表现就是"日期再也点不开"。
    val interaction = remember { MutableInteractionSource() }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { if (it is PressInteraction.Release) showPicker = true }
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(labelRes)) },
            placeholder = { Text(stringResource(R.string.metadata_editor_pick_date)) },
            interactionSource = interaction,
            modifier = Modifier.weight(1f),
        )
        if (value.isNotEmpty()) {
            IconButton(onClick = { onValueChange("") }) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(clearLabelRes),
                )
            }
        }
    }

    if (showPicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = value.toPickerMillis())
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { onValueChange(it.toIsoDate()) }
                        showPicker = false
                    },
                ) {
                    Text(stringResource(R.string.metadata_editor_confirm_date))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text(stringResource(R.string.item_action_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

/**
 * 播放顺序：决定服务端按播出、DVD、制作等哪套顺序排列剧集。
 *
 * 值保持服务端认识的英文常量，界面只负责翻译；服务端没设过时显示默认的播出顺序，
 * 但不把默认值写进草稿——否则没动过的表单也会被判成"有修改"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DisplayOrderField(value: String, onValueChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val current = SeriesDisplayOrder.entries.firstOrNull { it.value == value } ?: SeriesDisplayOrder.AIRED
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = stringResource(current.labelRes),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.metadata_editor_display_order)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SeriesDisplayOrder.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.labelRes)) },
                    onClick = {
                        expanded = false
                        onValueChange(option.value)
                    },
                    trailingIcon = if (option == current) {
                        { Icon(imageVector = Icons.Outlined.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/** 剧集的播放顺序。值必须与服务端 / 官方客户端一致，否则顺序会悄悄退回默认的播出顺序。 */
private enum class SeriesDisplayOrder(val value: String, val labelRes: Int) {
    AIRED("Aired", R.string.metadata_editor_display_order_aired),
    ORIGINAL_AIR_DATE("originalAirDate", R.string.metadata_editor_display_order_original_air_date),
    ABSOLUTE("absolute", R.string.metadata_editor_display_order_absolute),
    DVD("dvd", R.string.metadata_editor_display_order_dvd),
    DIGITAL("digital", R.string.metadata_editor_display_order_digital),
    STORY_ARC("storyArc", R.string.metadata_editor_display_order_story_arc),
    PRODUCTION("production", R.string.metadata_editor_display_order_production),
    TV("tv", R.string.metadata_editor_display_order_tv),
    ALTERNATE("alternate", R.string.metadata_editor_display_order_alternate),
    REGIONAL("regional", R.string.metadata_editor_display_order_regional),
    ALTERNATE_DVD("altdvd", R.string.metadata_editor_display_order_alternate_dvd),
}

/** 锁定开关：防止「刷新元数据」把手工改过的字段冲掉，值得在表单里露出来。 */
@Composable
private fun LockRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.metadata_editor_lock),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(R.string.metadata_editor_lock_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * 未保存就返回时的确认。
 *
 * 不直接放行：这套表单有二十个字段，误触返回键重填一遍的代价太大；也不拦着不让走，
 * 用户明确点了"放弃"就是真的不要了。
 */
@Composable
private fun DiscardChangesDialog(onDiscard: () -> Unit, onKeepEditing: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(text = stringResource(R.string.metadata_editor_discard_title)) },
        text = { Text(text = stringResource(R.string.metadata_editor_discard_message)) },
        confirmButton = {
            TextButton(
                onClick = onDiscard,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(text = stringResource(R.string.metadata_editor_discard_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) {
                Text(text = stringResource(R.string.metadata_editor_discard_keep))
            }
        },
    )
}

/** 评分只接受数字和一个小数点，多按几下也不会让 toFloatOrNull 变 null。 */
private fun String.sanitizeRating(): String = filter { it.isDigit() || it == '.' }.take(RATING_DIGITS)

private fun String.digitsOnly(max: Int): String = filter(Char::isDigit).take(max)

/** 输入框最多收几位：年份 4、时长 6 位分钟（约 11 年）、评分 5 位（99.99）。 */
private const val YEAR_DIGITS = 4
private const val MINUTES_DIGITS = 6
private const val RATING_DIGITS = 5

private fun String.toPickerMillis(): Long? =
    runCatching { LocalDate.parse(this).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()

private fun Long.toIsoDate(): String =
    Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate().toString()
