package dev.aaa1115910.bv.player

/** Limits only paused next-item preparation; normal playback uses its own LoadControl. */
class PreparationBufferBudget {
    fun canLoad(preparing: Boolean, bufferedDurationUs: Long, allocatedBytes: Int): Boolean =
        !preparing || (bufferedDurationUs < MAX_DURATION_US && allocatedBytes < MAX_BYTES)

    // 倍速或高码率时，常规起播阈值可能高于预缓冲上限，不能再等待已停止加载的数据。
    fun readyAtLimit(preparing: Boolean, bufferedDurationUs: Long, allocatedBytes: Int): Boolean =
        bufferedDurationUs > 0 && !canLoad(preparing, bufferedDurationUs, allocatedBytes)

    companion object {
        private const val MAX_DURATION_US = 5_000_000L
        const val MAX_BYTES = 12 * 1024 * 1024
    }
}
