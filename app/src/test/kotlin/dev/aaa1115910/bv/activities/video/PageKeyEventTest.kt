package dev.aaa1115910.bv.activities.video

import android.view.KeyEvent
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageKeyEventTest {
    @Test
    fun confirmationHeldAcrossNavigationIsConsumed() {
        assertTrue(isPreviousPageConfirmation(KeyEvent.KEYCODE_DPAD_CENTER, 90, 100))
        assertTrue(isPreviousPageConfirmation(KeyEvent.KEYCODE_ENTER, 90, 100))
    }

    @Test
    fun newPressAndBackAreDeliveredWithoutDelay() {
        assertFalse(isPreviousPageConfirmation(KeyEvent.KEYCODE_DPAD_CENTER, 100, 100))
        assertFalse(isPreviousPageConfirmation(KeyEvent.KEYCODE_ENTER, 101, 100))
        assertFalse(isPreviousPageConfirmation(KeyEvent.KEYCODE_BACK, 90, 100))
    }
}
