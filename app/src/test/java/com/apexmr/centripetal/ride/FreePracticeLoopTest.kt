package com.apexmr.centripetal.ride

import java.io.File
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class FreePracticeLoopTest {
    private val track = File(requireNotNull(System.getProperty("ride.fullTrack"))).reader().use(RideTrack::read)
    private val physics = RidePhysics(track)

    private fun run(replay: RideReplay, ticks: Long = replay.duration, save: Boolean = true): List<RideState> {
        fun drive(record: (RideState, RideCommand) -> Unit): List<RideState> {
            var state = physics.start()
            return (1L..ticks).map { tick ->
                val command = replay.input(tick, track, state)
                state = physics.stepLowSpeed(state, command, reset = false)
                record(state, command)
                state
            }
        }
        if (!save) return drive { _, _ -> }
        val evidence = File(requireNotNull(System.getProperty("ride.evidence"))).apply { mkdirs() }
        return File(evidence, "${replay.name.lowercase()}.csv").bufferedWriter().use { out ->
            out.appendLine(RIDE_HEADER)
            drive { state, command -> out.appendLine(state.traceRow(command, 0)) }
        }
    }

    // Measure gate intersections from world positions independently of station projection.
    private fun crossed(states: List<RideState>): List<Pair<String, Long>> = states.zipWithNext().flatMap { (a, b) ->
        track.gates.mapNotNull { (name, station) ->
            val p = track.at(station)
            val c = cos(p.yaw)
            val s = sin(p.yaw)
            fun longitudinal(state: RideState) = (state.x - p.x) * c + (state.z - p.z) * s
            fun lateral(state: RideState) = -(state.x - p.x) * s + (state.z - p.z) * c
            val from = longitudinal(a)
            val to = longitudinal(b)
            if (from < 0 && to >= 0) {
                val t = -from / (to - from)
                val d = lateral(a) * (1 - t) + lateral(b) * t
                if (d in -p.left..track.shoulder) name to b.tick else null
            } else null
        }
    }

    @Test fun lowSpeedReplayCrossesAllSectionsAndReturnsFromG3ToStartFinish() {
        val states = run(RideReplay.FULL_LOOP)
        assertEquals(states, run(RideReplay.FULL_LOOP, save = false))
        assertEquals(listOf("SF", "G1", "G2", "G3", "SF"), crossed(states).map { it.first })
        assertTrue(states.last().location.s > track.end + track.gates.getValue("SF"))
        assertTrue(states.all { it.phase == RidePhase.DRIVING && it.surface == Surface.ROAD })
        assertEquals(LOW_SPEED_LIMIT_MPS, states.maxOf { it.speed }, 0.0)
        assertEquals(1.0, states.last().input.throttle, 0.0)
        for (seam in track.segments.values.drop(1) + track.end) {
            val (a, b) = states.zipWithNext().first { (a, b) -> a.location.s < seam && b.location.s >= seam }
            assertTrue("step at $seam: ${a.location} -> ${b.location}", b.location.s - a.location.s < .08)
            assertTrue(hypot(b.x - a.x, b.z - a.z) <= LOW_SPEED_LIMIT_MPS * RIDE_DT + 1e-9)
            assertTrue(abs(b.yaw - a.yaw) < .01)
        }
    }

    @Test fun G3ShortcutHitsVisibleInnerBoundaryBeforeReachingFinish() {
        val states = run(RideReplay.G3_CUT)
        val passes = crossed(states)
        assertEquals(listOf("SF", "G1", "G2", "G3"), passes.map { it.first })
        val hit = states.single { it.event == RideEvent.WALL }
        assertTrue(hit.tick > passes.last().second)
        assertEquals(track.wall, hit.location.lateral, .002)
        assertEquals(0.0, hit.speed, 0.0)
        assertTrue(states.dropWhile { it.tick < hit.tick }.all {
            it.phase == RidePhase.CRASHED && it.x == hit.x && it.z == hit.z
        })
    }

    @Test fun projectionAcrossTheSeamMaintainsStationOnBothSidesAndMultipleLaps() {
        assertEquals(951.757, track.end, .001)
        for (lap in -1..2) {
            val seam = lap * track.end
            for (offset in listOf(-.05, .05)) {
                val pose = track.at(seam + offset)
                val at = track.locate(pose.x, pose.z, seam - offset)
                assertEquals(seam + offset, at.s, 1e-8)
                assertEquals(0.0, at.lateral, 1e-8)
            }
        }
    }

    @Test fun freePracticeReaches100AndStopsBeforeT1WithoutTruncatingThrottle() {
        var state = physics.start()
        fun step(throttle: Double, brake: Double = 0.0) {
            state = physics.stepFreePractice(state, RideCommand(state.tick + 1, state.epoch,
                throttle = throttle, brake = brake), reset = false)
        }
        step(0.0)
        repeat(1600) {
            if (state.speed < 100 / 3.6) {
                step(1.0)
                assertEquals(1.0, state.input.throttle, 0.0)
            }
        }
        val at100 = state
        assertTrue(at100.speed >= 100 / 3.6)
        assertTrue(at100.location.s < track.segments.getValue("t1-right"))
        repeat(700) { if (state.speed > 0) step(0.0, 1.0) }
        assertEquals(0.0, state.speed, 0.0)
        assertEquals(RidePhase.DRIVING, state.phase)
        assertTrue(state.location.s in at100.location.s..<track.segments.getValue("t1-right"))
        println("0–100 in ${(at100.tick - 1) * RIDE_DT}s, full-brake stop in " +
            "${(state.tick - at100.tick) * RIDE_DT}s over ${state.location.s - at100.location.s}m")
    }

    @Test fun freePracticeAboveLowSpeedStillHitsAndStopsAtTheInnerWall() {
        var state = physics.start()
        fun step(throttle: Double, lean: Double = 0.0) {
            state = physics.stepFreePractice(state, RideCommand(state.tick + 1, state.epoch,
                throttle = throttle, lean = lean), reset = false)
        }
        step(0.0)
        repeat(750) { if (state.speed < 20) step(1.0) }
        assertTrue(state.speed >= 20)
        var beforeHit = state
        repeat(350) {
            if (state.phase == RidePhase.DRIVING) {
                beforeHit = state
                step(0.0, .55)
            }
        }
        assertTrue(beforeHit.speed > LOW_SPEED_LIMIT_MPS)
        assertEquals(RideEvent.WALL, state.event)
        assertEquals(RidePhase.CRASHED, state.phase)
        assertEquals(track.wall, state.location.lateral, .002)
        assertEquals(0.0, state.speed, 0.0)
        println("wall entry at ${beforeHit.speed * 3.6} km/h, stopped at offset ${state.location.lateral}m")
    }
}
