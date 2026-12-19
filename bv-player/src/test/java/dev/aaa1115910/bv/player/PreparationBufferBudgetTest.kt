package dev.aaa1115910.bv.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreparationBufferBudgetTest {
    @Test
    fun preparingStopsAtFiveSecondsOrTwelveMiB() {
        val budget = PreparationBufferBudget()
        assertTrue(budget.canLoad(true, 4_999_999, 1024))
        assertFalse(budget.canLoad(true, 5_000_000, 1024))
        assertFalse(budget.canLoad(true, 1_000_000, 12 * 1024 * 1024))
    }

    @Test
    fun allowReadinessAtEitherLimitOnlyWithBufferedMedia() {
        val budget = PreparationBufferBudget()
        assertTrue(budget.readyAtLimit(true, 5_000_000, 1024))
        assertTrue(budget.readyAtLimit(true, 1_000_000, PreparationBufferBudget.MAX_BYTES))
        assertFalse(budget.readyAtLimit(true, 0, PreparationBufferBudget.MAX_BYTES))
        assertFalse(budget.readyAtLimit(true, 4_999_999, 1024))
        assertFalse(budget.readyAtLimit(false, 5_000_000, PreparationBufferBudget.MAX_BYTES))
    }

    @Test
    fun playingLeavesControlToNormalLoadControl() {
        val budget = PreparationBufferBudget()
        assertTrue(budget.canLoad(false, 120_000_000, 64 * 1024 * 1024))
    }
}
