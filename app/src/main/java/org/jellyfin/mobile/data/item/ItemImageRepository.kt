package org.jellyfin.mobile.data.item

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.model.api.ImageType
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

private val HTTP_SUCCESS = 200..299

/**
 * 条目图片的读、传、删。
 *
 * 上传是这个文件里最不直观的一段：SDK 1.8 只暴露了「按 URL 设图」和删除，没有本地
 * 文件上传。服务端接口要求 Content-Type 是图片自己的 MIME，body 是图片字节的 **Base64
 * 文本**（服务端用 GetFromBase64Stream 读 Request.Body），所以只能手写一次 HTTP。
 * 为这一个请求引入 multipart 依赖不划算。
 */
class ItemImageRepository(private val apiClient: ApiClient) {
    suspend fun getImages(itemId: UUID): List<ItemImage> = withContext(Dispatchers.IO) {
        apiClient.imageApi.getItemImageInfos(itemId).content.map { info ->
            ItemImage(
                type = info.imageType,
                index = info.imageIndex ?: 0,
                tag = info.imageTag,
                width = info.width,
                height = info.height,
                size = info.size,
            )
        }
    }

    suspend fun uploadImage(itemId: UUID, type: ImageType, bytes: ByteArray, mimeType: String) =
        withContext(Dispatchers.IO) {
            val baseUrl = apiClient.baseUrl.orEmpty().trimEnd('/')
            val imageType = type.serialName
            val url = URL("$baseUrl/Items/$itemId/Images/$imageType?api_key=${apiClient.accessToken}")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", mimeType)
                connection.outputStream.use { output ->
                    output.write(Base64.encodeToString(bytes, Base64.NO_WRAP).toByteArray())
                }
                val code = connection.responseCode
                if (code !in HTTP_SUCCESS) {
                    val message = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    throw IOException("Image upload failed: HTTP $code $message")
                }
            } finally {
                connection.disconnect()
            }
        }

    suspend fun deleteImage(itemId: UUID, type: ImageType, index: Int) = withContext(Dispatchers.IO) {
        apiClient.imageApi.deleteItemImage(itemId = itemId, imageType = type, imageIndex = index)
        Unit
    }
}
