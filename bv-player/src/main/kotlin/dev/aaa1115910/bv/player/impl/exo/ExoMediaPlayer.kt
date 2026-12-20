package dev.aaa1115910.bv.player.impl.exo

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import dev.aaa1115910.bv.player.AbstractVideoPlayer
import dev.aaa1115910.bv.player.hasPictureContent
import dev.aaa1115910.bv.player.OkHttpUtil
import dev.aaa1115910.bv.player.VideoPlayerOptions
import dev.aaa1115910.bv.player.formatMinSec

@OptIn(UnstableApi::class)
class ExoMediaPlayer(
    private val context: Context,
    private val options: VideoPlayerOptions
) : AbstractVideoPlayer(), Player.Listener {
    var mPlayer: ExoPlayer? = null
    protected var mMediaSource: MediaSource? = null
    private val loadControl = PlaybackLoadControl(options.enableDynamicLoadControl)
    internal var outputSurface: SurfaceView? = null
    internal var countdownFrame by mutableStateOf<Bitmap?>(null)
        private set
    internal var hidePreload by mutableStateOf(false)
        private set

    override val stalledAtStartup: Boolean
        get() = mPlayer?.let { it.playWhenReady && it.playbackState == Player.STATE_BUFFERING } == true
    override val bufferedDurationMs: Long get() = mPlayer?.totalBufferedDuration ?: 0L

    private var lastPicture: Bitmap? = null
    private var scratch: Bitmap? = null
    private var sourceId = 0L

    private fun clearTail() {
        sourceId++
        lastPicture = null
        scratch = null
    }

    override suspend fun sampleTailFrame() {
        val source = sourceId
        val view = outputSurface
        val frame = if (Build.VERSION.SDK_INT >= 24 && firstFrameRendered &&
            view != null && view.holder.surface.isValid && view.width > 0 && view.height > 0
        ) {
            withTimeoutOrNull<Bitmap?>(200L) {
                suspendCancellableCoroutine { continuation ->
                    // Never reuse a destination while PixelCopy may still be writing to it.
                    val bitmap = scratch ?: Bitmap.createBitmap(512, 288, Bitmap.Config.ARGB_8888)
                    scratch = null
                    try {
                        PixelCopy.request(view, bitmap, { result ->
                            continuation.resume(bitmap.takeIf { result == PixelCopy.SUCCESS })
                        }, Handler(Looper.getMainLooper()))
                    } catch (_: IllegalArgumentException) {
                        continuation.resume(null)
                    }
                }
            }
        } else null
        if (source != sourceId || frame == null) return
        if (frame.hasPictureContent()) {
            scratch = lastPicture
            lastPicture = frame
        } else {
            scratch = frame
        }
    }

    override suspend fun resetForNext(fallback: suspend () -> Bitmap?) {
        sampleTailFrame()
        val frame = lastPicture ?: fallback()
        reset()
        countdownFrame = frame
        hidePreload = true
    }
    var firstFrameRendered by mutableStateOf(false)
        private set

    @OptIn(UnstableApi::class)
    private val dataSourceFactory =
        OkHttpDataSource.Factory(OkHttpUtil.generateCustomSslOkHttpClient(context)).apply {
            options.userAgent?.let { setUserAgent(it) }
            options.referer?.let { setDefaultRequestProperties(mapOf("referer" to it)) }
        }

    init {
        initPlayer()
    }

    @OptIn(UnstableApi::class)
    override fun initPlayer() {
        val renderersFactory = DefaultRenderersFactory(context).apply {
            setExtensionRendererMode(
                when (options.enableFfmpegAudioRenderer) {
                    true -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                    false -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                }
            )
            if (options.enableSoftwareVideoDecoder) {
                // 强制软件解码
                setMediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                    val allDecoders = MediaCodecUtil.getDecoderInfos(
                        mimeType,
                        requiresSecureDecoder,
                        requiresTunnelingDecoder
                    )
                    val softwareDecoders = allDecoders.filter {
                        it.name.startsWith("OMX.google.") || it.name.startsWith("c2.android.")
                    }
                    // 兜底回退
                    softwareDecoders.ifEmpty { allDecoders }
                }

            } else {
                // 默认硬件解码
                setMediaCodecSelector(MediaCodecSelector.DEFAULT)
            }
        }
        val trackSelector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context)
        if (options.enableTunneling) {
            trackSelector.setParameters(
                trackSelector.buildUponParameters().setTunnelingEnabled(true)
            )
        }

        mPlayer = ExoPlayer
            .Builder(context)
            .setRenderersFactory(renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setSeekForwardIncrementMs(1000 * 10)
            .setSeekBackIncrementMs(1000 * 5)
            .build()
        mPlayer?.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)

        initListener()
    }

    private fun initListener() {
        mPlayer?.addListener(this)
    }

    @OptIn(UnstableApi::class)
    override fun setHeader(headers: Map<String, String>) {

    }

    @OptIn(UnstableApi::class)
    override fun playUrl(videoUrl: String?, audioUrl: String?) {
        val videoMediaSource = videoUrl?.let {
            ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(it))
        }
        val audioMediaSource = audioUrl?.let {
            ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(it))
        }

        val mediaSources = listOfNotNull(videoMediaSource, audioMediaSource)
        mMediaSource = MergingMediaSource(*mediaSources.toTypedArray())
    }

    @OptIn(UnstableApi::class)
    override fun prepare() {
        prepareSource(preload = false)
    }

    override fun prepareForNext() {
        prepareSource(preload = true)
    }

    private fun prepareSource(preload: Boolean) {
        clearTail()
        firstFrameRendered = false
        loadControl.preparingOnly = preload
        mPlayer?.playWhenReady = false
        mPlayer?.setMediaSource(requireNotNull(mMediaSource))
        mPlayer?.prepare()
    }

    override val isReady: Boolean
        get() = mPlayer?.playbackState == Player.STATE_READY

    override fun start() {
        countdownFrame = null
        hidePreload = false
        loadControl.preparingOnly = false
        mPlayer?.play()
    }

    override fun pause() {
        mPlayer?.pause()
    }

    override fun stop() {
        reset()
    }

    override fun reset() {
        clearTail()
        countdownFrame = null
        hidePreload = false
        firstFrameRendered = false
        loadControl.preparingOnly = false
        mPlayer?.playWhenReady = false
        mPlayer?.stop()
        mPlayer?.clearMediaItems()
        mMediaSource = null
    }

    override val isPlaying: Boolean
        get() = mPlayer?.isPlaying == true

    override fun seekTo(time: Long) {
        clearTail()
        mPlayer?.seekTo(time)
    }

    override fun release() {
        clearTail()
        countdownFrame = null
        outputSurface = null
        loadControl.preparingOnly = false
        mMediaSource = null
        mPlayer?.removeListener(this)
        mPlayer?.release()
        mPlayer = null
    }

    override val currentPosition: Long
        get() = mPlayer?.currentPosition ?: 0
    override val duration: Long
        get() = mPlayer?.duration ?: 0
    override val bufferedPercentage: Int
        get() = mPlayer?.bufferedPercentage ?: 0

    override fun setOptions() {
        // Preparation is never an instruction to play. Only start() opens that gate.
    }

    override var speed: Float
        get() = mPlayer?.playbackParameters?.speed ?: 1f
        set(value) {
            mPlayer?.setPlaybackSpeed(value)
        }
    override val tcpSpeed: Long
        get() = 0L

    override fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
            Player.STATE_IDLE -> {}
            Player.STATE_BUFFERING -> mPlayerEventListener?.onBuffering()
            Player.STATE_READY -> mPlayerEventListener?.onReady()
            Player.STATE_ENDED -> mPlayerEventListener?.onEnd()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) {
            mPlayerEventListener?.onPlay()
        } else {
            mPlayerEventListener?.onPause()
        }
    }

    override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) {
        mPlayerEventListener?.onSeekBack(seekBackIncrementMs)
    }

    override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) {
        mPlayerEventListener?.onSeekForward(seekForwardIncrementMs)
    }

    override val debugInfo: String
        get() {
            return """
                player: ${androidx.media3.common.MediaLibraryInfo.VERSION_SLASHY}
                time: ${currentPosition.formatMinSec()} / ${duration.formatMinSec()}
                buffered: $bufferedPercentage%
                resolution: ${mPlayer?.videoSize?.width} x ${mPlayer?.videoSize?.height}
                audio: ${mPlayer?.audioFormat?.bitrate ?: 0} kbps
                video codec: ${mPlayer?.videoFormat?.sampleMimeType ?: "null"}
                audio codec: ${mPlayer?.audioFormat?.sampleMimeType ?: "null"} (${getAudioRendererName()})
            """.trimIndent()
        }

    private fun getAudioRendererName(): String {
        val rendererCount = mPlayer?.rendererCount ?: return "UnknownRenderer"
        for (i in 0 until rendererCount) {
            val renderer = mPlayer!!.getRenderer(i)
            if (renderer.trackType == C.TRACK_TYPE_AUDIO && renderer.state == Renderer.STATE_STARTED) {
                return renderer.name
            }
        }
        return "UnknownRenderer"
    }

    override val videoWidth: Int
        get() = mPlayer?.videoSize?.width ?: 0
    override val videoHeight: Int
        get() = mPlayer?.videoSize?.height ?: 0

    override fun onRenderedFirstFrame() {
        firstFrameRendered = true
    }

    override fun onPlayerError(error: PlaybackException) {
        mPlayerEventListener?.onError(error)
    }
}
