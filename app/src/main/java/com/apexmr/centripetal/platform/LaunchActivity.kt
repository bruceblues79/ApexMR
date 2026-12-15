package com.apexmr.centripetal.platform

import android.content.pm.ApplicationInfo
import android.os.Bundle
import com.apexmr.centripetal.ride.RideReplay
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity
import kotlinx.coroutines.flow.MutableStateFlow

internal val debugRideRequest = MutableStateFlow<RideReplay?>(null)

class LaunchActivity : SpatialLaunchActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            val requested = intent?.getStringExtra("ride_replay")
            debugRideRequest.value = RideReplay.entries.firstOrNull { it.name.equals(requested, ignoreCase = true) }
        }
        super.onCreate(savedInstanceState)
    }
}
