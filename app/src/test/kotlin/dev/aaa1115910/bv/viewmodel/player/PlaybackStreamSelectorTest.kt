package dev.aaa1115910.bv.viewmodel.player

import dev.aaa1115910.biliapi.entity.DashVideo
import dev.aaa1115910.bv.entity.VideoCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackStreamSelectorTest {
    @Test
    fun stalledStartupRetriesOnceThenStops() {
        val stall = StartupStall()
        repeat(11) { assertEquals(StartupStall.Action.Wait, stall.sample(0)) }
        assertEquals(StartupStall.Action.Retry, stall.sample(0))
        repeat(11) { assertEquals(StartupStall.Action.Wait, stall.sample(0)) }
        assertEquals(StartupStall.Action.Timeout, stall.sample(0))
    }

    @Test
    fun progressingStartupKeepsItsConnection() {
        val stall = StartupStall()
        repeat(10) { index ->
            repeat(11) { assertEquals(StartupStall.Action.Wait, stall.sample(index * 100L)) }
        }
    }

    @Test
    fun retryPrefersAnotherHostAndHandlesMissingBackups() {
        val url = "https://a.invalid/video"
        val backup = "https://b.invalid/video"
        assertEquals(backup, alternateStreamUrl(url, listOf("", url, "$url?other", backup)))
        assertEquals(url, alternateStreamUrl(url, listOf("", url)))
    }

    private fun video(quality: Int, codec: VideoCodec = VideoCodec.AVC) = DashVideo(
        quality, "https://example.invalid/$quality/${codec.name}", 1000, codec.codecId,
        1920, 1080, "30000/1001", emptyList(), codec.prefix
    )

    @Test
    fun `automatic quality selects highest stream returned by Bilibili`() {
        val highestReturned = video(127, VideoCodec.AV1)
        assertEquals(
            highestReturned,
            selectVideoStream(listOf(video(120), highestReturned, video(64)), 64, VideoCodec.AVC, true)
        )
    }

    @Test
    fun `automatic quality skips higher streams without a usable URL`() {
        val playable = video(120)
        val unavailable = video(127, VideoCodec.AV1).copy(baseUrl = "")
        assertEquals(
            playable,
            selectVideoStream(listOf(playable, unavailable), 64, VideoCodec.AVC, true)
        )
    }

    @Test
    fun `automatic quality keeps the highest stream when only its backup URL is available`() {
        val highestReturned = video(127, VideoCodec.AV1).copy(baseUrl = "", backUrl = listOf("https://example.invalid/backup"))
        assertEquals(
            highestReturned.copy(baseUrl = highestReturned.backUrl.first()),
            selectVideoStream(listOf(video(120), highestReturned), 64, VideoCodec.AVC, true)
        )
    }

    @Test
    fun `manual quality selects closest returned quality at or below preference`() {
        assertEquals(
            video(64),
            selectVideoStream(listOf(video(120), video(64), video(32)), 80, VideoCodec.AVC, false)
        )
    }

    @Test
    fun `manual quality falls back to lowest returned stream when all exceed preference`() {
        assertEquals(video(64), selectVideoStream(listOf(video(120), video(64)), 32, VideoCodec.AVC, false))
    }

    @Test
    fun `blank URLs are excluded and backup URL is promoted`() {
        val empty = video(120).copy(baseUrl = "  ", backUrl = listOf("", " "))
        val backup = video(80).copy(baseUrl = "", backUrl = listOf(" ", "https://example.invalid/backup"))
        assertEquals(
            "https://example.invalid/backup",
            selectVideoStream(listOf(empty, backup), 120, VideoCodec.AVC, true)?.baseUrl
        )
        assertNull(selectVideoStream(listOf(empty), 120, VideoCodec.AVC, true))
    }

    @Test
    fun `preferred codec wins within the selected quality`() {
        val av1 = video(80, VideoCodec.AV1)
        assertEquals(av1, selectVideoStream(listOf(video(80), av1), 80, VideoCodec.AV1, false))
    }

    @Test
    fun `codec string overrides incorrect codec id`() {
        val av1 = video(80, VideoCodec.AV1).copy(codecId = 7)
        assertEquals(av1, selectVideoStream(listOf(video(80).copy(codecId = 13), av1), 80, VideoCodec.AV1, false))
    }

    @Test
    fun `codec id is fallback when string missing`() {
        val hevc = video(80, VideoCodec.HEVC).copy(codecs = null)
        assertEquals(hevc, selectVideoStream(listOf(video(80), hevc), 80, VideoCodec.HEVC, false))
    }

    @Test
    fun `fallback prefers AVC and recognizes alternate codec prefixes`() {
        val avc = video(80)
        assertEquals(avc, selectVideoStream(listOf(video(80, VideoCodec.AV1), avc), 80, VideoCodec.HEVC, false))
        assertEquals(VideoCodec.HVC1, video(80).copy(codecs = "hvc1.1.6.L120.B0").streamCodec())
        assertEquals(VideoCodec.DVH1, video(80).copy(codecs = "dvhe.05.06").streamCodec())
        assertEquals(VideoCodec.HEVC, video(80).copy(codecs = "HEV1.1.6.L120.B0").streamCodec())
    }
}
