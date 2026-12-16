package com.apexmr.centripetal.platform

import android.content.pm.ApplicationInfo
import android.os.Bundle
import com.apexmr.centripetal.ride.RideReplay
import com.apexmr.centripetal.ride.ObservationMode
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity
import kotlinx.coroutines.flow.MutableStateFlow

internal data class DebugRideRequest(val replay: RideReplay?, val observation: ObservationMode?,
                                     val fullLoop: Boolean = replay?.fullLoop == true)
internal val debugRideRequest = MutableStateFlow<DebugRideRequest?>(null)

class LaunchActivity : SpatialLaunchActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            val requested = intent?.getStringExtra("ride_replay")
            val observation = intent?.getStringExtra("ride_observe")
            debugRideRequest.value = if (intent?.getBooleanExtra("ride_free_practice", false) == true) {
                DebugRideRequest(null, ObservationMode.LIVE, fullLoop = true)
            } else if (intent?.getBooleanExtra("ride_low_speed", false) == true) {
                DebugRideRequest(null, ObservationMode.LIVE)
            } else RideReplay.entries.firstOrNull { it.name.equals(requested, ignoreCase = true) }
                ?.let { DebugRideRequest(it, ObservationMode.entries.firstOrNull { mode ->
                    mode.name.equals(observation, ignoreCase = true)
                }) }
        }
        super.onCreate(savedInstanceState)
    }
}
