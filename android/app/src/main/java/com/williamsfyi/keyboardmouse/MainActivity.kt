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
        screen = when {
            savedInstanceState != null -> Screen.entries[savedInstanceState.getInt("screen")]
            last != null && (Prefs.now.autoConnect || intent.getBooleanExtra(EXTRA_REMOTE, false) || Link.state.value.phase != Link.Phase.Idle) -> Screen.Remote
            else -> Screen.Computers
        }
        setContent {
            KmTheme {
                BackHandler(enabled = screen != Screen.Computers) { screen = if (screen == Screen.Settings) back else Screen.Computers }
                AnimatedContent(screen, label = "screen") { s ->
                    when (s) {
                        Screen.Computers -> ComputersScreen(bluetoothAllowed = bluetoothAllowed, onAllow = { allowLocalNetwork() }, onOpen = { screen = Screen.Remote }, onSettings = { back = Screen.Computers; screen = Screen.Settings })
                        Screen.Remote -> RemoteScreen(onAllow = { allowLocalNetwork() }, onComputers = { screen = Screen.Computers }, onSettings = { back = Screen.Remote; screen = Screen.Settings })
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
        if (intent.getBooleanExtra(EXTRA_REMOTE, false) && Prefs.now.lastComputer != null) screen = Screen.Remote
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

    companion object { const val EXTRA_REMOTE = "remote" }
}
