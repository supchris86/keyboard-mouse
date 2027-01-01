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

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var engine: Job? = null
    @Volatile private var session: Session? = null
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
        while (scopeActive()) {
            val cur = Computers.get(c.id) ?: c
            val s = open(cur) ?: run {
                // None of its addresses answered: look for it by name at a new address.
                val found = Discovery.quickScan(2000).values.filter { Computer.idFor(it.name) == cur.id }.map { it.address }
                if (found.isNotEmpty()) open(cur, found) else null
            }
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
            Computers.connected(cur, s.address, s.greeting)
            _state.value = State(Phase.Connected, Computers.get(cur.id) ?: cur, s.address, s.greeting)
            sendSpeeds()
            val why = watch(s)
            Log.i(TAG, "connection to ${s.address} ended: $why")
            session = null
            s.close()
            _state.value = _state.value.copy(phase = Phase.Reconnecting, attempt = 0)
        }
    }

    private suspend fun scopeActive() = kotlin.coroutines.coroutineContext.isActive

    /**
     * Tries every address together (each a quarter second after the last); the first full greeting wins and is
     * returned at once, without waiting for the slower tries, which are stopped (and closed if they got through).
     */
    private suspend fun open(c: Computer, extra: List<String> = emptyList()): Session? {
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

    /** Waits until the connection dies; returns why. */
    private suspend fun watch(s: Session): String = coroutineScope {
        val closed = async(Dispatchers.IO) { s.readUntilClosed() }
        val heartbeat = async {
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
            }
            "cancelled"
        }
        val poked = async { poke.receive(); "network changed" }
        val why = select {
            closed.onAwait { it }
            heartbeat.onAwait { it }
            poked.onAwait { it }
        }
        // Closing the socket ends the blocking read, so nothing is left waiting.
        s.close()
        closed.cancel(); heartbeat.cancel(); poked.cancel()
        why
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
    private class Session(val address: String, private val socket: Socket, val greeting: Protocol.Greeting) {
        private val out: OutputStream = socket.getOutputStream()
        private val target = InetSocketAddress(socket.inetAddress, Protocol.PORT)
        private var udp: DatagramSocket? = null
        private var chunk = 0
        private var lastFrame = 0L
        @Volatile var failed = false

        fun send(cmd: String) {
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

        fun close() {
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
