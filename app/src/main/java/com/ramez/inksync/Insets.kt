package com.ramez.inksync

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * How much of the window the system bars cover, in dp.
 *
 * The app draws edge to edge, so the chrome has to stay clear of the status bar at the top, the
 * navigation bar at the bottom, and the navigation bar that sits on the side in landscape.
 * MainActivity fills this in from the real window insets. Previews and renders leave it at zero,
 * or pass the sizes they want to test.
 */
data class SystemInsets(val top: Dp = 0.dp, val bottom: Dp = 0.dp, val end: Dp = 0.dp)

val LocalSystemInsets = staticCompositionLocalOf { SystemInsets() }

/**
 * Picks the status and navigation bar icon colour for the screen that is showing: light icons on
 * the notebook's near-black chrome, dark icons on the library's paper background.
 */
@Composable
fun SystemBarAppearance(darkBackground: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !darkBackground
        controller.isAppearanceLightNavigationBars = !darkBackground
    }
}
