package com.apexmr.centripetal.ride

import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.cos

internal enum class RideReplay(val title: String, val duration: Long, val fullLoop: Boolean = false) {
    NORMAL("Normal T1", 2900),
    LATE("Late brake", 3000),
    WALL("Barrier", 850),
    FALL("Fall & restart", 2200),
    FULL_LOOP("Full circuit", 16600, true),
    G3_CUT("G3 shortcut", 12000, true);

    fun input(tick: Long, track: RideTrack? = null, state: RideState? = null): RideCommand {
        if (fullLoop) return circuitInput(tick, checkNotNull(track), checkNotNull(state))
        val controls = when (this) {
            NORMAL -> normal
            LATE -> late
            WALL -> wall
            FALL -> fall
            else -> error("Expected T1 replay")
        }
        if (this == FALL && tick in 1650..1699)
            return RideCommand(1649, 0, throttle = 1.0, brake = .3, lean = .7)
        if (this == FALL && tick >= 1700) {
            val grip = tick >= 1730
            return RideCommand(tick, 1, grip, brakeQualified = false,
                throttle = if (tick in 1780..1809) 0.0 else 1.0)
        }
        val c = controls.last { it.tick <= tick }
        return RideCommand(tick, 0, throttle = c.throttle, brake = c.brake, steer = c.steer, lean = c.lean)
    }

    fun reset(tick: Long) = this == FALL && tick == 1650L

    private fun circuitInput(tick: Long, track: RideTrack, state: RideState): RideCommand {
        val s = state.location.s
        val ahead = track.at(s + 4)
        val shortcut = this == G3_CUT && s > track.gates.getValue("G3") + 1.0
        val finish = track.at(track.gates.getValue("SF"))
        val target = if (shortcut) atan2(finish.z - state.z, finish.x - state.x) else ahead.yaw
        val delta = target - state.yaw
        val heading = atan2(sin(delta), cos(delta))
        val steer = (heading * .48 - if (shortcut) 0.0 else state.location.lateral * .030)
            .coerceIn(-.40, .40)
        return RideCommand(tick, state.epoch, throttle = if (tick == 1L) 0.0 else 1.0, steer = steer)
    }

    private data class Keys(val tick: Long, val throttle: Double = 0.0, val brake: Double = 0.0,
                            val steer: Double = 0.0, val lean: Double = 0.0)

    companion object {
        private val normal = listOf(
            Keys(0), Keys(50, 1.0), Keys(795, brake = .62), Keys(916, .3072),
            Keys(1430, .3072, lean = .5025), Keys(2479, .3072), Keys(2510, .55),
        )
        private val late = listOf(
            Keys(0), Keys(50, 1.0), Keys(1080, brake = .60), Keys(1228, .37),
            Keys(1266, .37, lean = .5377), Keys(1610, .37, lean = .6271),
            Keys(1743, .37, lean = .56), Keys(1934, .37, lean = .5557),
            Keys(2255, .44),
        )
        private val wall = listOf(
            Keys(0), Keys(50, .65), Keys(260, .55, steer = .26, lean = .30),
            Keys(435, .55, steer = .08, lean = .20),
        )
        private val fall = normal.takeWhile { it.tick < 1500 } + Keys(1500, brake = .40, lean = .88)
    }
}

internal fun RideState.traceRow(command: RideCommand?, physicsNs: Long) = listOf(
    tick, tick * 10, epoch, command?.tick ?: "", command?.epoch ?: "", command?.grip ?: "",
    command?.throttleQualified ?: "", command?.brakeQualified ?: "", command?.throttle ?: "",
    command?.brake ?: "", command?.steer ?: "", command?.lean ?: "", input.reason, input.direction,
    input.throttle, input.brake, speed, x, z, yaw, lean, steer, lateralAcceleration, location.s,
    location.lateral, location.left, safeS, surface, phase, armed, event, physicsNs,
).joinToString(",")

internal const val RIDE_HEADER =
    "tick,sim_ms,epoch,sample_tick,sample_epoch,grip,throttle_qualified,brake_qualified,requested_throttle," +
        "requested_brake,requested_steer_rad,requested_lean_rad,input_reason,direction,throttle,brake," +
        "speed_mps,x_m,z_m,yaw_rad,lean_rad,steer_rad,lateral_accel_mps2,station_m,offset_m,left_limit_m," +
        "safe_station_m,surface,phase,armed,event,physics_ns"
