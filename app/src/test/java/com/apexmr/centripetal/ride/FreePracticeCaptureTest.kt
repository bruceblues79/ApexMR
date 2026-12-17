package com.apexmr.centripetal.ride

import com.apexmr.centripetal.practice.*
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class FreePracticeCaptureTest {
    @Test fun compareEntrancesOnTheSameRecordedFrames() {
        val source = System.getenv("APEX_HAND_CAPTURE")?.let(::File)
        assumeTrue("Set APEX_HAND_CAPTURE to a neutral 64 cm Use Hand recording", source != null)
        val frames = readHandCapture(checkNotNull(source))
        val geometry = MotoGeometry(BASE_GRIP_WIDTH)
        val bench = GripControl(geometry, captureBrake = true)
        val gatedSamePose = GripControl(geometry, captureBrake = true, requireGripBeforeBrake = true)
        val window = ObservationWindow(1, 0, frames.first().frame.receivedNs - 1, true)
        val track = File(checkNotNull(System.getProperty("ride.track"))).resolveSibling("rejoin-loop.tsv")
            .reader().use(RideTrack::read)
        val physics = RidePhysics(track)
        val legacy = CaptureRide(geometry, physics, window, frames.first().at, 0.0, relative = false)
        val ride = CaptureRide(geometry, physics, window, frames.first().at, 0.0, relative = true)
        val rolling = CaptureRide(geometry, physics, window, frames.first().at, 43.0 / 3.6, relative = true)
        val matchedDisplay = CaptureRide(geometry, physics, window, frames.first().at, 0.0, relative = true)
        var benchBrake = 0
        var rideBrake = 0
        var gatedBrake = 0
        var divergent = 0
        var matchedDifferences = 0
        var firstDockDiff = false
        var previousBenchBrake = 0f
        var mostRecentBenchDock = false
        for ((now, frame) in frames.distinctBy { it.frame.sourceTime }) {
            val b = bench.advance(frame, now)
            val g = gatedSamePose.advance(frame, now)
            val old = legacy.accept(frame, now)
            val r = ride.accept(frame, now)
            val moving = rolling.accept(frame, now)
            val matched = matchedDisplay.accept(frame, now, legacy.usedDisplay)
            if (old.brake != matched.brake || (old.right.state == HandState.LEVER) != (matched.right.state == HandState.LEVER))
                matchedDifferences++
            if (!firstDockDiff && b.rightBrakeTrace?.canDock == true && g.rightBrakeTrace?.canDock != true) {
                firstDockDiff = true
                println("First dock difference at ${(now - frames.first().at) / 1e9}s: " +
                    "bench=${b.right} ${b.rightBrakeTrace}; gated=${g.right} ${g.rightBrakeTrace}; " +
                    "ride=${r.right} ${r.rightBrakeTrace}; hand=${frame.right}")
            }
            if (!mostRecentBenchDock && b.right.state == HandState.LEVER) {
                println("Bench attach at ${(now - frames.first().at) / 1e9}s: bench=${b.rightBrakeTrace}; " +
                    "ride=${r.right} ${r.rightBrakeTrace}")
            }
            if (previousBenchBrake == 0f && b.brake > 0f) {
                val elapsed = (now - frames.first().at) / 1e9
                println("Bench first pull at ${elapsed}s: bench=${b.brake}; legacy=${old.brake}; ride=${r.brake}; " +
                    "matched=${matched.brake}; rolling=${moving.brake}; rolling km/h=${rolling.state.speed * 3.6}; " +
                    "legacy display=${legacy.usedDisplay}; relative display=${ride.usedDisplay}")
                assertTrue("Recorded pull at ${elapsed}s was missed against the recorded geometry", matched.brake > 0f)
                if (benchBrake == 0) {
                    assertTrue("First recorded pull was missed at rest", r.brake > 0f)
                    assertTrue("First recorded pull was missed while rolling", moving.brake > 0f)
                    assertTrue("Rolling reproduction must be moving", rolling.state.speed > 8.0)
                }
            }
            mostRecentBenchDock = b.right.state == HandState.LEVER
            previousBenchBrake = b.brake
            if (b.brake > 0f) benchBrake++
            if (r.brake > 0f) rideBrake++
            if (g.brake > 0f) gatedBrake++
            if (b.right.state != r.right.state || b.brake != r.brake) divergent++
        }
        println("Capture frames=${frames.size}, bench braking=$benchBrake, gated braking=$gatedBrake, " +
            "ride braking=$rideBrake, differing=$divergent, matched display brake differences=$matchedDifferences")
        assertEquals("Brake decisions must stay identical for the same rendered bar and hand input", 0, matchedDifferences)
        assertTrue("Capture must contain deliberate braking", benchBrake > 0)
    }

    private class CaptureRide(
        private val geometry: MotoGeometry,
        private val physics: RidePhysics,
        private val window: ObservationWindow,
        private var nextTick: Long,
        speed: Double,
        relative: Boolean,
    ) {
        private val grip = ObservedGrip(geometry, captureBrake = true, preferLeftDirection = true,
            requireGripBeforeBrake = true, recenterThrottleOnRelease = true,
            throttleTravel = ThrottleTravel.FREE_PRACTICE, relativeDirection = relative)
        var state = physics.start().copy(speed = speed)
            private set
        var usedDisplay = state.displayPose(geometry)
            private set
        private var previousSample: ControlSample? = null

        fun accept(frame: HandFrame, now: Long, forcedDisplay: MotoPose? = null): BenchOutput {
            while (nextTick < now) {
                val input = qualifyObservedInput(previousSample, nextTick, window)
                state = physics.stepFreePractice(state, input.lowSpeedCommand(state), reset = false)
                nextTick += OBS_TICK_NS
            }
            usedDisplay = forcedDisplay ?: state.displayPose(geometry)
            return grip.publish(frame, now, window.copy(driving = forcedDisplay != null || state.phase == RidePhase.DRIVING),
                usedDisplay.takeIf { state.speed == 0.0 }, usedDisplay)
                .also { previousSample = it }.output
        }
    }

    @Test fun compareIncidentGripReferences() {
        val source = System.getenv("APEX_RIDE_CAPTURE")?.let(::File)
        assumeTrue("Set APEX_RIDE_CAPTURE to the 17:06 observation CSV", source != null)
        val lines = checkNotNull(source).readLines()
        val keys = lines.first().split(',')
        val rows = lines.drop(1).associate { line ->
            val row = keys.zip(line.split(',')).toMap()
            row.getValue("tick").toInt() to row
        }
        val solver = GripSolver(MotoGeometry(BASE_GRIP_WIDTH))
        for (tick in listOf(4691, 7787, 7788)) {
            val before = rows.getValue(tick - 1)
            val row = rows.getValue(tick)
            fun Map<String, String>.f(key: String) = getValue(key).toFloat()
            val hand = Meters(row.f("left_palm_x_m"), row.f("left_palm_y_m"), row.f("left_palm_z_m"))
            val sample = GripSample(HandSide.LEFT, hand)
            val previous = MotoPose(-before.f("lean_rad"), -before.f("steer_rad"))
            val display = MotoPose(-before.f("vehicle_lean_rad"), -before.f("vehicle_steer_rad"))
            val dt = (row.getValue("published_ns").toLong() - before.getValue("published_ns").toLong()) / 1e9f
            val w = 5f * dt.coerceIn(.008f, .032f)
            val fit = solver.fit(previous, listOf(sample), w)
            val diagnosticFit = (1..3).fold(fit) { pose, _ -> solver.fit(pose, listOf(sample), w) }
            println("tick=$tick hand=$hand command=${solver.point(sample.side, previous)} " +
                "visible=${solver.point(sample.side, display)} commandGap=${solver.residual(sample, previous)} " +
                "visibleGap=${solver.residual(sample, display)} oneFit=${solver.residual(sample, fit)} " +
                "extraFit=${solver.residual(sample, diagnosticFit)} window=$w previous=$previous")
        }
    }

    @Test fun existingLeftGripSurvivesMarginalFitOnlyWhenStillNearDisplayedGrip() {
        val geometry = MotoGeometry(BASE_GRIP_WIDTH)
        val pose = MotoPose(roll = -.10065931f, steer = .044596985f)
        val rendered = MotoPose(roll = -.12445964f, steer = .017579535f)
        val hand = Meters(-.21168312f, .90149707f, -.3352118f)
        fun step(curl: Float, position: Meters, display: MotoPose?): BenchOutput {
            val grip = GripControl(geometry, pose, preferLeftDirection = true)
            val held = HandInput(geometry.position(Node.LEFT_GRIP, pose), Meters(y = 1f), .85f, .85f, null)
            assertEquals(GripAuthority.LEFT, grip.advance(HandFrame(1L, 1L, held, null), 1L).authority)
            val t = 10_626_563L
            return grip.advance(HandFrame(t, t, held.copy(palm = position, curl = curl), null), t,
                displayedBrakePose = display)
        }
        assertEquals(HandReason.OFF_TRACK, step(.85f, hand, null).left.reason)
        assertEquals(GripAuthority.LEFT, step(.85f, hand, rendered).authority)
        assertEquals(HandReason.OPEN, step(.20f, hand, rendered).left.reason)
        assertEquals(HandReason.OFF_TRACK, step(.85f, hand + Meters(y = -.025f), rendered).left.reason)
        assertEquals(HandReason.OFF_TRACK, step(.85f, hand, rendered.copy(roll = -.3f)).left.reason)
    }
}
