package org.jellyfin.mobile.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.jellyfin.mobile.R
import org.jellyfin.mobile.ui.image.rememberJellyfinUserImage

/**
 * 「我的」：账号信息 + 与"整个应用"相关的入口。
 *
 * 这里是兼容模式的唯一入口。直播、书籍、服务器后台都不在原生侧，必须留一条回网页的
 * 路，但它是低频操作 —— 放在一级 tab 里一个安静的条目，比塞进首页顶栏或设置深处
 * 更容易在需要时想起来。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    serverHostname: String,
    onOpenFavorites: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWebInterface: () -> Unit,
    onSignOut: () -> Unit,
    reselectEvents: Flow<Unit> = emptyFlow(),
    viewModel: ProfileViewModel = viewModel(),
) {
    val user by viewModel.user.collectAsStateWithLifecycle()
    var confirmSignOut by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // 底栏重按「我的」：回到顶部，与首页一致。
    LaunchedEffect(reselectEvents, listState) {
        reselectEvents.collect {
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(text = stringResource(R.string.profile_title)) })
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            state = listState,
        ) {
            item(key = "header") {
                ProfileHeader(
                    name = user?.name ?: stringResource(R.string.profile_unknown_user),
                    serverHostname = serverHostname,
                    userId = user?.id,
                    imageTag = user?.imageTag,
                )
            }
            item(key = "entries") {
                Column {
                    HorizontalDivider()
                    // 收藏放在第一位：它是"我自己挑的内容"，比下载和设置更像这个页面的
                    // 主体，也解释了为什么这一页要有列表而不只是一个设置入口。
                    ProfileEntry(
                        icon = Icons.Outlined.FavoriteBorder,
                        title = stringResource(R.string.browse_favorites),
                        onClick = onOpenFavorites,
                    )
                    // 播放列表紧随收藏：两者都是"我自己组织的内容"，和下面的下载/设置
                    // 不是一类。
                    ProfileEntry(
                        icon = Icons.AutoMirrored.Outlined.PlaylistPlay,
                        title = stringResource(R.string.browse_playlists),
                        onClick = onOpenPlaylists,
                    )
                    ProfileEntry(
                        icon = Icons.Outlined.Download,
                        title = stringResource(R.string.browse_downloads),
                        onClick = onOpenDownloads,
                    )
                    ProfileEntry(
                        icon = Icons.Outlined.Settings,
                        title = stringResource(R.string.browse_settings),
                        onClick = onOpenSettings,
                    )
                    ProfileEntry(
                        icon = Icons.Outlined.Language,
                        title = stringResource(R.string.pref_web_compat_title),
                        summary = stringResource(R.string.pref_web_compat_summary),
                        onClick = onOpenWebInterface,
                    )
                }
            }
            item(key = "sign_out") {
                Column {
                    HorizontalDivider()
                    ProfileEntry(
                        icon = Icons.AutoMirrored.Outlined.Logout,
                        title = stringResource(R.string.profile_sign_out),
                        tint = MaterialTheme.colorScheme.error,
                        // 登出是动作不是入口，不给"进去看看"的箭头。
                        showChevron = false,
                        onClick = { confirmSignOut = true },
                    )
                }
            }
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(text = stringResource(R.string.profile_sign_out_title)) },
            text = { Text(text = stringResource(R.string.profile_sign_out_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSignOut = false
                        onSignOut()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.profile_sign_out),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) {
                    Text(text = stringResource(R.string.download_cancel))
                }
            },
        )
    }
}

@Composable
private fun ProfileHeader(
    name: String,
    serverHostname: String,
    userId: java.util.UUID?,
    imageTag: String?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val avatarSize = 64.dp
        Box(
            modifier = Modifier
                .size(avatarSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            // 没有头像时用首字母占位：比一块灰色圆形更能说明"这是谁"，也不用额外资源。
            Text(
                text = name.take(1).uppercase(),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val request = userId?.let { id ->
                rememberJellyfinUserImage(userId = id, tag = imageTag, size = avatarSize)
            }
            if (request != null) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = serverHostname,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProfileEntry(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    summary: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    showChevron: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = tint,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        // 与设置页一致：带箭头的行表示"点进去还有一层"，纯动作行不给箭头。
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
