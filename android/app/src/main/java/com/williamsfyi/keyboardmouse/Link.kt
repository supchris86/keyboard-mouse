package com.williamsfyi.keyboardmouse

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * The connection to one computer, kept alive for as long as it is wanted.
 *
 * What makes it steadier than the original app:
 * - Every address the computer has had is tried at once (staggered by a quarter second), so a changed Wi-Fi
 *   address or a trip away from home (Tailscale) doesn't mean a failed connection; the first to answer wins.
 * - If none answers, a quick search finds the computer by name at a new address.
 * - The greeting is read in full ([DataInputStream.readFully]), not hoping it arrives in one piece.
 * - A dead connection is noticed within seconds (the TCP session closing, the computer stopping answering its
 *   Hello, a send failing, or the phone changing network) and made again at once, without a tap.
 * - The UDP socket is made fresh for every connection, so it never stays tied to a network the phone has left.
 */
object Link {
    private const val TAG = "Link"

    enum class Phase { Idle, Connecting, Connected, Reconnecting, NotFound, NeedsPassword }

    data class State(
        val phase: Phase = Phase.Idle,
        val computer: Computer? = null,
        val address: String? = null,
        val greeting: Protocol.Greeting? = null,
        val attempt: Int = 0,
        /** Why the last try failed, in plain words (shown under the computer's name). */
        val problem: String? = null,
    ) {
        val connected get() = phase == Phase.Connected
        val via get() = address?.let { viaOf(it) }
    }

    /** A live connection, by Wi-Fi (TCP + UDP) or Bluetooth. */
    interface Conn {
        /** An IP address, or "bt:" + the Bluetooth address. */
        val address: String
        val greeting: Protocol.Greeting
        val failed: Boolean
        fun send(cmd: String)
        fun close()
        /** Waits until the connection closes; returns why. */
        suspend fun awaitClosed(): String
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var engine: Job? = null
    @Volatile private var session: Conn? = null
    /** Sends happen in order on one thread, never on the screen's. */
    private val sender = Executors.newSingleThreadExecutor { r -> Thread(r, "km-send").apply { priority = Thread.MAX_PRIORITY } }.asCoroutineDispatcher()
    private val outbox = Channel<String>(Channel.UNLIMITED)
    /** Poked to drop the connection and make it again (the phone changed network). */
    private val poke = Channel<Unit>(Channel.CONFLATED)
    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
        scope.launch(sender) { for (c in outbox) session?.send(c) }
        val cm = app.getSystemService(ConnectivityManager::class.java)
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null
            override fun onAvailable(network: Network) {
                if (current != null && current != network) { Log.i(TAG, "network changed"); poke.trySend(Unit) }
                current = network
            }
            override fun onLost(network: Network) { if (network == current) { current = null; poke.trySend(Unit) } }
        })
    }

    /** Connects to [c] and keeps it connected until [disconnect] or another computer is chosen. */
    fun connect(c: Computer) {
        if (engine?.isActive == true && _state.value.computer?.id == c.id && _state.value.phase != Phase.NeedsPassword) return
        engine?.cancel()
        Prefs.update { it.copy(lastComputer = c.id) }
        _state.value = State(Phase.Connecting, c)
        engine = scope.launch { loop(c) }
    }

    /** Try again now (after the local network permission is granted, say). */
    fun retryNow() { poke.trySend(Unit) }

    @Volatile private var lastProblem: String? = null
    fun noteProblem(p: String) { lastProblem = p }

    /** Over Bluetooth, text goes in smaller pieces. */
    fun sendText(text: String) = sendAll(Protocol.text(text, if (_state.value.via == "Bluetooth") 150 else 994))

    fun disconnect() {
        engine?.cancel(); engine = null
        session?.close(); session = null
        _state.value = State()
    }

    /** Sends a command (dropped when not connected: input that arrives later would be a surprise). */
    fun send(cmd: String) { if (session != null) outbox.trySend(cmd) }
    fun sendAll(cmds: List<String>) = cmds.forEach { send(it) }

    /** The speeds from Settings, sent after connecting and whenever they change. */
    fun sendSpeeds() {
        val s = Prefs.now
        val g = _state.value.greeting ?: return
        send(Protocol.trackSpeed(if (!s.acceleration && g.version >= Protocol.FRAMED_FROM) 0 else s.trackSpeed))
        send(Protocol.scrollSpeed(s.scrollSpeed))
    }

    private suspend fun loop(c: Computer) {
        var failures = 0
        var handover: Conn? = null
        while (scopeActive()) {
            val cur = Computers.get(c.id) ?: c
            val s = handover ?: openAny(cur)
            handover = null
            if (s == null) {
                failures++
                _state.value = _state.value.copy(phase = if (failures >= 2) Phase.NotFound else Phase.Reconnecting, attempt = failures, problem = lastProblem)
                // Quick at first, then every few seconds; a poke (network change) tries again at once.
                withTimeoutOrNull(minOf(1000L * failures, 5000L)) { poke.receive() }
                continue
            }
            if (s.greeting.needsPassword) {
                s.close()
                _state.value = State(Phase.NeedsPassword, cur, s.address, s.greeting)
                return
            }
            failures = 0
            session = s
            NowPlaying.reset()
            Computers.connected(cur, s.address, s.greeting)
            _state.value = State(Phase.Connected, Computers.get(cur.id) ?: cur, s.address, s.greeting)
            sendSpeeds()
            if (!s.address.startsWith("bt:") && s.greeting.version >= Protocol.PRECISE_FROM) send(Protocol.STATUS_REQUEST)
            val (why, better) = watch(s, cur)
            Log.i(TAG, "connection to ${s.address} ended: $why")
            session = null
            s.close()
            handover = better
            if (better == null) _state.value = _state.value.copy(phase = Phase.Reconnecting, attempt = 0)
        }
    }

    /**
     * Wi-Fi first (every address, then a search by name); Bluetooth if Wi-Fi can't reach it. "Connect by" in
     * Settings can leave out either.
     */
    private suspend fun openAny(cur: Computer): Conn? {
        val by = Prefs.now.connectBy
        if (by.wifi) {
            val hasIp = (cur.allAddresses.isNotEmpty() || Discovery.seen.value.values.any { Computer.idFor(it.name) == cur.id })
            if (hasIp) open(cur)?.let { return it }
            val found = Discovery.quickScan(if (hasIp || cur.ble == null || !by.bluetooth) 2000 else 800).values.filter { Computer.idFor(it.name) == cur.id }.map { it.address }
            if (found.isNotEmpty()) open(cur, found)?.let { return it }
        }
        if (!by.bluetooth) return null
        if (cur.ble == null) { if (!by.wifi) noteProblem("Not found by Bluetooth yet (open the computer list nearby)"); return null }
        return Bluetooth.open(cur.ble)
    }

    private suspend fun scopeActive() = kotlin.coroutines.coroutineContext.isActive

    /**
     * Tries every address together (each a quarter second after the last); the first full greeting wins and is
     * returned at once, without waiting for the slower tries, which are stopped (and closed if they got through).
     */
    private suspend fun open(c: Computer, extra: List<String> = emptyList()): Conn? {
        val recentlySeen = Discovery.seen.value.values.filter { Computer.idFor(it.name) == c.id }.sortedByDescending { it.at }.map { it.address }
        val candidates = (extra + c.addresses + recentlySeen + c.manual).distinct()
        if (candidates.isEmpty()) return null
        val opened = java.util.Collections.synchronizedList(mutableListOf<Session>())
        val tries = candidates.mapIndexed { i, a -> scope.async { delay(250L * i); Session.open(a)?.also { opened += it } } }
        val pending = tries.toMutableList()
        var winner: Session? = null
        var returned = false
        try {
            while (pending.isNotEmpty() && winner == null) {
                val (done, result) = select<Pair<Deferred<Session?>, Session?>> { pending.forEach { d -> d.onAwait { d to it } } }
                pending.remove(done)
                winner = result
            }
            returned = true
            return winner
        } finally {
            pending.forEach { it.cancel() }
            // Late arrivals close themselves (Session.open checks it was wanted); close any that already got through.
            synchronized(opened) { opened.filter { it !== winner || !returned }.forEach { it.close() } }
        }
    }

    /**
     * Waits until the connection dies; returns why, and — when a Bluetooth connection finds Wi-Fi working again —
     * the Wi-Fi connection to carry on with.
     */
    private suspend fun watch(s: Conn, c: Computer): Pair<String, Conn?> = coroutineScope {
        val bluetooth = s.address.startsWith("bt:")
        var better: Conn? = null
        val closed = async(Dispatchers.IO) { s.awaitClosed() }
        val heartbeat = async {
            if (bluetooth) {
                // On Bluetooth: keep trying Wi-Fi (every 20 s, or at once when the phone joins a network) and move
                // back to it as soon as it answers.
                while (isActive) {
                    withTimeoutOrNull(20_000) { poke.receive() }
                    if (s.failed) return@async "a Bluetooth write failed"
                    if (!Prefs.now.connectBy.bluetooth) return@async "Bluetooth turned off in Settings"
                    val cur = Computers.get(c.id) ?: c
                    if (Prefs.now.connectBy.wifi && cur.allAddresses.isNotEmpty()) open(cur)?.let { better = it; return@async "Wi-Fi is back" }
                }
                return@async "cancelled"
            }
            // A Hello straight to the computer every 2 s. Once it has answered one, 7 s of silence means it's gone
            // (asleep, off the network, its server quit) even if the TCP session hasn't noticed.
            val started = System.currentTimeMillis()
            var answered = false
            while (isActive) {
                Discovery.ping(s.address)
                delay(2000)
                val last = Discovery.lastAnswer(s.address)
                if (last >= started) answered = true
                if (answered && System.currentTimeMillis() - last > 7000) return@async "stopped answering"
                if (s.failed) return@async "a send failed"
                if (!Prefs.now.connectBy.wifi) return@async "Wi-Fi turned off in Settings"
            }
            "cancelled"
        }
        val poked = async { if (bluetooth) kotlinx.coroutines.awaitCancellation() else { poke.receive(); "network changed" } }
        val why = select {
            closed.onAwait { it }
            heartbeat.onAwait { it }
            poked.onAwait { it }
        }
        // Closing ends the blocking read, so nothing is left waiting.
        s.close()
        closed.cancel(); heartbeat.cancel(); poked.cancel()
        why to better
    }

    /** A failed try in plain words. */
    private fun describe(e: Exception): String = when {
        e is SecurityException || e.message?.contains("EPERM") == true || e.message?.contains("Operation not permitted") == true ->
            "Local network access is off for this app"
        e is java.net.SocketTimeoutException -> "No answer (is the computer on and Remote Mouse running?)"
        e is java.net.ConnectException && e.message?.contains("ECONNREFUSED") == true -> "Remote Mouse isn't running on it"
        e is java.net.UnknownHostException -> "Can't find that name"
        e is java.net.NoRouteToHostException || e.message?.contains("EHOSTUNREACH") == true || e.message?.contains("ENETUNREACH") == true -> "Not on this network"
        e is java.io.EOFException || e is IllegalStateException -> "It answered, but not like Remote Mouse does"
        else -> e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
    }

    /** One open connection. */
    private class Session(override val address: String, private val socket: Socket, override val greeting: Protocol.Greeting) : Conn {
        private val out: OutputStream = socket.getOutputStream()
        private val target = InetSocketAddress(socket.inetAddress, Protocol.PORT)
        private var udp: DatagramSocket? = null
        private var chunk = 0
        private var lastFrame = 0L
        @Volatile override var failed = false

        override fun send(cmd: String) {
            if (failed) return
            try {
                if (greeting.version < Protocol.UDP_FROM) {
                    out.write(cmd.toByteArray(Charsets.UTF_8)); out.flush(); return
                }
                var payload = cmd.toByteArray(Charsets.UTF_8)
                if (greeting.version >= Protocol.FRAMED_FROM) {
                    val now = System.currentTimeMillis()
                    val interval = if (chunk == 0 || greeting.version < Protocol.PRECISE_FROM) 0f else (now - lastFrame) / 1000f
                    lastFrame = now
                    payload = Protocol.frame(payload, chunk, interval, now)
                    chunk++
                }
                val p = DatagramPacket(payload, payload.size, target)
                try {
                    (udp ?: DatagramSocket().also { udp = it }).send(p)
                } catch (e: Exception) {
                    // One fresh socket and one more try, then the connection is made again.
                    runCatching { udp?.close() }
                    udp = DatagramSocket().also { it.send(p) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "send failed", e)
                failed = true
            }
        }

        /** Reads (and ignores) whatever the server pushes, until the session closes. */
        fun readUntilClosed(): String {
            return try {
                socket.soTimeout = 0
                val buf = ByteArray(2048)
                while (true) { if (socket.getInputStream().read(buf) < 0) return "the computer closed the connection" }
                @Suppress("UNREACHABLE_CODE") ""
            } catch (e: Exception) { "connection lost (${e.javaClass.simpleName})" }
        }

        override suspend fun awaitClosed(): String = withContext(Dispatchers.IO) { readUntilClosed() }

        override fun close() {
            runCatching { socket.close() }
            runCatching { udp?.close() }
        }

        companion object {
            /** Opens the TCP session and reads the greeting in full; null if [address] doesn't answer properly. */
            suspend fun open(address: String): Session? = withContext(Dispatchers.IO) {
                val socket = Socket()
                try {
                    val ip = InetAddress.getByName(address)
                    socket.tcpNoDelay = true
                    socket.keepAlive = true
                    socket.soTimeout = 3000
                    socket.connect(InetSocketAddress(ip, Protocol.PORT), 2500)
                    val input = DataInputStream(socket.getInputStream())
                    val head = ByteArray(6)
                    input.readFully(head)
                    if (String(head, 0, 3, Charsets.UTF_8) != "SIN") error("not a Remote Mouse server")
                    val len = String(head, 3, 3, Charsets.UTF_8).trim().toInt()
                    val body = ByteArray(len).also { input.readFully(it) }
                    val greeting = Protocol.parseGreeting(String(body, Charsets.UTF_8)) ?: error("odd greeting")
                    if (!isActive) { socket.close(); return@withContext null }
                    Session(ip.hostAddress ?: address, socket, greeting)
                } catch (e: Exception) {
                    runCatching { socket.close() }
                    lastProblem = describe(e)
                    Log.i(TAG, "$address: $lastProblem", e)
                    null
                }
            }
        }
    }
}
