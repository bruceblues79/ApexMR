package com.apexmr.centripetal.practice

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.sin

internal enum class ThrottleZeroEvent { INITIAL, OPEN_CONFIRMED, SETTLING, RECENTERED, BRAKE_REGRIP }

internal const val THROTTLE_ZERO = .07f

internal class WristThrottle(private val travel: ThrottleTravel, private val fullLoopBrake: Boolean) {
    data class Reading(val demand: Float, val awaitingZero: Boolean, val twist: Float?,
        val event: ThrottleZeroEvent?, val zero: Float?)

    private enum class Drive { LOCKED, SEEK_ZERO, READY }
    private var drive = Drive.LOCKED
    private var zero: Float? = null
    private var previousTwist: Float? = null
    private val deliberateRelease = ThrottleRecenter()
    private val brakeReturn = BrakeReturn(fullLoopBrake)

    fun advance(frame: HandFrame?, right: HandDecision, phase: Float?, brake: Float,
                nearGrip: Boolean?, fistRelease: Boolean,
                allowRecenter: Boolean, requireResetZero: Boolean): Reading {
        val hand = frame?.right
        val backFromBrake = brakeReturn.advance(
            frame?.takeIf { allowRecenter && !requireResetZero && hand?.finger != null },
            right, brake, nearGrip, hand?.curl?.let { it <= .35f } == true, phase != null,
        )
        val releaseEvent = deliberateRelease.advance(frame, phase, right.state == HandState.FREE,
            requireResetZero || (allowRecenter && right.state != HandState.LEVER))
        val event = if (backFromBrake) ThrottleZeroEvent.BRAKE_REGRIP else releaseEvent
        val blocked = (requireResetZero && event != ThrottleZeroEvent.RECENTERED) ||
            event == ThrottleZeroEvent.SETTLING || event == ThrottleZeroEvent.OPEN_CONFIRMED
        val initial = phase != null && zero == null && !blocked && event == null
        if (initial || event == ThrottleZeroEvent.RECENTERED || backFromBrake) zero = phase
        val twist = phase?.let { p -> zero?.let { wrap(p - it) } }
        drive = when {
            blocked || twist == null -> Drive.LOCKED
            drive == Drive.READY || abs(twist) <= THROTTLE_ZERO ||
                previousTwist?.let { it * twist < 0f && abs(it - twist) < .65f } == true -> Drive.READY
            else -> Drive.SEEK_ZERO
        }
        previousTwist = twist.takeUnless { blocked }
        val demand = if (drive == Drive.READY && !fistRelease && !backFromBrake)
            throttleForTwist(checkNotNull(twist), travel) else 0f
        return Reading(demand, drive != Drive.READY, twist, if (initial) ThrottleZeroEvent.INITIAL else event, zero)
    }

    private fun wrap(value: Float): Float {
        val pi = PI.toFloat()
        return if (value > pi) value - 2 * pi else if (value < -pi) value + 2 * pi else value
    }
}

private class BrakeReturn(private val fullLoop: Boolean) {
    private sealed interface State {
        data object Idle : State
        data class Holding(val applied: Boolean) : State
        data class Returning(val releasedAt: Long, val stayedNearGrip: Boolean) : State
    }

    private var lastSample: Long? = null
    private var lastSource: Long? = null
    private var state: State = State.Idle

    fun advance(frame: HandFrame?, decision: HandDecision, demand: Float,
                nearGrip: Boolean?, openHand: Boolean, hasPhase: Boolean): Boolean {
        val stamp = frame?.receivedNs
        val last = lastSample
        if (fullLoop && (nearGrip != true || openHand)) state = State.Idle
        if (frame != null && (frame.sourceTime == lastSource || stamp == last)) return false
        lastSample = stamp
        lastSource = frame?.sourceTime
        if (stamp == null || last == null || stamp - last !in 1..GRIP_SAMPLE_MAX_AGE_NS) state = State.Idle
        if (stamp == null || (fullLoop && (nearGrip != true || openHand))) return false
        val current = state
        if (decision.state == HandState.LEVER) {
            state = State.Holding((current as? State.Holding)?.applied == true ||
                (demand > 0f && (fullLoop || decision.brakeContact != BrakeContact.GRACE)))
            return false
        }
        val returning = when (current) {
            State.Idle -> null
            is State.Holding -> if (current.applied && (decision.reason == HandReason.LEVER_OFF_TRACK ||
                (fullLoop && decision.reason == HandReason.ACQUIRED)))
                State.Returning(stamp, nearGrip == true) else null
            is State.Returning -> current.copy(stayedNearGrip = current.stayedNearGrip && nearGrip == true)
        }?.takeIf { stamp - it.releasedAt <= if (it.stayedNearGrip) 320_000_000L else 150_000_000L }
        val acquired = decision.state == HandState.GRIP
        val recenter = returning != null && acquired && hasPhase &&
            (fullLoop || decision.reason == HandReason.ACQUIRED)
        state = if (acquired && (hasPhase || !fullLoop)) State.Idle else returning ?: State.Idle
        return recenter
    }
}

internal class ThrottleRecenter {
    private var lastReceived: Long? = null
    private var lastSource: Long? = null
    private var open = SampleSpan()
    private var hold = SampleSpan()
    private var candidate: Float? = null
    private var released = false

    fun advance(frame: HandFrame?, phase: Float?, handFree: Boolean, enabled: Boolean): ThrottleZeroEvent? {
        val hand = frame?.right
        if (!enabled || frame == null || hand == null) {
            clear()
            return null
        }
        if (lastSource == frame.sourceTime) return status(phase)
        val received = frame.receivedNs
        if (lastReceived?.let { received - it !in 1..GRIP_SAMPLE_MAX_AGE_NS } == true) clear()
        lastReceived = received
        lastSource = frame.sourceTime
        if (handFree && hand.curl <= .35f) {
            hold.clear()
            if (open.include(received)) released = true
        } else {
            open.clear()
            if (released && phase != null) {
                val start = candidate
                if (hold.count == 0 || start == null || abs(angularDistance(phase, start)) > .035f) {
                    hold.clear()
                    candidate = phase
                }
                if (hold.include(received)) {
                    clear()
                    return ThrottleZeroEvent.RECENTERED
                }
            } else {
                hold.clear()
            }
        }
        return status(phase)
    }

    private fun status(phase: Float?) = when {
        !released -> null
        phase == null -> ThrottleZeroEvent.OPEN_CONFIRMED
        else -> ThrottleZeroEvent.SETTLING
    }

    private fun clear() {
        open.clear()
        hold.clear()
        lastReceived = null
        lastSource = null
        released = false
        candidate = null
    }

    private class SampleSpan {
        private var start = 0L
        var count = 0
            private set

        fun include(now: Long): Boolean {
            if (count++ == 0) start = now
            return count >= 3 && now - start >= 45_000_000L
        }

        fun clear() { count = 0 }
    }
}

private fun angularDistance(a: Float, b: Float) = atan2(sin(a - b), cos(a - b))
