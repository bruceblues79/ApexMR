package com.apexmr.centripetal.ride

import android.os.SystemClock
import android.util.Log
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hmd.HMDTrackingData
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.atan2

internal data class RideHeadSample(
    val receivedNs: Long,
    val x: Float, val y: Float, val z: Float,
    val qx: Float, val qy: Float, val qz: Float, val qw: Float,
) {
    val yaw: Double? get() {
        val a = qx.toDouble()
        val b = qy.toDouble()
        val c = qz.toDouble()
        val d = qw.toDouble()
        val norm = a*a + b*b + c*c + d*d
        if (!norm.isFinite() || norm < 1e-8) return null
        val lateral = 2*(a*c + d*b)
        val forward = norm - 2*(a*a + b*b)
        if (lateral*lateral + forward*forward < 1e-8*norm*norm) return null
        return atan2(lateral, forward)
    }
}

internal class RideHeadTrace {
    private var active: Connection? = null
    private var attempted = false

    @Synchronized fun sample(): RideHeadSample? {
        if (!attempted) {
            attempted = true
            runCatching {
                val connection = Connection(HMDTrackingProvider())
                active = connection
                connection.provider.addListener(connection.listener)
                Log.i("RideP2C", "HMD trace start result=${connection.provider.start()} support=${connection.provider.supportState}")
            }.onFailure { Log.e("RideP2C", "HMD trace start failed", it) }
        }
        return active?.takeIf { it.provider.state == DataProvider.State.STARTED }?.latest?.get()
    }

    @Synchronized fun stop() {
        attempted = false
        val connection = active ?: return
        active = null
        runCatching {
            try { connection.provider.removeListener(connection.listener) } finally { connection.provider.stop() }
        }.onFailure { Log.e("RideP2C", "HMD trace stop failed", it) }
    }

    private class Connection(val provider: HMDTrackingProvider) {
        val latest = AtomicReference<RideHeadSample?>()
        val listener = DataProvider.DataListener<HMDTrackingData> { data ->
            val received = SystemClock.elapsedRealtimeNanos()
            val pose = data.hmdPose
            val p = pose.position
            val q = pose.rotation
            val sample = RideHeadSample(received, p.x, p.y, p.z, q.x, q.y, q.z, q.w)
            if (latest.getAndSet(sample) == null) Log.i("RideP2C", "HMD trace first callback receivedNs=$received")
        }
    }
}
