package com.williamsfyi.keyboardmouse

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.williamsfyi.keyboardmouse.ui.ComputersScreen
import com.williamsfyi.keyboardmouse.ui.KmTheme
import com.williamsfyi.keyboardmouse.ui.RemoteScreen
import com.williamsfyi.keyboardmouse.ui.SettingsScreen

enum class Screen { Computers, Remote, Settings }

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf(Screen.Computers)
    private var back = Screen.Computers
    private var asked = false
    /** Where a tile or shortcut asked the remote to open (touchpad, type, media), with a count so a repeat applies. */
    private var start by mutableStateOf<Pair<String, Int>?>(null)

    private val askNearby = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        LocalNetwork.check(this); Bluetooth.restartScan(); bluetoothAllowed = Bluetooth.granted()
    }
    var bluetoothAllowed by mutableStateOf(false)

    /** Nearby devices: the local network (Android 17) and Bluetooth, one question. */
    private fun nearbyPermissions() = (if (LocalNetwork.needed() && Prefs.now.connectBy.wifi) arrayOf(LocalNetwork.PERMISSION) else emptyArray()) +
        (if (Prefs.now.connectBy.bluetooth) Bluetooth.permissions() else emptyArray())

    /** Asks for Nearby devices; once refused for good, opens the app's settings page instead. */
    fun allowLocalNetwork() {
        val missing = nearbyPermissions().filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return
        if (asked && missing.none { shouldShowRequestPermissionRationale(it) }) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else { asked = true; askNearby.launch(missing.toTypedArray()) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val last = Computers.get(Prefs.now.lastComputer)
        val asked = wantsRemote(intent)
        screen = when {
            intent.getStringExtra(EXTRA_START) == "computers" -> Screen.Computers
            savedInstanceState != null && !asked -> Screen.entries[savedInstanceState.getInt("screen")]
            last != null && (Prefs.now.autoConnect || asked || Link.state.value.phase != Link.Phase.Idle) -> Screen.Remote
            else -> Screen.Computers
        }
        if (asked && last != null) { Link.connect(last); start = intent.getStringExtra(EXTRA_START)?.let { it to 0 } }
        setContent {
            KmTheme {
                BackHandler(enabled = screen != Screen.Computers) { screen = if (screen == Screen.Settings) back else Screen.Computers }
                AnimatedContent(screen, label = "screen") { s ->
                    when (s) {
                        Screen.Computers -> ComputersScreen(bluetoothAllowed = bluetoothAllowed, onAllow = { allowLocalNetwork() }, onOpen = { screen = Screen.Remote }, onSettings = { back = Screen.Computers; screen = Screen.Settings })
                        Screen.Remote -> RemoteScreen(start = start, onAllow = { allowLocalNetwork() }, onComputers = { screen = Screen.Computers }, onSettings = { back = Screen.Remote; screen = Screen.Settings })
                        Screen.Settings -> SettingsScreen(onBack = { screen = back })
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        bluetoothAllowed = Bluetooth.granted()
        val by = Prefs.now.connectBy
        if (((!LocalNetwork.check(this) && by.wifi) || (!bluetoothAllowed && by.bluetooth)) && !asked) allowLocalNetwork()
        // Back on screen: reconnect to the computer in use (or the last one) straight away.
        val last = Computers.get(Prefs.now.lastComputer) ?: return
        if (Link.state.value.phase == Link.Phase.Idle && (Prefs.now.autoConnect || screen == Screen.Remote)) Link.connect(last)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra(EXTRA_START) == "computers" || intent.action == "android.service.quicksettings.action.QS_TILE_PREFERENCES") { screen = Screen.Computers; return }
        val last = Computers.get(Prefs.now.lastComputer) ?: return
        if (wantsRemote(intent)) {
            Link.connect(last)
            screen = Screen.Remote
            intent.getStringExtra(EXTRA_START)?.let { start = it to ((start?.second ?: 0) + 1) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("screen", screen.ordinal)
    }

    /** The volume buttons change the computer's volume while the remote is open. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (screen == Screen.Remote && Prefs.now.volumeKeys && Link.state.value.connected &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event.action == KeyEvent.ACTION_DOWN)
                Link.send(if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) Protocol.VOLUME_UP else Protocol.VOLUME_DOWN)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** From a tile, a launcher shortcut (whose extras arrive as text) or the notification. */
    private fun wantsRemote(i: Intent) = i.getStringExtra(EXTRA_START).let { it != null && it != "computers" } ||
        i.getBooleanExtra(EXTRA_REMOTE, false) || i.getStringExtra(EXTRA_REMOTE) == "true"

    companion object {
        const val EXTRA_REMOTE = "remote"
        /** touchpad, type, media or computers. */
        const val EXTRA_START = "start"
    }
}
