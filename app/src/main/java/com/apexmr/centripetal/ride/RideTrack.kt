package com.apexmr.centripetal.ride

import java.io.Reader
import kotlin.math.*

internal enum class Surface { ROAD, SHOULDER, RUNOFF, INFIELD, OUTSIDE }

internal data class TrackPose(
    val s: Double, val x: Double, val y: Double, val z: Double, val yaw: Double, val left: Double,
)

internal data class TrackLocation(val s: Double, val lateral: Double, val left: Double)

internal class RideTrack private constructor(
    val road: Double,
    val shoulder: Double,
    val wall: Double,
    val spawnS: Double,
    val spawnD: Double,
    val t1Start: Double,
    val t1End: Double,
    private val poses: List<TrackPose>,
) {
    val end = poses.last().s

    private fun index(s: Double): Int {
        val hit = poses.binarySearchBy(s) { it.s }
        return (if (hit >= 0) hit else -hit - 2).coerceIn(0, poses.lastIndex - 1)
    }

    fun at(s: Double): TrackPose {
        val i = index(s)
        val (a, b) = poses[i] to poses[i + 1]
        val t = ((s - a.s) / (b.s - a.s)).coerceIn(0.0, 1.0)
        fun lerp(x: Double, y: Double) = x + (y - x) * t
        return TrackPose(lerp(a.s, b.s), lerp(a.x, b.x), lerp(a.y, b.y), lerp(a.z, b.z),
            lerp(a.yaw, b.yaw), lerp(a.left, b.left))
    }

    fun locate(x: Double, z: Double, near: Double): TrackLocation {
        var closest = Double.POSITIVE_INFINITY
        var progress = near
        val first = index(near - 5)
        val last = index(near + 5)
        for (i in first..last) {
            val a = poses[i]
            val b = poses[i + 1]
            val dx = b.x - a.x
            val dz = b.z - a.z
            val t = (((x-a.x)*dx + (z-a.z)*dz) / (dx*dx + dz*dz)).coerceIn(0.0, 1.0)
            val ex = x - a.x - dx*t
            val ez = z - a.z - dz*t
            val distanceSq = ex*ex + ez*ez
            if (distanceSq < closest) {
                closest = distanceSq
                progress = a.s + (b.s-a.s)*t
            }
        }
        val p = at(progress)
        return TrackLocation(p.s, -(x-p.x)*sin(p.yaw) + (z-p.z)*cos(p.yaw), p.left)
    }

    fun surface(p: TrackLocation) = when {
        p.lateral < -p.left || p.lateral >= wall -> Surface.OUTSIDE
        abs(p.lateral) <= road -> Surface.ROAD
        abs(p.lateral) <= shoulder -> Surface.SHOULDER
        p.lateral < 0 -> Surface.RUNOFF
        else -> Surface.INFIELD
    }

    companion object {
        fun read(reader: Reader): RideTrack = reader.buffered().useLines { lines ->
            val rows = lines.iterator()
            require(rows.next() == "P2C/1")
            fun row(size: Int) = rows.next().split('\t').map(String::toDouble)
                .also { require(it.size == size && it.all(Double::isFinite)) }
            val meta = row(7)
            val poses = buildList {
                while (rows.hasNext()) {
                    val p = row(6)
                    add(TrackPose(p[0], p[1], p[2], p[3], p[4], p[5]))
                }
            }
            require(poses.size >= 3 && poses.first().s == 0.0 && poses.zipWithNext().all { (a, b) ->
                b.s > a.s && hypot(b.x-a.x, b.z-a.z) > 0 && b.left >= meta[1]
            })
            RideTrack(meta[0], meta[1], meta[2], meta[3], meta[4], meta[5], meta[6], poses)
        }
    }
}
