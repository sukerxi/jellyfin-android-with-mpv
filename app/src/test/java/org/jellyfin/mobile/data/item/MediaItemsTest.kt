package org.jellyfin.mobile.data.item

import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * 横卡 / 海报墙各用哪张图。
 *
 * 继续观看 / 接下来整屏 16:9，优先用 Thumb / Backdrop，剧集必须保留「这一集」自己的
 * 截图；最近添加 / 搜索整屏 2:3，单集或季则对齐 jellyfin-web 的 `preferParentPoster`，
 * 显示所属剧集的竖海报。两边各用各的候选图，谁也不会把另一种比例的图硬裁过来。
 */
class MediaItemsTest {

    @Test
    fun `episode keeps its own screenshot instead of the series backdrop`() {
        val id = UUID.randomUUID()
        val card = dto(
            id = id,
            type = BaseItemKind.EPISODE,
            imageTags = mapOf(ImageType.PRIMARY to "shot"),
            parentBackdropImageTags = listOf("series-backdrop"),
        ).toCard()

        assertEquals(CardImage(id, ImageType.PRIMARY, "shot"), card.landscapeImage)
    }

    @Test
    fun `movie thumb wins over backdrop`() {
        val id = UUID.randomUUID()
        val card = dto(
            id = id,
            type = BaseItemKind.MOVIE,
            imageTags = mapOf(ImageType.PRIMARY to "poster", ImageType.THUMB to "thumb"),
            backdropImageTags = listOf("backdrop"),
        ).toCard()

        assertEquals(CardImage(id, ImageType.THUMB, "thumb"), card.landscapeImage)
    }

    @Test
    fun `backdrop is used when there is no thumb`() {
        val id = UUID.randomUUID()
        val card = dto(
            id = id,
            type = BaseItemKind.MOVIE,
            imageTags = mapOf(ImageType.PRIMARY to "poster"),
            backdropImageTags = listOf("backdrop"),
        ).toCard()

        assertEquals(CardImage(id, ImageType.BACKDROP, "backdrop"), card.landscapeImage)
    }

    @Test
    fun `no landscape image falls back to the primary for client-side crop`() {
        val card = dto(
            type = BaseItemKind.MOVIE,
            imageTags = mapOf(ImageType.PRIMARY to "poster"),
        ).toCard()

        assertNull(card.landscapeImage)
    }

    @Test
    fun `episode in a poster wall prefers its series poster`() {
        val id = UUID.randomUUID()
        val seriesId = UUID.randomUUID()
        val card = dto(
            id = id,
            type = BaseItemKind.EPISODE,
            imageTags = mapOf(ImageType.PRIMARY to "shot"),
            seriesId = seriesId,
            seriesPrimaryImageTag = "series-poster",
        ).toCard()

        assertEquals(CardImage(seriesId, ImageType.PRIMARY, "series-poster"), card.posterImage)
        // 横卡仍然要「这一集」的画面，不因海报墙的选择而改变。
        assertEquals(CardImage(id, ImageType.PRIMARY, "shot"), card.landscapeImage)
    }

    @Test
    fun `season in a poster wall also prefers its series poster`() {
        val seriesId = UUID.randomUUID()
        val card = dto(
            type = BaseItemKind.SEASON,
            seriesId = seriesId,
            seriesPrimaryImageTag = "series-poster",
        ).toCard()

        assertEquals(CardImage(seriesId, ImageType.PRIMARY, "series-poster"), card.posterImage)
    }

    @Test
    fun `movie keeps its own poster without a parent fallback`() {
        val card = dto(
            type = BaseItemKind.MOVIE,
            imageTags = mapOf(ImageType.PRIMARY to "poster"),
        ).toCard()

        assertNull(card.posterImage)
    }

    @Test
    fun `episode without a series poster falls back to the primary image`() {
        val card = dto(
            type = BaseItemKind.EPISODE,
            imageTags = mapOf(ImageType.PRIMARY to "shot"),
        ).toCard()

        assertNull(card.posterImage)
    }

    private fun dto(
        type: BaseItemKind,
        id: UUID = UUID.randomUUID(),
        imageTags: Map<ImageType, String>? = null,
        backdropImageTags: List<String>? = null,
        parentBackdropImageTags: List<String>? = null,
        seriesId: UUID? = null,
        seriesPrimaryImageTag: String? = null,
    ): BaseItemDto = BaseItemDto(
        id = id,
        name = "item",
        type = type,
        imageTags = imageTags,
        backdropImageTags = backdropImageTags,
        parentBackdropImageTags = parentBackdropImageTags,
        seriesId = seriesId,
        seriesPrimaryImageTag = seriesPrimaryImageTag,
    )
}
