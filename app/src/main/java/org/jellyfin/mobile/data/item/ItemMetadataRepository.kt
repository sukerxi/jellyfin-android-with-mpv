package org.jellyfin.mobile.data.item

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemUpdateApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import java.util.UUID

/**
 * 单条目的元数据读写。
 *
 * 单独一个仓库：更新元数据有个很容易踩的坑（必须整包回传 DTO），这条规则应该和
 * 读写方法待在一起，而不是散在 ViewModel 的注释里。
 */
class ItemMetadataRepository(
    private val apiClient: ApiClient,
    private val apiClientController: ApiClientController,
) {
    private suspend fun requireUserId(): UUID =
        apiClientController.loadSavedUser()?.userId ?: error("No signed-in user")

    suspend fun getMetadata(itemId: UUID): BaseItemDto = withContext(Dispatchers.IO) {
        apiClient.itemsApi.getItems(
            GetItemsRequest(
                userId = requireUserId(),
                ids = listOf(itemId),
                fields = setOf(ItemFields.GENRES, ItemFields.OVERVIEW, ItemFields.ORIGINAL_TITLE),
            ),
        ).content.items.orEmpty().firstOrNull() ?: error("Item not found: $itemId")
    }

    /**
     * 保存元数据。
     *
     * 必须提交完整 DTO：服务端的 UpdateItem 会把请求里的 Name/Overview/年份等字段
     * 直接赋给条目（空值就是清空），只发改动字段等于把其余字段全部抹掉。调用方拿到
     * 的是 [getMetadata] 的原样对象，只改用户编辑过的那几个字段。
     */
    suspend fun updateMetadata(itemId: UUID, dto: BaseItemDto) = withContext(Dispatchers.IO) {
        apiClient.itemUpdateApi.updateItem(itemId = itemId, data = dto)
        Unit
    }
}
