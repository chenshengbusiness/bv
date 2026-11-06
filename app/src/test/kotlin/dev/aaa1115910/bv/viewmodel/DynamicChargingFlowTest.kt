package dev.aaa1115910.bv.viewmodel

import dev.aaa1115910.biliapi.entity.PlaybackAccess
import dev.aaa1115910.biliapi.entity.user.DynamicVideo
import dev.aaa1115910.bv.entity.VideoListItem
import dev.aaa1115910.bv.entity.carddata.VideoCardData
import dev.aaa1115910.bv.viewmodel.home.checkDynamicPlaybackAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertFailsWith

class DynamicChargingFlowTest {
    private fun video(badge: String? = "充电专属") = DynamicVideo(
        aid = 1, cid = 2, epid = 3, seasonId = 4, title = "测试", cover = "cover",
        author = "作者", authorMid = 5, duration = 60, play = 10, danmaku = 2, badge = badge
    )

    @Test
    fun todayPlaylistRetainsEpisodeAndChargingCandidate() {
        val item = VideoListItem.fromDynamicVideo(video())
        assertEquals(3, item.epid)
        assertEquals(4, item.seasonId)
        assertTrue(item.isChargingExclusive)
        assertFalse(VideoListItem.fromDynamicVideo(video(null)).isChargingExclusive)
    }

    @Test
    fun chargingBadgeTakesPriorityWithoutOverwritingSourceBadge() {
        val card = VideoCardData(1, title = "标题", cover = "", upName = "", isChargingExclusive = true)
        assertEquals("充电专属", card.displayBadge)
        assertEquals("充电视频", card.copy(badge = "充电视频").displayBadge)
        val memberCard = card.copy(badge = "会员")
        assertEquals("充电专属", memberCard.displayBadge)
        assertEquals("会员", memberCard.badge)
    }

    @Test
    fun ordinaryDynamicBadgeStaysHiddenButMeaningfulBadgeRemains() {
        val card = VideoCardData(1, title = "标题", cover = "", upName = "")
        assertNull(card.copy(badge = "动态").displayBadge)
        assertNull(card.copy(badge = "动态视频").displayBadge)
        assertEquals("会员", card.copy(badge = "会员").displayBadge)
        assertEquals("充电专属", card.copy(badge = "动态", isChargingExclusive = true).displayBadge)
    }

    @Test
    fun ordinaryClickNeverQueriesPlayback() = runBlocking {
        val result = checkDynamicPlaybackAccess(video(null)) { error("不应请求播放接口") }
        assertNull(result)
    }

    @Test
    fun chargingClickQueriesEachTimeWithoutCachingAccountPermission() = runBlocking {
        var queries = 0
        val query: suspend () -> PlaybackAccess = {
            queries++
            if (queries == 1) PlaybackAccess.Full else PlaybackAccess.Preview
        }
        assertEquals(PlaybackAccess.Full, checkDynamicPlaybackAccess(video(), query))
        assertEquals(PlaybackAccess.Preview, checkDynamicPlaybackAccess(video(), query))
        assertEquals(2, queries)
    }

    @Test
    fun failedQueryIsUnknownNotDenied() = runBlocking {
        assertEquals(PlaybackAccess.Unknown, checkDynamicPlaybackAccess(video()) { error("网络断开") })
        assertEquals(PlaybackAccess.Denied, checkDynamicPlaybackAccess(video()) { PlaybackAccess.Denied })
    }

    @Test
    fun cancellationIsNotSwallowed() = runBlocking {
        assertFailsWith<CancellationException> {
            checkDynamicPlaybackAccess(video()) { throw CancellationException("页面已退出") }
        }
        Unit
    }
}
