package dev.aaa1115910.bv.viewmodel.player

import dev.aaa1115910.biliapi.entity.video.Dimension
import dev.aaa1115910.biliapi.entity.video.VideoPage
import dev.aaa1115910.bv.entity.VideoListItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CollectionPlaybackTest {
    private val current = VideoListItem(
        aid = 20, cid = 201, title = "第二集",
        ugcPages = listOf(
            VideoPage(201, 1, "上", 60, Dimension(1920, 1080)),
            VideoPage(202, 2, "下", 60, Dimension(1920, 1080))
        )
    )
    private val section = listOf(
        VideoListItem(40, 401, title = "第一集"),
        current,
        VideoListItem(30, 301, title = "第三集", isChargingExclusive = true),
        VideoListItem(10, 101, title = "第四集")
    )

    @Test
    fun remainingPartsComeBeforeFollowingEpisodes() {
        assertEquals(listOf(202L, 101L), section.nextInPlaylist(20, 201).map { it.cid })
    }

    @Test
    fun lastPartContinuesInSectionOrderSkippingChargingVideos() {
        assertEquals(listOf(10L), section.nextInPlaylist(20, 202).map { it.aid })
    }

    @Test
    fun endOfSectionAndUnrelatedVideoDoNotRestartTheCollection() {
        assertTrue(section.nextInPlaylist(10, 101).isEmpty())
        assertTrue(section.nextInPlaylist(99, 991).isEmpty())
    }
}
