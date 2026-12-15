package com.apexmr.centripetal.practice

import kotlin.math.sqrt

internal data class Segment(val start: Meters, val end: Meters) {
    fun distanceTo(other: Segment): Float {
        val a = end - start
        val b = other.end - other.start
        val aa = a.dot(a)
        val bb = b.dot(b)
        fun endpointDistanceSquared(p: Meters, base: Meters, axis: Meters, size: Float): Float {
            val offset = p - base
            val fraction = if (size > 0f) (offset.dot(axis) / size).coerceIn(0f, 1f) else 0f
            val delta = offset - axis * fraction
            return delta.dot(delta)
        }
        val ab = a.dot(b)
        val determinant = aa * bb - ab * ab
        if (determinant > 1e-6f * aa * bb) {
            val offset = other.start - start
            val ap = a.dot(offset)
            val bp = b.dot(offset)
            val s = (bb * ap - ab * bp) / determinant
            val t = (ab * ap - aa * bp) / determinant
            if (s in 0f..1f && t in 0f..1f) return (offset + b * t - a * s).length()
        }
        return sqrt(minOf(
            endpointDistanceSquared(start, other.start, b, bb),
            endpointDistanceSquared(end, other.start, b, bb),
            endpointDistanceSquared(other.start, start, a, aa),
            endpointDistanceSquared(other.end, start, a, aa),
        ))
    }
}
