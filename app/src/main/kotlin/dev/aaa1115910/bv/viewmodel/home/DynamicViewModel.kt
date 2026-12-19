package dev.aaa1115910.bv.viewmodel.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import dev.aaa1115910.biliapi.entity.user.DynamicVideo
import dev.aaa1115910.biliapi.entity.user.isChargingBadge
import dev.aaa1115910.biliapi.entity.PlaybackAccess
import dev.aaa1115910.biliapi.repositories.AuthRepository
import dev.aaa1115910.biliapi.repositories.VideoPlayRepository
import dev.aaa1115910.biliapi.repositories.VideoDetailRepository
import dev.aaa1115910.bv.entity.VideoListItem
import kotlinx.coroutines.CancellationException
import dev.aaa1115910.biliapi.http.entity.AuthFailureException
import dev.aaa1115910.biliapi.repositories.UserRepository
import dev.aaa1115910.bv.BVApp
import dev.aaa1115910.bv.BuildConfig
import dev.aaa1115910.bv.R
import dev.aaa1115910.bv.util.Prefs
import dev.aaa1115910.bv.repository.PlaylistMode
import dev.aaa1115910.bv.repository.VideoInfoRepository
import dev.aaa1115910.bv.util.addAllWithMainContext
import dev.aaa1115910.bv.util.fInfo
import dev.aaa1115910.bv.util.fWarn
import dev.aaa1115910.bv.util.toast
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.aaa1115910.bv.repository.UserRepository as BvUserRepository
import org.koin.android.annotation.KoinViewModel

@KoinViewModel
class DynamicViewModel(
    private val bvUserRepository: BvUserRepository,
    private val userRepository: UserRepository,
    private val videoInfoRepository: VideoInfoRepository,
    private val videoPlayRepository: VideoPlayRepository,
    private val videoDetailRepository: VideoDetailRepository,
    private val authRepository: AuthRepository
) : ViewModel() {
    private val logger = KotlinLogging.logger {}
    val dynamicList = mutableStateListOf<DynamicVideo>()

    private var currentPage = 0
    var loading by mutableStateOf(false)
        private set

    var hasMore by mutableStateOf(true)
        private set

    private var historyOffset: String? = null
    private var updateBaseline: String? = null
    val isLogin get() = bvUserRepository.isLogin

    suspend fun loadMore() {
        if (!loading) loadData()
    }

    private suspend fun loadData() {
        if (!hasMore || !bvUserRepository.isLogin) return
        if (loading) return

        loading = true
        val nextPage = currentPage + 1

        try {
            logger.fInfo { "Load dynamic page: $nextPage, offset=$historyOffset" }

            val data = userRepository.getDynamicVideos(
                page = nextPage,
                offset = historyOffset.orEmpty(),
                updateBaseline = updateBaseline.orEmpty(),
                preferApiType = Prefs.apiType
            )

            currentPage = nextPage
            dynamicList.addAllWithMainContext(data.videos)

            historyOffset = data.historyOffset
            updateBaseline = data.updateBaseline
            hasMore = data.hasMore

            logger.fInfo { "Loaded page=$currentPage size=${data.videos.size}" }

        } catch (e: Exception) {
            logger.fWarn { "Load dynamic failed: ${e.stackTraceToString()}" }

            when (e) {
                is AuthFailureException -> {
                    withContext(Dispatchers.Main) {
                        BVApp.context.getString(R.string.exception_auth_failure)
                            .toast(BVApp.context)
                    }
                    if (!BuildConfig.DEBUG) bvUserRepository.logout()
                }

                else -> {
                    withContext(Dispatchers.Main) {
                        "加载动态失败: ${e.localizedMessage}".toast(BVApp.context)
                    }
                }
            }

        } finally {
            loading = false
        }
    }

    fun clearData() {
        dynamicList.clear()
        currentPage = 0
        loading = false
        hasMore = true
        historyOffset = null
    }

    val lastPlayedAid get() = videoInfoRepository.lastPlayedAid

    fun clearLastPlayedAid() {
        videoInfoRepository.lastPlayedAid = null
        videoInfoRepository.finishTodayPlayback()
    }

    /** 只读查询当前点击项；不初始化播放器，不更新播放列表，不缓存权限。 */
    suspend fun checkPlaybackAccess(video: DynamicVideo): PlaybackAccess? =
        checkDynamicPlaybackAccess(video) {
            val account = Triple(authRepository.mid, authRepository.sessionData, authRepository.accessToken)
            val api = Prefs.apiType
            val data = withContext(Dispatchers.IO) {
                val epid = video.epid
                if (epid != null) {
                    videoPlayRepository.getPgcPlayData(
                        aid = video.aid, cid = video.cid.takeIf { it > 0 }, epid = epid,
                        preferApiType = api
                    )
                } else {
                    val cid = video.cid.takeIf { it > 0 }
                        ?: videoDetailRepository.getUgcPages(video.aid, api).firstOrNull()?.cid
                        ?: return@withContext null
                    videoPlayRepository.getPlayData(video.aid, cid, api)
                }
            }
            if (account != Triple(authRepository.mid, authRepository.sessionData, authRepository.accessToken)) {
                PlaybackAccess.Unknown
            } else {
                data?.access ?: PlaybackAccess.Unknown
            }
        }

    fun playTodayVideos(startVideo: DynamicVideo) {
        val todayVideos = dynamicList.filter {
            val time = it.pubTime ?: ""
            time.contains("刚刚") || time.contains("分钟前") || time.contains("小时前") || time.contains("今天")
        }
        val videoListItems = todayVideos.map(VideoListItem::fromDynamicVideo)
        videoInfoRepository.updateVideoList(videoListItems, PlaylistMode.Today)
    }
}

/** null 表示普通视频无需预检；Unknown 与无权必须区分。 */
internal suspend fun checkDynamicPlaybackAccess(
    video: DynamicVideo,
    query: suspend () -> PlaybackAccess
): PlaybackAccess? {
    if (!video.isChargingExclusive && !isChargingBadge(video.badge)) return null
    return try {
        query()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        PlaybackAccess.Unknown
    }
}
