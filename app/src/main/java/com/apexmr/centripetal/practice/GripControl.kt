package com.apexmr.centripetal.practice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

internal const val BASE_GRIP_WIDTH = 0.64f
internal const val NARROW_GRIP_WIDTH = 0.54f
internal const val GRIP_SAMPLE_MAX_AGE_NS = 80_000_000L
private const val DISPLAY_GRIP_LIMIT_M = 0.075f
private const val DISPLAY_GRIP_GRACE_NS = 100_000_000L
private const val THROTTLE_ZERO = 0.07f
private const val THROTTLE_KNEE = 0.15f
private const val THROTTLE_FULL = 0.46f
private const val LEVER_CONTACT_LIMIT_M = 0.045f
private const val BRAKE_DOCK_PALM_LIMIT_M = 0.065f
private const val BRAKE_BODY_DOCK_GAP_M = 0.015f
private const val BRAKE_INTENT_EXTENSION = 0.08f

internal fun throttleForTwist(twist: Float): Float {
    val kneeOutput = (THROTTLE_KNEE - THROTTLE_ZERO) / 0.58f
    return if (twist <= THROTTLE_KNEE) ((twist - THROTTLE_ZERO) / 0.58f).coerceAtLeast(0f)
    else (kneeOutput + (1f - kneeOutput) * (twist - THROTTLE_KNEE) / (THROTTLE_FULL - THROTTLE_KNEE))
        .coerceAtMost(1f)
}

internal data class HandInput(
    val palm: Meters,
    val palmNormal: Meters,
    val curl: Float,
    val indexCurl: Float,
    val finger: Meters?,
    val reachingLever: Boolean = false,
    val indexDistal: Meters? = null,
    val indexBends: IndexBends? = null,
)

internal data class IndexBends(val intermediateRad: Float, val distalRad: Float) {
    val curl get() = ((intermediateRad + distalRad) / 2.45f).coerceIn(0f, 1f)
}

internal data class HandFrame(
    val sourceTime: Long,
    val receivedNs: Long,
    val left: HandInput?,
    val right: HandInput?,
) {
    operator fun get(side: HandSide) = if (side == HandSide.LEFT) left else right
}

internal enum class HandState { FREE, GRIP, LEVER }
internal enum class HandReason { LOST, STALE, OPEN, FAR, ACQUIRED, FOLLOWING, OFF_TRACK, DISPLAY_OFF_TRACK,
    DOCKING, DOCKED, SQUEEZING, LEVER_OFF_TRACK }
internal enum class Response { HOLD, SINGLE, SHARED, CONFLICT, TRANSFER }

internal enum class BrakeContact { LANDMARK, LEVER_BODY, GRACE }
internal data class HandDecision(
    val state: HandState,
    val reason: HandReason,
    val residual: Float? = null,
    val brakeContact: BrakeContact? = null,
)
internal data class BenchOutput(
    val timeNs: Long = 0,
    val sourceTime: Long? = null,
    val pose: MotoPose = MotoPose(),
    val left: HandDecision = HandDecision(HandState.FREE, HandReason.LOST),
    val right: HandDecision = left,
    val throttle: Float = 0f,
    val brake: Float = 0f,
    val leftTrigger: Boolean = false,
    val response: Response = Response.HOLD,
    val awaitingZero: Boolean = true,
    val twist: Float? = null,
    val leftDisplayError: Float? = null,
    val rightDisplayError: Float? = null,
)

internal class GripControl(private val geometry: MotoGeometry, initial: MotoPose = MotoPose()) {
    private val solver = GripSolver(geometry)
    private val rightBrake = RightBrake(geometry)
    private var output = BenchOutput(pose = initial)
    private var lastTime: Long? = null
    private val latches = HandSide.entries.associateWith { Latch() }
    private var zero: Float? = null
    private var armed = false
    private var previousTwist: Float? = null
    private val previousPalms = arrayOfNulls<Meters>(HandSide.entries.size)
    private val handoffOffsets = arrayOfNulls<Meters>(HandSide.entries.size)
    private val displayExceededSince = arrayOfNulls<Long>(HandSide.entries.size)

    fun advance(input: HandFrame?, nowNs: Long): BenchOutput {
        val previous = output.pose
        val fresh = input?.takeIf { nowNs - it.receivedNs in 0..GRIP_SAMPLE_MAX_AGE_NS }
        val dt = lastTime?.let { ((nowNs - it) / 1e9f).coerceIn(0.008f, 0.032f) } ?: 0.016f
        lastTime = nowNs
        val window = 5f * dt
        val followingBrake = rightBrake.isDocked
        val decisions = HandSide.entries.map { side ->
            val hand = fresh?.get(side)
            val old = if (side == HandSide.LEFT) output.left else output.right
            decide(side, hand, old, previous, window,
                if (input != null && fresh == null) HandReason.STALE else HandReason.LOST)
        }
        val palms = HandSide.entries.mapNotNull { side ->
            if (decisions[side.ordinal].state == HandState.GRIP)
                GripSample(side, checkNotNull(fresh?.get(side)).palm)
            else null
        }
        val previousGrips = (if (output.left.state == HandState.GRIP) 1 else 0) +
            (if (output.right.state == HandState.GRIP) 2 else 0)
        val grips = (if (decisions[0].state == HandState.GRIP) 1 else 0) +
            (if (decisions[1].state == HandState.GRIP) 2 else 0)
        val transfer = grips != previousGrips && (grips != 0 || previousGrips != 0)
        val target = if (transfer) {
            val continuing = palms.mapNotNull { sample ->
                previousPalms[sample.side.ordinal]?.let { old ->
                    sample.copy(point = solver.jacobian(sample.side, previous).point + (sample.point - old))
                }
            }
            val next = solver.fit(previous, continuing, window)
            handoffOffsets.fill(null)
            if (previousGrips != 0) for (sample in palms) {
                handoffOffsets[sample.side.ordinal] = solver.jacobian(sample.side, next).point - sample.point
            }
            next
        } else {
            val aligned = palms.map { sample ->
                val index = sample.side.ordinal
                val offset = handoffOffsets[index] ?: return@map sample
                // Give back the alignment error only as the palm moves.
                val motion = (sample.point - checkNotNull(previousPalms[index])).length()
                val remaining = offset * (1f - 0.15f * motion / offset.length().coerceAtLeast(0.0001f)).coerceAtLeast(0f)
                handoffOffsets[index] = remaining
                sample.copy(point = sample.point + remaining)
            }
            solver.fit(previous, aligned, window, shared = aligned.size == 2)
        }
        val confirmed = decisions.toMutableList()
        val brakeReading = if (followingBrake && rightBrake.isDocked) {
            val sample = checkNotNull(fresh)
            rightBrake.follow(checkNotNull(sample.right), target, sample.receivedNs).also {
                confirmed[HandSide.RIGHT.ordinal] = it.decision
                if (!rightBrake.isDocked) latches.getValue(HandSide.RIGHT).clear()
            }
        } else null
        val residuals = HandSide.entries.map { side ->
            fresh?.get(side)?.let { solver.residual(GripSample(side, it.palm), target) }
        }
        for (side in HandSide.entries) {
            val i = side.ordinal
            val error = residuals[i]
            if (confirmed[i].state != HandState.GRIP || error == null || error <= DISPLAY_GRIP_LIMIT_M) {
                displayExceededSince[i] = null
                continue
            }
            val stamp = checkNotNull(fresh).receivedNs
            val first = displayExceededSince[i] ?: stamp.also { displayExceededSince[i] = it }
            if (stamp - first >= DISPLAY_GRIP_GRACE_NS) {
                confirmed[i] = HandDecision(HandState.FREE, HandReason.DISPLAY_OFF_TRACK, error)
                displayExceededSince[i] = null
                latches.getValue(side).clear()
            }
        }
        val left = confirmed[0]
        val right = confirmed[1]
        val retained = palms.filter { confirmed[it.side.ordinal].state == HandState.GRIP }
        if (retained.size != palms.size) {
            handoffOffsets.fill(null)
            for (sample in retained) {
                handoffOffsets[sample.side.ordinal] = solver.jacobian(sample.side, target).point - sample.point
            }
        }
        previousPalms.fill(null)
        for (sample in retained) previousPalms[sample.side.ordinal] = sample.point
        val response = when {
            transfer || retained.size != palms.size -> Response.TRANSFER
            retained.isEmpty() -> Response.HOLD
            retained.size == 1 -> Response.SINGLE
            retained.any { checkNotNull(residuals[it.side.ordinal]) - checkNotNull(decisions[it.side.ordinal].residual) > 0.008f } ->
                Response.CONFLICT
            else -> Response.SHARED
        }

        val rightHand = fresh?.right
        val phase = if (right.state == HandState.GRIP && rightHand != null) wristPhase(rightHand, target) else null
        if (right.state != HandState.GRIP || phase == null) armed = false
        // Preserve the reference across braking, release and lost tracking. A twisted regrip is not a new zero.
        if (phase != null && zero == null) zero = phase
        val twist = phase?.let { wrap(it - checkNotNull(zero)) }
        if (twist != null && (abs(twist) <= THROTTLE_ZERO ||
                previousTwist?.let { it * twist < 0f && abs(it - twist) < 0.65f } == true)) armed = true
        previousTwist = twist
        val throttle = if (armed && twist != null) throttleForTwist(twist) else 0f
        val leftTravel = travel(HandSide.LEFT, fresh?.left, left, output.left, target)
        val rightTravel = brakeReading?.demand ?: 0f
        val leftLatch = latches.getValue(HandSide.LEFT)
        val trigger = leftTravel >= 0.55f && !leftLatch.fired
        if (trigger) leftLatch.fired = true
        val pose = target.copy(
            leftLever = leftTravel * geometry.leverTravel,
            rightLever = rightTravel * geometry.leverTravel,
        )
        output = BenchOutput(nowNs, input?.sourceTime, pose, left, right, throttle, rightTravel,
            trigger, response, !armed, twist,
            residuals[0], residuals[1])
        return output
    }

    private fun decide(side: HandSide, hand: HandInput?, old: HandDecision, pose: MotoPose, window: Float,
        missing: HandReason): HandDecision {
        val latch = latches.getValue(side)
        if (hand == null) {
            latch.clear()
            if (side == HandSide.RIGHT) rightBrake.detach()
            return HandDecision(HandState.FREE, missing)
        }
        if (side == HandSide.RIGHT && rightBrake.isDocked) return old
        val released = geometry.leverContact(side, pose, 0f)
        val fraction = if (old.state == HandState.LEVER) latch.contactFraction else hand.closestIndexFraction(released)
        val fingerContact = hand.indexContact(fraction)
        val measured = fingerContact?.let { geometry.leverAngle(side, it, pose) }
        val nearest = measured?.coerceIn(0f, geometry.leverTravel)?.let { geometry.leverContact(side, pose, it) }
        val leverError = if (nearest == null) null else (checkNotNull(fingerContact) - nearest).length()
        if (old.state == HandState.LEVER && measured != null && leverError != null && leverError <= LEVER_CONTACT_LIMIT_M) {
            return HandDecision(HandState.LEVER,
                if (measured > latch.neutral + 0.04f) HandReason.SQUEEZING else HandReason.DOCKED, leverError)
        }
        if (old.state == HandState.LEVER) {
            latch.clear()
            return HandDecision(HandState.FREE, HandReason.LEVER_OFF_TRACK, leverError)
        }
        val dockError = fingerContact?.let { (it - released).length() }
        val maintaining = old.state == HandState.GRIP
        val sample = GripSample(side, hand.palm)
        val visibleError = solver.residual(sample, pose)
        val gripReady = !maintaining && hand.curl >= 0.60f && visibleError <= 0.048f
        if (side == HandSide.RIGHT) {
            if (gripReady) latch.gripIndexPeak = hand.indexCurl
            else if (maintaining) latch.gripIndexPeak = maxOf(latch.gripIndexPeak ?: hand.indexCurl, hand.indexCurl)
            else latch.gripIndexPeak = null
        }
        val alternateGesture = hand.indexCurl < 0.70f && hand.curl - hand.indexCurl > 0.06f
        val deliberateExtension = latch.gripIndexPeak?.let { it - hand.indexCurl >= BRAKE_INTENT_EXTENSION } == true
        val bodyDock = side == HandSide.RIGHT && hand.reachingLever && visibleError <= BRAKE_DOCK_PALM_LIMIT_M &&
            dockError != null && dockError <= LEVER_CONTACT_LIMIT_M && hand.indexDistal != null &&
            geometry.rightLeverSpan(pose.copy(rightLever = 0f)).distanceTo(
                Segment(hand.indexDistal, checkNotNull(hand.finger))) <=
            geometry.rightLeverInradius + BRAKE_BODY_DOCK_GAP_M
        val canDock = dockError != null && (
            hand.reachingLever && (dockError <= 0.032f || bodyDock) ||
                dockError <= 0.025f && alternateGesture &&
                (side == HandSide.LEFT || deliberateExtension || !maintaining && !gripReady)
            )
        if (canDock) {
            latch.dockFrames++
            if (latch.dockFrames >= 3 && (side != HandSide.RIGHT || !gripReady)) {
                if (side == HandSide.RIGHT) rightBrake.attach(hand, fraction)
                else latch.contactFraction = fraction
                return HandDecision(HandState.LEVER, HandReason.DOCKED, leverError)
            }
        } else latch.dockFrames = 0

        if (hand.curl < if (maintaining) 0.45f else 0.60f)
            return HandDecision(HandState.FREE, if (canDock) HandReason.DOCKING else HandReason.OPEN)
        if (!maintaining) {
            return if (visibleError <= 0.048f) HandDecision(HandState.GRIP, HandReason.ACQUIRED, visibleError)
            else HandDecision(HandState.FREE, HandReason.FAR, visibleError)
        }
        val match = solver.fit(pose, listOf(sample), window)
        val error = solver.residual(sample, match)
        return if (error <= 0.065f) HandDecision(HandState.GRIP, HandReason.FOLLOWING, error)
        else HandDecision(HandState.FREE, HandReason.OFF_TRACK, error)
    }

    private fun travel(side: HandSide, hand: HandInput?, decision: HandDecision, old: HandDecision, pose: MotoPose): Float {
        if (decision.state != HandState.LEVER) return 0f
        val latch = latches.getValue(side)
        val point = hand?.indexContact(latch.contactFraction) ?: return 0f
        val angle = geometry.leverAngle(side, point, pose)
        if (old.state != HandState.LEVER) {
            latch.neutral = angle
            return 0f
        }
        val offset = angle - latch.neutral
        return ((offset - 0.04f) / (geometry.leverTravel - 0.04f)).coerceIn(0f, 1f)
    }

    private fun HandInput.closestIndexFraction(point: Meters): Float {
        val tip = finger ?: return 1f
        val distal = indexDistal ?: return 1f
        val segment = tip - distal
        val size = segment.dot(segment)
        return if (size > 1e-8f) ((point - distal).dot(segment) / size).coerceIn(0f, 1f) else 1f
    }

    private fun wristPhase(hand: HandInput, pose: MotoPose): Float? {
        val y = geometry.direction(Node.RIGHT_GRIP, Meters(y = 1f), pose)
        val z = geometry.direction(Node.RIGHT_GRIP, Meters(z = 1f), pose)
        val py = hand.palmNormal.dot(y)
        val pz = hand.palmNormal.dot(z)
        if (py * py + pz * pz < 0.09f) return null
        return atan2(pz, py)
    }

    private fun wrap(value: Float): Float {
        val pi = PI.toFloat()
        return if (value > pi) value - 2 * pi else if (value < -pi) value + 2 * pi else value
    }

    private class Latch {
        var dockFrames = 0
        var contactFraction = 1f
        var neutral = 0f
        var fired = false
        var gripIndexPeak: Float? = null
        fun clear() {
            dockFrames = 0
            contactFraction = 1f
            neutral = 0f
            fired = false
            gripIndexPeak = null
        }
    }
}

internal fun HandInput.indexContact(fraction: Float): Meters? = finger?.let { tip ->
    indexDistal?.let { it + (tip - it) * fraction } ?: tip
}

internal fun MotoGeometry.leverContact(side: HandSide, pose: MotoPose, angle: Float) = position(
    side.contact, if (side == HandSide.LEFT) pose.copy(leftLever = angle) else pose.copy(rightLever = angle))

internal fun MotoGeometry.leverAngle(side: HandSide, finger: Meters, pose: MotoPose): Float {
    val origin = position(side.lever, pose)
    val free = if (side == HandSide.LEFT) pose.copy(leftLever = 0f) else pose.copy(rightLever = 0f)
    val axis = direction(side.lever, Meters(y = 1f), free)
    val radial = leverContact(side, free, 0f) - origin
    val displacement = finger - origin
    return atan2(displacement.dot(axis.cross(radial)), displacement.dot(radial))
}
