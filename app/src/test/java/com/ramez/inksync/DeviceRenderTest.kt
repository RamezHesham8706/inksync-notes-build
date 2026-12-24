package com.ramez.inksync

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.android.resources.ScreenOrientation
import org.junit.Rule
import org.junit.Test
import kotlin.math.sin

private val tabA7 = DeviceConfig(
    screenHeight = 2000,
    screenWidth = 1200,
    xdpi = 240,
    ydpi = 240,
    density = Density.HIGH,
)

private val tabA7Land = DeviceConfig(
    screenHeight = 2000,
    screenWidth = 1200,
    xdpi = 240,
    ydpi = 240,
    density = Density.HIGH,
    orientation = ScreenOrientation.LANDSCAPE,
)

private val phone = DeviceConfig(
    screenHeight = 2400,
    screenWidth = 1080,
    xdpi = 480,
    ydpi = 480,
    density = Density.XXHIGH,
)

private class FakeRegistry : ActivityResultRegistry() {
    override fun <I, O> onLaunch(
        requestCode: Int,
        contract: ActivityResultContract<I, O>,
        input: I,
        options: androidx.core.app.ActivityOptionsCompat?,
    ) {
    }
}

private object FakeOwner : ActivityResultRegistryOwner {
    override val activityResultRegistry: ActivityResultRegistry = FakeRegistry()
}

@Composable
private fun Screen(state: AppState, notebook: Boolean, insets: SystemInsets) {
    InkSyncTheme {
        Surface(Modifier, color = Color(0xFFF4F6F9)) {
            CompositionLocalProvider(
                LocalSystemInsets provides insets,
                LocalActivityResultRegistryOwner provides FakeOwner,
            ) {
                if (notebook) NotebookScreen(state, insets) else LibraryScreen(state, insets)
            }
        }
    }
}

class DeviceRenderTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = tabA7,
        theme = "android:Theme.Material.Light.NoActionBar",
        useDeviceResolution = true,
    )

    @Test
    fun libraryTablet() {
        paparazzi.snapshot(name = "library-tablet") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.createDemo()
            Screen(state, notebook = false, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTablet() {
        paparazzi.snapshot(name = "notebook-tablet") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun penStylesTablet() {
        // The five pens on one sheet, then the calligraphy nib along its angle and across it.
        paparazzi.snapshot(name = "notebook-pen-styles") {
            val state = AppState(NotebookStore(paparazzi.context))
            val nb = Notebook(id = 77L, title = "Pen styles")
            val page = Page(1L, PaperTemplate.Blank)
            val base = 1.4f * UNITS_PER_MM
            val pens = listOf(PenType.Fountain, PenType.Calligraphy, PenType.Brush, PenType.Ballpoint, PenType.Pencil)
            for ((row, pen) in pens.withIndex()) {
                val s = Stroke(100L + row, Tool.Pen, pen, 0xFF111827.toInt(), 1f, base)
                var at = 0L
                for (i in 0..150) {
                    s.points.add(InkPoint(90f + i * 5.4f, 150f + row * 180f + sin(i / 7f + row) * 40f, at, base))
                    at += 7L
                }
                page.strokes.add(s)
            }
            val along = Stroke(200L, Tool.Pen, PenType.Calligraphy, 0xFF111827.toInt(), 1f, base)
            val across = Stroke(201L, Tool.Pen, PenType.Calligraphy, 0xFF111827.toInt(), 1f, base)
            var at = 0L
            for (i in 0..60) {
                along.points.add(InkPoint(120f + i * 6f, 1100f + i * 5.03f, at, base))
                across.points.add(InkPoint(560f - i * 5.03f, 1100f + i * 6f, at, base))
                at += 7L
            }
            page.strokes.add(along)
            page.strokes.add(across)
            nb.pages.add(page)
            state.open = nb
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletZoomedIn() {
        // A zoom and a pan far outside the desk: the sheet still has to be on screen.
        paparazzi.snapshot(name = "notebook-tablet-zoomed") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.zoom = 2.6f
            state.panX = 4000f
            state.panY = -4000f
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletNotice() {
        // The bar that tells the user a save failed (or anything else the notebook screen has to say).
        paparazzi.snapshot(name = "notebook-tablet-notice") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.notice = "This page could not be saved. The last good copy is still on the tablet: free some space, then tap the page again so it is written."
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletPaper() {
        paparazzi.snapshot(name = "notebook-tablet-paper") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.showLayers = true
            state.setTemplate(PaperTemplate.Cornell)
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletSelection() {
        // A lasso selection shows the selection bar, and the bar has to fit the panel: the paper
        // chips once overflowed here and drew a whole word as a column of single letters.
        paparazzi.snapshot(name = "notebook-tablet-selection") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            val page = state.page!!
            state.selection = page.strokes.take(2).map { it.id }.toSet()
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletScroll() {
        // The whole notebook as one scroll, the way a PDF reads.
        paparazzi.snapshot(name = "notebook-tablet-scroll") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.continuous = true
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletFullscreen() {
        // Full screen: the sheet, the pen palette when asked for, and one way out. No chrome.
        paparazzi.snapshot(name = "notebook-tablet-fullscreen") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.fullscreen = true
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletPresent() {
        // Presenting fills the screen: the page, the pen/laser switch and the page stepper, and no
        // editor chrome. This is a layout check, not proof that the laser dot follows a finger.
        paparazzi.snapshot(name = "notebook-tablet-present") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.startPresenting()
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletPageCopy() {
        // A copied page has to show up in the strip as its own page, right after the original.
        paparazzi.snapshot(name = "notebook-tablet-pagecopy") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.duplicateCurrentPage()
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookTabletLayers() {
        paparazzi.snapshot(name = "notebook-tablet-layers") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.showLayers = true
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookCards() {
        paparazzi.snapshot(name = "notebook-cards") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.showCards = true
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun notebookStudy() {
        paparazzi.snapshot(name = "notebook-study") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.showCards = true
            state.startStudy()
            state.studyRevealed = true
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun libraryFolders() {
        paparazzi.snapshot(name = "library-folders") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.createDemo()
            state.openFolders = setOf("f-study")
            state.folderFilter = "f-study"
            Screen(state, notebook = false, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    @Test
    fun libraryTrashList() {
        paparazzi.snapshot(name = "library-trash") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.createDemo()
            state.libFilter = LibraryFilter.Trash
            state.view = LibraryView.List
            Screen(state, notebook = false, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
    }

    /** Puts the saved theme back to light so a dark test cannot tint the ones after it. */
    private fun resetTheme() {
        val fresh = AppState(NotebookStore(paparazzi.context))
        if (fresh.darkMode) fresh.toggleDark()
    }

    @Test
    fun libraryDark() {
        paparazzi.snapshot(name = "library-dark") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.createDemo()
            state.toggleDark()
            Screen(state, notebook = false, insets = SystemInsets(top = 24.dp, bottom = 24.dp))
        }
        resetTheme()
    }

    @Test
    fun notebookDark() {
        paparazzi.snapshot(name = "notebook-dark") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            state.toggleDark()
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp, end = 24.dp))
        }
        resetTheme()
    }
}

class LandscapeRenderTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = tabA7Land,
        theme = "android:Theme.Material.Light.NoActionBar",
        useDeviceResolution = true,
    )

    @Test
    fun notebookLandscape() {
        paparazzi.snapshot(name = "notebook-landscape") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 24.dp, end = 24.dp))
        }
    }

    @Test
    fun libraryLandscape() {
        paparazzi.snapshot(name = "library-landscape") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.createDemo()
            Screen(state, notebook = false, insets = SystemInsets(top = 24.dp, bottom = 24.dp, end = 24.dp))
        }
    }
}

class PhoneRenderTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = phone,
        theme = "android:Theme.Material.Light.NoActionBar",
        useDeviceResolution = true,
    )

    @Test
    fun notebookOnPhone() {
        paparazzi.snapshot(name = "notebook-phone") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.open = demoNotebook()
            Screen(state, notebook = true, insets = SystemInsets(top = 24.dp, bottom = 48.dp))
        }
    }

    @Test
    fun libraryOnPhone() {
        paparazzi.snapshot(name = "library-phone") {
            val state = AppState(NotebookStore(paparazzi.context))
            state.createDemo()
            Screen(state, notebook = false, insets = SystemInsets(top = 24.dp, bottom = 48.dp))
        }
    }
}
