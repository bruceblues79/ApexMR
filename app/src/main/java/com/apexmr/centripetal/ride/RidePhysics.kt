package com.apexmr.centripetal.ride

import com.apexmr.centripetal.practice.MotoGeometry
import com.apexmr.centripetal.practice.MotoPose
import kotlin.math.*

internal const val RIDE_HZ = 100
internal const val RIDE_DT = 1.0 / RIDE_HZ
internal const val LOW_SPEED_LIMIT_MPS = 6.0
internal const val LOW_SPEED_DURATION = 120L * RIDE_HZ
private const val MAX_SAMPLE_AGE_TICKS = 10L
private const val G = 9.81

internal enum class RidePhase { DRIVING, CRASHED, FINISHED }
internal enum class RideEvent { NONE, RUNOFF_ENTER, RUNOFF_EXIT, WALL, OUTER_EDGE, LOST_GRIP, RESET, REARMED, EXIT }
internal enum class InputReason { SCRIPT, LIVE, MISSING, STALE, BEFORE_RESET, WRONG_RUN, NO_GRIP, NEED_ZERO }

internal data class RideCommand(
    val tick: Long,
    val epoch: Int,
    val grip: Boolean = true,
    val throttleQualified: Boolean = grip,
    val brakeQualified: Boolean = true,
    val throttle: Double = 0.0,
    val brake: Double = 0.0,
    val steer: Double = 0.0,
    val lean: Double = 0.0,
)

internal data class RideInput(
    val reason: InputReason = InputReason.NEED_ZERO,
    val direction: Boolean = false,
    val throttle: Double = 0.0,
    val brake: Double = 0.0,
)

internal data class RideState(
    val tick: Long,
    val epoch: Int,
    val x: Double,
    val z: Double,
    val yaw: Double,
    val location: TrackLocation,
    val safeS: Double,
    val speed: Double = 0.0,
    val lean: Double = 0.0,
    val steer: Double = 0.0,
    val lateralAcceleration: Double = 0.0,
    val surface: Surface = Surface.ROAD,
    val inRunoff: Boolean = false,
    val overGripTicks: Int = 0,
    val phase: RidePhase = RidePhase.DRIVING,
    val armed: Boolean = false,
    val resetTick: Long = -1,
    val event: RideEvent = RideEvent.NONE,
    val input: RideInput = RideInput(),
)

internal data class RiderView(val x: Double, val z: Double, val yaw: Double)

internal fun RideState.worldInRiderFrame() =
    RiderView(-z*cos(yaw) + x*sin(yaw), z*sin(yaw) + x*cos(yaw), yaw)

internal fun RideState.displayPose(geometry: MotoGeometry) = MotoPose(
    roll = (-lean).toFloat().coerceIn(-geometry.rollLimit, geometry.rollLimit),
    steer = (-steer).toFloat().coerceIn(-geometry.steerLimit, geometry.steerLimit),
    rightLever = input.brake.toFloat() * geometry.leverTravel,
)

internal class RidePhysics(private val track: RideTrack) {
    fun start() = place(track.spawnS, track.spawnD, 0, 0, -1, RideEvent.NONE)

    private fun place(s: Double, d: Double, tick: Long, epoch: Int, resetTick: Long, event: RideEvent): RideState {
        val p = track.at(s)
        val location = TrackLocation(s, d, p.left)
        return RideState(tick, epoch, p.x-d*sin(p.yaw), p.z+d*cos(p.yaw), p.yaw, location, s,
            resetTick = resetTick, event = event)
    }

    fun step(old: RideState, command: RideCommand?, reset: Boolean = false): RideState =
        integrate(old, command, reset, 35.0, InputReason.SCRIPT)

    fun stepLowSpeed(old: RideState, command: RideCommand?, reset: Boolean): RideState =
        integrate(old, command, reset, LOW_SPEED_LIMIT_MPS, InputReason.LIVE)

    fun stepFreePractice(old: RideState, command: RideCommand?, reset: Boolean): RideState =
        integrate(old, command, reset, Double.POSITIVE_INFINITY, InputReason.LIVE)

    private fun integrate(old: RideState, command: RideCommand?, reset: Boolean,
                          speedLimit: Double, source: InputReason): RideState {
        val tick = old.tick + 1
        if (old.phase == RidePhase.CRASHED && reset) {
            val resetS = if (source == InputReason.LIVE) minOf(old.safeS, old.location.s) else old.safeS
            return place(resetS, 0.0, tick, old.epoch + 1, tick, RideEvent.RESET)
        }
        if (old.phase != RidePhase.DRIVING) return old.copy(tick = tick, event = RideEvent.NONE,
            input = RideInput(InputReason.MISSING))
        val rejection = when {
            command == null -> InputReason.MISSING
            command.tick <= old.resetTick -> InputReason.BEFORE_RESET
            command.epoch != old.epoch -> InputReason.WRONG_RUN
            tick - command.tick !in 0..MAX_SAMPLE_AGE_TICKS -> InputReason.STALE
            else -> null
        }
        val fresh = if (rejection == null) command else null
        val grip = fresh?.grip == true
        val zero = grip && fresh?.throttleQualified == true && fresh.throttle <= .015
        val armed = old.armed || zero
        val reason = rejection ?: when {
            !grip -> InputReason.NO_GRIP
            !armed -> InputReason.NEED_ZERO
            else -> source
        }
        val input = RideInput(reason, grip, if (armed && grip && fresh?.throttleQualified == true)
            fresh.throttle.coerceIn(0.0, 1.0) else 0.0,
            if (fresh?.brakeQualified == true) fresh.brake.coerceIn(0.0, 1.0) else 0.0)
        val mu = when (old.surface) {
            Surface.ROAD -> .96
            Surface.SHOULDER -> .84
            Surface.RUNOFF -> .77
            else -> .42
        }
        val rolling = when (old.surface) {
            Surface.ROAD -> .24
            Surface.SHOULDER -> .32
            Surface.RUNOFF -> .45
            else -> .90
        }
        val acceleration = 5*input.throttle*(1-input.brake) - 8*input.brake - rolling - .004*old.speed*old.speed
        val speed = (old.speed + acceleration*RIDE_DT).coerceIn(0.0, speedLimit)
        val v = (speed+old.speed)/2
        fun approach(value: Double, target: Double, tau: Double) = value + (target-value)*(1-exp(-RIDE_DT/tau))
        val lean = approach(old.lean, if (grip) checkNotNull(fresh).lean.coerceIn(-.88, .88) else 0.0, .20)
        val steer = approach(old.steer, if (grip) checkNotNull(fresh).steer.coerceIn(-.55, .55) else 0.0, .15)
        val w = ((v-4)/8).coerceIn(0.0, 1.0).let { it*it*(3-2*it) }
        val demand = (1-w)*v*v*tan(steer)/1.48 + w*G*tan(lean)
        val longForce = max(0.0, -acceleration - rolling - .004*old.speed*old.speed)
        val available = sqrt(max(0.0, (mu*G).pow(2)-longForce.pow(2)))
        val lateral = demand.coerceIn(-available, available)
        val overload = if (v > 5 && abs(demand) > available+.18) old.overGripTicks+1 else 0
        val yawDelta = if (v > .01) lateral/v*RIDE_DT else 0.0
        val midYaw = old.yaw + yawDelta/2
        val dx = v*RIDE_DT*cos(midYaw)
        val dz = v*RIDE_DT*sin(midYaw)
        var fraction = 1.0
        var location = track.locate(old.x+dx, old.z+dz, old.location.s)
        var event = boundary(location)
        if (event != RideEvent.NONE) {
            var lo = 0.0
            var hi = 1.0
            repeat(10) {
                val t = (lo+hi)/2
                if (boundary(track.locate(old.x+t*dx, old.z+t*dz, old.location.s)) == RideEvent.NONE) lo = t
                else hi = t
            }
            fraction = hi
            location = track.locate(old.x+hi*dx, old.z+hi*dz, old.location.s)
        } else if (overload >= 22) {
            event = RideEvent.LOST_GRIP
        }
        val crashed = event == RideEvent.WALL || event == RideEvent.OUTER_EDGE || event == RideEvent.LOST_GRIP
        val surface = track.surface(location)
        val runoff = surface == Surface.RUNOFF
        val finished = !track.closed && !crashed && location.s >= track.end
        if (!crashed) event = when {
            finished -> RideEvent.EXIT
            runoff && !old.inRunoff -> RideEvent.RUNOFF_ENTER
            !runoff && old.inRunoff -> RideEvent.RUNOFF_EXIT
            !old.armed && armed -> RideEvent.REARMED
            else -> RideEvent.NONE
        }
        val safe = if (!crashed && surface == Surface.ROAD) location.s else old.safeS
        return RideState(tick, old.epoch, old.x+dx*fraction, old.z+dz*fraction, old.yaw+yawDelta*fraction,
            location, safe, if (crashed || finished) 0.0 else speed, lean, steer, lateral, surface,
            runoff, overload, when {
                crashed -> RidePhase.CRASHED
                finished -> RidePhase.FINISHED
                else -> RidePhase.DRIVING
            }, armed, old.resetTick, event, input)
    }

    private fun boundary(p: TrackLocation) = when {
        p.lateral >= track.wall -> RideEvent.WALL
        p.lateral < -p.left -> RideEvent.OUTER_EDGE
        else -> RideEvent.NONE
    }
}
