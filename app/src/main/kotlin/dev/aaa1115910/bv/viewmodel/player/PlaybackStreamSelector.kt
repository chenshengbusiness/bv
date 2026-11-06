package dev.aaa1115910.bv.viewmodel.player

import dev.aaa1115910.biliapi.entity.DashVideo
import dev.aaa1115910.bv.entity.VideoCodec

/** Select only server-returned, playable streams; account membership is not an entitlement check. */
fun selectVideoStream(
    videos: List<DashVideo>,
    preferredQuality: Int,
    preferredCodec: VideoCodec,
    autoHighest: Boolean,
    isSupported: (DashVideo) -> Boolean
): DashVideo? {
    val playable = videos.mapNotNull { stream ->
        val url = stream.baseUrl.takeIf { it.isNotBlank() }
            ?: stream.backUrl.firstOrNull { it.isNotBlank() }
            ?: return@mapNotNull null
        val candidate = if (stream.baseUrl == url) stream else stream.copy(baseUrl = url)
        candidate.takeIf(isSupported)
    }
    val targetQuality = if (autoHighest) {
        playable.maxOfOrNull { it.quality }
    } else {
        playable.filter { it.quality <= preferredQuality }.maxOfOrNull { it.quality }
            ?: playable.minOfOrNull { it.quality }
    } ?: return null

    // Quality takes precedence over codec. Prefer a predictable AVC fallback rather than input order.
    return playable.filter { it.quality == targetQuality }.minWithOrNull(
        compareBy<DashVideo> { if (it.streamCodec() == preferredCodec) 0 else 1 }
            .thenBy {
                when (it.streamCodec()) {
                    VideoCodec.AVC -> 0
                    VideoCodec.HEVC, VideoCodec.HVC1 -> 1
                    VideoCodec.AV1 -> 2
                    VideoCodec.DVH1 -> 3
                    null -> 4
                }
            }
            .thenBy { it.bandwidth }
            .thenBy { it.baseUrl }
    )
}

/** codecId can be wrong on HTTP responses; prefer the RFC 6381 codec string when recognized. */
internal fun DashVideo.streamCodec(): VideoCodec? {
    val codec = codecs?.trim()?.lowercase().orEmpty()
    return when {
        codec.startsWith("avc1") || codec.startsWith("avc3") -> VideoCodec.AVC
        codec.startsWith("hev1") -> VideoCodec.HEVC
        codec.startsWith("hvc1") -> VideoCodec.HVC1
        codec.startsWith("av01") -> VideoCodec.AV1
        codec.startsWith("dvh1") || codec.startsWith("dvhe") -> VideoCodec.DVH1
        else -> when (codecId) {
            7 -> VideoCodec.AVC
            12 -> VideoCodec.HEVC
            13 -> VideoCodec.AV1
            else -> null
        }
    }
}
