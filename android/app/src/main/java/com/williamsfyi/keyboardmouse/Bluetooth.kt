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
import android.bluetooth.le.ScanFilter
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

    data class Found(val name: String, val mac: String, val rssi: Int, val at: Long)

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

    /** Scans while something (the computer list) wants it. */
    @Synchronized
    fun startScan() {
        scanning++
        if (callback != null || !granted() || !isOn()) return
        val scanner = adapter()?.bluetoothLeScanner ?: return
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) = seen(r)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { seen(it) }
            override fun onScanFailed(errorCode: Int) { Log.w(TAG, "scan failed $errorCode") }
        }
        runCatching {
            scanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(Protocol.BLE_SERVICE)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb,
            )
            callback = cb
        }.onFailure { Log.w(TAG, "can't scan", it) }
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

    private fun seen(r: ScanResult) {
        val name = r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull() ?: return
        val mac = r.device.address
        _found.value = _found.value + (mac to Found(name, mac, r.rssi, System.currentTimeMillis()))
        // A saved computer with the same name: remember it can be reached by Bluetooth too.
        Computers.get(Computer.idFor(name))?.let { if (it.ble != mac) Computers.save(it.copy(ble = mac)) }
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

    /** Opens a Bluetooth connection to [mac] and reads the greeting; null if it doesn't work within 12 s. */
    suspend fun open(mac: String): Link.Conn? {
        if (!granted() || !isOn()) { Link.noteProblem(if (!isOn()) "Bluetooth is off" else "Nearby devices permission is off"); return null }
        val device = runCatching { adapter()?.getRemoteDevice(mac) }.getOrNull() ?: return null
        val s = BleConn(app, device)
        val ok = withTimeoutOrNull(12_000) { s.start() } ?: false
        if (!ok) { s.close(); Link.noteProblem(s.problem ?: "No answer by Bluetooth"); return null }
        return s
    }

    /** One Bluetooth connection: writes one at a time (each waits for the last to be taken), pointer moves added together while waiting. */
    private class BleConn(private val context: Context, private val device: BluetoothDevice) : Link.Conn {
        override val address = "bt:" + device.address
        override lateinit var greeting: Protocol.Greeting
        private var key = ""
        @Volatile override var failed = false
        var problem: String? = null

        private var gatt: BluetoothGatt? = null
        private var char: BluetoothGattCharacteristic? = null
        private val ready = CompletableDeferred<Boolean>()
        private val closed = CompletableDeferred<String>()
        private var writeDone = CompletableDeferred<Unit>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val queue = ArrayDeque<String>()
        private val wake = Channel<Unit>(Channel.CONFLATED)

        private val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) g.requestMtu(Protocol.BLE_MTU)
                else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!ready.isCompleted) { problem = "Couldn't connect by Bluetooth (status $status)"; ready.complete(false) }
                    closed.complete("Bluetooth disconnected")
                }
            }
            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                runCatching { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
                g.discoverServices()
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val c = g.getService(Protocol.BLE_SERVICE)?.getCharacteristic(Protocol.BLE_CHAR)
                if (c == null) { problem = "That device isn't running Remote Mouse"; ready.complete(false); return }
                char = c
                g.setCharacteristicNotification(c, true)
                val d = c.getDescriptor(Protocol.BLE_CCCD)
                if (d == null) { write(Protocol.BLE_HELLO.toByteArray()); return }
                if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                else @Suppress("DEPRECATION") run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }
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

        private fun received(value: ByteArray) {
            val text = String(value, Charsets.UTF_8)
            if (text.startsWith("SIN") && !ready.isCompleted) {
                val parsed = Protocol.parseBleGreeting(text)
                if (parsed == null) { problem = "It answered, but not like Remote Mouse does"; ready.complete(false); return }
                greeting = parsed.first; key = parsed.second
                ready.complete(true)
            }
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
                writeDone = CompletableDeferred()
                if (!write(payload)) {
                    // Busy: try once more a moment later, then give up on the connection.
                    kotlinx.coroutines.delay(30)
                    writeDone = CompletableDeferred()
                    if (!write(payload)) { failed = true; closed.complete("a Bluetooth write failed"); return }
                }
                withTimeoutOrNull(600) { writeDone.await() }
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
