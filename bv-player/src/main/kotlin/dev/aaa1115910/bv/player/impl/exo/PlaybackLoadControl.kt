package dev.aaa1115910.bv.player.impl.exo

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator
import dev.aaa1115910.bv.player.PreparationBufferBudget

// Kotlin 接口委托会漏掉 Media3 的 Java 默认方法。继承具体实现以保留播放器生命周期和回退缓冲逻辑。
@UnstableApi
internal class PlaybackLoadControl(dynamic: Boolean) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    if (dynamic) 15_000 else DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
    if (dynamic) 45_000 else DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
    2_500, 5_000, 24 * 1024 * 1024, false, 0, false
) {
    @Volatile var preparingOnly = false
    private val budget = PreparationBufferBudget()

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean =
        budget.canLoad(preparingOnly, parameters.bufferedDurationUs, allocator.totalBytesAllocated) &&
            super.shouldContinueLoading(parameters)

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean =
        super.shouldStartPlayback(parameters) ||
            budget.readyAtLimit(preparingOnly, parameters.bufferedDurationUs, allocator.totalBytesAllocated)
}
