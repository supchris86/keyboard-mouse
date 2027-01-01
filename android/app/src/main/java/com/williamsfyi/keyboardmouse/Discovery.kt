package com.williamsfyi.keyboardmouse

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/**
 * Finding computers. Remote Mouse servers answer a "Hello" on UDP 1978 with their name, sent to UDP 2008.
 *
 * The original app sent its Hello to one broadcast address worked out from the Wi-Fi, so computers on another
 * subnet, behind a second router, or on Tailscale never answered. Here every Hello goes to the plain broadcast
 * address, to the broadcast address of every network the phone is on, and straight to every address a saved
 * computer has ever had (which is what reaches it over Tailscale, where broadcasts don't travel). The same
 * straight Hello, every two seconds, is also how a live connection checks its computer is still there.
 */
object Discovery {
    private const val TAG = "Discovery"

    /** A computer that answered: its name, where from, and when. */
    data class Seen(val name: String, val address: String, val at: Long)

    private val _seen = MutableStateFlow<Map<String, Seen>>(emptyMap())
    /** Answers by address. */
    val seen: StateFlow<Map<String, Seen>> = _seen

    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: DatagramSocket? = null
    private var listener: Job? = null
    private var scanner: Job? = null
    private var scanners = 0
    private lateinit var app: Context
    private var lock: WifiManager.MulticastLock? = null

    fun init(context: Context) {
        app = context.applicationContext
        ensureSocket()
    }

    @Synchronized
    private fun ensureSocket(): DatagramSocket? {
        socket?.takeIf { !it.isClosed }?.let { return it }
        val s = runCatching {
            DatagramSocket(null as java.net.SocketAddress?).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(Protocol.BEACON_PORT))
            }
        }.onFailure {
            Log.w(TAG, "port ${Protocol.BEACON_PORT} is busy", it)
            _problem.value = "Another app (perhaps the original Remote Mouse) is using the port computers answer on. Close it to find computers automatically; you can still add one by address."
        }.getOrNull() ?: return null
        _problem.value = null
        socket = s
        listener = scope.launch {
            val buf = ByteArray(1024)
            while (isActive && !s.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (e: Exception) { break }
                val name = Protocol.parseBeacon(p.data, p.length) ?: continue
                val from = p.address.hostAddress ?: continue
                val now = System.currentTimeMillis()
                _seen.value = _seen.value + (from to Seen(name, from, now))
                Computers.all.value.firstOrNull { it.id == Computer.idFor(name) }?.let { Computers.seenAt(it.id, from) }
            }
        }
        return s
    }

    /** Sends one Hello straight to an address (or name, such as a Tailscale MagicDNS name). */
    fun ping(address: String) {
        scope.launch { sendHello(runCatching { InetAddress.getByName(address) }.getOrNull() ?: return@launch) }
    }

    private fun sendHello(to: InetAddress) {
        val s = ensureSocket() ?: return
        runCatching { s.send(DatagramPacket(Protocol.HELLO, Protocol.HELLO.size, to, Protocol.PORT)) }
    }

    /** Every broadcast address of every network the phone is on, plus the plain one. */
    fun broadcastAddresses(): List<InetAddress> {
        val out = mutableListOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }
                .filter { it.address is Inet4Address }
                .mapNotNullTo(out) { it.broadcast }
        }
        return out.distinctBy { it.hostAddress }
    }

    /** One round of Hellos: every broadcast address and every saved computer's every address. */
    fun helloEverywhere() {
        scope.launch {
            broadcastAddresses().forEach { sendHello(it) }
            Computers.all.value.flatMap { it.allAddresses }.distinct().forEach { a ->
                runCatching { InetAddress.getByName(a) }.getOrNull()?.let { sendHello(it) }
            }
        }
    }

    /** Keeps looking while something (the computer list) wants it; call [stopScan] as many times. */
    @Synchronized
    fun startScan() {
        scanners++
        if (scanner?.isActive == true) return
        lock = runCatching {
            (app.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("KeyboardMouse").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        scanner = scope.launch {
            while (isActive) { helloEverywhere(); delay(1500) }
        }
    }

    @Synchronized
    fun stopScan() {
        scanners = (scanners - 1).coerceAtLeast(0)
        if (scanners > 0) return
        scanner?.cancel(); scanner = null
        runCatching { lock?.release() }; lock = null
    }

    /** A short search (when a computer's known addresses all failed): Hellos for [ms], then what answered. */
    suspend fun quickScan(ms: Long = 2000): Map<String, Seen> {
        val start = System.currentTimeMillis()
        val l = runCatching {
            (app.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("KeyboardMouseQuick").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        try {
            while (System.currentTimeMillis() - start < ms) { helloEverywhere(); delay(400) }
        } finally { runCatching { l?.release() } }
        return _seen.value.filterValues { it.at >= start }
    }

    /** When [address] last answered a Hello (0 if never). */
    fun lastAnswer(address: String): Long = _seen.value[address]?.at ?: 0L

    /** Computers found that aren't saved yet, newest first, one per name. */
    fun unsaved(within: Long = 15_000): List<Seen> {
        val saved = Computers.all.value.map { it.id }.toSet()
        val now = System.currentTimeMillis()
        // One per name (its newest address), in a steady order by name, so the list doesn't jump about as answers arrive.
        return _seen.value.values.filter { now - it.at < within && Computer.idFor(it.name) !in saved }
            .sortedByDescending { it.at }.distinctBy { Computer.idFor(it.name) }
            .sortedBy { it.name.lowercase() }
    }

    /** Wake on LAN: the magic packet to every broadcast address and the computer's last addresses. */
    fun wake(c: Computer) {
        val mac = c.mac ?: return
        scope.launch {
            val packet = Protocol.magicPacket(mac)
            runCatching {
                DatagramSocket().use { s ->
                    s.broadcast = true
                    val targets = broadcastAddresses() + c.allAddresses.mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
                    repeat(3) {
                        targets.forEach { t -> runCatching { s.send(DatagramPacket(packet, packet.size, t, Protocol.WAKE_PORT)) } }
                        delay(300)
                    }
                }
            }
        }
    }
}
