package com.apexmr.centripetal.practice

import android.util.Log
import androidx.lifecycle.ViewModel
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

internal const val MOTO_LOG = "MotoWhitebox"
internal fun Meters.vector() = Vector3(x, y, z)
internal fun Vector3.meters() = Meters(x, y, z)
internal fun Entity.transform() = checkNotNull(components[TransformComponent::class.java])
private val xAxis = Meters(x = 1f)
private val unitScale = Meters(1f, 1f, 1f)
private val benchPosition = Meters(z = -1.05f)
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

internal class MotoViewModel(private val repository: MotoRepository) : ViewModel() {
    private var mounted: MountedMoto? = null

    fun enter(content: SpatialViewContent): String? {
        leave()
        return try {
            mounted = repository.mount(content)
            null
        } catch (failure: IllegalStateException) {
            Log.e(MOTO_LOG, "mount failed", failure)
            failure.message ?: "Whitebox mount failed"
        }
    }

    fun replay() { mounted?.rig?.requestReplay = true }

    fun leave() {
        val previous = mounted
        mounted = null
        previous?.close()
    }

    override fun onCleared() = leave()
}

internal class MotoRig(val geometry: MotoGeometry, val nodes: Map<Node, Entity>, private val placement: Entity) : Component() {
    var requestReplay = true
    var playbackTime = 0f
    var lastCheckpoint = -1
    var lastAppliedPose: MotoPose? = null
    override fun clone(): Component = error("A mounted motorcycle rig cannot be cloned")

    fun apply(pose: MotoPose) {
        require(geometry.isLegal(pose)) { "Pose outside mechanical limits: $pose" }
        for (node in drivenNodes) {
            nodes.getValue(node).transform().quaternion = geometry.rotation(node, pose)
        }
    }

    fun verify(pose: MotoPose): String {
        val root = nodes.getValue(Node.BIKE)
        val samples = mutableListOf<String>()
        check(root.getParent()?.id == placement.id) { "Wrong parent: ${Node.BIKE.id}" }
        val placementTransform = placement.transform()
        val placementPosition = placementTransform.position.meters()
        check((placementPosition - benchPosition).length() < 0.001f &&
            placementTransform.quaternion.equivalentCheck(Quat()) &&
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

    private companion object {
        val drivenNodes = listOf(Node.ROLL, Node.STEER, Node.LEFT_LEVER, Node.RIGHT_LEVER)
    }
}

internal class MotoRepository(private val geometry: MotoGeometry = MotoGeometry(0.64f)) {
    fun mount(content: SpatialViewContent): MountedMoto {
        val placement = Entity().apply {
            setName("whitebox_placement")
            transform().position = benchPosition.vector()
        }
        val meshes = mutableMapOf<Pair<Meters, Boolean>, MeshResource>()
        val materials = mutableMapOf<PartColor, UnlitMaterial>()
        try {
            val root = Entity()
            if (!placement.addChild(root)) {
                root.destroy()
                error("Cannot attach ${Node.BIKE.id}")
            }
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
                        model.transform().position = part.offset.rotated(xAxis, inverseFrame).vector()
                        val rest = if (part.wheel) Quat(Vector3(0f, 0f, 1f), -1.5707964f) else pitch(part.pitch)
                        model.transform().quaternion = pitch(inverseFrame) * rest
                    } catch (failure: Exception) {
                        throw IllegalStateException("Could not build primitive $index for ${node.id}", failure)
                    }
                }
            }
            val logicalNodes = bindLogicalNodes(root.subtree().map { it.getName() to it }.asIterable())
            val rig = MotoRig(geometry, logicalNodes, placement)
            root.components.set(rig)
            content.addEntity(placement)
            return MountedMoto(content, placement, rig)
        } catch (failure: Throwable) {
            runCatching { destroyWhitebox(content, placement, "rollback") }.onFailure(failure::addSuppressed)
            throw failure
        }
    }
}

internal class MountedMoto(
    private val content: SpatialViewContent,
    private val placement: Entity,
    val rig: MotoRig,
) {
    fun close() {
        val root = rig.nodes.getValue(Node.BIKE)
        val rootId = root.id
        val removeRig = runCatching { if (root.valid) root.components.remove(MotoRig::class.java) }
        runCatching { destroyWhitebox(content, placement, "unmount root=$rootId") }
            .onFailure { Log.e(MOTO_LOG, "unmount failed", it) }
        removeRig.onFailure { Log.e(MOTO_LOG, "rig removal failed: root=$rootId", it) }
    }
}

private fun PartColor.rgba() = when (this) {
    PartColor.BODY -> Color4(0.87f, 0.89f, 0.92f, 1f)
    PartColor.FRAME -> Color4(0.38f, 0.43f, 0.48f, 1f)
    PartColor.WHEEL -> Color4(0.10f, 0.12f, 0.14f, 1f)
    PartColor.LEFT -> Color4(0.20f, 0.59f, 0.95f, 1f)
    PartColor.RIGHT -> Color4(0.99f, 0.54f, 0.18f, 1f)
    PartColor.ANCHOR -> Color4(0.80f, 0.95f, 0.27f, 1f)
}
