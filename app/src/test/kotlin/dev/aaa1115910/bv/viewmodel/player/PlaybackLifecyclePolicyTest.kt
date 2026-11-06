package dev.aaa1115910.bv.viewmodel.player

import dev.aaa1115910.bv.ui.state.PlayerUiState
import dev.aaa1115910.bv.ui.state.acceptsResourcesFrom
import dev.aaa1115910.bv.ui.state.canChangeMediaProfile
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackLifecyclePolicyTest {
    @Test
    fun qualitySwitchKeepsResourcesForTheSameVideo() {
        val request = PlayerUiState(aid = 1, cid = 2, mediaGeneration = 5)
        val switchedQuality = request.copy(mediaGeneration = 6)
        assertTrue(switchedQuality.acceptsResourcesFrom(request))
    }

    @Test
    fun nextVideoOrPreparationRejectsPreviousResources() {
        val request = PlayerUiState(aid = 1, cid = 2)
        assertFalse(request.copy(aid = 2).acceptsResourcesFrom(request))
        assertFalse(request.copy(cid = 3).acceptsResourcesFrom(request))
        assertFalse(request.copy(preparingNext = true).acceptsResourcesFrom(request))
    }

    @Test
    fun failedOrUncommittedSourceCannotBeStartedThroughQualityMenu() {
        val state = PlayerUiState(aid = 1, cid = 2)
        assertFalse(state.canChangeMediaProfile(hasStartedCurrentSource = false))
        assertFalse(state.copy(preparingNext = true).canChangeMediaProfile(hasStartedCurrentSource = true))
        assertTrue(state.canChangeMediaProfile(hasStartedCurrentSource = true))
    }
}
