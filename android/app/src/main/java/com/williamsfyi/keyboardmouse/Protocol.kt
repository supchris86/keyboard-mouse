package com.williamsfyi.keyboardmouse

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import kotlin.random.Random

/**
 * The Remote Mouse server's protocol: the discovery beacon, the TCP greeting ("SIN"), text commands, and the
 * obfuscated UDP frame newer servers expect. Plain Kotlin with no Android in it, so it is unit-tested.
 * See PROTOCOL.md at the top of the repository.
 */
object Protocol {
    const val PORT = 1978          // TCP session, UDP commands, and where discovery "Hello"s go
    const val BEACON_PORT = 2008   // where servers answer "Hello"
    const val WAKE_PORT = 9

    /** Servers from this version take commands over UDP instead of the TCP session. */
    const val UDP_FROM = 280
    /** ... and from this one, wrapped in [frame]. */
    const val FRAMED_FROM = 500
    /** ... and from this one, with the time since the last frame filled in, and precise (fractional) movement. */
    const val PRECISE_FROM = 530

    val HELLO: ByteArray = "Hello".toByteArray()

    /** A server's greeting after the TCP connection opens. */
    data class Greeting(val os: String, val needsPassword: Boolean, val version: Int, val mac: String?) {
        val isMac get() = os.equals("osx", ignoreCase = true)
        val osName get() = when {
            isMac -> "Mac"
            os.startsWith("win", ignoreCase = true) -> "Windows"
            os.contains("linux", ignoreCase = true) -> "Linux"
            else -> os.replaceFirstChar { it.uppercase() }
        }
    }

    /** The body of "SIN" + length + body: "type needPwd serverPwd ver [mac=…]". */
    fun parseGreeting(body: String): Greeting? {
        val f = body.trim().split(' ').filter { it.isNotEmpty() }
        if (f.size < 3) return null
        val ver = f.getOrNull(3)?.toIntOrNull() ?: 257
        val mac = f.drop(4).firstOrNull { it.startsWith("mac=") }?.substring(4)?.takeIf { isMac(it) }?.uppercase(Locale.ROOT)
        return Greeting(f[0], f[1].equals("pwd", ignoreCase = true), ver, mac)
    }

    /** A server's answer to "Hello": "BC" + 3-char length + name (which may end in ":SETAPP"). Null if it isn't one. */
    fun parseBeacon(data: ByteArray, length: Int = data.size): String? {
        if (length < 5) return null
        val s = String(data, 0, length, Charsets.UTF_8)
        if (!s.startsWith("BC", ignoreCase = true)) return null
        val n = s.substring(2, 5).trim().toIntOrNull() ?: return null
        val bytes = data.copyOfRange(5, minOf(length, 5 + n))
        val name = String(bytes, Charsets.UTF_8).trim().removeSuffix(":SETAPP").trim()
        return name.ifEmpty { null }
    }

    fun isMac(s: String) = s.matches(Regex("[0-9A-Fa-f]{12}"))

    // ---- Commands ----

    /** "mos"/"key"/… + the body's length in 3 characters + the body. */
    fun cmd(group: String, body: String) = group + String.format(Locale.US, "%3d", body.length) + body

    fun move(dx: Int, dy: Int) = cmd("mos", "m $dx $dy")
    fun movePrecise(dx: Float, dy: Float) = cmd("mos", String.format(Locale.US, "m %.4f %.4f", dx, dy))
    const val CLICK = "mos  1c"
    const val RIGHT_CLICK = "mos  2rc"
    const val LEFT_DOWN = "mos  5R l d"
    const val LEFT_UP = "mos  5R l u"
    const val RIGHT_DOWN = "mos  5R r d"
    const val RIGHT_UP = "mos  5R r u"
    const val MIDDLE_DOWN = "mos  5R m d"
    const val MIDDLE_UP = "mos  5R m u"
    const val NUDGE = "mos  5m 0 0"

    /** One scroll step. [up] is content up (fingers moving up with natural scrolling off). */
    fun scroll(up: Boolean) = if (up) "mos  3w 1" else "mos  3w 0"
    /** One sideways scroll step; Macs take it as a gesture. */
    fun scrollSideways(left: Boolean, mac: Boolean) = when {
        mac -> if (left) "gtf  2 7" else "gtf  2 8"
        else -> if (left) "mos  3w 3" else "mos  3w 2"
    }
    const val ZOOM_IN = "gtf  2 5"
    const val ZOOM_OUT = "gtf  2 6"

    /** Pointer speed, 1 (fast) … 20 (slow) as the server takes it; 0 turns its acceleration off on new servers. */
    fun trackSpeed(v: Int) = cmd("mos", "b $v")
    fun scrollSpeed(v: Int) = cmd("mos", "s $v")

    /** A named key: RTN, BAS, LF, RT, UP, DW, esc, tab, F1…, home, end, pageup, pagedown, delete, insert… */
    fun key(name: String) = cmd("key", name)
    /** A key with modifiers held: "[kld]c[*]ctrl[*]shift". Modifiers: ctrl, alt, shift, cmd (Windows key / ⌘), option. */
    fun combo(key: String, mods: Collection<String>) = cmd("key", "[kld]" + key + mods.joinToString("") { "[*]$it" })
    /** One typed character (ASCII), as the server's "ras" form: its code xor 53. */
    fun typeChar(c: Char) = cmd("key", "[ras]" + (c.code xor 53))

    /** Text as "noe" chunks, each up to 994 UTF-8 bytes, never splitting a character. */
    fun text(s: String): List<String> {
        val out = mutableListOf<String>()
        var start = 0; var bytes = 0; var i = 0
        while (i < s.length) {
            val next = i + Character.charCount(s.codePointAt(i))
            val n = s.substring(i, next).toByteArray(Charsets.UTF_8).size
            if (bytes + n > 994) { out += noe(s.substring(start, i)); start = i; bytes = 0 }
            bytes += n; i = next
        }
        if (start < s.length) out += noe(s.substring(start))
        return out
    }
    private fun noe(chunk: String) = "key" + String.format(Locale.US, "%3d", chunk.toByteArray(Charsets.UTF_8).size + 5) + "[noe]" + chunk

    // Media keys and the power menu.
    const val VOLUME_UP = "abr  2 1"
    const val VOLUME_DOWN = "abr  2 2"
    const val PREVIOUS = "abr  2 3"
    const val NEXT = "abr  2 4"
    const val PLAY_PAUSE = "abr  2 7"
    const val RESTART = "mpr  2 1"
    const val SHUT_DOWN = "mpr  2 2"
    const val LOG_OFF = "mpr  2 3"
    const val SLEEP = "mpr  2 4"

    /** The password answer: "cin" + length + md5(reversed password) + " 240". */
    fun passwordAnswer(password: String): String {
        val md5 = MessageDigest.getInstance("MD5").digest(password.reversed().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        val body = "$md5 240"
        return "cin" + String.format(Locale.US, "%03d", body.length) + body
    }

    // ---- The UDP frame ----

    /**
     * Wraps a command the way servers from version 500 expect (38-byte header, little-endian):
     * 0x23 | f32 3.0 | i32 chunk id | f32 seconds since the last frame | 8 bytes time^key | i32 random | i32 random |
     * u8 key^53 | 8 bytes mainKey^key | payload ^ mainKey. The server drops frames whose time is over 5 minutes off.
     */
    fun frame(payload: ByteArray, chunkId: Int, interval: Float, nowMs: Long = System.currentTimeMillis(), rnd: Random = Random.Default): ByteArray {
        val key = (rnd.nextInt(255) + 1).toByte()
        val mainKey = ByteArray(8) { (rnd.nextInt(255) + 1).toByte() }
        val time = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(nowMs / 1000.0).array()
        val b = ByteBuffer.allocate(38 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0x23)
        b.putFloat(3.0f)
        b.putInt(chunkId)
        b.putFloat(interval)
        for (i in 0 until 8) b.put((time[i].toInt() xor key.toInt()).toByte())
        b.putInt(rnd.nextInt(Int.MAX_VALUE))
        b.putInt(rnd.nextInt(Int.MAX_VALUE))
        b.put((key.toInt() xor 53).toByte())
        for (i in 0 until 8) b.put((mainKey[i].toInt() xor key.toInt()).toByte())
        for (i in payload.indices) b.put((payload[i].toInt() xor mainKey[i % 8].toInt()).toByte())
        return b.array()
    }

    /** The server's side of [frame] (for tests): the payload, or null if the frame is malformed or too old. */
    fun unframe(data: ByteArray, nowMs: Long = System.currentTimeMillis()): ByteArray? {
        if (data.size <= 38 || data[0] != 0x23.toByte()) return null
        val key = (data[29].toInt() xor 53).toByte()
        val mainKey = ByteArray(8) { (data[30 + it].toInt() xor key.toInt()).toByte() }
        val time = ByteArray(8) { (data[13 + it].toInt() xor key.toInt()).toByte() }
        val sent = ByteBuffer.wrap(time).order(ByteOrder.LITTLE_ENDIAN).double
        if (kotlin.math.abs(nowMs / 1000.0 - sent) > 300) return null
        return ByteArray(data.size - 38) { (data[38 + it].toInt() xor mainKey[it % 8].toInt()).toByte() }
    }

    /** A Wake-on-LAN magic packet for a 12-hex-digit MAC. */
    fun magicPacket(mac: String): ByteArray {
        val m = ByteArray(6) { mac.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return ByteArray(6) { 0xFF.toByte() } + ByteArray(96) { m[it % 6] }
    }
}
