package com.williamsfyi.keyboardmouse

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * A computer running the Remote Mouse server. Every address it has answered on is kept (home Wi-Fi, a wired
 * address, its Tailscale address or MagicDNS name), so when one stops working another is tried at once.
 */
data class Computer(
    val id: String,
    val name: String,
    val os: String = "",
    /** Every address that has worked or answered, the one that worked last first. */
    val addresses: List<String> = emptyList(),
    /** Addresses typed in by hand (a Tailscale address or name): kept even when they stop answering. */
    val manual: List<String> = emptyList(),
    val mac: String? = null,
    val lastUsed: Long = 0,
    /** Its Bluetooth address, when it has been found by Bluetooth too. */
    val ble: String? = null,
) {
    val allAddresses get() = (addresses + manual).distinct()

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("os", os)
        .put("addresses", JSONArray(addresses)).put("manual", JSONArray(manual)).put("mac", mac ?: "").put("lastUsed", lastUsed).put("ble", ble ?: "")

    companion object {
        fun fromJson(o: JSONObject) = Computer(
            id = o.getString("id"), name = o.optString("name"), os = o.optString("os"),
            addresses = o.optJSONArray("addresses").strings(), manual = o.optJSONArray("manual").strings(),
            mac = o.optString("mac").ifEmpty { null }, lastUsed = o.optLong("lastUsed"), ble = o.optString("ble").ifEmpty { null },
        )
        private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }

        /** Computers are told apart by name (what the server announces), so a new address finds the same card. */
        fun idFor(name: String) = name.trim().lowercase()
    }
}

/** Where an address leads: Tailscale's 100.64.0.0/10 range or a MagicDNS name, or the local network. */
fun viaOf(address: String): String {
    if (address.startsWith("bt:")) return "Bluetooth"
    val parts = address.split('.').mapNotNull { it.toIntOrNull() }
    return when {
        parts.size == 4 && parts[0] == 100 && parts[1] in 64..127 -> "Tailscale"
        address.endsWith(".ts.net") -> "Tailscale"
        address.contains(':') && address.lowercase().startsWith("fd7a:115c:a1e0") -> "Tailscale"
        else -> "Wi-Fi"
    }
}

/** The saved computers. */
object Computers {
    private lateinit var prefs: SharedPreferences
    private val _all = MutableStateFlow<List<Computer>>(emptyList())
    val all: StateFlow<List<Computer>> = _all

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("computers", Context.MODE_PRIVATE)
        _all.value = runCatching {
            val a = JSONArray(prefs.getString("list", "[]"))
            List(a.length()) { Computer.fromJson(a.getJSONObject(it)) }.sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())
    }

    fun get(id: String?) = _all.value.firstOrNull { it.id == id }

    @Synchronized
    fun save(c: Computer) {
        _all.value = (_all.value.filterNot { it.id == c.id } + c).sortedBy { it.name.lowercase() }
        prefs.edit().putString("list", JSONArray(_all.value.map { it.toJson() }).toString()).apply()
    }

    @Synchronized
    fun forget(id: String) {
        _all.value = _all.value.filterNot { it.id == id }
        prefs.edit().putString("list", JSONArray(_all.value.map { it.toJson() }).toString()).apply()
    }

    /** After a successful connection: this address first, the greeting's details, used just now. */
    fun connected(c: Computer, address: String, greeting: Protocol.Greeting) {
        val cur = get(c.id) ?: c
        if (address.startsWith("bt:")) { save(cur.copy(ble = address.removePrefix("bt:"), os = greeting.osName, lastUsed = System.currentTimeMillis())); return }
        save(cur.copy(
            addresses = (listOf(address) + cur.addresses).distinct().take(8),
            os = greeting.osName, mac = greeting.mac ?: cur.mac, lastUsed = System.currentTimeMillis(),
        ))
    }

    /** A saved computer answered a Hello from a new address: remember it (but after the ones that worked). */
    fun seenAt(id: String, address: String) {
        val cur = get(id) ?: return
        if (address in cur.allAddresses) return
        save(cur.copy(addresses = (cur.addresses + address).distinct().take(8)))
    }
}
