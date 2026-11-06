package dev.aaa1115910.bv.viewmodel.player

import dev.aaa1115910.biliapi.entity.DashVideo
import dev.aaa1115910.bv.entity.VideoCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackStreamSelectorTest {
    private fun video(quality: Int, codec: VideoCodec = VideoCodec.AVC) = DashVideo(
        quality, "https://example.invalid/$quality/${codec.name}", 1000, codec.codecId,
        1920, 1080, "30000/1001", emptyList(), codec.prefix
    )

    @Test
    fun `new target is independent of previous quality`() {
        val old = video(64)
        val target = video(120)
        assertEquals(target, selectVideoStream(listOf(old, target), 120, VideoCodec.AVC, false) { true })
    }

    @Test
    fun `missing preferred codec falls back within target quality`() {
        val lowPreferred = video(64, VideoCodec.HEVC)
        val target = video(80)
        assertEquals(target, selectVideoStream(listOf(lowPreferred, target), 80, VideoCodec.HEVC, false) { true })
    }

    @Test
    fun `automatic highest skips unsupported streams`() {
        val supported = video(120)
        val unsupported = video(127, VideoCodec.AV1)
        assertEquals(supported, selectVideoStream(listOf(unsupported, supported, video(64)), 64, VideoCodec.AV1, true) { it.quality != 127 })
    }

    @Test
    fun `manual selection falls back downward before considering any higher quality`() {
        val lower = video(64)
        assertEquals(lower, selectVideoStream(listOf(video(120), lower, video(32)), 80, VideoCodec.AVC, false) { true })
    }

    @Test
    fun `manual selection uses lowest available when all qualities exceed preference`() {
        val lowest = video(64)
        assertEquals(lowest, selectVideoStream(listOf(video(120), lowest), 32, VideoCodec.AVC, false) { true })
    }

    @Test
    fun `empty or entirely unsupported lists have no selection`() {
        assertNull(selectVideoStream(emptyList(), 80, VideoCodec.AVC, true) { true })
        assertNull(selectVideoStream(listOf(video(80)), 80, VideoCodec.AVC, true) { false })
    }

    @Test
    fun `blank main and backup URLs are not playable`() {
        val empty = video(120).copy(baseUrl = "  ", backUrl = listOf("", " "))
        val usable = video(64)
        assertEquals(usable, selectVideoStream(listOf(empty, usable), 120, VideoCodec.AVC, true) { true })
        assertNull(selectVideoStream(listOf(empty), 120, VideoCodec.AVC, true) { true })
    }

    @Test
    fun `backup only stream supplies usable main URL to player`() {
        val backup = video(80).copy(baseUrl = "", backUrl = listOf(" ", "https://example.invalid/backup"))
        val result = selectVideoStream(listOf(backup), 80, VideoCodec.AVC, false) { true }
        assertEquals("https://example.invalid/backup", result?.baseUrl)
    }

    @Test
    fun `preferred codec wins regardless of input ordering`() {
        val av1 = video(80, VideoCodec.AV1)
        val avc = video(80)
        assertEquals(av1, selectVideoStream(listOf(avc, av1), 80, VideoCodec.AV1, false) { true })
        assertEquals(av1, selectVideoStream(listOf(av1, avc), 80, VideoCodec.AV1, false) { true })
    }

    @Test
    fun `codec string overrides incorrect codec id`() {
        val avc = video(80).copy(codecId = 13)
        val av1 = video(80, VideoCodec.AV1).copy(codecId = 7)
        assertEquals(av1, selectVideoStream(listOf(avc, av1), 80, VideoCodec.AV1, false) { true })
    }

    @Test
    fun `codec id is fallback when string missing and unknown MP4 can be selected`() {
        val hevc = video(80, VideoCodec.HEVC).copy(codecs = null)
        assertEquals(hevc, selectVideoStream(listOf(video(80), hevc), 80, VideoCodec.HEVC, false) { true })
        val mp4 = video(80).copy(codecId = 0, codecs = null)
        assertEquals(mp4, selectVideoStream(listOf(mp4), 80, VideoCodec.AV1, true) { true })
    }

    @Test
    fun `fallback prefers AVC and recognizes alternate HEVC and Dolby prefixes`() {
        val avc = video(80)
        assertEquals(avc, selectVideoStream(listOf(video(80, VideoCodec.AV1), avc), 80, VideoCodec.HEVC, false) { true })
        assertEquals(VideoCodec.HVC1, video(80).copy(codecs = "hvc1.1.6.L120.B0").streamCodec())
        assertEquals(VideoCodec.DVH1, video(80).copy(codecs = "dvhe.05.06").streamCodec())
        assertEquals(VideoCodec.HEVC, video(80).copy(codecs = "HEV1.1.6.L120.B0").streamCodec())
    }
}
