package com.apexmr.centripetal.practice

internal const val BRAKE_CURL_DEAD_ZONE = 0.05f
private const val CURL_TRAVEL = 0.45f
private const val CURL_FULL_LIMIT = 0.97f
private const val CONTACT_TOLERANCE_M = 0.045f
private const val HARD_SEPARATION_M = 0.065f
private const val CONTACT_GRACE_NS = 40_000_000L

internal enum class BrakeCurve {
    LINEAR, FIST_RELEASE;

    fun demand(neutral: Float, index: Float): Float {
        val start = neutral + BRAKE_CURL_DEAD_ZONE
        val full = if (this == FIST_RELEASE) .82f else (neutral + CURL_TRAVEL).coerceAtMost(CURL_FULL_LIMIT)
        val progress = if (full > start) ((index - start) / (full - start)).coerceIn(0f, 1f) else 0f
        return if (this == FIST_RELEASE) progress * (2f - progress) else progress
    }
}

internal enum class BrakeExit { HAND_UNAVAILABLE, FINGER_UNAVAILABLE, HARD_SEPARATION, GRACE_EXPIRED, FIST_CLOSURE }

internal data class BrakeTrace(
    val indexCurl: Float? = null,
    val intermediateRad: Float? = null,
    val distalRad: Float? = null,
    val reaching: Boolean? = null,
    val canDock: Boolean? = null,
    val dockFrames: Int? = null,
    val releasedGapM: Float? = null,
    val contactFraction: Float? = null,
    val neutralCurl: Float? = null,
    val landmarkGapM: Float? = null,
    val rodGapM: Float? = null,
    val candidateDemand: Float? = null,
    val exit: BrakeExit? = null,
    val gripIndexPeak: Float? = null,
    val extensionReady: Boolean? = null,
    val approachRodGapM: Float? = null,
    val touchAgeNs: Long? = null,
    val capturedByPull: Boolean? = null,
    val supportCurl: Float? = null,
    val splitReach: Boolean? = null,
)

internal class RightBrake(private val geometry: MotoGeometry) {
    private data class Dock(var neutral: Float, val contactFraction: Float, val curve: BrakeCurve,
        var supportCeiling: Float?, var separatedSince: Long? = null, var hasAppliedBrake: Boolean = false)

    internal data class Reading(val decision: HandDecision, val demand: Float = 0f, val trace: BrakeTrace? = null)

    private var dock: Dock? = null
    val isDocked get() = dock != null

    fun attach(neutral: Float, contactFraction: Float, supportCeiling: Float? = null, curve: BrakeCurve = BrakeCurve.LINEAR) {
        check(dock == null)
        dock = Dock(neutral, contactFraction, curve, supportCeiling)
    }

    fun detach() {
        dock = null
    }

    fun follow(hand: HandInput, pose: MotoPose, sampleNs: Long, capture: Boolean = false): Reading {
        val held = checkNotNull(dock)
        val tip = hand.finger ?: return exit(null, if (capture) BrakeTrace(
            contactFraction = held.contactFraction, neutralCurl = held.neutral, exit = BrakeExit.FINGER_UNAVAILABLE,
        ) else null)
        if (held.supportCeiling?.let { hand.supportingFingersCurl > it } == true)
            return exit(null, if (capture) BrakeTrace(exit = BrakeExit.FIST_CLOSURE) else null)
        val distal = hand.indexDistal
        val point = checkNotNull(hand.indexContact(held.contactFraction))
        val angle = geometry.leverAngle(HandSide.RIGHT, point, pose).coerceIn(0f, geometry.leverTravel)
        val landmarkError = (point - geometry.leverContact(HandSide.RIGHT, pose, angle)).length()
        val landmarkContact = landmarkError <= CONTACT_TOLERANCE_M
        val finger = distal?.let { Segment(it, tip) }
        val fistRelease = held.curve == BrakeCurve.FIST_RELEASE
        val displayedRodError = if (fistRelease && !landmarkContact && finger != null)
            geometry.rightLeverSpan(pose).distanceTo(finger)
        else null
        val displayedRodContact = displayedRodError != null &&
            displayedRodError <= geometry.rightLeverInradius + BRAKE_BODY_DOCK_GAP_M
        val beforeFirstPull = fistRelease && !held.hasAppliedBrake
        if (beforeFirstPull && (landmarkContact || displayedRodContact))
            held.neutral = minOf(held.neutral, hand.indexCurl)
        val demand = held.curve.demand(held.neutral, hand.indexCurl)
        fun applied(value: Float): Float {
            if (value > 0f) held.hasAppliedBrake = true
            return value
        }
        fun trace(rodError: Float? = null, exit: BrakeExit? = null) = if (capture) BrakeTrace(
            contactFraction = held.contactFraction, neutralCurl = held.neutral,
            landmarkGapM = landmarkError, rodGapM = rodError, candidateDemand = demand, exit = exit,
        ) else null
        if (landmarkContact) {
            held.separatedSince = null
            if (demand > 0f) held.supportCeiling = null
            return reading(landmarkError, BrakeContact.LANDMARK, applied(demand), trace())
        }
        if (displayedRodContact) {
            held.separatedSince = null
            return reading(checkNotNull(displayedRodError), BrakeContact.LEVER_BODY, applied(demand), trace(displayedRodError))
        }
        val rodError = if (demand > 0f && finger != null) {
            val rendered = geometry.rightLeverSpan(pose.copy(rightLever = demand * geometry.leverTravel))
            val atFingerAngle = geometry.rightLeverSpan(pose.copy(rightLever = angle))
            minOf(rendered.distanceTo(finger), atFingerAngle.distanceTo(finger))
        } else null
        if (rodError != null && rodError <= CONTACT_TOLERANCE_M + geometry.rightLeverInradius) {
            held.separatedSince = null
            held.supportCeiling = null
            return reading(rodError, BrakeContact.LEVER_BODY, applied(demand), trace(rodError))
        }
        val error = minOf(landmarkError, rodError ?: landmarkError)
        if (error <= HARD_SEPARATION_M) {
            val since = held.separatedSince ?: sampleNs.also { held.separatedSince = it }
            if (sampleNs - since < CONTACT_GRACE_NS)
                return reading(error, BrakeContact.GRACE,
                    applied(if (held.supportCeiling == null) demand else 0f), trace(rodError ?: displayedRodError))
        }
        val reason = if (error > HARD_SEPARATION_M) BrakeExit.HARD_SEPARATION else BrakeExit.GRACE_EXPIRED
        return exit(error, trace(rodError ?: displayedRodError, reason))
    }

    private fun reading(error: Float, contact: BrakeContact, demand: Float, trace: BrakeTrace?) = Reading(
        HandDecision(HandState.LEVER, if (demand > 0f) HandReason.SQUEEZING else HandReason.DOCKED, error, contact),
        demand,
        trace,
    )

    private fun exit(error: Float?, trace: BrakeTrace?): Reading {
        detach()
        return Reading(HandDecision(HandState.FREE, HandReason.LEVER_OFF_TRACK, error), trace = trace)
    }
}
