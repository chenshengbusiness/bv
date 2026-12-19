package dev.aaa1115910.bv.viewmodel.player

import dev.aaa1115910.bv.entity.VideoListItem

// 先跳过充电视频，再限制预检数量，避免连续的充电视频占满预检名额。
internal fun Sequence<VideoListItem>.autoplayCandidates(): List<VideoListItem> =
    filterNot { it.isChargingExclusive }.take(5).toList()

/** 从当前集开始，先续播剩余分 P，再按列表顺序播后续集。 */
internal fun List<VideoListItem>.nextInPlaylist(aid: Long, cid: Long): List<VideoListItem> {
    val index = indexOfFirst { it.aid == aid }
    if (index < 0) return emptyList()
    val current = this[index]
    val pages = current.ugcPages.orEmpty()
    val pageIndex = pages.indexOfFirst { it.cid == cid }
    val following = subList(index + 1, size)
    return sequence {
        if (pageIndex >= 0 && !current.isChargingExclusive) {
            for (i in pageIndex + 1 until pages.size) {
                val page = pages[i]
                yield(current.copy(cid = page.cid, title = page.title))
            }
        }
        yieldAll(following)
    }.autoplayCandidates()
}
