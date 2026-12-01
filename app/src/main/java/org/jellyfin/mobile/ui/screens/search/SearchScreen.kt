package org.jellyfin.mobile.ui.screens.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.jellyfin.mobile.R
import org.jellyfin.mobile.ui.components.BrowseEmpty
import org.jellyfin.mobile.ui.components.BrowseError
import org.jellyfin.mobile.ui.components.BrowseLoading
import org.jellyfin.mobile.ui.components.MediaGrid
import java.util.UUID

/**
 * 全库搜索。
 *
 * 不做"搜索历史"和"热门推荐"：这两个都要额外的本地存储与服务端请求，而它们解决的
 * 是"不知道搜什么"的问题 —— 手机端这个场景更多由首页承担。输入框自动聚焦，
 * 进页面就能打字。
 *
 * 它是底栏的一级页而不是弹出来的浮层：来回切 tab 会回到同一份结果，清空输入才算
 * 真正离开这次搜索。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onItemClick: (UUID) -> Unit,
    reselectEvents: Flow<Unit> = emptyFlow(),
    viewModel: SearchViewModel = viewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()

    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }
    // 底栏重按搜索：重新聚焦输入框并拉起键盘，而不是什么都不发生。
    LaunchedEffect(reselectEvents) {
        reselectEvents.collect {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = viewModel::updateQuery,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    placeholder = { Text(text = stringResource(R.string.browse_search_hint)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateQuery("") }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.browse_clear),
                                )
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    // 结果已经在输入时自动刷新，回车只是收键盘，不需要再发一次请求。
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                )
            }

            when (val current = state) {
                SearchUiState.Idle -> BrowseEmpty(message = stringResource(R.string.browse_search_prompt))
                SearchUiState.Loading -> BrowseLoading()
                SearchUiState.Error -> BrowseError(
                    message = stringResource(R.string.browse_error),
                    onRetry = viewModel::retry,
                )

                is SearchUiState.Results -> {
                    if (current.items.isEmpty()) {
                        BrowseEmpty(message = stringResource(R.string.browse_search_empty, query.trim()))
                    } else {
                        // 与媒体库/收藏共用同一个网格：列宽、卡片尺寸、空态逻辑只维护一份。
                        // 搜出来的是全量结果，没有下一页，endReached 恒为 true。
                        MediaGrid(
                            items = current.items,
                            loadingMore = false,
                            endReached = true,
                            onItemClick = { onItemClick(it.id) },
                            onLoadMore = {},
                            // 换关键词后回到顶部：沿用上一个词的滚动偏移会落在一片空白里。
                            resetKey = query,
                            // 输入法弹出时让结果的底部让出键盘高度，最后一行不再被挡住。
                            modifier = Modifier.imePadding(),
                        )
                    }
                }
            }
        }
    }
}
