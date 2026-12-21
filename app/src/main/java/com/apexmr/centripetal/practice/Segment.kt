package com.apexmr.centripetal.practice

import kotlin.math.sqrt

internal data class Segment(val start: Meters, val end: Meters) {
    data class Contact(val distance: Float, val otherFraction: Float)

    fun distanceTo(other: Segment): Float = closestContact(other).distance

    fun distanceTo(point: Meters): Float {
        val axis = end - start
        val size = axis.dot(axis)
        val offset = point - start
        val fraction = if (size > 0f) (offset.dot(axis) / size).coerceIn(0f, 1f) else 0f
        return (offset - axis * fraction).length()
    }

    fun closestContact(other: Segment): Contact {
        val a = end - start
        val b = other.end - other.start
        val aa = a.dot(a)
        val bb = b.dot(b)
        fun project(p: Meters, axis: Meters, size: Float) =
            if (size > 0f) (p.dot(axis) / size).coerceIn(0f, 1f) else 0f
        fun distance(s: Float, t: Float): Float {
            val delta = other.start - start + b * t - a * s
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
            if (s in 0f..1f && t in 0f..1f) return Contact(sqrt(distance(s, t)), t)
        }
        val t0 = project(start - other.start, b, bb)
        val t1 = project(end - other.start, b, bb)
        var best = distance(0f, t0)
        var fraction = t0
        val atEnd = distance(1f, t1)
        if (atEnd < best) { best = atEnd; fraction = t1 }
        val atOtherStart = distance(project(other.start - start, a, aa), 0f)
        if (atOtherStart < best) { best = atOtherStart; fraction = 0f }
        val atOtherEnd = distance(project(other.end - start, a, aa), 1f)
        if (atOtherEnd < best) { best = atOtherEnd; fraction = 1f }
        return Contact(sqrt(best), fraction)
    }
}
