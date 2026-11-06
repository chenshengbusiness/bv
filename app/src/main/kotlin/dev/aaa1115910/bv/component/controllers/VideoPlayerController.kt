package dev.aaa1115910.bv.component.controllers

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.aaa1115910.biliapi.entity.video.Subtitle
import dev.aaa1115910.bv.BuildConfig
import dev.aaa1115910.bv.R
import dev.aaa1115910.bv.activities.video.VideoInfoActivity
import dev.aaa1115910.bv.entity.Audio
import dev.aaa1115910.bv.entity.PlayerCustomShortcutAction
import dev.aaa1115910.bv.entity.PlayerCustomShortcutKeys
import dev.aaa1115910.bv.entity.PlayerCustomShortcutsStore
import dev.aaa1115910.bv.entity.VideoAspectRatio
import dev.aaa1115910.bv.entity.VideoCodec
import dev.aaa1115910.bv.entity.VideoListItem
import dev.aaa1115910.bv.entity.carddata.VideoCardData
import dev.aaa1115910.bv.entity.proxy.ProxyArea
import dev.aaa1115910.bv.ui.state.PlayerState
import dev.aaa1115910.bv.ui.state.PlayerUiState
import dev.aaa1115910.bv.ui.state.SeekerState
import dev.aaa1115910.bv.util.VideoShotImageCache
import dev.aaa1115910.bv.util.toast
import dev.aaa1115910.bv.viewmodel.player.DanmakuSettingAction
import dev.aaa1115910.bv.viewmodel.player.MediaProfileSettingAction
import dev.aaa1115910.bv.viewmodel.player.SubtitleSettingAction
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun VideoPlayerController(
    modifier: Modifier = Modifier,
    aid: Long,
    fromSeason: Boolean,
    proxyArea: ProxyArea,

    // play state
    isLooping: Boolean,
    isPlaying: Boolean,
    
    // UI related state
    videoShotCache: VideoShotImageCache,
    uiState: PlayerUiState,
    seekerState: State<SeekerState>,

    // player events
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onExit: () -> Unit,
    onGoTime: (time: Long) -> Unit,
    onBackToStart: () -> Unit,
    onCancelSkipToNextEp: () -> Unit,
    onPlayNewVideo: (VideoListItem) -> Unit,
    onPlayPrevious: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleLoop: () -> Unit,
    onToggleSubtitle: () -> Unit,
    onTogglePersistentSeek: () -> Unit,
    onGoToUpPage: () -> Unit,

    //menu events
    onMediaProfileSettingChange: (MediaProfileSettingAction) -> Unit,
    onAspectRatioChange: (VideoAspectRatio) -> Unit,
    onPlaySpeedChange: (Float) -> Unit,
    onDanmakuSettingChange: (DanmakuSettingAction) -> Unit,
    onSubtitleChange: (Subtitle) -> Unit,
    onSubtitleSettingChange: (SubtitleSettingAction) -> Unit,
    onRelatedVideoClicked: (VideoCardData) -> Unit,
    playNextCountdown: Int = -1,
    onCancelPlayNext: () -> Unit = {},
    preparingNext: Boolean = false,

    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logger = KotlinLogging.logger {}
    var exitingAfterCancel by remember { mutableStateOf(false) }
    // 取消后也保持黑幕直到退出，避免 VM 清状态到 Activity 关闭之间闪回旧画面。
    val showPlayNextOverlay = preparingNext || playNextCountdown > 0 || exitingAfterCancel
    val currentShowPlayNextOverlay by rememberUpdatedState(showPlayNextOverlay)
    val controllerFocusRequester = remember { FocusRequester() }
    val blockedTransitionKeys = remember { mutableSetOf<Int>() }

    var showListController by remember { mutableStateOf(false) }
    var showMenuController by remember { mutableStateOf(false) }
    var showInfoSeekController by remember { mutableStateOf(false) }
    var showRelatedVideosController by remember { mutableStateOf(false) }
    val showClickableControllers by remember { derivedStateOf { showListController || showMenuController || showInfoSeekController || showRelatedVideosController } }

    var lastPressBack by remember { mutableLongStateOf(0L) }
    var goTime by remember { mutableLongStateOf(0L) }

    var isSeeking by remember { mutableStateOf(false) }
    var seekChangeCount by remember { mutableIntStateOf(0) }
    var lastSeekChangeTime by remember { mutableLongStateOf(0L) }

    var seekCountdown: Job? by remember { mutableStateOf(null) }
    var hideInfoSeekControllerCountdown: Job? by remember { mutableStateOf(null) }
    val customShortcutToggleMemory = remember { PlayerCustomShortcutToggleMemory() }

    // 由 ControllerVideoInfo 注入的「功能区 FocusRequester」,让我们能在外部把焦点跳到功能区。
    val buttonsFocusRequesterHolder = remember { mutableStateOf<FocusRequester?>(null) }
    // DPad 下键时,ControllerVideoInfo 内部 LaunchedEffect 会先在控制条出现时把默认焦点设到进度条;
    // 我们需要延后一拍再跳到功能区,实现"下键直达功能区"的语义。
    val pendingFocusToButtons = remember { mutableStateOf(false) }

    // 消费 pendingFocusToButtons:延时 120ms 等控制条/默认焦点就绪后,跳到功能区。
    LaunchedEffect(pendingFocusToButtons.value, showPlayNextOverlay) {
        if (!pendingFocusToButtons.value || showPlayNextOverlay) return@LaunchedEffect
        delay(120)
        try {
            buttonsFocusRequesterHolder.value?.requestFocus()
        } catch (_: IllegalStateException) {
            // 控制条已隐藏或 FocusRequester 尚未 attach,忽略
        }
        pendingFocusToButtons.value = false
    }

    fun calCoefficient(): Int {
        return if (System.currentTimeMillis() - lastSeekChangeTime < 200) {
            seekChangeCount++
            seekChangeCount / 5
        } else {
            seekChangeCount = 0
            0
        }
    }

    var wasPlayingBeforeSeek by remember { mutableStateOf(false) }

    LaunchedEffect(showPlayNextOverlay) {
        if (!showPlayNextOverlay) return@LaunchedEffect
        seekCountdown?.cancel()
        hideInfoSeekControllerCountdown?.cancel()
        isSeeking = false
        wasPlayingBeforeSeek = false
        showListController = false
        showMenuController = false
        showInfoSeekController = false
        showRelatedVideosController = false
        pendingFocusToButtons.value = false
        buttonsFocusRequesterHolder.value = null
        // 普通控制器已移除，让返回键和所有遥控器按键统一经过根节点。
        controllerFocusRequester.requestFocus()
    }

    fun onTimeForward() {
        if (!isSeeking) {
            wasPlayingBeforeSeek = isPlaying
            if (isPlaying) onPause()
        }
        isSeeking = true
        val targetTime = goTime + (10000 + calCoefficient() * 5000)
        goTime =
            if (targetTime > seekerState.value.totalDuration) seekerState.value.totalDuration else targetTime
        lastSeekChangeTime = System.currentTimeMillis()
        logger.info { "onTimeForward: [goTime=$goTime]" }
    }

    fun onTimeBack() {
        if (!isSeeking) {
            wasPlayingBeforeSeek = isPlaying
            if (isPlaying) onPause()
        }
        isSeeking = true
        val targetTime = goTime - (10000 + calCoefficient() * 5000)
        goTime = if (targetTime < 0) 0 else targetTime
        lastSeekChangeTime = System.currentTimeMillis()
        logger.info { "onTimeBack: [goTime=$goTime]" }
    }

    fun startSeekCountdown() {
        seekCountdown?.cancel()
        seekCountdown = scope.launch {
            delay(1000)
            if (currentShowPlayNextOverlay) return@launch

            onGoTime(goTime)
            if (wasPlayingBeforeSeek) onPlay()

            isSeeking = false
            showInfoSeekController = false
            hideInfoSeekControllerCountdown?.cancel()
        }
    }

    fun onDirectionLeft() {
        if (!isSeeking) goTime = seekerState.value.currentTime
        onTimeBack()
        startSeekCountdown()
    }

    fun onDirectionRight() {
        if (!isSeeking) goTime = seekerState.value.currentTime
        onTimeForward()
        startSeekCountdown()
    }

    fun onSeekGoTime() {
        onGoTime(goTime)
        isSeeking = false
        if (wasPlayingBeforeSeek) onPlay()
        showInfoSeekController = false
        seekCountdown?.cancel()
    }

    fun onPlayPause() {
        if (isPlaying) onPause() else onPlay()
    }

    fun executeCustomShortcut(
        keyCode: Int,
        action: PlayerCustomShortcutAction
    ): Boolean {
        when (action) {
            PlayerCustomShortcutAction.ShowInfo -> {
                showInfoSeekController = true
            }

            PlayerCustomShortcutAction.OpenSettings -> {
                showInfoSeekController = false
                showMenuController = true
            }

            PlayerCustomShortcutAction.OpenVideoList -> {
                showListController = true
            }

            PlayerCustomShortcutAction.OpenRelatedVideos -> {
                if (isPlaying) onPause()
                showInfoSeekController = false
                showRelatedVideosController = true
            }

            PlayerCustomShortcutAction.TogglePlayPause -> {
                onPlayPause()
            }

            PlayerCustomShortcutAction.PlayPrevious -> {
                onPlayPrevious()
            }

            PlayerCustomShortcutAction.PlayNext -> {
                onPlayNext()
            }

            PlayerCustomShortcutAction.OpenVideoDetail -> {
                VideoInfoActivity.actionStart(
                    context = context,
                    aid = aid,
                    fromSeason = fromSeason,
                    fromController = true,
                    proxyArea = proxyArea
                )
            }

            PlayerCustomShortcutAction.OpenUpPage -> {
                if (!fromSeason && uiState.authorMid != 0L) {
                    onGoToUpPage()
                }
            }

            PlayerCustomShortcutAction.ToggleLoop -> {
                onToggleLoop()
            }

            PlayerCustomShortcutAction.ToggleDanmaku -> {
                if (uiState.danmakuState.enabledTypes.isEmpty()) {
                    onDanmakuSettingChange(DanmakuSettingAction.SetEnabledTypes(DanmakuType.entries))
                } else {
                    onDanmakuSettingChange(DanmakuSettingAction.SetEnabledTypes(emptyList()))
                }
            }

            PlayerCustomShortcutAction.ToggleSubtitle -> {
                onToggleSubtitle()
            }

            PlayerCustomShortcutAction.TogglePersistentBottomProgress -> {
                onTogglePersistentSeek()
            }

            is PlayerCustomShortcutAction.SetPlaybackSpeed -> {
                val target = customShortcutToggleMemory.playSpeed.selectTarget(
                    keyCode = keyCode,
                    current = uiState.playSpeed,
                    target = action.speed
                )
                onPlaySpeedChange(target)
            }

            is PlayerCustomShortcutAction.SetResolution -> {
                val target = customShortcutToggleMemory.quality.selectTarget(
                    keyCode = keyCode,
                    current = uiState.mediaProfileState.qualityId,
                    target = action.qualityId
                )
                if (!uiState.availableQuality.containsKey(target)) {
                    return true
                }
                onMediaProfileSettingChange(MediaProfileSettingAction.SetQuality(target))
            }

            is PlayerCustomShortcutAction.SetAudio -> {
                val target = customShortcutToggleMemory.audio.selectTarget(
                    keyCode = keyCode,
                    current = uiState.mediaProfileState.audio,
                    target = action.audio
                )
                if (!uiState.availableAudio.contains(target)) {
                    return true
                }
                onMediaProfileSettingChange(MediaProfileSettingAction.SetAudio(target))
            }

            is PlayerCustomShortcutAction.SetVideoCodec -> {
                val target = customShortcutToggleMemory.videoCodec.selectTarget(
                    keyCode = keyCode,
                    current = uiState.mediaProfileState.videoCodec,
                    target = action.codec
                )
                if (!uiState.availableVideoCodec.contains(target)) {
                    return true
                }
                onMediaProfileSettingChange(MediaProfileSettingAction.SetVideoCodec(target))
            }

            is PlayerCustomShortcutAction.SetAspectRatio -> {
                val target = customShortcutToggleMemory.aspectRatio.selectTarget(
                    keyCode = keyCode,
                    current = uiState.aspectRatio,
                    target = action.aspectRatio
                )
                onAspectRatioChange(target)
            }

            is PlayerCustomShortcutAction.SetDanmakuScale -> {
                val target = customShortcutToggleMemory.danmakuScale.selectTarget(
                    keyCode = keyCode,
                    current = uiState.danmakuState.scale,
                    target = action.scale
                )
                onDanmakuSettingChange(DanmakuSettingAction.SetScale(target))
            }

            is PlayerCustomShortcutAction.SetDanmakuOpacity -> {
                val target = customShortcutToggleMemory.danmakuOpacity.selectTarget(
                    keyCode = keyCode,
                    current = uiState.danmakuState.opacity,
                    target = action.opacity
                )
                onDanmakuSettingChange(DanmakuSettingAction.SetOpacity(target))
            }

            is PlayerCustomShortcutAction.SetDanmakuSpeedFactor -> {
                val target = customShortcutToggleMemory.danmakuSpeedFactor.selectTarget(
                    keyCode = keyCode,
                    current = uiState.danmakuState.speedFactor,
                    target = action.factor
                )
                onDanmakuSettingChange(DanmakuSettingAction.SetSpeedFactor(target))
            }

            is PlayerCustomShortcutAction.SetDanmakuArea -> {
                val target = customShortcutToggleMemory.danmakuArea.selectTarget(
                    keyCode = keyCode,
                    current = uiState.danmakuState.area,
                    target = action.area
                )
                onDanmakuSettingChange(DanmakuSettingAction.SetArea(target))
            }

            is PlayerCustomShortcutAction.SetDanmakuMaskEnabled -> {
                val target = customShortcutToggleMemory.danmakuMaskEnabled.selectTarget(
                    keyCode = keyCode,
                    current = uiState.danmakuState.maskEnabled,
                    target = action.enabled
                )
                onDanmakuSettingChange(DanmakuSettingAction.SetMaskEnabled(target))
            }

            is PlayerCustomShortcutAction.SetSubtitleFontSize -> {
                val target = customShortcutToggleMemory.subtitleFontSize.selectTarget(
                    keyCode = keyCode,
                    current = uiState.subtitleState.fontSize.value.roundToInt(),
                    target = action.sp
                )
                onSubtitleSettingChange(SubtitleSettingAction.SetFontSize(target.sp))
            }

            is PlayerCustomShortcutAction.SetSubtitleBackgroundOpacity -> {
                val target = customShortcutToggleMemory.subtitleOpacity.selectTarget(
                    keyCode = keyCode,
                    current = uiState.subtitleState.opacity,
                    target = action.opacity
                )
                onSubtitleSettingChange(SubtitleSettingAction.SetOpacity(target))
            }

            is PlayerCustomShortcutAction.SetSubtitleBottomPadding -> {
                val target = customShortcutToggleMemory.subtitleBottomPadding.selectTarget(
                    keyCode = keyCode,
                    current = uiState.subtitleState.bottomPadding.value.roundToInt(),
                    target = action.dp
                )
                onSubtitleSettingChange(SubtitleSettingAction.SetBottomPadding(target.dp))
            }
        }

        return true
    }

    fun handleCustomShortcut(event: KeyEvent): Boolean {
        if (showClickableControllers) return false

        val keyCode = event.nativeKeyEvent.keyCode
        if (!PlayerCustomShortcutKeys.isAllowedKeyCode(keyCode)) return false

        val shortcut = PlayerCustomShortcutsStore.getByKey()[keyCode] ?: return false
        if (event.type == KeyEventType.KeyUp) return true
        if (event.type != KeyEventType.KeyDown) return false
        if (event.nativeKeyEvent.repeatCount != 0) return true

        return executeCustomShortcut(keyCode, shortcut.action)
    }

    fun cancelPlayNextAndExit() {
        if (exitingAfterCancel) return
        exitingAfterCancel = true
        onCancelPlayNext()
        onExit()
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.nativeKeyEvent.keyCode
        if (showPlayNextOverlay) {
            if (event.type == KeyEventType.KeyDown) {
                blockedTransitionKeys.add(keyCode)
                if (event.key == Key.Back && event.nativeKeyEvent.repeatCount == 0) {
                    cancelPlayNextAndExit()
                }
            } else if (event.type == KeyEventType.KeyUp) {
                blockedTransitionKeys.remove(keyCode)
            }
            // 包括自定义快捷键和媒体键；不能在准备期间播放、seek 或打开菜单。
            return true
        }
        // 倒计时中按住确认/方向键，跨过开播边界松开时也不能触发旧动作。
        if (keyCode in blockedTransitionKeys) {
            if (event.type == KeyEventType.KeyUp) blockedTransitionKeys.remove(keyCode)
            return true
        }

        // 中键需要区分短按和长按
        val isConfirmKey =
            event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.Spacebar

        if (event.type == KeyEventType.KeyUp && !isConfirmKey) {
            return true
        }

        logger.info { "[${event.key} press]" }

        if (handleCustomShortcut(event)) {
            return true
        }

        when (event.key) {
            Key.Back -> {
                if (showClickableControllers) {
                    showMenuController = false
                    showListController = false
                    showInfoSeekController = false
                    showRelatedVideosController = false
                } else {
                    val currentTime = System.currentTimeMillis()
                    if (currentTime - lastPressBack < 3000) {
                        onExit()
                    } else {
                        lastPressBack = currentTime
                        R.string.video_player_press_back_again_to_exit.toast(context)
                    }
                }
                return true
            }

            Key.Menu -> {
                showInfoSeekController = false
                showMenuController = !showMenuController
                return true
            }

            Key(763) -> {
                showMenuController = true
                return true
            }

            Key.MediaPlayPause -> {
                onPlayPause()
                return true
            }

            Key.MediaPlay -> {
                if (!isPlaying) onPlay()
                return true
            }

            Key.MediaPause -> {
                if (isPlaying) onPause()
                return true
            }
        }

        if (showClickableControllers) {
            return false
        } else {
            when (event.key) {
                Key.DirectionCenter, Key.Enter, Key.Spacebar -> {
                    if (event.type == KeyEventType.KeyDown) {
                        if (event.nativeKeyEvent.isLongPress) {
                            showMenuController = true
                        }
                        return true
                    } else {
                        if (uiState.showBackToStart) {
                            onBackToStart()
                        } else {
                            onPlayPause()
                        }
                        return true
                    }
                }

                Key.DirectionUp -> {
                    showListController = true
                    return true
                }

                Key.DirectionDown -> {
                    showInfoSeekController = true
                    // 控制条出现后,LaunchedEffect 会把默认焦点设到「进度条」;
                    // 这里标记一下,等控制条就绪后把焦点二次跳到「功能区」,
                    // 实现"播放中按 DPad 下键,焦点直达功能区"的语义。
                    pendingFocusToButtons.value = true
                    return true
                }

                Key.MediaRewind, Key.DirectionLeft -> {
                    if (uiState.showSkipToNextEp) onCancelSkipToNextEp()
                    showInfoSeekController = true
                    onDirectionLeft()
                    return true
                }

                Key.MediaFastForward, Key.DirectionRight -> {
                    showInfoSeekController = true
                    onDirectionRight()
                    return true
                }
            }
        }

        return false
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { event ->
                // 重置 info 控制器的隐藏倒计时 (只要有按键活动就重置)
                if (showInfoSeekController && !showPlayNextOverlay) {
                    hideInfoSeekControllerCountdown?.cancel()
                    hideInfoSeekControllerCountdown = scope.launch {
                        delay(5000)
                        showInfoSeekController = false
                    }
                }
                // 调用分离出去的处理函数
                handleKeyEvent(event)
            }
            .focusRequester(controllerFocusRequester)
            .focusable()
    ) {
        // 保留播放器 Surface 在底层准备首帧，切换页之外的提示和菜单不参与绘制。
        content()
        if (showPlayNextOverlay) {
            PlayNextCountdownOverlay(
                seconds = playNextCountdown,
                nextVideoTitle = uiState.nextVideoTitle,
                onCancel = { cancelPlayNextAndExit() }
            )
            return@Box
        }
        if (BuildConfig.DEBUG) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(Color.Black.copy(alpha = 0.3f))
            ) {
                Text(
                    modifier = Modifier.padding(8.dp),
                    text = seekerState.value.debugInfo
                )
            }
        }
        if (uiState.subtitleId != -1L) {
            val currentTime = seekerState.value.currentTime

            BottomSubtitle(
                subtitleData = uiState.subtitleData,
                currentTime = currentTime,
                fontSize = uiState.subtitleState.fontSize,
                opacity = uiState.subtitleState.opacity,
                padding = uiState.subtitleState.bottomPadding,
            )
        }

        SkipTips(
            showBackToStart = uiState.showBackToStart,
            showSkipToNextEp = uiState.showSkipToNextEp,
            showPreviewTip = uiState.showPreviewTip,
            playNextCountdown = playNextCountdown,
            preparingNext = preparingNext,
            nextVideoTitle = uiState.nextVideoTitle,
            showNextVideoPreview = uiState.showNextVideoPreview,
            nextVideoCover = uiState.nextVideoCover,
        )

        PlayStateTips(
            // Ended 到 preparingNext 之间也不短暂闪现暂停图标。
            isPlaying = uiState.playerState == PlayerState.Playing || uiState.playerState == PlayerState.Ended,
            isBuffering = uiState.isBuffering,
            isError = uiState.playerState is PlayerState.Error,
            errorMessage = (uiState.playerState as? PlayerState.Error)?.message,
        )

        RelatedVideosController(
            show = showRelatedVideosController,
            relatedVideos = uiState.relatedVideos,
            onVideoClicked = {
                onRelatedVideoClicked(it)
                showRelatedVideosController = false
            }
        )

        ControllerVideoInfo(
            modifier = Modifier.focusable(),
            show = showInfoSeekController,
            isSeeking = isSeeking,
            goTime = goTime,
            seekerState = seekerState.value,
            title = uiState.title,
            clock = uiState.clock,
            videoShot = uiState.videoShot,
            videoShotCache = videoShotCache,
            fromSeason = fromSeason,
            danmakuEnabled = uiState.danmakuState.enabledTypes.isNotEmpty(),
            isLooping = isLooping,
            isPlaying = isPlaying,
            onDirectionLeft = { onDirectionLeft() },
            onDirectionRight = { onDirectionRight() },
            onSeekGoTime = { onSeekGoTime() },
            onPlayPause = { onPlayPause() },
            onDanmakuSwitchChange = {
                if (uiState.danmakuState.enabledTypes.isEmpty()) {
                    onDanmakuSettingChange(DanmakuSettingAction.SetEnabledTypes(DanmakuType.entries))
                } else {
                    onDanmakuSettingChange(DanmakuSettingAction.SetEnabledTypes(emptyList()))
                }
            },
            onShowSettings = {
                showInfoSeekController = false
                showMenuController = true
            },
            onShowRelatedVideos = {
                if (isPlaying) onPause()

                showInfoSeekController = false
                showRelatedVideosController = true
            },
            onGoToVideoInfo = {
                VideoInfoActivity.actionStart(
                    context = context,
                    aid = aid,
                    fromSeason = fromSeason,
                    fromController = true,
                    proxyArea = proxyArea
                )
            },
            onToggleLoop = onToggleLoop,
            onGoToUpPage = onGoToUpPage,
            onButtonsFocusRequesterChanged = { fr -> buttonsFocusRequesterHolder.value = fr }
        )

        VideoListController(
            show = showListController,
            currentCid = uiState.cid,
            videoList = uiState.availableVideoList,
            onPlayNewVideo = onPlayNewVideo
        )

        MenuController(
            show = showMenuController,
            uiState = uiState,
            onResolutionChange = { qualityId ->
                onMediaProfileSettingChange(
                    MediaProfileSettingAction.SetQuality(qualityId)
                )
            },
            onCodecChange = { codec ->
                onMediaProfileSettingChange(
                    MediaProfileSettingAction.SetVideoCodec(codec)
                )
            },
            onAudioChange = { audio ->
                onMediaProfileSettingChange(
                    MediaProfileSettingAction.SetAudio(audio)
                )
            },
            onAspectRatioChange = onAspectRatioChange,
            onPlaySpeedChange = onPlaySpeedChange,
            onDanmakuSwitchChange = { danmakuTypes ->
                onDanmakuSettingChange(DanmakuSettingAction.SetEnabledTypes(danmakuTypes))
            },
            onDanmakuSizeChange = { scale ->
                onDanmakuSettingChange(DanmakuSettingAction.SetScale(scale))
            },
            onDanmakuOpacityChange = { opacity ->
                onDanmakuSettingChange(DanmakuSettingAction.SetOpacity(opacity))
            },
            onDanmakuSpeedFactorChange = { factor ->
                onDanmakuSettingChange(DanmakuSettingAction.SetSpeedFactor(factor))
            },
            onDanmakuAreaChange = { area ->
                onDanmakuSettingChange(DanmakuSettingAction.SetArea(area))
            },
            onDanmakuMaskChange = { enabled ->
                onDanmakuSettingChange(DanmakuSettingAction.SetMaskEnabled(enabled))
            },
            onSubtitleChange = onSubtitleChange,
            onSubtitleSizeChange = { size ->
                onSubtitleSettingChange(SubtitleSettingAction.SetFontSize(size))
            },
            onSubtitleBackgroundOpacityChange = { opacity ->
                onSubtitleSettingChange(SubtitleSettingAction.SetOpacity(opacity))
            },
            onSubtitleBottomPadding = { padding ->
                onSubtitleSettingChange(SubtitleSettingAction.SetBottomPadding(padding))
            }
        )
    }
}

@Composable
fun PlayNextCountdownOverlay(
    modifier: Modifier = Modifier,
    seconds: Int,
    onCancel: () -> Unit,
    nextVideoTitle: String = "",
) {
    BackHandler(onBack = onCancel)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = nextVideoTitle,
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = if (seconds > 0) "$seconds 秒后播放" else "正在准备下一条",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White
            )

            Text(
                text = "按 [返回键] 取消并退出",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f)
            )
        }
    }
}

private class PlayerCustomShortcutToggleMemory {
    val playSpeed = mutableMapOf<Int, Float>()
    val quality = mutableMapOf<Int, Int>()
    val audio = mutableMapOf<Int, Audio>()
    val videoCodec = mutableMapOf<Int, VideoCodec>()
    val aspectRatio = mutableMapOf<Int, VideoAspectRatio>()
    val danmakuScale = mutableMapOf<Int, Float>()
    val danmakuOpacity = mutableMapOf<Int, Float>()
    val danmakuSpeedFactor = mutableMapOf<Int, Float>()
    val danmakuArea = mutableMapOf<Int, Float>()
    val danmakuMaskEnabled = mutableMapOf<Int, Boolean>()
    val subtitleFontSize = mutableMapOf<Int, Int>()
    val subtitleOpacity = mutableMapOf<Int, Float>()
    val subtitleBottomPadding = mutableMapOf<Int, Int>()
}

private fun <T> MutableMap<Int, T>.selectTarget(
    keyCode: Int,
    current: T,
    target: T
): T {
    return if (current == target) {
        this[keyCode] ?: target
    } else {
        this[keyCode] = current
        target
    }
}
