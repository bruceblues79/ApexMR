package com.apexmr.centripetal.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.apexmr.centripetal.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
