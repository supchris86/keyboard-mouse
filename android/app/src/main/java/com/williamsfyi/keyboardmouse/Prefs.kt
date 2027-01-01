package com.williamsfyi.keyboardmouse

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Natural(val label: String) {
    Off("Off"), On("On"), MacsOnly("Macs only");
    /** Whether scrolling is natural on this computer. */
    fun on(mac: Boolean) = this == On || (this == MacsOnly && mac)
}

enum class ConnectBy(val label: String) {
    Both("Wi-Fi and Bluetooth"), WiFi("Wi-Fi only"), Bluetooth("Bluetooth only");
    val wifi get() = this != Bluetooth
    val bluetooth get() = this != WiFi
}

/** Settings. */
data class Settings(
    /** The server's pointer speed, 1 (fastest) … 20 (slowest); shown as a slider the other way round. */
    val trackSpeed: Int = 10,
    /** The server's scroll speed, 1 … 50. */
    val scrollSpeed: Int = 25,
    /** The server's pointer acceleration (servers from 500). */
    val acceleration: Boolean = true,
    /** Which way two fingers scroll: content follows the fingers (natural, as on a Mac) or the classic way. */
    val natural: Natural = Natural.MacsOnly,
    /** A quick two-finger flick keeps scrolling and slows to a stop, as on a Mac trackpad. */
    val momentum: Boolean = true,
    val tapToClick: Boolean = true,
    val haptics: Boolean = true,
    /** The phone's volume buttons change the computer's volume while the touchpad is open. */
    val volumeKeys: Boolean = true,
    val keepScreenOn: Boolean = true,
    /** Connect to the last computer as soon as the app opens. */
    val autoConnect: Boolean = true,
    /** Stay connected with the app closed (a notification with media buttons; needed for the Pebble remote). */
    val background: Boolean = false,
    val pebble: Boolean = false,
    /** How to reach computers: both (Wi-Fi first, Bluetooth when Wi-Fi fails), Wi-Fi only, or Bluetooth only. */
    val connectBy: ConnectBy = ConnectBy.Both,
    val lastComputer: String? = null,
)

object Prefs {
    private lateinit var prefs: SharedPreferences
    private val _s = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _s
    val now get() = _s.value

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val d = Settings()
        _s.value = Settings(
            trackSpeed = prefs.getInt("trackSpeed", d.trackSpeed),
            scrollSpeed = prefs.getInt("scrollSpeed", d.scrollSpeed),
            acceleration = prefs.getBoolean("acceleration", d.acceleration),
            // Before 1.1.3 natural scrolling was a switch: keep what was chosen.
            natural = prefs.getString("natural", null)?.let { n -> runCatching { Natural.valueOf(n) }.getOrNull() }
                ?: if (prefs.contains("naturalScroll")) (if (prefs.getBoolean("naturalScroll", false)) Natural.On else Natural.MacsOnly) else d.natural,
            momentum = prefs.getBoolean("momentum", d.momentum),
            tapToClick = prefs.getBoolean("tapToClick", d.tapToClick),
            haptics = prefs.getBoolean("haptics", d.haptics),
            volumeKeys = prefs.getBoolean("volumeKeys", d.volumeKeys),
            keepScreenOn = prefs.getBoolean("keepScreenOn", d.keepScreenOn),
            autoConnect = prefs.getBoolean("autoConnect", d.autoConnect),
            background = prefs.getBoolean("background", d.background),
            pebble = prefs.getBoolean("pebble", d.pebble),
            lastComputer = prefs.getString("lastComputer", null),
            connectBy = runCatching { ConnectBy.valueOf(prefs.getString("connectBy", null) ?: "Both") }.getOrDefault(ConnectBy.Both),
        )
    }

    fun update(f: (Settings) -> Settings) {
        val s = f(_s.value)
        _s.value = s
        prefs.edit()
            .putInt("trackSpeed", s.trackSpeed).putInt("scrollSpeed", s.scrollSpeed).putBoolean("acceleration", s.acceleration)
            .putString("natural", s.natural.name).putBoolean("momentum", s.momentum).putBoolean("tapToClick", s.tapToClick).putBoolean("haptics", s.haptics)
            .putBoolean("volumeKeys", s.volumeKeys).putBoolean("keepScreenOn", s.keepScreenOn).putBoolean("autoConnect", s.autoConnect)
            .putBoolean("background", s.background).putBoolean("pebble", s.pebble).putString("lastComputer", s.lastComputer).putString("connectBy", s.connectBy.name)
            .apply()
    }
}
