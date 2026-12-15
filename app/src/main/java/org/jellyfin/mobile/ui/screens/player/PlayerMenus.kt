package org.jellyfin.mobile.ui.screens.player

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import org.jellyfin.mobile.R
import org.jellyfin.mobile.player.ui.DecoderType

/**
 * 阶段 5：替代原 5 个 android.widget.PopupMenu 的 Compose 下拉菜单。
 *
 * 外观统一走播放器的玻璃卡片语言（[PlayerPanelShape] + [PlayerGlassBorderColor]）：
 * 默认的 M3 菜单是 4dp 圆角、纯 surface 色的方板，和旁边的信息面板（20dp、描边、
 * 渐变底）放在一起像两个不同应用。菜单与面板都飘在视频上，材质应当一样。
 */

/** 菜单与面板共用的 1dp 白边。 */
private val PlayerMenuBorder = BorderStroke(1.dp, PlayerGlassBorderColor)

/** 锚点高亮淡入淡出时长：与控件层淡入同一条节奏（120ms）。 */
private const val PLAYER_MENU_HIGHLIGHT_MS = 120

/** 当前展开的菜单类型。 */
enum class PlayerMenuType {
    AUDIO,
    SUBTITLES,
    SPEED,
    QUALITY,
    DECODER,

    /** 底栏「更多」：收拢低频入口，子菜单也从同一点展开。 */
    MORE,
}

/** 音轨菜单项；[index] 为 MediaStream.index。 */
data class AudioTrackItem(
    val index: Int,
    val title: String,
    val selected: Boolean,
)

/** 字幕菜单项；[index] 为 MediaStream.index，-1 表示"关闭"。 */
data class SubtitleTrackItem(
    val index: Int,
    val title: String,
    val selected: Boolean,
)

/** 倍速菜单项。 */
data class SpeedItem(
    val speed: Float,
    val selected: Boolean,
)

/** 清晰度菜单项；[bitrate] 为 0 表示自动。 */
data class QualityItem(
    val bitrate: Int,
    val title: String,
    val selected: Boolean,
)

/** 解码器菜单项。 */
data class DecoderItem(
    val type: DecoderType,
    val title: String,
    val selected: Boolean,
)

/**
 * 锚点高亮的派生状态：这些菜单类型里任意一个展开就算「亮」。
 *
 * 用派生状态而不是直接比较值，是为了让读取落在锚点内部——直接把
 * `menus.expanded.value == X` 写在底排里，一次开合会让整条底排重组。
 */
@Composable
internal fun rememberMenuOpenState(
    expanded: State<PlayerMenuType?>,
    vararg types: PlayerMenuType,
): State<Boolean> {
    val typesKey = types.toList()
    return remember(expanded, typesKey) {
        derivedStateOf { expanded.value in typesKey }
    }
}

/**
 * 菜单槽位：把「某个菜单是否展开」的读取收进这一层，调用方（顶栏 / 底排）不再直接
 * 读 `expanded.value`。内部用 [rememberMenuOpenState] 派生布尔值：别的菜单开合不会
 * 让本槽位失效，只有本菜单真正展开/收起时才重组菜单本身，顶栏/底排其余按钮保持跳过。
 */
@Composable
internal fun PlayerMenuSlot(
    expanded: State<PlayerMenuType?>,
    type: PlayerMenuType,
    content: @Composable (expanded: Boolean) -> Unit,
) {
    val isOpen by rememberMenuOpenState(expanded, type)
    content(isOpen)
}

/**
 * 承载一个按钮与其下拉菜单的容器：菜单以按钮（Box）为锚点展开。
 *
 * [highlight] 非空时，锚点在菜单展开期间垫一层半透明圆底：底排一排图标都长一个样，
 * 点开菜单后看不出是哪一个弹的，尤其在「更多」这类收拢入口上。派生状态由调用方给出，
 * 读取 `.value` 的动作落在 [MenuAnchorHighlight] 里 —— 开关菜单只重组这一块，
 * 不会顺着锚点把底排按钮全部重画。
 */
@Composable
fun PlayerMenuAnchor(
    modifier: Modifier = Modifier,
    highlight: State<Boolean>? = null,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        if (highlight != null) MenuAnchorHighlight(highlight)
        content()
    }
}

/**
 * 锚点展开态的圆底。40dp 而不是铺满格子：[PlayerMenuAnchor] 在经典底排里是 `weight(1f)`
 * 的整格宽，铺满会把圆底拉成胶囊；固定尺寸在任何宽度下都是同一个圆。
 */
@Composable
private fun BoxScope.MenuAnchorHighlight(visible: State<Boolean>) {
    val lit by visible
    // 直接切 alpha 会闪一下；120ms 与控件层淡入同一节奏，菜单弹出的同时圆底刚好落定。
    val alpha by animateFloatAsState(
        targetValue = if (lit) 1f else 0f,
        animationSpec = tween(PLAYER_MENU_HIGHLIGHT_MS),
        label = "menuAnchorHighlight",
    )
    if (alpha > 0.01f) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(40.dp)
                .background(Color.White.copy(alpha = 0.16f * alpha), CircleShape),
        )
    }
}

@Composable
fun AudioTracksMenu(
    expanded: Boolean,
    items: List<AudioTrackItem>,
    onSelect: (index: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = PlayerPanelShape,
        containerColor = PlayerPanelColor,
        border = PlayerMenuBorder,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
    ) {
        items.forEach { item ->
            DropdownMenuItem(
                text = { Text(item.title) },
                onClick = {
                    onSelect(item.index)
                    onDismiss()
                },
                trailingIcon = {
                    RadioButton(selected = item.selected, onClick = null)
                },
            )
        }
    }
}

@Composable
fun SubtitleTracksMenu(
    expanded: Boolean,
    items: List<SubtitleTrackItem>,
    onSelect: (index: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = PlayerPanelShape,
        containerColor = PlayerPanelColor,
        border = PlayerMenuBorder,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
    ) {
        items.forEach { item ->
            DropdownMenuItem(
                text = { Text(item.title) },
                onClick = {
                    onSelect(item.index)
                    onDismiss()
                },
                trailingIcon = {
                    RadioButton(selected = item.selected, onClick = null)
                },
            )
        }
    }
}

@Composable
fun SpeedMenu(
    expanded: Boolean,
    items: List<SpeedItem>,
    onSelect: (speed: Float) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 120.dp),
        shape = PlayerPanelShape,
        containerColor = PlayerPanelColor,
        border = PlayerMenuBorder,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
    ) {
        items.forEach { item ->
            DropdownMenuItem(
                text = { Text(formatSpeedLabel(item.speed)) },
                onClick = {
                    onSelect(item.speed)
                    onDismiss()
                },
                trailingIcon = {
                    RadioButton(selected = item.selected, onClick = null)
                },
            )
        }
    }
}

@Composable
fun QualityMenu(
    expanded: Boolean,
    items: List<QualityItem>,
    onSelect: (bitrate: Int?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier.widthIn(min = 160.dp),
        offset = offset,
        shape = PlayerPanelShape,
        containerColor = PlayerPanelColor,
        border = PlayerMenuBorder,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
    ) {
        items.forEach { item ->
            DropdownMenuItem(
                text = { Text(item.title) },
                onClick = {
                    onSelect(item.bitrate.takeUnless { bitrate -> bitrate == 0 })
                    onDismiss()
                },
                trailingIcon = {
                    RadioButton(selected = item.selected, onClick = null)
                },
            )
        }
    }
}

@Composable
fun DecoderMenu(
    expanded: Boolean,
    items: List<DecoderItem>,
    onSelect: (type: DecoderType) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier,
        offset = offset,
        shape = PlayerPanelShape,
        containerColor = PlayerPanelColor,
        border = PlayerMenuBorder,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
    ) {
        items.forEach { item ->
            DropdownMenuItem(
                text = { Text(item.title) },
                onClick = {
                    onSelect(item.type)
                    onDismiss()
                },
                trailingIcon = {
                    RadioButton(selected = item.selected, onClick = null)
                },
            )
        }
    }
}

/**
 * 精简布局（竖屏）下「更多」菜单顶部的播放操作分组。
 *
 * 竖屏底排只留播放 / 下一集 / 选集 / 音轨 / 字幕 / 转屏，倍速与章节跳转因此收进这里；
 * 横屏底排已经放得下这些入口，菜单不再重复列出 —— 传 null 就是「当前布局不需要这个分组」。
 *
 * 「选集」不放这里：竖屏底排已经常驻（见 CompactBottomBar），菜单再列一次就成了两个入口。
 */
data class MoreMenuPlaybackGroup(
    /** 当前倍速的显示文案（`1.5x`），与「清晰度 · 自动」同一种写法。 */
    val speedLabel: String,
    /** 影片有章节时才列出上一章 / 下一章。 */
    val chaptersAvailable: Boolean,
    val onOpenSpeed: () -> Unit,
    val onPreviousChapter: () -> Unit,
    val onNextChapter: () -> Unit,
)

/**
 * 底栏「更多」菜单。
 *
 * 底栏只保留高频入口，其余操作收在这里；分级项会把**当前值**写进标题
 * （如「清晰度 · 自动」），这样「现在是什么状态」不必再打开一次子菜单才能确认。
 * 清晰度/解码器点开的是同一个锚点下的子菜单，关闭「更多」与人眼看到的层级变化一致。
 *
 * @param qualityLabel 当前清晰度；null 表示本次播放不支持切换（本地文件等），该项隐藏
 * @param decoderLabel 当前解码器
 * @param playbackStatusLabel 播放方式标记（转码 / 直接播放 / 直接串流）；null 时标题保持原文案
 * @param compareAvailable 是否展示同帧对比入口（仅 mpv + 用户未关闭）
 * @param playbackGroup 精简布局竖屏收进来的播放操作；null 时这一组不出现
 */
@Composable
fun MoreMenu(
    expanded: Boolean,
    qualityLabel: String?,
    decoderLabel: String?,
    playbackStatusLabel: String?,
    compareAvailable: Boolean,
    onOpenQuality: () -> Unit,
    onOpenDecoder: () -> Unit,
    onShowInfo: () -> Unit,
    onShowCompare: () -> Unit,
    onLockScreen: () -> Unit,
    onDismiss: () -> Unit,
    playbackGroup: MoreMenuPlaybackGroup? = null,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier.widthIn(min = 200.dp),
        offset = offset,
        shape = PlayerPanelShape,
        containerColor = PlayerPanelColor,
        border = PlayerMenuBorder,
        tonalElevation = 0.dp,
        shadowElevation = 12.dp,
    ) {
        if (playbackGroup != null) {
            MoreMenuItem(
                iconRes = R.drawable.ic_slow_motion_video_white_24dp,
                label = stringResource(
                    R.string.playback_menu_item_with_value,
                    stringResource(R.string.playback_speed),
                    playbackGroup.speedLabel,
                ),
                // 与清晰度/解码器同一种写法：直接切到子菜单（expanded 从 MORE 变成 SPEED）
                onClick = playbackGroup.onOpenSpeed,
            )
            if (playbackGroup.chaptersAvailable) {
                MoreMenuItem(
                    iconRes = R.drawable.ic_skip_previous_chapter_black_32dp,
                    label = stringResource(R.string.playback_previous_chapter),
                    onClick = {
                        onDismiss()
                        playbackGroup.onPreviousChapter()
                    },
                )
                MoreMenuItem(
                    iconRes = R.drawable.ic_skip_next_chapter_black_32dp,
                    label = stringResource(R.string.playback_next_chapter),
                    onClick = {
                        onDismiss()
                        playbackGroup.onNextChapter()
                    },
                )
            }
            HorizontalDivider()
        }
        if (qualityLabel != null) {
            MoreMenuItem(
                iconRes = R.drawable.ic_settings_white_24dp,
                label = stringResource(
                    R.string.playback_menu_item_with_value,
                    stringResource(R.string.playback_quality),
                    qualityLabel,
                ),
                // 直接切到子菜单：expanded 从 MORE 变成 QUALITY，本菜单随之关闭
                onClick = onOpenQuality,
            )
        }
        if (decoderLabel != null) {
            MoreMenuItem(
                iconRes = R.drawable.ic_video_settings_white_24dp,
                label = stringResource(
                    R.string.playback_menu_item_with_value,
                    stringResource(R.string.playback_decoder),
                    decoderLabel,
                ),
                onClick = onOpenDecoder,
            )
        }
        MoreMenuItem(
            iconRes = R.drawable.ic_info_white_24dp,
            label = if (playbackStatusLabel == null) {
                stringResource(R.string.playback_info_title)
            } else {
                // 与「清晰度 · 自动」同一种写法：打开菜单就能知道画面有没有被服务端重编码，
                // 不必先点进面板再找「播放方式」那一行。
                stringResource(
                    R.string.playback_menu_item_with_value,
                    stringResource(R.string.playback_info_title),
                    playbackStatusLabel,
                )
            },
            onClick = {
                onDismiss()
                onShowInfo()
            },
        )
        if (compareAvailable) {
            MoreMenuItem(
                iconRes = R.drawable.ic_compare_white_24dp,
                label = stringResource(R.string.mpv_compare_title),
                onClick = {
                    onDismiss()
                    onShowCompare()
                },
            )
        }
        HorizontalDivider()
        MoreMenuItem(
            iconRes = R.drawable.ic_screen_lock_white_24dp,
            label = stringResource(R.string.playback_lock_screen),
            onClick = {
                onDismiss()
                onLockScreen()
            },
        )
    }
}

@Composable
private fun MoreMenuItem(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
            )
        },
        onClick = onClick,
    )
}
