package dev.aaa1115910.bv.viewmodel.video

/** 同一详情页可多次刷新，但自动跳转只能发生一次。 */
internal class VideoDetailNavigation(private val directlyPlay: Boolean) {
    enum class Action { Display, Play, Season, Ignore }

    private var navigated = false

    @Synchronized
    fun onDetail(redirectToEp: Boolean, playable: Boolean = true): Action {
        if (navigated) return Action.Ignore
        if (!redirectToEp && !directlyPlay) return Action.Display
        navigated = redirectToEp || playable
        return if (redirectToEp) Action.Season else Action.Play
    }
}
