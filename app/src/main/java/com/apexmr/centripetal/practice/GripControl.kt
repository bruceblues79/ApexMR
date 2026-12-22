package com.apexmr.centripetal.practice

import kotlin.math.abs
import kotlin.math.atan2

internal const val BASE_GRIP_WIDTH = 0.64f
internal const val NARROW_GRIP_WIDTH = 0.54f
internal const val GRIP_SAMPLE_MAX_AGE_NS = 80_000_000L
private const val DISPLAY_GRIP_LIMIT_M = 0.075f
private const val GRIP_FIT_LIMIT_M = 0.065f
private const val GRIP_ENTRY_LIMIT_M = 0.048f
private const val GRIP_WORKSPACE_RADIUS_M = 0.24f
private const val GRIP_RELEASE_CURL = 0.35f
private const val FIST_FINGER_CURL_MIN = 0.80f
private const val BRAKE_RELEASE_FIST_CURL = 0.86f
private const val DISPLAY_GRIP_GRACE_NS = 100_000_000L
private const val LEVER_CONTACT_LIMIT_M = 0.045f
private const val BRAKE_DOCK_PALM_LIMIT_M = 0.065f
internal const val BRAKE_BODY_DOCK_GAP_M = 0.015f
private const val BRAKE_INTENT_EXTENSION = 0.08f
private const val BRAKE_INDEX_CLOSED = 0.60f
private const val BRAKE_TOUCH_MAX_AGE_NS = 100_000_000L
private const val BRAKE_REACH_SUPPORT_MIN = 0.55f
private const val BRAKE_REACH_SUPPORT_SEATED = 0.60f
private const val BRAKE_REACH_SUPPORT_HELD = 0.90f
private const val BRAKE_REACH_SUPPORT_CLOSURE = 0.12f

internal enum class ThrottleTravel(val knee: Float, val fullTwist: Float) {
    STANDARD(0.15f, 0.46f), FREE_PRACTICE(0.12f, 0.32f),
}

internal fun throttleForTwist(twist: Float, travel: ThrottleTravel = ThrottleTravel.STANDARD): Float {
    val kneeOutput = (travel.knee - THROTTLE_ZERO) / 0.58f
    return if (twist <= travel.knee) ((twist - THROTTLE_ZERO) / 0.58f).coerceAtLeast(0f)
    else (kneeOutput + (1f - kneeOutput) * (twist - travel.knee) / (travel.fullTwist - travel.knee))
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
    val wrist: Meters? = null,
    val middleKnuckle: Meters? = null,
    val leastFingerCurl: Float? = null,
) {
    val supportingFingersCurl get() = (4f * curl - indexCurl) / 3f
}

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
    DOCKING, DOCKED, SQUEEZING, LEVER_OFF_TRACK, WORKSPACE_EXIT }
internal enum class Response { HOLD, SINGLE, SHARED, CONFLICT, TRANSFER }
internal enum class GripAuthority(val mask: Int) { NONE(0), LEFT(1), RIGHT(2), BOTH(3) }

internal enum class BrakeContact { LANDMARK, LEVER_BODY, GRACE, ZERO_HOLD }
internal data class HandDecision(
    val state: HandState,
    val reason: HandReason,
    val residual: Float? = null,
    val brakeContact: BrakeContact? = null,
)
internal data class GripRetentionTrace(
    val solvedPoint: Meters,
    val displayedPoint: Meters,
    val singleFitGapM: Float?,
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
    val rightBrakeTrace: BrakeTrace? = null,
    val authority: GripAuthority = GripAuthority.NONE,
    val reacquisitionPose: MotoPose? = null,
    val throttleZeroEvent: ThrottleZeroEvent? = null,
    val throttleZeroRad: Float? = null,
    val leftGripTrace: GripRetentionTrace? = null,
    val leftRenderedGripGap: Float? = null,
    val rightRenderedGripGap: Float? = null,
    val brakeHoldUntilNs: Long? = null,
) {
    fun brakeHoldExpired(nowNs: Long) = brakeHoldUntilNs?.let { nowNs >= it } == true
}

internal class GripControl(
    private val geometry: MotoGeometry, initial: MotoPose = MotoPose(), private val captureBrake: Boolean = false,
    private val preferLeftDirection: Boolean = false,
    private val requireGripBeforeBrake: Boolean = false,
    private val throttleTravel: ThrottleTravel = ThrottleTravel.STANDARD,
    relativeDirection: Boolean = false,
    private val fistReleaseBrake: Boolean = false,
    private val retainGripInWorkspace: Boolean = false,
    allowBrakeEntryExtension: Boolean = false,
) {
    private val solver = GripSolver(geometry)
    private val neutralGripPoints = HandSide.entries.map { solver.point(it, MotoPose()) }
    private val relative = if (relativeDirection) {
        require(preferLeftDirection)
        RelativeGripDirection(geometry, solver)
    } else null
    private val rightBrake = RightBrake(geometry)
    private val rightControl = RightHandControl(fistReleaseBrake, fistReleaseBrake && retainGripInWorkspace)
    private val brakeEntry = BrakeEntry(allowBrakeEntryExtension)
    private var output = BenchOutput(pose = initial)
    private var lastTime: Long? = null
    private val latches = HandSide.entries.associateWith { Latch() }
    private val wristThrottle = WristThrottle(throttleTravel)
    private val previousPalms = arrayOfNulls<Meters>(HandSide.entries.size)
    private val handoffOffsets = arrayOfNulls<Meters>(HandSide.entries.size)
    private val displayExceededSince = arrayOfNulls<Long>(HandSide.entries.size)
    private var rightBrakeTrace: BrakeTrace? = null
    private var brakeAcquiredByPull = false
    private var splitReachNeedsRelease = false

    fun advance(input: HandFrame?, nowNs: Long, parkedPose: MotoPose? = null,
                allowThrottleRecenter: Boolean = false, requireThrottleRecenter: Boolean = false,
                displayedBrakePose: MotoPose? = null): BenchOutput {
        rightBrakeTrace = null
        brakeAcquiredByPull = false
        val reacquisitionPose = (displayedBrakePose ?: parkedPose)?.takeIf { output.authority == GripAuthority.NONE }
        val previous = reacquisitionPose ?: output.pose
        val fresh = input?.takeIf { nowNs - it.receivedNs in 0..GRIP_SAMPLE_MAX_AGE_NS }
        val dt = lastTime?.let { ((nowNs - it) / 1e9f).coerceIn(0.008f, 0.032f) } ?: 0.016f
        lastTime = nowNs
        val window = 5f * dt
        val closedOnLever = fistReleaseBrake && rightControl.dock != null &&
            fresh?.right?.leastFingerCurl?.let { it >= BRAKE_RELEASE_FIST_CURL } == true
        if (closedOnLever) {
            rightControl.detach()
            latches.getValue(HandSide.RIGHT).clear()
            if (captureBrake) rightBrakeTrace = BrakeTrace(exit = BrakeExit.FIST_CLOSURE)
        }
        val followingBrake = rightControl.dock != null
        val decisions = HandSide.entries.map { side ->
            val hand = fresh?.get(side)
            val old = if (side == HandSide.LEFT) output.left else rightControl.decision
            if (side == HandSide.RIGHT && closedOnLever) {
                val gap = solver.residual(GripSample(side, checkNotNull(hand).palm), displayedBrakePose ?: previous)
                if (gap <= GRIP_ENTRY_LIMIT_M) HandDecision(HandState.GRIP, HandReason.ACQUIRED, gap)
                else HandDecision(HandState.FREE, HandReason.LEVER_OFF_TRACK, gap)
            } else decide(side, hand, old, previous, window,
                if (input != null && fresh == null) HandReason.STALE else HandReason.LOST,
                displayedBrakePose, fresh?.receivedNs)
        }
        val palms = HandSide.entries.mapNotNull { side ->
            if (decisions[side.ordinal].state == HandState.GRIP)
                GripSample(side, checkNotNull(fresh?.get(side)).palm)
            else null
        }
        val previousGrips = (if (output.left.state == HandState.GRIP) 1 else 0) +
            (if (rightControl.decision.state == HandState.GRIP) 2 else 0)
        val grips = (if (decisions[0].state == HandState.GRIP) 1 else 0) +
            (if (decisions[1].state == HandState.GRIP) 2 else 0)
        val rightHand = fresh?.right
        val leftLeads = preferLeftDirection && grips == GripAuthority.BOTH.mask
        val directionMask = if (leftLeads) GripAuthority.LEFT.mask else grips
        val directionPalms = palms.filter { directionMask and it.side.gripBit != 0 }
        val previousDirectionMask = output.authority.mask
        val transfer = directionMask != previousDirectionMask
        val target = if (relative != null) {
            relative.advance(previous, displayedBrakePose, directionPalms.singleOrNull(), window)
        } else if (transfer) {
            val continuing = directionPalms.filter { previousDirectionMask and it.side.gripBit != 0 }.mapNotNull { sample ->
                previousPalms[sample.side.ordinal]?.let { old ->
                    sample.copy(point = solver.jacobian(sample.side, previous).point + (sample.point - old))
                }
            }
            val next = solver.fit(previous, continuing, window)
            handoffOffsets.fill(null)
            if (previousGrips != 0) for (sample in directionPalms) {
                handoffOffsets[sample.side.ordinal] = solver.jacobian(sample.side, next).point - sample.point
            }
            next
        } else {
            val aligned = directionPalms.map { sample ->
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
        val activeDock = rightControl.dock
        val brakeReading = if ((followingBrake || brakeAcquiredByPull) && activeDock != null) {
            val sample = checkNotNull(fresh)
            val hand = checkNotNull(sample.right)
            val brakePose = displayedBrakePose ?: target
            val released = if (rightControl.releasedBrakeCanHold) RightBrake.Released(
                nowNs, solver.residual(GripSample(HandSide.RIGHT, hand.palm), brakePose) <= BRAKE_DOCK_PALM_LIMIT_M &&
                    hand.supportingFingersCurl >= BRAKE_REACH_SUPPORT_SEATED,
            ) else null
            rightBrake.follow(activeDock, hand, brakePose, sample.receivedNs, captureBrake, released).also {
                confirmed[HandSide.RIGHT.ordinal] = if (it.contact == null)
                    HandDecision(HandState.FREE, HandReason.LEVER_OFF_TRACK, it.gap)
                else HandDecision(HandState.LEVER,
                    if (it.demand > 0f) HandReason.SQUEEZING else HandReason.DOCKED, it.gap, it.contact)
                rightBrakeTrace = if (brakeAcquiredByPull) rightBrakeTrace?.copy(
                    landmarkGapM = it.trace?.landmarkGapM, rodGapM = it.trace?.rodGapM,
                    candidateDemand = it.trace?.candidateDemand, exit = it.trace?.exit,
                ) else it.trace
                if (it.contact == null) {
                    latches.getValue(HandSide.RIGHT).clear()
                    rightControl.detach(protectSweep = fistReleaseBrake && retainGripInWorkspace)
                    if (rightControl.protectClosingSweep) brakeEntry.clear()
                }
            }
        } else null
        val residuals = HandSide.entries.map { side ->
            fresh?.get(side)?.let { solver.residual(GripSample(side, it.palm), target) }
        }
        if (!retainGripInWorkspace) for (side in HandSide.entries) {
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
                if (side == HandSide.RIGHT) brakeEntry.clear()
            }
        }
        val left = confirmed[0]
        val right = confirmed[1]
        val retained = palms.filter { confirmed[it.side.ordinal].state == HandState.GRIP }
        val actualDirectionMask = retained.fold(0) { mask, sample -> mask or (directionMask and sample.side.gripBit) }
        if (relative != null) {
            relative.retain(retained.singleOrNull { actualDirectionMask and it.side.gripBit != 0 }?.side)
        } else if (retained.size != palms.size) {
            handoffOffsets.fill(null)
            for (sample in retained.filter { actualDirectionMask and it.side.gripBit != 0 }) {
                handoffOffsets[sample.side.ordinal] = solver.jacobian(sample.side, target).point - sample.point
            }
        }
        if (relative == null) {
            previousPalms.fill(null)
            for (sample in retained) previousPalms[sample.side.ordinal] = sample.point
        }
        val response = when {
            transfer || retained.size != palms.size -> Response.TRANSFER
            actualDirectionMask == 0 -> Response.HOLD
            actualDirectionMask != GripAuthority.BOTH.mask -> Response.SINGLE
            retained.any { checkNotNull(residuals[it.side.ordinal]) - checkNotNull(decisions[it.side.ordinal].residual) > 0.008f } ->
                Response.CONFLICT
            else -> Response.SHARED
        }

        val phase = if (right.state != HandState.GRIP || rightHand == null) null
            else wristPhase(rightHand, if (leftLeads) previous else target)
        val rightRenderedGap = renderedGripGap(HandSide.RIGHT, rightHand, displayedBrakePose)
        val returnGap = rightRenderedGap ?: if (fistReleaseBrake)
            renderedGripGap(HandSide.RIGHT, rightHand, previous) else null
        val returnLimit = if (fistReleaseBrake) BRAKE_DOCK_PALM_LIMIT_M else GRIP_ENTRY_LIMIT_M
        val rightTravel = brakeReading?.demand ?: 0f
        val handoff = rightControl.commit(fresh, right, rightTravel, returnGap?.let { it <= returnLimit },
            phase != null, allowThrottleRecenter && !requireThrottleRecenter, closedOnLever)
        val throttle = wristThrottle.advance(fresh, rightControl.decision.state, phase, handoff,
            allowThrottleRecenter, requireThrottleRecenter)
        val leftTravel = travel(HandSide.LEFT, fresh?.left, left, output.left, target)
        val leftLatch = latches.getValue(HandSide.LEFT)
        val trigger = leftTravel >= 0.55f && !leftLatch.fired
        if (trigger) leftLatch.fired = true
        val pose = target.copy(
            leftLever = leftTravel * geometry.leverTravel,
            rightLever = rightTravel * geometry.leverTravel,
        )
        val releasedRod = if (captureBrake && fistReleaseBrake && rightHand != null && rightBrakeTrace != null)
            geometry.rightLeverSpan((displayedBrakePose ?: previous).copy(rightLever = 0f))
        else null
        val brakeTrace = rightBrakeTrace?.copy(
            indexCurl = rightHand?.indexCurl, intermediateRad = rightHand?.indexBends?.intermediateRad,
            distalRad = rightHand?.indexBends?.distalRad, reaching = rightHand?.reachingLever,
            supportCurl = rightHand?.supportingFingersCurl,
            tipToReleasedRodM = rightHand?.finger?.let { releasedRod?.distanceTo(it) },
            distalToReleasedRodM = rightHand?.indexDistal?.let { releasedRod?.distanceTo(it) },
        )
        val gripTrace = displayedBrakePose?.takeIf { fresh?.left != null }?.let {
            GripRetentionTrace(solver.point(HandSide.LEFT, previous), solver.point(HandSide.LEFT, it),
                decisions[0].residual.takeIf {
                    decisions[0].reason == HandReason.FOLLOWING || decisions[0].reason == HandReason.OFF_TRACK
                })
        }
        output = BenchOutput(nowNs, input?.sourceTime, pose, left, rightControl.decision, throttle.demand, rightTravel,
            trigger, response, throttle.awaitingZero, throttle.twist, residuals[0], residuals[1], brakeTrace,
            GripAuthority.entries[actualDirectionMask], reacquisitionPose,
            throttle.event, throttle.zero, gripTrace,
            renderedGripGap(HandSide.LEFT, fresh?.left, displayedBrakePose),
            rightRenderedGap, brakeReading?.holdUntilNs)
        return output
    }

    private fun renderedGripGap(side: HandSide, hand: HandInput?, display: MotoPose?): Float? =
        if (hand != null && display != null) solver.residual(GripSample(side, hand.palm), display) else null

    private val HandSide.gripBit get() = if (this == HandSide.LEFT) 1 else 2

    private fun decide(side: HandSide, hand: HandInput?, old: HandDecision, pose: MotoPose, window: Float,
        missing: HandReason, display: MotoPose?, sampleNs: Long?): HandDecision {
        val latch = latches.getValue(side)
        if (hand == null) {
            if (side == HandSide.RIGHT && (old.state != HandState.FREE || latch.splitReachFrames > 0))
                splitReachNeedsRelease = true
            latch.clear()
            if (side == HandSide.RIGHT) {
                brakeEntry.clear()
                if (captureBrake && rightControl.dock != null) rightBrakeTrace = BrakeTrace(exit = BrakeExit.HAND_UNAVAILABLE)
                rightControl.detach()
            }
            return HandDecision(HandState.FREE, missing)
        }
        if (side == HandSide.RIGHT && !hand.reachingLever) splitReachNeedsRelease = false
        if (side == HandSide.RIGHT && rightControl.dock != null) return old
        val leverPose = if (side == HandSide.RIGHT) display ?: pose else pose
        val released = geometry.leverContact(side, leverPose, 0f)
        val fraction = if (old.state == HandState.LEVER) latch.contactFraction else hand.closestIndexFraction(released)
        val fingerContact = hand.indexContact(fraction)
        val measured = fingerContact?.let { geometry.leverAngle(side, it, leverPose) }
        val nearest = measured?.coerceIn(0f, geometry.leverTravel)?.let { geometry.leverContact(side, leverPose, it) }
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
        val visibleError = solver.residual(sample, display ?: pose)
        val gatedBrake = side == HandSide.RIGHT && requireGripBeforeBrake
        val curl = if (gatedBrake) hand.supportingFingersCurl else hand.curl
        val fist = hand.leastFingerCurl?.let { it >= FIST_FINGER_CURL_MIN } ?: (curl >= 0.60f)
        val gripReady = !maintaining && fist && visibleError <= GRIP_ENTRY_LIMIT_M
        fun gripDecision(): HandDecision {
            if (maintaining && retainGripInWorkspace) {
                if (hand.curl <= GRIP_RELEASE_CURL && hand.supportingFingersCurl <= GRIP_RELEASE_CURL)
                    return HandDecision(HandState.FREE, HandReason.OPEN)
                // Follow cockpit roll, but keep the operating space independent of handlebar steer.
                val palm = hand.palm.rotated(Meters(z = 1f), -(display ?: pose).roll)
                val distance = (palm - neutralGripPoints[side.ordinal]).length()
                return if (distance <= GRIP_WORKSPACE_RADIUS_M)
                    HandDecision(HandState.GRIP, HandReason.FOLLOWING, visibleError)
                else HandDecision(HandState.FREE, HandReason.WORKSPACE_EXIT, distance)
            }
            if ((maintaining && curl < 0.45f) || (!maintaining && !fist))
                return HandDecision(HandState.FREE, HandReason.OPEN)
            if (!maintaining)
                return if (gripReady) HandDecision(HandState.GRIP, HandReason.ACQUIRED, visibleError)
                else HandDecision(HandState.FREE, HandReason.FAR, visibleError)
            val error = solver.residual(sample, solver.fit(pose, listOf(sample), window))
            val insideVisibleGrip = side == HandSide.LEFT && display != null &&
                error <= DISPLAY_GRIP_LIMIT_M && solver.residual(sample, display) <= DISPLAY_GRIP_LIMIT_M
            return if (error <= GRIP_FIT_LIMIT_M || insideVisibleGrip) HandDecision(HandState.GRIP, HandReason.FOLLOWING, error)
            else HandDecision(HandState.FREE, HandReason.OFF_TRACK, error)
        }
        val rightGrip = if (gatedBrake) gripDecision() else null
        if (side == HandSide.RIGHT) {
            if (gatedBrake && (!maintaining || rightGrip?.state != HandState.GRIP)) {
                latch.gripIndexPeak = null
                latch.brakeTouch = null
            }
            if (gatedBrake) {
                if (rightGrip?.state == HandState.GRIP && hand.indexCurl >= BRAKE_INDEX_CLOSED)
                    latch.gripIndexPeak = maxOf(latch.gripIndexPeak ?: hand.indexCurl, hand.indexCurl)
            } else if (gripReady) latch.gripIndexPeak = hand.indexCurl
            else if (maintaining) latch.gripIndexPeak = maxOf(latch.gripIndexPeak ?: hand.indexCurl, hand.indexCurl)
            else latch.gripIndexPeak = null
        }
        val alternateGesture = hand.indexCurl < 0.70f && hand.curl - hand.indexCurl > 0.06f
        val deliberateExtension = latch.gripIndexPeak?.let { it - hand.indexCurl >= BRAKE_INTENT_EXTENSION } == true
        val approachRodGap = if (side == HandSide.RIGHT && (gatedBrake || hand.reachingLever) &&
            !fistReleaseBrake && hand.indexDistal != null && hand.finger != null)
            geometry.rightLeverSpan(leverPose.copy(rightLever = 0f)).distanceTo(Segment(hand.indexDistal, hand.finger))
        else null
        val palmNearRod = side == HandSide.RIGHT && solver.residual(sample, leverPose) <= BRAKE_DOCK_PALM_LIMIT_M
        val bodyContact = palmNearRod &&
            dockError != null && dockError <= LEVER_CONTACT_LIMIT_M &&
            approachRodGap != null && approachRodGap <= geometry.rightLeverInradius + BRAKE_BODY_DOCK_GAP_M
        val extensionReady = maintaining && rightGrip?.state == HandState.GRIP && deliberateExtension
        if (side == HandSide.RIGHT && fistReleaseBrake) {
            val now = checkNotNull(sampleNs)
            val contact = hand.finger?.let { tip ->
                geometry.rightLeverSpan(leverPose.copy(rightLever = 0f))
                    .closestContact(Segment(hand.indexDistal ?: tip, tip))
            }
            val inside = contact?.let { it.distance <= geometry.rightLeverInradius + BRAKE_BODY_DOCK_GAP_M }
            val entryFraction = contact?.let { if (hand.indexDistal == null) 1f else it.otherFraction }
            rightControl.observeApproach(palmNearRod, inside != null)
            val dock = brakeEntry.advance(now, inside, palmNearRod, hand.indexCurl,
                hand.supportingFingersCurl >= BRAKE_REACH_SUPPORT_SEATED,
                maintaining && rightGrip?.state == HandState.GRIP, rightControl.protectClosingSweep)
            if (captureBrake) rightBrakeTrace = BrakeTrace(
                canDock = dock, dockFrames = if (dock) 1 else 0, releasedGapM = dockError,
                contactFraction = entryFraction, neutralCurl = hand.indexCurl.takeIf { dock },
                gripIndexPeak = latch.gripIndexPeak, extensionReady = extensionReady, approachRodGapM = contact?.distance,
            )
            if (dock) {
                rightControl.attach(RightBrake.Dock(hand.indexCurl, checkNotNull(entryFraction), BrakeCurve.FIST_RELEASE, null))
                return HandDecision(HandState.LEVER, HandReason.DOCKED, leverError)
            }
            return checkNotNull(rightGrip)
        }
        val canDock = (!gatedBrake || extensionReady) && dockError != null && (
            hand.reachingLever && (dockError <= 0.032f || bodyContact) ||
                dockError <= 0.025f && alternateGesture &&
                (side == HandSide.LEFT || deliberateExtension || !maintaining && !gripReady)
            )
        val support = hand.supportingFingersCurl
        val splitReach = gatedBrake && !splitReachNeedsRelease && !extensionReady && palmNearRod &&
            (!maintaining || latch.splitReachFrames > 0 || support >= BRAKE_REACH_SUPPORT_HELD) &&
            support >= BRAKE_REACH_SUPPORT_MIN && hand.reachingLever &&
            dockError != null && (dockError <= 0.032f || bodyContact)
        latch.splitReachFrames = if (splitReach) latch.splitReachFrames + 1 else 0
        val splitDock = latch.splitReachFrames >= 3 && support >= BRAKE_REACH_SUPPORT_SEATED
        val touch = if (gatedBrake && maintaining && rightGrip?.state == HandState.GRIP && sampleNs != null)
            latch.brakeTouch?.takeIf {
                sampleNs - it.sampleNs in 1..BRAKE_TOUCH_MAX_AGE_NS &&
                    (hand.indexContact(it.fraction)?.let { point -> (point - released).length() <= .032f } == true ||
                        bodyContact)
            } else null
        val pulled = touch != null && hand.indexCurl - touch.neutral > BRAKE_CURL_DEAD_ZONE
        val attach = splitDock || pulled ||
            canDock && latch.dockFrames + 1 >= 3 && (side != HandSide.RIGHT || !gripReady)
        val neutral = if (pulled) checkNotNull(touch).neutral else hand.indexCurl
        val attachmentFraction = if (pulled) checkNotNull(touch).fraction else fraction
        if (gatedBrake) latch.brakeTouch = when {
            attach -> null
            canDock && (touch == null || hand.indexCurl < touch.neutral) ->
                BrakeTouch(checkNotNull(sampleNs), hand.indexCurl, fraction)
            else -> touch
        }
        if (captureBrake && side == HandSide.RIGHT) rightBrakeTrace = BrakeTrace(
            canDock = canDock || splitReach, dockFrames = if (canDock) latch.dockFrames + 1 else latch.splitReachFrames,
            releasedGapM = dockError, contactFraction = attachmentFraction.takeIf { fingerContact != null },
            neutralCurl = neutral.takeIf { attach },
            gripIndexPeak = latch.gripIndexPeak.takeIf { gatedBrake },
            extensionReady = extensionReady.takeIf { gatedBrake },
            approachRodGapM = approachRodGap.takeIf { gatedBrake },
            touchAgeNs = touch?.let { checkNotNull(sampleNs) - it.sampleNs },
            capturedByPull = pulled.takeIf { gatedBrake },
            splitReach = splitReach.takeIf { gatedBrake },
        )
        latch.dockFrames = if (canDock) latch.dockFrames + 1 else 0
        if (attach) {
            if (side == HandSide.RIGHT) {
                val supportCeiling = if (splitDock) support + BRAKE_REACH_SUPPORT_CLOSURE else null
                if (splitDock) splitReachNeedsRelease = true
                rightControl.attach(RightBrake.Dock(neutral, attachmentFraction, BrakeCurve.LINEAR, supportCeiling))
                brakeAcquiredByPull = pulled
            } else latch.contactFraction = attachmentFraction
            return HandDecision(HandState.LEVER, HandReason.DOCKED, leverError)
        }

        val grip = rightGrip ?: gripDecision()
        return if ((canDock || splitReach) && grip.reason == HandReason.OPEN)
            grip.copy(reason = HandReason.DOCKING) else grip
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

    private data class BrakeTouch(val sampleNs: Long, val neutral: Float, val fraction: Float)

    private class Latch {
        var dockFrames = 0
        var splitReachFrames = 0
        var contactFraction = 1f
        var neutral = 0f
        var fired = false
        var gripIndexPeak: Float? = null
        var brakeTouch: BrakeTouch? = null
        fun clear() {
            dockFrames = 0
            splitReachFrames = 0
            contactFraction = 1f
            neutral = 0f
            fired = false
            gripIndexPeak = null
            brakeTouch = null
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
