package com.apexmr.centripetal.ride

import java.io.File
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class RideLoopTest {
    private val track = File(requireNotNull(System.getProperty("ride.track"))).reader().use(RideTrack::read)
    private val physics = RidePhysics(track)

    private fun replay(script: RideReplay): List<RideState> {
        val evidence = File(requireNotNull(System.getProperty("ride.evidence"))).apply { mkdirs() }
        return File(evidence, "${script.name.lowercase()}.csv").bufferedWriter().use { out ->
            out.appendLine(RIDE_HEADER)
            run(script) { state, input -> out.appendLine(state.traceRow(input, 0)) }
        }
    }

    private fun run(script: RideReplay, observe: (RideState, RideCommand) -> Unit = { _, _ -> }): List<RideState> {
        var state = physics.start()
        return (1L..script.duration).map { tick ->
            val input = script.input(tick)
            state = physics.step(state, input, script.reset(tick))
            observe(state, input)
            state
        }
    }

    @Test fun configurationUsesMetersAndRightPositiveHeading() {
        val entry = track.at(track.t1Start)
        val midpoint = track.at((track.t1Start+track.t1End)/2)
        val exit = track.at(track.t1End)
        assertEquals(240.0, entry.x, 1e-7)
        assertEquals(300.0, midpoint.x, 1e-7)
        assertEquals(60.0, midpoint.z, 1e-7)
        assertEquals(PI/2, midpoint.yaw, 1e-7)
        assertEquals(120.0, exit.z, 1e-7)
        assertEquals(PI, exit.yaw, 1e-7)
        assertEquals(29.0, midpoint.left+track.shoulder, 1e-7)
        assertEquals(7.0, entry.left, 1e-7)
        assertEquals(7.0, exit.left, 1e-7)
        for (s in listOf(track.t1Start, track.t1End)) {
            val a = track.at(s-.01)
            val b = track.at(s+.01)
            assertEquals(.02, hypot(b.x-a.x,b.z-a.z), 1e-5)
            assertTrue(abs(b.yaw-a.yaw) < .001)
        }
    }

    @Test fun earlyBrakingAndLeanOnlyFinishT1() {
        val states = replay(RideReplay.NORMAL)
        val entry = states.first { it.location.s >= track.t1Start }
        val brake = states.first { it.input.brake > 0 }
        assertTrue(brake.location.s in 118.0..123.0)
        assertTrue(brake.speed - entry.speed > 7)
        assertTrue(entry.speed in 17.0..19.0)
        assertTrue(states.all { it.steer == 0.0 && !it.inRunoff && it.phase != RidePhase.CRASHED })
        assertTrue(states.last().phase == RidePhase.FINISHED)
        assertTrue(abs(states.last().yaw - PI) < .10)
        assertTrue(abs(states.last().location.lateral) <= track.road)
        assertEquals(states, run(RideReplay.NORMAL))
    }

    @Test fun worldMotionKeepsVehicleAtOriginAndForwardAlongNegativeZ() {
        val pose = physics.start().copy(x = 300.0, z = 60.0, yaw = PI/2)
        val view = pose.worldInRiderFrame()
        assertEquals(300.0, view.x, 1e-9)
        assertEquals(60.0, view.z, 1e-9)
        assertEquals(PI/2, view.yaw, 1e-9)
        // The next point along the vehicle heading is (300, 70) in simulation coordinates.
        val x = view.x + 70*cos(view.yaw) - 300*sin(view.yaw)
        val z = view.z - 70*sin(view.yaw) - 300*cos(view.yaw)
        assertEquals(0.0, x, 1e-9)
        assertEquals(-10.0, z, 1e-9)
    }

    @Test fun lateBrakingRunsWideThenRejoinsRoadBeforeExit() {
        val states = replay(RideReplay.LATE)
        assertTrue(states.first { it.input.brake > 0 }.location.s > 195)
        val wide = states.first { it.event == RideEvent.RUNOFF_ENTER }
        assertTrue(wide.location.s in track.t1Start..track.t1End)
        assertTrue(states.any { it.event == RideEvent.RUNOFF_EXIT && it.tick > wide.tick })
        assertTrue(states.any { it.tick > wide.tick && it.location.s < track.t1End && it.surface == Surface.ROAD })
        assertTrue(states.none { it.phase == RidePhase.CRASHED })
        assertEquals(RidePhase.FINISHED, states.last().phase)
    }

    @Test fun aCrossingStopsAtTheVisibleInnerBarrier() {
        val states = replay(RideReplay.WALL)
        val hit = states.single { it.event == RideEvent.WALL }
        assertEquals(track.wall, hit.location.lateral, .001)
        assertEquals(0.0, hit.speed, 0.0)
        assertEquals(RidePhase.CRASHED, states.last().phase)
        assertTrue(states.dropWhile { it != hit }.all { it.x == hit.x && it.z == hit.z })
    }

    @Test fun fallRestoresLastSafeProgressWithoutReusingControls() {
        val states = replay(RideReplay.FALL)
        val crash = states.single { it.event == RideEvent.LOST_GRIP }
        val reset = states.single { it.event == RideEvent.RESET }
        assertTrue(reset.location.s <= crash.location.s)
        assertEquals(crash.safeS, reset.location.s, 0.0)
        assertEquals(track.at(reset.location.s).yaw, reset.yaw, 0.0)
        assertEquals(0.0, reset.speed, 0.0)
        val rearm = states.first { it.tick > reset.tick && it.event == RideEvent.REARMED }
        val interlock = states.filter { it.tick in reset.tick until rearm.tick }
        assertTrue(interlock.any { it.input.reason == InputReason.BEFORE_RESET })
        assertTrue(interlock.any { it.input.reason == InputReason.NO_GRIP })
        assertTrue(interlock.any { it.input.reason == InputReason.NEED_ZERO })
        assertTrue(interlock.all { it.input.throttle == 0.0 && it.input.brake == 0.0 && it.speed == 0.0 })
        assertTrue(states.last().speed > 5)
    }

    @Test fun freshBrakeWorksWithoutGripAndStaleControlsExpire() {
        var state = physics.step(physics.start(), RideCommand(1, 0))
        repeat(200) { state = physics.step(state, RideCommand(state.tick+1, 0, throttle = 1.0)) }
        val brake = RideCommand(state.tick + 1, 0, grip = false, throttle = 1.0, brake = .5, steer = .5, lean = .6)
        state = physics.step(state, brake)
        assertEquals(.5, state.input.brake, 0.0)
        assertEquals(0.0, state.input.throttle, 0.0)
        assertFalse(state.input.direction)
        assertEquals(0.0, state.yaw, 0.0)
        repeat(11) { state = physics.step(state, brake) }
        assertEquals(InputReason.STALE, state.input.reason)
        assertEquals(0.0, state.input.brake, 0.0)
        val previousRun = RideCommand(state.tick+1, -1, throttle = 1.0, brake = .7)
        assertEquals(InputReason.WRONG_RUN, physics.step(state, previousRun).input.reason)
    }
}
