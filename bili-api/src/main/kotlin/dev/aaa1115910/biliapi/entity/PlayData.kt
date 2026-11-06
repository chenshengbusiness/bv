package dev.aaa1115910.biliapi.entity

import bilibili.app.playerunite.v1.PlayViewUniteReply
import bilibili.pgc.gateway.player.v2.dashVideoOrNull
import bilibili.pgc.gateway.player.v2.dolbyOrNull
import bilibili.pgc.gateway.player.v2.segmentVideoOrNull
import bilibili.playershared.dashVideoOrNull
import bilibili.playershared.dolbyOrNull
import bilibili.playershared.lossLessItemOrNull
import bilibili.playershared.segmentVideoOrNull

data class PlayData(
    val dashVideos: List<DashVideo>,
    val dashAudios: List<DashAudio>,
    val dolby: DashAudio? = null,
    val flac: DashAudio? = null,
    val codec: Map<Int, List<String>> = emptyMap(),
    val needPay: Boolean = false,
    val access: PlaybackAccess = PlaybackAccess.Unknown,
) {
    companion object {
        private fun previewFlag(value: Int?): Boolean? = when (value) {
            0 -> false
            1 -> true
            else -> null
        }

        // needVip/needLogin 描述流的条件，不代表当前账号一定不满足条件。
        // 完整响应中不能混入非完整流；明确试看允许保留非完整流。
        private fun playable(
            errCode: Int, hasLimit: Boolean, needVip: Boolean,
            needLogin: Boolean, intact: Boolean, preview: Boolean?
        ): Boolean = errCode == 0 && !hasLimit &&
            (intact || preview == true || (preview == null && !needVip && !needLogin))

        private fun PlayData.withAccess(preview: Boolean?, restricted: Boolean = false): PlayData {
            val videos = dashVideos.filter { it.baseUrl.isNotBlank() }
            val access = when {
                preview == true -> PlaybackAccess.Preview
                videos.isEmpty() && restricted -> PlaybackAccess.Denied
                videos.isNotEmpty() && preview == false -> PlaybackAccess.Full
                else -> PlaybackAccess.Unknown
            }
            return copy(
                dashVideos = videos,
                dashAudios = dashAudios.filter { it.baseUrl.isNotBlank() },
                dolby = dolby?.takeIf { it.baseUrl.isNotBlank() },
                flac = flac?.takeIf { it.baseUrl.isNotBlank() },
                // 只公布实际可选流，不能把 support_formats 中无权的清晰度用于选流。
                codec = videos.groupBy { it.quality }.mapValues { (_, streams) ->
                    streams.mapNotNull { it.codecs }.distinct().filter { it != "none" }
                },
                needPay = access == PlaybackAccess.Preview || access == PlaybackAccess.Denied,
                access = access
            )
        }

        fun fromPlayViewUniteReply(playViewUniteReply: PlayViewUniteReply): PlayData {
            val vodInfo = playViewUniteReply.vodInfo
            // 缺少 PlayArc 时，proto3 默认 false 不能作为完整权限证据。
            val preview = playViewUniteReply.takeIf { it.hasPlayArc() }?.playArc?.isPreview
            val streams = vodInfo.streamListList.filter {
                val info = it.streamInfo
                playable(info.errCode, info.hasLimit(), info.needVip, info.needLogin, info.intact, preview)
            }
            val restricted = vodInfo.streamListList.any {
                val info = it.streamInfo
                info.errCode != 0 || info.hasLimit() || (!info.intact && (info.needLogin || info.needVip))
            }
            val dashVideoStreams = streams.filter { !it.dashVideoOrNull?.baseUrl.isNullOrBlank() }
            val segmentVideoStreams = streams.filter { !it.segmentVideoOrNull?.segmentList?.firstOrNull()?.url.isNullOrBlank() }

            val audioList = vodInfo.dashAudioList
            val dolbyItem = vodInfo.dolbyOrNull?.audioList?.firstOrNull()
            val lossLessItem = vodInfo.lossLessItemOrNull?.audio.takeIf { it?.id != 0 }

            // 处理 dashVideo
            val dashVideos = dashVideoStreams.map {
                DashVideo(
                    quality = it.streamInfo.quality,
                    baseUrl = it.dashVideo.baseUrl,
                    bandwidth = it.dashVideo.bandwidth,
                    codecId = it.dashVideo.codecid,
                    width = it.dashVideo.width,
                    height = it.dashVideo.height,
                    frameRate = it.dashVideo.frameRate,
                    backUrl = it.dashVideo.backupUrlList,
                    codecs = CodeType.fromCodecId(it.dashVideo.codecid).str
                )
            }.toMutableList()

            // segmentVideo 也可能是完整视频；容器不参与权限判断。
            if (dashVideos.isEmpty()) {
                segmentVideoStreams.forEach { stream ->
                    // 使用 segmentVideo 中的第一个 durl 作为主流
                    val firstSegment = stream.segmentVideo.segmentList.firstOrNull()
                    if (firstSegment != null) {
                        dashVideos.add(
                            DashVideo(
                                quality = stream.streamInfo.quality,
                                baseUrl = firstSegment.url,  // 使用 durl 的 url
                                bandwidth = 0,  // segmentVideo 中没有 bandwidth 信息
                                codecId = vodInfo.videoCodecid,
                                width = 0,  // segmentVideo 中没有宽高信息
                                height = 0,
                                frameRate = "",
                                backUrl = firstSegment.backupUrlList,  // 使用 durl 的备用 URL
                                codecs = CodeType.fromCodecId(vodInfo.videoCodecid).str
                            )
                        )
                    }
                }
            }

            val dashAudios = audioList.map {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrlList
                )
            }

            val dolby = dolbyItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrlList
                )
            }

            val flac = lossLessItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrlList
                )
            }

            return PlayData(
                dashVideos = dashVideos,
                dashAudios = dashAudios,
                dolby = dolby,
                flac = flac,
            ).withAccess(preview, restricted)
        }

        fun fromPgcPlayViewReply(pgcPlayViewReply: bilibili.pgc.gateway.player.v2.PlayViewReply): PlayData {
            val vodInfo = pgcPlayViewReply.videoInfo

            val preview = pgcPlayViewReply.takeIf { it.hasBusiness() }?.business?.isPreview
            val streams = vodInfo.streamListList.filter {
                val info = it.info
                playable(info.errCode, info.hasLimit(), info.needVip, info.needLogin, info.intact, preview)
            }
            val restricted = vodInfo.streamListList.any {
                val info = it.info
                info.errCode != 0 || info.hasLimit() || (!info.intact && (info.needLogin || info.needVip))
            }
            val dashVideoStreams = streams.filter { !it.dashVideoOrNull?.baseUrl.isNullOrBlank() }
            val segmentVideoStreams = streams.filter { !it.segmentVideoOrNull?.segmentList?.firstOrNull()?.url.isNullOrBlank() }

            val audioList = vodInfo.dashAudioList
            val dolbyItem = vodInfo.dolbyOrNull?.audio

            // 处理 dashVideo
            val dashVideos = dashVideoStreams.map {
                DashVideo(
                    quality = it.info.quality,
                    baseUrl = it.dashVideo.baseUrl,
                    bandwidth = it.dashVideo.bandwidth,
                    codecId = it.dashVideo.codecid,
                    width = it.dashVideo.width,
                    height = it.dashVideo.height,
                    frameRate = it.dashVideo.frameRate,
                    backUrl = it.dashVideo.backupUrlList,
                    codecs = CodeType.fromCodecId(it.dashVideo.codecid).str
                )
            }.toMutableList()

            // 当 dashVideo 不存在时，使用 segmentVideo（试看流）的 durl 填充
            if (dashVideos.isEmpty() && segmentVideoStreams.isNotEmpty()) {
                segmentVideoStreams.forEach { stream ->
                    // 使用 segmentVideo 中的第一个分段作为主流
                    val firstSegment = stream.segmentVideo.segmentList.firstOrNull()
                    if (firstSegment != null) {
                        dashVideos.add(
                            DashVideo(
                                quality = stream.info.quality,
                                baseUrl = firstSegment.url,  // 使用 durl 的 url
                                bandwidth = 0,  // segmentVideo 中没有 bandwidth 信息
                                codecId = vodInfo.videoCodecid,
                                width = 0,  // segmentVideo 中没有宽高信息
                                height = 0,
                                frameRate = "",
                                backUrl = firstSegment.backupUrlList,  // 使用 durl 的备用 URL
                                codecs = CodeType.fromCodecId(vodInfo.videoCodecid).str
                            )
                        )
                    }
                }
            }

            val dashAudios = audioList.map {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrlList
                )
            }

            val dolby = dolbyItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.codecid,
                    backUrl = it.backupUrlList
                )
            }

            return PlayData(
                dashVideos = dashVideos,
                dashAudios = dashAudios,
                dolby = dolby,
                flac = null,
            ).withAccess(preview, restricted)
        }

        fun fromPlayUrlData(playUrlData: dev.aaa1115910.biliapi.http.entity.video.PlayUrlData): PlayData {
            val hasDash = playUrlData.dash != null
            val preview = previewFlag(playUrlData.isPreview)

            val audios = playUrlData.dash?.audio
            val dolbyItem = playUrlData.dash?.dolby?.audio?.firstOrNull()
            val flacItem = playUrlData.dash?.flac?.audio

            val dashVideos = if (hasDash) {
                playUrlData.dash!!.video.map {
                    DashVideo(
                        quality = it.id,
                        baseUrl = it.baseUrl,
                        bandwidth = it.bandwidth,
                        codecId = it.codecId,
                        width = it.width,
                        height = it.height,
                        frameRate = it.frameRate,
                        backUrl = it.backupUrl,
                        codecs = it.codecs
                    )
                }
            } else {
                // FLV/MP4 使用 durl；是否试看仅由显式 is_preview 决定。
                playUrlData.durl.map {
                    DashVideo(
                        quality = playUrlData.quality,
                        baseUrl = it.url,
                        backUrl = it.backupUrl,
                        codecId = playUrlData.videoCodecId,
                        // durl 模式下没有这些信息，给默认值
                        bandwidth = 0, width = 0, height = 0, frameRate = "", codecs = ""
                    )
                }
            }
            val dashAudios = audios?.map {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            } ?: emptyList()
            val dolby = dolbyItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            }
            val flac = flacItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            }

            return PlayData(
                dashVideos = dashVideos,
                dashAudios = dashAudios,
                dolby = dolby,
                flac = flac,
            ).withAccess(preview)
        }

        fun fromPlayUrlData(playUrlData: dev.aaa1115910.biliapi.http.entity.proxy.ProxyWebPlayUrlData): PlayData {
            val videos = playUrlData.dash?.video ?: emptyList()
            val audios = playUrlData.dash?.audio
            val dolbyItem = playUrlData.dash?.dolby?.audio?.firstOrNull()
            val flacItem = playUrlData.dash?.flac?.audio

            val dashVideos = videos.map {
                DashVideo(
                    quality = it.id,
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.codecId,
                    width = it.width,
                    height = it.height,
                    frameRate = it.frameRate,
                    backUrl = it.backupUrl,
                    codecs = it.codecs
                )
            }.filter { it.baseUrl.isNotBlank() }.ifEmpty {
                playUrlData.durl.filter { it.url.isNotBlank() }.map {
                    DashVideo(
                        quality = playUrlData.quality, baseUrl = it.url, backUrl = it.backupUrl,
                        codecId = playUrlData.videoCodecId, bandwidth = 0,
                        width = 0, height = 0, frameRate = "", codecs = ""
                    )
                }
            }
            val dashAudios = audios?.map {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            } ?: emptyList()
            val dolby = dolbyItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            }
            val flac = flacItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            }

            return PlayData(
                dashVideos = dashVideos,
                dashAudios = dashAudios,
                dolby = dolby,
                flac = flac,
            ).withAccess(previewFlag(playUrlData.isPreview))
        }

        fun fromPlayUrlData(playUrlData: dev.aaa1115910.biliapi.http.entity.proxy.ProxyAppPlayUrlData): PlayData {
            val videos = playUrlData.dash?.video ?: emptyList()
            val audios = playUrlData.dash?.audio
            val dolbyItem = playUrlData.dash?.dolby?.audio?.firstOrNull()
            val flacItem = playUrlData.dash?.flac?.audio

            val dashVideos = videos.map {
                DashVideo(
                    quality = it.id,
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.codecId,
                    width = it.width,
                    height = it.height,
                    frameRate = it.frameRate,
                    backUrl = it.backupUrl,
                    codecs = it.codecs
                )
            }.filter { it.baseUrl.isNotBlank() }.ifEmpty {
                playUrlData.durl.filter { it.url.isNotBlank() }.map {
                    DashVideo(
                        quality = playUrlData.quality, baseUrl = it.url, backUrl = it.backupUrl,
                        codecId = playUrlData.videoCodecId, bandwidth = 0,
                        width = 0, height = 0, frameRate = "", codecs = ""
                    )
                }
            }
            val dashAudios = audios?.map {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            } ?: emptyList()
            val dolby = dolbyItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            }
            val flac = flacItem?.let {
                DashAudio(
                    baseUrl = it.baseUrl,
                    bandwidth = it.bandwidth,
                    codecId = it.id,
                    backUrl = it.backupUrl
                )
            }

            return PlayData(
                dashVideos = dashVideos,
                dashAudios = dashAudios,
                dolby = dolby,
                flac = flac,
            ).withAccess(previewFlag(playUrlData.isPreview))
        }

        fun fromPlayUrlV2Data(playUrlV2Data: dev.aaa1115910.biliapi.http.entity.video.PlayUrlV2Data): PlayData {
            return fromPlayUrlData(playUrlV2Data.videoInfo)
        }
    }

    operator fun plus(other: PlayData): PlayData {
        // 不同权限的 codec 请求不可混流；Full 必须保留自身的 URL 和清晰度。
        fun PlayData.rank() = when (access) {
            PlaybackAccess.Full -> 3
            PlaybackAccess.Preview -> 2
            PlaybackAccess.Unknown -> 1
            PlaybackAccess.Denied -> 0
        }
        if (access != other.access) return if (rank() >= other.rank()) this else other
        return PlayData(
            dashVideos = (dashVideos + other.dashVideos)
                .distinctBy { "${it.codecId}_${it.quality}" }
                .sortedByDescending { it.quality },
            dashAudios = (dashAudios + other.dashAudios)
                .distinctBy { it.codecId }
                .sortedByDescending { it.codecId },
            dolby = dolby ?: other.dolby,
            flac = flac ?: other.flac,
            codec = (codec.keys + other.codec.keys).associateWith { key ->
                (codec[key].orEmpty() + other.codec[key].orEmpty())
                    .distinct()
                    .filter { it != "none" }
            },
            needPay = needPay || other.needPay,
            access = access
        )
    }
}

/**
 * @param quality 视频分辨率
 * @param baseUrl 主线流
 * @param bandwidth 码率
 * @param codecId 编码ID
 * @param width 视频宽度
 * @param height 视频高度
 * @param frameRate 帧率
 * @param backUrl 备用流
 * @param codecs 编码格式 仅 Web 接口有该值
 */
data class DashVideo(
    val quality: Int,
    val baseUrl: String,
    val bandwidth: Int,
    val codecId: Int,
    val width: Int,
    val height: Int,
    val frameRate: String,
    val backUrl: List<String>,
    val codecs: String? = null
)

/**
 * @param baseUrl 主线流
 * @param bandwidth 码率
 * @param codecId 编码ID
 * @param backUrl 备用流
 */
data class DashAudio(
    val baseUrl: String,
    val bandwidth: Int,
    val codecId: Int,
    val backUrl: List<String>
)
