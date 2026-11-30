package org.jellyfin.mobile.ui.image

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import org.jellyfin.mobile.utils.koinInject
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

/**
 * 拼 Jellyfin 图片请求。
 *
 * 三个点必须在这里统一，否则每个页面都会踩一遍：
 * - 图片接口要认证头，Coil 直接拿 URL 会 401；
 * - 尺寸要按屏上的实际像素要（服务端缩放），拿原图放进 132dp 的卡片里，一张海报
 *   就能吃掉几 MB 内存，滚动时还会反复触发 GC；
 * - 淡入时长默认 0：列表滚动时一张接一张地出现，每张都带 100ms 的 alpha 动画意味着
 *   十几层同时在混合，是滚动掉帧的常见来源。占位色块已经在位，直接出现不会闪。
 *   只有详情页那种"一屏一张"的大图才值得淡入。
 */
class JellyfinImageRequests(private val apiClient: ApiClient) {
    fun item(
        context: Context,
        itemId: UUID,
        imageType: ImageType,
        tag: String?,
        widthPx: Int,
        heightPx: Int,
        quality: Int = 90,
        crossfadeMillis: Int = 0,
    ): ImageRequest = ImageRequest.Builder(context)
        .data(
            apiClient.imageApi.getItemImageUrl(
                itemId = itemId,
                imageType = imageType,
                tag = tag,
                fillWidth = widthPx,
                fillHeight = heightPx,
                quality = quality,
            ),
        )
        .httpHeaders(apiClient.authorizationHeaders())
        .size(widthPx, heightPx)
        .apply { if (crossfadeMillis > 0) crossfade(crossfadeMillis) }
        .build()

    /**
     * 用户头像走的是 `/Users/{id}/Images/Primary`，和条目图的 `/Items/{id}/...` 不是
     * 同一条路由 —— 拿 [item] 拼用户名 id 会 404。
     */
    fun user(
        context: Context,
        userId: UUID,
        tag: String?,
        sizePx: Int,
    ): ImageRequest = ImageRequest.Builder(context)
        .data(apiClient.imageApi.getUserImageUrl(userId, tag))
        .httpHeaders(apiClient.authorizationHeaders())
        .size(sizePx, sizePx)
        .build()

    private fun ApiClient.authorizationHeaders(): NetworkHeaders = NetworkHeaders.Builder()
        .set(
            "Authorization",
            AuthorizationHeaderBuilder.buildHeader(
                clientName = clientInfo.name,
                clientVersion = clientInfo.version,
                deviceId = deviceInfo.id,
                deviceName = deviceInfo.name,
                accessToken = accessToken,
            ),
        )
        .build()
}

/**
 * 按屏上尺寸生成图片请求。tag 为空（条目确实没有图）时返回 null，调用方画占位色块，
 * 不要退化成"请求一个必然 404 的地址"。
 *
 * [crossfadeMillis] 默认 0（不淡入）：列表/网格里同时出现很多张图，逐张淡入是白付的
 * 混合开销。只有详情页那种单张大图适合传一个正数。
 */
@Composable
fun rememberJellyfinImage(
    itemId: UUID,
    imageType: ImageType,
    tag: String?,
    width: Dp,
    height: Dp,
    crossfadeMillis: Int = 0,
): ImageRequest? {
    val context = LocalContext.current
    val density = LocalDensity.current
    val requests = koinInject<JellyfinImageRequests>()
    if (tag == null) return null
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = with(density) { height.roundToPx() }
    return remember(itemId, imageType, tag, widthPx, heightPx, crossfadeMillis) {
        requests.item(
            context = context,
            itemId = itemId,
            imageType = imageType,
            tag = tag,
            widthPx = widthPx,
            heightPx = heightPx,
            crossfadeMillis = crossfadeMillis,
        )
    }
}

/** 用户头像。没有头像（tag 为空）返回 null，由调用方画首字母占位。 */
@Composable
fun rememberJellyfinUserImage(
    userId: UUID,
    tag: String?,
    size: Dp,
): ImageRequest? {
    val context = LocalContext.current
    val density = LocalDensity.current
    val requests = koinInject<JellyfinImageRequests>()
    if (tag == null) return null
    val sizePx = with(density) { size.roundToPx() }
    return remember(userId, tag, sizePx) {
        requests.user(
            context = context,
            userId = userId,
            tag = tag,
            sizePx = sizePx,
        )
    }
}
