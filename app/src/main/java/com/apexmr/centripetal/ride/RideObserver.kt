package com.apexmr.centripetal.ride

import android.util.Log
import com.apexmr.centripetal.practice.HandInput
import com.apexmr.centripetal.practice.HandFrame
import com.apexmr.centripetal.practice.MotoGeometry
import java.io.File

internal class RideObserver(
    val mode: ObservationMode,
    geometry: MotoGeometry,
    private val filesDir: File,
    private val replay: RideReplay?,
) {
    private val fixture: ObservationFixture? = when (mode) {
        ObservationMode.LIVE -> null
        ObservationMode.CAPTURE -> CaptureFixture(File(filesDir, "grip-recording.txt"))
        ObservationMode.FAULTS -> FaultFixture()
    }
    private val control = ObservedGrip(geometry, requireOpenOnEntry = replay == null)
    private val rows = ArrayList<String>()
    private var window = ObservationWindow(-1, 0, 0, false)
    private var published: ControlSample? = null
    private var headSample: RideHeadSample? = null
    private var handFrame: HandFrame? = null

    fun begin(generation: Long, state: RideState, now: Long) {
        if (window.generation == generation) return
        window = ObservationWindow(generation, state.epoch, if (fixture == null) now else state.tick * OBS_TICK_NS,
            state.phase == RidePhase.DRIVING)
        published = null
        headSample = null
        handFrame = null
    }

    fun publish(frame: HandFrame?, now: Long, head: RideHeadSample?) {
        published = control.publish(frame, now, window)
        headSample = head
        handFrame = frame
    }

    fun liveInput(now: Long) = qualifyObservedInput(published, now, window)

    fun observe(previous: RideState, result: RideState, realNs: Long) {
        val now = if (fixture == null) realNs else result.tick * OBS_TICK_NS
        val reset = previous.epoch != result.epoch
        if (reset) window = window.copy(epoch = result.epoch, openedNs = now)
        val gate = window.copy(driving = !reset && previous.phase == RidePhase.DRIVING)
        val probe = fixture?.sample(result.tick, now, gate, control) ?: ObservationProbe("TRACKING", published)
        val sample = probe.sample
        val input = qualifyObservedInput(sample, now, gate)
        val fields = listOf(
            result.tick, realNs, now, mode, probe.label, gate.generation, gate.epoch, gate.openedNs,
            sample?.generation, sample?.epoch, sample?.sourceNs, sample?.receivedNs, sample?.publishedNs,
            sample?.receivedNs?.let { now - it }, sample?.output?.left?.state, sample?.output?.right?.state,
            sample?.output?.left?.reason, sample?.output?.right?.reason, sample?.output?.throttle,
            sample?.output?.brake, sample?.output?.awaitingZero, sample?.output?.twist,
            input.directionReason, input.throttleReason, input.brakeReason, input.direction, input.throttle,
            input.brake, input.steer, input.lean, result.input.reason, result.input.direction,
            result.input.throttle, result.input.brake, result.event,
        ).joinToString(",") { it?.toString() ?: "" }
        rows += if (replay == null) "$fields,${steeringTrace(now, result)}" else fields
        window = window.copy(driving = result.phase == RidePhase.DRIVING)
    }

    fun save() {
        val file = File.createTempFile("observe-${mode.name.lowercase()}-${replay?.name?.lowercase() ?: "low-speed"}-", ".csv", filesDir)
        file.bufferedWriter().use { writer ->
            writer.appendLine("tick,elapsed_realtime_ns,gate_now_ns,mode,probe,generation,epoch,opened_ns," +
                "sample_generation,sample_epoch,source_ns,received_ns,published_ns,age_ns,left_state,right_state," +
                "left_reason,right_reason,published_throttle,published_brake,awaiting_zero,twist_rad," +
                "direction_reason,throttle_reason,brake_reason,direction,throttle,brake,steer_rad,lean_rad," +
                (if (replay == null) "used_reason,used_direction,used_throttle,used_brake,event"
                 else "script_reason,script_direction,script_throttle,script_brake,event") +
                if (replay == null) ",$STEERING_HEADER" else "")
            rows.forEach { writer.appendLine(it) }
        }
        Log.i("RideP2C", "Saved observation $mode $replay samples=${rows.size} path=${file.name}")
    }

    private fun steeringTrace(now: Long, result: RideState): String {
        val head = headSample
        val age = head?.let { now - it.receivedNs }
        val yaw = head?.yaw
        val state = when {
            head == null -> "MISSING"
            age != null && age < 0 -> "FUTURE"
            age != null && age > HEAD_TRACE_MAX_AGE_NS -> "STALE"
            yaw == null || !head.x.isFinite() || !head.y.isFinite() || !head.z.isFinite() -> "INVALID"
            else -> "OK"
        }
        return (listOf(state, head?.receivedNs, age, yaw, head?.x, head?.y, head?.z,
            head?.qx, head?.qy, head?.qz, head?.qw) +
            handFields(handFrame?.left) + handFields(handFrame?.right) +
            listOf(result.yaw, result.steer, result.lean, result.speed, result.location.lateral))
            .joinToString(",") { it?.toString() ?: "" }
    }

    private fun handFields(hand: HandInput?) = listOf(hand?.palm?.x, hand?.palm?.y, hand?.palm?.z,
        hand?.palmNormal?.x, hand?.palmNormal?.y, hand?.palmNormal?.z)

    private companion object {
        const val HEAD_TRACE_MAX_AGE_NS = 80_000_000L
        const val STEERING_HEADER = "head_state,head_received_ns,head_age_ns,head_yaw_rad,head_x_m,head_y_m," +
            "head_z_m,head_qx,head_qy,head_qz,head_qw,left_palm_x_m,left_palm_y_m,left_palm_z_m," +
            "left_normal_x,left_normal_y,left_normal_z,right_palm_x_m,right_palm_y_m,right_palm_z_m," +
            "right_normal_x,right_normal_y,right_normal_z,vehicle_yaw_rad,vehicle_steer_rad,vehicle_lean_rad," +
            "vehicle_speed_mps,vehicle_offset_m"
    }
}
