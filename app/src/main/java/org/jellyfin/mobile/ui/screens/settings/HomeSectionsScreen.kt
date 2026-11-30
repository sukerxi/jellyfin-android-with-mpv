package org.jellyfin.mobile.ui.screens.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.data.item.LibraryView
import org.jellyfin.mobile.settings.HomeLayout
import org.jellyfin.mobile.settings.HomeSection
import org.jellyfin.mobile.utils.koinInject

/**
 * 首页设置：分区顺序、分区显隐，以及每个媒体库是否出现在首页。
 *
 * 对应 jellyfin-web「首页」设置里的勾选与拖动排序。原生这一版只做三件事：开关决定
 * 这一块画不画，上下箭头决定它排第几，库开关决定「我的媒体」里留哪些库。隐藏项都
 * 保留在列表里，随时能重新打开。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeSectionsScreen(
    onBack: () -> Unit,
    appPreferences: AppPreferences = koinInject(),
    viewModel: HomeSectionsViewModel = viewModel(),
) {
    val layout by appPreferences.homeLayoutFlow.collectAsStateWithLifecycle(
        initialValue = appPreferences.homeLayout,
    )
    val libraries by viewModel.libraries.collectAsStateWithLifecycle()

    Scaffold(
        modifier = Modifier.systemBarsPadding(),
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.pref_home_sections_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = { appPreferences.homeLayout = HomeLayout() },
                        // 已经是默认布局时不给操作，避免"点了没反应"的错觉。
                        enabled = layout != HomeLayout(),
                    ) {
                        Text(text = stringResource(R.string.pref_home_sections_reset))
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(modifier = Modifier.padding(innerPadding)) {
            item(key = "hint") {
                Text(
                    text = stringResource(R.string.pref_home_sections_hint),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(items = layout.order, key = { it.key }) { section ->
                val visibleIndex = layout.visibleSections.indexOf(section)
                HomeSectionRow(
                    section = section,
                    visible = layout.isVisible(section),
                    // 最后一个可见分区不能关：首页必须留一块内容区。
                    canHide = layout.visibleCount > 1,
                    canMoveUp = visibleIndex > 0,
                    canMoveDown = visibleIndex in 0 until layout.visibleSections.lastIndex,
                    onVisibleChange = { visible ->
                        // 以当前快照为基准而不是本轮组合捕获的 layout：连点两下时，
                        // 第二次点击要看到第一次的结果，否则会互相覆盖。
                        appPreferences.homeLayout =
                            appPreferences.homeLayout.withVisibility(section, visible)
                    },
                    onMove = { offset ->
                        appPreferences.homeLayout =
                            appPreferences.homeLayout.moved(section, offset)
                    },
                )
            }
            item(key = "libraries_header") {
                HomeLibrariesHeader()
            }
            when (val libraryState = libraries) {
                HomeLibrariesUiState.Loading -> item(key = "libraries_loading") {
                    LibrariesLoadingRow()
                }

                HomeLibrariesUiState.Error -> item(key = "libraries_error") {
                    LibrariesErrorRow(onRetry = viewModel::reload)
                }

                is HomeLibrariesUiState.Content -> {
                    if (libraryState.libraries.isEmpty()) {
                        item(key = "libraries_empty") {
                            LibrariesMessageRow(
                                text = stringResource(R.string.pref_home_libraries_empty),
                            )
                        }
                    } else {
                        items(items = libraryState.libraries, key = { "library_${it.id}" }) { library ->
                            HomeLibraryRow(
                                library = library,
                                visible = layout.isLibraryVisible(library.id.toString()),
                                onVisibleChange = { visible ->
                                    // 同样以当前快照为准：两次快速切换不能互相覆盖。
                                    appPreferences.homeLayout = appPreferences.homeLayout
                                        .withLibraryVisibility(library.id.toString(), visible)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSectionRow(
    section: HomeSection,
    visible: Boolean,
    canHide: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onVisibleChange: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
) {
    val title = stringResource(section.titleRes())
    val contentAlpha = if (visible) 1f else 0.6f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(section.summaryRes()),
                modifier = Modifier.padding(top = 2.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        // 隐藏项不参与排序：它在页面上没有位置，和相邻项交换只会让人以为按钮失灵。
        IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowUp,
                contentDescription = stringResource(R.string.pref_home_sections_move_up),
            )
        }
        IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(R.string.pref_home_sections_move_down),
            )
        }
        Switch(
            checked = visible,
            onCheckedChange = onVisibleChange,
            // 可见的最后一个分区要变灰：点得动却关不掉的开关比禁用的更让人困惑。
            enabled = !visible || canHide,
            // 开关旁边没有可见文字标签，读屏需要把分区名挂上去。
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun HomeLibrariesHeader() {
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 4.dp)) {
        Text(
            text = stringResource(R.string.pref_home_libraries_title),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = stringResource(R.string.pref_home_libraries_hint),
            modifier = Modifier.padding(top = 4.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * 一个库一行，不做排序。
 *
 * 库的顺序由服务端下发（管理员在后台排的），本机改顺序会和网页端、其他客户端不一致；
 * 这一版只做"看不看"，不做"排第几"，避免造出一份只在本机生效的库顺序。
 */
@Composable
private fun HomeLibraryRow(
    library: LibraryView,
    visible: Boolean,
    onVisibleChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = library.name,
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (visible) 1f else 0.6f),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Switch(
            checked = visible,
            onCheckedChange = onVisibleChange,
            modifier = Modifier.semantics { contentDescription = library.name },
        )
    }
}

@Composable
private fun LibrariesLoadingRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Text(
            text = stringResource(R.string.pref_home_libraries_loading),
            modifier = Modifier.padding(start = 12.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun LibrariesErrorRow(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.pref_home_libraries_error),
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = onRetry) {
            Text(text = stringResource(R.string.browse_retry))
        }
    }
}

@Composable
private fun LibrariesMessageRow(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@StringRes
private fun HomeSection.titleRes(): Int = when (this) {
    HomeSection.LIBRARIES -> R.string.browse_my_media
    HomeSection.RESUME -> R.string.browse_continue_watching
    HomeSection.NEXT_UP -> R.string.browse_next_up
    HomeSection.LATEST -> R.string.browse_recently_added
}

@StringRes
private fun HomeSection.summaryRes(): Int = when (this) {
    HomeSection.LIBRARIES -> R.string.pref_home_section_libraries_summary
    HomeSection.RESUME -> R.string.pref_home_section_resume_summary
    HomeSection.NEXT_UP -> R.string.pref_home_section_next_up_summary
    HomeSection.LATEST -> R.string.pref_home_section_latest_summary
}
