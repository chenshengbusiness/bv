package dev.aaa1115910.bv.viewmodel.video

import dev.aaa1115910.bv.viewmodel.video.VideoDetailNavigation.Action
import kotlin.test.assertEquals
import kotlin.test.Test

class VideoDetailNavigationTest {
    @Test
    fun detailPageKeepsDisplayingRefreshes() {
        val navigation = VideoDetailNavigation(directlyPlay = false)
        repeat(3) { assertEquals(Action.Display, navigation.onDetail(redirectToEp = false)) }
    }

    @Test
    fun cachedAndRefreshedDetailLaunchOnlyOnePlayer() {
        val navigation = VideoDetailNavigation(directlyPlay = true)
        assertEquals(Action.Play, navigation.onDetail(redirectToEp = false))
        assertEquals(Action.Ignore, navigation.onDetail(redirectToEp = false))
        assertEquals(Action.Ignore, navigation.onDetail(redirectToEp = true))
    }

    @Test
    fun seasonRedirectTakesPriorityAndCannotReopenPlayer() {
        val navigation = VideoDetailNavigation(directlyPlay = true)
        assertEquals(Action.Season, navigation.onDetail(redirectToEp = true))
        assertEquals(Action.Ignore, navigation.onDetail(redirectToEp = true))
        assertEquals(Action.Ignore, navigation.onDetail(redirectToEp = false))
    }

    @Test
    fun missingCidDoesNotConsumeTheLaunch() {
        val navigation = VideoDetailNavigation(directlyPlay = true)
        navigation.onDetail(redirectToEp = false, playable = false)
        assertEquals(Action.Play, navigation.onDetail(redirectToEp = false))
    }
}
