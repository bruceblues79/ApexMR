package com.apexmr.centripetal.practice

import kotlin.math.cos
import kotlin.math.sin

internal data class TraceStep(val label: String, val frame: HandFrame, val now: Long, val reset: Boolean)

internal object BenchTrace {
    private val reference = MotoGeometry((BASE_GRIP_WIDTH + NARROW_GRIP_WIDTH) / 2f)
    const val periodNs = 16_000_000L
    val steps: List<TraceStep> = buildList {
        var time = 1_000_000_000L
        fun addStep(label: String, left: HandInput?, right: HandInput?, reset: Boolean = false, stale: Boolean = false) {
            time += periodNs
            val received = if (stale) time - GRIP_SAMPLE_MAX_AGE_NS - 1 else time
            add(TraceStep(label, HandFrame(time, received, left, right), time, reset))
        }
        val l = HandSide.LEFT
        val r = HandSide.RIGHT
        val zero = MotoPose()
        addStep("twist_grab", hand(l), hand(r), reset = true)
        for (i in 1..12) addStep("twist_only", hand(l),
            hand(r, twist = i * 0.045f, noise = Meters(y = if (i % 2 == 0) .001f else -.001f)))
        for (i in 1..14) {
            val pose = MotoPose(roll = -i * .018f, steer = -i * .009f)
            if (i < 10) addStep("coupled", hand(l, pose), hand(r, pose, twist = .54f))
            else addStep("left_lost", null, hand(r, pose, twist = .54f))
        }
        addStep("stale", null, hand(r, twist = .54f), stale = true)

        addStep("brake_grab", hand(l), hand(r), reset = true)
        repeat(3) { addStep("brake_gas", hand(l), hand(r, twist = .54f)) }
        repeat(3) { addStep("right_dock", hand(l), hand(r, twist = .54f, lever = 0f)) }
        for (i in 1..4) addStep("right_pull", hand(l), hand(r, lever = i * .08f))
        addStep("brake_only", null, hand(r, lever = .30f))
        addStep("brake_lost", null, null)
        repeat(3) { addStep("right_twisted_regrab", hand(l), hand(r, twist = .54f)) }
        addStep("right_zero", hand(l), hand(r))
        addStep("right_gas_again", hand(l), hand(r, twist = .54f))
        repeat(3) { addStep("left_dock", hand(l, lever = 0f), hand(r)) }
        repeat(4) { addStep("left_pull", hand(l, lever = .28f), hand(r)) }
        addStep("left_withdraw", null, hand(r))
        repeat(3) { addStep("left_redock", hand(l, lever = 0f), hand(r)) }
        addStep("left_pull_again", hand(l, lever = .28f), hand(r))

        addStep("lever_exit_grab", hand(l), hand(r), reset = true)
        repeat(3) { addStep("lever_exit_dock", hand(l), hand(r, lever = 0f)) }
        addStep("lever_exit_prepare", hand(l), hand(r, lever = .22f))
        val withdrawn = hand(r, lever = .22f).let { it.copy(finger = it.finger?.plus(Meters(z = .1f))) }
        addStep("lever_out_of_range", hand(l), withdrawn)

        addStep("solo_grab", hand(l), null, reset = true)
        for (i in 1..25) {
            val t = i / 25f
            addStep("solo_limit", hand(l, MotoPose(roll = .65f * t, steer = .20f * t)), null)
        }
        val edge = MotoPose(roll = .65f, steer = .20f)
        repeat(5) { addStep("solo_at_edge", hand(l, edge), null) }
        for (i in 1..5) addStep("solo_beyond", hand(l, edge.copy(roll = .65f + i * .045f)), null)
        addStep("release", hand(l, edge).copy(curl = 0f), null)
        addStep("far_regrab", hand(l, zero), null)

        addStep("normal_grab", hand(l), null, reset = true)
        val jacobian = GripSolver(reference).jacobian(l, zero)
        val normal = jacobian.roll.cross(jacobian.steer)
        for (i in 1..6) addStep("normal_push",
            hand(l, noise = normal * ((i * .023f) / normal.length())), null)

        addStep("conflict_grab", hand(l), hand(r), reset = true)
        for (i in 1..7) {
            val offset = i * .008f
            addStep("conflict", hand(l, MotoPose(roll = offset, steer = -.08f)),
                hand(r, MotoPose(roll = -offset, steer = -.08f)))
        }
        val incompatible = MotoPose(roll = 7 * .008f, steer = -.08f)
        addStep("handoff", hand(l, incompatible), null)
        repeat(3) { addStep("handoff_still", hand(l, incompatible), null) }
        for (i in 1..6) addStep("after_handoff", hand(l, incompatible.copy(roll = incompatible.roll + i * .014f)), null)

        addStep("baseline_only_grab", null, hand(r, width = BASE_GRIP_WIDTH), reset = true)
        addStep("narrow_only_grab", null, hand(r, width = NARROW_GRIP_WIDTH), reset = true)
    }

    private fun hand(side: HandSide, pose: MotoPose = MotoPose(), twist: Float = 0f,
        noise: Meters = Meters(), lever: Float? = null, width: Float? = null): HandInput {
        val model = width?.let(::MotoGeometry) ?: reference
        val palm = model.position(side.grip, pose) + noise
        val normal = model.direction(side.grip, Meters(y = cos(twist), z = sin(twist)), pose)
        val finger = lever?.let {
            model.position(side.contact, if (side == HandSide.LEFT) pose.copy(leftLever = it) else pose.copy(rightLever = it))
        }
        val indexCurl = if (lever == null) .78f else (.35f + lever * 1.6f).coerceAtMost(1f)
        return HandInput(palm, normal, .84f, indexCurl, finger, finger != null)
    }
}
