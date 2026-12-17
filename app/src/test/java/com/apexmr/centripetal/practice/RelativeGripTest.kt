package com.apexmr.centripetal.practice

import com.apexmr.centripetal.ride.RideCommand
import com.apexmr.centripetal.ride.RidePhysics
import com.apexmr.centripetal.ride.RideTrack
import com.apexmr.centripetal.ride.displayPose
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RelativeGripTest {
    private val geometry = MotoGeometry(BASE_GRIP_WIDTH)
    private val neutral = MotoPose()

    private inner class Replay(relative: Boolean = true) {
        private val control = GripControl(geometry, preferLeftDirection = true,
            requireGripBeforeBrake = true, throttleTravel = ThrottleTravel.FREE_PRACTICE, relativeDirection = relative)
        private var now = 0L

        fun step(left: HandInput? = null, right: HandInput? = null, display: MotoPose? = null,
                 age: Long = 0): BenchOutput {
            now += BenchTrace.periodNs
            return control.advance(HandFrame(now - age, now - age, left, right), now, displayedBrakePose = display)
        }

        fun single(side: HandSide, palm: Meters, display: MotoPose? = null): BenchOutput {
            val hand = fist(palm)
            return if (side == HandSide.LEFT) step(left = hand, display = display)
            else step(right = hand, display = display)
        }
    }

    private fun fist(palm: Meters) =
        HandInput(palm, Meters(y = 1f), .93f, .93f, null, leastFingerCurl = .93f)

    private fun deg(rad: Float) = Math.toDegrees(rad.toDouble())

    @Test fun stationaryAndMovingHandsNeverChaseTheAcquisitionBias() {
        val track = File(checkNotNull(System.getProperty("ride.track"))).resolveSibling("rejoin-loop.tsv")
            .reader().use(RideTrack::read)
        val physics = RidePhysics(track)
        for (side in HandSide.entries) {
            fun replays(relative: Boolean) = listOf(Meters(), Meters(.025f, -.012f, .011f), Meters(-.02f, .008f, -.018f)).map { bias ->
                val replay = Replay(relative)
                var ride = physics.start()
                val visuals = mutableListOf<MotoPose>()
                fun step(pose: MotoPose): BenchOutput {
                    val out = replay.single(side, geometry.position(side.grip, pose) + bias, ride.displayPose(geometry))
                    ride = physics.stepFreePractice(ride, RideCommand(ride.tick + 1, ride.epoch,
                        lean = -out.pose.roll.toDouble(), steer = -out.pose.steer.toDouble()), reset = false)
                    visuals += ride.displayPose(geometry)
                    return out
                }
                val acquired = step(neutral)
                assertEquals(GripAuthority.valueOf(side.name), acquired.authority)
                val held = List(24) { step(neutral).pose }
                val motion = (1..8).map { i -> step(MotoPose(i * .012f, i * .010f)).pose }
                val returned = (7 downTo 0).map { i -> step(MotoPose(i * .012f, i * .010f)).pose }
                (listOf(acquired.pose) + held + motion + returned) to visuals
            }
            fun peak(paths: List<List<MotoPose>>, indices: Iterable<Int>, axis: (MotoPose) -> Float) = indices.maxOf { i ->
                paths.maxOf { abs(axis(it[i]) - axis(paths.first()[i])) }
            }
            fun metrics(label: String, data: List<List<MotoPose>>) {
                fun pair(frames: IntRange) = "${deg(peak(data, frames, MotoPose::roll))}/${deg(peak(data, frames, MotoPose::steer))}"
                println("$side $label roll/steer deg: acquired=${pair(0..0)}, held=${pair(1..24)}, moving=${pair(25..40)}")
            }
            val legacy = replays(false)
            val relative = replays(true)
            val paths = relative.map { it.first }
            val visuals = relative.map { it.second }
            metrics("legacy command", legacy.map { it.first })
            metrics("legacy display model", legacy.map { it.second })
            metrics("relative command", paths)
            metrics("relative display model", visuals)
            assertTrue(paths.all { abs(it[32].roll) > .08f && abs(it[32].steer) > .06f })
            for (data in listOf(paths, visuals)) {
                assertTrue(data.all { path -> path.take(25).all { abs(it.roll) + abs(it.steer) == 0f } })
                assertTrue(peak(data, 0..40, MotoPose::roll) < .0002f)
                assertTrue(peak(data, 0..40, MotoPose::steer) < .0002f)
            }
            for (path in paths) {
                assertEquals(0f, path.last().roll, .001f)
                assertEquals(0f, path.last().steer, .001f)
            }
        }
    }

    @Test fun rightWristStillReachesFullThrottleAndLossStillRequiresReturningToZero() {
        val replay = Replay()
        val left = fist(geometry.position(Node.LEFT_GRIP, neutral))
        val palm = geometry.position(Node.RIGHT_GRIP, neutral) + Meters(z = .02f)
        fun right(twist: Float) = fist(palm).copy(
            palmNormal = Meters(y = kotlin.math.cos(twist), z = kotlin.math.sin(twist)))
        assertEquals(0f, replay.step(left, right(0f)).throttle, 0f)
        val full = replay.step(left, right(.321f))
        assertEquals(1f, full.throttle, .00001f)
        assertEquals(GripAuthority.LEFT, full.authority)
        assertEquals(neutral, full.pose)
        assertEquals(0f, replay.step(left).throttle, 0f)
        assertEquals(0f, replay.step(left, right(.321f)).throttle, 0f)
        assertEquals(0f, replay.step(left, right(0f)).throttle, 0f)
        val light = replay.step(left, right(.10f))
        assertEquals(throttleForTwist(.10f, ThrottleTravel.FREE_PRACTICE), light.throttle, .00001f)
    }

    @Test fun leftKeepsMovingOnHandJoinAndEachNewDriverStartsFromVisiblePose() {
        val replay = Replay()
        fun hand(side: HandSide, pose: MotoPose, bias: Float = 0f) =
            fist(geometry.position(side.grip, pose) + Meters(z = bias))
        val left = HandSide.LEFT
        val right = HandSide.RIGHT
        replay.step(left = hand(left, neutral, .02f))
        val turn = MotoPose(.035f, .02f)
        val joined = replay.step(hand(left, turn, .02f), hand(right, turn, -.02f), neutral)
        assertEquals(GripAuthority.LEFT, joined.authority)
        assertEquals(HandState.GRIP, joined.right.state)
        assertTrue(joined.pose.roll > .025f)
        val display = MotoPose(.014f, .008f)
        val switched = replay.step(right = hand(right, turn, -.02f), display = display)
        assertEquals(GripAuthority.RIGHT, switched.authority)
        assertEquals(display, switched.pose)
        val rightTurn = replay.step(right = hand(right, turn.copy(roll = .065f), -.02f), display = display)
        assertTrue(rightTurn.pose.roll > switched.pose.roll + .02f)
        val restored = replay.step(hand(left, display, .02f), hand(right, turn.copy(roll = .065f), -.02f), display)
        assertEquals(GripAuthority.LEFT, restored.authority)
        assertEquals(display, restored.pose)
        val stale = replay.step(hand(left, display, .02f), display = display, age = GRIP_SAMPLE_MAX_AGE_NS + 1)
        assertEquals(GripAuthority.NONE, stale.authority)
        assertEquals(HandReason.STALE, stale.left.reason)
        val partial = hand(left, neutral).copy(leastFingerCurl = .79f)
        assertEquals(GripAuthority.NONE, replay.step(partial, display = neutral).authority)
        val regrip = replay.step(hand(left, neutral, -.024f), display = neutral)
        assertEquals(HandReason.ACQUIRED, regrip.left.reason)
        assertEquals(neutral, regrip.pose)
        assertEquals(neutral, replay.step(hand(left, neutral, -.024f), display = turn).pose)
    }

    @Test fun reverseMovesImmediatelyAfterPushingPastEitherHardStop() {
        for (side in HandSide.entries) for (rollStop in listOf(true, false)) {
            val replay = Replay()
            val limit = if (rollStop) geometry.rollLimit else geometry.steerLimit
            fun angle(p: MotoPose) = if (rollStop) p.roll else p.steer
            fun step(angle: Float, display: MotoPose? = null): BenchOutput {
                val pose = if (rollStop) MotoPose(roll = angle) else MotoPose(steer = angle)
                return replay.single(side, geometry.position(side.grip, pose), display)
            }
            val start = limit - .02f
            step(start, if (rollStop) MotoPose(roll = start) else MotoPose(steer = start))
            val stop = step(limit + .008f)
            assertEquals(limit, angle(stop.pose), .001f)
            val over = if (rollStop) .045f else .075f
            val pushed = step(limit + over)
            assertEquals(GripAuthority.valueOf(side.name), pushed.authority)
            assertEquals(limit, angle(pushed.pose), .001f)
            val reversed = step(limit + over - .014f)
            println("$side ${if (rollStop) "roll" else "steer"} first reverse deg=${deg(limit - angle(reversed.pose))}")
            assertTrue(angle(reversed.pose) < limit - .006f)
        }
    }
}
