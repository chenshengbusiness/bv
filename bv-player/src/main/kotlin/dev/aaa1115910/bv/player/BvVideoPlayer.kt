package dev.aaa1115910.bv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.aaa1115910.bv.player.impl.exo.ExoMediaPlayer

@OptIn(UnstableApi::class)
@Composable
fun BvVideoPlayer(
    modifier: Modifier = Modifier,
    videoPlayer: AbstractVideoPlayer?,
    onFirstFrameRendered: (width: Int, height: Int) -> Unit = { _, _ -> },
    mediaGeneration: Long = 0,
) {
    if (videoPlayer is ExoMediaPlayer) {
        // The engine owns this state, so an early frame cannot be lost during recomposition.
        val isFirstFrameRendered by remember(videoPlayer, mediaGeneration) {
            derivedStateOf { videoPlayer.firstFrameRendered }
        }
        val currentOnFirstFrameRendered by rememberUpdatedState(onFirstFrameRendered)

        DisposableEffect(videoPlayer) {
            val player = videoPlayer.mPlayer
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    currentOnFirstFrameRendered(videoPlayer.videoWidth, videoPlayer.videoHeight)
                }
            }
            player?.addListener(listener)
            onDispose {
                player?.removeListener(listener)
            }
        }

        Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = videoPlayer.mPlayer
                        videoPlayer.outputSurface = videoSurfaceView as? android.view.SurfaceView
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                        useController = false
                        setKeepContentOnPlayerReset(false)
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        setBackgroundColor(android.graphics.Color.BLACK)
                    }
                },
                update = { playerView ->
                    playerView.player = videoPlayer.mPlayer
                },
                onRelease = { playerView ->
                    if (videoPlayer.outputSurface === playerView.videoSurfaceView) videoPlayer.outputSurface = null
                    playerView.player = null
                }
            )

            // 新媒体立即盖黑，不使用会在重置时短暂露出旧帧的进出场动画。
            val frame = videoPlayer.countdownFrame
            if (frame != null) {
                Image(frame.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            } else if (!isFirstFrameRendered || videoPlayer.hidePreload) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                )
            }
        }
    }
}
