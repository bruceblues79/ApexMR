package com.apexmr.centripetal.practice

import kotlin.math.abs

internal class RelativeGripDirection(private val geometry: MotoGeometry, private val solver: GripSolver) {
    private data class Reference(val side: HandSide, val palm: Meters, val grip: Meters, val lastPalm: Meters)

    private var reference: Reference? = null

    fun advance(previous: MotoPose, displayed: MotoPose?, sample: GripSample?, window: Float): MotoPose {
        if (sample == null) {
            reference = null
            return previous
        }
        val ref = reference
        if (ref?.side != sample.side) {
            val start = displayed ?: previous
            reference = anchor(sample, start)
            return start
        }
        if (sample.point == ref.lastPalm) return previous

        val target = sample.copy(point = ref.grip + (sample.point - ref.palm))
        val pose = solver.fit(previous, listOf(target), window)
        // Discard travel beyond a hard stop so the next inward movement can turn the bar.
        reference = if (abs(pose.roll) == geometry.rollLimit || abs(pose.steer) == geometry.steerLimit)
            anchor(sample, pose)
        else ref.copy(lastPalm = sample.point)
        return pose
    }

    fun retain(side: HandSide?) {
        if (reference?.side != side) reference = null
    }

    private fun anchor(sample: GripSample, pose: MotoPose) =
        Reference(sample.side, sample.point, solver.point(sample.side, pose), sample.point)
}
