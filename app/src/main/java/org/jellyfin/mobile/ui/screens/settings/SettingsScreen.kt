package org.jellyfin.mobile.ui.screens.settings

import android.content.Intent
import android.provider.Settings
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.app.StorageManager
import org.jellyfin.mobile.downloads.DownloadMethod
import org.jellyfin.mobile.player.mpv.MpvConfigManager
import org.jellyfin.mobile.settings.ExternalPlayerPackage
import org.jellyfin.mobile.settings.HomeSection
import org.jellyfin.mobile.settings.PlayerControlsLayout
import org.jellyfin.mobile.settings.VideoPlayerType
import org.jellyfin.mobile.update.UpdateCheckResult
import org.jellyfin.mobile.update.UpdateChannel
import org.jellyfin.mobile.update.UpdateChecker
import org.jellyfin.mobile.ui.components.SnackbarController
import org.jellyfin.mobile.ui.dialog.DialogCoordinator
import org.jellyfin.mobile.update.UpdateDialogStateHolder
import org.jellyfin.mobile.utils.Constants
import org.jellyfin.mobile.utils.isPackageInstalled
import org.jellyfin.mobile.utils.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenMpvConfigEditor: () -> Unit,
    onOpenHomeSections: () -> Unit,
    // 当前界面是否就是网页（从网页的「客户端设置」打开本页时为 true）。原生浏览的开关
    // 表示"现在用哪套界面"，所以在网页上要显示为关闭，否则用户会看到开关说启用新版、
    // 眼前却是网页。
    webInterfaceActive: Boolean,
    onLeaveWebInterface: () -> Unit,
    appPreferences: AppPreferences = koinInject(),
    storageManager: StorageManager = koinInject(),
    updateChecker: UpdateChecker = koinInject(),
    updateDialogState: UpdateDialogStateHolder = koinInject(),
    snackbarController: SnackbarController = koinInject(),
    dialogCoordinator: DialogCoordinator = koinInject(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val musicNotificationAlwaysDismissible by appPreferences.musicNotificationAlwaysDismissibleFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.musicNotificationAlwaysDismissible)
    val playerType by appPreferences.videoPlayerTypeFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.videoPlayerType)
    val startLandscapeVideoInLandscape by appPreferences.exoPlayerStartLandscapeVideoInLandscapeFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerStartLandscapeVideoInLandscape)
    val allowSwipeGestures by appPreferences.exoPlayerAllowSwipeGesturesFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerAllowSwipeGestures)
    val rememberBrightness by appPreferences.exoPlayerRememberBrightnessFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerRememberBrightness)
    val allowPressSpeedUp by appPreferences.exoPlayerAllowPressSpeedUpFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerAllowPressSpeedUp)
    val allowBackgroundAudio by appPreferences.exoPlayerAllowBackgroundAudioFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerAllowBackgroundAudio)
    val allowHorizontalGesture by appPreferences.exoPlayerAllowHorizontalGestureFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerAllowHorizontalGesture)
    val doubleTapPause by appPreferences.exoPlayerDoubleTapPauseFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerDoubleTapPause)
    val controlsTimeout by appPreferences.controlsTimeoutFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.controlsTimeoutMs)
    val playerControlsLayout by appPreferences.playerControlsLayoutFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.playerControlsLayout)
    val directPlayAss by appPreferences.exoPlayerDirectPlayAssFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerDirectPlayAss)
    val networkBuffer by appPreferences.exoPlayerNetworkBufferFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.exoPlayerNetworkBuffer)
    val mobileDataPlaybackPrompt by appPreferences.mobileDataPlaybackPromptFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.mobileDataPlaybackPrompt)
    val mobileDataMaxBitrate by appPreferences.mobileDataMaxBitrateFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.mobileDataMaxBitrate)
    val externalPlayerApp by appPreferences.externalPlayerAppFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.externalPlayerApp)
    val mpvCustomConfig by appPreferences.mpvCustomConfigFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.mpvCustomConfig)
    val mpvShowCompareEntry by appPreferences.mpvShowCompareEntryFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.mpvShowCompareEntry)
    val downloadMethod by appPreferences.downloadMethodFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.downloadMethod)
    val storageLocation by appPreferences.storageLocationFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.storageLocation)
    val autoCheckUpdates by appPreferences.autoCheckUpdatesFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.autoCheckUpdates)
    val silentUpdateDownload by appPreferences.silentUpdateDownloadFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.silentUpdateDownload)
    val nativeBrowseEnabled by appPreferences.nativeBrowseEnabledFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.nativeBrowseEnabled)
    // 网页界面下把开关显示为关闭；关掉它本身也是"切到网页"的写法，两种入口最终一致。
    val nativeBrowseSwitchChecked = nativeBrowseEnabled && !webInterfaceActive
    val homeLayout by appPreferences.homeLayoutFlow
        .collectAsStateWithLifecycle(initialValue = appPreferences.homeLayout)

    var choiceDialog by remember { mutableStateOf<ChoiceDialogState<*>?>(null) }
    // 手动检查更新是网络操作：进行中禁止重复触发，并在行内显示状态而不是连弹两条提示。
    var updateCheckRunning by remember { mutableStateOf(false) }

    val storageLocationPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            storageManager.changeStorageLocation(uri)
        }
    }

    // Revert the external player preference if the selected app is no longer installed
    LaunchedEffect(externalPlayerApp) {
        if (externalPlayerApp != ExternalPlayerPackage.SYSTEM_DEFAULT &&
            !context.packageManager.isPackageInstalled(externalPlayerApp)
        ) {
            appPreferences.externalPlayerApp = ExternalPlayerPackage.SYSTEM_DEFAULT
        }
    }

    fun checkForUpdates() {
        if (updateCheckRunning) return
        updateCheckRunning = true
        snackbarController.show(context.getString(R.string.update_checking))
        scope.launch {
            try {
                when (val result = updateChecker.check(ignoreDismissed = true)) {
                    is UpdateCheckResult.UpToDate ->
                        snackbarController.show(context.getString(R.string.update_up_to_date))
                    is UpdateCheckResult.UpdateAvailable ->
                        updateDialogState.requestUpdate(result.info, allowIgnore = false)
                    is UpdateCheckResult.Error ->
                        snackbarController.show(
                            result.message?.takeUnless(String::isBlank)?.let { reason ->
                                context.getString(R.string.update_check_failed_reason, reason)
                            } ?: context.getString(R.string.update_check_failed),
                        )
                }
            } finally {
                updateCheckRunning = false
            }
        }
    }

    Scaffold(
        modifier = Modifier.systemBarsPadding(),
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.activity_name_settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        // LazyColumn 而不是 Column + verticalScroll：设置项有 30 多行，一次性组合并
        // 测量全部条目，意味着进入这一页的首帧要排完 800dp 以上的内容。现在按分类卡片
        // 懒加载，只有滚到某张卡片时才组合它里面的行。
        // `isIntegratedPlayer` 被视频卡片里的多段内容共用，提前算好。
        val isIntegratedPlayer =
            playerType == VideoPlayerType.EXO_PLAYER || playerType == VideoPlayerType.MPV_PLAYER

        LazyColumn(
            modifier = Modifier.padding(innerPadding),
        ) {
            item(key = "browse") {
                SettingsSection(title = stringResource(R.string.pref_category_browse)) {
                    // 原生浏览界面（实验）。放在最上面：它决定下一帧看到的是哪套 UI，
                    // 藏在一堆播放设置后面会让人找不到开关。
                    SwitchPreferenceRow(
                        showTopDivider = false,
                        title = stringResource(R.string.pref_native_browse_title),
                        summary = stringResource(
                            if (nativeBrowseSwitchChecked) {
                                R.string.pref_native_browse_summary_on
                            } else {
                                R.string.pref_native_browse_summary_off
                            },
                        ),
                        checked = nativeBrowseSwitchChecked,
                        onCheckedChange = { checked ->
                            when {
                                // 网页正在使用中，打开开关 = 回到原生界面：
                                // 兼容模式下网页只是临时叠在上面的一层，直接退掉；
                                // 网页作为主界面时改偏好，由导航 effect 切回首页。
                                checked && webInterfaceActive -> {
                                    if (nativeBrowseEnabled) {
                                        onLeaveWebInterface()
                                    } else {
                                        appPreferences.nativeBrowseEnabled = true
                                    }
                                }

                                // 其余情况开关就是「用哪套界面」的偏好本身。
                                else -> appPreferences.nativeBrowseEnabled = checked
                            }
                        },
                    )
                    ClickPreferenceRow(
                        title = stringResource(R.string.pref_home_sections_title),
                        summary = stringResource(
                            R.string.pref_home_sections_summary,
                            homeLayout.visibleCount,
                            HomeSection.entries.size,
                        ),
                        enabled = nativeBrowseEnabled,
                        onClick = onOpenHomeSections,
                    )
                    // 「打开网页界面」不在这里：兼容模式是低频入口，统一放在「我的」，
                    // 设置页只负责"用哪套界面"这个开关，避免同一件事有两个入口。
                }
            }

            item(key = "music_player") {
                SettingsSection(title = stringResource(R.string.pref_category_music_player)) {
                    // Music player
                    SwitchPreferenceRow(
                        showTopDivider = false,
                        title = stringResource(R.string.pref_music_notification_always_dismissible_title),
                        summary = stringResource(
                            if (musicNotificationAlwaysDismissible) {
                                R.string.pref_music_notification_always_dismissible_summary_on
                            } else {
                                R.string.pref_music_notification_always_dismissible_summary_off
                            },
                        ),
                        checked = musicNotificationAlwaysDismissible,
                        onCheckedChange = { appPreferences.musicNotificationAlwaysDismissible = it },
                    )
                }
            }

            item(key = "video_player") {
                // 视频相关的所有行放在同一张卡片里（类型 / 内核选项 / 移动网络 / 外置 / 字幕）。
                // 之前它们各占一个 item，卡片化后拆开就会变成一堆无标题的碎卡片；
                // 合并后仍按分类懒加载，页面上不会一次性组合全部设置。
                SettingsSection(title = stringResource(R.string.pref_category_video_player)) {
                    SingleSelectPreferenceRow(
                        showTopDivider = false,
                        title = stringResource(R.string.pref_video_player_type_title),
                        items = videoPlayerOptions,
                        selectedKey = playerType,
                        onClick = {
                            choiceDialog = ChoiceDialogState(
                                title = context.getString(R.string.pref_video_player_type_title),
                                items = videoPlayerOptions,
                                selectedKey = playerType,
                                onSelect = { appPreferences.videoPlayerType = it },
                            )
                        },
                    )
                    if (isIntegratedPlayer) {
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_exoplayer_start_landscape_video_in_landscape),
                            checked = startLandscapeVideoInLandscape,
                            onCheckedChange = { appPreferences.exoPlayerStartLandscapeVideoInLandscape = it },
                        )
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_exoplayer_allow_brightness_volume_gesture),
                            checked = allowSwipeGestures,
                            onCheckedChange = { appPreferences.exoPlayerAllowSwipeGestures = it },
                        )
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_exoplayer_remember_brightness),
                            checked = rememberBrightness,
                            enabled = allowSwipeGestures,
                            onCheckedChange = { checked ->
                                appPreferences.exoPlayerRememberBrightness = checked
                                if (!checked) {
                                    appPreferences.exoPlayerBrightness = BRIGHTNESS_OVERRIDE_NONE
                                }
                            },
                        )
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_exoplayer_allow_press_speed_up),
                            summary = stringResource(R.string.pref_exoplayer_allow_press_speed_up_summary),
                            checked = allowPressSpeedUp,
                            onCheckedChange = { appPreferences.exoPlayerAllowPressSpeedUp = it },
                        )
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_exoplayer_allow_background_audio),
                            summary = stringResource(R.string.pref_exoplayer_allow_background_audio_summary),
                            checked = allowBackgroundAudio,
                            onCheckedChange = { appPreferences.exoPlayerAllowBackgroundAudio = it },
                        )
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_exoplayer_allow_horizontal_gesture),
                            summary = stringResource(R.string.pref_exoplayer_allow_horizontal_gesture_summary),
                            checked = allowHorizontalGesture,
                            onCheckedChange = { appPreferences.exoPlayerAllowHorizontalGesture = it },
                        )
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_exoplayer_double_tap_pause),
                            summary = stringResource(R.string.pref_exoplayer_double_tap_pause_summary),
                            checked = doubleTapPause,
                            onCheckedChange = { appPreferences.exoPlayerDoubleTapPause = it },
                        )
                        // 「控件多久后自动隐藏」：之前固定 4 秒且不可改，读标题/看音轨常被打断。
                        // 暂停时与手指按住时同样不隐藏（见 PlayerScreen 的 controlsSuppressed）。
                        SingleSelectPreferenceRow(
                            title = stringResource(R.string.pref_controls_timeout),
                            summary = listOfNotNull(
                                controlsTimeoutOptions.find { it.key == controlsTimeout }?.let { stringResource(it.titleRes) },
                                stringResource(R.string.pref_controls_timeout_summary),
                            ).joinToString(" · "),
                            items = controlsTimeoutOptions,
                            selectedKey = controlsTimeout,
                            onClick = {
                                choiceDialog = ChoiceDialogState(
                                    title = context.getString(R.string.pref_controls_timeout),
                                    items = controlsTimeoutOptions,
                                    selectedKey = controlsTimeout,
                                    onSelect = { appPreferences.controlsTimeoutMs = it },
                                )
                            },
                        )
                        // 「播放控件布局」：经典（画面正中一排播放控制）与精简（画面中部留空，
                        // 播放/下一集落到底排最左，其余收进右上角菜单）两套，默认经典。
                        SingleSelectPreferenceRow(
                            title = stringResource(R.string.pref_player_controls_layout),
                            summary = listOfNotNull(
                                playerControlsLayoutOptions.find { it.key == playerControlsLayout }
                                    ?.let { stringResource(it.titleRes) },
                                stringResource(R.string.pref_player_controls_layout_summary),
                            ).joinToString(" · "),
                            items = playerControlsLayoutOptions,
                            selectedKey = playerControlsLayout,
                            onClick = {
                                choiceDialog = ChoiceDialogState(
                                    title = context.getString(R.string.pref_player_controls_layout),
                                    items = playerControlsLayoutOptions,
                                    selectedKey = playerControlsLayout,
                                    onSelect = { appPreferences.playerControlsLayout = it },
                                )
                            },
                        )
                        // 「播放缓冲区大小」：ExoPlayer 用它设置缓冲时长，mpv 用它设置 demuxer 预读
                        // 时长与缓存上限；蜂窝网络下两个引擎都会自动收紧一档。
                        val networkBufferSummary = listOfNotNull(
                            networkBufferOptions.find { it.key == networkBuffer }?.let { stringResource(it.titleRes) },
                            stringResource(R.string.pref_playback_buffer_mobile_note),
                        ).joinToString(" · ")
                        SingleSelectPreferenceRow(
                            title = stringResource(R.string.pref_exoplayer_network_buffer),
                            summary = networkBufferSummary,
                            items = networkBufferOptions,
                            selectedKey = networkBuffer,
                            onClick = {
                                choiceDialog = ChoiceDialogState(
                                    title = context.getString(R.string.pref_exoplayer_network_buffer),
                                    items = networkBufferOptions,
                                    selectedKey = networkBuffer,
                                    onSelect = { appPreferences.exoPlayerNetworkBuffer = it },
                                )
                            },
                        )
                    }
                    when (playerType) {
                        VideoPlayerType.EXO_PLAYER -> {
                            // The preference is only ever changed from the settings screen - never
                            // while a video is playing - so there is nothing to gate here: a session
                            // that ends up transcoding simply does not use the renderer
                            // (see AppPreferences.resolveExoPlayerDirectPlayAss).
                            SwitchPreferenceRow(
                                title = stringResource(R.string.pref_exoplayer_direct_play_ass),
                                summary = stringResource(R.string.pref_exoplayer_direct_play_ass_description),
                                checked = directPlayAss,
                                onCheckedChange = { appPreferences.exoPlayerDirectPlayAss = it },
                            )
                        }
                        VideoPlayerType.MPV_PLAYER -> {
                            val optionCount = MpvConfigManager.countOptions(mpvCustomConfig)
                            val mpvSummary = if (optionCount == 0) {
                                stringResource(R.string.pref_mpv_custom_config_summary_empty)
                            } else {
                                stringResource(R.string.pref_mpv_custom_config_summary_count, optionCount)
                            }
                            ClickPreferenceRow(
                                title = stringResource(R.string.pref_mpv_custom_config),
                                summary = mpvSummary,
                                onClick = onOpenMpvConfigEditor,
                            )
                            SwitchPreferenceRow(
                                title = stringResource(R.string.pref_mpv_compare_entry),
                                summary = stringResource(R.string.pref_mpv_compare_entry_summary),
                                checked = mpvShowCompareEntry,
                                onCheckedChange = { appPreferences.mpvShowCompareEntry = it },
                            )
                        }
                        else -> Unit
                    }
                    // 移动网络（蜂窝）播放：是否先弹窗确认，以及确认降码率时使用的档位。
                    if (isIntegratedPlayer) {
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_mobile_data_prompt_title),
                            summary = stringResource(R.string.pref_mobile_data_prompt_summary),
                            checked = mobileDataPlaybackPrompt,
                            onCheckedChange = { appPreferences.mobileDataPlaybackPrompt = it },
                        )
                        SingleSelectPreferenceRow(
                            title = stringResource(R.string.pref_mobile_data_bitrate_title),
                            items = mobileDataBitrateOptions,
                            selectedKey = mobileDataMaxBitrate,
                            onClick = {
                                choiceDialog = ChoiceDialogState(
                                    title = context.getString(R.string.pref_mobile_data_bitrate_title),
                                    items = mobileDataBitrateOptions,
                                    selectedKey = mobileDataMaxBitrate,
                                    onSelect = { appPreferences.mobileDataMaxBitrate = it },
                                )
                            },
                        )
                    }
                    if (playerType == VideoPlayerType.EXTERNAL_PLAYER) {
                        // 已安装列表只在进入组合时查一次：PackageManager 查询是跨进程调用，
                        // 放在每次重组里会在切开关时白跑六次。
                        val externalPlayerOptions = remember(context) {
                            listOf(
                                ChoiceItem(
                                    ExternalPlayerPackage.SYSTEM_DEFAULT,
                                    R.string.external_player_system_default,
                                    R.string.external_player_system_default_description,
                                ),
                                ChoiceItem(
                                    ExternalPlayerPackage.MPV_PLAYER,
                                    R.string.external_player_mpv,
                                    R.string.external_player_mpv_description,
                                ),
                                ChoiceItem(
                                    ExternalPlayerPackage.MX_PLAYER_FREE,
                                    R.string.external_player_mx_player_free,
                                    R.string.external_player_mx_player_free_description,
                                ),
                                ChoiceItem(
                                    ExternalPlayerPackage.MX_PLAYER_PRO,
                                    R.string.external_player_mx_player_pro,
                                    R.string.external_player_mx_player_pro_description,
                                ),
                                ChoiceItem(
                                    ExternalPlayerPackage.VLC_PLAYER,
                                    R.string.external_player_vlc_player,
                                    R.string.external_player_vlc_player_description,
                                ),
                                ChoiceItem(
                                    ExternalPlayerPackage.MPVKT_PLAYER,
                                    R.string.external_player_mpvkt,
                                    R.string.external_player_mpvkt_description,
                                ),
                            ).filter { item ->
                                item.key == ExternalPlayerPackage.SYSTEM_DEFAULT ||
                                    context.packageManager.isPackageInstalled(item.key)
                            }
                        }
                        SingleSelectPreferenceRow(
                            title = stringResource(R.string.external_player_app),
                            items = externalPlayerOptions,
                            selectedKey = externalPlayerApp,
                            onClick = {
                                choiceDialog = ChoiceDialogState(
                                    title = context.getString(R.string.external_player_app),
                                    items = externalPlayerOptions,
                                    selectedKey = externalPlayerApp,
                                    onSelect = { appPreferences.externalPlayerApp = it },
                                )
                            },
                        )
                    }
                    val subtitleSettingsIntent = remember { Intent(Settings.ACTION_CAPTIONING_SETTINGS) }
                    if (subtitleSettingsIntent.resolveActivity(context.packageManager) != null) {
                        ClickPreferenceRow(
                            title = stringResource(R.string.pref_subtitle_style),
                            summary = stringResource(R.string.pref_subtitle_style_summary),
                            onClick = { context.startActivity(subtitleSettingsIntent) },
                        )
                    }
                }
            }

            item(key = "downloads") {
                SettingsSection(title = stringResource(R.string.pref_category_downloads)) {
                    // Downloads
                    SingleSelectPreferenceRow(
                        showTopDivider = false,
                        title = stringResource(R.string.network_title),
                        items = downloadMethodOptions,
                        selectedKey = downloadMethod.intValue,
                        onClick = {
                            choiceDialog = ChoiceDialogState(
                                title = context.getString(R.string.network_title),
                                items = downloadMethodOptions,
                                selectedKey = downloadMethod.intValue,
                                onSelect = { key ->
                                    DownloadMethod.fromInt(key)?.let { appPreferences.downloadMethod = it }
                                },
                            )
                        },
                    )

                    // DocumentFile 查询会走 ContentResolver，放在组合里每重组一次就查一次；
                    // 只有存储位置真的变了才重新解析显示名。选择器直接用持久化的 URI，
                    // 不再为了拿 .uri 额外解析一次目录。
                    val storageLocationName = remember(storageLocation) {
                        storageLocation?.toUri()?.let { DocumentFile.fromTreeUri(context, it)?.name }
                    }
                    ClickPreferenceRow(
                        title = stringResource(R.string.pref_download_location),
                        summary = storageLocationName ?: stringResource(R.string.menu_item_none),
                        onClick = {
                            storageLocationPicker.launch(
                                storageLocation?.toUri() ?: storageManager.defaultStorageLocation,
                            )
                        },
                    )
                }
            }

            item(key = "updates") {
                // Updates（debug 包无法被 release APK 覆盖安装，不展示更新设置）
                if (updateChecker.isSupported) {
                    SettingsSection(title = stringResource(R.string.pref_category_update)) {
                        val channelName = if (updateChecker.currentChannel == UpdateChannel.GITHUB) {
                            stringResource(R.string.update_channel_github)
                        } else {
                            stringResource(R.string.update_channel_cnb)
                        }
                        // 渠道由安装包决定，不是可选项：用只读信息行呈现，避免「灰掉但不知道为什么」。
                        PreferenceRow(
                            title = stringResource(R.string.pref_update_channel),
                            summary = stringResource(R.string.pref_update_channel_summary, channelName),
                            enabled = true,
                            onClick = null,
                            trailing = null,
                            showTopDivider = false,
                        )
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_auto_check_updates),
                            summary = stringResource(R.string.pref_auto_check_updates_summary),
                            checked = autoCheckUpdates,
                            onCheckedChange = { appPreferences.autoCheckUpdates = it },
                        )
                        SwitchPreferenceRow(
                            title = stringResource(R.string.pref_silent_download),
                            summary = stringResource(R.string.pref_silent_download_summary),
                            checked = silentUpdateDownload,
                            onCheckedChange = { appPreferences.silentUpdateDownload = it },
                        )
                        ClickPreferenceRow(
                            title = stringResource(R.string.pref_check_update),
                            summary = if (updateCheckRunning) {
                                stringResource(R.string.update_checking)
                            } else {
                                stringResource(R.string.pref_check_update_summary)
                            },
                            showProgress = updateCheckRunning,
                            onClick = { checkForUpdates() },
                        )
                    }
                }
            }
        }
    }

    val choiceDialogVisible = choiceDialog != null
    choiceDialog?.let { dialog ->
        SingleSelectDialog(
            dialog = dialog,
            onDismiss = { choiceDialog = null },
        )
    }

    // 单选框（含「视频播放器类型」）显示期间，通知根宿主 AppDialogHost 摘掉自己的窗口。
    // 两边都是带 FLAG_DIM_BEHIND 的独立窗口：同时存在时 dim 叠加（整屏变暗），后挂的
    // 窗口还会盖住选择框并接管触摸 —— 这正是「点播放器类型，框没出来、屏幕却暗了、
    // 点哪儿都没反应」的成因。绑定状态而不是在 onClick 里置位：选中项、点外部、按返回，
    // 乃至设置页在对话框打开时被弹出返回栈，占用都一定会被释放，不会留下永久遮罩。
    DisposableEffect(choiceDialogVisible) {
        if (choiceDialogVisible) {
            dialogCoordinator.onPageDialogShown()
            onDispose { dialogCoordinator.onPageDialogDismissed() }
        } else {
            dialogCoordinator.onPageDialogDismissed()
            onDispose { }
        }
    }
}

/**
 * 一个设置分区：标题在卡片外，行内容在圆角卡片里。
 * 只负责视觉分组；点击、开关与读屏语义仍由 [PreferenceRow] 提供。
 */
@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsCategoryHeader(title = title)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer),
            content = content,
        )
    }
}

@Composable
private fun SettingsCategoryHeader(title: String) {
    Text(
        text = title,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
            // 读屏把每个分类当作标题，长列表里可以按标题跳转。
            .semantics { heading() },
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
private fun PreferenceRow(
    title: String,
    summary: String?,
    enabled: Boolean,
    onClick: (() -> Unit)?,
    trailing: @Composable (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** 卡片内第一行不画上分隔线，避免和卡片上边缘贴成一条双线。 */
    showTopDivider: Boolean = true,
    /** 非 null 时整行按开关语义处理，与 [onClick] 互斥。 */
    toggleValue: Boolean? = null,
    onToggle: ((Boolean) -> Unit)? = null,
) {
    val contentAlpha = if (enabled) 1f else 0.38f
    Column(modifier = modifier.fillMaxWidth()) {
        if (showTopDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    when {
                        // 开关行整行做成一个 Switch 语义节点：行和 Switch 各自可点会被读屏读成
                        // 两个可操作项，且焦点顺序里"点开关"和"点这一行"是两回事。
                        enabled && toggleValue != null && onToggle != null -> Modifier.toggleable(
                            value = toggleValue,
                            enabled = true,
                            role = Role.Switch,
                            onValueChange = onToggle,
                        )
                        enabled && onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
                        else -> Modifier
                    },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (summary != null) {
                    Text(
                        text = summary,
                        modifier = Modifier.padding(top = 2.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (trailing != null) {
                trailing()
            }
        }
    }
}

@Composable
private fun SwitchPreferenceRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    showTopDivider: Boolean = true,
) {
    PreferenceRow(
        title = title,
        summary = summary,
        enabled = enabled,
        onClick = null,
        modifier = modifier,
        showTopDivider = showTopDivider,
        toggleValue = checked,
        onToggle = onCheckedChange,
        trailing = {
            Switch(
                checked = checked,
                enabled = enabled,
                // 点击由整行的 toggleable 处理，Switch 不再自带一份 pointer input。
                onCheckedChange = null,
            )
        },
    )
}

@Composable
private fun ClickPreferenceRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    showProgress: Boolean = false,
    showTopDivider: Boolean = true,
) {
    PreferenceRow(
        title = title,
        summary = summary,
        enabled = enabled,
        onClick = onClick,
        modifier = modifier,
        showTopDivider = showTopDivider,
        // 有箭头才是"点进去"的行；开关行由 Switch 自己表达，禁用行不给箭头，
        // 避免"看起来能点但点不动"；进行中的网络操作把箭头换成转圈。
        trailing = when {
            showProgress -> {
                {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }
            enabled -> {
                { PreferenceChevron() }
            }
            else -> null
        },
    )
}

/** 可点行的尾部箭头：给整行一个"这里能进去"的可视暗示。 */
@Composable
private fun PreferenceChevron() {
    Icon(
        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun <T> SingleSelectPreferenceRow(
    title: String,
    items: List<ChoiceItem<T>>,
    selectedKey: T,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = items.find { it.key == selectedKey }?.let { stringResource(it.titleRes) },
    showTopDivider: Boolean = true,
) {
    PreferenceRow(
        title = title,
        summary = summary,
        enabled = true,
        onClick = onClick,
        modifier = modifier,
        showTopDivider = showTopDivider,
        trailing = { PreferenceChevron() },
    )
}

@Composable
private fun SingleSelectDialog(
    dialog: ChoiceDialogState<*>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // 显式固定窗口行为：可返回、可点外部关闭、平台默认宽度。选择框与它的 scrim
        // 是同一个窗口 —— scrim 只压暗背景，不拦截框内点击；这里不给窗口任何
        // 「不可取消 / 触摸模态」的机会，避免它留在屏幕上变成一层关不掉的死遮罩。
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = true,
        ),
        title = {
            Text(text = dialog.title, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                dialog.items.forEach { item ->
                    val selected = item.key == dialog.selectedKey
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 整行一个 RadioButton 语义节点：行和圆钮各挂一份点击，
                            // 读屏会把它读成两个可操作项，水波纹也会叠两层。
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = {
                                    if (!selected) dialog.select(item.key)
                                    onDismiss()
                                },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = null,
                        )
                        Column {
                            Text(
                                text = stringResource(item.titleRes),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            val itemSummary = item.summaryRes
                            if (itemSummary != null) {
                                Text(
                                    text = stringResource(itemSummary),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            // 「关闭」而不是「取消」：这里的按钮不撤销任何东西，选中即生效。
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.close))
            }
        },
    )
}

private class ChoiceItem<T>(
    val key: T,
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int? = null,
)

private class ChoiceDialogState<T>(
    val title: String,
    val items: List<ChoiceItem<T>>,
    val selectedKey: T,
    private val onSelect: (T) -> Unit,
) {
    /**
     * key 只可能来自 [items]，所以这里的强转是封闭的。
     * 调用点因此不必再写 `it as String` / `key as Int` 这类打开类型的转换。
     */
    fun select(key: Any?) {
        @Suppress("UNCHECKED_CAST")
        onSelect(key as T)
    }
}

// 选项集合只依赖资源 id 与常量，不随重组变化；提成文件级常量避免每次重组重新分配。
private val videoPlayerOptions = listOf(
    ChoiceItem(VideoPlayerType.WEB_PLAYER, R.string.video_player_web, R.string.video_player_web_description),
    ChoiceItem(VideoPlayerType.MPV_PLAYER, R.string.video_player_mpv, R.string.video_player_mpv_description),
    ChoiceItem(VideoPlayerType.EXO_PLAYER, R.string.video_player_integrated, R.string.video_player_native_description),
    ChoiceItem(
        VideoPlayerType.EXTERNAL_PLAYER,
        R.string.video_player_external,
        R.string.video_player_external_description,
    ),
)

private val controlsTimeoutOptions = listOf(
    ChoiceItem(Constants.CONTROLS_TIMEOUT_SHORT, R.string.controls_timeout_short),
    ChoiceItem(Constants.CONTROLS_TIMEOUT_DEFAULT, R.string.controls_timeout_default),
    ChoiceItem(Constants.CONTROLS_TIMEOUT_LONG, R.string.controls_timeout_long),
    ChoiceItem(Constants.CONTROLS_TIMEOUT_NEVER, R.string.controls_timeout_never),
)

private val playerControlsLayoutOptions = listOf(
    ChoiceItem(
        PlayerControlsLayout.CLASSIC,
        R.string.player_controls_layout_classic,
        R.string.player_controls_layout_classic_description,
    ),
    ChoiceItem(
        PlayerControlsLayout.COMPACT,
        R.string.player_controls_layout_compact,
        R.string.player_controls_layout_compact_description,
    ),
)

private val networkBufferOptions = listOf(
    ChoiceItem(
        Constants.NETWORK_BUFFER_AUTO,
        R.string.network_buffer_auto,
        R.string.network_buffer_auto_description,
    ),
    ChoiceItem(
        Constants.NETWORK_BUFFER_LARGE,
        R.string.network_buffer_large,
        R.string.network_buffer_large_description,
    ),
    ChoiceItem(
        Constants.NETWORK_BUFFER_EXTRA_LARGE,
        R.string.network_buffer_extra_large,
        R.string.network_buffer_extra_large_description,
    ),
)

private val mobileDataBitrateOptions = listOf(
    ChoiceItem(Constants.MOBILE_DATA_BITRATE_480P, R.string.mobile_data_bitrate_480p),
    ChoiceItem(Constants.MOBILE_DATA_BITRATE_720P, R.string.mobile_data_bitrate_720p),
    ChoiceItem(Constants.MOBILE_DATA_BITRATE_1080P, R.string.mobile_data_bitrate_1080p),
)

private val downloadMethodOptions = listOf(
    ChoiceItem(
        DownloadMethod.WIFI_ONLY.intValue,
        R.string.wifi_only,
        R.string.wifi_only_summary,
    ),
    ChoiceItem(
        DownloadMethod.MOBILE_DATA.intValue,
        R.string.mobile_data,
        R.string.mobile_data_summary,
    ),
    ChoiceItem(
        DownloadMethod.MOBILE_AND_ROAMING.intValue,
        R.string.mobile_data_and_roaming,
        R.string.mobile_data_and_roaming_summary,
    ),
)
