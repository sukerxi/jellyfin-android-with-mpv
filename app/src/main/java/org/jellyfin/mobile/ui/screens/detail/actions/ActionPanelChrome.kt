package org.jellyfin.mobile.ui.screens.detail.actions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jellyfin.mobile.R

/**
 * 「更多」菜单的内容最大高度。
 *
 * 不能写死 520dp：小屏手机上「标题栏 + 520dp」会超过可用高度，最后一项被顶到屏幕外。
 * 按屏高的比例给上限，短内容仍然只占自己需要的高度。用 CompositionLocal 传是因为
 * 菜单外壳算出来的值，不该让菜单内容一路往下传参数。
 */
internal val LocalSheetMaxHeight = compositionLocalOf<Dp> { 520.dp }

/**
 * 编辑页外壳：顶栏（返回 / 标题 / 主操作）+ 占满整屏的滚动正文。
 *
 * 元数据、图片、字幕、媒体信息原来都装在可下拉收起的 ModalBottomSheet 里。字段一多就出
 * 问题：表单滚到顶部再往下拉，手势被面板当成「收起」，半屏没保存的修改跟着一起没了。
 * 编辑是一个任务，不是一次临时选择，所以改成整页 —— 下拉手势收不掉，只能显式返回；
 * 有未保存修改时，返回前先问一句。
 *
 * 系统返回键和左上角箭头走同一条路径（[onBack]），否则「按返回键」会绕过未保存确认。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorScaffold(
    titleRes: Int,
    onBack: () -> Unit,
    subtitle: String? = null,
    busy: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 键盘弹起时只压缩正文，顶栏留着（还能点保存/返回）。和导航栏取并集，
                // 免得键盘上方再多出一条导航栏高度的空白。
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
        ) {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.item_action_back),
                        )
                    }
                },
                title = {
                    // 整页盖住了详情，标题里带上条目名才知道自己在改哪一个。
                    Column {
                        Text(
                            text = stringResource(titleRes),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = actions,
            )
            // 0 → 1 的细进度条而不是再叠一层遮罩：用户还能看到并清理表单内容。
            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}

/**
 * 面板级加载态。
 *
 * 给一个固定最小高度：只转圈的话高度是 0，内容回来时整个面板会突然长高，
 * 底部按钮跟着往上跳。
 */
@Composable
internal fun PanelLoading(modifier: Modifier = Modifier) {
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
internal fun PanelRetry(onRetry: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        TextButton(onClick = onRetry) {
            Text(text = stringResource(R.string.item_action_retry))
        }
    }
}

/** 面板里的分组标题（"字幕"、"文件"）。 */
@Composable
internal fun PanelSectionTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleSmall)
}

/** 通栏主按钮，带自己的加载态。 */
@Composable
internal fun PanelPrimaryButton(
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

/** 菜单可用高度占屏幕的比例，见 [LocalSheetMaxHeight]。 */
@Composable
internal fun sheetMaxHeight(): Dp = LocalConfiguration.current.screenHeightDp.dp * 0.68f
