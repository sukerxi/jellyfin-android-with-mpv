package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jellyfin.mobile.R

/**
 * 面板内容的最大高度。
 *
 * 不能写死 520dp：小屏手机上「标题栏 + 520dp」会超过可用高度，保存按钮被顶到屏幕外。
 * 按屏高的比例给上限，短内容仍然只占自己需要的高度。用 CompositionLocal 传是因为
 * 每个面板都要用它，但它是外壳算出来的值，不该让四层面板一路往下传参数。
 */
internal val LocalSheetMaxHeight = compositionLocalOf<Dp> { 520.dp }

/**
 * 面板外壳：返回箭头 + 标题 + 一条进度条 + 可滚动的正文。
 *
 * 四层面板的骨架完全一样（返回、标题、加载、滚动、底部留白），差别只在正文，
 * 所以只抽这一层，不抽"每个面板的模板方法"。
 */
@Composable
internal fun SheetPanel(
    titleRes: Int,
    onBack: () -> Unit,
    busy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.item_action_back),
                )
            }
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
        // 0 → 1 的细进度条而不是再叠一层遮罩：用户还能看到并清理表单内容。
        if (busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = LocalSheetMaxHeight.current)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/**
 * 面板级加载态。
 *
 * 给一个固定最小高度：只转圈的话高度是 0，内容回来时整个面板会突然长高，
 * 底部按钮跟着往上跳。
 */
@Composable
internal fun SheetLoading(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 88.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.item_action_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 加载失败：与其让用户关掉菜单重进，不如就地重试。 */
@Composable
internal fun SheetRetry(onRetry: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        TextButton(onClick = onRetry) {
            Text(text = stringResource(R.string.item_action_retry))
        }
    }
}

/** 面板里的分组标题（"Current subtitles"、"File"）。 */
@Composable
internal fun SheetSectionTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleSmall)
}

/** 通栏主按钮，带自己的加载态。 */
@Composable
internal fun SheetPrimaryButton(
    text: String,
    enabled: Boolean,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(text = text)
    }
}

/** 值列表的一行：左标签固定宽度，右值占满剩余空间。 */
@Composable
internal fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** 屏幕可用高度里留给面板正文的比例，见 [LocalSheetMaxHeight]。 */
@Composable
internal fun sheetMaxHeight(): Dp = LocalConfiguration.current.screenHeightDp.dp * 0.68f
