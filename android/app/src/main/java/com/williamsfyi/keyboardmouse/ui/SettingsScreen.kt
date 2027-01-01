package com.williamsfyi.keyboardmouse.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.williamsfyi.keyboardmouse.Link
import com.williamsfyi.keyboardmouse.Pebble
import com.williamsfyi.keyboardmouse.Prefs
import com.williamsfyi.keyboardmouse.Settings
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val s by Prefs.settings.collectAsState()
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun set(f: (Settings) -> Settings) = Prefs.update(f)
    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            Heading("Touchpad")
            SliderItem("Pointer speed", (21 - s.trackSpeed).toFloat(), 1f..20f) { v -> set { it.copy(trackSpeed = 21 - v.roundToInt()) }; Link.sendSpeeds() }
            SliderItem("Scroll speed", s.scrollSpeed.toFloat(), 1f..50f) { v -> set { it.copy(scrollSpeed = v.roundToInt()) }; Link.sendSpeeds() }
            SwitchItem("Pointer acceleration", "Faster movements go further", s.acceleration) { v -> set { it.copy(acceleration = v) }; Link.sendSpeeds() }
            SwitchItem("Tap to click", null, s.tapToClick) { v -> set { it.copy(tapToClick = v) } }
            ListItem(
                headlineContent = { Text("Natural scrolling") },
                supportingContent = {
                    Column {
                        Text(when (s.natural) {
                            com.williamsfyi.keyboardmouse.Natural.On -> "Content follows your fingers on every computer"
                            com.williamsfyi.keyboardmouse.Natural.Off -> "Fingers move the scroll bar, the classic way"
                            com.williamsfyi.keyboardmouse.Natural.MacsOnly -> "Content follows your fingers on Macs, as on a MacBook; the classic way on Windows and Linux"
                        })
                        androidx.compose.foundation.layout.Row(Modifier.padding(top = 8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(androidx.compose.material3.ButtonGroupDefaults.ConnectedSpaceBetween)) {
                            val all = listOf(com.williamsfyi.keyboardmouse.Natural.Off, com.williamsfyi.keyboardmouse.Natural.On, com.williamsfyi.keyboardmouse.Natural.MacsOnly)
                            all.forEachIndexed { i, n ->
                                androidx.compose.material3.ToggleButton(
                                    checked = s.natural == n, onCheckedChange = { set { st -> st.copy(natural = n) } },
                                    shapes = when (i) {
                                        0 -> androidx.compose.material3.ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        all.lastIndex -> androidx.compose.material3.ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        else -> androidx.compose.material3.ButtonGroupDefaults.connectedMiddleButtonShapes()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text(n.label, maxLines = 1) }
                            }
                        }
                    }
                },
            )
            SwitchItem("Momentum scrolling", "A quick two-finger flick keeps scrolling and slows to a stop, like a Mac trackpad", s.momentum) { v -> set { it.copy(momentum = v) } }
            SwitchItem("Vibrate on click", null, s.haptics) { v -> set { it.copy(haptics = v) } }
            SwitchItem("Volume buttons control the computer", "While the remote is open", s.volumeKeys) { v -> set { it.copy(volumeKeys = v) } }
            SwitchItem("Keep the screen on", "While the remote is open", s.keepScreenOn) { v -> set { it.copy(keepScreenOn = v) } }

            Heading("Connection")
            ListItem(
                headlineContent = { Text("Connect by") },
                supportingContent = {
                    Column {
                        Text(when (s.connectBy) {
                            com.williamsfyi.keyboardmouse.ConnectBy.Both -> "Wi-Fi first; Bluetooth when Wi-Fi can't reach the computer"
                            com.williamsfyi.keyboardmouse.ConnectBy.WiFi -> "Bluetooth computers aren't looked for or used"
                            com.williamsfyi.keyboardmouse.ConnectBy.Bluetooth -> "Only computers nearby by Bluetooth"
                        })
                        androidx.compose.foundation.layout.Row(Modifier.padding(top = 8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(androidx.compose.material3.ButtonGroupDefaults.ConnectedSpaceBetween)) {
                            val all = com.williamsfyi.keyboardmouse.ConnectBy.entries
                            all.forEachIndexed { i, c ->
                                androidx.compose.material3.ToggleButton(
                                    checked = s.connectBy == c,
                                    onCheckedChange = { set { st -> st.copy(connectBy = c) }; Link.retryNow() },
                                    shapes = when (i) {
                                        0 -> androidx.compose.material3.ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        all.lastIndex -> androidx.compose.material3.ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        else -> androidx.compose.material3.ButtonGroupDefaults.connectedMiddleButtonShapes()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text(when (c) { com.williamsfyi.keyboardmouse.ConnectBy.Both -> "Both"; com.williamsfyi.keyboardmouse.ConnectBy.WiFi -> "Wi-Fi"; else -> "Bluetooth" }, maxLines = 1) }
                            }
                        }
                    }
                },
            )
            SwitchItem("Connect when the app opens", "To the computer you used last", s.autoConnect) { v -> set { it.copy(autoConnect = v) } }
            SwitchItem("Stay connected in the background", "A notification with play/pause and volume keeps the connection", s.background) { v ->
                if (v && Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                set { it.copy(background = v, pebble = if (!v) false else it.pebble) }
            }

            Heading("Pebble")
            SwitchItem("Pebble remote", "Play/pause, volume and slides from the Keyboard & Mouse watchapp (keeps the connection in the background)", s.pebble) { v ->
                if (v && Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                set { it.copy(pebble = v, background = if (v) true else it.background) }
                if (v) Pebble.tell()
            }
            ListItem(
                headlineContent = { Text("Get the watchapp") },
                supportingContent = { Text("Install keyboard-mouse.pbw from the project's releases with the Pebble app") },
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp))
}

@Composable
private fun SwitchItem(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        modifier = Modifier.padding(end = 4.dp),
    )
}

@Composable
private fun SliderItem(title: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Slider(value = value, onValueChange = onChange, valueRange = range, steps = (range.endInclusive - range.start).toInt() - 1) },
    )
}
