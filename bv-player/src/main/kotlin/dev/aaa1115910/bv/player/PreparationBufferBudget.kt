package dev.aaa1115910.bv.player

/** Limits only paused next-item preparation; normal playback uses its own LoadControl. */
class PreparationBufferBudget {
    fun canLoad(preparing: Boolean, bufferedDurationUs: Long, allocatedBytes: Int): Boolean =
        !preparing || (bufferedDurationUs < 5_000_000L && allocatedBytes < MAX_BYTES)

    companion object {
        const val MAX_BYTES = 12 * 1024 * 1024
    }
}
