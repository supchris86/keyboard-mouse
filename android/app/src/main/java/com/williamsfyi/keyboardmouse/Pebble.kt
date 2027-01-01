package com.williamsfyi.keyboardmouse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * The Pebble remote: the watchapp's buttons come in through the Pebble phone app (classic PebbleKit broadcasts,
 * which the Core Devices Pebble app still supports), and the watch is told which computer is connected.
 * Keys must match watch/package.json.
 */
object Pebble {
    val APP: UUID = UUID.fromString("5b0e6f1c-9d1a-4f0e-a6b2-3c8d7e4f1a29")

    const val K_CMD = 0      // watch → phone, see Cmd
    const val K_STATE = 1    // phone → watch: 0 not connected, 1 connecting, 2 connected, 3 can't reach
    const val K_NAME = 2     // phone → watch: the computer's name
    const val K_OS = 3       // phone → watch: 0 Windows/Linux, 1 Mac

    object Cmd {
        const val HELLO = 0; const val PLAY = 1; const val VOL_UP = 2; const val VOL_DOWN = 3
        const val NEXT = 4; const val PREVIOUS = 5; const val SLIDE_NEXT = 6; const val SLIDE_BACK = 7
        const val CONNECT = 8; const val ESC = 9; const val SPACE = 10
    }

    private const val SEND = "com.getpebble.action.app.SEND"
    private const val RECEIVE = "com.getpebble.action.app.RECEIVE"
    private const val ACK = "com.getpebble.action.app.ACK"
    private var tx = 0
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun init(context: Context) {
        app = context.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                @Suppress("DEPRECATION")
                val uuid = i.getSerializableExtra("uuid") as? UUID ?: return
                if (uuid != APP) return
                c.sendBroadcast(Intent(ACK).putExtra("transaction_id", i.getIntExtra("transaction_id", 0)))
                if (!Prefs.now.pebble) return
                val arr = runCatching { JSONArray(i.getStringExtra("msg_data") ?: "[]") }.getOrNull() ?: return
                for (n in 0 until arr.length()) {
                    val o = arr.getJSONObject(n)
                    if (o.getInt("key") == K_CMD) command(o.optInt("value"))
                }
            }
        }
        ContextCompat.registerReceiver(app, r, IntentFilter(RECEIVE), ContextCompat.RECEIVER_EXPORTED)
        scope.launch {
            Link.state.map { Triple(it.phase, it.computer?.name, it.greeting?.isMac) }.distinctUntilChanged().collect { if (Prefs.now.pebble) tell() }
        }
    }

    private fun command(c: Int) {
        when (c) {
            Cmd.HELLO -> tell()
            Cmd.CONNECT -> Computers.get(Prefs.now.lastComputer)?.let { Link.connect(it) }
            Cmd.PLAY -> { Link.send(Protocol.PLAY_PAUSE); NowPlaying.toggled() }
            Cmd.VOL_UP -> Link.send(Protocol.VOLUME_UP)
            Cmd.VOL_DOWN -> Link.send(Protocol.VOLUME_DOWN)
            Cmd.NEXT -> Link.send(Protocol.NEXT)
            Cmd.PREVIOUS -> Link.send(Protocol.PREVIOUS)
            Cmd.SLIDE_NEXT -> Link.send(Protocol.key("RT"))
            Cmd.SLIDE_BACK -> Link.send(Protocol.key("LF"))
            Cmd.ESC -> Link.send(Protocol.key("esc"))
            Cmd.SPACE -> Link.send(Protocol.typeChar(' '))
        }
        // The watch asked for something while disconnected: connect to the last computer.
        if (c != Cmd.HELLO && Link.state.value.phase == Link.Phase.Idle) Computers.get(Prefs.now.lastComputer)?.let { Link.connect(it) }
    }

    /** Tells the watch the connection's state and the computer's name. */
    fun tell() {
        val s = Link.state.value
        val state = when (s.phase) {
            Link.Phase.Connected -> 2
            Link.Phase.Connecting, Link.Phase.Reconnecting -> 1
            Link.Phase.NotFound -> 3
            else -> 0
        }
        send(mapOf(K_STATE to state, K_NAME to (s.computer?.name ?: Computers.get(Prefs.now.lastComputer)?.name ?: ""), K_OS to if (s.greeting?.isMac == true) 1 else 0))
    }

    private fun send(values: Map<Int, Any>) {
        val arr = JSONArray()
        values.forEach { (k, v) ->
            arr.put(JSONObject().apply {
                put("key", k)
                when (v) {
                    is String -> { put("type", "string"); put("length", 0); put("value", v.take(30)) }
                    else -> { put("type", "int"); put("length", 4); put("value", (v as Number).toInt()) }
                }
            })
        }
        tx = (tx + 1) % 255
        app.sendBroadcast(Intent(SEND).apply {
            putExtra("uuid", APP)
            putExtra("transaction_id", tx)
            putExtra("msg_data", arr.toString())
        })
    }
}
