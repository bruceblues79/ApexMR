package com.apexmr.centripetal.ride

import com.apexmr.centripetal.practice.BASE_GRIP_WIDTH
import com.apexmr.centripetal.practice.BrakeContact
import com.apexmr.centripetal.practice.BenchTrace
import com.apexmr.centripetal.practice.GRIP_SAMPLE_MAX_AGE_NS
import com.apexmr.centripetal.practice.HandFrame
import com.apexmr.centripetal.practice.HandInput
import com.apexmr.centripetal.practice.HandReason
import com.apexmr.centripetal.practice.HandSide
import com.apexmr.centripetal.practice.HandState
import com.apexmr.centripetal.practice.Meters
import com.apexmr.centripetal.practice.MotoGeometry
import com.apexmr.centripetal.practice.MotoPose
import com.apexmr.centripetal.practice.Node
import com.apexmr.centripetal.practice.ThrottleTravel
import com.apexmr.centripetal.practice.ThrottleZeroEvent
import com.apexmr.centripetal.practice.leverContact
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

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

    @Test fun zeroBrakeHoldExpiresEvenIfTheLastHandFrameIsStillFresh() {
        val geometry = MotoGeometry(BASE_GRIP_WIDTH)
        val pose = MotoPose()
        val rod = geometry.leverContact(HandSide.RIGHT, pose, 0f)
        fun hand(side: HandSide, index: Float, finger: Meters?) = HandInput(
            geometry.position(if (side == HandSide.LEFT) Node.LEFT_GRIP else Node.RIGHT_GRIP, pose),
            Meters(y = 1f), (3 * .94f + index) / 4, index, finger, leastFingerCurl = index,
        )
        fun frame(ms: Long, index: Float, finger: Meters) = (ms * 1_000_000L).let { ns ->
            HandFrame(ns, ns, hand(HandSide.LEFT, .94f, null), hand(HandSide.RIGHT, index, finger))
        }
        val grip = ObservedGrip(geometry, preferLeftDirection = true, requireGripBeforeBrake = true,
            recenterThrottleOnRelease = true, relativeDirection = true, fistReleaseBrake = true,
            retainGripInWorkspace = true)
        val window = ObservationWindow(1, 0, 0, true)
        fun publish(frame: HandFrame, now: Long = frame.receivedNs) =
            grip.publish(frame, now, window, displayedBrakePose = pose)

        publish(frame(10, .94f, rod + Meters(y = .10f)))
        assertEquals(HandState.LEVER, publish(frame(20, .35f, rod)).output.right.state)
        assertTrue(publish(frame(30, .70f, rod)).output.brake > 0f)
        assertEquals(0f, publish(frame(40, .38f, rod)).output.brake, 0f)
        val offRod = rod + Meters(y = .055f)
        publish(frame(50, .52f, offRod))
        publish(frame(98, .52f, offRod))
        val last = frame(146, .52f, offRod)
        val held = publish(last)
        assertEquals(BrakeContact.ZERO_HOLD, held.output.right.brakeContact)
        val deadline = 150_000_000L
        assertSame(held, publish(last, deadline - 1))
        assertEquals(ObservationReason.OK, qualifyObservedInput(held, deadline - 1, window).brakeReason)
        val expired = qualifyObservedInput(held, deadline, window)
        assertEquals(ObservationReason.NOT_ON_BRAKE, expired.brakeReason)
        assertEquals(0.0, expired.brake, 0.0)
        assertEquals(0.0, expired.throttle, 0.0)
        assertTrue(expired.direction)
        assertEquals(HandState.FREE, publish(last, deadline).output.right.state)
        val returned = publish(frame(160, .94f, offRod)).output
        assertEquals(HandState.GRIP, returned.right.state)
        assertEquals(ThrottleZeroEvent.BRAKE_REGRIP, returned.throttleZeroEvent)
        assertEquals(0f, returned.throttle, 0f)
    }

    @Test fun parkedRegripUsesVisiblePoseOnFirstAcquisitionWithoutOverridingHeldSteering() {
        val fixture = ParkedFixture()
        fixture.moveBars()
        fixture.publish()
        val old = fixture.publish(MotoPose())
        assertEquals(HandReason.FAR, old.output.left.reason)
        assertTrue(checkNotNull(old.output.left.residual) > .048f)

        val visible = MotoPose(roll = .04f, steer = .02f)
        val acquired = fixture.publish(visible, parkedPose = visible)
        assertEquals(HandReason.ACQUIRED, acquired.output.left.reason)
        assertEquals(0f, checkNotNull(acquired.output.left.residual), .00001f)
        assertEquals(visible, acquired.output.pose)

        val stillHeld = fixture.publish(visible, parkedPose = MotoPose())
        assertEquals(HandReason.FOLLOWING, stillHeld.output.left.reason)
        assertNull(stillHeld.output.reacquisitionPose)
        assertEquals(visible.roll, stillHeld.output.pose.roll, .00001f)
    }

    @Test fun freePracticeResetLearnsNewZeroAtTheVisibleGripWithoutUsingOldWristAngle() {
        val fixture = ParkedFixture(recenterThrottle = true)
        fixture.moveBars()
        val prior = fixture.publish(MotoPose(roll = .36f, steer = .18f), twist = .35f)
        fixture.reset()
        assertNeutral(ObservationReason.BEFORE_RESET, fixture.qualify(prior))
        val visible = MotoPose()
        val held = fixture.publish(visible, twist = .35f, parkedPose = visible)
        assertNeutral(ObservationReason.NEED_RELEASE, fixture.qualify(held))
        fixture.publish(visible, curl = 0f, parkedPose = visible)
        repeat(5) {
            val oldZero = fixture.publish(visible, parkedPose = visible)
            assertTrue(fixture.qualify(oldZero).direction)
            assertEquals(ObservationReason.NEED_RESET_ZERO, fixture.qualify(oldZero).throttleReason)
            assertEquals(0f, oldZero.output.throttle, 0f)
        }
        repeat(4) { fixture.publish(visible, curl = 0f, parkedPose = visible) }
        val regrip = fixture.publish(visible, twist = -.78f, parkedPose = visible)
        assertEquals(HandReason.ACQUIRED, regrip.output.right.reason)
        assertEquals(0f, checkNotNull(regrip.output.right.residual), .00001f)
        assertEquals(RideHandFeedback.SETTLING, fixture.qualify(regrip).rightFeedback)
        assertEquals(0.0, fixture.qualify(regrip).throttle, 0.0)
        repeat(2) {
            val settling = fixture.publish(visible, twist = -.78f, parkedPose = visible)
            assertEquals(ObservationReason.NEED_RESET_ZERO, fixture.qualify(settling).throttleReason)
            assertEquals(0f, settling.output.throttle, 0f)
        }
        val newZero = fixture.publish(visible, twist = -.78f, parkedPose = visible)
        assertEquals(ThrottleZeroEvent.RECENTERED, newZero.output.throttleZeroEvent)
        assertEquals(-.78f, checkNotNull(newZero.output.throttleZeroRad), .00001f)
        assertEquals(ObservationReason.OK, fixture.qualify(newZero).throttleReason)
        assertEquals(0.0, fixture.qualify(newZero).throttle, 0.0)
        val gas = fixture.publish(visible, twist = -.52f, parkedPose = visible)
        assertTrue(fixture.qualify(gas).throttle > .1)
        assertNeutral(ObservationReason.STALE, fixture.qualify(gas, GRIP_SAMPLE_MAX_AGE_NS + 1))
    }

    @Test fun freePracticeResetNeedsFreshReleaseEvenWithoutAnyPreviousZero() {
        val fixture = ParkedFixture(recenterThrottle = true)
        val pose = MotoPose()
        fixture.reset()
        repeat(4) { fixture.publish(pose, curl = 0f) }
        fixture.publish()
        repeat(5) {
            val gripAfterTrackingLoss = fixture.publish(pose, twist = .30f)
            assertEquals(ObservationReason.NEED_RESET_ZERO, fixture.qualify(gripAfterTrackingLoss).throttleReason)
            assertNull(gripAfterTrackingLoss.output.throttleZeroRad)
        }
        repeat(4) { fixture.publish(pose, curl = 0f) }
        val calibrated = (1..4).map { fixture.publish(pose, twist = .30f) }.last()
        assertEquals(ThrottleZeroEvent.RECENTERED, calibrated.output.throttleZeroEvent)
        assertEquals(ObservationReason.OK, fixture.qualify(calibrated).throttleReason)
        assertEquals(0.0, fixture.qualify(calibrated).throttle, 0.0)
    }

    @Test fun deliberateReleaseRebasesOnlyAfterWristSettlesAndThenAllowsProportionalThrottle() {
        val fixture = ParkedFixture(recenterThrottle = true)
        val pose = MotoPose()
        assertEquals(ThrottleZeroEvent.INITIAL, fixture.publish(pose).output.throttleZeroEvent)
        repeat(4) {
            val open = fixture.publish(pose, curl = .10f)
            assertFalse(fixture.qualify(open).direction)
            assertEquals(0.0, fixture.qualify(open).throttle, 0.0)
        }
        for (angle in listOf(.31f, .36f, .43f, .49f, .45f, .40f)) {
            val moving = fixture.publish(pose, twist = angle)
            assertEquals(ThrottleZeroEvent.SETTLING, moving.output.throttleZeroEvent)
            assertTrue(fixture.qualify(moving).direction)
            assertEquals(0.0, fixture.qualify(moving).throttle, 0.0)
        }
        repeat(2) {
            val settling = fixture.publish(pose, twist = .40f)
            assertEquals(ThrottleZeroEvent.SETTLING, settling.output.throttleZeroEvent)
        }
        val zero = fixture.publish(pose, twist = .40f)
        assertEquals(ThrottleZeroEvent.RECENTERED, zero.output.throttleZeroEvent)
        assertEquals(.40f, checkNotNull(zero.output.throttleZeroRad), .00001f)
        assertEquals(0.0, fixture.qualify(zero).throttle, 0.0)
        val light = fixture.qualify(fixture.publish(pose, twist = .58f)).throttle
        val full = fixture.qualify(fixture.publish(pose, twist = .88f)).throttle
        assertTrue(light in .1.. .8)
        assertEquals(1.0, full, .00001)
    }

    @Test fun dropoutAndSingleOpenSampleDoNotTurnATwistedGripIntoZero() {
        val fixture = ParkedFixture(recenterThrottle = true)
        val pose = MotoPose()
        fixture.publish(pose)
        assertTrue(fixture.qualify(fixture.publish(pose, twist = .35f)).throttle > .1)
        for (missing in listOf(true, false)) {
            val lost = if (missing) fixture.publish() else fixture.publish(pose, curl = .1f)
            assertEquals(0.0, fixture.qualify(lost).throttle, 0.0)
            repeat(5) {
                val regrip = fixture.publish(pose, twist = .35f)
                assertEquals(ObservationReason.NEED_ZERO, fixture.qualify(regrip).throttleReason)
                assertEquals(0.0, fixture.qualify(regrip).throttle, 0.0)
                assertEquals(0f, checkNotNull(regrip.output.throttleZeroRad), .00001f)
            }
        }
    }

    @Test fun freePracticeShortensFullTravelWithoutChangingZeroOrFineControl() {
        val standard = ParkedFixture(recenterThrottle = true)
        val shorter = ParkedFixture(recenterThrottle = true, throttleTravel = ThrottleTravel.FREE_PRACTICE)
        val pose = MotoPose()
        val wristAtGrip = .60f
        fun demand(fixture: ParkedFixture, offset: Float) =
            fixture.qualify(fixture.publish(pose, twist = wristAtGrip + offset)).throttle
        for (fixture in listOf(standard, shorter)) {
            repeat(4) { fixture.publish(pose, curl = .15f) }
            repeat(4) { assertEquals(0.0, demand(fixture, 0f), 0.0) }
        }
        assertEquals(demand(standard, .11f), demand(shorter, .11f), .00001)
        assertTrue(demand(shorter, .175f) in .33.. .35)
        assertTrue(demand(shorter, .30f) in .9.. .92)
        assertTrue(demand(standard, .40f) < .9)
        assertEquals(1.0, demand(shorter, .32f), .00001)
        assertEquals(1.0, demand(shorter, .60f), .00001)
        assertEquals(0.0, demand(shorter, 0f), 0.0)
    }

    private class ParkedFixture(
        recenterThrottle: Boolean = false, throttleTravel: ThrottleTravel = ThrottleTravel.STANDARD,
    ) {
        private val geometry = MotoGeometry(BASE_GRIP_WIDTH)
        private val control = ObservedGrip(geometry, preferLeftDirection = true,
            recenterThrottleOnRelease = recenterThrottle, throttleTravel = throttleTravel)
        private var window = ObservationWindow(1, 0, 0, true)
        private var now = 0L

        fun publish(pose: MotoPose? = null, twist: Float = 0f, curl: Float = .84f,
                    parkedPose: MotoPose? = null): ControlSample {
            now += 2 * OBS_TICK_NS
            fun hand(side: HandSide, angle: Float) = pose?.let {
                HandInput(geometry.position(side.grip, it),
                    geometry.direction(side.grip, Meters(y = cos(angle), z = sin(angle)), it),
                    curl, .78f, null, false)
            }
            return control.publish(HandFrame(now, now, hand(HandSide.LEFT, 0f), hand(HandSide.RIGHT, twist)),
                now, window, parkedPose)
        }

        fun moveBars() {
            repeat(31) { i -> publish(MotoPose(roll = i * .012f, steer = i * .006f)) }
        }

        fun reset() { window = window.copy(epoch = 1, openedNs = now) }

        fun qualify(sample: ControlSample, age: Long = 0) = qualifyObservedInput(sample, now + age, window)
    }
}
