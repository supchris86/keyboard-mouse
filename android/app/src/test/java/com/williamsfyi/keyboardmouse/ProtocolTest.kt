package com.williamsfyi.keyboardmouse

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ProtocolTest {
    @Test fun commandsMatchTheOriginalApp() {
        assertEquals("mos  3w 1", Protocol.scroll(up = true))
        assertEquals("mos  7m 12 -3", Protocol.move(12, -3))
        assertEquals("mos 16m 1.5000 -0.2500", Protocol.movePrecise(1.5f, -0.25f))
        assertEquals("key  3RTN", Protocol.key("RTN"))
        assertEquals("key 19[kld]f[*]ctrl[*]cmd", Protocol.combo("f", listOf("ctrl", "cmd")))
        assertEquals("key  7[ras]84", Protocol.typeChar('a'))
        assertEquals("mos  4b 10", Protocol.trackSpeed(10))
    }

    @Test fun textIsChunkedByBytesNotCharacters() {
        assertEquals(listOf("key 11[noe]héllo"), Protocol.text("héllo"))
        val long = "é".repeat(600) // 1200 bytes: two chunks, no split character
        val parts = Protocol.text(long)
        assertEquals(2, parts.size)
        assertEquals(long, parts.joinToString("") { it.substringAfter("[noe]") })
    }

    @Test fun greeting() {
        val g = Protocol.parseGreeting("win nop abc 560 mac=a1b2c3d4e5f6")!!
        assertEquals("Windows", g.osName)
        assertFalse(g.needsPassword)
        assertEquals(560, g.version)
        assertEquals("A1B2C3D4E5F6", g.mac)
        assertEquals(257, Protocol.parseGreeting("osx pwd x")!!.version)
        assertTrue(Protocol.parseGreeting("osx pwd x")!!.isMac)
        assertNull(Protocol.parseGreeting("garbage"))
    }

    @Test fun beacon() {
        assertEquals("Office PC", Protocol.parseBeacon("BC  9Office PC".toByteArray()))
        assertEquals("MacBook", Protocol.parseBeacon("BC 14MacBook:SETAPP".toByteArray()))
        assertNull(Protocol.parseBeacon("Hello".toByteArray()))
    }

    @Test fun frameRoundTrips() {
        val payload = Protocol.move(3, 4).toByteArray()
        val now = 1_800_000_000_000L
        val f = Protocol.frame(payload, chunkId = 7, interval = 0.016f, nowMs = now, rnd = Random(1))
        assertEquals(38 + payload.size, f.size)
        assertArrayEquals(payload, Protocol.unframe(f, now + 1000))
        assertNull("frames over 5 minutes old are refused", Protocol.unframe(f, now + 301_000))
    }

    @Test fun magicPacket() {
        val p = Protocol.magicPacket("A1B2C3D4E5F6")
        assertEquals(102, p.size)
        assertEquals(0xA1.toByte(), p[6]); assertEquals(0xF6.toByte(), p[101])
    }

    @Test fun bluetooth() {
        val (g, key) = Protocol.parseBleGreeting("SIN 18win nop x 560 k3y")!!
        assertEquals(560, g.version); assertEquals("k3y", key)
        val payload = "mos  1c".toByteArray()
        val f = Protocol.frameBle(payload, key)
        assertEquals(0x23.toByte(), f[0]); assertEquals(5 + payload.size, f.size)
        val salt = "abcsxdeg4".toByteArray(); val k = key.toByteArray()
        val back = ByteArray(payload.size) { (f[5 + it].toInt() xor k[it % k.size].toInt() xor salt[it % 9].toInt()).toByte() }
        assertArrayEquals(payload, back)
        assertEquals(3f to -2.5f, Protocol.moveOf(Protocol.movePrecise(3f, -2.5f)))
        assertEquals(4f to 5f, Protocol.moveOf(Protocol.move(4, 5)))
        assertNull(Protocol.moveOf(Protocol.CLICK))
    }
}
