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
    val segments: Map<String, Double>,
    val gates: Map<String, Double>,
    private val poses: List<TrackPose>,
) {
    val end = poses.last().s
    val closed = gates.isNotEmpty()
    private val edgeCount = poses.lastIndex

    private fun localIndex(s: Double): Int {
        val hit = poses.binarySearchBy(s) { it.s }
        return (if (hit >= 0) hit else -hit - 2).coerceIn(0, poses.lastIndex - 1)
    }

    private fun cycle(s: Double) = if (closed) floor(s / end).toInt() else 0
    private fun edge(s: Double): Int {
        val lap = cycle(s)
        return lap * edgeCount + localIndex(s - lap * end)
    }

    fun at(s: Double): TrackPose {
        val lap = cycle(s)
        val i = localIndex(s - lap * end)
        val (a, b) = poses[i] to poses[i + 1]
        val t = ((s - lap * end - a.s) / (b.s - a.s)).coerceIn(0.0, 1.0)
        fun lerp(x: Double, y: Double) = x + (y - x) * t
        return TrackPose(lerp(a.s, b.s) + lap * end, lerp(a.x, b.x), lerp(a.y, b.y), lerp(a.z, b.z),
            lerp(a.yaw, b.yaw) + lap * 2 * PI, lerp(a.left, b.left))
    }

    fun locate(x: Double, z: Double, near: Double): TrackLocation {
        var closest = Double.POSITIVE_INFINITY
        var progress = near
        for (edge in edge(near - 5)..edge(near + 5)) {
            val i = Math.floorMod(edge, edgeCount)
            val lap = Math.floorDiv(edge, edgeCount)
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
                progress = a.s + (b.s-a.s)*t + lap * end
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
            val version = rows.next()
            require(version in setOf("P2C/1", "LOOP/1"))
            val closed = version == "LOOP/1"
            fun row(size: Int) = rows.next().split('\t').map(String::toDouble)
                .also { require(it.size == size && it.all(Double::isFinite)) }
            val meta = row(7)
            fun stations() = rows.next().split('\t').associate {
                val (name, s) = it.split(':', limit = 2)
                name to s.toDouble().also { station -> require(station.isFinite()) }
            }
            val segments = if (closed) stations() else emptyMap()
            val gates = if (closed) stations() else emptyMap()
            val poses = buildList {
                while (rows.hasNext()) {
                    val p = row(6)
                    add(TrackPose(p[0], p[1], p[2], p[3], p[4], p[5]))
                }
            }
            require(poses.size >= 3 && poses.first().s == 0.0 && poses.zipWithNext().all { (a, b) ->
                b.s > a.s && hypot(b.x-a.x, b.z-a.z) > 0 && b.left >= meta[1]
            })
            if (closed) {
                val a = poses.first()
                val b = poses.last()
                require(a.x == b.x && a.y == b.y && a.z == b.z && a.left == b.left &&
                    abs(b.yaw - a.yaw - 2 * PI) < 1e-8)
                require(segments.values.first() == 0.0 && gates.keys.toList() == listOf("SF", "G1", "G2", "G3"))
                for (stations in listOf(segments, gates)) {
                    require(stations.values.all { it in 0.0..<b.s } &&
                        stations.values.zipWithNext().all { (from, to) -> from < to })
                }
            }
            RideTrack(meta[0], meta[1], meta[2], meta[3], meta[4], meta[5], meta[6], segments, gates, poses)
        }
    }
}
