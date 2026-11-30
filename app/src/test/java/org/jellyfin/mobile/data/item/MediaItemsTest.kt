package org.jellyfin.mobile.data.item

import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * 16:9 卡片用哪张图。
 *
 * 继续观看 / 接下来整屏统一成横卡后，电影与特别篇不能再拿竖海报硬裁：优先用
 * Thumb / Backdrop，剧集则必须保留「这一集」自己的截图，不能被剧集的 backdrop
 * 顶掉。这几个用例把优先级钉死。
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
    fun `poster walls never mix episodes or seasons with series and movies`() {
        val cards = listOf(
            dto(type = BaseItemKind.EPISODE, imageTags = mapOf(ImageType.PRIMARY to "shot")).toCard(),
            dto(type = BaseItemKind.SEASON, imageTags = mapOf(ImageType.PRIMARY to "season")).toCard(),
            dto(type = BaseItemKind.SERIES, imageTags = mapOf(ImageType.PRIMARY to "series")).toCard(),
            dto(type = BaseItemKind.MOVIE, imageTags = mapOf(ImageType.PRIMARY to "movie")).toCard(),
        )

        assertEquals(
            listOf(BaseItemKind.SERIES, BaseItemKind.MOVIE),
            cards.topLevelOnly().map { it.type },
        )
    }

    @Test
    fun `latest and search type sets exclude episodes and seasons`() {
        assertEquals(setOf(BaseItemKind.MOVIE, BaseItemKind.SERIES), latestItemTypes)
        assertTrue(topLevelItemTypes.none { it == BaseItemKind.EPISODE || it == BaseItemKind.SEASON })
        assertTrue(BaseItemKind.BOX_SET in topLevelItemTypes)
    }

    @Test
    fun `favorites keep episodes but still exclude seasons`() {
        assertTrue(BaseItemKind.EPISODE in favoriteItemTypes)
        assertFalse(BaseItemKind.SEASON in favoriteItemTypes)
    }

    @Test
    fun `unknown item type stays visible rather than being dropped`() {
        val card = dto(type = BaseItemKind.MOVIE).toCard().copy(type = null)
        assertEquals(listOf(card), listOf(card).topLevelOnly())
    }

    private fun dto(
        type: BaseItemKind,
        id: UUID = UUID.randomUUID(),
        imageTags: Map<ImageType, String>? = null,
        backdropImageTags: List<String>? = null,
        parentBackdropImageTags: List<String>? = null,
    ): BaseItemDto = BaseItemDto(
        id = id,
        name = "item",
        type = type,
        imageTags = imageTags,
        backdropImageTags = backdropImageTags,
        parentBackdropImageTags = parentBackdropImageTags,
    )
}
