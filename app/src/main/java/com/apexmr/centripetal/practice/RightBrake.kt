package com.apexmr.centripetal.practice

private const val CURL_DEAD_ZONE = 0.05f
private const val CURL_TRAVEL = 0.45f
private const val CURL_FULL_LIMIT = 0.97f
private const val CONTACT_TOLERANCE_M = 0.045f
private const val HARD_SEPARATION_M = 0.065f
private const val CONTACT_GRACE_NS = 40_000_000L

internal class RightBrake(private val geometry: MotoGeometry) {
    private data class Dock(val neutral: Float, val contactFraction: Float, var separatedSince: Long? = null)

    internal data class Reading(val decision: HandDecision, val demand: Float = 0f)

    private var dock: Dock? = null
    val isDocked get() = dock != null

    fun attach(hand: HandInput, contactFraction: Float) {
        check(dock == null)
        dock = Dock(hand.indexCurl, contactFraction)
    }

    fun detach() {
        dock = null
    }

    fun follow(hand: HandInput, pose: MotoPose, sampleNs: Long): Reading {
        val held = checkNotNull(dock)
        val tip = hand.finger ?: return exit(null)
        val start = held.neutral + CURL_DEAD_ZONE
        val full = (held.neutral + CURL_TRAVEL).coerceAtMost(CURL_FULL_LIMIT)
        val demand = if (full > start) ((hand.indexCurl - start) / (full - start)).coerceIn(0f, 1f) else 0f
        val distal = hand.indexDistal
        val point = checkNotNull(hand.indexContact(held.contactFraction))
        val angle = geometry.leverAngle(HandSide.RIGHT, point, pose).coerceIn(0f, geometry.leverTravel)
        val landmarkError = (point - geometry.leverContact(HandSide.RIGHT, pose, angle)).length()
        if (landmarkError <= CONTACT_TOLERANCE_M) {
            held.separatedSince = null
            return reading(landmarkError, BrakeContact.LANDMARK, demand)
        }
        val rodError = if (demand > 0f && distal != null) {
            val finger = Segment(distal, tip)
            val rendered = geometry.rightLeverSpan(pose.copy(rightLever = demand * geometry.leverTravel))
            val atFingerAngle = geometry.rightLeverSpan(pose.copy(rightLever = angle))
            minOf(rendered.distanceTo(finger), atFingerAngle.distanceTo(finger))
        } else null
        if (rodError != null && rodError <= CONTACT_TOLERANCE_M + geometry.rightLeverInradius) {
            held.separatedSince = null
            return reading(rodError, BrakeContact.LEVER_BODY, demand)
        }
        val error = minOf(landmarkError, rodError ?: landmarkError)
        if (error <= HARD_SEPARATION_M) {
            val since = held.separatedSince ?: sampleNs.also { held.separatedSince = it }
            if (sampleNs - since < CONTACT_GRACE_NS) return reading(error, BrakeContact.GRACE, demand)
        }
        return exit(error)
    }

    private fun reading(error: Float, contact: BrakeContact, demand: Float) = Reading(
        HandDecision(HandState.LEVER, if (demand > 0f) HandReason.SQUEEZING else HandReason.DOCKED, error, contact),
        demand,
    )

    private fun exit(error: Float?): Reading {
        detach()
        return Reading(HandDecision(HandState.FREE, HandReason.LEVER_OFF_TRACK, error))
    }
}
