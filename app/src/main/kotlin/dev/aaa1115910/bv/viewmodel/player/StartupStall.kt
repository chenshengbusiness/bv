package dev.aaa1115910.bv.viewmodel.player

/** Sample once per second, only before the first READY event. */
internal class StartupStall {
    enum class Action { Wait, Retry, Timeout }

    private var highWaterMs = 0L
    private var idleSeconds = 0
    private var retried = false

    fun sample(bufferedMs: Long): Action {
        if (bufferedMs > highWaterMs) {
            highWaterMs = bufferedMs
            idleSeconds = 0
            return Action.Wait
        }
        if (++idleSeconds < 12) return Action.Wait
        if (retried) return Action.Timeout
        retried = true
        idleSeconds = 0
        highWaterMs = 0
        return Action.Retry
    }
}

internal fun alternateStreamUrl(current: String, urls: List<String>): String {
    val alternatives = urls.filter { it.isNotBlank() && it != current }
    fun host(url: String) = url.substringAfter("://").substringBefore('/')
    return alternatives.firstOrNull { host(it) != host(current) } ?: alternatives.firstOrNull() ?: current
}
