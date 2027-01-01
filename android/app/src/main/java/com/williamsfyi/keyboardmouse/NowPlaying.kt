package com.williamsfyi.keyboardmouse

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress

/**
 * What the computer is playing. Newer Remote Mouse servers push it to the phone on UDP 2009, framed like the
 * commands: "snp" + {"state":"playing"|"paused","app","title","artist"}. [known] stays false for servers that
 * never send it (and over Bluetooth), so the play button doesn't pretend to know.
 */
object NowPlaying {
    private const val PORT = 2009

    data class Media(val known: Boolean = false, val playing: Boolean = false, val app: String = "", val title: String = "", val artist: String = "")

    private val _media = MutableStateFlow(Media())
    val media: StateFlow<Media> = _media

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: DatagramSocket? = null

    fun init() {
        scope.launch {
            val s = runCatching {
                DatagramSocket(null as java.net.SocketAddress?).apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
            }.onFailure { Log.w("NowPlaying", "port $PORT is busy", it) }.getOrNull() ?: return@launch
            socket = s
            val buf = ByteArray(65536)
            while (isActive) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (e: Exception) { break }
                // Only from the computer in use.
                if (p.address?.hostAddress != Link.state.value.address) continue
                val data = Protocol.unframe(p.data.copyOfRange(p.offset, p.offset + p.length)) ?: continue
                val text = String(data, Charsets.UTF_8)
                if (text.startsWith("snp")) parse(text.substring(3))?.let { _media.value = it }
            }
        }
    }

    /** The "snp" JSON: playing or paused, with what; anything else means nothing is playing. */
    fun parse(json: String): Media? = runCatching {
        val o = JSONObject(json)
        when (o.optString("state")) {
            "playing" -> Media(true, true, o.optString("app"), o.optString("title"), o.optString("artist"))
            "paused" -> Media(true, false, o.optString("app"), o.optString("title"), o.optString("artist"))
            else -> Media(true, false)
        }
    }.getOrNull()

    /** The play button was pressed: show the other state at once; the computer's next update corrects it. */
    fun toggled() { _media.value.let { if (it.known) _media.value = it.copy(playing = !it.playing) } }

    /** A new connection: forget the last computer's media (it is asked for again). */
    fun reset() { _media.value = Media() }
}
