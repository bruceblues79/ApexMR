package com.apexmr.centripetal.practice

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal data class Meters(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    operator fun plus(b: Meters) = Meters(x + b.x, y + b.y, z + b.z)
    operator fun minus(b: Meters) = Meters(x - b.x, y - b.y, z - b.z)
    operator fun times(k: Float) = Meters(x * k, y * k, z * k)
    fun dot(b: Meters) = x * b.x + y * b.y + z * b.z
    fun cross(b: Meters) = Meters(y * b.z - z * b.y, z * b.x - x * b.z, x * b.y - y * b.x)
    fun length() = sqrt(dot(this))
    fun rotated(axis: Meters, rad: Float): Meters =
        this * cos(rad) + axis.cross(this) * sin(rad) + axis * (axis.dot(this) * (1f - cos(rad)))
}

internal enum class Node(val id: String, val parent: Node? = null) {
    BIKE("bike_root"),
    ROLL("roll_pivot", BIKE),
    STEER("steering_pivot", ROLL),
    SEAT("seat_anchor", ROLL),
    REAR("rear_wheel_anchor", ROLL),
    FRONT("front_wheel_anchor", STEER),
    LEFT_GRIP("grip_left", STEER),
    RIGHT_GRIP("grip_right", STEER),
    LEFT_LEVER("lever_left_pivot", STEER),
    RIGHT_LEVER("lever_right_pivot", STEER),
    LEFT_CONTACT("lever_left_contact", LEFT_LEVER),
    RIGHT_CONTACT("lever_right_contact", RIGHT_LEVER),
}

internal fun <T> bindLogicalNodes(namedNodes: Iterable<Pair<String, T>>): Map<Node, T> {
    val logicalIds = Node.entries.associateBy(Node::id)
    val bound = mutableMapOf<Node, T>()
    for ((name, value) in namedNodes) {
        val id = logicalIds[name] ?: continue
        check(!bound.containsKey(id)) { "Duplicate logical ID: ${id.id}" }
        bound[id] = value
    }
    Node.entries.forEach { check(it in bound) { "Missing required node: ${it.id}" } }
    return bound.toMap()
}

internal data class MotoPose(
    val roll: Float = 0f,
    val steer: Float = 0f,
    val leftLever: Float = 0f,
    val rightLever: Float = 0f,
)

internal enum class PartColor { BODY, FRAME, WHEEL, LEFT, RIGHT, RIGHT_BRAKE }
internal data class Part(
    val size: Meters,
    val offset: Meters = Meters(),
    val color: PartColor = PartColor.FRAME,
    val wheel: Boolean = false,
    val pitch: Float = 0f,
)

internal enum class BrakeHeight(val dropMm: Int) {
    DROP_6(6), DROP_12(12);

    val dropM get() = dropMm / 1000f
}

internal class MotoGeometry(val gripWidth: Float, val rightBrakeDropM: Float = 0f) {
    val rollLimit = 0.65f
    val steerLimit = 0.52f
    val leverTravel = 0.32f
    val wheelRadius = 0.30f
    private val seatSize = Meters(0.29f, 0.095f, 0.49f)
    val seatSurfaceHeight = 0.675f
    val benchPosition get() = Meters(z = -offset(Node.SEAT).z)
    private val halfWidth = gripWidth / 2f
    private val barY = -0.02f
    private val pitchAxis = Meters(x = 1f)
    private val leverSpanM = 0.16f
    val rightLeverInradius = 0.0125f
    // Neutral joint frames expressed in bike axes: +X right, +Y up, -Z forward.
    fun framePitch(node: Node?): Float = when (node) {
        Node.STEER -> 0.40f
        Node.RIGHT_LEVER -> Math.PI.toFloat()
        else -> 0f
    }

    fun localAxis(node: Node): Meters? = when (node) {
        Node.ROLL -> Meters(z = 1f)
        Node.LEFT_GRIP, Node.RIGHT_GRIP, Node.FRONT, Node.REAR -> Meters(x = 1f)
        Node.STEER, Node.LEFT_LEVER, Node.RIGHT_LEVER -> Meters(y = 1f)
        else -> null
    }

    fun axis(node: Node): Meters? = localAxis(node)?.rotated(pitchAxis, framePitch(node))

    fun offset(node: Node): Meters = when (node) {
        Node.BIKE, Node.ROLL -> Meters()
        Node.STEER -> Meters(0f, 0.96f, -0.43f)
        Node.SEAT -> Meters(0f, seatSurfaceHeight - seatSize.y / 2f, 0.26f)
        Node.REAR -> Meters(0f, wheelRadius, 0.68f)
        Node.FRONT -> Meters(0f, wheelRadius - 0.96f, -0.30f)
        Node.LEFT_GRIP -> Meters(-halfWidth, barY, 0.11f)
        Node.RIGHT_GRIP -> Meters(halfWidth, barY, 0.11f)
        Node.LEFT_LEVER -> Meters(-halfWidth + 0.065f, barY, 0.055f)
        Node.RIGHT_LEVER -> Meters(halfWidth - 0.065f, barY - rightBrakeDropM, 0.055f)
        Node.LEFT_CONTACT -> Meters(-0.075f, 0f, -0.012f)
        Node.RIGHT_CONTACT -> Meters(0.075f, 0f, -0.012f)
    }

    fun angle(node: Node, pose: MotoPose): Float = when (node) {
        Node.ROLL -> pose.roll
        Node.STEER -> pose.steer
        Node.LEFT_LEVER -> pose.leftLever
        Node.RIGHT_LEVER -> pose.rightLever
        else -> 0f
    }

    fun isLegal(pose: MotoPose): Boolean =
        pose.roll in -rollLimit..rollLimit && pose.steer in -steerLimit..steerLimit &&
            pose.leftLever in 0f..leverTravel && pose.rightLever in 0f..leverTravel

    fun position(node: Node, pose: MotoPose, pointInNode: Meters = Meters()): Meters {
        var point = pointInNode.rotated(pitchAxis, framePitch(node))
        var current: Node? = node
        while (current != null) {
            val axis = axis(current)
            if (axis != null) point = point.rotated(axis, angle(current, pose))
            point += offset(current)
            current = current.parent
        }
        return point
    }

    fun direction(node: Node, directionInNode: Meters, pose: MotoPose): Meters {
        var direction = directionInNode.rotated(pitchAxis, framePitch(node))
        var current: Node? = node
        while (current != null) {
            axis(current)?.let { direction = direction.rotated(it, angle(current, pose)) }
            current = current.parent
        }
        return direction
    }

    fun rightLeverSpan(pose: MotoPose): Segment {
        val node = Node.RIGHT_LEVER
        val center = position(node, pose, leverCenter(Node.RIGHT_CONTACT).rotated(pitchAxis, -framePitch(node)))
        val halfSpan = direction(node, Meters(x = leverSpanM * 0.5f), pose)
        return Segment(center - halfSpan, center + halfSpan)
    }

    fun partLocalOffset(node: Node, part: Part) = part.offset.rotated(pitchAxis, -framePitch(node))

    private fun leverCenter(contact: Node) = offset(contact) * 0.84f

    private fun leverPart(contact: Node, color: PartColor) =
        Part(Meters(leverSpanM, 0.014f, 0.014f), leverCenter(contact), color)

    fun parts(node: Node): List<Part> = when (node) {
        Node.BIKE -> listOf(Part(Meters(0.96f, 0.025f, 1.9f), Meters(y = -0.0125f)))
        Node.ROLL -> listOf(
            Part(Meters(0.34f, 0.28f, 0.94f), Meters(0f, 0.44f, 0.08f), PartColor.BODY),
            Part(Meters(0.18f, 0.12f, 0.62f), Meters(0f, 0.34f, 0.45f)),
        )
        Node.STEER -> listOf(
            Part(Meters(gripWidth, 0.032f, 0.034f), Meters(0f, barY, 0.11f)),
            Part(Meters(0.09f, 0.73f, 0.10f), offset(Node.FRONT) * 0.46f, pitch = 0.42f),
        )
        Node.SEAT -> listOf(Part(seatSize, color = PartColor.WHEEL))
        Node.REAR, Node.FRONT -> listOf(Part(Meters(0.11f, wheelRadius * 2f, wheelRadius * 2f),
            color = PartColor.WHEEL, wheel = true))
        Node.LEFT_GRIP, Node.RIGHT_GRIP -> listOf(Part(Meters(0.13f, 0.052f, 0.052f),
            color = if (node == Node.LEFT_GRIP) PartColor.LEFT else PartColor.RIGHT))
        Node.LEFT_LEVER -> listOf(leverPart(Node.LEFT_CONTACT, PartColor.BODY))
        Node.RIGHT_LEVER -> listOf(leverPart(Node.RIGHT_CONTACT, PartColor.RIGHT_BRAKE))
        Node.LEFT_CONTACT, Node.RIGHT_CONTACT -> emptyList()
    }
}
