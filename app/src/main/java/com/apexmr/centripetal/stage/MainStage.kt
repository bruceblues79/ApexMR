package com.apexmr.centripetal.stage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.apexmr.centripetal.R
import com.apexmr.centripetal.practice.MotoPoseSystem
import com.apexmr.centripetal.practice.MotoRepository
import com.apexmr.centripetal.practice.MotoViewModel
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

private const val WELCOME_SCREEN_PANEL_ID = "WelcomeScreen"

@Composable
fun MainStage() {
    var inPractice by remember { mutableStateOf(false) }
    if (inPractice) {
        PracticeStage(onExit = { inPractice = false })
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

@Composable
private fun PracticeStage(onExit: () -> Unit) {
    val store = remember { ViewModelStore() }
    val model = remember(store) {
        ViewModelProvider.create(store, viewModelFactory {
            initializer { MotoViewModel(MotoRepository()) }
        })[MotoViewModel::class]
    }
    var mountError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(store) {
        registerSystem<MotoPoseSystem>()
        onDispose {
            try {
                store.clear()
            } finally {
                unregisterSystem<MotoPoseSystem>()
            }
        }
    }
    SpatialView(
        initial = { content, attachments ->
            attachments.entity(id = "PracticeControls")?.let { panel ->
                panel.components[TransformComponent::class.java]?.setPosition(Vector3(0f, 1.58f, -1.50f))
                panel.components.set(AccessibilityComponent(label = "Whitebox controls", value = ""))
                content.addEntity(panel)
                content.setAccessibilityActions(panel, "centripetal.whitebox.controls") {}
            }
            mountError = model.enter(content)
        },
        attachments = {
            AttachmentPanel(id = "PracticeControls") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val failure = mountError
                    if (failure == null) {
                        Button(onClick = model::replay) {
                            Text(stringResource(R.string.practice_replay))
                        }
                    } else Text(failure)
                    Button(onClick = {
                        model.leave()
                        onExit()
                    }) {
                        Text(stringResource(R.string.practice_exit))
                    }
                }
            }
        },
    )
}
