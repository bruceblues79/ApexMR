package com.apexmr.centripetal.practice

import android.util.Log
import java.io.File
import androidx.lifecycle.ViewModel
import com.apexmr.centripetal.ride.MountedRide
import com.apexmr.centripetal.ride.ObservationMode
import com.apexmr.centripetal.ride.RideReplay
import com.apexmr.centripetal.ride.RideRepository
import com.apexmr.centripetal.ride.RideStatus
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Component
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal const val MOTO_LOG = "MotoWhitebox"
internal fun Meters.vector() = Vector3(x, y, z)
internal fun Vector3.meters() = Meters(x, y, z)
internal fun Entity.transform() = checkNotNull(components[TransformComponent::class.java])
private val xAxis = Meters(x = 1f)
private val unitScale = Meters(1f, 1f, 1f)
private fun Entity.subtree(): Sequence<Entity> = sequence {
    yield(this@subtree)
    for (child in getChildren()) yieldAll(child.subtree())
}

private fun destroyWhitebox(content: SpatialViewContent, placement: Entity, reason: String) {
    val entities = placement.subtree().map { it.id to it }.toList()
    val detached = runCatching { content.removeEntity(placement) }
    val destroyed = runCatching { placement.destroy() }
    val remaining = entities.mapNotNull { (id, entity) -> if (entity.valid || entity.scene != null) id else null }
    val diagnostic = "$reason entities=${entities.size} remaining=$remaining"
    val failure = detached.exceptionOrNull() ?: destroyed.exceptionOrNull()
    if (failure == null && destroyed.getOrDefault(false) && remaining.isEmpty()) {
        Log.i(MOTO_LOG, "cleanup PASS $diagnostic")
    } else {
        throw IllegalStateException("cleanup FAIL $diagnostic, destroyed=$destroyed", failure)
    }
}

private fun pitch(rad: Float) = Quat(xAxis.vector(), rad)
private fun MotoGeometry.localOffset(node: Node) = offset(node).rotated(xAxis, -framePitch(node.parent))
private fun MotoGeometry.rotation(node: Node, pose: MotoPose): Quat {
    val neutral = pitch(framePitch(node) - framePitch(node.parent))
    return localAxis(node)?.let { neutral * Quat(it.vector(), angle(node, pose)) } ?: neutral
}

internal class MotoViewModel(private val repository: MotoRepository, private val rideRepository: RideRepository) : ViewModel() {
    private var mounted: MountedMoto? = null
    private var ride: MountedRide? = null
    private var controls: Entity? = null
    private var content: SpatialViewContent? = null
    private var foreground = false
    private val presentation = MutableStateFlow(BenchStatus())
    val status = presentation.asStateFlow()
    val recording = repository.recording.state.asStateFlow()
    private val ridePresentation = MutableStateFlow<RideStatus?>(null)
    val rideStatus = ridePresentation.asStateFlow()

    fun enter(content: SpatialViewContent, controls: Entity?): String? {
        this.content = content
        this.controls = controls
        return selectWidth(BASE_GRIP_WIDTH)
    }

    fun selectWidth(width: Float): String? {
        val host = content ?: return null
        stopRide()
        mounted?.close()
        mounted = null
        presentation.value = BenchStatus(width = width)
        return try {
            mounted = repository.mount(host, width, presentation)
            mounted?.rig?.setForeground(foreground)
            null
        } catch (failure: IllegalStateException) {
            Log.e(MOTO_LOG, "mount failed", failure)
            failure.message ?: "Whitebox mount failed"
        }
    }

    fun setMode(mode: BenchMode) { mounted?.rig?.requestMode?.set(mode) }
    fun toggleRecording() {
        mounted?.rig?.requestRecordingToggle?.set(true)
    }

    fun startLowSpeed() = startRide(null, ObservationMode.LIVE)
    fun startFreePractice(brakeHeight: BrakeHeight) =
        startRide(null, ObservationMode.LIVE, fullLoop = true, brakeHeight = brakeHeight)

    fun requestRideReset() { ride?.requestReset() }

    fun startRide(replay: RideReplay?, observation: ObservationMode? = null,
                  fullLoop: Boolean = replay?.fullLoop == true,
                  brakeHeight: BrakeHeight = BrakeHeight.DROP_12): String? {
        val host = content ?: return "Practice scene unavailable"
        val rig = mounted?.rig ?: return "Motorcycle unavailable"
        if (replay == null && rig.geometry.gripWidth != BASE_GRIP_WIDTH) return "Select the 64 cm rig first"
        stopRide()
        return try {
            rig.recording.stop()
            rig.requestRecordingToggle.set(false)
            ride = rideRepository.mount(host, rig, replay, ridePresentation, observation, fullLoop, brakeHeight)
            rig.requestMode.set(BenchMode.RIG_REPLAY)
            controls?.transform()?.position = Vector3(.87f, 1.48f, -1.50f)
            null
        } catch (failure: Exception) {
            Log.e(MOTO_LOG, "Ride mount failed: $replay", failure)
            failure.message ?: "Could not load the ride replay"
        }
    }

    fun stopRide() {
        val previous = ride ?: return
        ride = null
        runCatching { previous.close() }.onFailure { Log.e(MOTO_LOG, "Ride cleanup failed", it) }
        controls?.takeIf { it.valid }?.transform()?.position = Vector3(0f, 1.54f, -1.50f)
    }

    fun foreground(active: Boolean) {
        foreground = active
        if (!active) ride?.pauseHeadTrace()
        mounted?.rig?.let {
            it.setForeground(active)
            if (!active) {
                it.requestRecordingToggle.set(false)
                it.recording.stop()
            }
        }
    }

    fun leave() {
        stopRide()
        controls = null
        content = null
        val previous = mounted
        mounted = null
        previous?.close()
    }

    override fun onCleared() = leave()
}

internal class MotoRig(
    val geometry: MotoGeometry,
    val nodes: Map<Node, Entity>,
    val placement: Entity,
    val materials: Map<PartColor, UnlitMaterial>,
    val status: MutableStateFlow<BenchStatus>,
    val recording: GripRecording,
) : Component() {
    val requestMode = AtomicReference<BenchMode?>(BenchMode.RIG_REPLAY)
    var mode = BenchMode.RIG_REPLAY
    private val visibility = MutableStateFlow(BenchLifetime())
    val lifetime = visibility.asStateFlow()
    val session = BenchSession()
    @Volatile var handInput: LiveHands? = null
    val requestRecordingToggle = AtomicBoolean(false)
    override fun clone(): Component = error("A mounted motorcycle rig cannot be cloned")

    fun setForeground(active: Boolean) {
        visibility.update { old ->
            if (old.foreground == active) old else BenchLifetime(active, old.generation + 1)
        }
    }
}

internal data class BenchLifetime(val foreground: Boolean = false, val generation: Long = 0)
internal data class LiveHands(val generation: Long, val frame: HandFrame)

internal fun MotoRig.applyPose(pose: MotoPose) {
        require(geometry.isLegal(pose)) { "Pose outside mechanical limits: $pose" }
        for (node in drivenNodes) {
            nodes.getValue(node).transform().quaternion = geometry.rotation(node, pose)
        }
    }

internal fun MotoRig.placeRightBrake(layout: MotoGeometry) {
    nodes.getValue(Node.RIGHT_LEVER).transform().position = layout.localOffset(Node.RIGHT_LEVER).vector()
}

internal fun MotoRig.markGrip(side: HandSide, held: Boolean) {
        val color = if (side == HandSide.LEFT) PartColor.LEFT else PartColor.RIGHT
        materials.getValue(color).setBaseColor(if (held) Color4(0.22f, 0.94f, 0.44f, 1f) else color.rgba())
    }

private fun MotoRig.seatInStage() = nodes.getValue(Node.SEAT).convertPositionTo(
        Vector3(0f, geometry.parts(Node.SEAT).single().size.y / 2f, 0f), null,
    ).meters()

internal fun MotoRig.alignSeatInStage() {
        val root = nodes.getValue(Node.BIKE)
        if (root.getParent()?.id == placement.id) return
        val target = Meters(0f, geometry.seatSurfaceHeight, 0f)
        val before = placement.convertPositionTo(
            Meters(y = geometry.seatSurfaceHeight, z = geometry.offset(Node.SEAT).z).vector(), null,
        ).meters()
        val delta = placement.convertPositionFrom(target.vector(), null).meters() -
            placement.convertPositionFrom(before.vector(), null).meters()
        placement.transform().position = (placement.transform().position.meters() + delta).vector()
        check(placement.addChild(root)) { "Cannot attach ${Node.BIKE.id} after seat alignment" }
        Log.i(MOTO_LOG, "seat alignment beforeStage=$before localDelta=$delta")
    }

internal fun MotoRig.verify(pose: MotoPose): String {
        val root = nodes.getValue(Node.BIKE)
        val samples = mutableListOf<String>()
        check(root.getParent()?.id == placement.id) { "Wrong parent: ${Node.BIKE.id}" }
        val placementTransform = placement.transform()
        val placementPosition = placementTransform.position.meters()
        check(placementTransform.quaternion.equivalentCheck(Quat()) &&
            (placementTransform.scaleVector.meters() - unitScale).length() < 0.001f) {
            "Wrong bench transform: whitebox_placement $placementPosition"
        }
        samples += "whitebox_placement.localM=$placementPosition"
        for (node in Node.entries) {
            val entity = checkNotNull(nodes[node]) { "Missing required node: ${node.id}" }
            check(entity.valid && entity.scene == root.scene) { "Detached Entity: ${node.id}" }
            check(entity.getName() == node.id) { "Wrong ID: ${node.id}" }
            if (node.parent != null) {
                check(entity.getParent()?.id == nodes[node.parent]?.id) { "Wrong parent: ${node.id}" }
            }
            val transform = entity.transform()
            check((transform.scaleVector.meters() - unitScale).length() < 0.001f) { "Scale mismatch: ${node.id}" }
            check((transform.position.meters() - geometry.localOffset(node)).length() < 0.001f) {
                "Local position mismatch: ${node.id}"
            }
            val actual = entity.convertPositionTo(Vector3(0f), root).meters()
            val expected = geometry.position(node, pose)
            val errorM = (actual - expected).length()
            check(errorM < 0.001f) { "Position mismatch: ${node.id}: $actual vs $expected" }
            val expectedRotation = geometry.rotation(node, pose)
            check(transform.quaternion.equivalentCheck(expectedRotation)) { "Axis or zero mismatch: ${node.id}" }
            samples += "${node.id}(entity=${entity.id},parent=${entity.getParent()?.id},bikeSpace=$actual,errorM=$errorM)"
            geometry.localAxis(node)?.let { axis ->
                val actualAxis = entity.convertPositionTo(axis.vector(), root).meters() - actual
                val expectedAxis = geometry.direction(node, axis, pose)
                check((actualAxis - expectedAxis).length() < 0.001f) {
                    "Axis frame mismatch: ${node.id}: $actualAxis vs $expectedAxis"
                }
                samples += "${node.id}.axis=$actualAxis"
            }
            if (node == Node.STEER || node == Node.LEFT_LEVER || node == Node.RIGHT_LEVER) {
                val forward = Meters(z = -1f)
                val actualForward = entity.convertPositionTo(forward.vector(), root).meters() - actual
                check((actualForward - geometry.direction(node, forward, pose)).length() < 0.001f) {
                    "Forward frame mismatch: ${node.id}: $actualForward"
                }
            }
        }
        if (pose == MotoPose()) {
            val seatStage = seatInStage()
            check((seatStage - Meters(y = geometry.seatSurfaceHeight)).length() < 0.005f) {
                "Seat alignment mismatch in Stage: $seatStage"
            }
            samples += "seat_surface.stage=$seatStage"
            for (node in listOf(Node.FRONT, Node.REAR)) {
                val bounds = nodes.getValue(node).getVisualBounds(root, recursive = true, enabledOnly = true)
                val expected = geometry.parts(node).single().size
                val centerError = (bounds.center.meters() - geometry.position(node, pose)).length()
                check(!bounds.isEmpty() && (bounds.size.meters() - expected).length() < 0.005f &&
                    centerError < 0.005f && kotlin.math.abs(bounds.min.y) < 0.005f) {
                    "Wheel bounds mismatch: ${node.id} $bounds"
                }
                samples += "${node.id}.bounds=${bounds.size},centerErrorM=$centerError"
            }
        }
        return samples.joinToString(";")
    }

private val drivenNodes = listOf(Node.ROLL, Node.STEER, Node.LEFT_LEVER, Node.RIGHT_LEVER)

internal class MotoRepository(filesDir: File) {
    val recording = GripRecording(filesDir)
    fun mount(content: SpatialViewContent, width: Float, status: MutableStateFlow<BenchStatus>): MountedMoto {
        val geometry = MotoGeometry(width)
        val placement = Entity().apply {
            setName("whitebox_placement")
            transform().position = geometry.benchPosition.vector()
        }
        val meshes = mutableMapOf<Pair<Meters, Boolean>, MeshResource>()
        val materials = mutableMapOf<PartColor, UnlitMaterial>()
        val root = Entity()
        try {
            val created = mutableMapOf(Node.BIKE to root)
            for (node in Node.entries) {
                val entity = if (node == Node.BIKE) root else Entity().also {
                    if (!created.getValue(checkNotNull(node.parent)).addChild(it)) {
                        it.destroy()
                        error("Cannot attach ${node.id}")
                    }
                    created[node] = it
                }
                entity.setName(node.id)
                entity.transform().apply {
                    position = geometry.localOffset(node).vector()
                    quaternion = geometry.rotation(node, MotoPose())
                }
                for ((index, part) in geometry.parts(node).withIndex()) {
                    try {
                        val mesh = meshes.getOrPut(part.size to part.wheel) {
                            if (part.wheel) MeshResource.createCylinder(part.size.x, part.size.y / 2f)
                            else MeshResource.createBox(part.size.vector())
                        }
                        val material = materials.getOrPut(part.color) {
                            UnlitMaterial.create().apply { setBaseColor(part.color.rgba()) }
                        }
                        val model = ModelEntity(mesh, material)
                        if (!entity.addChild(model)) {
                            model.destroy()
                            error("Cannot attach primitive")
                        }
                        val inverseFrame = -geometry.framePitch(node)
                        model.transform().position = geometry.partLocalOffset(node, part).vector()
                        val rest = if (part.wheel) Quat(Vector3(0f, 0f, 1f), -1.5707964f) else pitch(part.pitch)
                        model.transform().quaternion = pitch(inverseFrame) * rest
                    } catch (failure: Exception) {
                        throw IllegalStateException("Could not build primitive $index for ${node.id}", failure)
                    }
                }
            }
            val logicalNodes = bindLogicalNodes(root.subtree().map { it.getName() to it }.asIterable())
            val rig = MotoRig(geometry, logicalNodes, placement, materials.toMap(), status, recording)
            placement.components.set(rig)
            content.addEntity(placement)
            return MountedMoto(content, placement, rig)
        } catch (failure: Throwable) {
            runCatching { root.destroy() }.onFailure(failure::addSuppressed)
            runCatching { destroyWhitebox(content, placement, "rollback") }.onFailure(failure::addSuppressed)
            throw failure
        }
    }
}


internal fun MotoRig.markRightBrake(docked: Boolean) {
    val color = PartColor.RIGHT_BRAKE
    materials.getValue(color).setBaseColor(if (docked) Color4(0.14f, 0.83f, 0.97f, 1f) else color.rgba())
}

internal class MountedMoto(
    private val content: SpatialViewContent,
    private val placement: Entity,
    val rig: MotoRig,
) {
    fun close() {
        rig.setForeground(false)
        rig.recording.stop()
        val root = rig.nodes.getValue(Node.BIKE)
        val rootId = root.id
        val removeRig = runCatching {
            if (placement.valid) placement.components.remove(MotoRig::class.java)
            if (root.valid && root.getParent()?.id != placement.id) root.destroy()
        }
        runCatching { destroyWhitebox(content, placement, "unmount root=$rootId") }
            .onFailure { Log.e(MOTO_LOG, "unmount failed", it) }
        removeRig.onFailure { Log.e(MOTO_LOG, "rig removal failed: root=$rootId", it) }
    }
}

private fun PartColor.rgba() = when (this) {
    PartColor.BODY, PartColor.RIGHT_BRAKE -> Color4(0.87f, 0.89f, 0.92f, 1f)
    PartColor.FRAME -> Color4(0.38f, 0.43f, 0.48f, 1f)
    PartColor.WHEEL -> Color4(0.10f, 0.12f, 0.14f, 1f)
    PartColor.LEFT -> Color4(0.20f, 0.59f, 0.95f, 1f)
    PartColor.RIGHT -> Color4(0.99f, 0.54f, 0.18f, 1f)
}
