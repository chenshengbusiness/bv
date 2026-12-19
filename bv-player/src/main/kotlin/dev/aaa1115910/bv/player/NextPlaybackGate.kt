package dev.aaa1115910.bv.player

/** Main-thread gate. A new ticket invalidates callbacks belonging to earlier preparations. */
class NextPlaybackGate {
    private var generation = 0L
    private var active = false
    private var ready = false
    private var deadlineMs = 0L

    fun begin(nowMs: Long, delayMs: Long = 5_000): Long {
        generation++
        active = true
        ready = false
        deadlineMs = nowMs + delayMs
        return generation
    }

    fun isCurrent(ticket: Long): Boolean = active && ticket == generation

    fun markReady(ticket: Long, value: Boolean) {
        if (isCurrent(ticket)) ready = value
    }

    // 已到时但仍在缓冲时返回 0，未处于连播准备阶段时返回 null。
    fun remainingDelayMs(nowMs: Long): Long? =
        if (active) (deadlineMs - nowMs).coerceAtLeast(0) else null

    fun remainingSeconds(nowMs: Long): Int =
        (((remainingDelayMs(nowMs) ?: 0L) + 999) / 1_000).toInt()

    fun takeStart(ticket: Long, nowMs: Long): Boolean {
        if (!isCurrent(ticket) || !ready || nowMs < deadlineMs) return false
        active = false
        return true
    }

    fun cancel() {
        generation++
        active = false
        ready = false
    }
}
