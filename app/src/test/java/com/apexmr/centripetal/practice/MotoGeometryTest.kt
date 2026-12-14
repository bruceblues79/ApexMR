package com.apexmr.centripetal.practice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MotoGeometryTest {
    private val geometry = MotoGeometry(0.64f)

    @Test fun neutralCoordinatesAreMeterSizedAndMirrored() {
        val zero = MotoPose()
        val left = geometry.position(Node.LEFT_GRIP, zero)
        val right = geometry.position(Node.RIGHT_GRIP, zero)
        assertEquals(0.64f, (right - left).length(), 0.0001f)
        assertEquals(0.94f, right.y, 0.0001f)
        assertEquals(0.265f, right.y - geometry.seatSurfaceHeight, 0.0001f)
        assertEquals(right.y, geometry.position(Node.RIGHT_CONTACT, zero).y, 0.0001f)
        assertEquals(left.y, geometry.position(Node.LEFT_CONTACT, zero).y, 0.0001f)
        assertEquals(-0.32f, right.z, 0.0001f)
        assertEquals(1.41f, (geometry.position(Node.FRONT, zero) - geometry.position(Node.REAR, zero)).length(), 0.0001f)
        for (wheel in listOf(Node.FRONT, Node.REAR)) {
            assertEquals(0.30f, geometry.position(wheel, zero).y, 0.0001f)
        }
    }

    @Test fun seatSurfaceStartsAtTheSeatedOriginWithoutMovingTheWheelsOffTheFloor() {
        for (width in listOf(BASE_GRIP_WIDTH, NARROW_GRIP_WIDTH)) {
            val bike = MotoGeometry(width)
            val zero = MotoPose()
            val seat = bike.parts(Node.SEAT).single()
            val top = bike.benchPosition + bike.position(Node.SEAT, zero, seat.offset + Meters(y = seat.size.y / 2f))
            assertEquals(0f, top.z, 0.0001f)
            assertEquals(0.675f, top.y, 0.0001f)
            for (wheel in listOf(Node.FRONT, Node.REAR)) {
                val center = bike.benchPosition + bike.position(wheel, zero)
                assertEquals(0f, center.y - bike.wheelRadius, 0.0001f)
            }
        }
    }

    @Test fun binderNamesTheMissingOrDuplicateNode() {
        val all = Node.entries.map { it.id to it }
        val missing = assertThrows(IllegalStateException::class.java) {
            bindLogicalNodes(all.filterNot { it.second == Node.RIGHT_CONTACT })
        }
        assertEquals("Missing required node: lever_right_contact", missing.message)
        val duplicate = assertThrows(IllegalStateException::class.java) {
            bindLogicalNodes(all + ("steering_pivot" to Node.STEER))
        }
        assertEquals("Duplicate logical ID: steering_pivot", duplicate.message)
    }

    @Test fun replayCheckpointsMoveOnlyTheIntendedBranches() {
        val zero = MotoPose()
        fun delta(node: Node, check: PoseCheck) =
            geometry.position(node, check.pose) - geometry.position(node, zero)
        assertTrue(delta(Node.SEAT, PoseCheck.ROLL).x > 0.15f)
        assertTrue(delta(Node.FRONT, PoseCheck.STEER).x > 0.004f)
        assertEquals(0f, delta(Node.REAR, PoseCheck.STEER).length(), 0.00001f)
        assertEquals(0f, delta(Node.SEAT, PoseCheck.STEER).length(), 0.00001f)
        for ((lever, moving, stationary) in listOf(
            Triple(PoseCheck.LEFT_LEVER, Node.LEFT_CONTACT, Node.RIGHT_CONTACT),
            Triple(PoseCheck.RIGHT_LEVER, Node.RIGHT_CONTACT, Node.LEFT_CONTACT),
        )) {
            assertTrue(delta(moving, lever).z > 0.017f)
            val grip = if (moving == Node.LEFT_CONTACT) Node.LEFT_GRIP else Node.RIGHT_GRIP
            assertTrue((geometry.position(moving, lever.pose) - geometry.position(grip, lever.pose)).length() <
                (geometry.position(moving, zero) - geometry.position(grip, zero)).length())
            assertEquals(0f, delta(stationary, lever).length(), 0.00001f)
            assertEquals(0f, delta(Node.LEFT_GRIP, lever).length(), 0.00001f)
            assertEquals(0f, delta(Node.RIGHT_GRIP, lever).length(), 0.00001f)
        }
    }

    @Test fun nodeLocalDirectionIncludesRestPitchAndAncestorRoll() {
        val forward = Meters(z = -1f)
        val neutral = geometry.direction(Node.STEER, forward, MotoPose())
        assertEquals(0.389418f, neutral.y, 0.00001f)
        assertEquals(-0.921061f, neutral.z, 0.00001f)
        val rolledAndSteered = geometry.direction(Node.STEER, forward, MotoPose(roll = -0.22f, steer = -0.18f))
        assertTrue(rolledAndSteered.x > 0.25f)
        assertEquals(1f, rolledAndSteered.length(), 0.00001f)
        val rightLeverForward = geometry.direction(Node.RIGHT_LEVER, forward, MotoPose())
        assertEquals(1f, rightLeverForward.z, 0.00001f)
        assertTrue(geometry.isLegal(MotoPose(roll = geometry.rollLimit, rightLever = geometry.leverTravel)))
        assertTrue(!geometry.isLegal(MotoPose(steer = Float.NaN)))
        assertTrue(!geometry.isLegal(MotoPose(leftLever = -0.01f)))
    }
}
