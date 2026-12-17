package com.apexmr.centripetal.practice

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal enum class ThrottleZeroEvent { INITIAL, OPEN_CONFIRMED, SETTLING, RECENTERED, BRAKE_REGRIP }

internal class BrakeRegripZero {
    private var lastSample: Long? = null
    private var pulledBrake = false
    private var releasedAt: Long? = null
    private var stayedNearGrip = false

    fun advance(stamp: Long?, previous: HandState, decision: HandDecision, demand: Float,
                nearRenderedGrip: Boolean?, directRelease: Boolean = false): Boolean {
        val last = lastSample
        lastSample = stamp
        if (stamp == null || last == null || stamp - last !in 1..GRIP_SAMPLE_MAX_AGE_NS) {
            pulledBrake = false
            releasedAt = null
        }
        if (stamp == null) return false
        if (previous == HandState.LEVER && directRelease) {
            val eligible = pulledBrake && nearRenderedGrip == true
            pulledBrake = false
            releasedAt = null
            return eligible
        } else if (decision.state == HandState.LEVER) {
            pulledBrake = pulledBrake || (demand > 0f && decision.brakeContact != BrakeContact.GRACE)
            releasedAt = null
        } else if (previous == HandState.LEVER) {
            releasedAt = stamp.takeIf { pulledBrake && decision.reason == HandReason.LEVER_OFF_TRACK }
            stayedNearGrip = nearRenderedGrip == true
            pulledBrake = false
        } else {
            stayedNearGrip = stayedNearGrip && nearRenderedGrip == true
        }
        val deadline = if (stayedNearGrip) 320_000_000L else 150_000_000L
        val regrip = releasedAt?.let { stamp - it <= deadline } == true
        if (!regrip || decision.state == HandState.GRIP) releasedAt = null
        return regrip && decision.reason == HandReason.ACQUIRED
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
