package com.apexmr.centripetal.stage

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.apexmr.centripetal.R
import com.apexmr.centripetal.practice.BASE_GRIP_WIDTH
import com.apexmr.centripetal.practice.BrakeHeight
import com.apexmr.centripetal.practice.BenchMode
import com.apexmr.centripetal.practice.HAND_PERMISSION
import com.apexmr.centripetal.practice.HandTrackingSystem
import com.apexmr.centripetal.practice.NARROW_GRIP_WIDTH
import com.apexmr.centripetal.practice.MotoPoseSystem
import com.apexmr.centripetal.practice.MotoControlSystem
import com.apexmr.centripetal.practice.MotoRepository
import com.apexmr.centripetal.practice.MotoViewModel
import com.apexmr.centripetal.practice.RecordingState
import com.apexmr.centripetal.practice.RECORDING_SECONDS
import com.apexmr.centripetal.platform.debugRideRequest
import com.apexmr.centripetal.platform.DebugRideRequest
import com.apexmr.centripetal.ride.RideInputSystem
import com.apexmr.centripetal.ride.RideObservationControlSystem
import com.apexmr.centripetal.ride.RidePhase
import com.apexmr.centripetal.ride.RidePhysicsSystem
import com.apexmr.centripetal.ride.RidePresentationSystem
import com.apexmr.centripetal.ride.RideReplay
import com.apexmr.centripetal.ride.RideRepository
import com.apexmr.centripetal.ui.WelcomeScreen
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material

private const val WELCOME_SCREEN_PANEL_ID = "WelcomeScreen"

@Composable
fun MainStage() {
    var inPractice by remember { mutableStateOf(false) }
    val request by debugRideRequest.collectAsState()
    if (request != null) inPractice = true
    if (inPractice) {
        PracticeStage(request, onExit = { inPractice = false })
    } else {
        WelcomeStage(onEnter = { inPractice = true })
    }
}

@Composable
private fun WelcomeStage(onEnter: () -> Unit) {
    SpatialView(
        initial = { content, attachments ->
            attachments.entity(id = WELCOME_SCREEN_PANEL_ID)?.let { panel ->
                panel.components[TransformComponent::class.java]?.setPosition(
                    Vector3(0f, 1.5f, -1.2f)
                )
                panel.components.set(AccessibilityComponent(label = "Welcome", value = ""))
                content.addEntity(panel)
                content.setAccessibilityActions(panel, "centripetal.welcome") {}
            }
        },
        attachments = {
            AttachmentPanel(id = WELCOME_SCREEN_PANEL_ID) {
                WelcomeScreen(onEnter)
            }
        }
    )
}

private enum class Trial(val brakeHeight: BrakeHeight? = null) {
    LOW_SPEED, PRACTICE_6(BrakeHeight.DROP_6), PRACTICE_12(BrakeHeight.DROP_12);

    fun start(model: MotoViewModel) =
        if (brakeHeight == null) model.startLowSpeed() else model.startFreePractice(brakeHeight)
}

@Composable
private fun PracticeStage(debugReplay: DebugRideRequest?, onExit: () -> Unit) {
    val context = LocalContext.current
    val store = remember { ViewModelStore() }
    val model = remember(store) {
        ViewModelProvider.create(store, viewModelFactory {
            initializer {
                val app = context.applicationContext
                MotoViewModel(MotoRepository(app.filesDir), RideRepository(app.assets, app.filesDir))
            }
        })[MotoViewModel::class]
    }
    var mountError by remember { mutableStateOf<String?>(null) }
    var rideError by remember { mutableStateOf<String?>(null) }
    var permissionDenied by remember { mutableStateOf(false) }
    var pendingRide by remember { mutableStateOf<Trial?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionDenied = !it
        if (it) {
            val trial = pendingRide
            if (trial == null) model.setMode(BenchMode.LIVE) else rideError = trial.start(model)
        }
        pendingRide = null
    }
    fun startLiveRide(trial: Trial) {
        if (context.checkSelfPermission(HAND_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            permissionDenied = false
            rideError = trial.start(model)
        } else {
            pendingRide = trial
            permission.launch(HAND_PERMISSION)
        }
    }
    val status by model.status.collectAsState()
    val recording by model.recording.collectAsState()
    val ride by model.rideStatus.collectAsState()
    DisposableEffect(model, lifecycle) {
        model.foreground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) model.foreground(true)
            if (event == Lifecycle.Event.ON_PAUSE) model.foreground(false)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            model.foreground(false)
        }
    }
    DisposableEffect(store) {
        registerSystem<HandTrackingSystem>()
        registerSystem<MotoControlSystem>()
        registerSystem<MotoPoseSystem>()
        registerSystem<RideInputSystem>()
        registerSystem<RideObservationControlSystem>()
        registerSystem<RidePhysicsSystem>()
        registerSystem<RidePresentationSystem>()
        onDispose {
            try {
                store.clear()
            } finally {
                unregisterSystem<RidePresentationSystem>()
                unregisterSystem<RidePhysicsSystem>()
                unregisterSystem<RideObservationControlSystem>()
                unregisterSystem<RideInputSystem>()
                unregisterSystem<MotoPoseSystem>()
                unregisterSystem<MotoControlSystem>()
                unregisterSystem<HandTrackingSystem>()
            }
        }
    }
    SpatialView(
        initial = { content, attachments ->
            attachments.entity(id = "PracticeControls")?.let { panel ->
                panel.components[TransformComponent::class.java]?.apply {
                    setPosition(Vector3(0f, 1.54f, -1.50f))
                    scaleVector = Vector3(1.25f, 1.25f, 1.25f)
                }
                panel.components.set(AccessibilityComponent(label = "Whitebox controls", value = ""))
                content.addEntity(panel)
                content.setAccessibilityActions(panel, "centripetal.whitebox.controls") {}
            }
            mountError = model.enter(content, attachments.entity(id = "PracticeControls"))
            if (debugReplay != null && mountError == null) {
                rideError = if (debugReplay.replay == null && context.checkSelfPermission(HAND_PERMISSION) !=
                    PackageManager.PERMISSION_GRANTED) "Allow hand tracking to start riding"
                else model.startRide(debugReplay.replay, debugReplay.observation, debugReplay.fullLoop)
                debugRideRequest.value = null
            }
        },
        attachments = {
            AttachmentPanel(id = "PracticeControls") {
                Column(
                    modifier = Modifier.clip(RoundedCornerShape(24.dp))
                        .backgroundMaterial(true, Material.Regular).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val active = ride
                    if (active != null) {
                        Text(active.replay?.let { "Replay · ${it.title}" } ?:
                            if (active.fullLoop) "Rejoin Loop · Free practice" +
                                (active.brakeHeight?.let { " · Brake −${it.dropMm} mm" } ?: "")
                            else "T1 · Low-speed trial")
                        Text(when {
                            active.resetting -> "Resetting"
                            active.phase == RidePhase.CRASHED -> "Stopped after crash"
                            active.phase == RidePhase.FINISHED -> "T1 complete"
                            active.ended -> if (active.replay == null) "Trial time reached" else "Replay complete"
                            else -> "${active.speedKmh} km/h · ${active.surface.name.lowercase()}"
                        })
                        active.liveInput?.let { input ->
                            if (!active.ended && active.phase == RidePhase.DRIVING && !active.resetting) {
                                active.handFeedback?.let { (left, right) ->
                                    Text("Left hand: ${left.label}")
                                    Text("Right hand: ${right.label}")
                                }
                                Text("Throttle ${(input.throttle * 100).toInt()}% · Brake ${(input.brake * 100).toInt()}%")
                            }
                        }
                        if (active.replay == null && active.phase == RidePhase.CRASHED && !active.ended) {
                            Button(onClick = model::requestRideReset) { Text("Reset after crash") }
                        }
                        Button(onClick = model::stopRide) { Text("Back to grip lab") }
                    } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = {
                            if (status.width != BASE_GRIP_WIDTH || mountError != null)
                                mountError = model.selectWidth(BASE_GRIP_WIDTH)
                        }) { Text("64 cm") }
                        Button(onClick = {
                            if (status.width != NARROW_GRIP_WIDTH || mountError != null)
                                mountError = model.selectWidth(NARROW_GRIP_WIDTH)
                        }) { Text("54 cm") }
                        Button(onClick = {
                            model.leave()
                            onExit()
                        }) { Text(stringResource(R.string.practice_exit)) }
                    }
                    val failure = mountError
                    if (failure != null) {
                        Text(failure)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { model.setMode(BenchMode.RIG_REPLAY) }) {
                                Text(stringResource(R.string.practice_replay))
                            }
                            Button(onClick = { model.setMode(BenchMode.INPUT_REPLAY) }) { Text("Replay hand input") }
                            Button(onClick = {
                                if (context.checkSelfPermission(HAND_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
                                    permissionDenied = false
                                    model.setMode(BenchMode.LIVE)
                            } else {
                                pendingRide = null
                                permission.launch(HAND_PERMISSION)
                            }
                            }) { Text("Use hands") }
                        }
                        val mode = when (status.mode) {
                            BenchMode.RIG_REPLAY -> "Rig check"
                            BenchMode.INPUT_REPLAY -> "Hand input replay"
                            BenchMode.LIVE -> "Live hands"
                        }
                        Text("$mode · " + if (status.width == BASE_GRIP_WIDTH) "64 cm" else "54 cm")
                        if (status.mode == BenchMode.LIVE) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button(onClick = model::toggleRecording,
                                    enabled = recording != RecordingState.SAVING) {
                                    Text(if (recording == RecordingState.RECORDING) "Stop & save" else "Record samples")
                                }
                                Text(when (recording) {
                                    RecordingState.IDLE -> "Up to $RECORDING_SECONDS seconds"
                                    RecordingState.RECORDING -> "Recording · up to $RECORDING_SECONDS seconds"
                                    RecordingState.SAVING -> "Saving…"
                                    RecordingState.SAVED -> "Recording saved"
                                    RecordingState.FAILED -> "Could not save recording"
                                })
                            }
                        }
                        if (status.mode != BenchMode.RIG_REPLAY) {
                            Text("L ${status.left.name.lowercase()} · index ${status.indexLeft ?: "—"}   " +
                                "R ${status.right.name.lowercase()} · index ${status.indexRight ?: "—"}")
                            Text("Throttle ${status.throttle}%   Brake ${status.brake}%" +
                                if (status.awaitingZero) "   Return wrist to zero" else "")
                        }
                        if (permissionDenied) Text("Hand tracking permission was denied")
                        Text("Free practice · Right brake height")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (trial in listOf(Trial.PRACTICE_6, Trial.PRACTICE_12)) {
                                Button(enabled = status.width == BASE_GRIP_WIDTH, onClick = { startLiveRide(trial) }) {
                                    Text("Start −${checkNotNull(trial.brakeHeight).dropMm} mm")
                                }
                            }
                        }
                        Button(enabled = status.width == BASE_GRIP_WIDTH, onClick = { startLiveRide(Trial.LOW_SPEED) }) {
                            Text("Start low-speed trial")
                        }
                        Text("T1 · Scripted ride")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (replay in RideReplay.entries.filterNot { it.fullLoop }) {
                                Button(onClick = { rideError = model.startRide(replay) }) { Text(replay.title) }
                            }
                        }
                        rideError?.let { Text(it) }
                    }
                    }
                }
            }
        },
    )
}
