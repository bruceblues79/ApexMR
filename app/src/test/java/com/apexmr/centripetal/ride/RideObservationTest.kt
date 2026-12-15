package com.apexmr.centripetal.ride

import com.apexmr.centripetal.practice.BASE_GRIP_WIDTH
import com.apexmr.centripetal.practice.BenchTrace
import com.apexmr.centripetal.practice.GRIP_SAMPLE_MAX_AGE_NS
import com.apexmr.centripetal.practice.MotoGeometry
import org.junit.Assert.*
import org.junit.Test

class RideObservationTest {
    private data class Row(val probe: ObservationProbe, val input: ObservedInput, val now: Long,
                           val window: ObservationWindow)

    private val trace by lazy {
        val fixture = FaultFixture()
        val control = ObservedGrip(MotoGeometry(BASE_GRIP_WIDTH))
        (1L..1660L).map { tick ->
            val now = tick * OBS_TICK_NS
            val window = ObservationWindow(1, if (tick >= 1650) 1 else 0,
                if (tick >= 1650) 1650 * OBS_TICK_NS else 0, tick !in 1560..1650)
            val probe = fixture.sample(tick, now, window, control)
            Row(probe, qualifyObservedInput(probe.sample, now, window), now, window)
        }
    }

    private fun row(label: String) = trace.first { it.probe.label == label }
    private fun input(label: String) = row(label).input

    private fun assertNeutral(reason: ObservationReason, input: ObservedInput) {
        assertEquals(reason, input.directionReason)
        assertEquals(reason, input.throttleReason)
        assertEquals(reason, input.brakeReason)
        assertFalse(input.direction)
        assertEquals(0.0, input.throttle, 0.0)
        assertEquals(0.0, input.brake, 0.0)
        assertEquals(0.0, input.steer, 0.0)
        assertEquals(0.0, input.lean, 0.0)
    }

    @Test fun missingRightClearsBrakeAndThrottleOnTheirFirstProcessingStep() {
        assertTrue(input("brake_only").brake > .1)
        assertFalse(input("brake_only").direction)
        assertNeutral(ObservationReason.RIGHT_MISSING, input("INJECT_RIGHT_MISSING_BRAKING"))
        assertTrue(input("GAS_BEFORE_LOSS").throttle > .1)
        val missing = input("INJECT_RIGHT_MISSING_THROTTLE")
        assertTrue(missing.direction)
        assertEquals(ObservationReason.RIGHT_MISSING, missing.throttleReason)
        assertEquals(ObservationReason.RIGHT_MISSING, missing.brakeReason)
        assertEquals(0.0, missing.throttle, 0.0)
        assertEquals(0.0, missing.brake, 0.0)
    }

    @Test fun ageAndResetRejectEvenNonzeroAndRetaggedSamples() {
        for ((label, reason) in listOf(
            "INJECT_STALE_GAS" to ObservationReason.STALE,
            "INJECT_STALE_BRAKE" to ObservationReason.STALE,
            "INJECT_PRIOR_EPOCH_GAS" to ObservationReason.BEFORE_RESET,
            "INJECT_PRE_RESET_RETAGGED_BRAKE" to ObservationReason.BEFORE_RESET,
        )) {
            val row = row(label)
            val published = checkNotNull(row.probe.sample).output
            assertTrue(label, maxOf(published.throttle, published.brake) > .1f)
            assertNeutral(reason, row.input)
        }
        val fresh = row("GAS_AFTER_RESET")
        assertNeutral(ObservationReason.WRONG_GENERATION,
            qualifyObservedInput(fresh.probe.sample, fresh.now, fresh.window.copy(generation = 2)))
    }

    @Test fun resetRequiresReleaseThenRegripAndThrottleZero() {
        assertNeutral(ObservationReason.NEED_RELEASE, input("HELD_THROUGH_RESET"))
        assertFalse(input("OPEN_AFTER_RESET").direction)
        val twisted = input("REGRIP_TWISTED_AFTER_RESET")
        assertTrue(twisted.direction)
        assertEquals(ObservationReason.NEED_ZERO, twisted.throttleReason)
        assertEquals(0.0, twisted.throttle, 0.0)
        assertEquals(0.0, twisted.brake, 0.0)
        assertEquals(ObservationReason.OK, input("ZERO_AFTER_RESET").throttleReason)
        assertEquals(0.0, input("ZERO_AFTER_RESET").throttle, 0.0)
        assertTrue(input("GAS_AFTER_RESET").throttle > .1)
    }

    @Test fun resetCannotLearnAReplacementZeroFromTheFirstPostCrashGrip() {
        val control = ObservedGrip(MotoGeometry(BASE_GRIP_WIDTH))
        val frame = BenchTrace.steps.first { it.label == "brake_gas" }.frame
        val reset = ObservationWindow(1, 1, 10 * OBS_TICK_NS, true)
        val release = 11 * OBS_TICK_NS
        control.publish(frame.copy(sourceTime = release, receivedNs = release,
            left = null, right = frame.right?.copy(curl = 0f)), release, reset)
        val now = 12 * OBS_TICK_NS
        val sample = control.publish(frame.copy(sourceTime = now, receivedNs = now), now, reset)
        val result = qualifyObservedInput(sample, now, reset)
        assertTrue(result.direction)
        assertEquals(ObservationReason.NO_ZERO_REFERENCE, result.throttleReason)
        assertEquals(0.0, result.throttle, 0.0)
    }

    @Test fun heldSampleExpiresFromItsReceiptEvenIfThePublisherIsStillActive() {
        val row = row("GAS_AFTER_RESET")
        assertTrue(row.input.throttle > .1)
        val sample = checkNotNull(row.probe.sample)
        val end = checkNotNull(sample.receivedNs) + GRIP_SAMPLE_MAX_AGE_NS
        assertEquals(ObservationReason.OK, qualifyObservedInput(sample, end, row.window).throttleReason)
        assertNeutral(ObservationReason.STALE, qualifyObservedInput(sample.copy(publishedNs = end),
            end + 1, row.window))
    }
}
