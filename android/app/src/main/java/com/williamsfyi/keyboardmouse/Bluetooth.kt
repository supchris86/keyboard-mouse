package com.williamsfyi.keyboardmouse

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Remote Mouse computers over Bluetooth Low Energy: finding them (they advertise the Remote Mouse service with
 * the computer's name) and connecting. A computer known by both Wi-Fi and Bluetooth uses Wi-Fi and falls back to
 * Bluetooth when Wi-Fi can't reach it.
 */
@SuppressLint("MissingPermission") // every call is behind granted()
object Bluetooth {
    private const val TAG = "Bluetooth"

    /**
     * A Bluetooth device that may be a Remote Mouse computer. [confirmed]: it advertises the Remote Mouse service;
     * otherwise its name matches a computer found on Wi-Fi (or saved), or it's paired with the phone under that name,
     * and connecting finds out whether its Remote Mouse speaks Bluetooth.
     */
    data class Found(val name: String, val mac: String, val rssi: Int, val at: Long, val confirmed: Boolean = true, val paired: Boolean = false)

    private val _found = MutableStateFlow<Map<String, Found>>(emptyMap())
    val found: StateFlow<Map<String, Found>> = _found

    private lateinit var app: Context
    private var scanning = 0
    private var callback: ScanCallback? = null

    fun init(context: Context) { app = context.applicationContext }

    /** Android 12+: Nearby devices (scan and connect); before that, location for scanning. */
    fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun granted(): Boolean = permissions().all { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun adapter() = app.getSystemService(BluetoothManager::class.java)?.adapter

    fun isOn(): Boolean = adapter()?.isEnabled == true

    /**
     * Scans while something (the computer list) wants it. No filter in the radio: some computers put the Remote
     * Mouse service only in the scan response, or advertise just their name, and a filtered scan misses them.
     * Results are sorted out here instead, and paired computers (which often stop advertising) are added too.
     */
    @Synchronized
    fun startScan() {
        scanning++
        if (callback != null || !granted() || !isOn()) return
        addPaired()
        val scanner = adapter()?.bluetoothLeScanner ?: return
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) = seen(r)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { seen(it) }
            override fun onScanFailed(errorCode: Int) { Log.w(TAG, "scan failed $errorCode") }
        }
        runCatching {
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).apply {
                if (Build.VERSION.SDK_INT >= 26) setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
            }.build()
            scanner.startScan(null, settings, cb)
            callback = cb
        }.onFailure {
            // Some phones refuse extended advertising settings: scan the plain way.
            runCatching { scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb); callback = cb }
                .onFailure { e -> Log.w(TAG, "can't scan", e) }
        }
    }

    @Synchronized
    fun stopScan() {
        scanning = (scanning - 1).coerceAtLeast(0)
        if (scanning > 0) return
        callback?.let { cb -> runCatching { adapter()?.bluetoothLeScanner?.stopScan(cb) } }
        callback = null
    }

    /** Scans again (after the permission is granted, or Bluetooth turned on). */
    @Synchronized
    fun restartScan() {
        if (scanning == 0) return
        callback?.let { cb -> runCatching { adapter()?.bluetoothLeScanner?.stopScan(cb) } }
        callback = null
        scanning--
        startScan()
    }

    /** Names of computers this phone knows: saved ones and ones answering on Wi-Fi right now. */
    private fun knownIds(): Set<String> =
        Computers.all.value.map { it.id }.toSet() + Discovery.seen.value.values.map { Computer.idFor(it.name) }

    /** Paired devices named like a known computer: they may not advertise while paired, but can still be reached. */
    private fun addPaired() {
        val known = knownIds()
        val now = System.currentTimeMillis()
        runCatching { adapter()?.bondedDevices.orEmpty() }.getOrDefault(emptySet()).forEach { d ->
            val name = runCatching { d.name }.getOrNull() ?: return@forEach
            if (d.type == BluetoothDevice.DEVICE_TYPE_CLASSIC) return@forEach
            if (Computer.idFor(name) !in known) return@forEach
            val old = _found.value[d.address]
            _found.value = _found.value + (d.address to (old?.copy(paired = true, at = now) ?: Found(name, d.address, -70, now, confirmed = false, paired = true)))
        }
    }

    private fun seen(r: ScanResult) {
        val rec = r.scanRecord
        val name = rec?.deviceName ?: runCatching { r.device.name }.getOrNull() ?: return
        val mac = r.device.address
        val service = ParcelUuid(Protocol.BLE_SERVICE)
        val confirmed = rec?.serviceUuids?.contains(service) == true ||
            (Build.VERSION.SDK_INT >= 29 && rec?.serviceSolicitationUuids?.contains(service) == true) ||
            rec?.serviceData?.containsKey(service) == true
        val old = _found.value[mac]
        if (!confirmed && old?.confirmed != true && Computer.idFor(name) !in knownIds()) return
        _found.value = _found.value + (mac to Found(name, mac, r.rssi, System.currentTimeMillis(),
            confirmed = confirmed || old?.confirmed == true, paired = old?.paired == true || r.device.bondState == BluetoothDevice.BOND_BONDED))
        // A saved computer with the same name: remember it can be reached by Bluetooth too.
        Computers.get(Computer.idFor(name))?.let { if (it.ble != mac && (confirmed || it.ble == null)) Computers.save(it.copy(ble = mac)) }
    }

    /** Marks [mac] as a real Remote Mouse computer (it answered over Bluetooth). */
    fun confirmed(mac: String) {
        _found.value[mac]?.let { _found.value = _found.value + (mac to it.copy(confirmed = true)) }
    }

    /** Computers found by Bluetooth that aren't saved yet (with either their name or this Bluetooth address). */
    fun unsaved(within: Long = 20_000): List<Found> {
        val now = System.currentTimeMillis()
        val saved = Computers.all.value
        return _found.value.values.filter { f ->
            now - f.at < within && saved.none { it.ble == f.mac || it.id == Computer.idFor(f.name) }
        }.sortedBy { it.name.lowercase() }
    }

    fun lastSeen(mac: String?): Long = mac?.let { _found.value[it]?.at } ?: 0L

    /**
     * Opens a Bluetooth connection to [mac] and reads the greeting. Tries up to three times (Android's Bluetooth
     * often fails a first connection with a generic error, "133"), refreshing its cached view of the device on
     * the later tries; null if it doesn't work.
     */
    suspend fun open(mac: String): Link.Conn? {
        if (!granted() || !isOn()) { Link.noteProblem(if (!isOn()) "Bluetooth is off" else "Nearby devices permission is off"); return null }
        val device = runCatching { adapter()?.getRemoteDevice(mac) }.getOrNull() ?: return null
        var problem: String? = null
        for (attempt in 0 until 3) {
            val s = BleConn(app, device, refresh = attempt > 0)
            val ok = withTimeoutOrNull(10_000) { s.start() } ?: false
            if (ok) { confirmed(mac); return s }
            problem = s.problem ?: "No answer by Bluetooth"
            s.close()
            if (s.notRemoteMouse) break
            kotlinx.coroutines.delay(400L * (attempt + 1))
        }
        Link.noteProblem(problem ?: "No answer by Bluetooth")
        return null
    }

    /** One Bluetooth connection: writes one at a time (each waits for the last to be taken), pointer moves added together while waiting. */
    private class BleConn(private val context: Context, private val device: BluetoothDevice, private val refresh: Boolean) : Link.Conn {
        override val address = "bt:" + device.address
        override lateinit var greeting: Protocol.Greeting
        private var key = ""
        @Volatile override var failed = false
        var problem: String? = null
        /** It connected but has no Remote Mouse service: no point trying again. */
        var notRemoteMouse = false
        /** The most one write can carry: 20 bytes until a bigger MTU is agreed. */
        @Volatile private var chunk = 20
        private val greetingBuf = StringBuilder()
        private var mtuAsked = false

        private var gatt: BluetoothGatt? = null
        private var char: BluetoothGattCharacteristic? = null
        private val ready = CompletableDeferred<Boolean>()
        private val closed = CompletableDeferred<String>()
        private var writeDone = CompletableDeferred<Unit>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val queue = ArrayDeque<String>()
        private val wake = Channel<Unit>(Channel.CONFLATED)
        @Volatile private var discovering = false

        private val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (refresh) refreshCache(g)
                    // Older chips don't take a bigger MTU and never answer: carry on with 20-byte writes after a second.
                    mtuAsked = runCatching { g.requestMtu(Protocol.BLE_MTU) }.getOrDefault(false)
                    scope.launch {
                        kotlinx.coroutines.delay(if (mtuAsked) 1500 else 0)
                        if (!discovering) { discovering = true; g.discoverServices() }
                    }
                }
                else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!ready.isCompleted) { problem = "Couldn't connect by Bluetooth (status $status)"; ready.complete(false) }
                    closed.complete("Bluetooth disconnected")
                }
            }
            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) chunk = (mtu - 3).coerceIn(20, 512)
                runCatching { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
                if (!discovering) { discovering = true; g.discoverServices() }
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val service = g.getService(Protocol.BLE_SERVICE)
                // Some server versions use another characteristic in the same service: take the one that can be written to.
                val c = service?.getCharacteristic(Protocol.BLE_CHAR)
                    ?: service?.characteristics?.firstOrNull { it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 }
                if (c == null) {
                    problem = if (status != BluetoothGatt.GATT_SUCCESS) "Bluetooth couldn't read the computer's services" else "Its Bluetooth doesn't offer Remote Mouse (turn on Bluetooth in Remote Mouse on the computer)"
                    notRemoteMouse = status == BluetoothGatt.GATT_SUCCESS
                    ready.complete(false); return
                }
                char = c
                // Answers come back on this characteristic (or another in the service that notifies).
                val listen = if (c.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) c
                    else service.characteristics.firstOrNull { it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 } ?: c
                g.setCharacteristicNotification(listen, true)
                val d = listen.getDescriptor(Protocol.BLE_CCCD)
                if (d == null) { write(Protocol.BLE_HELLO.toByteArray()); return }
                val value = if (listen.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                val started = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, value) == BluetoothGatt.GATT_SUCCESS
                    else @Suppress("DEPRECATION") run { d.value = value; g.writeDescriptor(d) }
                if (!started) write(Protocol.BLE_HELLO.toByteArray())
            }
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
                write(Protocol.BLE_HELLO.toByteArray())
            }
            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                writeDone.complete(Unit)
            }
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = received(value)
            @Deprecated("Android 12 and earlier")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION") c.value?.let { received(it) }
            }
        }

        /** The greeting can arrive in several pieces when the packets are small: gather them until it's complete. */
        private fun received(value: ByteArray) {
            if (ready.isCompleted) return
            val text = String(value, Charsets.UTF_8)
            if (text.startsWith("SIN")) greetingBuf.setLength(0)
            if (greetingBuf.isEmpty() && !text.startsWith("SIN")) return
            greetingBuf.append(text)
            val all = greetingBuf.toString()
            val len = all.takeIf { it.length >= 6 }?.substring(3, 6)?.trim()?.toIntOrNull()
            if (len != null && all.toByteArray(Charsets.UTF_8).size < 6 + len) return // more to come
            val parsed = Protocol.parseBleGreeting(all)
            if (parsed == null) { problem = "It answered, but not like Remote Mouse does"; ready.complete(false); return }
            greeting = parsed.first; key = parsed.second
            ready.complete(true)
        }

        /** Android caches a device's services; a stale cache after a server update hides the Remote Mouse service. */
        private fun refreshCache(g: BluetoothGatt) {
            runCatching { g.javaClass.getMethod("refresh").invoke(g) }
        }

        suspend fun start(): Boolean {
            gatt = if (Build.VERSION.SDK_INT >= 26) device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE) else device.connectGatt(context, false, cb)
            val ok = ready.await()
            if (ok) scope.launch { pump() }
            return ok
        }

        private fun write(bytes: ByteArray): Boolean {
            val g = gatt ?: return false
            val c = char ?: return false
            val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            return if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, bytes, type) == BluetoothGatt.GATT_SUCCESS
            else @Suppress("DEPRECATION") run { c.writeType = type; c.value = bytes; g.writeCharacteristic(c) }
        }

        override fun send(cmd: String) {
            synchronized(queue) {
                // Bluetooth is slower than Wi-Fi: a move waiting to go absorbs the next one instead of queueing behind it.
                val m = Protocol.moveOf(cmd)
                val last = queue.lastOrNull()?.let { Protocol.moveOf(it) }
                if (m != null && last != null) {
                    queue.removeLast()
                    val dx = m.first + last.first; val dy = m.second + last.second
                    queue.addLast(if (greeting.version >= Protocol.PRECISE_FROM) Protocol.movePrecise(dx, dy) else Protocol.move(dx.toInt(), dy.toInt()))
                } else queue.addLast(cmd)
            }
            wake.trySend(Unit)
        }

        private suspend fun pump() {
            while (!closed.isCompleted) {
                val next = synchronized(queue) { queue.removeFirstOrNull() }
                if (next == null) { wake.receive(); continue }
                var payload = next.toByteArray(Charsets.UTF_8)
                if (greeting.version >= Protocol.FRAMED_FROM) payload = Protocol.frameBle(payload, key)
                // Split into pieces the link can carry (20 bytes on older Bluetooth).
                var at = 0
                while (at < payload.size) {
                    val piece = payload.copyOfRange(at, minOf(payload.size, at + chunk))
                    at += piece.size
                    writeDone = CompletableDeferred()
                    if (!write(piece)) {
                        // Busy: try once more a moment later, then give up on the connection.
                        kotlinx.coroutines.delay(30)
                        writeDone = CompletableDeferred()
                        if (!write(piece)) { failed = true; closed.complete("a Bluetooth write failed"); return }
                    }
                    withTimeoutOrNull(600) { writeDone.await() }
                }
            }
        }

        override suspend fun awaitClosed(): String = closed.await()

        override fun close() {
            closed.complete("closed")
            scope.cancel()
            runCatching { gatt?.disconnect() }
            runCatching { gatt?.close() }
            gatt = null
        }
    }
}
