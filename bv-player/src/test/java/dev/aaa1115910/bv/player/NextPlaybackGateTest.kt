package dev.aaa1115910.bv.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NextPlaybackGateTest {
    @Test
    fun readyMediaStillWaitsFiveSeconds() {
        val gate = NextPlaybackGate()
        val ticket = gate.begin(1_000)
        gate.markReady(ticket, true)
        assertEquals(5, gate.remainingSeconds(1_000))
        assertEquals(1, gate.remainingSeconds(5_999))
        assertFalse(gate.takeStart(ticket, 5_999))
        assertTrue(gate.takeStart(ticket, 6_000))
        assertFalse(gate.takeStart(ticket, 7_000))
    }

    @Test
    fun latePreparationDoesNotRestartCountdown() {
        val gate = NextPlaybackGate()
        val ticket = gate.begin(0)
        assertEquals(0, gate.remainingSeconds(8_000))
        assertFalse(gate.takeStart(ticket, 8_000))
        gate.markReady(ticket, true)
        assertTrue(gate.takeStart(ticket, 8_001))
    }

    @Test
    fun bufferingAgainClosesReadinessGate() {
        val gate = NextPlaybackGate()
        val ticket = gate.begin(0)
        gate.markReady(ticket, true)
        gate.markReady(ticket, false)
        assertFalse(gate.takeStart(ticket, 5_000))
        gate.markReady(ticket, true)
        assertTrue(gate.takeStart(ticket, 5_001))
    }

    @Test
    fun cancellationRejectsStaleReadinessAndStart() {
        val gate = NextPlaybackGate()
        val stale = gate.begin(0)
        gate.cancel()
        gate.markReady(stale, true)
        assertFalse(gate.isCurrent(stale))
        assertFalse(gate.takeStart(stale, 9_000))
        val current = gate.begin(10_000)
        gate.markReady(stale, true)
        assertFalse(gate.takeStart(current, 20_000))
        gate.markReady(current, true)
        assertTrue(gate.takeStart(current, 20_000))
    }
}
