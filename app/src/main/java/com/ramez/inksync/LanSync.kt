package com.ramez.inksync

import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Notebooks over the home Wi-Fi, with no account and no internet.
 *
 * Nothing runs in the background: [SyncReceiver.start] is called when the user taps Start and
 * [SyncReceiver.stop] when they tap Stop. A sender has to know the four digit code shown on the
 * receiving device, so a stranger on the same network cannot push a notebook in.
 */
object LanSync {
    const val BEACON = "INKSYNC1"
    const val PORT = 8791
    const val DISCOVERY_PORT = 8792
    const val MAX_BUNDLE = 200L * 1024 * 1024

    /** How many wrong codes are allowed before receiving switches itself off. */
    const val MAX_WRONG_CODES = 5

    /** This device's addresses on the network, so the user can see which one the other device uses. */
    fun localAddresses(): List<String> {
        val out = ArrayList<String>()
        runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList().forEach { nic ->
                if (!nic.isUp || nic.isLoopback) return@forEach
                nic.inetAddresses.toList().forEach { a ->
                    if (a is Inet4Address && !a.isLoopbackAddress) a.hostAddress?.let { out.add(it) }
                }
            }
        }
        return out
    }
}

/** The tablet side: sits on a port while the user has receiving switched on, and imports what arrives. */
class SyncReceiver(
    private val store: NotebookStore,
    private val port: Int = LanSync.PORT,
    private val discoveryPort: Int = LanSync.DISCOVERY_PORT,
    private val name: String = "InkSync tablet",
) {
    @Volatile
    var running: Boolean = false
        private set

    /** One line for the screen: what is happening, or what went wrong. */
    @Volatile
    var status: String = "Receiving is off"

    /** The last notebook that arrived, for the screen to take and settle. */
    @Volatile
    var lastImport: NotebookStore.ImportResult? = null

    @Volatile
    var code: String = ""
        private set

    private var server: ServerSocket? = null
    private var beacon: DatagramSocket? = null
    private var wrongCodes = 0

    fun start(newCode: String): Boolean {
        if (running) return true
        code = newCode
        wrongCodes = 0
        val s = runCatching { ServerSocket(port) }.getOrElse {
            status = "Could not open port $port on this Wi-Fi: ${it.message ?: "unknown error"}"
            return false
        }
        server = s
        running = true
        status = "Waiting for a device on this Wi-Fi"
        thread(isDaemon = true) { acceptLoop(s) }
        val b = runCatching { DatagramSocket(discoveryPort) }.getOrNull()
        if (b != null) {
            beacon = b
            thread(isDaemon = true) { discoverLoop(b) }
        }
        return true
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        runCatching { beacon?.close() }
        server = null
        beacon = null
        status = "Receiving is off"
    }

    private fun acceptLoop(s: ServerSocket) {
        while (running) {
            val client = runCatching { s.accept() }.getOrNull() ?: continue
            runCatching { handle(client) }.onFailure {
                status = "A device connected but nothing came through: ${it.message ?: "read error"}"
            }
            runCatching { client.close() }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 30000
        val input = client.getInputStream().buffered()
        val line = readLine(input) ?: return
        val parts = line.trim().split(" ")
        if (parts.size != 4 || parts[0] != LanSync.BEACON || parts[1] != "SEND") {
            reply(client, "ERR That device did not send an InkSync notebook.")
            return
        }
        val length = parts[3].toLongOrNull() ?: -1L
        if (parts[2] != code) {
            // Take the bytes off the wire first, so the sender reads the answer instead of a broken pipe.
            drain(input, length)
            wrongCodes++
            if (wrongCodes >= LanSync.MAX_WRONG_CODES) {
                // Stop and say why *before* the answer goes out: the sender only reads its reply once
                // the state is already settled, so the screen and the sender can never disagree.
                stop()
                // After stop(), so the reason stays on the screen instead of "Receiving is off".
                status = "Stopped after ${LanSync.MAX_WRONG_CODES} wrong codes"
                reply(client, "ERR Too many wrong codes. Receiving stopped - press Start receiving again on the tablet.")
                return
            }
            val left = LanSync.MAX_WRONG_CODES - wrongCodes
            reply(client, "ERR Wrong code. Type the code shown on the tablet. $left ${if (left == 1) "try" else "tries"} left.")
            return
        }
        wrongCodes = 0
        if (length <= 0L || length > LanSync.MAX_BUNDLE) {
            reply(client, "ERR That notebook is too big to receive.")
            return
        }
        val tmp = store.tempFile("incoming")
        try {
            tmp.outputStream().use { out ->
                var left = length
                val buf = ByteArray(64 * 1024)
                while (left > 0) {
                    val read = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (read <= 0) throw IllegalStateException("the notebook stopped halfway")
                    out.write(buf, 0, read)
                    left -= read
                }
            }
            val r = store.importBundle(tmp)
            val nb = r.notebook
            if (nb == null) {
                reply(client, "ERR ${r.error ?: "The notebook could not be read."}")
                return
            }
            lastImport = r
            status = "\"${nb.title}\" arrived"
            reply(client, "OK ${nb.title}")
        } finally {
            tmp.delete()
        }
    }

    private fun discoverLoop(socket: DatagramSocket) {
        val buf = ByteArray(256)
        while (running) {
            val packet = DatagramPacket(buf, buf.size)
            val got = runCatching { socket.receive(packet) }.getOrNull() ?: continue
            val text = String(packet.data, 0, packet.length).trim()
            if (text.startsWith(LanSync.BEACON)) {
                val answer = "${LanSync.BEACON} $name".toByteArray()
                runCatching { socket.send(DatagramPacket(answer, answer.size, packet.address, packet.port)) }
            }
        }
    }

    private fun drain(input: java.io.InputStream, length: Long) {
        if (length <= 0L) return
        runCatching {
            var left = minOf(length, LanSync.MAX_BUNDLE)
            val buf = ByteArray(64 * 1024)
            while (left > 0) {
                val read = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (read <= 0) break
                left -= read
            }
        }
    }

    private fun reply(client: Socket, text: String) {
        runCatching {
            client.getOutputStream().buffered().use { out ->
                out.write((text + "\n").toByteArray())
                out.flush()
            }
        }
    }

    private fun readLine(input: java.io.InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 200) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString()
            sb.append(c.toChar())
        }
        return sb.toString()
    }
}

/** The sending side: find a tablet that has receiving switched on, then hand it one notebook file. */
object SyncClient {

    /** Ask the Wi-Fi who is receiving. An empty list means nothing answered on this network. */
    fun find(timeoutMs: Long = 1500, port: Int = LanSync.DISCOVERY_PORT): List<String> {
        val found = LinkedHashSet<String>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 300
                val probe = "${LanSync.BEACON}?".toByteArray()
                val targets = ArrayList<InetAddress>()
                runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()?.let { targets.add(it) }
                runCatching {
                    java.net.NetworkInterface.getNetworkInterfaces().toList().forEach { nic ->
                        if (!nic.isUp || nic.isLoopback) return@forEach
                        nic.interfaceAddresses.forEach { if (it.broadcast != null) targets.add(it.broadcast) }
                    }
                }
                for (t in targets) {
                    runCatching { socket.send(DatagramPacket(probe, probe.size, t, port)) }
                }
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(256)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    if (runCatching { socket.receive(packet) }.isSuccess) {
                        val text = String(packet.data, 0, packet.length).trim()
                        if (text.startsWith(LanSync.BEACON)) found.add("${packet.address.hostAddress} ${text.removePrefix(LanSync.BEACON).trim()}")
                    }
                }
            }
        }
        return found.toList()
    }

    /** Hand one notebook file to the device at [host]. The reply is the device's own answer. */
    fun send(host: String, code: String, bundle: File, port: Int = LanSync.PORT, timeoutMs: Int = 30000): String {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 6000)
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream().buffered()
            out.write("${LanSync.BEACON} SEND $code ${bundle.length()}\n".toByteArray())
            bundle.inputStream().use { it.copyTo(out) }
            out.flush()
            val reader = socket.getInputStream().bufferedReader()
            return reader.readLine() ?: "ERR The other device closed the connection."
        }
    }
}
