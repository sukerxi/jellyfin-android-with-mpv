package org.jellyfin.mobile.utils

import android.app.PendingIntent
import android.media.session.PlaybackState
import android.util.Rational
import org.jellyfin.mobile.BuildConfig

@Suppress("MagicNumber")
object Constants {
    // App Info
    const val APP_INFO_NAME = "Jellyfin for Android"
    const val APP_INFO_VERSION: String = BuildConfig.VERSION_NAME

    // Webapp constants
    const val MINIMUM_WEB_VIEW_VERSION = 80
    const val SHOW_PROGRESS_BAR_DELAY = 1000L
    const val INITIAL_CONNECTION_TIMEOUT = 10000L // 10 seconds

    /**
     * 首屏渲染的等待上限。
     *
     * 主 bundle 请求被拦截只代表「页面开始加载」，真正的 bundle 还要走网络下载。
     * 超过这个时间仍没有渲染出任何内容，就按加载失败处理（可重试），
     * 避免网络不稳时停在永久黑屏上。
     */
    const val WEBAPP_RENDER_TIMEOUT = 20000L

    /**
     * 主 bundle 下载完之后，留给 React 挂载的时间。
     *
     * [WEBAPP_RENDER_TIMEOUT] 是从「bundle 开始下载」算起的，慢设备上光下载就能吃掉
     * 整个预算，于是刚下载完就被判成渲染超时，先闪一下错误页再被渲染信号收掉。
     * bundle 下载完成时重新计这一段，只考核挂载。
     */
    const val WEBAPP_RENDER_GRACE = 10000L
    val MAIN_BUNDLE_PATH_REGEX = Regex(""".*/main\.[^/\s]+\.bundle\.js""")
    const val CAST_SDK_PATH = "cast_sender.js"
    const val SESSION_CAPABILITIES_PATH = "sessions/capabilities/full"

    const val FRAGMENT_CONNECT_EXTRA_ERROR = "org.jellyfin.mobile.intent.extra.ERROR"
    const val FRAGMENT_WEB_VIEW_EXTRA_SERVER = "org.jellyfin.mobile.intent.extra.SERVER"

    // Preference keys
    const val PREF_SERVER_ID = "pref_server_id"
    const val PREF_USER_ID = "pref_user_id"
    /** 原生浏览界面（实验）。关闭时仍是原来的 WebView 界面。 */
    const val PREF_NATIVE_BROWSE = "pref_native_browse"
    /** 首页分区顺序，逗号分隔的 [org.jellyfin.mobile.settings.HomeSection.key]。 */
    const val PREF_HOME_SECTION_ORDER = "pref_home_section_order"
    /** 首页被隐藏的分区，逗号分隔；空串表示全部显示。 */
    const val PREF_HOME_SECTION_HIDDEN = "pref_home_section_hidden"
    /** 首页不展示的媒体库 ID，逗号分隔；空串表示全部显示。 */
    const val PREF_HOME_SECTION_HIDDEN_LIBRARIES = "pref_home_section_hidden_libraries"

    /**
     * 媒体库排序偏好的键前缀，完整键是「前缀 + 库 ID」。
     *
     * 按库隔离：电影库按年份、番剧库按添加日期互不覆盖；换服务器后库 ID 不同，
     * 旧设置也不会串到新服务器的库上。
     */
    const val PREF_LIBRARY_SORT_PREFIX = "pref_library_sort_"
    const val PREF_INSTANCE_URL = "pref_instance_url"
    const val PREF_IGNORE_BATTERY_OPTIMIZATIONS = "pref_ignore_battery_optimizations"
    const val PREF_IGNORE_WEBVIEW_CHECKS = "pref_ignore_webview_checks"
    const val PREF_IGNORE_BLUETOOTH_PERMISSION = "pref_ignore_bluetooth_permission"
    const val PREF_DOWNLOAD_METHOD = "pref_download_method"
    const val PREF_MUSIC_NOTIFICATION_ALWAYS_DISMISSIBLE = "pref_music_notification_always_dismissible"
    const val PREF_VIDEO_PLAYER_TYPE = "pref_video_player_type"
    const val PREF_EXOPLAYER_START_LANDSCAPE_VIDEO_IN_LANDSCAPE = "pref_exoplayer_start_landscape_video_in_landscape"
    const val PREF_EXOPLAYER_ALLOW_SWIPE_GESTURES = "pref_exoplayer_allow_swipe_gestures"

    /**
     * 长按倍速开关。
     *
     * 键名里的 "press_speed_up" 是历史命名，语义与它字面一致：只控制「长按画面临时倍速」。
     * 键名不能改：DataStore 里已经落盘的取值要靠它找回来。
     */
    const val PREF_EXOPLAYER_ALLOW_PRESS_SPEED_UP = "pref_exoplayer_allow_press_speed_up"
    const val PREF_EXOPLAYER_REMEMBER_BRIGHTNESS = "pref_exoplayer_remember_brightness"
    const val PREF_EXOPLAYER_BRIGHTNESS = "pref_exoplayer_brightness"
    const val PREF_EXOPLAYER_ALLOW_BACKGROUND_AUDIO = "pref_exoplayer_allow_background_audio"
    const val PREF_EXOPLAYER_ALLOW_HORIZONTAL_GESTURE = "pref_exoplayer_allow_horizontal_gesture"
    const val PREF_EXOPLAYER_DOUBLE_TAP_PAUSE = "pref_exoplayer_double_tap_pause"
    const val PREF_CONTROLS_TIMEOUT = "pref_controls_timeout"
    const val PREF_EXOPLAYER_DIRECT_PLAY_ASS = "pref_exoplayer_direct_play_ass"
    const val PREF_EXOPLAYER_NETWORK_BUFFER = "pref_exoplayer_network_buffer"
    const val NETWORK_BUFFER_AUTO = "auto"
    const val NETWORK_BUFFER_LARGE = "large"
    const val NETWORK_BUFFER_EXTRA_LARGE = "extra_large"

    /**
     * 「播放缓冲区大小」档位在 mpv 侧的落地参数：预读时长（cache-secs，秒）与 demuxer 缓存
     * 上限（demuxer-max-bytes，字节）。蜂窝网络下各档位自动降一档，减少移动流量消耗。
     */
    const val MPV_BUFFER_CACHE_SECS_LARGE = 120.0
    const val MPV_BUFFER_CACHE_SECS_EXTRA_LARGE = 240.0
    const val MPV_BUFFER_CACHE_SECS_LARGE_MOBILE = 60.0
    const val MPV_BUFFER_CACHE_SECS_EXTRA_LARGE_MOBILE = 120.0

    const val MPV_BUFFER_MAX_BYTES_AUTO_MOBILE = 32L * 1024 * 1024
    const val MPV_BUFFER_MAX_BYTES_LARGE = 128L * 1024 * 1024
    const val MPV_BUFFER_MAX_BYTES_LARGE_MOBILE = 64L * 1024 * 1024
    const val MPV_BUFFER_MAX_BYTES_EXTRA_LARGE = 256L * 1024 * 1024
    const val MPV_BUFFER_MAX_BYTES_EXTRA_LARGE_MOBILE = 128L * 1024 * 1024
    const val PREF_MOBILE_DATA_PLAYBACK_PROMPT = "pref_mobile_data_playback_prompt"
    const val PREF_MOBILE_DATA_MAX_BITRATE = "pref_mobile_data_max_bitrate"

    /** 移动网络降码率可选档位（bps），与默认清晰度列表中的同档位一致。 */
    const val MOBILE_DATA_BITRATE_480P = 1_500_000
    const val MOBILE_DATA_BITRATE_720P = 4_000_000
    const val MOBILE_DATA_BITRATE_1080P = 10_000_000

    /** 移动网络播放默认码率上限（bps），即 720p / 4 Mbps。 */
    const val MOBILE_DATA_MAX_BITRATE_DEFAULT = MOBILE_DATA_BITRATE_720P
    const val PREF_EXTERNAL_PLAYER_APP = "pref_external_player_app"
    const val PREF_SUBTITLE_STYLE = "pref_subtitle_style"
    const val PREF_STORAGE_LOCATION = "pref_storage_location"
    const val PREF_MEDIA_SEGMENT_ACTIONS = "pref_media_segment_actions"
    const val PREF_MPV_CUSTOM_CONFIG = "pref_mpv_custom_config"
    const val PREF_MPV_SHOW_COMPARE_ENTRY = "pref_mpv_show_compare_entry"

    // Update preferences
    const val PREF_UPDATE_CHANNEL = "pref_update_channel"
    const val PREF_AUTO_CHECK_UPDATES = "pref_auto_check_updates"
    const val PREF_SILENT_DOWNLOAD = "pref_silent_download"
    const val PREF_CHECK_UPDATE = "pref_check_update"

    // Legacy preference, retained for one-time migration into [PREF_MPV_CUSTOM_CONFIG]
    const val PREF_MPV_USE_EMBED_FONT_LEGACY = "pref_mpv_use_embed_font"

    // InputManager commands
    const val PLAYBACK_MANAGER_COMMAND_PLAY = "unpause"
    const val PLAYBACK_MANAGER_COMMAND_PAUSE = "pause"
    const val PLAYBACK_MANAGER_COMMAND_PLAY_PAUSE = "playPause"
    const val PLAYBACK_MANAGER_COMMAND_PREVIOUS = "previousTrack"
    const val PLAYBACK_MANAGER_COMMAND_NEXT = "nextTrack"
    const val PLAYBACK_MANAGER_COMMAND_REWIND = "rewind"
    const val PLAYBACK_MANAGER_COMMAND_FAST_FORWARD = "fastForward"
    const val PLAYBACK_MANAGER_COMMAND_STOP = "stop"
    const val PLAYBACK_MANAGER_COMMAND_VOL_UP = "volumeUp"
    const val PLAYBACK_MANAGER_COMMAND_VOL_DOWN = "volumeDown"

    // Notification
    const val PENDING_INTENT_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    const val MEDIA_NOTIFICATION_CHANNEL_ID = "org.jellyfin.mobile.media.NOW_PLAYING"
    const val DOWNLOAD_NOTIFICATION_CHANNEL_ID = "org.jellyfin.mobile.download.DOWNLOAD_PROGRESS"

    // Music player constants
    const val SUPPORTED_MUSIC_PLAYER_PLAYBACK_ACTIONS: Long = PlaybackState.ACTION_PLAY_PAUSE or
        PlaybackState.ACTION_PLAY or
        PlaybackState.ACTION_PAUSE or
        PlaybackState.ACTION_STOP or
        PlaybackState.ACTION_SKIP_TO_NEXT or
        PlaybackState.ACTION_SKIP_TO_PREVIOUS or
        PlaybackState.ACTION_SET_RATING
    const val MEDIA_PLAYER_NOTIFICATION_ID = 42
    const val REMOTE_PLAYER_CONTENT_INTENT_REQUEST_CODE = 100

    // Music player intent actions
    const val ACTION_SHOW_PLAYER = "org.jellyfin.mobile.intent.action.SHOW_PLAYER"
    const val ACTION_PLAY = "org.jellyfin.mobile.intent.action.PLAY"
    const val ACTION_PAUSE = "org.jellyfin.mobile.intent.action.PAUSE"
    const val ACTION_REWIND = "org.jellyfin.mobile.intent.action.REWIND"
    const val ACTION_FAST_FORWARD = "org.jellyfin.mobile.intent.action.FAST_FORWARD"
    const val ACTION_PREVIOUS = "org.jellyfin.mobile.intent.action.PREVIOUS"
    const val ACTION_NEXT = "org.jellyfin.mobile.intent.action.NEXT"
    const val ACTION_STOP = "org.jellyfin.mobile.intent.action.STOP"
    const val ACTION_REPORT = "org.jellyfin.mobile.intent.action.REPORT"

    // Music player intent extras
    const val EXTRA_PLAYER_ACTION = "action"
    const val EXTRA_ITEM_ID = "itemId"
    const val EXTRA_TITLE = "title"
    const val EXTRA_ARTIST = "artist"
    const val EXTRA_ALBUM = "album"
    const val EXTRA_IMAGE_URL = "imageUrl"
    const val EXTRA_POSITION = "position"
    const val EXTRA_DURATION = "duration"
    const val EXTRA_CAN_SEEK = "canSeek"
    const val EXTRA_IS_LOCAL_PLAYER = "isLocalPlayer"
    const val EXTRA_IS_PAUSED = "isPaused"

    // Video player constants
    const val LANGUAGE_UNDEFINED = "und"
    const val PLAYER_TIME_UPDATE_RATE = 10000L
    const val CHAPTER_MARKING_UPDATE_DELAY = 1000L
    const val SKIP_MEDIA_SEGMENT_UPDATE_DELAY = 1000L
    const val DEFAULT_CONTROLS_TIMEOUT_MS = 5000

    /**
     * 控件自动隐藏的可选时长。
     *
     * 0 表示永不自动隐藏。这个值必须可配：固定在 4 秒时，读标题、看剩余时长、判断当前音轨
     * 都可能来不及，而每个人的阅读速度不一样 —— 把它写死等于替用户决定节奏。
     */
    const val CONTROLS_TIMEOUT_NEVER = 0
    const val CONTROLS_TIMEOUT_SHORT = 3000
    const val CONTROLS_TIMEOUT_DEFAULT = DEFAULT_CONTROLS_TIMEOUT_MS
    const val CONTROLS_TIMEOUT_LONG = 10000

    /**
     * 暂停时不隐藏控件。
     *
     * 暂停意味着用户要读信息或做选择（音轨、字幕、清晰度），此时把控件抽走纯属添乱。
     */
    const val CONTROLS_TIMEOUT_PAUSED = Int.MAX_VALUE

    /**
     * 单击切换控件的去抖窗口。
     *
     * 控件层（空白处点击）与手势层（控件隐藏时的点击）会收到同一次点击：控件层当场处理，
     * 手势层的 detectTapGestures 因为有双击检测，必须等 doubleTapTimeout（默认 300ms）过后
     * 才派发 onTap。窗口必须大于这个超时，否则同一次点击会被处理两遍 —— 先收起、300ms 后
     * 又弹回来，看起来就是「点了没反应」。
     */
    const val CONTROLS_TOGGLE_DEBOUNCE_MS = 400L
    const val SWIPE_GESTURE_EXCLUSION_SIZE_VERTICAL = 64

    /**
     * 手势结束后，亮度/音量指示器在画面上的停留时长（毫秒）。
     *
     * 松手前最后一眼往往只是瞥到，250ms 来不及读完「亮度 45%」这类数值；停久一点，
     * 再交给卡片自己的淡出动画收尾。
     *
     * seek 卡片不走这条：它在拖动期间一直开着，松手时目标时间早读完了，只等画面回来
     * （见 [SEEK_HUD_LOADING_HOLD_MAX_MS]）。
     */
    const val DEFAULT_CENTER_OVERLAY_TIMEOUT_MS = 600

    /**
     * seek 之后手势卡片「等画面回来」的上限（毫秒）。
     *
     * 松手只是下达了一次 seek，画面要等播放器重新缓冲才回来。这段时间若把卡片收起，
     * 屏幕正中会紧接着冒出一个加载圈——看上去就是「时间框消失，圈圈才出现」。让卡片
     * 留任到首帧、转圈画在卡片里，两件事就合成一件。
     *
     * 取 3s：与居中加载态升级出「正在缓冲」说明文案的时刻对齐（PlayerScreen 的
     * `LOADING_HINT_DELAY_MS`，从等待开始计时）。于是交接那一下新浮层是**带着解释**
     * 出现的，读起来是「这次 seek 升级成播放等待」，而不是一个孤零零的大圈凭空冒出来。
     */
    const val SEEK_HUD_LOADING_HOLD_MAX_MS = 3_000L

    /** 卡片留任期间轮询「播放器是否还在等画面」的间隔；只读一次状态，不需要更密。 */
    const val SEEK_HUD_LOADING_POLL_MS = 50L

    const val SWIPE_GESTURE_EXCLUSION_SIZE_HORIZONTAL = 48
    const val HORIZONTAL_SWIPE_DISTANCE_PER_SECOND = 20 // base pixels needed to swipe for 1 second seek
    const val SEEK_ACCELERATION_FACTOR = 2.5f // acceleration factor for non-linear seek
    const val SEEK_ACCELERATION_FACTOR_PORTRAIT = 5.0f
    const val DISPLAY_PREFERENCES_ID_USER_SETTINGS = "usersettings"
    const val DISPLAY_PREFERENCES_CLIENT_EMBY = "emby"
    const val DISPLAY_PREFERENCES_SKIP_BACK_LENGTH = "skipBackLength"
    const val DISPLAY_PREFERENCES_SKIP_FORWARD_LENGTH = "skipForwardLength"
    const val DEFAULT_SEEK_TIME_MS = 10000L
    const val MAX_SKIP_TO_PREV_MS = 3000L

    /**
     * Safety margin kept from the end of the media when handling relative/user seeks.
     * Seeking exactly to the duration instantly trips mpv's end-of-file handling
     * (episode gets marked as watched and the player advances to the next one),
     * so seeks are clamped to duration minus this margin and playback is allowed
     * to reach the end naturally.
     */
    const val SEEK_TO_END_SAFETY_MARGIN_MS = 1000L

    /**
     * Tolerance (in milliseconds) for considering the playback position to have settled on a
     * seek target. mpv may report the pre-seek position for a while after a seek was issued
     * (and can settle slightly off the requested position on network sources), so callers
     * keep reporting the target until the real position is within this distance of it.
     */
    const val SEEK_POSITION_SETTLE_EPSILON_MS = 500L

    /**
     * 双击判定窗口（毫秒）。从第一击抬手算起，第二击的按下必须落在这个窗口内。
     *
     * 它同时也是控件隐藏时「单击呼出控件」的延迟：两者必须相等，第二击来得晚一点时控件
     * 还没亮出来，双击才不会闪一下控件层。平台默认是 300ms，这里收紧到 200ms——拖得比
     * 这更久的两次轻点本来就更像两次独立的单击。
     */
    const val PLAYER_DOUBLE_TAP_TIMEOUT_MS = 200L

    const val DOUBLE_TAP_RIPPLE_DURATION_MS = 100L
    const val DOUBLE_TAP_TOGGLE_OVERLAY_SIZE_DP = 96
    const val DOUBLE_TAP_TOGGLE_POP_DURATION_MS = 120L
    const val DOUBLE_TAP_TOGGLE_VISIBLE_DURATION_MS = 100L
    const val DOUBLE_TAP_TOGGLE_FADE_DURATION_MS = 200L
    const val FULL_SWIPE_RANGE_SCREEN_RATIO = 0.66f
    const val SCREEN_BRIGHTNESS_MAX = 255
    const val SCREEN_BRIGHTNESS_DEFAULT = 128f
    /**
     * 长按画面时的临时播放倍率：平滑倍速，保留音轨，音调不变。
     *
     * 不分左右半屏——长按只有这一个动作。取 3× 而不是 2×：这是「快进看一眼」的手势，
     * 抬手就回到原速，倍率低一点就只是在浪费按压时长；3× 也足够让音轨仍然听得出内容。
     */
    const val HOLD_SPEEDUP_MULTIPLIER = 3f

    const val ZOOM_SCALE_BASE = 1f
    const val ZOOM_SCALE_THRESHOLD = 0.01f
    val ASPECT_RATIO_16_9 = Rational(16, 9)
    val PIP_MIN_RATIONAL = Rational(100, 239)
    val PIP_MAX_RATIONAL = Rational(239, 100)
    const val SUPPORTED_VIDEO_PLAYER_PLAYBACK_ACTIONS: Long = PlaybackState.ACTION_PLAY_PAUSE or
        PlaybackState.ACTION_PLAY or
        PlaybackState.ACTION_PAUSE or
        PlaybackState.ACTION_SEEK_TO or
        PlaybackState.ACTION_REWIND or
        PlaybackState.ACTION_FAST_FORWARD or
        PlaybackState.ACTION_STOP
    const val VIDEO_PLAYER_NOTIFICATION_ID = 99
    const val DOWNLOAD_NOTIFICATION_ID = 80
    const val MAX_SKIP_TO_PREV_CHAPTER_MS = 10_000L
    const val TICKS_PER_MILLISECOND = 10_000L
    const val TRICKPLAY_TILE_REFRESH_WINDOW_MS = 100L

    // External player result actions
    const val MPV_PLAYER_RESULT_ACTION = "is.xyz.mpv.MPVActivity.result"
    const val MX_PLAYER_RESULT_ACTION = "com.mxtech.intent.result.VIEW"
    const val VLC_PLAYER_RESULT_ACTION = "org.videolan.vlc.player.result"
    const val MPVKT_PLAYER_RESULT_ACTION = "live.mehiz.mpvkt.ui.player.PlayerActivity.result"

    // External player webapp events
    const val EVENT_ENDED = "Ended"
    const val EVENT_TIME_UPDATE = "TimeUpdate"
    const val EVENT_CANCELED = "Canceled"

    // Orientation constants
    val ORIENTATION_PORTRAIT_RANGE = CombinedIntRange(340..360, 0..20)
    val ORIENTATION_LANDSCAPE_RANGE = CombinedIntRange(70..110, 250..290)

    // Misc
    const val PERCENT_MAX = 100
    const val DOWNLOAD_PATH = "/MediaCache/"
}
