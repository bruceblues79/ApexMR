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

@Composable
fun WelcomeScreen(onEnter: () -> Unit) {
    Box(
        modifier =
            Modifier
                .size(width = 1200.dp, height = 800.dp)
                .clip(RoundedCornerShape(24.dp))
                .backgroundMaterial(true, Material.Regular),
        contentAlignment = Alignment.Center,
    ) {
        Button(onClick = onEnter) {
            Text(text = stringResource(R.string.lets_rider))
        }
    }
}
