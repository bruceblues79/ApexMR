package com.apexmr.centripetal.practice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2

class GripBenchTest {
    private val widths = listOf(BASE_GRIP_WIDTH, NARROW_GRIP_WIDTH)

    @Test fun realHandAcquisitionRequiresEveryFingerClosedOnBothSides() {
        for (side in HandSide.entries) {
            val geometry = MotoGeometry(BASE_GRIP_WIDTH)
            val control = GripControl(geometry, requireGripBeforeBrake = true)
            var time = 0L
            fun step(index: Float, least: Float): HandDecision {
                time += BenchTrace.periodNs
                val hand = HandInput(geometry.position(side.grip, MotoPose()), Meters(y = 1f),
                    .85f, index, null, leastFingerCurl = least)
                val output = control.advance(HandFrame(time, time,
                    hand.takeIf { side == HandSide.LEFT }, hand.takeIf { side == HandSide.RIGHT }), time)
                return if (side == HandSide.LEFT) output.left else output.right
            }
            assertEquals(HandState.FREE, step(.12f, .12f).state)
            assertEquals(HandState.FREE, step(.99f, .79f).state)
            assertEquals(HandReason.ACQUIRED, step(.91f, .85f).reason)
            if (side == HandSide.RIGHT)
                assertEquals(HandState.GRIP, step(.20f, .20f).state)
        }
    }

    @Test fun rollingRegripUsesVisibleBarEvenWhenUnownedSolverPoseIsFarAway() {
        val geometry = MotoGeometry(BASE_GRIP_WIDTH)
        val oldPose = MotoPose(roll = -.5f, steer = .25f)
        val visible = MotoPose()
        val palm = Meters(-.3482351f, .93746144f, -.28761196f)
        val hand = HandInput(palm, Meters(y = 1f), .9f, .9f, null, leastFingerCurl = .9f)
        val t = BenchTrace.periodNs
        val frame = HandFrame(t, t, hand, null)
        val oldReference = GripControl(geometry, oldPose).advance(frame, t)
        assertEquals(HandReason.FAR, oldReference.left.reason)
        val control = GripControl(geometry, oldPose)
        val acquired = control.advance(frame, t, displayedBrakePose = visible)
        assertEquals(HandReason.ACQUIRED, acquired.left.reason)
        assertEquals(visible, acquired.pose)
        assertEquals(.043f, checkNotNull(acquired.leftRenderedGripGap), .001f)
        val next = control.advance(frame.copy(sourceTime = 2 * t, receivedNs = 2 * t), 2 * t,
            displayedBrakePose = visible)
        assertEquals(GripAuthority.LEFT, next.authority)
    }

    private fun trace(width: Float): List<Pair<TraceStep, BenchOutput>> {
        val geometry = MotoGeometry(width)
        var control = GripControl(geometry)
        return BenchTrace.steps.map { step ->
            if (step.reset) control = GripControl(geometry)
            val output = control.advance(step.frame, step.now)
            check(geometry.isLegal(output.pose))
            step to output
        }
    }

    @Test fun steeringKinematicsAndObservability() {
        for (width in widths) {
            val geometry = MotoGeometry(width)
            val solver = GripSolver(geometry)
            var weak = Float.MAX_VALUE
            var strong = 0f
            for (side in HandSide.entries) for (i in -13..13) for (j in -13..13) {
                val pose = MotoPose(i * .05f, j * .04f)
                val delta = .001f
                val joint = solver.jacobian(side, pose)
                fun pos(p: MotoPose) = geometry.position(side.grip, p)
                val roll = (pos(pose.copy(roll = pose.roll + delta)) - pos(pose.copy(roll = pose.roll - delta))) * (0.5f / delta)
                val steer = (pos(pose.copy(steer = pose.steer + delta)) - pos(pose.copy(steer = pose.steer - delta))) * (0.5f / delta)
                assertTrue((joint.point - pos(pose)).length() < .00001f)
                assertTrue((joint.roll - roll).length() < .00025f)
                assertTrue((joint.steer - steer).length() < .00025f)
                val gain = solver.weakGain(side, pose)
                weak = minOf(weak, gain)
                strong = maxOf(strong, gain)
            }
            println("geometry width=$width grid=27x27x2 weakGainMin=$weak weakGainMax=$strong")
            assertTrue("No rank collapse in sampled legal domain", weak > .07f)
        }
    }

    @Test fun twistAndLossKeepIndependentAuthority() {
        for (width in widths) {
            val results = trace(width)
            fun cases(label: String) = results.filter { it.first.label == label }.map { it.second }
            val twist = cases("twist_only")
            assertTrue(twist.all { abs(it.pose.roll) < .015f && abs(it.pose.steer) < .015f })
            assertTrue(twist.last().throttle > .65f)
            val lost = cases("left_lost")
            assertTrue(lost.all { it.left.reason == HandReason.LOST && it.right.state == HandState.GRIP && it.throttle > .55f })
            assertTrue(lost.first().pose.roll < cases("coupled").last().pose.roll - .009f)
            assertTrue(abs(lost.last().pose.roll - lost.first().pose.roll) > .03f)
            val stale = cases("stale").single()
            assertEquals(HandReason.STALE, stale.right.reason)
            assertEquals(0f, stale.throttle, 0f)
            assertEquals(lost.last().pose, stale.pose)
        }
    }

    @Test fun movingHandoffFollowsSurvivorWithoutJumpingToBiasedPalm() {
        for (width in widths) for (survivor in HandSide.entries) {
            val geometry = MotoGeometry(width)
            val control = GripControl(geometry)
            fun step(i: Int, shared: Boolean): BenchOutput {
                val time = (i + 1) * BenchTrace.periodNs
                val pose = MotoPose(roll = i * .013f, steer = i * .008f)
                fun hand(side: HandSide): HandInput? {
                    if (side != survivor && !shared) return null
                    val sample = if (side == survivor) pose else pose.copy(steer = pose.steer + .09f)
                    return HandInput(geometry.position(side.grip, sample), Meters(y = 1f), .8f, .8f, null)
                }
                return control.advance(HandFrame(time, time, hand(HandSide.LEFT), hand(HandSide.RIGHT)), time)
            }
            val results = (0..18).map { step(it, it in 5..11) }
            assertEquals(Response.TRANSFER, results[5].response)
            assertEquals(Response.TRANSFER, results[12].response)
            assertEquals(2, listOf(results[5].left, results[5].right).count { it.state == HandState.GRIP })
            assertEquals(1, listOf(results[12].left, results[12].right).count { it.state == HandState.GRIP })
            var peakRoll = 0f
            var peakSteer = 0f
            for (i in listOf(5, 6, 7, 12, 13, 14)) {
                val roll = results[i].pose.roll - results[i - 1].pose.roll
                val steer = results[i].pose.steer - results[i - 1].pose.steer
                val message = "width=$width survivor=$survivor frame=$i rollStep=$roll steerStep=$steer"
                peakRoll = maxOf(peakRoll, abs(roll - .013f))
                peakSteer = maxOf(peakSteer, abs(steer - .008f))
                assertTrue(message, roll in .008f.. .018f)
                assertTrue(message, abs(steer - .008f) < .012f)
            }
            println("moving handoff width=$width survivor=$survivor maxRollStepErrorRad=$peakRoll maxSteerStepErrorRad=$peakSteer")
        }
    }

    @Test fun freePracticeKeepsLeftAuthorityAcrossThrottleAndRebasesOnHandoff() {
        val geometry = MotoGeometry(BASE_GRIP_WIDTH)
        var index = 0L
        val control = GripControl(geometry, preferLeftDirection = true)
        fun step(left: MotoPose?, right: MotoPose, twist: Float, drop: Float = 0f): BenchOutput {
            val now = ++index * BenchTrace.periodNs
            fun hand(side: HandSide, pose: MotoPose, twist: Float, drop: Float) = HandInput(
                geometry.position(side.grip, pose) + Meters(y = -drop),
                geometry.direction(side.grip, Meters(y = kotlin.math.cos(twist), z = kotlin.math.sin(twist)), pose),
                .8f, .8f, null,
            )
            return control.advance(HandFrame(now, now, left?.let { hand(HandSide.LEFT, it, 0f, 0f) },
                hand(HandSide.RIGHT, right, twist, drop)), now)
        }
        val neutral = MotoPose()
        val both = step(neutral, neutral, 0f)
        assertEquals(GripAuthority.LEFT, both.authority)
        val idleDrift = step(neutral, neutral, 0f, .03f)
        assertEquals(GripAuthority.LEFT, idleDrift.authority)
        assertEquals(HandState.GRIP, idleDrift.right.state)
        assertEquals(both.pose, idleDrift.pose)
        val onset = step(neutral, neutral, .55f, .03f)
        assertEquals(GripAuthority.LEFT, onset.authority)
        assertEquals(both.pose, onset.pose)
        repeat(8) {
            val held = step(neutral, neutral, .55f, .03f)
            assertEquals(1f, held.throttle, 0f)
            assertEquals(onset.pose, held.pose)
            assertEquals(HandState.GRIP, held.right.state)
        }
        val turn = MotoPose(roll = .05f, steer = .025f)
        val leftTurn = step(turn, neutral, .55f, .03f)
        assertEquals(GripAuthority.LEFT, leftTurn.authority)
        assertTrue(leftTurn.pose.roll > .03f)
        val rightTakesOver = step(null, neutral, .55f, .03f)
        assertEquals(GripAuthority.RIGHT, rightTakesOver.authority)
        assertEquals(leftTurn.pose, rightTakesOver.pose)
        assertEquals(1f, rightTakesOver.throttle, 0f)
        val rightTurn = step(null, turn, .55f, .03f)
        assertTrue(rightTurn.pose.roll > rightTakesOver.pose.roll + .02f)
        val leftReturns = step(rightTurn.pose, turn, .55f, .03f)
        assertEquals(GripAuthority.LEFT, leftReturns.authority)
        assertEquals(rightTurn.pose, leftReturns.pose)
        step(leftReturns.pose, leftReturns.pose, .063f, .03f)
        val coast = step(leftReturns.pose, leftReturns.pose, 0f, .03f)
        assertEquals(GripAuthority.LEFT, coast.authority)
        assertEquals(Response.SINGLE, coast.response)
        assertEquals(0f, coast.throttle, 0f)
        assertEquals(leftReturns.pose, coast.pose)
        val counterTurn = step(coast.pose.copy(roll = coast.pose.roll - .04f), coast.pose, 0f)
        assertEquals(GripAuthority.LEFT, counterTurn.authority)
        assertTrue(counterTurn.pose.roll < coast.pose.roll - .025f)
    }

    @Test fun ambiguousPositionKeepsThePreviousSingleHandBranch() {
        val geometry = MotoGeometry(0f)
        val solver = GripSolver(geometry)
        val side = HandSide.RIGHT
        fun positions(steer: Float): Pair<MotoPose, MotoPose> {
            val a = MotoPose(roll = .12f, steer = steer)
            val b = MotoPose(steer = -steer)
            val p = geometry.position(side.grip, a)
            val unrolled = geometry.position(side.grip, b)
            return a to b.copy(roll = atan2(p.y, p.x) - atan2(unrolled.y, unrolled.x))
        }
        var (leftBranch, rightBranch) = positions(.24f)
        for (i in 0..11) {
            val (a, b) = positions(.24f + i * .009f)
            val point = geometry.position(side.grip, a)
            assertTrue((geometry.position(side.grip, b) - point).length() < 1e-5f)
            val measurement = GripSample(side, point + Meters(z = if (i % 2 == 0) .0003f else -.0003f))
            leftBranch = solver.fit(leftBranch, listOf(measurement), .08f)
            rightBranch = solver.fit(rightBranch, listOf(measurement), .08f)
            assertTrue(leftBranch.steer > .15f && rightBranch.steer < -.15f)
            assertTrue(solver.residual(measurement, leftBranch) < .006f &&
                solver.residual(measurement, rightBranch) < .006f)
        }
    }

    @Test fun leverCanDockAtDistalJointAndPullWithoutJumpingToTheTip() {
        for (width in widths) for (side in HandSide.entries) {
            val geometry = MotoGeometry(width)
            val control = GripControl(geometry)
            fun sample(i: Int, pull: Float, tipOffset: Meters): BenchOutput {
                val pose = if (side == HandSide.LEFT) MotoPose(leftLever = pull) else MotoPose(rightLever = pull)
                val distal = geometry.position(side.contact, pose) + Meters(y = .012f, z = -.020f)
                val hand = HandInput(geometry.position(side.grip, MotoPose()), Meters(y = 1f), .75f,
                    .60f + pull, distal + tipOffset, reachingLever = true, indexDistal = distal)
                val time = i * BenchTrace.periodNs
                return control.advance(HandFrame(time, time, hand.takeIf { side == HandSide.LEFT },
                    hand.takeIf { side == HandSide.RIGHT }), time)
            }
            val extended = Meters(y = .02f)
            sample(1, 0f, extended)
            sample(2, 0f, extended)
            val docked = sample(3, 0f, extended)
            assertEquals(HandState.LEVER, if (side == HandSide.LEFT) docked.left.state else docked.right.state)
            fun angle(out: BenchOutput) = if (side == HandSide.LEFT) out.pose.leftLever else out.pose.rightLever
            assertEquals(0f, angle(docked), 0f)
            val curled = Meters(z = .025f)
            assertEquals(0f, angle(sample(4, 0f, curled)), 0f)
            val light = angle(sample(5, .13f, curled))
            val heavy = angle(sample(6, .25f, curled))
            assertTrue("width=$width side=$side light=$light heavy=$heavy", light > 0f && heavy > light)
        }
    }

    @Test fun brakeTracksFingerBendWhileBarMovesAndReleasesOnSustainedSeparation() {
        for (width in widths) {
            val geometry = MotoGeometry(width)
            val control = GripControl(geometry)
            val contact = geometry.position(Node.RIGHT_CONTACT, MotoPose())
            val palm = geometry.position(Node.RIGHT_GRIP, MotoPose())
            var i = 0
            fun sample(curl: Float, bar: MotoPose = MotoPose(), gap: Float = 0f): BenchOutput {
                val left = HandInput(geometry.position(Node.LEFT_GRIP, bar), Meters(y = 1f), .8f, .8f, null)
                val right = HandInput(palm, Meters(y = 1f), .84f, curl, contact + Meters(y = gap), reachingLever = true)
                val time = ++i * BenchTrace.periodNs
                return control.advance(HandFrame(time, time, left, right), time)
            }
            repeat(3) { sample(.35f) }
            val half = sample(.60f)
            assertEquals(.5f, half.brake, .0001f)
            val moved = sample(.60f, MotoPose(steer = .07f, roll = .02f))
            assertTrue(abs(moved.pose.steer) + abs(moved.pose.roll) > .035f)
            assertEquals(HandState.LEVER, moved.right.state)
            assertEquals(half.brake, moved.brake, 0f)
            assertEquals(1f, sample(.82f).brake, 0f)
            val relaxed = sample(.38f)
            assertEquals(0f, relaxed.brake, 0f)
            assertEquals(HandState.LEVER, relaxed.right.state)
            val brief = sample(.82f, gap = .051f)
            assertTrue(checkNotNull(brief.right.residual) > .045f)
            assertEquals(1f, brief.brake, 0f)
            assertEquals(1f, sample(.82f).brake, 0f)
            repeat(3) { assertEquals(1f, sample(.82f, gap = .051f).brake, 0f) }
            val lost = sample(.82f, gap = .051f)
            assertEquals(HandReason.LEVER_OFF_TRACK, lost.right.reason)
            assertEquals(0f, lost.brake, 0f)
        }
    }

    @Test fun brakeAcquiresBeforeTravelAndRequiresReturnToZero() {
        for (width in widths) {
            val results = trace(width)
            fun cases(label: String) = results.filter { it.first.label == label }.map { it.second }
            val dock = cases("right_dock")
            assertTrue(dock.first().throttle > .5f)
            assertEquals(HandState.LEVER, dock.last().right.state)
            assertEquals(0f, dock.last().throttle, 0f)
            assertEquals(0f, dock.last().brake, 0f)
            val pulled = cases("right_pull")
            val brakeValues = pulled.map { it.brake }
            assertTrue("width=$width brake=$brakeValues", pulled.zipWithNext().all { (a, b) ->
                a.brake < b.brake || a.brake == 1f && b.brake == 1f
            })
            val only = cases("brake_only").single()
            assertTrue(only.brake > .55f)
            assertEquals(HandState.FREE, only.left.state)
            assertEquals(pulled.last().pose.roll, only.pose.roll, 0f)
            assertEquals(pulled.last().pose.steer, only.pose.steer, 0f)
            assertEquals(0f, cases("brake_lost").single().brake, 0f)
            assertTrue(cases("right_twisted_regrab").all { it.right.state == HandState.GRIP && it.awaitingZero && it.throttle == 0f })
            assertTrue(!cases("right_zero").single().awaitingZero)
            assertTrue(cases("right_gas_again").single().throttle > .65f)
            assertEquals(1, cases("left_pull").count { it.leftTrigger })
            assertEquals(1, cases("left_pull_again").count { it.leftTrigger })
            val leverExit = cases("lever_out_of_range").single()
            assertEquals(HandReason.LEVER_OFF_TRACK, leverExit.right.reason)
            assertEquals(0f, leverExit.brake, 0f)
            val geometry = MotoGeometry(width)
            val dockedAtOffset = GripControl(geometry)
            val finger = geometry.position(Node.RIGHT_CONTACT, MotoPose(rightLever = .27f))
            val hand = HandInput(geometry.position(Node.RIGHT_GRIP, MotoPose()),
                Meters(y = 1f), .7f, .3f, finger, reachingLever = true)
            for (i in 1L..5L) {
                val time = i * BenchTrace.periodNs
                val result = dockedAtOffset.advance(HandFrame(time, time, null, hand), time)
                if (i >= 3L) assertEquals(HandState.LEVER, result.right.state)
                assertEquals(0f, result.brake, 0f)
            }
        }
    }

    @Test fun renderedRodContactSurvivesPalmDriftAndEndsOnActualSeparationOrTrackingLoss() {
        for (width in widths) {
            val geometry = MotoGeometry(width)
            val control = GripControl(geometry, captureBrake = true)
            val contact = geometry.position(Node.RIGHT_CONTACT, MotoPose())
            val palm = geometry.position(Node.RIGHT_GRIP, MotoPose())
            var i = 0
            fun sample(curl: Float, gap: Float = 0f, palmGap: Float = 0f,
                packetAge: Long = 0L, tracked: Boolean = true): BenchOutput {
                val time = ++i * BenchTrace.periodNs + packetAge
                val received = time - packetAge
                val fullPose = MotoPose(rightLever = geometry.leverTravel)
                val span = geometry.rightLeverSpan(fullPose)
                val normal = geometry.direction(Node.RIGHT_LEVER, Meters(y = 1f), fullPose)
                val tip = if (gap == 0f) contact else span.start + (span.end - span.start) * .5f + normal * gap
                val hand = HandInput(palm + Meters(y = palmGap), Meters(y = 1f), .84f, curl, tip,
                    reachingLever = true, indexDistal = tip + Meters(x = .020f))
                return control.advance(HandFrame(received, received, null, hand.takeIf { tracked }), time)
            }
            fun dock() {
                repeat(3) { i ->
                    val out = sample(.35f)
                    val trace = checkNotNull(out.rightBrakeTrace)
                    assertEquals(i + 1, trace.dockFrames)
                    assertTrue(checkNotNull(trace.releasedGapM) < .01f)
                    assertEquals(0f, out.brake, 0f)
                    if (i == 2) assertEquals(.35f, checkNotNull(trace.neutralCurl), 0f)
                }
            }
            dock()
            repeat(5) {
                val held = sample(.85f, gap = .051f)
                assertEquals(BrakeContact.LEVER_BODY, held.right.brakeContact)
                assertEquals(1f, held.brake, 0f)
                val trace = checkNotNull(held.rightBrakeTrace)
                assertTrue(checkNotNull(trace.rodGapM) < checkNotNull(trace.landmarkGapM))
                assertEquals(held.brake, checkNotNull(trace.candidateDemand), 0f)
            }
            val opened = sample(.35f)
            assertEquals(0f, opened.brake, 0f)
            assertEquals(HandState.LEVER, opened.right.state)
            repeat(5) {
                val held = sample(.85f, gap = .051f, palmGap = .09f)
                assertEquals(BrakeContact.LEVER_BODY, held.right.brakeContact)
                assertEquals(1f, held.brake, 0f)
            }
            repeat(3) { assertEquals(BrakeContact.GRACE, sample(.85f, gap = .061f).right.brakeContact) }
            val unsupported = sample(.85f, gap = .061f)
            assertEquals(HandReason.LEVER_OFF_TRACK, unsupported.right.reason)
            assertEquals(BrakeExit.GRACE_EXPIRED, unsupported.rightBrakeTrace?.exit)
            assertEquals(0f, unsupported.brake, 0f)
            dock()
            assertEquals(1f, sample(.85f, gap = .051f).brake, 0f)
            val hardExit = sample(.85f, gap = .10f)
            assertEquals(HandReason.LEVER_OFF_TRACK, hardExit.right.reason)
            assertEquals(BrakeExit.HARD_SEPARATION, hardExit.rightBrakeTrace?.exit)
            assertEquals(0f, hardExit.brake, 0f)
            repeat(4) { assertEquals(0f, sample(.85f, gap = .10f).brake, 0f) }
            dock()
            assertEquals(1f, sample(.85f).brake, 0f)
            val missing = sample(.85f, tracked = false)
            assertEquals(HandReason.LOST, missing.right.reason)
            assertEquals(BrakeExit.HAND_UNAVAILABLE, missing.rightBrakeTrace?.exit)
            assertEquals(0f, missing.brake, 0f)
            dock()
            assertEquals(1f, sample(.85f).brake, 0f)
            val stale = sample(.85f, packetAge = GRIP_SAMPLE_MAX_AGE_NS + 1)
            assertEquals(HandReason.STALE, stale.right.reason)
            assertEquals(0f, stale.brake, 0f)
        }
    }

    @Test fun dockingWhileTheOtherHandMovesDoesNotBrake() {
        for (width in widths) for (motion in listOf(MotoPose(roll = .08f), MotoPose(steer = .07f))) {
            val model = MotoGeometry(width)
            val zero = MotoPose()
            val control = GripControl(model, preferLeftDirection = true)
            val right = HandInput(model.position(Node.RIGHT_GRIP, zero), Meters(y = 1f), .3f, .2f,
                model.position(Node.RIGHT_CONTACT, zero), reachingLever = true)
            fun step(i: Int, leftPose: MotoPose, r: HandInput?): BenchOutput {
                val left = HandInput(model.position(Node.LEFT_GRIP, leftPose), Meters(y = 1f), .8f, .8f, null)
                val time = BenchTrace.periodNs * i
                return control.advance(HandFrame(time, time, left, r), time)
            }
            val grip = right.copy(curl = .8f, indexCurl = .8f, finger = null, reachingLever = false)
            val before = step(1, zero, grip)
            assertEquals(HandState.GRIP, before.right.state)
            assertEquals(GripAuthority.LEFT, before.authority)
            step(2, zero, right)
            step(3, zero, right)
            val docked = step(4, motion, right)
            assertEquals(HandState.GRIP, docked.left.state)
            assertEquals(HandState.LEVER, docked.right.state)
            assertEquals(GripAuthority.LEFT, docked.authority)
            assertEquals(Response.SINGLE, docked.response)
            assertTrue(abs(docked.pose.roll) + abs(docked.pose.steer) > .035f)
            assertEquals(0f, docked.brake, 0f)
            assertEquals(0f, docked.throttle, 0f)
            assertEquals(0f, docked.pose.rightLever, 0f)
        }
    }

    @Test fun persistentDisplayedGripConflictCutsThrottleAndCannotRegrabFromFarAway() {
        for (width in widths) {
            val model = MotoGeometry(width)
            val control = GripControl(model)
            fun step(i: Int, conflicting: Boolean, twist: Float): BenchOutput {
                val roll = if (conflicting) .12f else 0f
                val left = HandInput(model.position(Node.LEFT_GRIP, MotoPose(roll = roll)),
                    Meters(y = 1f), .8f, .8f, null)
                val right = HandInput(model.position(Node.RIGHT_GRIP, MotoPose(roll = -roll)),
                    Meters(y = kotlin.math.cos(twist), z = kotlin.math.sin(twist)), .8f, .8f, null)
                val time = BenchTrace.periodNs * i
                return control.advance(HandFrame(time, time, left, right), time)
            }
            step(1, false, 0f)
            val transient = (2..4).map { step(it, true, .46f) }
            assertTrue(transient.all { it.left.state == HandState.GRIP && it.right.state == HandState.GRIP && it.throttle > .95f })
            step(5, false, .46f)
            val persistent = (6..31).map { step(it, true, .46f) }
            assertTrue(persistent.take(5).all { it.throttle > .95f })
            val released = persistent.indexOfFirst { it.right.reason == HandReason.DISPLAY_OFF_TRACK }
            assertTrue(released in 6..8)
            assertEquals(HandReason.DISPLAY_OFF_TRACK, persistent[released].left.reason)
            assertTrue(persistent.drop(released).all { it.right.state == HandState.FREE && it.throttle == 0f })
            assertEquals(HandReason.FAR, persistent.last().right.reason)
            assertEquals(0f, step(32, false, .46f).throttle, 0f)
            step(33, false, 0f)
            assertTrue(step(34, false, .46f).throttle > .95f)
        }
    }

    @Test fun throttlePreservesFineControlAndReachesFullWithLessTwist() {
        assertEquals(0f, throttleForTwist(.07f), 0f)
        assertEquals((.11f - .07f) / .58f, throttleForTwist(.11f), .00001f)
        assertEquals((.15f - .07f) / .58f, throttleForTwist(.15f), .00001f)
        assertTrue(throttleForTwist(.15f + .00001f) - throttleForTwist(.15f) in 0f.. .00004f)
        assertTrue(throttleForTwist(.44f) > .94f)
        assertEquals(1f, throttleForTwist(.46f), .00001f)
    }

    @Test fun publishedLiveOutputCannotSurvivePauseOrMissingProducer() {
        val t = 1_000_000_000L
        val published = BenchOutput(timeNs = t, throttle = .85f)
        val foreground = BenchLifetime(foreground = true, generation = 4)
        assertTrue(liveOutputIsCurrent(published, 4, foreground, t + 16_000_000L))
        assertTrue(!liveOutputIsCurrent(published, 4, foreground, t + GRIP_SAMPLE_MAX_AGE_NS + 1))
        assertTrue(!liveOutputIsCurrent(published, 4, foreground.copy(foreground = false), t + 16_000_000L))
        assertTrue(!liveOutputIsCurrent(published, 4, foreground.copy(generation = 6), t + 16_000_000L))
    }

    @Test fun leverAcceptsBentIndexOnlyAtCloseRangeAndStillRequiresThreeSamples() {
        for (width in widths) for (side in HandSide.entries) {
            val geometry = MotoGeometry(width)
            val pose = MotoPose()
            fun run(offset: Float, curl: Float, samples: Int): BenchOutput {
                val control = GripControl(geometry)
                val hand = HandInput(geometry.position(side.grip, pose), Meters(y = 1f), curl, .60f,
                    geometry.position(side.contact, pose) + Meters(y = offset), reachingLever = false)
                return (1..samples).map { i ->
                    val time = i * BenchTrace.periodNs
                    control.advance(HandFrame(time, time, hand.takeIf { side == HandSide.LEFT },
                        hand.takeIf { side == HandSide.RIGHT }), time)
                }.last()
            }
            fun BenchOutput.decision() = if (side == HandSide.LEFT) left else right
            assertEquals(HandState.GRIP, run(.020f, .70f, 2).decision().state)
            val docked = run(.020f, .70f, 3)
            assertEquals(if (side == HandSide.LEFT) HandState.LEVER else HandState.GRIP, docked.decision().state)
            assertEquals(0f, docked.brake, 0f)
            assertTrue(!docked.leftTrigger)
            assertEquals(HandState.GRIP, run(.029f, .70f, 4).decision().state)
            assertEquals(HandState.GRIP, run(.020f, .63f, 4).decision().state)
        }
    }

    @Test fun rightBrakeSeparatesGraspFromIntentAndCanDockOnVisibleRod() {
        for (width in widths) {
            val geometry = MotoGeometry(width)
            val control = GripControl(geometry)
            val span = geometry.rightLeverSpan(MotoPose())
            val nearInnerRod = span.start + (span.end - span.start) * .22f
            val originalLandmark = geometry.position(Node.RIGHT_CONTACT, MotoPose())
            val nearRod = nearInnerRod + (originalLandmark - nearInnerRod) * .27f
            assertTrue((nearRod - originalLandmark).length() > .032f)
            var i = 0
            fun sample(index: Float, finger: Meters, reaching: Boolean = false): BenchOutput {
                val time = ++i * BenchTrace.periodNs
                val hand = HandInput(geometry.position(Node.RIGHT_GRIP, MotoPose()), Meters(y = 1f),
                    .82f, index, finger, reachingLever = reaching, indexDistal = finger + Meters(y = .018f))
                return control.advance(HandFrame(time, time, null, hand), time)
            }
            for (index in listOf(.56f, .60f, .64f, .73f)) {
                val gripping = sample(index, originalLandmark)
                assertEquals(HandState.GRIP, gripping.right.state)
                assertEquals(0f, gripping.brake, 0f)
            }
            repeat(2) { assertEquals(HandState.GRIP, sample(.48f, nearRod, reaching = true).right.state) }
            val docked = sample(.48f, nearRod, reaching = true)
            assertEquals(HandState.LEVER, docked.right.state)
            assertEquals(0f, docked.brake, 0f)
            assertTrue(sample(.72f, nearRod).brake > .4f)
        }
    }

    @Test fun firstFistNearLeverNeverBrakesInFreePractice() {
        val legacy = BrakeIntentFixture(requireGrip = false)
        repeat(4) { legacy.sample(support = .30f, index = .16f) }
        assertTrue(legacy.sample(support = .85f, index = .82f).brake > .9f)

        val ride = BrakeIntentFixture()
        repeat(10) {
            for ((support, index) in listOf(.12f to .09f, .30f to .16f, .51f to .20f)) {
                repeat(4) {
                    val beforeGrip = ride.sample(support, index)
                    assertEquals(HandState.FREE, beforeGrip.right.state)
                    assertEquals(0f, beforeGrip.brake, 0f)
                    assertEquals(0, beforeGrip.rightBrakeTrace?.dockFrames)
                }
            }
            repeat(4) {
                val fist = ride.sample(support = .85f, index = .82f)
                assertEquals(HandState.GRIP, fist.right.state)
                assertEquals(0f, fist.brake, 0f)
                assertEquals(GripAuthority.LEFT, fist.authority)
            }
        }
    }

    @Test fun brakeAfterGripRespondsOnFirstPullAndRequiresNewIntentAfterLoss() {
        val ride = BrakeIntentFixture()
        repeat(10) {
            assertEquals(HandState.GRIP, ride.sample(.85f, .82f).right.state)
            // The first two reaching frames cannot carry over from the approach.
            repeat(2) {
                val reaching = ride.sample(.62f, .20f)
                assertEquals(HandState.GRIP, reaching.right.state)
                assertEquals(true, reaching.rightBrakeTrace?.extensionReady)
            }
            val docked = ride.sample(.62f, .20f)
            assertEquals(HandState.LEVER, docked.right.state)
            assertEquals(0f, docked.brake, 0f)
            val light = ride.sample(.84f, .35f, twist = .4f)
            assertEquals(.25f, light.brake, .0001f)
            assertEquals(0f, light.throttle, 0f)
            assertEquals(GripAuthority.LEFT, light.authority)
            assertEquals(1f, ride.sample(.84f, .80f).brake, 0f)

            val lost = ride.sample(.84f, .80f, stale = true)
            assertEquals(HandState.FREE, lost.right.state)
            assertEquals(0f, lost.brake, 0f)
            repeat(4) {
                val extendedRegrip = ride.sample(.62f, .20f)
                assertEquals(HandState.GRIP, extendedRegrip.right.state)
                assertEquals(false, extendedRegrip.rightBrakeTrace?.extensionReady)
                assertEquals(0f, extendedRegrip.brake, 0f)
            }
        }
    }

    @Test fun brakeUsesVisibleRodAndCapturesTheFirstPullAfterASingleContact() {
        val display = MotoPose(roll = .18f)
        for (useDisplayedPose in listOf(false, true)) {
            val ride = BrakeIntentFixture()
            val reference = display.takeIf { useDisplayedPose }
            assertEquals(HandState.GRIP, ride.sample(.85f, .90f).right.state)
            val touch = ride.sample(.75f, .50f, fingerPose = display, displayedPose = reference)
            assertEquals(HandState.GRIP, touch.right.state)
            assertEquals(0f, touch.brake, 0f)
            assertEquals(useDisplayedPose, touch.rightBrakeTrace?.canDock)
            val pull = ride.sample(.85f, .75f, twist = .4f, fingerPose = display, displayedPose = reference)
            assertEquals(false, pull.rightBrakeTrace?.canDock)
            assertEquals(useDisplayedPose, pull.rightBrakeTrace?.capturedByPull)
            assertEquals(GripAuthority.LEFT, pull.authority)
            if (useDisplayedPose) {
                assertEquals(HandState.LEVER, pull.right.state)
                assertEquals(.5f, pull.brake, .0001f)
                assertEquals(0f, pull.throttle, 0f)
            } else assertEquals(0f, pull.brake, 0f)
        }
    }

    @Test fun splitFingerApproachDistinguishesFirstBrakePullFromClosingAFist() {
        for (closeFist in listOf(false, true)) {
            val ride = BrakeIntentFixture()
            repeat(2) { assertEquals(0f, ride.sample(.30f, .16f).brake, 0f) }
            for (support in listOf(.57f, .65f, .70f)) {
                val approach = ride.sample(support, .43f)
                assertEquals(0f, approach.brake, 0f)
                assertEquals(GripAuthority.LEFT, approach.authority)
            }
            val firstPull = if (closeFist) ride.sample(.95f, .84f) else ride.sample(.75f, .56f)
            assertEquals(if (closeFist) 0f else .2f, firstPull.brake, .0001f)
            assertEquals(GripAuthority.LEFT, firstPull.authority)
            if (closeFist) {
                assertEquals(BrakeExit.FIST_CLOSURE, firstPull.rightBrakeTrace?.exit)
                repeat(3) { assertEquals(0f, ride.sample(.95f, .84f).brake, 0f) }
            }
        }
    }

    @Test fun nearRodPullCannotUseAnExpiredInterruptedOrUnconfirmedTouch() {
        for (case in listOf("expired", "tracking loss", "hand off grip", "rod separation", "never touched")) {
            val ride = BrakeIntentFixture()
            ride.sample(.85f, .92f)
            if (case != "never touched") assertEquals(true, ride.sample(.75f, .50f).rightBrakeTrace?.canDock)
            when (case) {
                "expired" -> repeat(8) { assertEquals(0f, ride.sample(.60f, .54f).brake, 0f) }
                "tracking loss" -> ride.sample(.75f, .50f, stale = true)
                "hand off grip" -> ride.sample(.20f, .50f)
                "rod separation" -> ride.sample(.75f, .50f, fingerGap = .12f)
            }
            val pull = ride.sample(.85f, .92f)
            assertEquals(case, 0f, pull.brake, 0f)
            assertEquals(case, HandState.GRIP, pull.right.state)
        }
    }

    @Test fun brakingThenRegrippingAtANewAngleAllowsImmediateRelativeThrottle() {
        for (route in listOf("continuous", "lost tracking", "finger lost", "late", "no brake", "reset",
            "near while closing fist", "left grip area", "near but expired", "interrupted near grip")) {
            val ride = BrakeIntentFixture(relativeBrakeRegrip = true)
            val display = MotoPose().takeIf {
                route in listOf("near while closing fist", "left grip area", "near but expired", "interrupted near grip")
            }
            assertEquals(0f, ride.sample(.85f, .90f).throttle, 0f)
            repeat(3) { ride.sample(.75f, .38f) }
            val onRod = ride.sample(.82f, if (route == "no brake") .38f else .60f)
            assertEquals(HandState.LEVER, onRod.right.state)
            assertEquals(0f, onRod.throttle, 0f)
            if (route != "no brake") assertTrue(onRod.brake > 0f)
            ride.sample(.85f, .90f, fingerGap = .12f, stale = route == "lost tracking",
                fingerTracked = route != "finger lost", displayedPose = display)
            if (route == "late") repeat(11) { ride.sample(.40f, .85f, fingerGap = .12f) }
            if (display != null) repeat(if (route == "near but expired") 20 else 16) { frame ->
                val partial = ride.sample(.85f, .55f, fingerGap = .12f, displayedPose = display,
                    leastCurl = .55f, palmGap = if (route == "left grip area" && frame == 5) .06f else 0f,
                    stale = route == "interrupted near grip" && frame == 5)
                assertEquals(HandState.FREE, partial.right.state)
                assertEquals(0f, partial.throttle, 0f)
            }
            val backOnGrip = ride.sample(.85f, .90f, twist = .33f, fingerGap = .12f, reset = route == "reset",
                displayedPose = display, leastCurl = display?.let { .85f })
            assertEquals(HandState.GRIP, backOnGrip.right.state)
            assertEquals(0f, backOnGrip.throttle, 0f)
            assertEquals(0f, backOnGrip.brake, 0f)
            assertEquals(GripAuthority.LEFT, backOnGrip.authority)
            val shouldRecenter = route == "continuous" || route == "near while closing fist"
            assertEquals(route, shouldRecenter, backOnGrip.throttleZeroEvent == ThrottleZeroEvent.BRAKE_REGRIP)
            val after = ride.sample(.85f, .90f, twist = .44f, fingerGap = .12f, reset = route == "reset")
            if (shouldRecenter) {
                assertTrue(after.throttle in .06f.. .08f)
                assertEquals(0f, ride.sample(.85f, .90f, twist = .33f, fingerGap = .12f).throttle, 0f)
            } else assertEquals(route, 0f, after.throttle, 0f)
        }
    }

    private class BrakeIntentFixture(requireGrip: Boolean = true, private val relativeBrakeRegrip: Boolean = false) {
        private val model = MotoGeometry(BASE_GRIP_WIDTH)
        private val zero = MotoPose()
        private val grip = GripControl(model, captureBrake = true, preferLeftDirection = true,
            requireGripBeforeBrake = requireGrip)
        private var step = 0L

        fun sample(support: Float, index: Float, twist: Float = 0f, stale: Boolean = false,
                   fingerPose: MotoPose = zero, displayedPose: MotoPose? = null,
                   fingerGap: Float = 0f, fingerTracked: Boolean = true, reset: Boolean = false,
                   leastCurl: Float? = null, palmGap: Float = 0f): BenchOutput {
            val t = ++step * BenchTrace.periodNs
            val left = HandInput(model.position(Node.LEFT_GRIP, zero), Meters(y = 1f), .85f, .85f, null)
            val right = HandInput(model.position(Node.RIGHT_GRIP, zero) + Meters(y = palmGap),
                Meters(y = kotlin.math.cos(twist), z = kotlin.math.sin(twist)),
                (3 * support + index) / 4, index,
                (model.position(Node.RIGHT_CONTACT, fingerPose) + Meters(z = fingerGap)).takeIf { fingerTracked },
                reachingLever = index < .52f && support - index > .12f, leastFingerCurl = leastCurl)
            val received = if (stale) t - GRIP_SAMPLE_MAX_AGE_NS - 1 else t
            return grip.advance(HandFrame(received, received, left, right), t,
                allowThrottleRecenter = relativeBrakeRegrip, requireThrottleRecenter = reset,
                displayedBrakePose = displayedPose)
        }
    }

    @Test fun legalEdgeOffTrackAndDoubleHandConflict() {
        for (width in widths) {
            val results = trace(width)
            fun cases(label: String) = results.filter { it.first.label == label }.map { it.second }
            val sweep = cases("solo_limit") + cases("solo_at_edge")
            assertTrue(sweep.all { it.left.state == HandState.GRIP })
            assertTrue(sweep.last().pose.roll > .60f)
            val out = cases("solo_beyond").first { it.left.reason == HandReason.OFF_TRACK }
            assertTrue(checkNotNull(out.left.residual) > .065f)
            assertEquals(HandReason.FAR, cases("far_regrab").single().left.reason)
            val normal = cases("normal_push")
            assertEquals(HandState.GRIP, normal.first().left.state)
            assertTrue(normal.any { it.left.reason == HandReason.OFF_TRACK })
            assertTrue(normal.all { abs(it.pose.roll) < .08f && abs(it.pose.steer) < .19f })
            val conflict = cases("conflict")
            assertTrue(conflict.all { it.left.state == HandState.GRIP && it.right.state == HandState.GRIP })
            assertEquals(Response.CONFLICT, conflict.last().response)
            assertTrue(abs(conflict.last().pose.roll) < .045f && conflict.last().pose.steer < -.025f)
            assertEquals(conflict.last().pose, cases("handoff").single().pose)
            assertTrue(cases("handoff_still").all { it.pose == conflict.last().pose })
            assertTrue(cases("after_handoff").last().pose.roll > conflict.last().pose.roll + .03f)
            val probe = if (width == BASE_GRIP_WIDTH) "baseline_only_grab" else "narrow_only_grab"
            assertEquals(HandReason.ACQUIRED, cases(probe).single().right.reason)
            val other = if (width == BASE_GRIP_WIDTH) "narrow_only_grab" else "baseline_only_grab"
            assertEquals(HandReason.FAR, cases(other).single().right.reason)
        }
    }
}
