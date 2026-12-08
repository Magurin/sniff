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

    @Test fun markStartsThePause() {
        val gate = RepeatGate(cooldownMs = 1000, clock = clock)
        gate.mark("x")
        assertFalse(gate.tryPass("x"))
    }
}
