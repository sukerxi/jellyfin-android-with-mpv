package org.jellyfin.mobile.data.content

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 从系统文件选择器返回的 content:// 里取名字、字节和 MIME。
 *
 * 放在数据层：ContentResolver 是平台细节，ViewModel 只需要"一个文件的三样东西"，
 * 不该直接摸 Cursor 和 openInputStream（也方便以后换 Photo Picker 之类的来源）。
 */
class ContentUriReader(private val context: Context) {
    suspend fun readBytes(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    }

    /** 选择器给的文件名，取不到时返回空串。走 IO：provider 查询可能跨进程。 */
    suspend fun displayName(uri: Uri): String = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull().orEmpty()
    }

    /** 扩展名小写，没有扩展名时返回空串。 */
    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    /**
     * 图片的 MIME。
     *
     * 服务端上传接口要求 Content-Type 是 image 类型，provider 没给出类型时按扩展名兜底，
     * 全都认不出来才用 jpeg（手机相册里最常见的格式）。
     */
    suspend fun imageMimeType(uri: Uri, name: String): String = withContext(Dispatchers.IO) {
        context.contentResolver.getType(uri) ?: when (extension(name)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "heic", "heif" -> "image/heic"
            else -> "image/jpeg"
        }
    }
}
