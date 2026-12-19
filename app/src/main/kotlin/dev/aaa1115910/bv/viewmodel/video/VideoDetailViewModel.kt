package dev.aaa1115910.bv.viewmodel.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.aaa1115910.biliapi.entity.ApiType
import dev.aaa1115910.biliapi.http.BiliPlusHttpApi
import dev.aaa1115910.biliapi.repositories.CoinRepository
import dev.aaa1115910.biliapi.repositories.FavoriteRepository
import dev.aaa1115910.biliapi.repositories.LikeRepository
import dev.aaa1115910.biliapi.repositories.OneClickTripleActionRepository
import dev.aaa1115910.biliapi.repositories.UserRepository
import dev.aaa1115910.bv.entity.VideoListItem
import dev.aaa1115910.bv.entity.proxy.ProxyArea
import dev.aaa1115910.bv.repository.PlaylistMode
import dev.aaa1115910.bv.repository.VideoInfoRepository
import dev.aaa1115910.bv.ui.effect.VideoDetailUiEffect
import dev.aaa1115910.bv.util.Prefs
import dev.aaa1115910.bv.util.fDebug
import dev.aaa1115910.bv.util.fInfo
import dev.aaa1115910.bv.util.fWarn
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.android.annotation.KoinViewModel

@KoinViewModel
class VideoDetailViewModel(
    private val videoInfoRepository: VideoInfoRepository,
    private val userRepository: UserRepository,
    private val favoriteRepository: FavoriteRepository,
    private val likeRepository: LikeRepository,
    private val coinRepository: CoinRepository,
    private val oneClickTripleActionRepository: OneClickTripleActionRepository
) : ViewModel() {
    private val logger = KotlinLogging.logger { }

    private val _uiState = MutableStateFlow(VideoDetailUiState())
    val uiState = _uiState.asStateFlow()

    private val _uiEffect = Channel<VideoDetailUiEffect>(Channel.BUFFERED)
    val uiEvent = _uiEffect.receiveAsFlow()

    private var mProxyArea: ProxyArea = ProxyArea.MainLand

    private lateinit var navigation: VideoDetailNavigation
    private var fromUpSpace = false

    fun init(
        aid: Long,
        fromSeason: Boolean = false,
        fromController: Boolean = false,
        proxyArea: ProxyArea = ProxyArea.MainLand,
        fromUpSpace: Boolean = false
    ) {
        if (::navigation.isInitialized) return
        this.fromUpSpace = fromUpSpace
        mProxyArea = proxyArea
        val showVideoInfo = Prefs.showVideoInfo

        _uiState.update {
            it.copy(
                showVideoInfo = showVideoInfo,
                fromSeason = fromSeason,
                fromController = fromController
            )
        }

        navigation = VideoDetailNavigation(_uiState.value.shouldDirectlyPlay)
        videoInfoRepository.videoDetailState
            .filter { it?.aid == aid }
            .onEach { newState ->
                if (newState == null) return@onEach

                // 播放器和其他详情页也会刷新同一条视频数据。
                val targetCid = newState.lastPlayedCid.takeIf { it != 0L }
                    ?: newState.pages.firstOrNull()?.cid
                val action = navigation.onDetail(newState.redirectToEp, targetCid != null)
                if (action == VideoDetailNavigation.Action.Ignore) return@onEach
                if (action == VideoDetailNavigation.Action.Season) {
                    logger.fInfo { "Redirect to season info" }

                    _uiEffect.send(
                        VideoDetailUiEffect.LaunchSeasonInfoActivity(
                            seasonId = null,
                            epid = newState.epid,
                            proxyArea = mProxyArea
                        )
                    )
                    return@onEach
                }

                val orderedDetail = newState.withSectionOrder(Prefs.reversedUgcSections)
                _uiState.update {
                    it.copy(
                        videoDetailState = orderedDetail,
                        loadingState = VideoInfoState.Success
                    )
                }

                if (action == VideoDetailNavigation.Action.Play) {
                    if (targetCid != null) {
                        _uiEffect.send(VideoDetailUiEffect.DirectlyPlay(targetCid))
                    } else {
                        _uiState.update {
                            it.copy(loadingState = VideoInfoState.Error, errorTip = "视频不存在")
                        }
                    }
                    return@onEach
                }

                if (Prefs.isLogin) {
                    updateFollowingState()
                    fetchFavoriteData(aid)
                }
            }.launchIn(viewModelScope)

        // 再加载detail
        loadVideoDetail(aid)
    }

    fun reverseSection(sectionIndex: Int) {
        val detail = _uiState.value.videoDetailState ?: return
        val season = detail.ugcSeason ?: return
        val section = season.sections.getOrNull(sectionIndex) ?: return
        val key = "${season.id}:${section.id}"
        val saved = Prefs.reversedUgcSections
        Prefs.reversedUgcSections = if (key in saved) saved - key else saved + key
        // 当前显示的是已经应用过设置的顺序，只反转刚选中的分组。
        _uiState.update { it.copy(videoDetailState = detail.withSectionOrder(setOf(key))) }
    }

    fun updateVideoList(sectionIndex: Int) {
        val videoDetail = _uiState.value.videoDetailState ?: return
        val section = videoDetail.ugcSeason?.sections?.getOrNull(sectionIndex) ?: return
        val items = section.episodes.filter { it.aid > 0 }.map { episode ->
            VideoListItem(
                aid = episode.aid,
                cid = episode.cid,
                title = episode.title,
                cover = episode.cover,
                ugcPages = videoDetail.pages.takeIf { episode.aid == videoDetail.aid && it.isNotEmpty() },
                isChargingExclusive = episode.aid == videoDetail.aid && videoDetail.isUpowerExclusive
            )
        }
        setPlaylist(items, isCollection = true)
    }

    fun updateVideoList(videoListItem: List<VideoListItem>) {
        setPlaylist(videoListItem, isCollection = false)
    }

    private fun setPlaylist(items: List<VideoListItem>, isCollection: Boolean) {
        // 仅在真正发起播放时切换队列，浏览 UP 主主页或详情不影响原来的动态连播。
        if (videoInfoRepository.isTodayUpdatePlayMode && !fromUpSpace) return
        val mode = if (fromUpSpace && isCollection) PlaylistMode.UpSpaceCollection else PlaylistMode.Default
        videoInfoRepository.updateVideoList(items, mode)
    }

    fun setFollow(follow: Boolean) {
        val userMid = _uiState.value.videoDetailState?.author?.mid ?: return

        viewModelScope.launch(Dispatchers.IO) {
            logger.fInfo { "${if (follow) "Add" else "Del"} follow to user $userMid" }

            val result = if (follow) {
                userRepository.followUser(
                    mid = userMid,
                    preferApiType = Prefs.apiType
                )
            } else {
                userRepository.unfollowUser(
                    mid = userMid,
                    preferApiType = Prefs.apiType
                )
            }

            logger.fInfo { "${if (follow) "Add" else "Del"} follow result: $result" }

            updateFollowingState()
        }
    }

    fun updateVideoFavoriteData(folderIds: List<Long>) {
        viewModelScope.launch(Dispatchers.IO) {
            val videoDetail = _uiState.value.videoDetailState ?: return@launch
            val favoriteFolders = _uiState.value.favoriteFolders
            runCatching {
                val avid = videoDetail.aid
                require(favoriteFolders.isNotEmpty()) { "Favorite folders not found" }
                logger.info { "Update video av${avid} to favorite folder $folderIds" }

                favoriteRepository.updateVideoToFavoriteFolder(
                    aid = avid,
                    addMediaIds = folderIds,
                    delMediaIds = favoriteFolders.map { it.id } - folderIds.toSet()
                )
            }.onFailure {
                logger.fInfo { "Update video to favorite folder failed: ${it.stackTraceToString()}" }
                _uiEffect.send(VideoDetailUiEffect.ShowToast(it.message ?: "unknown error"))
            }.onSuccess {
                logger.fInfo { "Update video to favorite folder success" }
                _uiState.update {
                    it.copy(
                        videoDetailState = videoDetail.copy(isFavorite = folderIds.isNotEmpty()),
                        videoFavoriteFolderIds = folderIds.toSet()
                    )
                }
            }
        }
    }

    fun loadVideoDetail(aid: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            if (mProxyArea != ProxyArea.MainLand) {
                val redirectSuccess = tryRedirectToSeason(aid, mProxyArea)
                if (redirectSuccess) return@launch // 如果跳转成功，终止后续加载
            }

            runCatching {
                videoInfoRepository.loadVideoDetail(aid, Prefs.apiType)
            }.onFailure { e ->
                handleLoadFailure(e, aid)
            }
        }
    }

    fun addVideoToDefaultFavoriteFolder() {
        val videoFavoriteFolderIds = _uiState.value.videoFavoriteFolderIds
        val defaultFavoriteFolderId = getDefaultFavoriteFolderId()

        updateVideoFavoriteData(
            (videoFavoriteFolderIds + listOfNotNull(defaultFavoriteFolderId)).toList()
        )
    }

    fun updateVideoLiked(like: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentDetail = _uiState.value.videoDetailState ?: run {
                logger.warn { "updateVideoLiked failed: videoDetail is null" }
                return@launch
            }

            logger.info { "Check video ${currentDetail.aid} is liked: $like" }
            runCatching {
                likeRepository.updateVideoLiked(
                    like = like,
                    aid = currentDetail.aid,
                    bvid = currentDetail.bvid
                )
            }.onSuccess {
                logger.fInfo { "Update video liked status success" }
                _uiState.update { currentState ->
                    currentState.copy(videoDetailState = currentDetail.copy(isLiked = like))
                }
            }.onFailure { throwable ->
                logger.fInfo { "Update video liked status failed: ${throwable.message}" }
                _uiEffect.send(VideoDetailUiEffect.ShowToast("点赞失败:${throwable.message ?: "unknown error"}"))
            }
        }
    }

    fun sendVideoCoin() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentDetail = _uiState.value.videoDetailState ?: run {
                logger.warn { "sendVideoCoin failed: videoDetail is null" }
                return@launch
            }

            runCatching {
                coinRepository.sendVideoCoin(
                    aid = currentDetail.aid,
                    bvid = currentDetail.bvid
                )
            }.onSuccess {
                logger.fInfo { "Send video coin success" }
                _uiState.update { currentState ->
                    currentState.copy(videoDetailState = currentDetail.copy(isCoined = true))
                }
            }.onFailure { throwable ->
                logger.fInfo { "Send video coin failed: ${throwable.message}" }
                _uiEffect.send(VideoDetailUiEffect.ShowToast("投币失败:${throwable.message ?: "unknown error"}"))
            }
        }
    }

    fun sendVideoOneClickTripleAction() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentDetail = _uiState.value.videoDetailState ?: run {
                logger.warn { "sendVideoOneClickTripleAction failed: videoDetail is null" }
                return@launch
            }

            runCatching {
                oneClickTripleActionRepository.sendVideoOneClickTripleAction(
                    aid = currentDetail.aid,
                    bvid = currentDetail.bvid
                )
            }.onSuccess { data ->
                logger.fInfo { "Send video one click triple action success" }
                if (data != null) {
                    _uiState.update { currentState ->
                        val defaultFolderId = getDefaultFavoriteFolderId()

                        currentState.copy(
                            videoDetailState = currentDetail.copy(
                                isLiked = data.like,
                                isCoined = data.coin,
                                isFavorite = data.fav
                            ),
                            videoFavoriteFolderIds = defaultFolderId?.let {
                                currentState.videoFavoriteFolderIds + it
                            } ?: currentState.videoFavoriteFolderIds
                        )
                    }
                    _uiEffect.send(VideoDetailUiEffect.ShowToast("一键三连"))
                }
            }.onFailure { throwable ->
                logger.fInfo { "Send video one click triple action failed: ${throwable.message}" }
                _uiEffect.send(VideoDetailUiEffect.ShowToast("一键三连失败:${throwable.message ?: "unknown error"}"))
            }
        }
    }

    private suspend fun handleLoadFailure(e: Throwable, aid: Long) {
        val errorMessage = e.localizedMessage ?: "未知错误"
        logger.fInfo { "Get video info failed: ${e.stackTraceToString()}" }

        val isVideoNotFound = when (Prefs.apiType) {
            ApiType.Web -> errorMessage == "啥都木有"
            ApiType.App -> errorMessage == "访问权限不足"
            else -> false
        }

        if (!isVideoNotFound || !Prefs.enableProxy) {
            _uiState.update {
                it.copy(
                    errorTip = errorMessage,
                    loadingState = VideoInfoState.Error
                )
            }
            return
        }

        logger.fInfo { "Trying get video info through proxy server" }
        val fallbackSuccess = tryRedirectToSeason(aid, ProxyArea.HongKong)

        if (!fallbackSuccess) {
            _uiState.update {
                it.copy(errorTip = "视频不存在", loadingState = VideoInfoState.Error)
            }
        }
    }

    private suspend fun tryRedirectToSeason(aid: Long, area: ProxyArea): Boolean {
        return runCatching {
            val seasonId = BiliPlusHttpApi.getSeasonIdByAvid(aid)
            logger.info { "Get season id from biliplus: $seasonId ($area)" }

            if (seasonId != null) {
                if (navigation.onDetail(redirectToEp = true) == VideoDetailNavigation.Action.Ignore) {
                    return@runCatching true
                }
                logger.fInfo { "Redirect to season $seasonId" }
                _uiEffect.send(
                    VideoDetailUiEffect.LaunchSeasonInfoActivity(
                        seasonId = seasonId,
                        epid = null,
                        proxyArea = area
                    )
                )
                true
            } else {
                false
            }
        }.getOrElse { e ->
            logger.fWarn { "Redirect failed: ${e.stackTraceToString()}" }
            false
        }
    }

    private fun fetchFavoriteData(avid: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                favoriteRepository.getAllFavoriteFolderMetadataList(
                    mid = Prefs.uid,
                    rid = avid,
                    preferApiType = Prefs.apiType
                )
            }.onSuccess { result ->
                _uiState.update { it.copy(favoriteFolders = result) }
                logger.fDebug { "Update favoriteFolders size: ${result.size}" }
                val videoInFavoriteFolderIdsResult = result
                    .filter { it.videoInThisFav }.map { it.id }
                _uiState.update { it.copy(videoFavoriteFolderIds = videoInFavoriteFolderIdsResult.toSet()) }
            }
        }
    }

    private fun getDefaultFavoriteFolderId(): Long? {
        val defaultFavoriteFolder =
            _uiState.value.favoriteFolders.firstOrNull { it.title == "默认收藏夹" }
        return defaultFavoriteFolder?.id
    }

    private fun updateFollowingState() {
        viewModelScope.launch(Dispatchers.IO) {
            val userMid = _uiState.value.videoDetailState?.author?.mid ?: -1
            logger.fInfo { "Checking is following user $userMid" }
            val isFollowing = userRepository.checkIsFollowing(
                mid = userMid,
                preferApiType = Prefs.apiType
            )
            logger.fInfo { "Following user result: $isFollowing" }
            _uiState.update { it.copy(isFollowingUp = isFollowing ?: false) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        videoInfoRepository.reset()
    }
}

enum class VideoInfoState {
    Loading,
    Success,
    Error
}
