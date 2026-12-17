package com.apexmr.centripetal.practice

import android.os.SystemClock
import android.util.Log
import com.apexmr.centripetal.ride.isDriving
import com.apexmr.centripetal.ride.observesLiveHands
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.EntityQueryCondition
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hand.HandJoint.Index
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingData
import com.pico.spatial.tracking.hand.HandTrackingProvider
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.acos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal const val HAND_PERMISSION = "com.picovr.permission.HAND_TRACKING"
internal const val BENCH_LOG = "GripBench"

class HandTrackingSystem : System() {
    private var owner: MotoRig? = null
    private var provider: HandTrackingProvider? = null
    private var listener: DataProvider.DataListener<HandTrackingData>? = null
    private var inbox: AtomicReference<Packet?>? = null
    private var lifetimeWatch: Job? = null
    private var generation = -1L

    @Synchronized
    override fun update(context: SceneUpdateContext) {
        val placement = context.scene.queryEntity(EntityQueryCondition.hasComponent(MotoRig::class.java)).singleOrNull()
        val rig = placement?.components?.get(MotoRig::class.java)
        val lifetime = rig?.lifetime?.value
        if (owner !== rig || generation != lifetime?.generation) stop()
        val root = rig?.nodes?.get(Node.BIKE)?.takeIf { it.scene == context.scene }
        val observes = rig?.observesLiveHands() == true
        if (root == null || lifetime?.foreground != true || (!observes &&
            (rig.mode != BenchMode.LIVE || rig.isDriving() || rig.requestMode.get() != null))) {
            stop()
            return
        }
        if (owner == null) {
            owner = rig
            generation = lifetime.generation
            runCatching {
                val tracking = HandTrackingProvider()
                provider = tracking
                val mailbox = AtomicReference<Packet?>()
                inbox = mailbox
                val callback = DataProvider.DataListener<HandTrackingData> { data ->
                    mailbox.set(Packet(SystemClock.elapsedRealtimeNanos(), data))
                }
                listener = callback
                tracking.addListener(callback)
                Log.i(BENCH_LOG, "tracking start result=${tracking.start()} support=${tracking.supportState}")
            }.onFailure {
                stop()
                owner = rig
                generation = lifetime.generation
                Log.e(BENCH_LOG, "tracking start failed", it)
            }
            if (owner === rig) {
                lifetimeWatch = CoroutineScope(Dispatchers.Main.immediate).launch {
                    rig.lifetime.first { it.generation != lifetime.generation }
                    synchronized(this@HandTrackingSystem) {
                        if (owner === rig && generation == lifetime.generation) stop()
                    }
                }
            }
        }
        val tracking = provider ?: return
        if (tracking.state != DataProvider.State.STARTED) {
            rig.handInput = null
            return
        }
        val packet = inbox?.get() ?: return
        if (packet.received != rig.handInput?.frame?.sourceTime) {
            rig.handInput = LiveHands(generation, HandFrame(packet.received, packet.received,
                packet.data.left?.let { readHand(root, it) }, packet.data.right?.let { readHand(root, it) }))
        }
    }

    private fun stop() {
        val active = provider
        val callback = listener
        provider = null
        listener = null
        inbox = null
        lifetimeWatch?.cancel()
        lifetimeWatch = null
        owner?.handInput = null
        owner = null
        generation = -1L
        if (active != null) runCatching {
            try { if (callback != null) active.removeListener(callback) } finally { active.stop() }
        }
            .onSuccess { Log.i(BENCH_LOG, "tracking stopped") }
            .onFailure { Log.e(BENCH_LOG, "tracking stop failed", it) }
    }

    private fun readHand(root: Entity, hand: HandPose): HandInput? {
        if (hand.handJoints.size != Index.entries.size) return null
        fun joint(index: Index) = root.convertPositionFrom(hand[index].position, null).meters()
        val palm = joint(Index.PALM)
        val wrist = joint(Index.WRIST)
        val knuckle = joint(Index.INDEX_PROXIMAL)
        val little = joint(Index.LITTLE_PROXIMAL)
        val middle = joint(Index.MIDDLE_PROXIMAL)
        val plane = (knuckle - little).cross(middle - wrist)
        val magnitude = plane.length()
        if (!magnitude.isFinite() || magnitude < 0.00015f || !(palm - wrist).length().isFinite()) return null
        val indexTip = joint(Index.INDEX_TIP)
        val indexDistal = joint(Index.INDEX_DISTAL)
        val indexBends = bends(knuckle, joint(Index.INDEX_INTERMEDIATE), indexDistal, indexTip) ?: return null
        val index = indexBends.curl
        val other = listOf(
            curl(middle, joint(Index.MIDDLE_INTERMEDIATE), joint(Index.MIDDLE_DISTAL), joint(Index.MIDDLE_TIP)),
            curl(joint(Index.RING_PROXIMAL), joint(Index.RING_INTERMEDIATE), joint(Index.RING_DISTAL), joint(Index.RING_TIP)),
            curl(little, joint(Index.LITTLE_INTERMEDIATE), joint(Index.LITTLE_DISTAL), joint(Index.LITTLE_TIP)),
        )
        val support = other.filterNotNull()
        if (support.size != other.size) return null
        val grasp = support.average().toFloat()
        return HandInput(palm, plane * (1f / magnitude), (grasp * 3f + index) / 4f, index,
            indexTip, reachingLever = index < 0.52f && grasp - index > 0.12f,
            indexDistal = indexDistal, indexBends = indexBends, wrist = wrist, middleKnuckle = middle,
            leastFingerCurl = minOf(index, support.min()))
    }

    private fun curl(a: Meters, b: Meters, c: Meters, d: Meters): Float? = bends(a, b, c, d)?.curl

    private fun bends(a: Meters, b: Meters, c: Meters, d: Meters): IndexBends? {
        val ab = b - a
        val bc = c - b
        val cd = d - c
        fun bend(u: Meters, v: Meters): Float? {
            val scale = u.length() * v.length()
            if (!scale.isFinite() || scale < 0.00001f) return null
            return acos((u.dot(v) / scale).coerceIn(-1f, 1f))
        }
        val first = bend(ab, bc) ?: return null
        val second = bend(bc, cd) ?: return null
        return IndexBends(first, second)
    }

    private data class Packet(val received: Long, val data: HandTrackingData)
}
