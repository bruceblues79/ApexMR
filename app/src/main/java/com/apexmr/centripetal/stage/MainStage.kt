package com.apexmr.centripetal.stage

import androidx.compose.runtime.Composable
import com.apexmr.centripetal.ui.WELCOME_SCREEN_PANEL_ID
import com.apexmr.centripetal.ui.WelcomeScreen
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView

/**
 * The single Stage content of the application.
 *
 * The Stage itself is declared as the default spatial container via DefaultStage in
 * Main.kt and the AndroidManifest meta-data (id = MainStage, style = 1 -> StageStyle.Mixed),
 * so it opens automatically at launch without any intermediate window or "Open Stage" flow.
 *
 * The Stage contains exactly one spatial panel: the WelcomeScreen attachment, placed
 * directly in front of the user at a comfortable reading distance.
 */
@Composable
fun MainStage() {
    SpatialView(
        initial = { content, attachments ->
            attachments.entity(id = WELCOME_SCREEN_PANEL_ID)?.apply {
                components[TransformComponent::class.java]?.setPosition(
                    Vector3(0f, 1.5f, -1.2f)
                )
                content.addEntity(this)
            }
        },
        attachments = {
            AttachmentPanel(id = WELCOME_SCREEN_PANEL_ID) {
                WelcomeScreen()
            }
        }
    )
}
