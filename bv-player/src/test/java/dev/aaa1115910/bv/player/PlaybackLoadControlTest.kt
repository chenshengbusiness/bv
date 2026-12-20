package dev.aaa1115910.bv.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import dev.aaa1115910.bv.player.impl.exo.PlaybackLoadControl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@UnstableApi
class PlaybackLoadControlTest {
    @Test
    fun playerCanReadBackBufferBeforePreparation() {
        for (dynamic in listOf(true, false)) {
            val control: LoadControl = PlaybackLoadControl(dynamic)
            val id = PlayerId.UNSET
            assertEquals(0L, control.getBackBufferDurationUs(id))
            assertFalse(control.retainBackBufferFromKeyframe(id))
            control.onPrepared(id)
            control.onStopped(id)
            control.onReleased(id)
        }
    }
}
