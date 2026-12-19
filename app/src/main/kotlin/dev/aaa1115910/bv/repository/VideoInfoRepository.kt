package dev.aaa1115910.bv.repository

import dev.aaa1115910.biliapi.entity.ApiType
import dev.aaa1115910.biliapi.entity.video.RelatedVideo
import dev.aaa1115910.biliapi.repositories.VideoDetailRepository
import dev.aaa1115910.bv.entity.VideoListItem
import dev.aaa1115910.bv.entity.carddata.VideoCardData
import dev.aaa1115910.bv.util.formatHourMinSec
import dev.aaa1115910.bv.util.toWanString
import dev.aaa1115910.bv.viewmodel.video.VideoDetailState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.koin.core.annotation.Single

enum class PlaylistMode { Default, Today, UpSpaceCollection }

@Single
class VideoInfoRepository(private val videoDetailRepository: VideoDetailRepository) {
    private val _videoList = MutableStateFlow<List<VideoListItem>>(emptyList())
    private val _videoDetailState = MutableStateFlow<VideoDetailState?>(null)

    var lastPlayedAid: Long? = null
    var playlistMode = PlaylistMode.Default
        private set
    var playlistGeneration = 0L
        private set
    val isTodayUpdatePlayMode get() = playlistMode == PlaylistMode.Today

    val videoList = _videoList.asStateFlow()
    val videoDetailState = _videoDetailState.asStateFlow()

    suspend fun updateUgcPages(aid: Long, preferApiType: ApiType = ApiType.Web) {
        if (_videoList.value.none { it.aid == aid && it.ugcPages == null }) return
        // Fetch outside StateFlow.update: its lambda can run more than once on contention.
        // Only the playing video's pages are needed; do not scan the entire dynamic feed.
        val pages = videoDetailRepository.getUgcPages(aid, preferApiType)
        currentCoroutineContext().ensureActive()
        _videoList.update { list ->
            list.map { if (it.aid == aid) it.copy(ugcPages = pages) else it }
        }
    }

    suspend fun loadVideoDetail(aid: Long, preferApiType: ApiType) {
        val videoDetail = videoDetailRepository.getVideoDetail(
            aid = aid,
            preferApiType = preferApiType
        )

        val videoDetailState = VideoDetailState(
            aid = videoDetail.aid,
            bvid = videoDetail.bvid,
            epid = videoDetail.epid,
            title = videoDetail.title,
            lastPlayedCid = videoDetail.history.lastPlayedCid,
            lastPlayedTime = videoDetail.history.progress,
            isLiked = videoDetail.userActions.like,
            isCoined = videoDetail.userActions.coin,
            isFavorite = videoDetail.userActions.favorite,
            cid = videoDetail.cid,
            cover = videoDetail.cover,
            publishDate = videoDetail.publishDate,
            stat = videoDetail.stat,
            author = videoDetail.author,
            tags = videoDetail.tags,
            isUpowerExclusive = videoDetail.isUpowerExclusive,
            redirectToEp = videoDetail.redirectToEp,
            argueTip = videoDetail.argueTip,
            description = videoDetail.description,
            pages = videoDetail.pages,
            relatedVideos = mapToVideoCardData(videoDetail.relatedVideos),
            ugcSeason = videoDetail.ugcSeason,
        )

        currentCoroutineContext().ensureActive()
        _videoDetailState.update { videoDetailState }
    }

    fun updateVideoList(videoListItem: List<VideoListItem>, mode: PlaylistMode = PlaylistMode.Default) {
        playlistGeneration++
        playlistMode = mode
        _videoList.update { videoListItem }
    }

    fun releaseUpSpaceCollection(generation: Long) {
        // 旧播放器可能晚于新队列的创建才退出。补充分 P 不改变队列归属。
        if (generation == playlistGeneration && playlistMode == PlaylistMode.UpSpaceCollection) {
            updateVideoList(emptyList())
        }
    }

    fun finishTodayPlayback() {
        if (isTodayUpdatePlayMode) playlistMode = PlaylistMode.Default
    }

    fun updateHistory(progress: Int, lastPlayedCid: Long, aid: Long? = null) {
        _videoDetailState.update {
            if (aid != null && it?.aid != aid) it
            else it?.copy(lastPlayedCid = lastPlayedCid, lastPlayedTime = progress)
        }
    }

    fun reset() {
        if (isTodayUpdatePlayMode) return
        _videoDetailState.update { null }
        // 直接播放时详情页会立即销毁，UP 主合集由播放器在退出时释放。
        if (playlistMode == PlaylistMode.UpSpaceCollection) return
        _videoList.update { emptyList() }
        lastPlayedAid = null
    }

    private fun mapToVideoCardData(relatedVideos:List<RelatedVideo>): List<VideoCardData> {
        val relateVideoCardDataList = relatedVideos.map {
            VideoCardData(
                avid = it.aid,
                cid = it.cid,
                title = it.title,
                cover = it.cover,
                upName = it.author?.name ?: "",
                upMid = it.author?.mid,
                timeString = (it.duration * 1000L).formatHourMinSec(),
                playString = it.view.toWanString(),
                danmakuString = it.danmaku.toWanString(),
                jumpToSeason = it.jumpToSeason,
                epId = it.epid,
            )
        }

        return relateVideoCardDataList
    }
}
