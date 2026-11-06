package dev.aaa1115910.biliapi.entity

import bilibili.app.playerunite.v1.PlayViewUniteReply
import bilibili.playershared.DashVideo as GrpcDashVideo
import bilibili.playershared.PlayArc
import bilibili.playershared.Stream
import bilibili.playershared.StreamInfo
import bilibili.playershared.StreamLimit
import bilibili.playershared.VodInfo
import dev.aaa1115910.biliapi.http.entity.video.PlayUrlData
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import dev.aaa1115910.biliapi.http.entity.proxy.ProxyWebPlayUrlData
import dev.aaa1115910.biliapi.http.entity.proxy.ProxyAppPlayUrlData
import dev.aaa1115910.biliapi.http.entity.video.Dash
import dev.aaa1115910.biliapi.http.entity.video.DashData
import dev.aaa1115910.biliapi.http.entity.video.SegmentBase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackAccessTest {
    private fun http(preview: Int? = null, url: String = "https://example.test/full.mp4"): PlayUrlData =
        Json.decodeFromString("""{
            ${preview?.let { "\"is_preview\":$it," }.orEmpty()}
            "from":"local","result":"suee","message":"","quality":80,"format":"mp4",
            "timelength":60000,"accept_format":"mp4","video_codecid":7,
            "seek_param":"start","seek_type":"second",
            "durl":[{"order":1,"length":60000,"size":100,"ahead":"","vhead":"","url":"$url"}]
        }""")

    private fun stream(quality: Int = 80, url: String = "https://example.test/full.m4s", info: StreamInfo.Builder.() -> Unit = {}): Stream =
        Stream.newBuilder()
            .setStreamInfo(StreamInfo.newBuilder().setQuality(quality).setIntact(true).apply(info))
            .setDashVideo(GrpcDashVideo.newBuilder().setBaseUrl(url).setCodecid(7))
            .build()

    private fun grpc(preview: Boolean?, vararg streams: Stream): PlayData = PlayData.fromPlayViewUniteReply(
        PlayViewUniteReply.newBuilder()
            .setVodInfo(VodInfo.newBuilder().setVideoCodecid(7).addAllStreamList(streams.toList()))
            .apply { preview?.let { setPlayArc(PlayArc.newBuilder().setIsPreview(it)) } }
            .build()
    )

    @Test
    fun `http access requires explicit preview evidence and playable url`() {
        assertEquals(PlaybackAccess.Unknown, PlayData.fromPlayUrlData(http()).access)
        assertEquals(PlaybackAccess.Full, PlayData.fromPlayUrlData(http(0)).access)
        assertEquals(PlaybackAccess.Preview, PlayData.fromPlayUrlData(http(1)).access)
        assertEquals(PlaybackAccess.Unknown, PlayData.fromPlayUrlData(http(0, "")).access)
    }

    @Test
    fun `grpc absent play arc is not explicit full access`() {
        assertEquals(PlaybackAccess.Unknown, grpc(null, stream()).access)
        assertEquals(PlaybackAccess.Full, grpc(false, stream { setNeedVip(true) }).access)
        assertEquals(PlaybackAccess.Preview, grpc(true, stream { setIntact(false) }).access)
        assertEquals(PlaybackAccess.Unknown, grpc(false).access)
        assertEquals(PlaybackAccess.Denied, grpc(false, stream { setErrCode(6002003) }).access)
    }

    @Test
    fun `unknown codecs cannot contaminate reliable full response`() {
        val full = grpc(false, stream(80))
        val unknown = grpc(null, stream(120))
        for (result in listOf(full + unknown, unknown + full)) {
            assertEquals(PlaybackAccess.Full, result.access)
            assertEquals(listOf(80), result.dashVideos.map { it.quality })
        }
    }

    @Test
    fun `proxy full and preview durl retain playable urls`() {
        for (preview in listOf(0, 1)) {
            val json = Json.encodeToString(http(preview))
            val web = PlayData.fromPlayUrlData(Json.decodeFromString<ProxyWebPlayUrlData>(json))
            val app = PlayData.fromPlayUrlData(Json.decodeFromString<ProxyAppPlayUrlData>(json))
            for (result in listOf(web, app)) {
                assertEquals(listOf("https://example.test/full.mp4"), result.dashVideos.map { it.baseUrl })
                assertEquals(if (preview == 0) PlaybackAccess.Full else PlaybackAccess.Preview, result.access)
            }
        }
    }

    @Test
    fun `http dash explicit preview uses actual codec id and not quality id`() {
        val video = DashData(80, "https://example.test/preview.m4s", emptyList(), 100,
            "video/mp4", "avc1", 1920, 1080, "30", "1:1", 1, SegmentBase("0-1", "2-3"), 7)
        val result = PlayData.fromPlayUrlData(http(1).copy(durl = emptyList(), dash = Dash(60, 1f, listOf(video))))
        assertEquals(PlaybackAccess.Preview, result.access)
        assertEquals(7, result.dashVideos.single().codecId)
    }

    @Test
    fun `grpc segmented full video is not inferred preview`() {
        val stream = Stream.newBuilder().setStreamInfo(StreamInfo.newBuilder().setQuality(80).setIntact(true))
            .setSegmentVideo(bilibili.playershared.SegmentVideo.newBuilder()
                .addSegment(bilibili.playershared.ResponseUrl.newBuilder().setUrl("https://example.test/full.mp4")))
            .build()
        assertEquals(PlaybackAccess.Full, grpc(false, stream).access)
        assertEquals(7, grpc(false, stream).dashVideos.single().codecId)
        assertEquals(listOf("avc1"), grpc(false, stream).codec[80])
        assertFalse(grpc(null, stream).needPay)
    }

    @Test
    fun `explicit full mp4 is not a paid preview`() {
        assertFalse(PlayData.fromPlayUrlData(http(0)).needPay)
    }

    @Test
    fun `missing preview flag does not infer payment from container`() {
        assertFalse(PlayData.fromPlayUrlData(http()).needPay)
    }

    @Test
    fun `grpc explicit preview applies to dash too`() {
        assertTrue(grpc(true, stream()).needPay)
    }

    @Test
    fun `unplayable and blank streams never reach selection`() {
        val result = grpc(false,
            stream(80),
            stream(120) { setErrCode(6002003) },
            stream(116) { setLimit(StreamLimit.newBuilder().setMsg("需要购买")) },
            stream(112) { setNeedLogin(true); setIntact(false) },
            stream(64, " ")
        )
        assertEquals(listOf(80), result.dashVideos.map { it.quality })
        assertEquals(setOf(80), result.codec.keys)
    }

    @Test
    fun `vip requirement alone does not reject entitled stream`() {
        assertEquals(1, grpc(false, stream { setNeedVip(true) }).dashVideos.size)
    }

    @Test
    fun `codec merge includes keys from both replies`() {
        val result = grpc(false, stream(80)) + grpc(false, stream(120))
        assertEquals(setOf(80, 120), result.codec.keys)
    }

    @Test
    fun `preview codec never replaces full stream or leaks extra qualities`() {
        val full = grpc(false, stream(80))
        val preview = grpc(true, stream(80, "https://example.test/preview.m4s"), stream(120))
        for (result in listOf(full + preview, preview + full)) {
            assertFalse(result.needPay)
            assertEquals(listOf("https://example.test/full.m4s"), result.dashVideos.map { it.baseUrl })
            assertEquals(setOf(80), result.codec.keys)
        }
    }
}
