package com.apexmr.centripetal.ride

import java.io.File
import kotlin.math.PI
import org.junit.Assert.*
import org.junit.Test

class LowSpeedTrialTest {
    private val track = File(requireNotNull(System.getProperty("ride.track"))).reader().use(RideTrack::read)
    private val physics = RidePhysics(track)
    private val neutral = ObservedInput(directionReason = ObservationReason.MISSING)
    private val zero = ObservedInput(direction = true, directionReason = ObservationReason.OK,
        brakeReason = ObservationReason.NOT_ON_BRAKE)
    private val gas = zero.copy(throttle = 1.0)
    private val brake = ObservedInput(brake = .7, directionReason = ObservationReason.NO_GRIP,
        brakeReason = ObservationReason.OK)

    private fun step(state: RideState, input: ObservedInput, reset: Boolean = false) =
        physics.stepLowSpeed(state, input.lowSpeedCommand(state), reset)

    @Test fun fullRangeThrottleUsesNormalAccelerationUntilTheSpeedLimit() {
        val ready = step(physics.start(), zero)
        for (throttle in listOf(0.0, .25, .5, .75, 1.0)) {
            val command = RideCommand(ready.tick + 1, ready.epoch, throttle = throttle)
            val expected = physics.step(ready, command)
            val live = step(ready, zero.copy(throttle = throttle))
            assertEquals(throttle, live.input.throttle, 0.0)
            assertEquals(expected.speed, live.speed, 0.0)
        }
        val capped = ready.copy(speed = LOW_SPEED_LIMIT_MPS)
        assertTrue(physics.step(capped, RideCommand(capped.tick + 1, capped.epoch, throttle = 1.0))
            .speed > capped.speed)
        val live = step(capped, gas)
        assertEquals(1.0, live.input.throttle, 0.0)
        assertEquals(LOW_SPEED_LIMIT_MPS, live.speed, 0.0)
    }

    @Test fun startsTurnsAndStopsUnderTheLowSpeedEnvelope() {
        var state = physics.start()
        repeat(20) { state = step(state, neutral) }
        assertEquals(0.0, state.speed, 0.0)
        state = step(state, zero)
        var maxSpeed = 0.0
        repeat(9000) {
            if (state.location.s < track.t1End - 5) {
                val p = track.at(state.location.s)
                val error = p.yaw - state.yaw
                val steer = (if (state.location.s >= track.t1Start) .029 else 0.0) +
                    .40 * error - .025 * state.location.lateral
                state = step(state, gas.copy(steer = steer))
                maxSpeed = maxOf(maxSpeed, state.speed)
            }
        }
        assertEquals(RidePhase.DRIVING, state.phase)
        assertEquals(LOW_SPEED_LIMIT_MPS, maxSpeed, 0.0)
        assertEquals(1.0, state.input.throttle, 0.0)
        assertTrue(state.location.s >= track.t1End - 5)
        assertTrue(state.yaw > .8 * PI)
        val before = state.speed
        state = step(state, neutral)
        assertEquals(0.0, state.input.throttle, 0.0)
        assertEquals(0.0, state.input.brake, 0.0)
        assertFalse(state.input.direction)
        assertTrue(state.speed < before)
        repeat(150) { state = step(state, brake) }
        assertEquals("braking at ${state.location}, ${state.event}", RidePhase.DRIVING, state.phase)
        assertEquals(0.0, state.speed, 0.0)
        assertEquals(.7, state.input.brake, 0.0)
        assertFalse(state.input.direction)
    }

    @Test fun afterAnActualLowSpeedCollisionOnlyResetAndFreshZeroCanRestart() {
        var state = step(physics.start(), zero)
        repeat(3000) {
            if (state.phase == RidePhase.DRIVING) state = step(state, gas.copy(steer = .4))
        }
        assertEquals(RidePhase.CRASHED, state.phase)
        assertEquals(0.0, state.speed, 0.0)
        assertEquals(RidePhase.CRASHED, step(state, gas).phase)
        val crashed = state
        state = step(state, gas, reset = true)
        assertEquals(RideEvent.RESET, state.event)
        assertEquals(crashed.epoch + 1, state.epoch)
        assertEquals(minOf(crashed.safeS, crashed.location.s), state.location.s, 0.0)
        assertEquals(0.0, state.speed, 0.0)
        assertFalse(state.input.direction)
        state = step(state, gas.copy(throttleReason = ObservationReason.NEED_ZERO))
        assertEquals(0.0, state.input.throttle, 0.0)
        assertTrue(state.input.direction)
        state = step(state, gas)
        assertEquals(0.0, state.input.throttle, 0.0)
        state = step(state, zero)
        state = step(state, gas)
        assertTrue(state.speed > 0)
    }
}
