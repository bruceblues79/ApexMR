package com.apexmr.centripetal.practice

import android.util.Log
import android.os.SystemClock
import com.apexmr.centripetal.ride.isDriving
import com.pico.spatial.core.ecs.EntityQueryCondition
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System

internal enum class PoseCheck(val pose: MotoPose) {
    ZERO(MotoPose()),
    ROLL(MotoPose(roll = -0.26f)),
    STEER(MotoPose(steer = -0.23f)),
    LEFT_LEVER(MotoPose(leftLever = 0.25f)),
    RIGHT_LEVER(MotoPose(rightLever = 0.25f)),
    RETURN_ZERO(MotoPose()),
}

internal enum class BenchMode { RIG_REPLAY, INPUT_REPLAY, LIVE }

internal data class BenchStatus(
    val width: Float = BASE_GRIP_WIDTH,
    val mode: BenchMode = BenchMode.RIG_REPLAY,
    val left: HandState = HandState.FREE,
    val right: HandState = HandState.FREE,
    val indexLeft: Int? = null,
    val indexRight: Int? = null,
    val throttle: Int = 0,
    val brake: Int = 0,
    val awaitingZero: Boolean = true,
)

internal data class PresentFrame(
    val pose: MotoPose,
    val output: BenchOutput? = null,
    val input: HandFrame? = null,
    val label: String? = null,
    val checkpoint: PoseCheck? = null,
    val elapsedNs: Long = 0,
    val generation: Long = -1L,
)

internal class BenchDisplay {
    var pose = MotoPose()
        private set
    private var left = false
    private var right = HandState.FREE
    var restorePending = false
        private set

    fun invalidate() { restorePending = true }

    fun apply(next: MotoPose, holdLeft: Boolean, rightState: HandState,
              setPose: (MotoPose) -> Unit, setLeft: (Boolean) -> Unit, setRight: (HandState) -> Unit) {
        if (restorePending || pose != next) setPose(next)
        if (restorePending || left != holdLeft) setLeft(holdLeft)
        if (restorePending || right != rightState) setRight(rightState)
        pose = next
        left = holdLeft
        right = rightState
        restorePending = false
    }
}

internal class BenchSession {
    var grip: GripControl? = null
    var time = 0f
    var traceIndex = 0
    var lastCheckpoint = -1
    var lastFrameKey: Pair<Long?, Boolean>? = null
    var lastLiveUpdateNs: Long? = null
    var generation = -1L
    val costSamples = ArrayList<Long>(240)
    var published: PresentFrame? = null
    val display = BenchDisplay()
    val applied get() = display.pose
    var rendered: PresentFrame? = null
    var pendingReadback: PresentFrame? = null

    fun reclaimDisplay() {
        display.invalidate()
        generation = -1L
        lastFrameKey = null
        lastLiveUpdateNs = null
        published = null
        rendered = null
        pendingReadback = null
    }
}

internal fun liveOutputIsCurrent(output: BenchOutput, generation: Long, lifetime: BenchLifetime, now: Long) =
    lifetime.foreground && generation == lifetime.generation && now - output.timeNs in 0..GRIP_SAMPLE_MAX_AGE_NS

class MotoControlSystem : System() {
    override fun update(context: SceneUpdateContext) {
        val rig = context.rig() ?: return
        if (rig.nodes.getValue(Node.BIKE).scene != context.scene || rig.isDriving()) return
        val state = rig.session
        if (state.display.restorePending) return
        val lifetime = rig.lifetime.value
        rig.requestMode.getAndSet(null)?.let { mode ->
            rig.recording.stop()
            select(rig, mode)
        }
        if (rig.requestRecordingToggle.getAndSet(false)) {
            if (rig.mode == BenchMode.LIVE && lifetime.foreground) {
                if (rig.recording.state.value == RecordingState.RECORDING) rig.recording.stop()
                else rig.recording.start(rig.geometry.gripWidth, state.applied)
            }
        }
        rig.recording.finishIfExpired()
        val now = SystemClock.elapsedRealtimeNanos()
        val missedUpdates = state.lastLiveUpdateNs?.let { now - it > GRIP_SAMPLE_MAX_AGE_NS } == true
        if (rig.mode == BenchMode.LIVE && (state.generation != lifetime.generation || missedUpdates)) {
            state.generation = lifetime.generation
            state.lastFrameKey = null
            state.published = null
            // Invalidate held inputs without relearning the wrist zero from a twisted regrip.
            state.grip?.advance(null, now)
        }
        if (rig.mode == BenchMode.LIVE) state.lastLiveUpdateNs = now
        nextFrame(rig, context.deltaTime, lifetime)?.let { state.published = it }
    }

    private fun select(rig: MotoRig, selected: BenchMode) = with(rig.session) {
        rig.mode = selected
        grip = if (selected == BenchMode.LIVE) GripControl(rig.geometry, applied.copy(leftLever = 0f, rightLever = 0f)) else null
        time = 0f
        traceIndex = 0
        lastCheckpoint = -1
        lastFrameKey = null
        lastLiveUpdateNs = null
        published = null
        costSamples.clear()
        Log.i(BENCH_LOG, "mode=${rig.mode} width=${rig.geometry.gripWidth} root=${rig.nodes.getValue(Node.BIKE).id}")
    }

    private fun nextFrame(rig: MotoRig, delta: Float, lifetime: BenchLifetime): PresentFrame? = with(rig.session) {
        time += delta.coerceIn(0f, 0.05f)
        when (rig.mode) {
            BenchMode.RIG_REPLAY -> {
                val step = time / 1.35f
                val index = step.toInt().coerceAtMost(PoseCheck.entries.lastIndex)
                if (index == PoseCheck.entries.lastIndex && lastCheckpoint == index) return null
                val check = PoseCheck.entries[index]
                val previous = PoseCheck.entries[(index - 1).coerceAtLeast(0)].pose
                val progress = ((step - index) * 2.5f).coerceIn(0f, 1f)
                val checkpoint = check.takeIf { step - index >= 0.65f && lastCheckpoint != index }
                if (checkpoint != null) lastCheckpoint = index
                return PresentFrame(lerp(previous, check.pose, progress), checkpoint = checkpoint)
            }
            BenchMode.INPUT_REPLAY -> {
                if (time < 0.035f || traceIndex >= BenchTrace.steps.size) return null
                time = 0f
                val step = BenchTrace.steps[traceIndex++]
                if (step.reset) grip = GripControl(rig.geometry)
                val result = solve(rig, step.frame, step.now, step.label)
                if (traceIndex == BenchTrace.steps.size) reportCost(rig)
                return result
            }
            BenchMode.LIVE -> {
                if (!lifetime.foreground) return null
                val input = rig.handInput?.takeIf { it.generation == lifetime.generation }?.frame
                val now = SystemClock.elapsedRealtimeNanos()
                val fresh = input != null && now - input.receivedNs in 0..GRIP_SAMPLE_MAX_AGE_NS
                val key = input?.sourceTime to fresh
                if (key == lastFrameKey) return null
                lastFrameKey = key
                val result = solve(rig, input, now, "live").copy(generation = lifetime.generation)
                if (costSamples.size >= 240) reportCost(rig)
                return result
            }
        }
    }

    private fun solve(rig: MotoRig, frame: HandFrame?, now: Long, label: String): PresentFrame = with(rig.session) {
        val begin = SystemClock.elapsedRealtimeNanos()
        val result = checkNotNull(grip).advance(frame, now)
        val cost = SystemClock.elapsedRealtimeNanos() - begin
        if (label != "live" || (result.left.state == HandState.GRIP || result.right.state == HandState.GRIP)) {
            costSamples += cost
        }
        return PresentFrame(result.pose, result, frame, label, elapsedNs = cost)
    }

    private fun reportCost(rig: MotoRig) {
        val costSamples = rig.session.costSamples
        if (costSamples.isEmpty()) return
        costSamples.sort()
        val p95 = costSamples[((costSamples.size * 95 + 99) / 100) - 1]
        Log.i(BENCH_LOG, "timing mode=${rig.mode} width=${rig.geometry.gripWidth} samples=${costSamples.size} p95Ns=$p95")
        costSamples.clear()
    }

    private fun lerp(a: MotoPose, b: MotoPose, t: Float) = MotoPose(
        a.roll + (b.roll - a.roll) * t,
        a.steer + (b.steer - a.steer) * t,
        a.leftLever + (b.leftLever - a.leftLever) * t,
        a.rightLever + (b.rightLever - a.rightLever) * t,
    )
}

private fun SceneUpdateContext.rig() = scene.queryEntity(EntityQueryCondition.hasComponent(MotoRig::class.java))
    .singleOrNull()?.components?.get(MotoRig::class.java)

class MotoPoseSystem : System() {
    override fun update(context: SceneUpdateContext) {
        val rig = context.rig() ?: return
        val state = rig.session
        if (rig.nodes.getValue(Node.BIKE).scene != context.scene) {
            rig.alignSeatInStage()
            return
        }
        if (rig.isDriving()) return
        if (state.display.restorePending) {
            neutralize(rig)
            return
        }
        observeCommitted(rig)
        val frame = state.published
        val out = frame?.output
        if (rig.mode == BenchMode.LIVE && (out == null ||
                !liveOutputIsCurrent(out, frame.generation, rig.lifetime.value, SystemClock.elapsedRealtimeNanos()))) {
            neutralize(rig)
            return
        }
        if (frame != null && frame !== state.rendered) {
            state.rendered = frame
            write(rig, frame)
        }
    }

    private fun neutralize(rig: MotoRig) = with(rig.session) {
        setDisplay(rig, applied.copy(leftLever = 0f, rightLever = 0f), false, HandState.FREE)
        rig.status.value = BenchStatus(width = rig.geometry.gripWidth, mode = rig.mode)
    }

    private fun observeCommitted(rig: MotoRig) = with(rig.session) {
        val frame = pendingReadback ?: return
        pendingReadback = null
        if (frame.label != "live" || rig.recording.state.value == RecordingState.RECORDING) {
            logFrame(rig, frame, checkNotNull(frame.output))
        }
    }

    private fun setDisplay(rig: MotoRig, pose: MotoPose, holdLeft: Boolean, rightState: HandState) {
        rig.session.display.apply(pose, holdLeft, rightState, rig::applyPose, { rig.markGrip(HandSide.LEFT, it) }) { state ->
            rig.markGrip(HandSide.RIGHT, state == HandState.GRIP)
            rig.markRightBrake(state == HandState.LEVER)
        }
    }

    private fun write(rig: MotoRig, frame: PresentFrame) = with(rig.session) {
        val out = frame.output
        setDisplay(rig, frame.pose, out?.left?.state == HandState.GRIP, out?.right?.state ?: HandState.FREE)
        val status = BenchStatus(width = rig.geometry.gripWidth, mode = rig.mode)
        if (out != null) {
            val fresh = frame.input?.takeIf { out.timeNs - it.receivedNs in 0..GRIP_SAMPLE_MAX_AGE_NS }
            rig.status.value = status.copy(left = out.left.state, right = out.right.state,
                indexLeft = fresh?.left?.indexCurl?.percent(), indexRight = fresh?.right?.indexCurl?.percent(),
                throttle = out.throttle.percent(), brake = out.brake.percent(), awaitingZero = out.awaitingZero)
            pendingReadback = frame
        } else rig.status.value = status
        frame.checkpoint?.let { checkpoint ->
            val root = rig.nodes.getValue(Node.BIKE)
            runCatching { rig.verify(checkpoint.pose) }
                .onSuccess { Log.i(MOTO_LOG, "replay PASS root=${root.id} phase=${checkpoint.name} pose=${checkpoint.pose} nodes=$it") }
                .onFailure { Log.e(MOTO_LOG, "replay FAIL root=${root.id} phase=${checkpoint.name}", it) }
        }
    }

    private fun Float.percent() = (this * 100 + 0.5f).toInt()

    private fun logFrame(rig: MotoRig, frame: PresentFrame, out: BenchOutput) {
        val root = rig.nodes.getValue(Node.BIKE)
        fun actual(node: Node) = rig.nodes.getValue(node)
            .convertPositionTo(Meters().vector(), root).meters()
        val actualLeft = actual(Node.LEFT_GRIP)
        val actualRight = actual(Node.RIGHT_GRIP)
        val actualLeverLeft = actual(Node.LEFT_CONTACT)
        val actualLeverRight = actual(Node.RIGHT_CONTACT)
        val error = maxOf((actualLeft - rig.geometry.position(Node.LEFT_GRIP, frame.pose)).length(),
            (actualRight - rig.geometry.position(Node.RIGHT_GRIP, frame.pose)).length(),
            (actualLeverLeft - rig.geometry.position(Node.LEFT_CONTACT, frame.pose)).length(),
            (actualLeverRight - rig.geometry.position(Node.RIGHT_CONTACT, frame.pose)).length())
        val line = "frame width=${rig.geometry.gripWidth} case=${frame.label} t=${out.timeNs} source=${out.sourceTime}" +
            " received=${frame.input?.receivedNs} readbackNs=${SystemClock.elapsedRealtimeNanos()}" +
            " left=${out.left} right=${out.right} response=${out.response}" +
            " target=${frame.pose} applied=${rig.session.applied} gripL=$actualLeft gripR=$actualRight writeErrorM=$error" +
            " leverL=$actualLeverLeft leverR=$actualLeverRight" +
            " residualL=${out.leftDisplayError} residualR=${out.rightDisplayError}" +
            " inputL=${frame.input?.left.recordedHand()} inputR=${frame.input?.right.recordedHand()}" +
            " throttle=${out.throttle} brake=${out.brake} pulse=${out.leftTrigger} resetZero=${out.awaitingZero}" +
            " twist=${out.twist} solveNs=${frame.elapsedNs}"
        if (frame.label == "live") rig.recording.append(line) else Log.i(BENCH_LOG, line)
    }
}

private fun HandInput?.recordedHand(): String = if (this == null) "null" else
    "HandInput(palm=$palm, palmNormal=$palmNormal, curl=$curl, indexCurl=$indexCurl, finger=$finger, " +
        "reachingLever=$reachingLever, indexDistal=$indexDistal, indexBends=$indexBends, leastFingerCurl=$leastFingerCurl)"
