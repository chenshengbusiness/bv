package dev.aaa1115910.bv.viewmodel.player

import dev.aaa1115910.biliapi.entity.DashVideo
import dev.aaa1115910.bv.entity.VideoCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoDecoderSupportTest {
    private fun stream(
        quality: Int = 80,
        width: Int = 1920,
        height: Int = 1080,
        fps: String = "30000/1001",
        codec: String? = "avc1.640028",
        codecId: Int = 7
    ) = DashVideo(quality, "https://example.invalid/video", 1000, codecId, width, height, fps, emptyList(), codec)

    private fun hardware(supports: (DecoderVideoFormat) -> Boolean = { true }) =
        VideoDecoderCapability("c2.vendor.decoder", true, supports)

    private fun software(supports: (DecoderVideoFormat) -> Boolean = { true }) =
        VideoDecoderCapability("c2.android.avc.decoder", false, supports)

    @Test
    fun `checks normalized MIME codec size and fractional frame rate`() {
        val support = VideoDecoderSupport(
            queryDecoders = { mime ->
                if (mime != "video/hevc") emptyList() else listOf(hardware {
                    it.codecs == "hvc1.1.6.L120.B0" && it.width == 3840 &&
                        it.height == 2160 && kotlin.math.abs(it.frameRate - 29.97003f) < 0.001f
                })
            },
            softwareDecoderEnabled = { false }
        )
        assertTrue(support.isSupported(stream(120, 3840, 2160, codec = " HVC1.1.6.L120.B0 ", codecId = 7)))
        assertFalse(support.isSupported(stream(120, 3840, 2160, fps = "60", codec = "hvc1.1.6.L120.B0")))
        assertFalse(support.isSupported(stream(127, 7680, 4320, codec = "hvc1.1.6.L120.B0")))
    }

    @Test
    fun `unsupported profile or missing decoder is rejected`() {
        val support = VideoDecoderSupport({ mime ->
            if (mime == "video/avc") listOf(hardware { it.codecs == "avc1.640028" }) else emptyList()
        }, { false })
        assertFalse(support.isSupported(stream(codec = "avc1.6e0033")))
        assertFalse(support.isSupported(stream(codec = "av01.0.08M.08")))
    }

    @Test
    fun `hardware is tried before software and large hardware streams are allowed`() {
        val checked = mutableListOf<String>()
        val support = VideoDecoderSupport({
            listOf(software { checked += "software"; true }, hardware { checked += "hardware"; true })
        }, { false })
        assertTrue(support.isSupported(stream()))
        assertEquals(listOf("hardware"), checked)
        assertTrue(support.isSupported(stream(127, 7680, 4320)))
    }

    @Test
    fun `software only 8K is excluded from automatic highest selection`() {
        val support = VideoDecoderSupport({ listOf(software()) }, { false })
        val ordinary = stream()
        val eightK = stream(127, 7680, 4320)
        assertEquals(ordinary, selectVideoStream(listOf(eightK, ordinary), 127, VideoCodec.AVC, true, support::isSupported))
        assertFalse(support.isSupported(stream(116, fps = "60")))
    }

    @Test
    fun `forced software matches player selection rather than using available hardware`() {
        var forceSoftware = false
        val support = VideoDecoderSupport({ listOf(hardware(), software()) }, { forceSoftware })
        val fourK = stream(120, 3840, 2160)
        assertTrue(support.isSupported(fourK))
        forceSoftware = true
        assertFalse(support.isSupported(fourK))
        assertTrue(support.isSupported(stream()))
        forceSoftware = false
        assertTrue(support.isSupported(fourK))
    }

    @Test
    fun `forced software falls back only when named software decoders are absent`() {
        assertTrue(VideoDecoderSupport({ listOf(hardware()) }, { true }).isSupported(stream(120, 3840, 2160)))
        val unsupportedSoftware = VideoDecoderSupport({ listOf(hardware(), software { false }) }, { true })
        assertFalse(unsupportedSoftware.isSupported(stream()))
        val google = VideoDecoderCapability("OMX.google.h264.decoder", false) { true }
        assertFalse(VideoDecoderSupport({ listOf(hardware(), google) }, { true }).isSupported(stream(120, 3840, 2160)))
    }

    @Test
    fun `decoder enumeration and identical format checks are cached without URL keys`() {
        var queries = 0
        var checks = 0
        val support = VideoDecoderSupport({ queries++; listOf(hardware { checks++; true }) }, { false })
        assertTrue(support.isSupported(stream()))
        assertTrue(support.isSupported(stream().copy(baseUrl = "https://example.invalid/another", bandwidth = 2000)))
        assertEquals(1, queries)
        assertEquals(1, checks)
        assertTrue(support.isSupported(stream(width = 1280, height = 720)))
        assertEquals(1, queries)
        assertEquals(2, checks)
    }

    @Test
    fun `codec id fallback includes HEVC AV1 and Dolby MIME`() {
        val support = VideoDecoderSupport({ mime ->
            if (mime in setOf("video/hevc", "video/av01", "video/dolby-vision")) listOf(hardware()) else emptyList()
        }, { false })
        assertTrue(support.isSupported(stream(codec = null, codecId = 12)))
        assertTrue(support.isSupported(stream(codec = null, codecId = 13)))
        assertTrue(support.isSupported(stream(codec = "dvhe.05.06", codecId = 0)))
        assertFalse(support.isSupported(stream()))
    }

    @Test
    fun `unknown ordinary MP4 is allowed but unknown high resolution is not promoted`() {
        val support = VideoDecoderSupport({ error("Unknown codec must not query decoders") }, { false })
        assertTrue(support.isSupported(stream(codec = null, codecId = 0)))
        assertTrue(support.isSupported(stream(width = 0, height = 0, fps = "", codec = null, codecId = 0)))
        assertFalse(support.isSupported(stream(127, 7680, 4320, codec = null, codecId = 0)))
        assertFalse(support.isSupported(stream(120, codec = null, codecId = 0)))
    }

    @Test
    fun `malformed frame rate stays unknown and does not grant software capability`() {
        val hardware = VideoDecoderSupport({ listOf(hardware { it.frameRate == -1f }) }, { false })
        val software = VideoDecoderSupport({ listOf(software()) }, { false })
        for (fps in listOf("", "n/a", "30/0", "NaN", "Infinity", "-30", "0")) {
            assertTrue(hardware.isSupported(stream(fps = fps)))
            assertFalse(software.isSupported(stream(fps = fps)))
        }
    }

    @Test
    fun `broken codec enumeration is conservative and isolated by MIME`() {
        val support = VideoDecoderSupport({ mime ->
            if (mime == "video/avc") error("Device query failed") else listOf(hardware())
        }, { false })
        assertFalse(support.isSupported(stream()))
        assertTrue(support.isSupported(stream(codec = "hev1.1.6.L120.B0")))
    }

    @Test
    fun `broken decoder capability does not hide a working alternative`() {
        val support = VideoDecoderSupport({ listOf(hardware { error("Broken device capability") }, hardware()) }, { false })
        assertTrue(support.isSupported(stream()))
    }
}
