package app.sniff.capture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatGateTest {
    private val clock = FakeClock()

    @Test fun firstPassesSecondWaits() {
        val gate = RepeatGate(cooldownMs = 1000, clock = clock)
        assertTrue(gate.tryPass("a"))
        assertFalse(gate.tryPass("a"))
        assertTrue(gate.isCoolingDown("a"))
        clock.now += 1000
        assertFalse(gate.isCoolingDown("a"))
        assertTrue(gate.tryPass("a"))
    }

    @Test fun blockedAttemptDoesNotExtendThePause() {
        val gate = RepeatGate(cooldownMs = 1000, clock = clock)
        gate.tryPass("a")
        clock.now += 600
        assertFalse(gate.tryPass("a"))
        clock.now += 400
        assertTrue(gate.tryPass("a"))
    }

    @Test fun oldestEvictedOverCapacity() {
        val gate = RepeatGate(cooldownMs = 1000, clock = clock, maxEntries = 2)
        gate.tryPass("a")
        gate.tryPass("b")
        gate.tryPass("c")
        assertTrue(gate.tryPass("a"))
        assertFalse(gate.tryPass("c"))
    }

    @Test fun pauseLengthIsPerCall() {
        val gate = RepeatGate(cooldownMs = 1000, clock = clock)
        assertTrue(gate.tryPass("a", pauseMs = 100))
        clock.now += 99
        assertFalse(gate.tryPass("a"))
        clock.now += 1
        assertTrue(gate.tryPass("a"))
        assertTrue(gate.isCoolingDown("a"))
        clock.now += 999
        assertTrue(gate.isCoolingDown("a"))
    }

    @Test fun markReplacesAHoldWithTheOutcomePause() {
        val gate = RepeatGate(cooldownMs = 1000, clock = clock)
        gate.tryPass("a", pauseMs = 60_000)
        gate.mark("a", pauseMs = 30)
        clock.now += 30
        assertTrue(gate.tryPass("a"))
        gate.mark("b")
        clock.now += 999
        assertFalse(gate.tryPass("b"))
    }

    @Test fun markStartsThePause() {
        val gate = RepeatGate(cooldownMs = 1000, clock = clock)
        gate.mark("x")
        assertFalse(gate.tryPass("x"))
    }
}
