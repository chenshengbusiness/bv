package dev.aaa1115910.bv.entity

import dev.aaa1115910.biliapi.entity.video.VideoPage
import dev.aaa1115910.biliapi.entity.user.DynamicVideo
import dev.aaa1115910.biliapi.entity.user.isChargingBadge

data class VideoListItem(
    val aid: Long,
    val cid: Long,
    val epid: Int? = null,
    val seasonId: Int? = null,
    val title: String,
    val cover: String? = null,
    // 针对UGC合集内视频的分P
    val ugcPages: List<VideoPage>? = null,
    // 视频属性，不保存当前账号易过期的播放权限。
    val isChargingExclusive: Boolean = false
) {
    companion object {
        fun fromDynamicVideo(video: DynamicVideo) = VideoListItem(
            aid = video.aid,
            cid = video.cid,
            epid = video.epid,
            seasonId = video.seasonId,
            title = video.title,
            cover = video.cover,
            isChargingExclusive = video.isChargingExclusive || isChargingBadge(video.badge)
        )
    }
}
