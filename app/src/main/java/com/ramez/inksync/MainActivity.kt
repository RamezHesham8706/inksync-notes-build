package com.ramez.inksync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)        // Edge to edge on every Android version, so the inset handling below decides where the
        // chrome sits instead of the platform version deciding it.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        setContent {
            InkSyncTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
        }
    }
}

private val InkColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    background = Color(0xFFF4F6F9),
    onBackground = Color(0xFF111827),
    surface = Color.White,
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEDF1F6),
    onSurfaceVariant = Color(0xFF6B7280),
)

private val InkColorsDark = darkColorScheme(
    primary = Color(0xFF3B82F6),
    onPrimary = Color.White,
    background = Color(0xFF050811),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF12192B),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF1A233A),
    onSurfaceVariant = Color(0xFFCBD5E1),
)

@Composable
fun InkSyncTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (Palette.dark) InkColorsDark else InkColors, content = content)
}

@Composable
fun AppRoot() {
    val context = LocalContext.current
    val state = remember {
        // The store stamps the app version into every exported notebook file, so an older app on the
        // other device can tell a file it does not understand from one it does.
        AppState(NotebookStore(context.applicationContext).apply { appVersion = BuildConfig.VERSION_NAME })
    }
    LaunchedEffect(Unit) { state.reload() }

    // Leaving the app stops Wi-Fi receiving: a shared network is not the place to keep a port open.
    val activity = context as? androidx.activity.ComponentActivity
    DisposableEffect(activity) {
        val observer = object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                state.onAppBackgrounded()
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }

    val bars = WindowInsets.systemBars.asPaddingValues()
    val insets = SystemInsets(
        top = bars.calculateTopPadding(),
        bottom = bars.calculateBottomPadding(),
        end = bars.calculateEndPadding(LocalLayoutDirection.current),
    )

    CompositionLocalProvider(LocalSystemInsets provides insets) {
        val open = state.open
        BackHandler(enabled = open != null) { state.close() }
        if (open == null) {
            SystemBarAppearance(darkBackground = state.darkMode)
            LibraryScreen(state, insets)
        } else {
            SystemBarAppearance(darkBackground = state.darkMode)
            NotebookScreen(state, insets)
        }
    }
}
