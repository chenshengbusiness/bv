package dev.aaa1115910.bv.viewmodel.player

import android.annotation.SuppressLint
import androidx.media3.common.Format
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import dev.aaa1115910.biliapi.entity.DashVideo
import dev.aaa1115910.bv.entity.VideoCodec
import dev.aaa1115910.bv.util.Prefs

/** Device capability gate, not a guarantee of sustained playback or server entitlement. */
@SuppressLint("UnsafeOptInUsageError")
class VideoDecoderSupport internal constructor(
    private val queryDecoders: (String) -> List<VideoDecoderCapability>,
    private val softwareDecoderEnabled: () -> Boolean
) {
    constructor() : this(::queryMedia3Decoders, { Prefs.enableSoftwareVideoDecoder })

    private val decoders = mutableMapOf<String, List<VideoDecoderCapability>>()
    private val supportedFormats = LinkedHashMap<Pair<DecoderVideoFormat, Boolean>, Boolean>()

    @Synchronized
    fun isSupported(stream: DashVideo): Boolean {
        val mimeType = when (stream.streamCodec()) {
            VideoCodec.AVC -> "video/avc"
            VideoCodec.HEVC, VideoCodec.HVC1 -> "video/hevc"
            VideoCodec.AV1 -> "video/av01"
            VideoCodec.DVH1 -> "video/dolby-vision"
            // Ordinary progressive MP4 responses can omit all codec and size metadata.
            null -> return stream.quality <= 80 &&
                maxOf(stream.width, stream.height) <= 1920 && minOf(stream.width, stream.height) <= 1080
        }
        val codec = stream.codecs?.trim()?.takeIf { it.isNotEmpty() }?.let {
            // RFC 6381 level markers (e.g. HEVC L120) are case-sensitive in Media3.
            it.substringBefore('.').lowercase() + it.substringAfter('.', "").let { suffix ->
                if (suffix.isEmpty()) "" else ".$suffix"
            }
        }
        val format = DecoderVideoFormat(
            mimeType, codec, stream.width, stream.height, parseFrameRate(stream.frameRate)
        )
        val forceSoftware = softwareDecoderEnabled()
        val key = format to forceSoftware
        supportedFormats[key]?.let { return it }
        val available = decoders.getOrPut(mimeType) {
            try {
                queryDecoders(mimeType)
            } catch (_: Exception) {
                emptyList()
            }
        }
        // Match ExoMediaPlayer: forced software falls back only if the named list is empty.
        val eligible = if (forceSoftware) {
            available.filter { it.isPreferredSoftware }.ifEmpty { available }
        } else {
            available
        }
        val supported = eligible.sortedByDescending { it.hardwareAccelerated }.any { decoder ->
            // Software codec declarations often overstate real-time throughput, notably for 8K.
            val withinBudget = decoder.hardwareAccelerated ||
                (format.width > 0 && format.height > 0 &&
                    maxOf(format.width, format.height) <= 1920 &&
                    minOf(format.width, format.height) <= 1080 && format.frameRate in 0f..30f)
            withinBudget && try {
                decoder.supports(format)
            } catch (_: Exception) {
                false
            }
        }
        if (supportedFormats.size >= 128) supportedFormats.remove(supportedFormats.keys.first())
        supportedFormats[key] = supported
        return supported
    }
}

internal data class DecoderVideoFormat(
    val mimeType: String,
    val codecs: String?,
    val width: Int,
    val height: Int,
    val frameRate: Float
)

internal class VideoDecoderCapability(
    val name: String,
    val hardwareAccelerated: Boolean,
    val supports: (DecoderVideoFormat) -> Boolean
) {
    val isPreferredSoftware: Boolean
        get() = name.startsWith("OMX.google.") || name.startsWith("c2.android.")
}

private fun parseFrameRate(value: String): Float {
    val parts = value.trim().split('/')
    val rate = when (parts.size) {
        1 -> parts[0].toFloatOrNull()
        2 -> {
            val numerator = parts[0].trim().toFloatOrNull()
            val denominator = parts[1].trim().toFloatOrNull()
            if (numerator != null && denominator != null && denominator > 0) numerator / denominator else null
        }
        else -> null
    }
    return rate?.takeIf { it.isFinite() && it > 0 } ?: -1f
}

@SuppressLint("UnsafeOptInUsageError")
private fun queryMedia3Decoders(mimeType: String): List<VideoDecoderCapability> =
    MediaCodecUtil.getDecoderInfos(mimeType, false, false).map { info ->
        VideoDecoderCapability(info.name, info.hardwareAccelerated && !info.softwareOnly) { video ->
            val format = Format.Builder()
                .setSampleMimeType(video.mimeType)
                .setCodecs(video.codecs)
                .setWidth(video.width.takeIf { it > 0 } ?: Format.NO_VALUE)
                .setHeight(video.height.takeIf { it > 0 } ?: Format.NO_VALUE)
                .setFrameRate(video.frameRate)
                .build()
            // Media3 1.8.0 checks profile/level and size/rate, not merely the existence of a decoder.
            info.isFormatSupported(format)
        }
    }
