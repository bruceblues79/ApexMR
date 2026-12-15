package com.apexmr.centripetal.ride

import android.content.res.AssetManager
import android.os.SystemClock
import android.util.Log
import com.apexmr.centripetal.practice.BASE_GRIP_WIDTH
import com.apexmr.centripetal.practice.MotoPose
import com.apexmr.centripetal.practice.MotoRig
import com.apexmr.centripetal.practice.Node
import com.apexmr.centripetal.practice.applyPose
import com.apexmr.centripetal.practice.markGrip
import com.apexmr.centripetal.practice.markRightBrake
import com.apexmr.centripetal.practice.HandSide
import com.apexmr.centripetal.practice.transform
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Component
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.EntityQueryCondition
import com.pico.spatial.core.ecs.ModelFormat
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow

private const val RIDE_LOG = "RideP2C"
private const val ASSET_PATH = "ride/rejoin-p2c"

internal data class RideStatus(
    val replay: RideReplay?,
    val phase: RidePhase = RidePhase.DRIVING,
    val speedKmh: Int = 0,
    val surface: Surface = Surface.ROAD,
    val ended: Boolean = false,
    val resetting: Boolean = false,
    val liveInput: RideInput? = null,
    val handFeedback: Pair<RideHandFeedback, RideHandFeedback>? = null,
)

internal class RideRepository(private val assets: AssetManager, private val filesDir: File) {
    private val track by lazy { assets.open("$ASSET_PATH.tsv").reader().use(RideTrack::read) }

    fun mount(content: SpatialViewContent, rig: MotoRig, replay: RideReplay?,
              status: MutableStateFlow<RideStatus?>, observation: ObservationMode?): MountedRide {
        val physics = RidePhysics(track)
        val observer = observation?.let {
            require(it != ObservationMode.CAPTURE || rig.geometry.gripWidth == BASE_GRIP_WIDTH)
            require(it != ObservationMode.FAULTS || replay == RideReplay.FALL)
            RideObserver(it, rig.geometry, filesDir, replay)
        }
        val world = assets.openFd("$ASSET_PATH.glb").use { Entity.load(it, ModelFormat.GLTF) }
        try {
            world.setName("rejoin_p2c_world")
            val session = RideSession(rig, world, track, physics, replay, status, filesDir, observer)
            session.renderWorld()
            content.addEntity(world)
            rig.placement.components.set(session)
            status.value = RideStatus(replay)
            return MountedRide(content, session)
        } catch (failure: Exception) {
            runCatching { content.removeEntity(world) }.onFailure(failure::addSuppressed)
            runCatching { world.destroy() }.onFailure(failure::addSuppressed)
            throw failure
        }
    }
}

internal class MountedRide(private val content: SpatialViewContent, private val session: RideSession) {
    fun requestReset() { session.resetRequest.set(true) }

    fun pauseHeadTrace() { session.headTrace?.stop() }

    fun close() {
        session.active = false
        pauseHeadTrace()
        if (session.replay == null) session.saveEvidence()
        if (session.rig.placement.valid) session.rig.placement.components.remove(RideSession::class.java)
        try {
            content.removeEntity(session.world)
        } finally {
            session.world.destroy()
            session.status.value = null
        }
    }
}

internal data class ReplayTick(val command: RideCommand?, val reset: Boolean, val realNs: Long)

internal class RideSession(
    val rig: MotoRig,
    val world: Entity,
    val track: RideTrack,
    val physics: RidePhysics,
    val replay: RideReplay?,
    val status: MutableStateFlow<RideStatus?>,
    val filesDir: File,
    val observer: RideObserver?,
) : Component() {
    @Volatile var active = true
    var pending = emptyList<ReplayTick>()
    var producedTick = 0L
    var accumulator = 0.0
    var generation = -1L
    var state = physics.start()
    var handFeedback: Pair<RideHandFeedback, RideHandFeedback>? = null
    var displayedTick = -1L
    val duration = replay?.duration ?: LOW_SPEED_DURATION
    val headTrace = if (replay == null) RideHeadTrace() else null
    val label = replay?.name ?: "LOW_SPEED"
    val resetRequest = AtomicBoolean(false)
    val trace = ArrayList<Pair<Long, String>>()
    var reported = false
    var started = false
    override fun clone(): Component = error("A mounted ride cannot be cloned")
}

internal fun MotoRig.isDriving() = placement.components[RideSession::class.java] != null
internal fun MotoRig.observesLiveHands() =
    placement.components[RideSession::class.java]?.let {
        it.active && it.observer?.mode == ObservationMode.LIVE
    } == true

private fun SceneUpdateContext.ride(): RideSession? =
    scene.queryEntity(EntityQueryCondition.hasComponent(RideSession::class.java)).singleOrNull()
        ?.components?.get(RideSession::class.java)?.takeIf {
            it.active && it.world.scene == scene && it.rig.nodes.getValue(Node.BIKE).scene == scene
        }

class RideInputSystem : System() {
    override fun update(context: SceneUpdateContext) {
        val session = context.ride() ?: return
        val lifetime = session.rig.lifetime.value
        if (!lifetime.foreground || session.generation != lifetime.generation) {
            session.generation = lifetime.generation
            session.pending = emptyList()
            session.resetRequest.set(false)
            session.producedTick = session.state.tick
            session.accumulator = 0.0
            session.observer?.begin(lifetime.generation, session.state, SystemClock.elapsedRealtimeNanos())
            return
        }
        if (session.producedTick >= session.duration || session.pending.isNotEmpty()) return
        session.accumulator += context.deltaTime.toDouble().coerceIn(0.0, .05)
        val count = (session.accumulator / RIDE_DT).toInt()
            .coerceAtMost((session.duration - session.producedTick).toInt())
        if (count == 0) return
        session.accumulator -= count * RIDE_DT
        session.pending = List(count) {
            val tick = ++session.producedTick
            ReplayTick(session.replay?.input(tick), session.replay?.reset(tick) == true, SystemClock.elapsedRealtimeNanos())
        }
    }
}

class RideObservationControlSystem : System() {
    override fun update(context: SceneUpdateContext) {
        val session = context.ride() ?: return
        val observer = session.observer?.takeIf { it.mode == ObservationMode.LIVE } ?: return
        val lifetime = session.rig.lifetime.value
        if (!lifetime.foreground || session.generation != lifetime.generation) return
        val head = if (session.state.tick < session.duration) session.headTrace?.sample() else null
        observer.publish(session.rig.handInput?.takeIf { it.generation == lifetime.generation }?.frame,
            SystemClock.elapsedRealtimeNanos(), head)
    }
}

class RidePhysicsSystem : System() {
    override fun update(context: SceneUpdateContext) {
        val session = context.ride() ?: return
        val lifetime = session.rig.lifetime.value
        if (!lifetime.foreground || session.generation != lifetime.generation) return
        if (session.pending.isEmpty()) return
        if (!session.started) {
            session.started = true
            Log.i(RIDE_LOG, "Start ${session.label} width=${session.rig.geometry.gripWidth} " +
                "world=${session.world.id} bike=${session.rig.nodes.getValue(Node.BIKE).id} " +
                "bounds=${session.world.getVisualBounds(session.world, true, true)}")
        }
        val pending = session.pending
        session.pending = emptyList()
        for (sample in pending) {
            val before = SystemClock.elapsedRealtimeNanos()
            val previous = session.state
            val live = session.replay == null
            val input = if (live) checkNotNull(session.observer).liveInput(before) else null
            session.handFeedback = input?.let { it.leftFeedback to it.rightFeedback }
            val command = input?.lowSpeedCommand(previous) ?: sample.command
            val reset = if (live) session.resetRequest.getAndSet(false) else sample.reset
            session.state = if (live) session.physics.stepLowSpeed(previous, command, reset)
                else session.physics.step(previous, command, reset)
            val ns = SystemClock.elapsedRealtimeNanos() - before
            val state = session.state
            session.observer?.observe(previous, state, before)
            session.trace.add(ns to "${sample.realNs},${state.traceRow(command, ns)}")
            if (live && state.tick == 100L) {
                Log.i(RIDE_LOG, "LOW_SPEED checkpoint tick=100 speed=${state.speed} input=${state.input}")
            }
            if (state.event != RideEvent.NONE) {
                Log.i(RIDE_LOG, "${session.label} ${state.event} tick=${state.tick} " +
                    "s=${state.location.s} d=${state.location.lateral} v=${state.speed}")
            }
        }
        if (session.state.tick == session.duration) {
            session.headTrace?.stop()
            session.saveEvidence()
        }
    }
}

@Synchronized
private fun RideSession.saveEvidence() {
            if (reported || trace.isEmpty()) return
            reported = true
            val rows = trace.toList()
            val rideLabel = label
            val width = rig.geometry.gripWidth
            val phase = state.phase
            val directory = filesDir
            val observer = observer
            thread(name = "ride-evidence") {
                runCatching {
                    val file = File.createTempFile("ride-${rideLabel.lowercase().replace('_', '-')}-", ".csv", directory)
                    file.bufferedWriter().use { writer ->
                        writer.appendLine("elapsed_realtime_ns,$RIDE_HEADER")
                        rows.forEach { (_, row) -> writer.appendLine(row) }
                    }
                    val costs = rows.map { it.first }.sorted()
                    Log.i(RIDE_LOG, "Saved $rideLabel width=$width phase=$phase samples=${rows.size} " +
                        "physicsStepP95Ns=${costs[((costs.size - 1)*.95).toInt()]} path=${file.name}")
                }.onFailure { Log.e(RIDE_LOG, "Could not save $rideLabel evidence", it) }
                runCatching { observer?.save() }
                    .onFailure { Log.e(RIDE_LOG, "Could not save observation evidence", it) }
            }
}

class RidePresentationSystem : System() {
    override fun update(context: SceneUpdateContext) {
        val session = context.ride() ?: return
        val state = session.state
        if (session.displayedTick == state.tick) return
        val rig = session.rig
        if (session.displayedTick == -1L) {
            rig.markGrip(HandSide.LEFT, false)
            rig.markGrip(HandSide.RIGHT, false)
            rig.markRightBrake(false)
        }
        session.displayedTick = state.tick
        session.renderWorld()
        rig.applyPose(MotoPose(
            roll = (-state.lean).toFloat().coerceIn(-rig.geometry.rollLimit, rig.geometry.rollLimit),
            steer = (-state.steer).toFloat().coerceIn(-rig.geometry.steerLimit, rig.geometry.steerLimit),
            rightLever = state.input.brake.toFloat() * rig.geometry.leverTravel,
        ))
        session.status.value = RideStatus(session.replay, state.phase, (state.speed * 3.6).roundToInt(),
            state.surface, state.tick >= session.duration, state.resetTransition(),
            state.input.takeIf { session.replay == null }, session.handFeedback)
    }
}

// The vehicle stays at the seated anchor while the track moves through the inverse vehicle pose.
internal fun RideSession.renderWorld() {
    val s = state
    val view = s.worldInRiderFrame()
    world.transform().apply {
        position = Vector3(view.x.toFloat(), -track.at(s.location.s).y.toFloat(), view.z.toFloat())
        quaternion = Quat(Vector3(0f, 1f, 0f), view.yaw.toFloat())
    }
    val visible = !s.resetTransition()
    if (world.enabled != visible) world.enabled = visible
}

private fun RideState.resetTransition() = resetTick >= 0 && tick - resetTick < 30
