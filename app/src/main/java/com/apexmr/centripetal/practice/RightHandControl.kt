package com.apexmr.centripetal.practice

internal class RightHandControl(private val fullLoop: Boolean, private val retainReleasedBrake: Boolean) {
    enum class Handoff { NONE, LEVER_EXIT, BRAKE_REGRIP }

    private sealed interface Return {
        data object Idle : Return
        data object Braked : Return
        data class OffLever(val sinceNs: Long, val stayedNear: Boolean) : Return
    }

    var decision = HandDecision(HandState.FREE, HandReason.LOST)
        private set
    var dock: RightBrake.Dock? = null
        private set
    var protectClosingSweep = false
        private set
    var releasedBrakeCanHold = false
        private set
    private var returning: Return = Return.Idle
    private var lastSample: Long? = null
    private var lastSource: Long? = null

    fun attach(attachment: RightBrake.Dock) {
        check(dock == null)
        dock = attachment
        protectClosingSweep = false
    }

    fun detach(protectSweep: Boolean = false) {
        protectClosingSweep = protectSweep && dock?.hasAppliedBrake == true
        dock = null
        releasedBrakeCanHold = false
    }

    fun observeApproach(palmNear: Boolean, tracked: Boolean) {
        if (!palmNear || !tracked) protectClosingSweep = false
    }

    fun commit(frame: HandFrame?, next: HandDecision, brake: Float, nearGrip: Boolean?,
               wristAvailable: Boolean, allowBrakeZero: Boolean, fistExit: Boolean): Handoff {
        decision = next
        if (next.state == HandState.GRIP) protectClosingSweep = false
        if (brake > 0f) dock?.hasAppliedBrake = true
        releasedBrakeCanHold = retainReleasedBrake && dock?.hasAppliedBrake == true && brake == 0f &&
            next.state == HandState.LEVER && next.brakeContact != null && next.brakeContact != BrakeContact.GRACE
        return when {
            completesBrakeReturn(frame, brake, nearGrip, wristAvailable, allowBrakeZero) -> Handoff.BRAKE_REGRIP
            fistExit -> Handoff.LEVER_EXIT
            else -> Handoff.NONE
        }
    }

    private fun completesBrakeReturn(frame: HandFrame?, brake: Float, nearGrip: Boolean?,
                                     wristAvailable: Boolean, allowBrakeZero: Boolean): Boolean {
        val next = decision
        val hand = frame?.right
        val sample = frame?.takeIf { allowBrakeZero && hand?.finger != null }
        val stamp = sample?.receivedNs
        val continuousPose = !fullLoop || (nearGrip == true && hand?.curl?.let { it > .35f } == true)
        if (!continuousPose) returning = Return.Idle
        val last = lastSample
        if (sample != null && (sample.sourceTime == lastSource || stamp == last)) return false
        lastSample = stamp
        lastSource = sample?.sourceTime
        if (stamp == null || last == null || stamp - last !in 1..GRIP_SAMPLE_MAX_AGE_NS) returning = Return.Idle
        if (stamp == null || !continuousPose) return false
        if (next.state == HandState.LEVER) {
            if (brake > 0f && (fullLoop || next.brakeContact != BrakeContact.GRACE)) returning = Return.Braked
            return false
        }
        val off = when (val state = returning) {
            Return.Idle -> null
            Return.Braked -> if (next.reason == HandReason.LEVER_OFF_TRACK ||
                (fullLoop && next.reason == HandReason.ACQUIRED)) Return.OffLever(stamp, nearGrip == true) else null
            is Return.OffLever -> state.copy(stayedNear = state.stayedNear && nearGrip == true)
        }?.takeIf { stamp - it.sinceNs <= if (it.stayedNear) 320_000_000L else 150_000_000L }
        val acquired = next.state == HandState.GRIP
        returning = if (acquired && (wristAvailable || !fullLoop)) Return.Idle else off ?: Return.Idle
        return off != null && acquired && wristAvailable && (fullLoop || next.reason == HandReason.ACQUIRED)
    }
}
