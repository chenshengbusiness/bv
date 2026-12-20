package dev.aaa1115910.bv.viewmodel.player

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import dev.aaa1115910.biliapi.entity.DashVideo
import dev.aaa1115910.biliapi.entity.PlaybackAccess
import dev.aaa1115910.bv.player.NextPlaybackGate
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kuaishou.akdanmaku.DanmakuConfig
import com.kuaishou.akdanmaku.data.DanmakuItemData
import com.kuaishou.akdanmaku.ecs.component.filter.TypeFilter
import com.kuaishou.akdanmaku.render.SimpleRenderer
import com.kuaishou.akdanmaku.ui.DanmakuPlayer
import dev.aaa1115910.biliapi.entity.ApiType
import dev.aaa1115910.biliapi.entity.PlayData
import dev.aaa1115910.biliapi.entity.video.HeartbeatVideoType
import dev.aaa1115910.biliapi.entity.video.VideoPage
import dev.aaa1115910.biliapi.http.BiliHttpApi
import dev.aaa1115910.biliapi.repositories.VideoPlayRepository
import dev.aaa1115910.bilisubtitle.SubtitleParser
import dev.aaa1115910.bv.BVApp
import dev.aaa1115910.bv.R
import dev.aaa1115910.bv.component.controllers.DanmakuType
import dev.aaa1115910.bv.entity.Audio
import dev.aaa1115910.bv.entity.PlayerType
import dev.aaa1115910.bv.entity.Resolution
import dev.aaa1115910.bv.entity.VideoAspectRatio
import dev.aaa1115910.bv.entity.VideoCodec
import dev.aaa1115910.bv.entity.VideoListItem
import dev.aaa1115910.bv.entity.proxy.ProxyArea
import dev.aaa1115910.bv.player.AbstractVideoPlayer
import dev.aaa1115910.bv.player.VideoPlayerListener
import dev.aaa1115910.bv.player.VideoPlayerOptions
import dev.aaa1115910.bv.player.impl.exo.ExoPlayerFactory
import dev.aaa1115910.bv.repository.PlaylistMode
import dev.aaa1115910.bv.repository.VideoInfoRepository
import dev.aaa1115910.bv.screen.settings.content.ActionAfterPlayItems
import dev.aaa1115910.bv.ui.effect.PlayerUiEffect
import dev.aaa1115910.bv.ui.state.DanmakuState
import dev.aaa1115910.bv.ui.state.MediaProfileState
import dev.aaa1115910.bv.ui.state.PlayerState
import dev.aaa1115910.bv.ui.state.PlayerUiState
import dev.aaa1115910.bv.ui.state.SeekerState
import dev.aaa1115910.bv.ui.state.SubtitleState
import dev.aaa1115910.bv.ui.state.acceptsResourcesFrom
import dev.aaa1115910.bv.ui.state.canChangeMediaProfile
import dev.aaa1115910.bv.util.Prefs
import dev.aaa1115910.bv.util.tailPreview
import dev.aaa1115910.bv.util.PlaybackDiagnostics
import dev.aaa1115910.bv.util.fException
import dev.aaa1115910.bv.util.fInfo
import dev.aaa1115910.bv.util.fWarn
import dev.aaa1115910.bv.util.formatHourMinSec
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.android.annotation.KoinViewModel
import java.net.URI
import java.util.Calendar
import kotlin.coroutines.cancellation.CancellationException

@KoinViewModel

class VideoPlayerV3ViewModel(
    private val videoInfoRepository: VideoInfoRepository,
    private val videoPlayRepository: VideoPlayRepository
) : ViewModel() {
    private val logger = KotlinLogging.logger { }

    var videoPlayer: AbstractVideoPlayer? by mutableStateOf(null)
        private set
    var danmakuPlayer: DanmakuPlayer? by mutableStateOf(null)
        private set
    var isLooping by mutableStateOf(false)
        private set

    private var playData: PlayData? = null
    private val initialPlaylistGeneration = videoInfoRepository.playlistGeneration

    private val detachedWorkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var danmakuConfig = DanmakuConfig()
    private val danmakuTypeFilter = TypeFilter()

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState = _uiState.asStateFlow()
    private val _seekerState = MutableStateFlow(SeekerState())
    val seekerState = _seekerState.asStateFlow()

    private val _uiEffect = MutableSharedFlow<PlayerUiEffect>()
    val uiEffect = _uiEffect.asSharedFlow()

    private var seekerUpdateJob: Job? = null
    private var clockUpdateJob: Job? = null

    private var lastGcTimeMs = 0L
    private var heartbeatJob: Job? = null
    private var loadVideoJob: Job? = null

    private var backToStartCountdownJob: Job? = null
    private var playNextCountdownJob: Job? = null
    private var previewTipCountdownJob: Job? = null
    private var subtitleJob: Job? = null
    private var detailJob: Job? = null
    private val nextGate = NextPlaybackGate()
    private var nextTicket = 0L
    private var preparedNext: PreparedNext? = null
    private var transitionDone: CompletableDeferred<Unit>? = null
    private var candidateJob: Deferred<VerifiedNext?>? = null
    private var previewJob: Job? = null
    private var tailSampleJob: Job? = null
    private var lastTailSecond = -1L
    private var lastPreviewCheckMs = 0L
    private var candidateKey: CandidateKey? = null
    private var candidateCreatedAt = 0L
    // False while a source is only being prepared: its progress is not watch history.
    private var hasStartedCurrentSource = false
    private var startupJob: Job? = null
    private var hostPaused = false
    private var pendingCountdownMs: Long? = null

    private val videoPlayerListener = object : VideoPlayerListener {
        override fun onError(error: Exception) {
            startupJob?.cancel()
            logger.info { "onError: $error" }
            PlaybackDiagnostics.recordError(error.stackTraceToString())
            if (_uiState.value.preparingNext) {
                failNextPreparation(error.message ?: "下一条准备失败")
                return
            }
            if (candidateJob != null) cancelPlayNext()
            _uiState.update {
                it.copy(
                    playerState = PlayerState.Error(
                        error.message ?: "Unknown error"
                    )
                )
            }
        }

        override fun onReady() {
            startupJob?.cancel()
            logger.info { "onReady" }
            PlaybackDiagnostics.recordEvent("ready", playerSnapshot())
            if (_uiState.value.preparingNext) {
                nextGate.markReady(nextTicket, preparedNext != null && videoPlayer?.isReady == true)
                tryStartPreparedNext()
                return
            }
            _uiState.update { it.copy(playerState = PlayerState.Ready, isBuffering = false) }

            updatePlaySpeed(forceUpdate = true)
            startSeekerUpdater()

            updateNextVideoPreview()
        }

        override fun onPlay() {
            logger.info { "onPlay" }
            PlaybackDiagnostics.recordEvent("play", playerSnapshot())
            if (_uiState.value.preparingNext || hostPaused) {
                videoPlayer?.pause()
                return
            }
            hasStartedCurrentSource = true
            danmakuPlayer?.start()
            _uiState.update { it.copy(playerState = PlayerState.Playing, isBuffering = false) }

            if (_uiState.value.lastPlayed > 0) {
                seekToLastPlayed()
                _uiState.update { it.copy(lastPlayed = 0) }
            }
        }

        override fun onPause() {
            logger.info { "onPause" }
            PlaybackDiagnostics.recordEvent("pause")
            danmakuPlayer?.pause()
            if (!_uiState.value.preparingNext && _uiState.value.playerState != PlayerState.Ended) {
                _uiState.update { it.copy(playerState = PlayerState.Paused) }
            }
        }

        override fun onBuffering() {
            logger.info { "onBuffering" }
            PlaybackDiagnostics.recordEvent("buffering")
            if (_uiState.value.preparingNext) nextGate.markReady(nextTicket, false)
            danmakuPlayer?.pause()
            _uiState.update { it.copy(isBuffering = true) }
        }

        override fun onEnd() {
            logger.info { "onEnd" }
            PlaybackDiagnostics.recordEvent("end")
            if (_uiState.value.preparingNext) return
            danmakuPlayer?.pause()
            stopSeekerUpdater()

            _uiState.update { it.copy(playerState = PlayerState.Ended) }
            viewModelScope.launch {
                _uiEffect.emit(PlayerUiEffect.PlayEnded)
            }
        }

        override fun onSeekBack(seekBackIncrementMs: Long) {
        }

        override fun onSeekForward(seekForwardIncrementMs: Long) {
        }
    }

    fun init(
        aid: Long,
        cid: Long,
        epid: Int?,
        title: String,
        lastPlayed: Int,
        fromSeason: Boolean,
        subType: Int,
        seasonId: Int,
        proxyArea: ProxyArea = ProxyArea.MainLand,
        authorMid: Long = 0,
        authorName: String
    ) {
        videoInfoRepository.lastPlayedAid = aid
        _uiState.update {
            it.copy(
                aid = aid,
                cid = cid,
                epid = epid.takeIf { epid -> epid != 0 },
                seasonId = seasonId,
                title = title,
                lastPlayed = lastPlayed,
                fromSeason = fromSeason,
                subType = subType,
                proxyArea = proxyArea,
                authorMid = authorMid,
                authorName = authorName,
                mediaProfileState = MediaProfileState(
                    qualityId = Prefs.defaultQuality.code,
                    videoCodec = Prefs.defaultVideoCodec,
                    audio = Prefs.defaultAudio
                ),
                playSpeed = Prefs.defaultPlaySpeed.speed,
                danmakuState = DanmakuState(
                    scale = Prefs.defaultDanmakuScale,
                    opacity = Prefs.defaultDanmakuOpacity,
                    area = Prefs.defaultDanmakuArea,
                    speedFactor = Prefs.defaultDanmakuSpeedFactor,
                    maskEnabled = Prefs.defaultDanmakuMask,
                    enabledTypes = Prefs.defaultDanmakuTypes,
                ),
                subtitleState = SubtitleState(
                    fontSize = Prefs.defaultSubtitleFontSize,
                    opacity = Prefs.defaultSubtitleBackgroundOpacity,
                    bottomPadding = Prefs.defaultSubtitleBottomPadding
                )
            )
        }

        startClockUpdater()

        videoInfoRepository.videoList
            .onEach { newList ->
                // 过滤DetailViewModel销毁时repo重置
                if (newList.isEmpty()) return@onEach

                _uiState.update { currentState ->
                    currentState.copy(availableVideoList = newList)
                }
                logger.fInfo { "Sync video list from repo, size: ${newList.size}" }
            }
            .launchIn(viewModelScope)

        videoInfoRepository.videoDetailState
            .filter { it?.aid == _uiState.value.aid }
            .onEach { newDetail ->
                // 过滤DetailViewModel销毁时repo重置
                if (newDetail == null) return@onEach

                _uiState.update { currentState ->
                    currentState.copy(relatedVideos = newDetail.relatedVideos)
                }
                logger.fInfo { "Sync related videos from repo" }
            }
            .launchIn(viewModelScope)
    }

    fun initVideoPlayer(context: Context) {
        if (Prefs.enableSmartGcBeforePlay) {
            val runtime = java.lang.Runtime.getRuntime()
            val totalMemory = runtime.totalMemory()
            val freeMemory = runtime.freeMemory()
            val maxMemory = runtime.maxMemory()
            
            val usage = (totalMemory - freeMemory).toDouble() / maxMemory
            val freeMB = freeMemory / 1024 / 1024
            val shouldGc = usage > 0.7 || (freeMB < 200 && usage > 0.6)
            val now = System.currentTimeMillis()
            
            if (shouldGc && (now - lastGcTimeMs > 30_000)) {
                logger.info { "SmartGC triggered: usage=${"%.2f".format(usage)}, freeMB=$freeMB" }
                System.gc()
                lastGcTimeMs = now
            }
        }

        logger.info { "Init video player: ${Prefs.playerType.name}" }

        val options = VideoPlayerOptions(
            userAgent = when (Prefs.apiType) {
                ApiType.Web -> context.getString(R.string.video_player_user_agent_http)
                ApiType.App -> context.getString(R.string.video_player_user_agent_client)
            },
            referer = when (Prefs.apiType) {
                ApiType.Web -> context.getString(R.string.video_player_referer)
                ApiType.App -> null
            },
            enableFfmpegAudioRenderer = Prefs.enableFfmpegAudioRenderer,
            enableSoftwareVideoDecoder = Prefs.enableSoftwareVideoDecoder,
            enableDynamicLoadControl = Prefs.enableDynamicLoadControl,
            enableTunneling = Prefs.enableTunneling,
            enableMediaCodecHighPriority = Prefs.enableMediaCodecHighPriority
        )

        val newVideoPlayer = when (Prefs.playerType) {
            PlayerType.Media3 -> ExoPlayerFactory().create(context.applicationContext, options)
        }

        newVideoPlayer.setPlayerEventListener(videoPlayerListener)
        videoPlayer = newVideoPlayer
    }

    fun onHostPaused() {
        if (hostPaused || videoPlayer == null) return
        hostPaused = true
        startupJob?.cancel()
        // 离开倒计时只记录剩余时间，不保留下一条的媒体源和账号授权结果。
        val remaining = nextGate.remainingDelayMs(SystemClock.elapsedRealtime())
        cancelPlayNext()
        pendingCountdownMs = remaining
        videoPlayer?.pause()
        danmakuPlayer?.pause()
        stopSeekerUpdater()
        clockUpdateJob?.cancel()
    }

    fun onHostResumed() {
        if (!hostPaused || videoPlayer == null) return
        hostPaused = false
        startClockUpdater()
        val remaining = pendingCountdownMs
        pendingCountdownMs = null
        if (remaining != null) startNextEpisodeCountdown(remaining)
        else startSeekerUpdater()
    }

    private fun cancelSourceJobs() {
        tailSampleJob?.cancel()
        tailSampleJob = null
        lastTailSecond = -1L
        startupJob?.cancel()
        startupJob = null
        loadVideoJob?.cancel()
        loadVideoJob = null
        detailJob?.cancel()
        detailJob = null
        subtitleJob?.cancel()
        subtitleJob = null
        backToStartCountdownJob?.cancel()
        previewTipCountdownJob?.cancel()
        stopSeekerUpdater()
        playData = null
        _seekerState.value = SeekerState()
    }

    fun detachPlayer() {
        val player = videoPlayer ?: return
        PlaybackDiagnostics.recordEvent("detach_player", playerSnapshot())
        syncProgress(scope = detachedWorkScope, isDetaching = true)
        player.setPlayerEventListener(null)
        cancelPlayNext()
        cancelSourceJobs()
        clockUpdateJob?.cancel()
        hasStartedCurrentSource = false
        player.release()
        videoPlayer = null
        releaseDanmakuPlayer()
        videoInfoRepository.releaseUpSpaceCollection(initialPlaylistGeneration)
        _uiState.value = PlayerUiState()
        PlaybackDiagnostics.finishCurrent("detach_player")
    }

    fun initDanmakuPlayer() {
        danmakuPlayer = DanmakuPlayer(SimpleRenderer())
        initDanmakuConfig()
    }

    private fun releaseDanmakuPlayer() {
        PlaybackDiagnostics.recordEvent("release_danmaku")
        danmakuPlayer?.release()
        danmakuPlayer = null
    }

    override fun onCleared() {
        super.onCleared()
        detachPlayer()
    }

    fun loadSubtitle(id: Long) {
        subtitleJob?.cancel()
        val sourceState = _uiState.value
        subtitleJob = viewModelScope.launch(Dispatchers.IO) {
            if (id == -1L) {
                _uiState.update {
                    if (!it.acceptsResourcesFrom(sourceState)) it else it.copy(
                        subtitleId = -1,
                        subtitleData = emptyList()
                    )
                }
                return@launch
            }
            var subtitleName = ""
            runCatching {
                val subtitle =
                    sourceState.subtitleList.find { it.id == id } ?: return@runCatching
                subtitleName = subtitle.langDoc
                logger.info { "Subtitle url: ${subtitle.url}" }
                val client = HttpClient(OkHttp)
                val responseText = try {
                    client.get(subtitle.url).bodyAsText()
                } finally {
                    client.close()
                }
                val subtitleData = SubtitleParser.fromBccString(responseText)
                currentCoroutineContext().ensureActive()
                _uiState.update {
                    if (!it.acceptsResourcesFrom(sourceState)) it
                    else it.copy(subtitleId = id, subtitleData = subtitleData)
                }
            }.onFailure {
                if (it is CancellationException) throw it
                logger.fInfo { "Load subtitle failed: ${it.stackTraceToString()}" }
            }.onSuccess {
                logger.fInfo { "Load subtitle $subtitleName success" }
            }
        }
    }

    fun updatePlaySpeed(
        speed: Float? = null,
        forceUpdate: Boolean = false
    ) {
        val currentSpeed = _uiState.value.playSpeed
        val targetSpeed = speed ?: currentSpeed

        if (!forceUpdate && currentSpeed == targetSpeed) return

        _uiState.update { it.copy(playSpeed = targetSpeed) }
        videoPlayer?.speed = targetSpeed
        danmakuPlayer?.updatePlaySpeed(targetSpeed)
    }

    fun updateVideoAspectRatio(aspectRatio: VideoAspectRatio) {
        _uiState.update {
            it.copy(aspectRatio = aspectRatio)
        }
    }

    fun updateMediaProfile(action: MediaProfileSettingAction) {
        if (!_uiState.value.canChangeMediaProfile(hasStartedCurrentSource)) return
        val old = _uiState.value.mediaProfileState
        val new = when (action) {
            is MediaProfileSettingAction.SetQuality -> old.copy(qualityId = action.value)
            is MediaProfileSettingAction.SetVideoCodec -> old.copy(videoCodec = action.value)
            is MediaProfileSettingAction.SetAudio -> old.copy(audio = action.value)
        }

        if (old == new) return

        _uiState.update { it.copy(mediaProfileState = new) }
        PlaybackDiagnostics.recordEvent(
            name = "profile_change",
            detail = "q=${new.qualityId},vc=${new.videoCodec.name},a=${new.audio.name}"
        )

        videoPlayer?.let { player ->
            player.pause()
            val currentPosition = player.currentPosition

            // 解析新配置下的 URL
            val mediaUrls = resolveMediaUrls(new.qualityId, new.videoCodec, new.audio)

            if (mediaUrls != null) {
                // Reset the first-frame mask for this source without changing the watch identity.
                _uiState.update { it.copy(mediaGeneration = it.mediaGeneration + 1) }
                player.playUrl(mediaUrls.videoUrl, mediaUrls.audioUrl)
                player.prepare()
                if (currentPosition > 0) {
                    player.seekTo(currentPosition)
                }
                resumePlayback()
            }
        }
    }

    fun updateDanmakuState(action: DanmakuSettingAction) {
        val old = _uiState.value.danmakuState
        val new = when (action) {
            is DanmakuSettingAction.SetScale -> old.copy(scale = action.value)
            is DanmakuSettingAction.SetOpacity -> old.copy(opacity = action.value)
            is DanmakuSettingAction.SetArea -> old.copy(area = action.value)
            is DanmakuSettingAction.SetSpeedFactor -> old.copy(speedFactor = action.value)
            is DanmakuSettingAction.SetMaskEnabled -> old.copy(maskEnabled = action.enabled)
            is DanmakuSettingAction.SetEnabledTypes -> old.copy(enabledTypes = action.types)
        }

        if (old == new) return

        // 首先更新UI
        _uiState.update { it.copy(danmakuState = new) }

        // ===== 副作用处理 =====
        if (new.enabledTypes != old.enabledTypes) {
            updateDanmakuConfigTypeFilter(new.enabledTypes)
            Prefs.defaultDanmakuTypes = new.enabledTypes
        }
        if (new.scale != old.scale) {
            updateDanmakuScale(new.scale)
            Prefs.defaultDanmakuScale = new.scale
        }
        if (new.speedFactor != old.speedFactor) {
            updateDanmakuSpeedFactor(new.speedFactor)
            Prefs.defaultDanmakuSpeedFactor = new.speedFactor
        }
        if (new.area != old.area) {
            updateDanmakuArea(new.area)
            Prefs.defaultDanmakuArea = new.area
        }
        if (new.opacity != old.opacity) {
            Prefs.defaultDanmakuOpacity = new.opacity
        }
        if (new.maskEnabled != old.maskEnabled) {
            Prefs.defaultDanmakuMask = new.maskEnabled
        }
    }

    fun updateSubtitleState(action: SubtitleSettingAction) {
        val old = _uiState.value.subtitleState
        val new = when (action) {
            is SubtitleSettingAction.SetFontSize -> old.copy(fontSize = action.value)
            is SubtitleSettingAction.SetOpacity -> old.copy(opacity = action.value)
            is SubtitleSettingAction.SetBottomPadding -> old.copy(bottomPadding = action.value)
        }

        if (old == new) return

        _uiState.update { it.copy(subtitleState = new) }

        // ===== 持久化副作用 =====
        if (new.fontSize != old.fontSize) {
            Prefs.defaultSubtitleFontSize = new.fontSize
        }

        if (new.opacity != old.opacity) {
            Prefs.defaultSubtitleBackgroundOpacity = new.opacity
        }

        if (new.bottomPadding != old.bottomPadding) {
            Prefs.defaultSubtitleBottomPadding = new.bottomPadding
        }
    }

    /**
     * 触发播放结束后的检查逻辑
     */
    fun checkAndPlayNext() {
        if (_uiState.value.preparingNext) return
        if (isLooping) {
            backToStart()
            return
        }
        if (!videoInfoRepository.isTodayUpdatePlayMode) {
            when (Prefs.actionAfterPlay) {
                ActionAfterPlayItems.Pause -> return
                ActionAfterPlayItems.Exit -> {
                    viewModelScope.launch { _uiEffect.emit(PlayerUiEffect.FinishActivity) }
                    return
                }
                else -> Unit
            }
        }
        startNextEpisodeCountdown()
    }

    fun toggleLoop() {
        if (_uiState.value.preparingNext) return
        isLooping = !isLooping
        if (isLooping) cancelPlayNext()
    }

    /** 进度条每 100ms 刷新，预告无须同频重建候选列表和协程。 */
    private fun updateNextVideoPreview() {
        val player = videoPlayer ?: return
        if (hostPaused || isLooping || _uiState.value.preparingNext || !player.isPlaying || player.duration <= 0 ||
            player.duration - player.currentPosition !in 1..10_000
        ) return
        if (!videoInfoRepository.isTodayUpdatePlayMode &&
            Prefs.actionAfterPlay !in listOf(ActionAfterPlayItems.PlayNext, ActionAfterPlayItems.PlayRelated)
        ) return
        val second = (player.duration - player.currentPosition - 1) / 1000
        if (second != lastTailSecond && tailSampleJob?.isActive != true) {
            lastTailSecond = second
            tailSampleJob = viewModelScope.launch { player.sampleTailFrame() }
        }
        val now = SystemClock.elapsedRealtime()
        if (previewJob?.isActive == true || (previewJob != null && now - lastPreviewCheckMs < 1_000)) return
        lastPreviewCheckMs = now
        val previous = candidateJob
        val request = nextCandidateRequest()
        if (previous === request && previewJob != null) return
        val sourceAid = _uiState.value.aid
        val sourceCid = _uiState.value.cid
        previewJob = viewModelScope.launch {
            val next = request.await()
            if (!_uiState.value.preparingNext && _uiState.value.aid == sourceAid &&
                _uiState.value.cid == sourceCid && candidateJob === request
            ) {
                _uiState.update {
                    it.copy(nextVideoTitle = next?.video?.title.orEmpty(), nextVideoCover = next?.video?.cover)
                }
            }
        }
    }

    fun playNextNow() {
        if (_uiState.value.preparingNext) return
        startNextEpisodeCountdown(delayMs = 0)
    }

    fun playPreviousNow() {
        if (_uiState.value.preparingNext) return
        findPreviousPlayTarget()?.let { playNextTarget(it) }
    }

    fun toggleSubtitle() {
        val state = _uiState.value
        if (state.subtitleId != -1L) {
            loadSubtitle(-1L)
            return
        }

        val firstSubtitleId = state.subtitleList
            .firstOrNull { it.id != -1L }
            ?.id
            ?: return
        loadSubtitle(firstSubtitleId)
    }

    fun cancelPlayNext() {
        val wasPreparing = _uiState.value.preparingNext
        pendingCountdownMs = null
        nextGate.cancel()
        playNextCountdownJob?.cancel()
        playNextCountdownJob = null
        transitionDone?.cancel()
        transitionDone = null
        candidateJob?.cancel()
        previewJob?.cancel()
        previewJob = null
        candidateJob = null
        candidateKey = null
        preparedNext = null
        if (wasPreparing) {
            hasStartedCurrentSource = false
            playData = null
            videoPlayer?.reset()
        }
        _uiState.update {
            it.copy(
                availableQuality = if (wasPreparing) emptyMap() else it.availableQuality,
                availableVideoCodec = if (wasPreparing) emptyList() else it.availableVideoCodec,
                availableAudio = if (wasPreparing) emptyList() else it.availableAudio,
                mediaProfileState = if (wasPreparing) MediaProfileState() else it.mediaProfileState,
                preparingNext = false,
                showSkipToNextEp = false,
                playNextCountdown = -1,
                nextVideoTitle = "",
                showNextVideoPreview = false,
                nextVideoCover = null
            )
        }
    }

    fun backToStart() {
        if (candidateJob != null) cancelPlayNext()
        backToStartCountdownJob?.cancel()
        _uiState.update { it.copy(showBackToStart = false) }

        videoPlayer?.seekTo(0)
        danmakuPlayer?.seekTo(0)
        // akdanmaku 会在跳转后立即播放，如果需要缓冲则会导致弹幕不同步
        danmakuPlayer?.pause()
    }

    /**
     * 开始周期性更新播放进度
     */
    fun startSeekerUpdater() {
        // 防止重复启动
        if (hostPaused || seekerUpdateJob?.isActive == true) return

        seekerUpdateJob = viewModelScope.launch(Dispatchers.Main) {
            while (isActive) {
                updateSeekerState()
                delay(100)
            }
        }
    }

    fun seekToTime(time: Long) {
        if (hostPaused || _uiState.value.preparingNext) return
        if (candidateJob != null && (videoPlayer?.duration ?: 0L) - time > 10_000L) {
            cancelPlayNext()
        }
        videoPlayer?.seekTo(time)
        _seekerState.update { it.copy(currentTime = time) }
        danmakuPlayer?.seekTo(time)
        // akdanmaku 会在跳转后立即播放，如果需要缓冲则会导致弹幕不同步
        danmakuPlayer?.pause()
    }

    fun playNewVideo(newVideo: VideoListItem) {
        syncProgress(viewModelScope)
        hasStartedCurrentSource = false
        cancelPlayNext()
        cancelSourceJobs()
        videoPlayer?.reset()
        videoInfoRepository.lastPlayedAid = newVideo.aid

        val state = _uiState.value

        val shouldUpdateVideoDetail = state.aid != newVideo.aid
        val shouldUpdateVideoList = !state.availableVideoList.any { it.aid == newVideo.aid }

        // 切换视频时更新detail
        if (shouldUpdateVideoDetail) {
            detailJob = viewModelScope.launch(Dispatchers.IO) {
                videoInfoRepository.loadVideoDetail(newVideo.aid, Prefs.apiType)
            }
        }

        // 新视频不在当前视频列表时更新列表
        if (shouldUpdateVideoList) {
            videoInfoRepository.updateVideoList(listOf(newVideo))
        }

        // 重置弹幕
        releaseDanmakuPlayer()
        initDanmakuPlayer()

        // 更新UiState
        _uiState.update {
            it.copy(
                aid = newVideo.aid,
                cid = newVideo.cid,
                epid = newVideo.epid,
                seasonId = newVideo.seasonId ?: 0,
                title = newVideo.title,
                lastPlayed = 0,
                fromSeason = newVideo.epid != null && newVideo.epid != 0,
                mediaGeneration = it.mediaGeneration + 1,
                isBuffering = true,
                showBackToStart = false,
                showPreviewTip = false,
                videoShot = null,
                danmakuMask = null,
                subtitleList = emptyList(),
                subtitleData = emptyList(),
                relatedVideos = emptyList(),
            )
        }

        // 加载新播放url
        loadVideoWithResources()
    }

    fun trySendHeartbeat() {
        syncProgress(scope = viewModelScope, updateLocal = false)
    }

    fun loadVideoWithResources() {
        val state = _uiState.value
        val avid = state.aid
        val cid = state.cid
        val epid = state.epid
        PlaybackDiagnostics.startSession(state, "load_video")

        loadVideoJob?.cancel()
        loadVideoJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                var targetCid = cid
                if (targetCid == 0L) {
                    logger.info { "Cid is 0, loading video detail for aid $avid..." }
                    videoInfoRepository.loadVideoDetail(avid, Prefs.apiType)
                    currentCoroutineContext().ensureActive()
                    val detail = videoInfoRepository.videoDetailState.value
                    if (detail != null && detail.aid == avid) {
                        targetCid = detail.cid
                        withContext(Dispatchers.Main) {
                            _uiState.update { it.copy(cid = targetCid) }
                        }
                    } else {
                        throw IllegalStateException("无法获取视频的 CID")
                    }
                }

                resolveUrlsAndPlay(avid, targetCid, epid)

                loadAuxiliaryResources(targetCid)
            } catch (e: CancellationException) {
                throw e // 让结构化并发正常取消，不作为播放错误处理
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                logger.error(e) { "Loading video data error: $e" }
                PlaybackDiagnostics.recordError(e.stackTraceToString())

                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(playerState = PlayerState.Error(e.stackTraceToString()))
                    }
                }
            }
        }
    }

    private suspend fun loadAuxiliaryResources(cid: Long) = coroutineScope {
        launch {
            updateSubtitle()
            if (_uiState.value.subtitleId != -1L) withContext(Dispatchers.Main) { enableFirstSubtitle() }
        }
        launch { loadDanmaku(cid) }
        launch { updateDanmakuMask() }
        launch { updateVideoShot() }
        launch { updateVideoPages() }
    }

    private suspend fun resolveUrlsAndPlay(avid: Long, cid: Long, epid: Int? = 0) {
        try {
            val mediaUrls = fetchMediaUrls(avid, cid, epid ?: 0)

            withContext(Dispatchers.Main) {
                executePlayback(mediaUrls)
                logger.info { "Video source loaded successfully" }
            }
        } catch (e: CancellationException) {
            throw e // 重新抛出，让结构化并发正常传播取消信号
        } catch (e: Exception) {
            logger.error(e) { "Failed to load media: ${e.message}" }
            // 保留原始异常作为 cause，上层 catch 可通过 e.cause 获取根因
            throw IllegalStateException("${e.message}", e)
        }

    }

    private suspend fun fetchMediaUrls(avid: Long, cid: Long, epid: Int): MediaUrls {
        val config = loadPlaybackConfig(
            avid, cid, epid,
            Prefs.apiType,
            _uiState.value.proxyArea
        )

        return resolveMediaUrls(
            config.qn,
            config.codec,
            config.audio
        ) ?: throw IllegalStateException("视频源解析失败")
    }

    private suspend fun loadPlaybackConfig(
        avid: Long,
        cid: Long,
        epid: Int = 0,
        preferApi: ApiType = Prefs.apiType,
        proxyArea: ProxyArea = ProxyArea.MainLand
    ): PlaybackConfig {
        logger.fInfo { "Load play url: [av=$avid, cid=$cid, preferApi=$preferApi, proxyArea=$proxyArea]" }

        val data = fetchPlayData(avid, cid, epid, preferApi, proxyArea)
        currentCoroutineContext().ensureActive()
        return withContext(Dispatchers.Main) { applyPlaybackData(data) }
    }

    private fun applyPlaybackData(data: PlayData): PlaybackConfig {
        val availableStreams = data.dashVideos.filter {
            it.baseUrl.isNotBlank() || it.backUrl.any(String::isNotBlank)
        }
        val selected = selectVideoStream(
            availableStreams, Prefs.defaultQuality.code, Prefs.defaultVideoCodec,
            Prefs.enableSmartHighestQuality
        ) ?: throw IllegalStateException("B站没有返回包含有效地址的视频流")
        playData = data
        val resolutions = availableStreams.associate {
            it.quality to Resolution.fromCode(it.quality).getShortDisplayName(BVApp.context)
        }
        val audios = buildList {
            addAll(data.dashAudios.map { Audio.fromCode(it.codecId) })
            data.dolby?.let { add(Audio.fromCode(it.codecId)) }
            data.flac?.let { add(Audio.fromCode(it.codecId)) }
        }.distinct()
        val codec = streamCodec(selected)
        val audio = calculateTargetAudio(audios, Prefs.defaultAudio)
        _uiState.update {
            it.copy(
                availableQuality = resolutions,
                availableAudio = audios,
                availableVideoCodec = availableStreams.filter { v -> v.quality == selected.quality }
                    .map(::streamCodec).distinct(),
                mediaProfileState = MediaProfileState(selected.quality, codec, audio)
            )
        }
        if (data.access == PlaybackAccess.Preview || data.needPay) startShowPreviewTipCountdown()
        return PlaybackConfig(selected.quality, codec, audio)
    }

    private fun streamCodec(video: DashVideo): VideoCodec =
        video.codecs?.let(VideoCodec::fromCodecString) ?: VideoCodec.fromCodecId(video.codecId)

    private suspend fun fetchPlayData(
        avid: Long, cid: Long, epid: Int, preferApi: ApiType, proxyArea: ProxyArea,
        fromSeason: Boolean = _uiState.value.fromSeason
    ): PlayData {
        return if (fromSeason) {
            videoPlayRepository.getPgcPlayData(
                aid = avid,
                cid = cid,
                epid = epid,
                preferCodec = Prefs.defaultVideoCodec.toBiliApiCodeType(),
                preferApiType = preferApi,
                enableProxy = Prefs.enableProxy,
                proxyArea = proxyArea.toQueryParam()
            )
        } else {
            videoPlayRepository.getPlayData(
                aid = avid,
                cid = cid,
                preferApiType = preferApi
            )
        }
    }

    private fun calculateTargetAudio(availableAudio: List<Audio>, defaultAudio: Audio): Audio {
        if (availableAudio.contains(defaultAudio)) return defaultAudio

        // Fallback 逻辑
        return when {
            defaultAudio == Audio.ADolbyAtoms && availableAudio.contains(Audio.AHiRes) -> Audio.AHiRes
            defaultAudio == Audio.AHiRes && availableAudio.contains(Audio.ADolbyAtoms) -> Audio.ADolbyAtoms
            availableAudio.contains(Audio.A192K) -> Audio.A192K
            availableAudio.contains(Audio.A132K) -> Audio.A132K
            availableAudio.contains(Audio.A64K) -> Audio.A64K
            else -> availableAudio.firstOrNull() ?: Audio.A132K
        }
    }

    private fun resolveMediaUrls(
        qn: Int? = null,
        codec: VideoCodec? = null,
        audio: Audio? = null
    ): MediaUrls? {
        val currentPlayData = playData ?: return null

        val state = _uiState.value

        val targetQn = qn ?: state.mediaProfileState.qualityId
        val targetCodec = codec ?: state.mediaProfileState.videoCodec
        val targetAudio = audio ?: state.mediaProfileState.audio

        logger.fInfo {
            "Video quality：${state.availableQuality[targetQn]}, video encoding：$targetCodec"
        }

        val actualVideoItem = selectVideoStream(
            currentPlayData.dashVideos, targetQn, targetCodec, false
        ) ?: run {
            logger.fWarn { "No available video stream found" }
            return null
        }

        var videoUrl = actualVideoItem.baseUrl
        val videoUrls = mutableListOf<String?>()
        videoUrls.add(actualVideoItem.baseUrl)
        videoUrls.addAll(actualVideoItem.backUrl)

        val audioItem = currentPlayData.dashAudios.find { it.codecId == targetAudio.code }
            ?: currentPlayData.dolby.takeIf { it?.codecId == targetAudio.code }
            ?: currentPlayData.flac.takeIf { it?.codecId == targetAudio.code }
            ?: currentPlayData.dashAudios.minByOrNull { it.codecId }

        var audioUrl: String? = audioItem?.baseUrl
        val audioUrls = mutableListOf<String>()
        audioItem?.baseUrl?.let { audioUrls.add(it) }
        audioUrls.addAll(audioItem?.backUrl ?: emptyList())

        logger.fInfo { "all video hosts: ${videoUrls.map { with(URI(it)) { "$scheme://$authority" } }}" }
        logger.fInfo { "all audio hosts: ${audioUrls.map { with(URI(it)) { "$scheme://$authority" } }}" }

        //replace cdn
        if (Prefs.enableProxy && state.proxyArea != ProxyArea.MainLand) {
            videoUrl = videoUrl.replaceUrlDomainWithAliCdn()
            audioUrl = audioUrl?.replaceUrlDomainWithAliCdn()
        } else {
            // 如果未通过网络代理获得播放地址，才判断是否应该替换为官方 cdn
            videoUrl = selectOfficialCdnUrl(videoUrls.filterNotNull())
            audioUrl = if (audioUrls.isNotEmpty()) selectOfficialCdnUrl(audioUrls) else null
        }

        logger.fInfo { "Audio encoding：${(Audio.fromCode(audioItem?.codecId ?: 0))}" }
        logger.info { "Video url: $videoUrl" }
        logger.info { "Audio url: $audioUrl" }

        _uiState.update {
            it.copy(
                videoHeight = actualVideoItem.height,
                videoWidth = actualVideoItem.width,
                mediaProfileState = it.mediaProfileState.copy(
                    qualityId = actualVideoItem.quality,
                    videoCodec = streamCodec(actualVideoItem)
                ),
                availableVideoCodec = currentPlayData.dashVideos
                    .filter { v -> v.quality == actualVideoItem.quality &&
                        (v.baseUrl.isNotBlank() || v.backUrl.any(String::isNotBlank)) }
                    .map(::streamCodec).distinct()
            )
        }
        PlaybackDiagnostics.recordMediaResolved(_uiState.value, videoUrl, audioUrl)

        // Keep proxy routing intact. Only use alternatives from the selected DASH tracks.
        val proxy = Prefs.enableProxy && state.proxyArea != ProxyArea.MainLand
        return MediaUrls(
            videoUrl, audioUrl,
            if (proxy) videoUrl else alternateStreamUrl(videoUrl, videoUrls.filterNotNull()),
            if (proxy) audioUrl else audioUrl?.let { alternateStreamUrl(it, audioUrls) }
        )
    }

    fun resumePlayback() {
        if (!hostPaused && !_uiState.value.preparingNext) videoPlayer?.start()
    }

    private fun executePlayback(mediaUrls: MediaUrls) {
        val player = videoPlayer ?: run {
            logger.error { "VideoPlayer is not initialized!" }
            return
        }

        logger.info { "Execute playback -> Video: ${mediaUrls.videoUrl}, Audio: ${mediaUrls.audioUrl}" }
        PlaybackDiagnostics.recordEvent("prepare")
        startupJob?.cancel()
        player.playUrl(mediaUrls.videoUrl, mediaUrls.audioUrl)
        player.prepare()
        resumePlayback()
        if (hostPaused || player.isReady) return
        startupJob = viewModelScope.launch {
            val stall = StartupStall()
            while (isActive) {
                delay(1_000)
                if (hostPaused || player !== videoPlayer || _uiState.value.preparingNext ||
                    hasStartedCurrentSource || !player.stalledAtStartup
                ) return@launch
                when (stall.sample(player.bufferedDurationMs)) {
                    StartupStall.Action.Wait -> continue
                    StartupStall.Action.Retry -> {
                        val changed = mediaUrls.retryVideo != mediaUrls.videoUrl ||
                            mediaUrls.retryAudio != mediaUrls.audioUrl
                        PlaybackDiagnostics.recordEvent("startup_retry", "alternate=$changed")
                        player.playUrl(mediaUrls.retryVideo, mediaUrls.retryAudio)
                        player.prepare()
                        resumePlayback()
                    }
                    StartupStall.Action.Timeout -> {
                        PlaybackDiagnostics.recordEvent("startup_timeout", playerSnapshot())
                        player.reset()
                        _uiState.update {
                            it.copy(isBuffering = false, playerState = PlayerState.Error(
                                "播放缓冲超时，已重试一次。请检查网络或降低默认画质后重试。"
                            ))
                        }
                        return@launch
                    }
                }
            }
        }
    }

    fun onFirstFrameRendered(width: Int, height: Int) {
        PlaybackDiagnostics.recordFirstFrame(width, height)
        PlaybackDiagnostics.recordEvent("player_debug", videoPlayer?.debugInfo)
    }

    private fun playerSnapshot(): String? {
        val player = videoPlayer ?: return null
        return "pos=${player.currentPosition},dur=${player.duration},buf=${player.bufferedPercentage}," +
                "size=${player.videoWidth}x${player.videoHeight},playing=${player.isPlaying}"
    }

    // 加载合集内的分P
    private suspend fun updateVideoPages() {
        videoInfoRepository.updateUgcPages(_uiState.value.aid, Prefs.apiType)
    }

    private suspend fun loadDanmaku(cid: Long) {
        val sourceState = _uiState.value
        runCatching {
            val danmakuXmlData = BiliHttpApi.getDanmakuXml(cid = cid, sessData = Prefs.sessData)

            danmakuXmlData.data.map {
                DanmakuItemData(
                    danmakuId = it.dmid,
                    position = (it.time * 1000).toLong(),
                    content = it.text,
                    mode = when (it.type) {
                        4 -> DanmakuItemData.DANMAKU_MODE_CENTER_BOTTOM
                        5 -> DanmakuItemData.DANMAKU_MODE_CENTER_TOP
                        else -> DanmakuItemData.DANMAKU_MODE_ROLLING
                    },
                    textSize = it.size,
                    textColor = Color(it.color).toArgb()
                )
            }
        }.onSuccess { list ->
            withContext(Dispatchers.Main) {
                if (_uiState.value.acceptsResourcesFrom(sourceState)) {
                    danmakuPlayer?.updateData(list)
                }
            }
            logger.fInfo { "Load danmaku success, size: ${list.size}" }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            logger.fWarn { "Load danmaku failed: ${error.stackTraceToString()}" }
        }
    }

    private suspend fun updateSubtitle() {
        val state = _uiState.value

        runCatching {
            val subtitleList = videoPlayRepository.getSubtitle(
                aid = state.aid,
                cid = state.cid,
                preferApiType = Prefs.apiType
            )
            currentCoroutineContext().ensureActive()
            _uiState.update { currentState ->
                if (!currentState.acceptsResourcesFrom(state)) currentState
                else currentState.copy(subtitleList = subtitleList)
            }
            logger.fInfo { "Update subtitle size: ${subtitleList.size}" }
        }.onFailure {
            if (it is CancellationException) throw it
            logger.fWarn { "Update subtitle failed: ${it.stackTraceToString()}" }
        }
    }

    private fun enableFirstSubtitle() {
        runCatching {
            logger.info { "Load first subtitle" }
            logger.info { "availableSubtitle: ${_uiState.value.subtitleList.toList()}" }
            loadSubtitle(
                _uiState.value.subtitleList.let { list ->
                    list.firstOrNull { it.lang == "ai-zh" || it.langDoc.contains("AI") }
                        ?: list.firstOrNull { it.id != -1L }
                }?.id
                    ?: throw IllegalStateException("No available subtitle")
            )
        }.onFailure {
            logger.error { "Load first subtitle failed: ${it.stackTraceToString()}" }
        }
    }

    private fun syncProgress(
        scope: CoroutineScope,
        updateLocal: Boolean = true,
        isDetaching: Boolean = false
    ) {
        val player = videoPlayer ?: return
        val state = _uiState.value
        if (!hasStartedCurrentSource || state.preparingNext) return

        val currentTime = (player.currentPosition.coerceAtLeast(0) / 1000).toInt()
        val totalTime = (player.duration.coerceAtLeast(0) / 1000).toInt()
        val reportTime = if (currentTime >= totalTime) -1 else currentTime

        if (updateLocal) {
            videoInfoRepository.updateHistory(
                progress = reportTime,
                lastPlayedCid = state.cid,
                aid = state.aid
            )
        }

        if (!Prefs.incognitoMode) {
            // 退出后的进度上报不应继续持有整集的缩略图、字幕或弹幕蒙版。
            val history = state.copy(
                videoShot = null, danmakuMask = null, subtitleList = emptyList(),
                subtitleData = emptyList(), relatedVideos = emptyList(), availableVideoList = emptyList()
            )
            heartbeatJob?.cancel()
            heartbeatJob = scope.launch(Dispatchers.IO) {
                try {
                    if (isDetaching) {
                        withTimeout(3000L) { uploadHistory(history, reportTime) }
                    } else {
                        uploadHistory(history, reportTime)
                    }
                } catch (e: Exception) {
                    logger.warn { "Failed to upload history: $e" }
                }
            }
        }
    }

    private suspend fun uploadHistory(uiState: PlayerUiState, time: Int) {
        try {
            with(uiState) {
                val currentApiType = Prefs.apiType

                if (!fromSeason) {
                    logger.info { "Send heartbeat: [avid=$aid, cid=$cid, time=$time]" }
                    videoPlayRepository.sendHeartbeat(
                        aid = aid,
                        cid = cid,
                        time = time,
                        preferApiType = currentApiType
                    )
                } else {
                    logger.info { "Send heartbeat: [avid=$aid, cid=$cid, epid=$epid, sid=$seasonId, time=$time]" }
                    videoPlayRepository.sendHeartbeat(
                        aid = aid,
                        cid = cid,
                        time = time,
                        type = HeartbeatVideoType.Season,
                        subType = subType,
                        epid = epid,
                        seasonId = seasonId,
                        preferApiType = currentApiType
                    )
                }
            }
            logger.info { "Send heartbeat success" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn { "Send heartbeat failed: ${e.stackTraceToString()}" }
        }
    }

    private suspend fun updateDanmakuMask() {
        val state = _uiState.value

        runCatching {
            val mask = videoPlayRepository.getDanmakuMask(
                aid = state.aid,
                cid = state.cid,
                preferApiType = Prefs.apiType
            )

            currentCoroutineContext().ensureActive()
            _uiState.update {
                if (!it.acceptsResourcesFrom(state)) it
                else it.copy(danmakuMask = mask)
            }

            logger.fInfo { "Load danmaku mask segments: ${mask?.segmentCount ?: 0}" }
        }.onFailure {
            if (it is CancellationException) throw it
            logger.fWarn { "Load danmaku mask failed: ${it.stackTraceToString()}" }
        }
    }

    private suspend fun updateVideoShot() {
        val state = _uiState.value
        runCatching {
            val videoShot = videoPlayRepository.getVideoShot(
                aid = state.aid,
                cid = state.cid,
                preferApiType = Prefs.apiType
            )
            currentCoroutineContext().ensureActive()
            _uiState.update {
                if (!it.acceptsResourcesFrom(state)) it
                else it.copy(videoShot = videoShot)
            }
            logger.fInfo { "Load video shot success" }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            logger.fWarn { "Load video shot failed: ${err.stackTraceToString()}" }
        }
    }

    private fun initDanmakuConfig() {
        val danmakuTypes = Prefs.defaultDanmakuTypes
        val area = Prefs.defaultDanmakuArea
        val scale = Prefs.defaultDanmakuScale
        val factor = Prefs.defaultDanmakuSpeedFactor

        danmakuTypeFilter.clear()
        if (!danmakuTypes.contains(DanmakuType.All)) {
            val types = DanmakuType.entries.toMutableList()
            types.remove(DanmakuType.All)
            types.removeAll(danmakuTypes)
            val filterTypes = types.mapNotNull {
                when (it) {
                    DanmakuType.Rolling -> DanmakuItemData.DANMAKU_MODE_ROLLING
                    DanmakuType.Top -> DanmakuItemData.DANMAKU_MODE_CENTER_TOP
                    DanmakuType.Bottom -> DanmakuItemData.DANMAKU_MODE_CENTER_BOTTOM
                    else -> null
                }
            }
            filterTypes.forEach { danmakuTypeFilter.addFilterItem(it) }
        }
        danmakuConfig = danmakuConfig.copy(
            density = 120,
            textSizeScale = scale,
            screenPart = area,
            dataFilter = listOf(danmakuTypeFilter),
            rollingSpeedFactor = factor
        )
        danmakuConfig.updateFilter()
        logger.info { "Init danmaku config: $danmakuConfig" }
        danmakuPlayer?.updateConfig(danmakuConfig)
    }

    private fun updateDanmakuConfigTypeFilter(enabledDanmakuTypes: List<DanmakuType>) {
        danmakuTypeFilter.clear()

        if (!enabledDanmakuTypes.contains(DanmakuType.All)) {
            val types = DanmakuType.entries.toMutableList()
            types.remove(DanmakuType.All)
            types.removeAll(enabledDanmakuTypes)
            val filterTypes = types.mapNotNull {
                when (it) {
                    DanmakuType.Rolling -> DanmakuItemData.DANMAKU_MODE_ROLLING
                    DanmakuType.Top -> DanmakuItemData.DANMAKU_MODE_CENTER_TOP
                    DanmakuType.Bottom -> DanmakuItemData.DANMAKU_MODE_CENTER_BOTTOM
                    else -> null
                }
            }
            filterTypes.forEach { danmakuTypeFilter.addFilterItem(it) }
        }
        logger.info { "Update danmaku type filters: ${danmakuTypeFilter.filterSet}" }
        danmakuConfig.updateFilter()
        danmakuPlayer?.updateConfig(danmakuConfig)
    }

    private fun updateDanmakuArea(area: Float) {
        logger.info { "Update danmaku area: $area" }

        danmakuConfig = danmakuConfig.copy(
            screenPart = area
        )
        danmakuPlayer?.updateConfig(danmakuConfig)

        // 更新弹幕库之后updateConfig会导致滚动速度被重置，所以这里需要重新设置
        danmakuPlayer?.setDanmakuRollingSpeed(_uiState.value.danmakuState.speedFactor)
    }

    private fun updateDanmakuScale(scale: Float) {
        logger.info { "Update danmaku config: $danmakuConfig" }

        danmakuConfig = danmakuConfig.copy(
            textSizeScale = scale,
        )
        danmakuPlayer?.updateConfig(danmakuConfig)

        // 更新弹幕库之后updateConfig会导致滚动速度被重置，所以这里需要重新设置
        danmakuPlayer?.setDanmakuRollingSpeed(_uiState.value.danmakuState.speedFactor)
    }

    private fun updateDanmakuSpeedFactor(factor: Float) {
        logger.info { "Update danmaku rolling speed factor: $factor" }
        _uiState.update { it.copy(danmakuState = it.danmakuState.copy(speedFactor = factor)) }

        danmakuPlayer?.setDanmakuRollingSpeed(factor)
    }

    private fun nextCandidates(): List<VideoListItem> {
        val state = _uiState.value
        if (videoInfoRepository.playlistMode == PlaylistMode.Default &&
            Prefs.actionAfterPlay == ActionAfterPlayItems.PlayRelated && state.relatedVideos.isNotEmpty()
        ) {
            return state.relatedVideos.asSequence().map {
                VideoListItem(it.avid, it.cid ?: 0, it.epId, title = it.title, cover = it.cover,
                    isChargingExclusive = it.isChargingVideo)
            }.autoplayCandidates()
        }
        return state.availableVideoList.nextInPlaylist(state.aid, state.cid)
    }

    private fun currentCandidateKey(candidates: List<VideoListItem>) = CandidateKey(
        _uiState.value.aid, _uiState.value.cid, Prefs.uid, Prefs.sessData, Prefs.accessToken,
        Prefs.apiType, _uiState.value.proxyArea, candidates
    )

    private fun nextCandidateRequest(): Deferred<VerifiedNext?> {
        val candidates = nextCandidates()
        val key = currentCandidateKey(candidates)
        val now = SystemClock.elapsedRealtime()
        candidateJob?.takeIf { candidateKey == key && now - candidateCreatedAt < 60_000 }
            ?.let { return it }
        candidateJob?.cancel()
        _uiState.update { it.copy(nextVideoTitle = "", nextVideoCover = null, showNextVideoPreview = false) }
        candidateKey = key
        candidateCreatedAt = now
        return viewModelScope.async {
            for (candidate in candidates) {
                val verified = withTimeoutOrNull(4_000) {
                    try {
                        withContext(Dispatchers.IO) { verifyNextCandidate(candidate, key) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.fWarn { "Skip unavailable next candidate ${candidate.aid}: ${e.javaClass.simpleName}" }
                        null
                    }
                }
                currentCoroutineContext().ensureActive()
                if (currentCandidateKey(candidates) != key) return@async null
                if (verified != null) return@async verified
            }
            null
        }.also { candidateJob = it }
    }

    private suspend fun verifyNextCandidate(candidate: VideoListItem, key: CandidateKey): VerifiedNext? {
        var video = candidate
        // A missing cid needs metadata, not a mutation of the current detail/history repository.
        if (video.cid == 0L) {
            val info = BiliHttpApi.getVideoInfo(av = video.aid, sessData = key.session).getResponseData()
            if (info.isUpowerExclusive == true) return null
            video = video.copy(cid = info.cid)
        }
        if (video.cid == 0L) return null
        val data = fetchPlayData(video.aid, video.cid, video.epid ?: 0, key.api, key.area,
            fromSeason = video.epid != null && video.epid != 0)
        currentCoroutineContext().ensureActive()
        if (data.needPay || data.access == PlaybackAccess.Preview || data.access == PlaybackAccess.Denied) return null
        if (data.access == PlaybackAccess.Unknown && candidate.cid != 0L) {
            val info = BiliHttpApi.getVideoInfo(av = video.aid, sessData = key.session).getResponseData()
            if (info.isUpowerExclusive == true) return null
        }
        if (data.dashVideos.none { it.baseUrl.isNotBlank() || it.backUrl.any(String::isNotBlank) }) return null
        return VerifiedNext(video, data)
    }

    private fun findPreviousPlayTarget(): NextPlayTarget? {
        val currentState = _uiState.value
        val videoList = currentState.availableVideoList
        val currentCid = currentState.cid

        val videoListIndex = videoList.indexOfFirst { it.aid == currentState.aid }
        if (videoListIndex == -1) return null

        val currentVideoItem = videoList.getOrNull(videoListIndex)
        if (currentVideoItem?.ugcPages?.isNotEmpty() == true) {
            val currentInnerIndex = currentVideoItem.ugcPages.indexOfFirst { it.cid == currentCid }
            if (currentInnerIndex > 0) {
                val previousPage = currentVideoItem.ugcPages[currentInnerIndex - 1]
                return NextPlayTarget.UgcPage(currentVideoItem, previousPage)
            }
        }

        if (videoListIndex > 0) {
            val previousVideo = videoList[videoListIndex - 1]
            val previousLastPage = previousVideo.ugcPages?.lastOrNull()
            return if (previousLastPage != null) {
                NextPlayTarget.UgcPage(previousVideo, previousLastPage)
            } else {
                NextPlayTarget.VideoItem(previousVideo)
            }
        }

        return null
    }

    private fun startNextEpisodeCountdown(delayMs: Long = 5_000) {
        if (videoPlayer == null || _uiState.value.preparingNext) return
        if (hostPaused) {
            pendingCountdownMs = delayMs
            return
        }
        // Capture and report the old source BEFORE replacing it. Prepared sources never report history.
        syncProgress(viewModelScope)
        hasStartedCurrentSource = false
        val request = nextCandidateRequest()
        val key = candidateKey ?: return
        nextTicket = nextGate.begin(SystemClock.elapsedRealtime(), delayMs)
        val ticket = nextTicket
        transitionDone = CompletableDeferred()
        val fallback = _uiState.value.videoShot?.tailPreview()
        _uiState.update {
            it.copy(preparingNext = true, playNextCountdown = nextGate.remainingSeconds(SystemClock.elapsedRealtime()),
                showNextVideoPreview = false, showSkipToNextEp = false, showBackToStart = false,
                showPreviewTip = false, isBuffering = false, playerState = PlayerState.Ended,
                videoShot = null, danmakuMask = null, subtitleList = emptyList(), subtitleData = emptyList())
        }
        previewJob?.cancel()
        previewJob = null
        // 取消旧资源任务后直接准备新媒体，不让旧缩略图或弹幕请求占用倒计时。
        cancelSourceJobs()
        videoPlayer?.pause()
        releaseDanmakuPlayer()
        playNextCountdownJob = viewModelScope.launch {
            launch {
                while (nextGate.isCurrent(ticket)) {
                    val now = SystemClock.elapsedRealtime()
                    val seconds = nextGate.remainingSeconds(now)
                    _uiState.update { it.copy(playNextCountdown = seconds) }
                    tryStartPreparedNext()
                    val remaining = nextGate.remainingDelayMs(now) ?: break
                    if (remaining == 0L) break
                    delay(remaining.coerceAtMost(1_000L))
                }
            }
            try {
                withTimeout(40_000) {
                    var frameSource = "surface"
                    videoPlayer?.resetForNext {
                        val preview = fallback?.invoke()
                        frameSource = if (preview == null) "none" else "thumbnail"
                        preview
                    }
                    PlaybackDiagnostics.recordEvent("countdown_frame", frameSource)
                    val next = request.await()
                    if (!nextGate.isCurrent(ticket)) return@withTimeout
                    if (next == null) {
                        cancelPlayNext()
                        // launch separately: cancellation of the preparation must not cancel navigation.
                        viewModelScope.launch { _uiEffect.emit(PlayerUiEffect.FinishActivity) }
                        return@withTimeout
                    }
                    check(key.matchesAccount()) { "账号已切换，请重新选择视频" }
                    val config = applyPlaybackData(next.data)
                    val urls = resolveMediaUrls(config.qn, config.codec, config.audio)
                        ?: error("视频源解析失败")
                    _uiState.update {
                        it.copy(nextVideoTitle = next.video.title, nextVideoCover = next.video.cover,
                            mediaGeneration = it.mediaGeneration + 1)
                    }
                    preparedNext = PreparedNext(next, key)
                    videoPlayer?.playUrl(urls.videoUrl, urls.audioUrl)
                    videoPlayer?.prepareForNext()
                    nextGate.markReady(ticket, videoPlayer?.isReady == true)
                    tryStartPreparedNext()
                    transitionDone?.await()
                }
            } catch (e: TimeoutCancellationException) {
                if (nextGate.isCurrent(ticket)) failNextPreparation("下一条准备超时，请返回重试")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (nextGate.isCurrent(ticket)) failNextPreparation(e.message ?: "下一条准备失败")
            }
        }
    }

    private fun tryStartPreparedNext() {
        val prepared = preparedNext ?: return
        if (!prepared.key.matchesAccount()) {
            failNextPreparation("账号已切换，请重新选择视频")
            return
        }
        nextGate.markReady(nextTicket, videoPlayer?.isReady == true)
        if (!nextGate.takeStart(nextTicket, SystemClock.elapsedRealtime())) return
        preparedNext = null
        val next = prepared.next.video
        // Commit identity only when playback is allowed, never during permission probing/preparation.
        _uiState.update {
            it.copy(aid = next.aid, cid = next.cid, epid = next.epid, seasonId = next.seasonId ?: 0,
                fromSeason = next.epid != null && next.epid != 0, title = next.title,
                lastPlayed = 0, preparingNext = false, playNextCountdown = -1,
                nextVideoTitle = "", nextVideoCover = null, relatedVideos = emptyList(),
                playerState = PlayerState.Ready, isBuffering = false)
        }
        videoInfoRepository.lastPlayedAid = next.aid
        if (_uiState.value.availableVideoList.none { it.aid == next.aid }) {
            videoInfoRepository.updateVideoList(listOf(next))
        }
        candidateJob = null
        candidateKey = null
        initDanmakuPlayer()
        updatePlaySpeed(forceUpdate = true)
        PlaybackDiagnostics.startSession(_uiState.value, "prepared_next")
        videoPlayer?.start()
        startSeekerUpdater()
        loadVideoJob = viewModelScope.launch(Dispatchers.IO) { loadAuxiliaryResources(next.cid) }
        detailJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                videoInfoRepository.loadVideoDetail(next.aid, Prefs.apiType)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.fWarn { "Next video detail unavailable: ${e.javaClass.simpleName}" }
            }
        }
        transitionDone?.complete(Unit)
        transitionDone = null
    }

    private fun failNextPreparation(message: String) {
        cancelPlayNext()
        _uiState.update { it.copy(isBuffering = false, playerState = PlayerState.Error(message)) }
    }

    private fun startShowPreviewTipCountdown() {
        previewTipCountdownJob?.cancel()

        previewTipCountdownJob = viewModelScope.launch {
            _uiState.update {
                it.copy(showPreviewTip = true)
            }

            delay(5000)

            _uiState.update {
                it.copy(showPreviewTip = false)
            }
        }
    }

    private fun playNextTarget(target: NextPlayTarget) {
        when (target) {
            is NextPlayTarget.UgcPage -> {
                logger.info { "Play next UGC page: ${target.page.title}" }
                playNewVideo(
                    VideoListItem(
                        aid = target.parentVideo.aid,
                        cid = target.page.cid,
                        title = target.title
                    )
                )
            }

            is NextPlayTarget.VideoItem -> {
                logger.info { "Play next video item: ${target.video.title}" }
                playNewVideo(
                    VideoListItem(
                        aid = target.video.aid,
                        cid = target.video.cid,
                        title = target.title,
                        epid = target.video.epid,
                        seasonId = target.video.seasonId,
                    )
                )
            }
        }
    }

    private fun seekToLastPlayed() {
        val time = _uiState.value.lastPlayed.toLong()
        logger.fInfo { "Back to history: ${time.formatHourMinSec()}" }

        videoPlayer?.seekTo(time)
        danmakuPlayer?.seekTo(time)
        // akdanmaku 会在跳转后立即播放，如果需要缓冲则会导致弹幕不同步
        danmakuPlayer?.pause()

        _uiState.update { it.copy(showBackToStart = true) }

        backToStartCountdownJob?.cancel()
        backToStartCountdownJob = viewModelScope.launch {
            delay(5000)
            _uiState.update { it.copy(showBackToStart = false) }
        }
    }

    private fun stopSeekerUpdater() {
        seekerUpdateJob?.cancel()
        seekerUpdateJob = null
    }

    private fun updateSeekerState() {
        val player = videoPlayer ?: return

        val currentPos = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration.coerceAtLeast(0L)
        _seekerState.update {
            it.copy(
                totalDuration = duration,
                currentTime = currentPos,
                bufferedPercentage = player.bufferedPercentage,
                debugInfo = player.debugInfo
            )
        }

        val isPlaying = _uiState.value.playerState == PlayerState.Playing
        if (isPlaying && duration > 0 && duration - currentPos in 1..10_000) updateNextVideoPreview()
        if (isPlaying && !_uiState.value.preparingNext && duration > 0 &&
            duration - currentPos in 1..10_000 && _uiState.value.nextVideoTitle.isNotEmpty()) {
            if (!_uiState.value.showNextVideoPreview) {
                _uiState.update { it.copy(showNextVideoPreview = true) }
            }
        } else {
            if (_uiState.value.showNextVideoPreview && _uiState.value.playNextCountdown <= 0) {
                _uiState.update { it.copy(showNextVideoPreview = false) }
            }
        }
    }

    private fun startClockUpdater() {
        clockUpdateJob?.cancel()
        clockUpdateJob = viewModelScope.launch(Dispatchers.Main) {
            while (isActive) {
                updateClock()
                delay(1000)
            }
        }
    }

    private fun updateClock() {
        val calendar = Calendar.getInstance()
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        val minute = calendar.get(Calendar.MINUTE)
        _uiState.update { it.copy(clock = Pair(hour, minute)) }
    }

    private fun selectOfficialCdnUrl(urls: List<String>): String {
        if (!Prefs.preferOfficialCdn) {
            logger.fInfo { "doesn't need to filter official cdn url, select the first url" }
            return urls.first()
        }
        val filteredUrls = urls
            .filter { !it.contains(".mcdn.bilivideo.") }
            .filter { !it.contains(".szbdyd.com") }
            .filter {
                !Regex("^(https?://)?(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}(:\\d{1,5})?)(/[a-zA-Z0-9_./-]*)?(\\?.*)?$")
                    .matches(it)
            }
        if (filteredUrls.isEmpty()) {
            logger.fInfo { "doesn't find any official cdn url, select the first url" }
            return urls.first()
        } else {
            logger.fInfo { "filtered official cdn urls: $filteredUrls" }
            return filteredUrls.first()
        }
    }

    private fun String.replaceUrlDomainWithAliCdn(): String {
        val replaceDomainKeywords = listOf(
            "mirroraliov",
            "mirrorakam"
        )
        if (replaceDomainKeywords.none { this.contains(it) }) return this

        return Uri.parse(this)
            .buildUpon()
            .authority("upos-sz-mirrorali.bilivideo.com")
            .build()
            .toString()
    }

    private data class VerifiedNext(val video: VideoListItem, val data: PlayData)
    private data class PreparedNext(val next: VerifiedNext, val key: CandidateKey)
    private data class CandidateKey(
        val sourceAid: Long,
        val sourceCid: Long,
        val uid: Long,
        val session: String,
        val token: String,
        val api: ApiType,
        val area: ProxyArea,
        val candidates: List<VideoListItem>
    ) {
        fun matchesAccount() = uid == Prefs.uid && session == Prefs.sessData && token == Prefs.accessToken
    }

    private sealed interface NextPlayTarget {
        val title: String
        val cover: String?

        data class UgcPage(val parentVideo: VideoListItem, val page: VideoPage) : NextPlayTarget {
            override val title: String = page.title
            override val cover: String? = parentVideo.cover
        }

        data class VideoItem(val video: VideoListItem) : NextPlayTarget {
            override val title: String = video.title
            override val cover: String? = video.cover
        }
    }

    private data class PlaybackConfig(
        val qn: Int,           // 画质 ID
        val codec: VideoCodec?,     // 编码格式
        val audio: Audio      // 音频配置
    )

    private data class MediaUrls(
        val videoUrl: String,
        val audioUrl: String?,
        val retryVideo: String,
        val retryAudio: String?
    )
}

sealed interface DanmakuSettingAction {
    data class SetScale(val value: Float) : DanmakuSettingAction
    data class SetOpacity(val value: Float) : DanmakuSettingAction
    data class SetArea(val value: Float) : DanmakuSettingAction
    data class SetSpeedFactor(val value: Float) : DanmakuSettingAction
    data class SetMaskEnabled(val enabled: Boolean) : DanmakuSettingAction
    data class SetEnabledTypes(val types: List<DanmakuType>) : DanmakuSettingAction
}

sealed interface SubtitleSettingAction {
    data class SetFontSize(val value: TextUnit) : SubtitleSettingAction
    data class SetOpacity(val value: Float) : SubtitleSettingAction
    data class SetBottomPadding(val value: Dp) : SubtitleSettingAction
}

sealed interface MediaProfileSettingAction {
    data class SetQuality(val value: Int) : MediaProfileSettingAction
    data class SetVideoCodec(val value: VideoCodec) : MediaProfileSettingAction
    data class SetAudio(val value: Audio) : MediaProfileSettingAction
}
