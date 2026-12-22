package com.apexmr.centripetal.ride

import android.util.Log
import com.apexmr.centripetal.practice.BASE_GRIP_WIDTH
import com.apexmr.centripetal.practice.HandInput
import com.apexmr.centripetal.practice.HandFrame
import com.apexmr.centripetal.practice.MotoGeometry
import com.apexmr.centripetal.practice.MotoPose
import com.apexmr.centripetal.practice.ThrottleTravel
import java.io.File

internal class RideObserver(
    val mode: ObservationMode,
    geometry: MotoGeometry,
    private val filesDir: File,
    private val replay: RideReplay?,
    fullLoop: Boolean = false,
) {
    private val fixture: ObservationFixture? = when (mode) {
        ObservationMode.LIVE -> null
        ObservationMode.CAPTURE -> CaptureFixture(File(filesDir, "grip-recording.txt"))
        ObservationMode.FAULTS -> FaultFixture()
    }
    private val liveFreePractice = fullLoop && replay == null
    private val rightBrakeDropM = geometry.rightBrakeDropM
    private val live64cm = liveFreePractice && mode == ObservationMode.LIVE && geometry.gripWidth == BASE_GRIP_WIDTH
    private val control = ObservedGrip(geometry, requireOpenOnEntry = replay == null,
        captureBrake = liveFreePractice, preferLeftDirection = liveFreePractice, requireGripBeforeBrake = liveFreePractice,
        recenterThrottleOnRelease = liveFreePractice, relativeDirection = liveFreePractice,
        fistReleaseBrake = liveFreePractice,
        retainGripInWorkspace = live64cm, allowBrakeEntryExtension = live64cm,
        throttleTravel = if (liveFreePractice) ThrottleTravel.FREE_PRACTICE else ThrottleTravel.STANDARD)
    private val rows = ArrayList<String>()
    private val prefix = "observe-${mode.name.lowercase()}-${replay?.name?.lowercase() ?:
        if (fullLoop) "free-practice" else "low-speed"}-"
    private val header = "tick,elapsed_realtime_ns,gate_now_ns,mode,probe,generation,epoch,opened_ns," +
        "sample_generation,sample_epoch,source_ns,received_ns,published_ns,age_ns,left_state,right_state," +
        "left_reason,right_reason,published_throttle,published_brake,awaiting_zero,twist_rad," +
        "direction_reason,throttle_reason,brake_reason,direction,throttle,brake,steer_rad,lean_rad," +
        (if (replay == null) "used_reason,used_direction,used_throttle,used_brake,event,$STEERING_HEADER"
         else "script_reason,script_direction,script_throttle,script_brake,event") +
        if (liveFreePractice) ",$CONTROL_TRACE_HEADER" else ""
    private val stream = if (fullLoop && replay == null) RideEvidence(filesDir, prefix, header) else null
    private var window = ObservationWindow(-1, 0, 0, false)
    private var published: ControlSample? = null
    private var headSample: RideHeadSample? = null
    private var handFrame: HandFrame? = null
    private var lastDisplayedPose: MotoPose? = null

    fun begin(generation: Long, state: RideState, now: Long) {
        if (window.generation == generation) return
        window = ObservationWindow(generation, state.epoch, if (fixture == null) now else state.tick * OBS_TICK_NS,
            state.phase == RidePhase.DRIVING)
        published = null
        headSample = null
        handFrame = null
        lastDisplayedPose = null
    }

    fun publish(frame: HandFrame?, now: Long, head: RideHeadSample?, displayedPose: MotoPose?, parked: Boolean) {
        val pose = displayedPose.takeIf { liveFreePractice }
        published = control.publish(frame, now, window, pose.takeIf { parked }, displayedBrakePose = pose)
        lastDisplayedPose = pose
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
        val row = if (replay == null) "$fields,${steeringTrace(now, result)}" else fields
        val tracedRow = if (liveFreePractice) "$row,${controlTrace(sample)}" else row
        if (stream != null) stream.append(tracedRow) else rows += tracedRow
        window = window.copy(driving = result.phase == RidePhase.DRIVING)
    }

    fun save() {
        if (stream != null) {
            stream.finish("observation $mode free practice")
            return
        }
        val file = File.createTempFile(prefix, ".csv", filesDir)
        file.bufferedWriter().use { writer ->
            writer.appendLine(header)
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

    private fun controlTrace(sample: ControlSample?): String {
        val out = sample?.output
        val b = out?.rightBrakeTrace
        val grip = out?.leftGripTrace
        val solved = grip?.solvedPoint
        val displayed = grip?.displayedPoint
        val left = handFrame?.left
        return listOf(out?.response, out?.leftDisplayError, out?.rightDisplayError, out?.right?.brakeContact,
            b?.indexCurl, b?.intermediateRad, b?.distalRad, b?.reaching, b?.canDock, b?.dockFrames,
            b?.releasedGapM, b?.contactFraction, b?.neutralCurl, b?.landmarkGapM, b?.rodGapM,
            b?.candidateDemand, b?.exit, out?.authority, out?.reacquisitionPose?.roll,
            out?.reacquisitionPose?.steer, b?.gripIndexPeak, b?.extensionReady, out?.throttleZeroEvent,
            out?.throttleZeroRad, b?.approachRodGapM, b?.touchAgeNs, b?.capturedByPull,
            left?.wrist?.x, left?.wrist?.y, left?.wrist?.z, left?.middleKnuckle?.x, left?.middleKnuckle?.y,
            left?.middleKnuckle?.z, b?.supportCurl, b?.splitReach,
            solved?.x, solved?.y, solved?.z, displayed?.x, displayed?.y, displayed?.z,
            grip?.singleFitGapM, left?.leastFingerCurl, handFrame?.right?.leastFingerCurl,
            out?.leftRenderedGripGap, out?.rightRenderedGripGap,
            out?.pose?.roll, out?.pose?.steer, lastDisplayedPose?.roll, lastDisplayedPose?.steer,
            b?.tipToReleasedRodM, b?.distalToReleasedRodM, rightBrakeDropM)
            .joinToString(",") { it?.toString() ?: "" }
    }

    private companion object {
        const val CONTROL_TRACE_HEADER = "grip_response,left_display_gap_m,right_display_gap_m,brake_contact," +
            "brake_index_curl,brake_index_intermediate_rad,brake_index_distal_rad,brake_reaching," +
            "brake_can_dock,brake_dock_frames,brake_released_gap_m,brake_contact_fraction,brake_neutral_curl," +
            "brake_landmark_gap_m,brake_rod_gap_m,brake_candidate_demand,brake_exit,grip_authority," +
            "reacquire_roll_rad,reacquire_steer_rad,brake_grip_index_peak,brake_extension_ready," +
            "throttle_zero_event,throttle_zero_rad,brake_approach_rod_gap_m,brake_touch_age_ns,brake_captured_by_pull," +
            "left_wrist_x_m,left_wrist_y_m,left_wrist_z_m,left_middle_knuckle_x_m,left_middle_knuckle_y_m,left_middle_knuckle_z_m," +
            "brake_support_curl,brake_split_reach,left_solved_grip_x_m,left_solved_grip_y_m,left_solved_grip_z_m," +
            "left_rendered_grip_x_m,left_rendered_grip_y_m,left_rendered_grip_z_m,left_single_fit_gap_m," +
            "left_least_finger_curl,right_least_finger_curl,left_rendered_grip_gap_m,right_rendered_grip_gap_m," +
            "command_roll_rad,command_steer_rad,displayed_roll_rad,displayed_steer_rad," +
            "brake_tip_to_released_rod_m,brake_distal_to_released_rod_m,brake_lever_drop_m"
        const val HEAD_TRACE_MAX_AGE_NS = 80_000_000L
        const val STEERING_HEADER = "head_state,head_received_ns,head_age_ns,head_yaw_rad,head_x_m,head_y_m," +
            "head_z_m,head_qx,head_qy,head_qz,head_qw,left_palm_x_m,left_palm_y_m,left_palm_z_m," +
            "left_normal_x,left_normal_y,left_normal_z,right_palm_x_m,right_palm_y_m,right_palm_z_m," +
            "right_normal_x,right_normal_y,right_normal_z,vehicle_yaw_rad,vehicle_steer_rad,vehicle_lean_rad," +
            "vehicle_speed_mps,vehicle_offset_m"
    }
}
