package com.ramez.inksync

import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Each pen type keeps its own thickness, colour and smoothing, and the choice survives a restart.
 */
class PenSettingsTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    @Test
    fun everyPenTypeRemembersItsOwnThicknessAndColour() {
        val s = AppState(NotebookStore(paparazzi.context))
        s.pen = PenType.Fountain
        s.widthMm = 0.8f
        s.color = Color(0xFF111111)

        s.pen = PenType.Brush
        s.widthMm = 3.5f
        s.color = Color(0xFFE53935)

        s.pen = PenType.Fountain
        assertEquals("the fountain pen keeps its own thickness", 0.8f, s.widthMm, 0.001f)
        assertEquals("and its own colour", Color(0xFF111111), s.color)

        s.pen = PenType.Brush
        assertEquals("the brush keeps its own thickness", 3.5f, s.widthMm, 0.001f)
        assertEquals("and its own colour", Color(0xFFE53935), s.color)
    }

    @Test
    fun aPenTypeThatWasNeverUsedStartsFromTheCurrentSettings() {
        val s = AppState(NotebookStore(paparazzi.context))
        s.pen = PenType.Ballpoint
        s.widthMm = 1.2f
        val before = s.widthMm
        s.pen = PenType.Calligraphy
        assertEquals("a new pen type does not jump to some other width", before, s.widthMm, 0.001f)
    }

    @Test
    fun theSettingsSurviveANewSession() {
        val store = NotebookStore(paparazzi.context)
        store.saveSettings(org.json.JSONObject())
        val first = AppState(store)
        first.pen = PenType.Pencil
        first.widthMm = 1.7f
        first.color = Color(0xFF1E88E5)
        // What the app does when you leave the notebook.
        first.flushPenSettings()

        val second = AppState(NotebookStore(paparazzi.context))
        second.pen = PenType.Pencil
        assertEquals("the pencil width came back", 1.7f, second.widthMm, 0.001f)
        assertEquals("the pencil colour came back", Color(0xFF1E88E5), second.color)
    }
}
