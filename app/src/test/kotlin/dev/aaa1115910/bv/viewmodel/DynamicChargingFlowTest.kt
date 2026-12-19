package dev.aaa1115910.bv.viewmodel

import dev.aaa1115910.biliapi.entity.PlaybackAccess
import dev.aaa1115910.biliapi.entity.user.DynamicVideo
import dev.aaa1115910.bv.entity.VideoListItem
import dev.aaa1115910.bv.entity.carddata.VideoCardData
import dev.aaa1115910.bv.viewmodel.home.checkDynamicPlaybackAccess
import dev.aaa1115910.bv.viewmodel.player.autoplayCandidates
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
    fun chargingLabelAndAutoplayAgreeWithoutReadingTitleText() {
        val marked = video("充电")
        val ordinary = video(null).copy(aid = 2, title = "充电器测评")
        val flagged = video(null).copy(aid = 3, isChargingExclusive = true)
        assertTrue(VideoCardData(1, title = marked.title, cover = "", upName = "", badge = marked.badge).isChargingVideo)
        val candidates = sequenceOf(marked, ordinary, flagged)
            .map(VideoListItem::fromDynamicVideo).autoplayCandidates()
        assertEquals(listOf(ordinary.aid), candidates.map { it.aid })
    }

    @Test
    fun chargingVideosDoNotUseUpAutoplaySlots() {
        val charging = VideoListItem.fromDynamicVideo(video())
        val ordinary = VideoListItem.fromDynamicVideo(video(null))
        val skipped = (1L..6L).map { charging.copy(aid = it) }
        val playable = (7L..13L).map { ordinary.copy(aid = it) }
        assertTrue(skipped.asSequence().autoplayCandidates().isEmpty())
        assertEquals(playable.take(5), (skipped + playable).asSequence().autoplayCandidates())
    }

    @Test
    fun chargingBadgeMarksTitleWithoutOverwritingSourceBadge() {
        val card = VideoCardData(1, title = "标题", cover = "", upName = "", isChargingExclusive = true)
        assertTrue(card.isChargingVideo)
        assertTrue(card.copy(badge = "充电视频").isChargingVideo)
        val memberCard = card.copy(badge = "会员")
        assertTrue(memberCard.isChargingVideo)
        assertEquals("会员", memberCard.badge)
    }

    @Test
    fun ordinaryDynamicBadgeStaysHiddenButMeaningfulBadgeRemains() {
        val card = VideoCardData(1, title = "标题", cover = "", upName = "")
        assertFalse(card.copy(badge = "动态").isChargingVideo)
        assertFalse(card.copy(badge = "动态视频").isChargingVideo)
        assertFalse(card.copy(badge = "会员").isChargingVideo)
        assertTrue(card.copy(badge = "动态", isChargingExclusive = true).isChargingVideo)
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
