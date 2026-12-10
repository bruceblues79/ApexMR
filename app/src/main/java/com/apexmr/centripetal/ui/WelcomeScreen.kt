package com.apexmr.centripetal.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.apexmr.centripetal.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material

/** Attachment entity id of the single spatial panel hosted by MainStage. */
const val WELCOME_SCREEN_PANEL_ID = "WelcomeScreen"

/**
 * The only spatial panel in the application.
 *
 * It is a large primary panel whose content is a single interactive button.
 * Phase 01: the button only shows its normal interaction state and performs no navigation.
 */
@Composable
fun WelcomeScreen() {
    Box(
        modifier =
            Modifier
                .size(width = 1200.dp, height = 800.dp)
                .clip(RoundedCornerShape(24.dp))
                .backgroundMaterial(true, Material.Regular),
        contentAlignment = Alignment.Center,
    ) {
        Button(
            onClick = {
                // Phase 01: visual interaction state only; no navigation yet.
            }
        ) {
            Text(text = stringResource(R.string.lets_rider))
        }
    }
}
