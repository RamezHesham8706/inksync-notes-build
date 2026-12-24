package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * A notebook over the home Wi-Fi: it only arrives when the sender knows the code shown on the
 * tablet, and receiving is off until the user turns it on.
 */
class SyncTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private fun store(): NotebookStore = NotebookStore(paparazzi.context).apply {
        versionGapMs = 0
        appVersion = "0.4.6-test"
        loadAll().forEach { delete(it) }
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun bundleOf(store: NotebookStore): File {
        val nb = demoNotebook()
        store.save(nb)
        val out = File(paparazzi.context.cacheDir, "sync-${System.nanoTime()}.inksync")
        assertNotNull("the notebook file is written", store.exportBundle(nb, out))
        return out
    }

    @Test
    fun aNotebookSentWithTheCodeArrives() {
        val store = store()
        val port = freePort()
        val receiver = SyncReceiver(store, port = port, discoveryPort = freePort())
        assertTrue("receiving starts when it is asked to", receiver.start("4321"))
        try {
            val reply = SyncClient.send("127.0.0.1", "4321", bundleOf(store), port = port)
            assertTrue("the tablet says it took it: $reply", reply.startsWith("OK"))
            assertTrue(
                "the notebook is in the library",
                store.loadAll().count { it.title == demoNotebook().title } == 2,
            )
            assertTrue("the screen is told what arrived", receiver.status.contains("arrived"))
            assertNotNull("and the import is handed on for the replace question", receiver.lastImport)
        } finally {
            receiver.stop()
        }
    }

    @Test
    fun theWrongCodeIsRefusedAndNothingIsAdded() {
        val store = store()
        val port = freePort()
        val receiver = SyncReceiver(store, port = port, discoveryPort = freePort())
        receiver.start("4321")
        try {
            val reply = SyncClient.send("127.0.0.1", "0000", bundleOf(store), port = port)
            assertTrue("the sender is told the code is wrong: $reply", reply.startsWith("ERR"))
            assertTrue("and told what to do", reply.contains("code", ignoreCase = true))
            assertTrue("no notebook was added", store.loadAll().size == 1)
        } finally {
            receiver.stop()
        }
    }

    @Test
    fun aDeviceThatDoesNotSpeakInkSyncIsRefused() {
        val store = store()
        val port = freePort()
        val receiver = SyncReceiver(store, port = port, discoveryPort = freePort())
        receiver.start("4321")
        try {
            val answer = Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 4000)
                s.getOutputStream().write("hello there\n".toByteArray())
                s.getOutputStream().flush()
                s.getInputStream().bufferedReader().readLine() ?: ""
            }
            assertTrue("a stranger gets a clear refusal: $answer", answer.startsWith("ERR"))
            assertTrue("and nothing is added", store.loadAll().isEmpty())
        } finally {
            receiver.stop()
        }
    }

    @Test
    fun receivingIsOffUntilTheUserStartsIt() {
        val store = store()
        val port = freePort()
        val receiver = SyncReceiver(store, port = port, discoveryPort = freePort())
        assertFalse("nothing is running on its own", receiver.running)
        assertEquals("and it says so", "Receiving is off", receiver.status)
        val refused = runCatching { SyncClient.send("127.0.0.1", "1234", bundleOf(store), port = port) }.isFailure
        assertTrue("no port is open before the user asks for it", refused)
    }

    @Test
    fun lookingForADeviceThatIsNotThereGivesUpAndSaysNothingWasFound() {
        val started = System.currentTimeMillis()
        val found = SyncClient.find(timeoutMs = 600, port = freePort())
        val took = System.currentTimeMillis() - started
        assertTrue("nothing answered, so nothing is listed", found.isEmpty())
        assertTrue("and the search gives up instead of hanging ($took ms)", took < 6000)
    }

    @Test
    fun fiveWrongCodesStopReceiving() {
        val store = store()
        val port = freePort()
        val receiver = SyncReceiver(store, port = port, discoveryPort = freePort())
        receiver.start("4321")
        val bundle = bundleOf(store)
        var last = ""
        repeat(LanSync.MAX_WRONG_CODES) { last = SyncClient.send("127.0.0.1", "0000", bundle, port = port) }
        assertTrue("the last try says it gave up: $last", last.contains("Too many", ignoreCase = true))
        assertFalse("receiving switches itself off", receiver.running)
        assertTrue("and the status says why", receiver.status.contains("wrong codes"))
        assertTrue(
            "the port is closed afterwards",
            runCatching { SyncClient.send("127.0.0.1", "0000", bundle, port = port) }.isFailure,
        )
    }

    @Test
    fun goingToTheBackgroundStopsReceiving() {
        val state = AppState(store())
        assertTrue("receiving starts on request", state.syncReceiver.start("1234"))
        state.onAppBackgrounded()
        assertFalse("leaving the app stops it", state.syncReceiver.running)
        assertTrue("and the user is told: ${state.notice}", state.notice!!.contains("background"))
    }
}
