package org.jellyfin.mobile.data.item

import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.MediaType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * 「继续观看」「接下来」只该出现能直接播放、且（继续观看）还没看完的条目。
 *
 * 这两行曾经把剧集（Series）、季（Season）也画出来：服务端的 `/Items/Resume`
 * 用子项汇总出的 `PlayedPercentage` 把容器也算成"有进度"；已标记为已看的条目
 * 也会因为残留的播放位置继续留在列表里。这里的用例把"什么能进这两行"钉死，
 * 避免以后再往请求或映射里加东西时又漏掉。
 */
class PlayableItemsTest {

    @Test
    fun `containers never reach a playable row`() {
        val containers = listOf(
            card(BaseItemKind.SERIES, "命运石之门"),
            card(BaseItemKind.SEASON, "第 1 季"),
            card(BaseItemKind.BOX_SET, "合集"),
            card(BaseItemKind.FOLDER, "文件夹"),
            card(BaseItemKind.PLAYLIST, "播放列表"),
            card(BaseItemKind.COLLECTION_FOLDER, "合集目录"),
        )

        assertTrue(containers.playableVideosOnly().isEmpty())
    }

    @Test
    fun `episodes movies and videos are kept in server order`() {
        val playable = listOf(
            card(BaseItemKind.EPISODE, "转折"),
            card(BaseItemKind.MOVIE, "超时空辉夜姬！"),
            card(BaseItemKind.VIDEO, "家庭录像"),
            card(BaseItemKind.MUSIC_VIDEO, "MV"),
            card(BaseItemKind.TRAILER, "预告"),
            card(BaseItemKind.RECORDING, "录像"),
        )

        assertEquals(playable, playable.playableVideosOnly())
    }

    @Test
    fun `unknown item types are dropped instead of rendered`() {
        // type 为空时无法判断能不能播，也无法决定点开去哪一页 —— 宁可少一条。
        assertTrue(listOf(card(null, "?")).playableVideosOnly().isEmpty())
    }

    @Test
    fun `watched items are not resumable even when the server keeps a position`() {
        // 详情页点过"标记已看"后，服务端仍保留 PlaybackPositionTicks，IsResumable 照样命中。
        val watched = card(BaseItemKind.EPISODE, "转折", played = true)
        val unfinished = card(BaseItemKind.EPISODE, "炸弹")
        val season = card(BaseItemKind.SEASON, "第 1 季")

        assertEquals(listOf(unfinished), listOf(watched, season, unfinished).resumableOnly())
    }

    @Test
    fun `mixed page keeps only playable items and their order`() {
        val series = card(BaseItemKind.SERIES, "白箱")
        val episode = card(BaseItemKind.EPISODE, "只准再喝一杯哦")
        val season = card(BaseItemKind.SEASON, "第 1 季")

        assertEquals(
            listOf(episode),
            listOf(series, episode, season).playableVideosOnly(),
        )
    }

    @Test
    fun `resume request narrows media types on the server`() {
        val request = resumeItemsRequest(
            userId = UUID.randomUUID(),
            startIndex = 20,
            limit = 40,
            imageTypes = setOf(ImageType.PRIMARY),
        )

        assertEquals(setOf(MediaType.VIDEO), request.mediaTypes)
        assertEquals(20, request.startIndex)
        assertEquals(40, request.limit)
        assertEquals(true, request.enableUserData)
    }

    private fun card(
        type: BaseItemKind?,
        name: String,
        played: Boolean = false,
    ): MediaCardItem = MediaCardItem(
        id = UUID.randomUUID(),
        name = name,
        subtitle = null,
        type = type,
        imageItemId = UUID.randomUUID(),
        imageType = ImageType.PRIMARY,
        imageTag = null,
        artwork = ArtworkShape.POSTER,
        played = played,
        resumeTicks = 0L,
        durationTicks = null,
        playedPercentage = null,
    )
}
