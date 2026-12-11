package com.limelight.home

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Keeps the system bar glyphs readable on both palettes.
 *
 * Both new screens draw edge-to-edge, so the status bar sits directly on our surface. Without
 * this the clock stays white and disappears into a light background (and the gesture pill into a
 * dark one). Called once per activity, above the screen switch, so the login screen and the shell
 * cannot drift apart.
 */
@Composable
internal fun SystemBarAppearance() {
    val view = LocalView.current
    val lightBackground = MaterialTheme.colorScheme.background.luminance() > 0.5f
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowInsetsControllerCompat(window, view).apply {
            isAppearanceLightStatusBars = lightBackground
            isAppearanceLightNavigationBars = lightBackground
        }
    }
}
