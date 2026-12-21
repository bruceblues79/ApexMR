package com.apexmr.centripetal.practice

import kotlin.math.cos
import kotlin.math.sin
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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

private inner class Ride(private val twoHands: Boolean = true, private val retainGripInWorkspace: Boolean = false,
                             allowBrakeEntryExtension: Boolean = false, layout: MotoGeometry = geometry) {
        private val control = GripControl(layout, captureBrake = true, preferLeftDirection = true,
            requireGripBeforeBrake = true, throttleTravel = ThrottleTravel.FREE_PRACTICE,
            relativeDirection = true, fistReleaseBrake = true, retainGripInWorkspace = retainGripInWorkspace,
            allowBrakeEntryExtension = allowBrakeEntryExtension)
        private var ns = 0L
        fun step(right: HandInput?, age: Long = 0, reset: Boolean = false): BenchOutput {
            ns += 16_000_000L
            val left = hand(.94f, twist = 0f, contact = false)
                .copy(palm = geometry.position(Node.LEFT_GRIP, pose))
            return control.advance(HandFrame(ns - age, ns - age, left.takeIf { twoHands }, right), ns,
                displayedBrakePose = pose, allowThrottleRecenter = true, requireThrottleRecenter = reset)
        }
        fun acquire() {
            val outside = rod + Meters(y = .10f)
            assertEquals(HandState.GRIP, step(hand(.94f, twist = 0f).copy(finger = outside)).right.state)
            assertEquals(1f, step(hand(.94f).copy(finger = outside)).throttle, .00001f)
        }
    }

    @Test fun contactCutsGasBeforeTheFirstPullAndFullFistReturnsToGrip() {
        for (workspace in listOf(false, true)) for (twoHands in listOf(true, false)) {
            val ride = Ride(twoHands, workspace)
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

    @Test fun sameHandMotionSeparatesGripRetentionFromDirectionAndThrottleRelease() {
        val baseline = Ride()
        val candidate = Ride(retainGripInWorkspace = true)
        for (ride in listOf(baseline, candidate)) ride.acquire()
        val drift = hand(.92f, contact = false).copy(palm = palm + Meters(z = .08f))
        var before = baseline.step(drift)
        var after = candidate.step(drift)
        repeat(8) {
            before = baseline.step(drift)
            after = candidate.step(drift)
        }
        assertEquals(HandState.FREE, before.right.state)
        assertEquals(0f, before.throttle, 0f)
        assertEquals(HandState.GRIP, after.right.state)
        assertEquals(1f, after.throttle, .00001f)
        assertEquals(GripAuthority.LEFT, after.authority)
        assertEquals(pose, after.pose)

        val pointing = hand(.20f, contact = false).copy(palm = drift.palm)
        assertEquals(HandState.GRIP, candidate.step(pointing).right.state)
        val opened = candidate.step(hand(.15f, support = .15f, contact = false).copy(palm = drift.palm))
        assertEquals(HandReason.OPEN, opened.right.reason)
        assertEquals(0f, opened.throttle, 0f)
        assertEquals(HandReason.FAR, candidate.step(drift).right.reason)
        candidate.step(hand(.94f, twist = 0f, contact = false))

        val outside = candidate.step(drift.copy(palm = palm + Meters(z = .25f)))
        assertEquals(HandReason.WORKSPACE_EXIT, outside.right.reason)
        assertEquals(0f, outside.throttle, 0f)
        assertEquals(HandReason.FAR, candidate.step(drift).right.reason)
        candidate.step(hand(.94f, twist = 0f, contact = false))
        val stale = candidate.step(hand(.94f, contact = false), age = GRIP_SAMPLE_MAX_AGE_NS + 1)
        assertEquals(HandReason.STALE, stale.right.reason)
        assertEquals(0f, stale.throttle, 0f)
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

    @Test fun loweredBrakeMovesTheContactBandWithoutMovingTheGripsOrChangingBrakeTravel() {
        val lowered = MotoGeometry(BASE_GRIP_WIDTH, BrakeHeight.DROP_12.dropM)
        val originalSpan = geometry.rightLeverSpan(pose)
        val loweredSpan = lowered.rightLeverSpan(pose)
        val originalCenter = (originalSpan.start + originalSpan.end) * .5f
        val loweredCenter = (loweredSpan.start + loweredSpan.end) * .5f
        val middle = MotoGeometry(BASE_GRIP_WIDTH, BrakeHeight.DROP_6.dropM).rightLeverSpan(pose)
        assertEquals((originalSpan.start.y + loweredSpan.start.y) * .5f, middle.start.y, .00001f)
        assertEquals((originalSpan.end.y + loweredSpan.end.y) * .5f, middle.end.y, .00001f)
        assertEquals(.012f, originalCenter.y - loweredCenter.y, .00001f)
        assertEquals(originalCenter.z, loweredCenter.z, .00001f)
        for (side in listOf(Node.LEFT_GRIP, Node.RIGHT_GRIP, Node.LEFT_CONTACT))
            assertEquals(geometry.position(side, pose), lowered.position(side, pose))
        assertEquals(geometry.leverTravel, lowered.leverTravel, 0f)

        val above = hand(.30f).copy(finger = originalCenter + Meters(y = .020f))
        val originalRide = Ride()
        val loweredRide = Ride(layout = lowered)
        for (ride in listOf(originalRide, loweredRide)) ride.acquire()
        assertEquals(HandState.LEVER, originalRide.step(above).right.state)
        assertEquals(HandState.GRIP, loweredRide.step(above).right.state)
        val atNewRod = above.copy(finger = checkNotNull(above.finger) - Meters(y = .012f))
        val dock = loweredRide.step(atNewRod)
        assertEquals(HandState.LEVER, dock.right.state)
        assertEquals(0f, dock.brake, 0f)
        assertEquals(0f, dock.throttle, 0f)
        assertEquals(originalRide.step(above.copy(indexCurl = .48f)).brake,
            loweredRide.step(atNewRod.copy(indexCurl = .48f)).brake, .00001f)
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

    @Test fun fingerSegmentKeepsTheLeverThroughPullReleaseAndSecondPull() {
        val ride = Ride(twoHands = false)
        ride.acquire()
        val slippedTip = rod + Meters(y = .12f)
        val extended = hand(.20f).copy(finger = slippedTip, indexDistal = rod)
        assertEquals(HandState.GRIP, ride.step(extended.copy(indexDistal = slippedTip)).right.state)
        val docked = ride.step(hand(.64f))
        assertEquals(HandState.LEVER, docked.right.state)
        val tipGap = checkNotNull(docked.rightBrakeTrace?.tipToReleasedRodM)
        assertEquals(checkNotNull(docked.rightBrakeTrace?.approachRodGapM), tipGap, .00001f)
        assertTrue(tipGap < .003f)
        assertEquals(null, docked.rightBrakeTrace?.distalToReleasedRodM)
        repeat(5) {
            val kept = ride.step(extended)
            assertEquals(BrakeContact.LEVER_BODY, kept.right.brakeContact)
            assertTrue(checkNotNull(kept.rightBrakeTrace?.tipToReleasedRodM) in .115f.. .125f)
            assertEquals(tipGap, checkNotNull(kept.rightBrakeTrace?.distalToReleasedRodM), .00001f)
            assertEquals(0f, kept.brake, 0f)
            assertEquals(0f, kept.throttle, 0f)
            assertEquals(.20f, checkNotNull(kept.rightBrakeTrace?.neutralCurl), .00001f)
        }
        val pull = extended.copy(indexCurl = .34f)
        val first = ride.step(pull)
        assertTrue(first.brake > 0f)
        repeat(5) {
            val unloaded = ride.step(extended.copy(indexCurl = .16f))
            assertEquals(HandState.LEVER, unloaded.right.state)
            assertEquals(BrakeContact.LEVER_BODY, unloaded.right.brakeContact)
            assertEquals(0f, unloaded.brake, 0f)
            assertEquals(0f, unloaded.throttle, 0f)
            assertEquals(.20f, checkNotNull(unloaded.rightBrakeTrace?.neutralCurl), .00001f)
        }
        assertEquals(first.brake, ride.step(pull).brake, .00001f)
        val detached = ride.step(extended.copy(indexCurl = .34f, indexDistal = slippedTip))
        assertEquals(HandState.FREE, detached.right.state)
        assertEquals(0f, detached.brake, 0f)
    }

    @Test fun releasingToZeroAllowsImmediateRepullOrRegripWhenTheFingerLeavesTheLever() {
        val repull = Ride(retainGripInWorkspace = true, allowBrakeEntryExtension = true)
        val regrip = Ride(retainGripInWorkspace = true, allowBrakeEntryExtension = true)
        for (ride in listOf(repull, regrip)) {
            ride.acquire()
            assertEquals(HandState.LEVER, ride.step(hand(.35f, support = 1f)).right.state)
            assertTrue(ride.step(hand(.70f, support = 1f)).brake > 0f)
            val released = ride.step(hand(.38f, support = 1f))
            assertEquals(HandState.LEVER, released.right.state)
            assertEquals(0f, released.brake, 0f)
            assertEquals(0f, released.throttle, 0f)
        }

        val closing = hand(.45f, support = 1f)
        val secondPull = repull.step(closing)
        assertEquals(HandState.LEVER, secondPull.right.state)
        assertTrue(secondPull.brake > 0f)
        assertEquals(0f, secondPull.throttle, 0f)

        val offRod = rod + Meters(y = .20f)
        val leaving = regrip.step(closing.copy(finger = offRod))
        assertEquals(HandState.FREE, leaving.right.state)
        assertEquals(0f, leaving.brake, 0f)
        assertEquals(0f, leaving.throttle, 0f)
        val fist = hand(.91f, support = 1f).copy(finger = offRod)
        val returning = regrip.step(fist)
        assertEquals(HandState.GRIP, returning.right.state)
        assertEquals(ThrottleZeroEvent.BRAKE_REGRIP, returning.throttleZeroEvent)
        assertEquals(0f, returning.brake, 0f)
        assertEquals(0f, returning.throttle, 0f)
        assertTrue(regrip.step(hand(.91f, support = 1f, twist = .44f).copy(finger = offRod)).throttle > 0f)
    }

    @Test fun releasedBrakeWaitsThroughContactLossWithoutBrakingUntilTheFingerRecontactsTheRod() {
        val baseline = Ride()
        val candidate = Ride(retainGripInWorkspace = true)
        for (ride in listOf(baseline, candidate)) {
            ride.acquire()
            assertEquals(HandState.LEVER, ride.step(hand(.35f)).right.state)
            assertTrue(ride.step(hand(.70f)).brake > 0f)
            assertEquals(0f, ride.step(hand(.38f)).brake, 0f)
        }
        val missing = hand(.52f).copy(finger = rod + Meters(y = .055f))
        val old = baseline.step(missing)
        assertEquals(BrakeContact.GRACE, old.right.brakeContact)
        assertTrue(old.brake > 0f)
        repeat(4) {
            val held = candidate.step(missing)
            assertEquals(HandState.LEVER, held.right.state)
            assertEquals(BrakeContact.ZERO_HOLD, held.right.brakeContact)
            assertEquals(0f, held.brake, 0f)
            assertEquals(0f, held.throttle, 0f)
            assertEquals(GripAuthority.LEFT, held.authority)
        }
        repeat(3) { baseline.step(missing) }
        assertEquals(HandState.FREE, baseline.step(missing).right.state)

        val stillOffRod = candidate.step(missing.copy(finger = rod + Meters(y = .038f)))
        assertEquals(BrakeContact.ZERO_HOLD, stillOffRod.right.brakeContact)
        assertEquals(0f, stillOffRod.brake, 0f)
        val touchesAgain = candidate.step(missing.copy(finger = rod))
        assertEquals(BrakeContact.LEVER_BODY, touchesAgain.right.brakeContact)
        assertEquals(old.brake, touchesAgain.brake, .00001f)
        assertEquals(0f, touchesAgain.throttle, 0f)
    }

    @Test fun releasedBrakeHoldEndsOnTimeoutSeparationUnavailableInputOrFistClosure() {
        for (route in listOf("timeout", "far finger", "far palm", "open hand", "stale", "missing finger", "fist")) {
            val ride = Ride(retainGripInWorkspace = true)
            ride.acquire()
            assertEquals(HandState.LEVER, ride.step(hand(.35f)).right.state)
            assertTrue(ride.step(hand(.70f)).brake > 0f)
            assertEquals(0f, ride.step(hand(.38f)).brake, 0f)
            val missing = hand(.50f).copy(finger = rod + Meters(y = .055f))
            repeat(if (route == "timeout") 7 else 1) {
                assertEquals(route, BrakeContact.ZERO_HOLD, ride.step(missing).right.brakeContact)
            }
            val exit = when (route) {
                "timeout" -> ride.step(hand(.50f))
                "far finger" -> ride.step(missing.copy(finger = rod + Meters(y = .075f)))
                "far palm" -> ride.step(missing.copy(palm = palm + Meters(y = .075f)))
                "open hand" -> ride.step(missing.copy(curl = .25f))
                "stale" -> ride.step(missing, age = GRIP_SAMPLE_MAX_AGE_NS + 1)
                "missing finger" -> ride.step(missing.copy(finger = null))
                else -> ride.step(hand(.91f, twist = .23f))
            }
            assertEquals(route, if (route == "fist") HandState.GRIP else HandState.FREE, exit.right.state)
            assertEquals(route, 0f, exit.brake, 0f)
            assertEquals(route, 0f, exit.throttle, 0f)
            if (route == "fist") {
                assertEquals(ThrottleZeroEvent.BRAKE_REGRIP, exit.throttleZeroEvent)
                assertTrue(ride.step(hand(.91f, twist = .35f)).throttle > 0f)
            }
        }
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
        val ride = Ride(allowBrakeEntryExtension = true)
        val open = hand(.20f, support = .25f)
        ride.step(open.copy(finger = rod + Meters(y = .10f)))
        assertEquals(HandState.FREE, ride.step(open).right.state)
        val partlyClosed = ride.step(hand(.50f, support = .70f))
        assertEquals(HandState.FREE, partlyClosed.right.state)
        val grip = ride.step(hand(.94f))
        assertEquals(HandState.GRIP, grip.right.state)
        assertEquals(0f, grip.brake, 0f)
    }

    @Test fun lateExtensionDocksFromAnExistingGripAndKeepsOilAndBrakeExclusive() {
        for (enabled in listOf(false, true)) {
            val ride = Ride(retainGripInWorkspace = true, allowBrakeEntryExtension = enabled)
            ride.acquire()
            val crossing = ride.step(hand(.75f))
            assertEquals(HandState.GRIP, crossing.right.state)
            assertEquals(1f, crossing.throttle, .00001f)
            val extension = ride.step(hand(.67f))
            assertEquals(if (enabled) HandState.LEVER else HandState.GRIP, extension.right.state)
            assertEquals(if (enabled) 0f else 1f, extension.throttle, .00001f)
            assertEquals(0f, extension.brake, 0f)
            if (enabled) {
                val pull = ride.step(hand(.81f))
                assertTrue(pull.brake > 0f)
                assertEquals(0f, pull.throttle, 0f)
            }
        }
    }

    @Test fun sustainedExtensionWhileAlreadyInsideTakesTheLeverWithoutFirstClosingTheThrottle() {
        for (height in BrakeHeight.entries) {
            val layout = MotoGeometry(BASE_GRIP_WIDTH, height.dropM)
            val ride = Ride(retainGripInWorkspace = true, allowBrakeEntryExtension = true, layout = layout)
            ride.acquire()
            repeat(8) { assertEquals(HandState.GRIP, ride.step(hand(.834f)).right.state) }
            for (curl in listOf(.816f, .747f)) assertEquals(1f, ride.step(hand(curl)).throttle, .00001f)
            val dock = ride.step(hand(.689f))
            assertEquals(HandState.LEVER, dock.right.state)
            assertEquals(0f, dock.throttle, 0f)
            assertEquals(0f, dock.brake, 0f)
            val pull = ride.step(hand(.81f))
            assertTrue(pull.brake > 0f)
            assertEquals(0f, pull.throttle, 0f)
        }
    }

    @Test fun inZoneClosingSpikeAndBrokenContactDoNotCountAsSustainedExtension() {
        for (route in listOf("closing", "spike", "lost contact", "lost support")) {
            val ride = Ride(retainGripInWorkspace = true, allowBrakeEntryExtension = true)
            ride.acquire()
            repeat(8) { ride.step(hand(.84f)) }
            val samples = when (route) {
                "closing" -> listOf(hand(.62f), hand(.67f), hand(.73f))
                "spike" -> listOf(hand(.84f), hand(.66f), hand(.85f))
                "lost contact" -> listOf(hand(.78f, contact = false), hand(.69f), hand(.61f))
                else -> listOf(hand(.78f, support = .59f), hand(.69f), hand(.61f))
            }
            for (sample in samples) {
                val output = ride.step(sample)
                assertEquals(route, HandState.GRIP, output.right.state)
                assertEquals(route, 0f, output.brake, 0f)
            }
        }
    }

    @Test fun swanInZoneExtensionsReplayWithoutReenteringOrWaitingForZeroOil() {
        val source = System.getenv("APEX_BRAKE_IN_ZONE_CAPTURE")?.let(::File)
        assumeTrue("Set APEX_BRAKE_IN_ZONE_CAPTURE to the 14:19 Swan observation CSV", source != null)
        val windows = listOf(13978..14006 to 13993, 12875..12895 to 12888)
        val byTick = checkNotNull(source).bufferedReader().use { reader ->
            val columns = reader.readLine().split(',')
            reader.lineSequence().takeWhile { !it.startsWith("elapsed_realtime_ns,") }
                .map { it.substringBefore(',').toInt() to it }
                .filter { (tick, _) -> windows.any { tick in it.first } }
                .associate { (tick, row) -> tick to columns.zip(row.split(',')).toMap() }
        }
        val contactLimit = geometry.rightLeverInradius + BRAKE_BODY_DOCK_GAP_M
        for ((window, expected) in windows) {
            val entry = BrakeEntry(allowExtension = true)
            var lastPublish: String? = null
            val dock = window.firstOrNull { tick ->
                val row = byTick.getValue(tick)
                val publish = row.getValue("published_ns")
                if (publish == lastPublish) return@firstOrNull false
                lastPublish = publish
                assertEquals("false", row.getValue("brake_can_dock"))
                entry.advance(row.getValue("received_ns").toLong(),
                    row.getValue("brake_approach_rod_gap_m").toFloat() <= contactLimit,
                    row.getValue("right_rendered_grip_gap_m").toFloat() <= .065f,
                    row.getValue("brake_index_curl").toFloat(), row.getValue("brake_support_curl").toFloat() >= .60f,
                    row.getValue("right_state") == "GRIP")
            }
            assertEquals("$window", expected, dock)
        }
    }

    @Test fun curlingAcrossAThresholdAfterTinyTrackingJitterDoesNotBrake() {
        val ride = Ride(retainGripInWorkspace = true, allowBrakeEntryExtension = true)
        ride.acquire()
        for (index in listOf(.741f, .739f, .82f)) {
            val output = ride.step(hand(index))
            assertEquals(HandState.GRIP, output.right.state)
            assertEquals(0f, output.brake, 0f)
            assertEquals(1f, output.throttle, .00001f)
        }
    }

    @Test fun delayedDockExpiresOrCancelsIfContactOrSupportIsInterrupted() {
        for (route in listOf("timeout", "finger", "palm", "stale", "support")) {
            val ride = Ride(retainGripInWorkspace = true, allowBrakeEntryExtension = true)
            ride.acquire()
            ride.step(hand(.78f))
            when (route) {
                "timeout" -> repeat(2) { ride.step(hand(.78f)) }
                "finger" -> ride.step(hand(.78f, contact = false))
                "palm" -> ride.step(hand(.78f, near = false))
                "stale" -> ride.step(hand(.78f), age = GRIP_SAMPLE_MAX_AGE_NS + 1)
                "support" -> ride.step(hand(.78f, support = .59f))
            }
            val late = ride.step(hand(.67f))
            assertTrue(route, late.right.state != HandState.LEVER)
            assertEquals(route, 0f, late.brake, 0f)
        }
    }

    @Test fun swanNearMissesReplayAgainstBothEntryRules() {
        val source = System.getenv("APEX_BRAKE_ENTRY_CAPTURE")?.let(::File)
        assumeTrue("Set APEX_BRAKE_ENTRY_CAPTURE to the 11:42 observation CSV", source != null)
        val windows = listOf(8438..8445 to 8443, 18214..18222 to 18219, 20813..20818 to 20816,
            17934..17979 to null)
        val rows = checkNotNull(source).readLines()
        val columns = rows.first().split(',').withIndex().associate { it.value to it.index }
        val byTick = rows.drop(1).associate { it.substringBefore(',').toInt() to it.split(',') }
        val contactLimit = geometry.rightLeverInradius + BRAKE_BODY_DOCK_GAP_M
        for ((window, expected) in windows) for (enabled in listOf(false, true)) {
            val entry = BrakeEntry(enabled)
            var lastPublish: String? = null
            val dock = window.firstOrNull { tick ->
                val row = byTick.getValue(tick)
                fun value(column: String) = row[columns.getValue(column)]
                val published = value("published_ns")
                if (published == lastPublish) return@firstOrNull false
                lastPublish = published
                entry.advance(value("received_ns").toLong(),
                    value("brake_approach_rod_gap_m").toFloatOrNull()?.let { it <= contactLimit },
                    value("right_rendered_grip_gap_m").toFloat() <= .065f,
                    value("brake_index_curl").toFloat(), value("brake_support_curl").toFloat() >= .60f,
                    value("right_state") == "GRIP")
            }
            assertEquals("$window with deferred entry=$enabled", expected.takeIf { enabled }, dock)
        }
    }

    @Test fun nearBrakeExitCanFinishAtTheGripButCannotSurviveAnInterruptedReturn() {
        for (route in listOf("near", "far", "stale", "open", "expired", "reset", "no brake")) {
            val ride = Ride()
            ride.acquire()
            ride.step(hand(.30f))
            val pull = ride.step(hand(if (route == "no brake") .30f else .63f))
            assertEquals(route, route != "no brake", pull.brake > 0f)
            val closing = hand(.90f, twist = .23f).copy(
                palm = palm + Meters(y = if (route == "far") .075f else .061f))
            val exit = ride.step(closing)
            assertEquals(route, HandState.FREE, exit.right.state)
            assertEquals(route, 0f, exit.throttle, 0f)
            assertEquals(route, 0f, exit.brake, 0f)
            repeat(if (route == "expired") 22 else 10) { n ->
                val next = if (route == "open" && n == 3) closing.copy(curl = .10f, leastFingerCurl = .10f) else closing
                ride.step(next, age = if (route == "stale" && n == 3) GRIP_SAMPLE_MAX_AGE_NS + 1 else 0)
            }
            val gripped = ride.step(hand(.91f, twist = .23f), reset = route == "reset")
            assertEquals(route, HandState.GRIP, gripped.right.state)
            assertEquals(route, if (route == "near") ThrottleZeroEvent.BRAKE_REGRIP else null, gripped.throttleZeroEvent)
            assertEquals(route, 0f, gripped.throttle, 0f)
            val next = ride.step(hand(.91f, twist = .35f), reset = route == "reset")
            assertEquals(route, route == "near", next.throttle > 0f)
        }
    }

    @Test fun closingAcrossTheRodAfterABrakeDoesNotStealTheGrip() {
        for (applied in listOf(false, true)) for (closing in listOf(false, true)) {
            val ride = Ride(retainGripInWorkspace = true, allowBrakeEntryExtension = true)
            ride.acquire()
            assertEquals(HandState.LEVER, ride.step(hand(.30f)).right.state)
            assertEquals(applied, ride.step(hand(if (applied) .63f else .30f)).brake > 0f)
            val away = hand(.54f).copy(finger = rod + Meters(y = .10f))
            assertEquals(BrakeExit.HARD_SEPARATION, ride.step(away).rightBrakeTrace?.exit)
            ride.step(away)

            val crossing = ride.step(hand(if (closing) .62f else .55f))
            val rejected = applied && closing
            assertEquals(if (rejected) HandState.FREE else HandState.LEVER, crossing.right.state)
            assertEquals(0f, crossing.brake, 0f)
            assertEquals(!rejected, ride.step(hand(.79f)).brake > 0f)
            val grip = ride.step(hand(.91f, twist = .23f))
            assertEquals(HandState.GRIP, grip.right.state)
            assertEquals(0f, grip.throttle, 0f)
            if (rejected) {
                assertEquals(ThrottleZeroEvent.BRAKE_REGRIP, grip.throttleZeroEvent)
                assertTrue(ride.step(hand(.91f, twist = .35f)).throttle > 0f)
            }
        }
    }

    @Test fun cumulativeClosingAtTheRodDoesNotRedockAfterBraking() {
        val samples = listOf(0L to .3931423f, 20L to .5730485f, 60L to .6057001f)
        for (returning in listOf(false, true)) {
            val entry = BrakeEntry(allowExtension = true)
            for ((index, sample) in samples.withIndex()) {
                val (millis, curl) = sample
                val inside = index == samples.lastIndex
                assertEquals(inside && !returning,
                    entry.advance(millis * 1_000_000, inside, true, curl, true, false, returning))
            }
        }
        val entry = BrakeEntry(allowExtension = true)
        assertFalse(entry.advance(0L, false, true, .39f, true, false, true))
        assertFalse(entry.advance(20_000_000L, false, true, .63f, true, false, true))
        assertTrue(entry.advance(40_000_000L, true, true, .50f, true, false, true))
    }

    @Test fun swanReturnSweepsAndCleanRedocksUseTheSameRecordedInputs() {
        val previous = System.getenv("APEX_BRAKE_RETURN_CAPTURE")?.let(::File)
        val latest = System.getenv("APEX_BRAKE_ENDPOINT_CAPTURE")?.let(::File)
        assumeTrue("Set both Swan observation CSV paths", previous != null && latest != null)
        val cases = listOf(
            Triple(checkNotNull(previous), 11364..11386, false),
            Triple(checkNotNull(latest), 1833..1881, false),
            Triple(latest, 1350..1410, true),
            Triple(latest, 1570..1626, true),
            Triple(latest, 2099..2120, true),
        )
        val captures = cases.map { it.first }.distinct().associateWith { file ->
            val windows = cases.filter { it.first == file }.map { it.second }
            file.bufferedReader().use { reader ->
                val columns = reader.readLine().split(',')
                reader.lineSequence().map { it.substringBefore(',').toInt() to it }
                    .filter { (tick, _) -> windows.any { tick in it } }
                    .associate { (tick, line) -> tick to columns.zip(line.split(',')).toMap() }
            }
        }
        val contactLimit = geometry.rightLeverInradius + BRAKE_BODY_DOCK_GAP_M
        for ((file, window, keep) in cases) {
            for (protectReturn in listOf(false, true)) {
                val entry = BrakeEntry(allowExtension = true)
                var lastPublish: String? = null
                val dock = window.drop(1).firstOrNull { tick ->
                    val row = captures.getValue(file).getValue(tick)
                    val pub = row.getValue("published_ns")
                    if (pub == lastPublish) return@firstOrNull false
                    lastPublish = pub
                    entry.advance(row.getValue("received_ns").toLong(),
                        row.getValue("brake_approach_rod_gap_m").toFloatOrNull()?.let { it <= contactLimit },
                        row.getValue("right_rendered_grip_gap_m").toFloat() <= .065f,
                        row.getValue("brake_index_curl").toFloat(), row.getValue("brake_support_curl").toFloat() >= .60f,
                        row.getValue("right_state") == "GRIP", protectReturn)
                }
                val expected = window.first { captures.getValue(file).getValue(it)["brake_can_dock"] == "true" }
                assertEquals("$window protectReturn=$protectReturn", expected.takeIf { keep || !protectReturn }, dock)
            }
        }
    }

    @Test fun aGraceFrameThatOutputsBrakeCountsForTheGripHandoff() {
        val ride = Ride()
        ride.acquire()
        ride.step(hand(.65f))
        val pull = ride.step(hand(.75f).copy(finger = rod + Meters(x = .055f)))
        assertEquals(BrakeContact.GRACE, pull.right.brakeContact)
        assertTrue(pull.brake > 0f)
        val grip = ride.step(hand(.90f, twist = .23f))
        assertEquals(ThrottleZeroEvent.BRAKE_REGRIP, grip.throttleZeroEvent)
        assertEquals(0f, grip.throttle, 0f)
        assertTrue(ride.step(hand(.90f, twist = .35f)).throttle > 0f)
    }

    @Test fun openingOrMovingAwayWhileStillOnTheRodRevokesTheGripHandoff() {
        for (open in listOf(false, true)) {
            val ride = Ride()
            ride.acquire()
            ride.step(hand(.30f))
            assertTrue(ride.step(hand(.63f)).brake > 0f)
            val invalid = if (open) hand(.20f, support = .20f)
                else hand(.63f).copy(palm = palm + Meters(y = .075f))
            assertEquals(HandState.LEVER, ride.step(invalid).right.state)
            assertEquals(HandState.LEVER, ride.step(hand(.30f)).right.state)
            val grip = ride.step(hand(.90f, twist = .23f))
            assertEquals(HandState.GRIP, grip.right.state)
            assertEquals(null, grip.throttleZeroEvent)
            assertEquals(0f, ride.step(hand(.90f, twist = .35f)).throttle, 0f)
        }
    }

    @Test fun resetKeepsConfirmedOpeningThroughBrakeButStillRequiresAStableGrip() {
        for (interrupted in listOf(false, true)) {
            val ride = Ride()
            val open = hand(.20f, support = .20f).copy(finger = rod + Meters(y = .10f))
            repeat(3) { ride.step(open, reset = true) }
            assertEquals(ThrottleZeroEvent.OPEN_CONFIRMED, ride.step(open, reset = true).throttleZeroEvent)
            val dock = ride.step(hand(.30f), reset = true)
            assertEquals(HandState.LEVER, dock.right.state)
            assertEquals(ThrottleZeroEvent.OPEN_CONFIRMED, dock.throttleZeroEvent)
            val pull = ride.step(hand(.63f), reset = true)
            assertTrue(pull.brake > 0f)
            if (interrupted) ride.step(null, reset = true)
            val fist = hand(.91f, twist = .23f)
            val first = ride.step(fist, reset = true)
            assertEquals(HandState.GRIP, first.right.state)
            assertEquals(0f, first.throttle, 0f)
            assertEquals(if (interrupted) null else ThrottleZeroEvent.SETTLING, first.throttleZeroEvent)
            repeat(2) { assertEquals(0f, ride.step(fist, reset = true).throttle, 0f) }
            val settled = ride.step(fist, reset = true)
            assertEquals(if (interrupted) null else ThrottleZeroEvent.RECENTERED, settled.throttleZeroEvent)
            assertEquals(0f, settled.throttle, 0f)
            assertEquals(!interrupted, ride.step(hand(.91f, twist = .35f), reset = interrupted).throttle > 0f)
        }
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
