package dev.aaa1115910.bv.entity.carddata

import dev.aaa1115910.biliapi.entity.user.isChargingBadge

data class VideoCardData(
    val avid: Long,
    val cid: Long? = null,
    val epId: Int? = null,
    val title: String,
    val cover: String,
    val upName: String,
    val upMid: Long? = null,
    val playString: String =  "",
    val danmakuString: String =  "",
    val timeString: String =  "",
    val jumpToSeason: Boolean = false,
    val pubTime: String? = null,
    val badge: String? = null,
    val isChargingExclusive: Boolean = false
) {
    val displayBadge: String?
        get() = when {
            isChargingBadge(badge) -> badge
            isChargingExclusive -> "充电专属"
            else -> badge?.takeIf { it.isNotBlank() && it != "动态" && it != "动态视频" }
        }
}
