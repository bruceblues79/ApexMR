package com.apexmr.centripetal.practice

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class HandSide(val grip: Node, val lever: Node, val contact: Node) {
    LEFT(Node.LEFT_GRIP, Node.LEFT_LEVER, Node.LEFT_CONTACT),
    RIGHT(Node.RIGHT_GRIP, Node.RIGHT_LEVER, Node.RIGHT_CONTACT),
}

internal data class GripSample(val side: HandSide, val point: Meters)
internal data class GripJacobian(val point: Meters, val roll: Meters, val steer: Meters)

internal class GripSolver(private val geometry: MotoGeometry) {
    private val pivot = geometry.offset(Node.STEER)
    private val steerAxis = checkNotNull(geometry.axis(Node.STEER))
    private val rollAxis = checkNotNull(geometry.axis(Node.ROLL))
    private val local = HandSide.entries.associateWith { geometry.offset(it.grip) }

    fun jacobian(side: HandSide, pose: MotoPose): GripJacobian {
        val fromPivot = local.getValue(side).rotated(steerAxis, pose.steer)
        val point = pointFromPivot(fromPivot, pose)
        return GripJacobian(point, rollAxis.cross(point),
            steerAxis.cross(fromPivot).rotated(rollAxis, pose.roll))
    }

    fun point(side: HandSide, pose: MotoPose): Meters =
        pointFromPivot(local.getValue(side).rotated(steerAxis, pose.steer), pose)

    private fun pointFromPivot(fromPivot: Meters, pose: MotoPose) =
        (pivot + fromPivot).rotated(rollAxis, pose.roll)

    fun residual(sample: GripSample, pose: MotoPose) =
        (sample.point - point(sample.side, pose)).length()

    fun weakGain(side: HandSide, pose: MotoPose): Float {
        val j = jacobian(side, pose)
        val a = j.roll.dot(j.roll)
        val b = j.roll.dot(j.steer)
        val c = j.steer.dot(j.steer)
        return sqrt(((a + c - hypot(a - c, 2f * b)) * 0.5f).coerceAtLeast(0f))
    }

    fun fit(previous: MotoPose, samples: List<GripSample>, window: Float, shared: Boolean = false): MotoPose {
        if (samples.isEmpty()) return previous
        val rmin = maxOf(-geometry.rollLimit, previous.roll - window)
        val rmax = minOf(geometry.rollLimit, previous.roll + window)
        val smin = maxOf(-geometry.steerLimit, previous.steer - window)
        val smax = minOf(geometry.steerLimit, previous.steer + window)
        var pose = previous
        repeat(5) {
            var a = 0f
            var b = 0f
            var c = 0f
            val gradients = samples.map { sample ->
                val j = jacobian(sample.side, pose)
                val residual = sample.point - j.point
                a += j.roll.dot(j.roll)
                b += j.roll.dot(j.steer)
                c += j.steer.dot(j.steer)
                AngleStep(j.roll.dot(residual), j.steer.dot(residual))
            }
            val g = gradients.fold(AngleStep(0f, 0f), AngleStep::plus)
            val theta = 0.5f * atan2(2f * b, a - c)
            val strong = AngleStep(cos(theta), sin(theta))
            val weak = AngleStep(-strong.steer, strong.roll)
            val spread = hypot(a - c, 2f * b)
            val hi = (a + c + spread) * 0.5f
            val lo = ((a + c - spread) * 0.5f).coerceAtLeast(0f)
            val weakFloor = 0.0049f
            val wanted = strong * (g.dot(strong) / (hi + 0.0004f)) +
                weak * (g.dot(weak) / (lo + 0.0004f) * (lo / weakFloor).coerceAtMost(1f))
            val candidates = mutableListOf(wanted, AngleStep(wanted.roll, 0f), AngleStep(0f, wanted.steer))
            if (shared) for (normal in gradients) {
                val squared = normal.dot(normal)
                if (squared > 1e-12f) candidates += wanted - normal * (wanted.dot(normal) / squared)
            }
            val before = samples.map { residual(it, pose) }
            var best = pose
            var bestCost = before.sumOf { (it * it).toDouble() }
            for (step in candidates) {
                if (abs(step.roll) + abs(step.steer) < 1e-5f) continue
                var scale = 1f
                for (attempt in 0..3) {
                    val trial = pose.copy(
                        roll = (pose.roll + step.roll * scale).coerceIn(rmin, rmax),
                        steer = (pose.steer + step.steer * scale).coerceIn(smin, smax),
                    )
                    var cost = 0.0
                    var agrees = true
                    for ((i, sample) in samples.withIndex()) {
                        val error = residual(sample, trial)
                        cost += error * error
                        if (shared && error > before[i] + 0.00015f) agrees = false
                    }
                    if (agrees && cost + 1e-10 < bestCost) {
                        best = trial
                        bestCost = cost
                    }
                    if (agrees) break
                    scale *= 0.5f
                }
            }
            if (best == pose) return pose
            pose = best
        }
        return pose
    }

    private data class AngleStep(val roll: Float, val steer: Float) {
        operator fun plus(b: AngleStep) = AngleStep(roll + b.roll, steer + b.steer)
        operator fun minus(b: AngleStep) = AngleStep(roll - b.roll, steer - b.steer)
        operator fun times(k: Float) = AngleStep(roll * k, steer * k)
        fun dot(b: AngleStep) = roll * b.roll + steer * b.steer
    }
}
