package com.apexmr.centripetal.ride

import com.apexmr.centripetal.practice.BenchOutput
import com.apexmr.centripetal.practice.GRIP_SAMPLE_MAX_AGE_NS
import com.apexmr.centripetal.practice.GripControl
import com.apexmr.centripetal.practice.HandDecision
import com.apexmr.centripetal.practice.HandFrame
import com.apexmr.centripetal.practice.HandInput
import com.apexmr.centripetal.practice.HandReason
import com.apexmr.centripetal.practice.HandState
import com.apexmr.centripetal.practice.MotoGeometry
import com.apexmr.centripetal.practice.MotoPose
import com.apexmr.centripetal.practice.ThrottleTravel
import com.apexmr.centripetal.practice.ThrottleZeroEvent

internal enum class ObservationMode { LIVE, CAPTURE, FAULTS }

internal data class ObservationWindow(
    val generation: Long,
    val epoch: Int,
    val openedNs: Long,
    val driving: Boolean,
)

internal data class ControlSample(
    val generation: Long,
    val epoch: Int,
    val sourceNs: Long?,
    val receivedNs: Long?,
    val publishedNs: Long,
    val output: BenchOutput,
    val blockedLeft: Boolean = false,
    val blockedRight: Boolean = false,
    val hasZeroReference: Boolean = true,
    val needsResetZero: Boolean = false,
)

internal class ObservedGrip(
    geometry: MotoGeometry, private val requireOpenOnEntry: Boolean = false, captureBrake: Boolean = false,
    preferLeftDirection: Boolean = false, requireGripBeforeBrake: Boolean = false,
    private val recenterThrottleOnRelease: Boolean = false,
    throttleTravel: ThrottleTravel = ThrottleTravel.STANDARD,
    relativeDirection: Boolean = false,
    fistReleaseBrake: Boolean = false,
    retainGripInWorkspace: Boolean = false,
    allowBrakeEntryExtension: Boolean = false,
) {
    private val grip = GripControl(geometry, captureBrake = captureBrake, preferLeftDirection = preferLeftDirection,
        requireGripBeforeBrake = requireGripBeforeBrake, throttleTravel = throttleTravel,
        relativeDirection = relativeDirection, fistReleaseBrake = fistReleaseBrake,
        retainGripInWorkspace = retainGripInWorkspace, allowBrakeEntryExtension = allowBrakeEntryExtension)
    private var previousWindow: ObservationWindow? = null
    private var lastFrame: HandFrame? = null
    private var lastFresh = false
    private var needLeftRelease = false
    private var needRightRelease = false
    private var lastSample: ControlSample? = null
    private var learnedBeforeReset = false
    private var needsResetZero = false

    fun publish(frame: HandFrame?, now: Long, window: ObservationWindow, parkedPose: MotoPose? = null,
                displayedBrakePose: MotoPose? = null): ControlSample {
        val previous = previousWindow
        if (previous != window) {
            grip.advance(null, now)
            lastSample = null
            if (previous == null || previous.epoch != window.epoch || previous.generation != window.generation)
                needsResetZero = recenterThrottleOnRelease && window.epoch != 0
            if (window.epoch != (previous?.epoch ?: 0) ||
                (requireOpenOnEntry && previous?.generation != window.generation)) {
                needLeftRelease = true
                needRightRelease = true
            }
            previousWindow = window
        }
        val fresh = frame != null && frame.receivedNs > window.openedNs &&
            now - frame.receivedNs in 0..GRIP_SAMPLE_MAX_AGE_NS
        lastSample?.let {
            if (lastFrame === frame && lastFresh == fresh && !it.output.brakeHoldExpired(now)) return it
        }
        val input = frame?.takeIf { fresh && window.driving }
        if (input?.left?.isOpen() == true) needLeftRelease = false
        if (input?.right?.isOpen() == true) needRightRelease = false
        val masked = input?.copy(
            left = input.left.takeUnless { needLeftRelease },
            right = input.right.takeUnless { needRightRelease },
        )
        lastFrame = frame
        lastFresh = fresh
        val output = grip.advance(masked, now, parkedPose, allowThrottleRecenter = recenterThrottleOnRelease,
            requireThrottleRecenter = needsResetZero, displayedBrakePose = displayedBrakePose)
        if (!recenterThrottleOnRelease && window.epoch == 0 && output.twist != null) learnedBeforeReset = true
        if (output.throttleZeroEvent == ThrottleZeroEvent.RECENTERED) needsResetZero = false
        val hasZeroReference = if (recenterThrottleOnRelease) !needsResetZero else window.epoch == 0 || learnedBeforeReset
        return ControlSample(window.generation, window.epoch, frame?.sourceTime, frame?.receivedNs, now,
            output, needLeftRelease, needRightRelease, hasZeroReference, needsResetZero)
            .also { lastSample = it }
    }

    private fun HandInput.isOpen() = curl <= .35f
}

internal enum class ObservationReason {
    OK, NOT_DRIVING, MISSING, STALE, FUTURE, BEFORE_RESET, WRONG_GENERATION, NEED_RELEASE,
    RIGHT_MISSING, NO_GRIP, NEED_ZERO, NEED_RESET_ZERO, NO_ZERO_REFERENCE, NOT_ON_BRAKE,
}

internal data class ObservedInput(
    val direction: Boolean = false,
    val throttle: Double = 0.0,
    val brake: Double = 0.0,
    val steer: Double = 0.0,
    val lean: Double = 0.0,
    val directionReason: ObservationReason,
    val throttleReason: ObservationReason = directionReason,
    val brakeReason: ObservationReason = directionReason,
    val leftFeedback: RideHandFeedback = feedbackForRejectedSample(directionReason),
    val rightFeedback: RideHandFeedback = feedbackForRejectedSample(directionReason),
)

internal enum class RideHandFeedback(val label: String) {
    WAITING("Waiting for tracking"), STALE("Tracking paused"), RELEASE("Open hand first"),
    OPEN("Close hand on grip"), FAR("Move to grip"), STEERING("Steering"), LEVER("On lever"),
    BRAKE("On brake"), ZERO("Steering · return wrist to zero"),
    SETTLING("Hold wrist steady"),
    RESET_ZERO("Open right hand, then grip again"),
    NO_ZERO("Steering · restart trial to set throttle zero"),
}

private fun feedbackForRejectedSample(reason: ObservationReason) = when (reason) {
    ObservationReason.STALE -> RideHandFeedback.STALE
    ObservationReason.NEED_RELEASE -> RideHandFeedback.RELEASE
    else -> RideHandFeedback.WAITING
}

private fun HandDecision.feedback(blocked: Boolean, right: Boolean, throttle: ObservationReason) = when {
    blocked -> RideHandFeedback.RELEASE
    state == HandState.GRIP && right && throttle == ObservationReason.NEED_ZERO -> RideHandFeedback.ZERO
    state == HandState.GRIP && right && throttle == ObservationReason.NEED_RESET_ZERO -> RideHandFeedback.RESET_ZERO
    state == HandState.GRIP && right && throttle == ObservationReason.NO_ZERO_REFERENCE -> RideHandFeedback.NO_ZERO
    state == HandState.GRIP -> RideHandFeedback.STEERING
    state == HandState.LEVER -> if (right) RideHandFeedback.BRAKE else RideHandFeedback.LEVER
    reason == HandReason.LOST -> RideHandFeedback.WAITING
    reason == HandReason.STALE -> RideHandFeedback.STALE
    reason == HandReason.OPEN || reason == HandReason.DOCKING -> RideHandFeedback.OPEN
    else -> RideHandFeedback.FAR
}

internal fun qualifyObservedInput(sample: ControlSample?, now: Long, window: ObservationWindow): ObservedInput {
    val received = sample?.receivedNs
    val reject = when {
        !window.driving -> ObservationReason.NOT_DRIVING
        sample == null -> ObservationReason.MISSING
        sample.generation != window.generation -> ObservationReason.WRONG_GENERATION
        sample.epoch != window.epoch || (received != null && received <= window.openedNs) -> ObservationReason.BEFORE_RESET
        received == null -> ObservationReason.MISSING
        received > sample.publishedNs || sample.publishedNs > now -> ObservationReason.FUTURE
        now - received > GRIP_SAMPLE_MAX_AGE_NS -> ObservationReason.STALE
        else -> null
    }
    if (reject != null) return ObservedInput(directionReason = reject)
    val out = checkNotNull(sample).output
    val left = out.left
    val right = if (out.brakeHoldExpired(now))
        HandDecision(HandState.FREE, HandReason.LEVER_OFF_TRACK) else out.right
    val direction = left.state == HandState.GRIP || right.state == HandState.GRIP
    val directionReason = when {
        direction -> ObservationReason.OK
        sample.blockedLeft || sample.blockedRight -> ObservationReason.NEED_RELEASE
        right.missing() -> ObservationReason.RIGHT_MISSING
        else -> ObservationReason.NO_GRIP
    }
    val throttleReason = when {
        sample.blockedRight -> ObservationReason.NEED_RELEASE
        right.missing() -> ObservationReason.RIGHT_MISSING
        right.state != HandState.GRIP -> ObservationReason.NO_GRIP
        sample.needsResetZero -> ObservationReason.NEED_RESET_ZERO
        !sample.hasZeroReference -> ObservationReason.NO_ZERO_REFERENCE
        out.awaitingZero -> ObservationReason.NEED_ZERO
        else -> ObservationReason.OK
    }
    val brakeReason = when {
        sample.blockedRight -> ObservationReason.NEED_RELEASE
        right.missing() -> ObservationReason.RIGHT_MISSING
        right.state != HandState.LEVER -> ObservationReason.NOT_ON_BRAKE
        else -> ObservationReason.OK
    }
    return ObservedInput(direction, if (throttleReason == ObservationReason.OK) out.throttle.toDouble() else 0.0,
        if (brakeReason == ObservationReason.OK) out.brake.toDouble() else 0.0,
        if (direction) -out.pose.steer.toDouble() else 0.0, if (direction) -out.pose.roll.toDouble() else 0.0,
        directionReason, throttleReason, brakeReason,
        left.feedback(sample.blockedLeft, false, throttleReason),
        if (out.throttleZeroEvent == ThrottleZeroEvent.SETTLING) RideHandFeedback.SETTLING
        else right.feedback(sample.blockedRight, true, throttleReason))
}

internal fun ObservedInput.lowSpeedCommand(state: RideState): RideCommand {
    val propulsionAllowed = throttleReason == ObservationReason.OK
    return RideCommand(state.tick + 1, state.epoch, direction, propulsionAllowed,
        brakeReason == ObservationReason.OK, throttle, brake, steer, lean)
}

private fun HandDecision.missing() = state == HandState.FREE && reason == HandReason.LOST
