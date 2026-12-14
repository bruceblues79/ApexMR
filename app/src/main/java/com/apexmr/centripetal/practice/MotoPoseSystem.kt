package com.apexmr.centripetal.practice

import android.util.Log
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

class MotoPoseSystem : System() {
    override fun update(context: SceneUpdateContext) {
        val rigs = context.scene.queryEntity(EntityQueryCondition.hasComponent(MotoRig::class.java))
        rigs.forEach { root ->
            val rig = root.components[MotoRig::class.java] ?: return@forEach
            if (rig.requestReplay) {
                rig.requestReplay = false
                rig.playbackTime = 0f
                rig.lastCheckpoint = -1
            }
            rig.playbackTime += context.deltaTime.coerceIn(0f, 0.05f)
            val step = rig.playbackTime / 1.35f
            val index = step.toInt().coerceAtMost(PoseCheck.entries.lastIndex)
            if (index == PoseCheck.entries.lastIndex && rig.lastCheckpoint == index) return@forEach
            val check = PoseCheck.entries[index]
            val previous = PoseCheck.entries[(index - 1).coerceAtLeast(0)].pose
            val progress = ((step - index) * 2.5f).coerceIn(0f, 1f)
            val pose = lerp(previous, check.pose, progress)
            if (pose != rig.lastAppliedPose) {
                rig.apply(pose)
                rig.lastAppliedPose = pose
            } else if (step - index >= 0.65f && rig.lastCheckpoint != index) {
                rig.lastCheckpoint = index
                try {
                    check(rigs.size == 1) { "Expected one mounted rig, found ${rigs.size}" }
                    val positions = rig.verify(check.pose)
                    Log.i(MOTO_LOG, "replay PASS root=${root.id} phase=${check.name} pose=$pose nodes=$positions")
                } catch (failure: IllegalStateException) {
                    Log.e(MOTO_LOG, "replay FAIL root=${root.id} phase=${check.name}", failure)
                }
            }
        }
    }

    private fun lerp(a: MotoPose, b: MotoPose, t: Float) = MotoPose(
        a.roll + (b.roll - a.roll) * t,
        a.steer + (b.steer - a.steer) * t,
        a.leftLever + (b.leftLever - a.leftLever) * t,
        a.rightLever + (b.rightLever - a.rightLever) * t,
    )
}
