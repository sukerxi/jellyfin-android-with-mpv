package org.jellyfin.mobile.utils.format

import java.util.Locale

/**
 * 跨页面共用的媒体数字格式化。
 *
 * 放在 ui/format 而不是某个页面包里：播放信息面板和详情页的媒体信息面板要显示同一种
 * 「文件大小」，两处各写一份迟早会一个显示 "1.75 GB"、另一个 "1.8 GB"。
 */

private val SIZE_UNITS = arrayOf("B", "KB", "MB", "GB", "TB")

/** 文件大小按 1024 进位（和资源管理器一致），码率按 1000 进位（和网络口径一致）。 */
private const val BYTES_PER_KB = 1024
private const val BITS_PER_KBPS = 1_000
private const val BITS_PER_MBPS = 1_000_000
private const val SECONDS_PER_MINUTE = 60L
private const val MINUTES_PER_HOUR = 60
private const val TICKS_PER_SECOND = 10_000_000L

/** 文件大小：B / KB / MB / GB / TB，两位小数。 */
fun formatFileSize(bytes: Long): String {
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= BYTES_PER_KB && unitIndex < SIZE_UNITS.lastIndex) {
        value /= BYTES_PER_KB
        unitIndex++
    }
    val formatted = if (unitIndex == 0) value.toInt().toString() else "%.2f".format(Locale.getDefault(), value)
    return "$formatted ${SIZE_UNITS[unitIndex]}"
}

/**
 * 码率：Mbps 保留一位，kbps 取整。
 *
 * 和播放器的 [org.jellyfin.mobile.ui.screens.player.formatBitrate] 不同：那个是给菜单用的
 * 两位小数（"1.50 Mbps"），在信息面板里一列数字对齐反而更乱，这里只留一位。
 */
fun formatBitrateCompact(bitrate: Int): String = when {
    bitrate >= BITS_PER_MBPS -> "%.1f Mbps".format(Locale.US, bitrate / BITS_PER_MBPS.toDouble())
    bitrate >= BITS_PER_KBPS -> "%d kbps".format(bitrate / BITS_PER_KBPS)
    else -> "$bitrate bps"
}

/**
 * 时长：秒 / 分钟 / 小时+分钟。
 *
 * 不足一分钟时写秒：测试片、预告片显示 "0 min" 看着像读错了元数据。
 */
fun formatDurationCompact(ticks: Long): String {
    val totalSeconds = ticks / TICKS_PER_SECOND
    if (totalSeconds < SECONDS_PER_MINUTE) return "$totalSeconds s"
    val minutes = (totalSeconds / SECONDS_PER_MINUTE).toInt()
    return if (minutes >= MINUTES_PER_HOUR) {
        "%d h %d min".format(Locale.US, minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
    } else {
        "$minutes min"
    }
}
