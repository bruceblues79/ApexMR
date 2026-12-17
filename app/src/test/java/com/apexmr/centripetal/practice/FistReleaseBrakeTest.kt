package com.apexmr.centripetal.practice

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FistReleaseBrakeTest {
    private val geometry = MotoGeometry(BASE_GRIP_WIDTH)
    private val pose = MotoPose()
    private val palm = geometry.position(Node.RIGHT_GRIP, pose)
    private val rod = geometry.leverContact(HandSide.RIGHT, pose, 0f)

    private fun hand(index: Float, support: Float = .94f, twist: Float = .32f,
                     near: Boolean = true, contact: Boolean = true) =
        HandInput(palm + if (near) Meters() else Meters(x = .08f), Meters(y = cos(twist), z = sin(twist)),
            (3 * support + index) / 4, index, rod.takeIf { contact },
            reachingLever = index < .52f && support - index > .12f, leastFingerCurl = minOf(index, support))

    private inner class Ride(private val twoHands: Boolean = true) {
        private val control = GripControl(geometry, captureBrake = true, preferLeftDirection = true,
            requireGripBeforeBrake = true, throttleTravel = ThrottleTravel.FREE_PRACTICE,
            relativeDirection = true, fistReleaseBrake = true)
        private var ns = 0L
        fun step(right: HandInput?, age: Long = 0): BenchOutput {
            ns += 16_000_000L
            val left = hand(.94f, twist = 0f, contact = false)
                .copy(palm = geometry.position(Node.LEFT_GRIP, pose))
            return control.advance(HandFrame(ns - age, ns - age, left.takeIf { twoHands }, right), ns,
                displayedBrakePose = pose, allowThrottleRecenter = true)
        }
        fun acquire() {
            val outside = rod + Meters(y = .10f)
            assertEquals(HandState.GRIP, step(hand(.94f, twist = 0f).copy(finger = outside)).right.state)
            assertEquals(1f, step(hand(.94f).copy(finger = outside)).throttle, .00001f)
        }
    }

    @Test fun contactCutsGasBeforeTheFirstPullAndFullFistReturnsToGrip() {
        for (twoHands in listOf(true, false)) {
            val ride = Ride(twoHands)
            ride.acquire()
            val touch = ride.step(hand(.29f))
            assertEquals(HandState.LEVER, touch.right.state)
            assertEquals(0f, touch.throttle, 0f)
            assertEquals(0f, touch.brake, 0f)
            assertEquals(if (twoHands) GripAuthority.LEFT else GripAuthority.NONE, touch.authority)
            val light = ride.step(hand(.47f))
            val heavy = ride.step(hand(.65f))
            assertTrue(light.brake > 0f && heavy.brake > light.brake)
            val nearFull = ride.step(hand(.79f))
            assertTrue(nearFull.brake in .99f..<1f)
            assertEquals(1f, ride.step(hand(.82f)).brake, .00001f)
            assertEquals(1f, ride.step(hand(.85f)).brake, .00001f)
            val fist = ride.step(hand(.87f))
            assertEquals(HandState.GRIP, fist.right.state)
            assertEquals(BrakeExit.FIST_CLOSURE, fist.rightBrakeTrace?.exit)
            assertEquals(ThrottleZeroEvent.BRAKE_REGRIP, fist.throttleZeroEvent)
            assertEquals(0f, fist.brake, 0f)
            assertEquals(0f, fist.throttle, 0f)
            assertEquals(if (twoHands) GripAuthority.LEFT else GripAuthority.RIGHT, fist.authority)
            assertEquals(0f, ride.step(hand(.86f)).throttle, 0f)
            assertTrue(ride.step(hand(.86f, twist = .44f)).throttle > 0f)
        }
    }

    @Test fun moderatelyBentFirstContactStillDocksWithoutWideningTheContactArea() {
        val ride = Ride()
        ride.acquire()
        assertEquals(HandState.GRIP, ride.step(hand(.61f, contact = false)).right.state)
        assertEquals(HandState.GRIP, ride.step(hand(.61f, support = .55f)).right.state)
        ride.step(hand(.61f).copy(finger = rod + Meters(y = .10f)))
        val touch = ride.step(hand(.61f))
        assertEquals(HandState.LEVER, touch.right.state)
        assertEquals(0f, touch.brake, 0f)
        assertEquals(0f, touch.throttle, 0f)
        assertEquals(.75f, ride.step(hand(.74f)).brake, .00001f)
    }

    @Test fun extendingAfterBentContactTakesUpSlackOnlyBeforeFirstPull() {
        val ride = Ride()
        ride.acquire()
        assertEquals(0f, ride.step(hand(.6765f)).brake, 0f)
        val extended = ride.step(hand(.20f))
        assertEquals(.20f, checkNotNull(extended.rightBrakeTrace?.neutralCurl), .00001f)
        assertEquals(0f, extended.brake, 0f)
        val pull = ride.step(hand(.30f))
        assertTrue(pull.brake in .16f.. .18f)
        assertEquals(0f, ride.step(hand(.10f)).brake, 0f)
        assertEquals(pull.brake, ride.step(hand(.30f)).brake, 0f)
    }

    @Test fun contactGraceCannotMoveTheNeutralPosition() {
        val ride = Ride()
        ride.acquire()
        ride.step(hand(.65f))
        val separated = ride.step(hand(.20f).copy(finger = rod + Meters(x = .055f)))
        assertEquals(BrakeContact.GRACE, separated.right.brakeContact)
        assertEquals(.65f, checkNotNull(separated.rightBrakeTrace?.neutralCurl), .00001f)
        assertEquals(0f, ride.step(hand(.55f)).brake, 0f)
    }

    @Test fun fingerSegmentCanKeepAnAlreadyDockedLeverBeforeTheFirstPull() {
        val ride = Ride(twoHands = false)
        ride.acquire()
        val slippedTip = rod + Meters(y = .12f)
        val extended = hand(.20f).copy(finger = slippedTip, indexDistal = rod)
        assertEquals(HandState.GRIP, ride.step(extended.copy(indexDistal = slippedTip)).right.state)
        assertEquals(HandState.LEVER, ride.step(hand(.64f)).right.state)
        repeat(5) {
            val kept = ride.step(extended)
            assertEquals(BrakeContact.LEVER_BODY, kept.right.brakeContact)
            assertEquals(0f, kept.brake, 0f)
            assertEquals(0f, kept.throttle, 0f)
            assertEquals(.20f, checkNotNull(kept.rightBrakeTrace?.neutralCurl), .00001f)
        }
        assertTrue(ride.step(extended.copy(indexCurl = .34f)).brake > 0f)
        val detached = ride.step(extended.copy(indexCurl = .34f, indexDistal = slippedTip))
        assertEquals(HandState.FREE, detached.right.state)
        assertEquals(0f, detached.brake, 0f)
    }

    @Test fun sweepingTheLeverWhileGraspingDoesNotDockAndAContactWithoutPullDoesNotRezero() {
        val ride = Ride()
        assertEquals(HandState.FREE, ride.step(hand(.29f, support = .65f)).right.state)
        ride.acquire()
        assertEquals(HandState.GRIP, ride.step(hand(.29f).copy(finger = rod + Meters(y = .10f))).right.state)
        assertEquals(HandState.LEVER, ride.step(hand(.29f)).right.state)
        val grasp = ride.step(hand(.94f))
        assertEquals(HandState.GRIP, grasp.right.state)
        assertEquals(null, grasp.throttleZeroEvent)
        assertEquals(0f, grasp.throttle, 0f)
        assertEquals(0f, ride.step(hand(.94f)).throttle, 0f)
    }

    @Test fun freeHandCanDockAtTheFarEndWithoutAnIsolatedExtensionGesture() {
        val ride = Ride()
        val span = geometry.rightLeverSpan(pose)
        val end = if ((span.start - rod).length() > (span.end - rod).length()) span.start else span.end
        assertTrue((end - rod).length() > .045f)
        val finger = hand(.69f, support = .72f).copy(finger = end + Meters(y = .02f), indexDistal = end)
        assertEquals(HandState.FREE, ride.step(finger.copy(
            finger = end + Meters(y = .10f), indexDistal = end + Meters(y = .08f))).right.state)
        val dock = ride.step(finger)
        assertEquals(HandState.LEVER, dock.right.state)
        assertEquals(0f, dock.brake, 0f)
        assertEquals(0f, dock.throttle, 0f)
        assertTrue(ride.step(finger.copy(indexCurl = .77f)).brake > 0f)
    }

    @Test fun openHandSweepingOntoRodThenClosingInPlaceCannotDock() {
        val ride = Ride()
        val open = hand(.20f, support = .25f)
        ride.step(open.copy(finger = rod + Meters(y = .10f)))
        assertEquals(HandState.FREE, ride.step(open).right.state)
        val partlyClosed = ride.step(hand(.50f, support = .70f))
        assertEquals(HandState.FREE, partlyClosed.right.state)
        val grip = ride.step(hand(.94f))
        assertEquals(HandState.GRIP, grip.right.state)
        assertEquals(0f, grip.brake, 0f)
    }

    @Test fun fistAwayFromGripAndStaleTrackingCannotRestoreControl() {
        for (stale in listOf(false, true)) {
            val ride = Ride(twoHands = false)
            ride.acquire()
            ride.step(hand(.29f))
            assertTrue(ride.step(hand(.61f)).brake > 0f)
            val release = ride.step(hand(.94f, near = stale), if (stale) GRIP_SAMPLE_MAX_AGE_NS + 1 else 0)
            assertEquals(HandState.FREE, release.right.state)
            assertEquals(GripAuthority.NONE, release.authority)
            assertEquals(0f, release.throttle, 0f)
            assertEquals(0f, release.brake, 0f)
        }
    }
}
