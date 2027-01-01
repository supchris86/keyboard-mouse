package com.williamsfyi.keyboardmouse.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.toShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.williamsfyi.keyboardmouse.Computers
import com.williamsfyi.keyboardmouse.Link
import com.williamsfyi.keyboardmouse.Prefs
import com.williamsfyi.keyboardmouse.Protocol

private enum class Panel(val label: String) { Touchpad("Touchpad"), Keys("Keys"), Media("Media") }

/** The remote: which computer (tap to switch), the touchpad, keys, and media and power. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RemoteScreen(start: Pair<String, Int>? = null, onAllow: () -> Unit, onComputers: () -> Unit, onSettings: () -> Unit) {
    val state by Link.state.collectAsState()
    val settings by Prefs.settings.collectAsState()
    val computers by Computers.all.collectAsState()
    val g = state.greeting
    val mac = g?.isMac == true
    var panel by rememberSaveable { mutableStateOf(Panel.Touchpad) }
    var switcher by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    val mods = remember { mutableStateListOf<String>() }
    var catcher by remember { mutableStateOf<KeyCatcher?>(null) }
    val view = LocalView.current
    // Opened from a tile or shortcut: go straight to that place (the keyboard comes up once it can).
    LaunchedEffect(start, catcher) {
        when (start?.first) {
            "touchpad" -> panel = Panel.Touchpad
            "media" -> panel = Panel.Media
            "keys" -> panel = Panel.Keys
            "type" -> catcher?.let { c -> panel = Panel.Touchpad; typing = true; kotlinx.coroutines.delay(300); c.show() }
        }
    }
    DisposableEffect(settings.keepScreenOn) {
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Box {
                        Row(Modifier.clip(MaterialTheme.shapes.large).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(state.computer?.name ?: "Not connected", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                StatusLine(state)
                            }
                            IconButton(onClick = { switcher = true }) { Icon(Icons.Rounded.ArrowDropDown, "Switch computer") }
                        }
                        DropdownMenu(expanded = switcher, onDismissRequest = { switcher = false }) {
                            computers.forEach { c ->
                                DropdownMenuItem(
                                    text = { Text(c.name) },
                                    leadingIcon = { Icon(Icons.Rounded.Computer, null) },
                                    trailingIcon = if (c.id == state.computer?.id) ({ Icon(Icons.Rounded.Wifi, "Connected", tint = MaterialTheme.colorScheme.primary) }) else null,
                                    onClick = { switcher = false; Link.connect(c) },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("All computers…") }, onClick = { switcher = false; onComputers() })
                            if (state.phase != Link.Phase.Idle) DropdownMenuItem(text = { Text("Disconnect") }, onClick = { switcher = false; Link.disconnect(); onComputers() })
                        }
                    }
                },
                actions = {
                    IconButton(onClick = {
                        typing = !typing
                        if (typing) catcher?.show() else catcher?.hide()
                    }) { Icon(if (typing) Icons.Rounded.KeyboardHide else Icons.Rounded.Keyboard, if (typing) "Hide keyboard" else "Type") }
                    IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, "Settings") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
            // Invisible: takes what the phone's keyboard types.
            AndroidView(factory = { ctx -> KeyCatcher(ctx, mods = { mods.toList() }, used = { mods.clear() }).also { catcher = it } }, modifier = Modifier.size(1.dp))
            LocalNetworkNotice(onAllow, Modifier.padding(bottom = 12.dp))
            if (state.phase == Link.Phase.NeedsPassword) PasswordNotice()
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                Panel.entries.forEachIndexed { i, p ->
                    ToggleButton(
                        checked = panel == p, onCheckedChange = { panel = p },
                        shapes = when (i) { 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes(); Panel.entries.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes(); else -> ButtonGroupDefaults.connectedMiddleButtonShapes() },
                        modifier = Modifier.weight(1f),
                    ) { Text(p.label) }
                }
            }
            if (typing || mods.isNotEmpty() || panel == Panel.Keys) ModifierChips(mac, mods, Modifier.padding(bottom = 8.dp))
            AnimatedContent(panel, label = "panel", modifier = Modifier.weight(1f)) { p ->
                when (p) {
                    Panel.Touchpad -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Touchpad(settings, precise = (g?.version ?: 0) >= Protocol.PRECISE_FROM, mac = mac, modifier = Modifier.weight(1f).fillMaxWidth())
                        MouseButtons(settings, Modifier.padding(bottom = 12.dp))
                    }
                    Panel.Keys -> KeysPanel(mac, mods, Modifier.fillMaxSize().padding(bottom = 12.dp))
                    Panel.Media -> MediaPanel(mac, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusLine(s: Link.State) {
    val (text, busy) = when (s.phase) {
        Link.Phase.Connected -> listOfNotNull("Connected", s.via, s.greeting?.osName).joinToString(" · ") to false
        Link.Phase.Connecting -> "Connecting…" to true
        Link.Phase.Reconnecting -> "Reconnecting…" to true
        Link.Phase.NotFound -> (s.problem?.let { "$it · still trying" } ?: "Can't reach it · still trying") to true
        Link.Phase.NeedsPassword -> "Asks for a password" to false
        Link.Phase.Idle -> "Tap ▾ to choose a computer" to false
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) LoadingIndicator(Modifier.size(20.dp))
        else Box(Modifier.size(8.dp).clip(CircleShape).background(if (s.connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PasswordNotice() {
    ElevatedCard(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(
            "This computer's Remote Mouse asks for a password. Turn the password off in Remote Mouse on the computer (Settings → Password), then choose it again.",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp),
        )
    }
}

/** Play/pause, skip and volume, then the computer's power menu (each asks first). */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MediaPanel(mac: Boolean, modifier: Modifier = Modifier) {
    var confirm by remember { mutableStateOf<Pair<String, String>?>(null) }
    val media by com.williamsfyi.keyboardmouse.NowPlaying.media.collectAsState()
    Column(modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        NowPlayingCard(media)
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            FilledTonalIconButton(onClick = { Link.send(Protocol.PREVIOUS) }, modifier = Modifier.size(72.dp), shapes = IconButtonDefaults.shapes()) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(32.dp)) }
            FilledIconButton(onClick = { Link.send(Protocol.PLAY_PAUSE); com.williamsfyi.keyboardmouse.NowPlaying.toggled() }, modifier = Modifier.size(112.dp), shapes = IconButtonDefaults.shapes()) {
                when {
                    // The computer says what's playing: show what the button will do.
                    media.known -> AnimatedContent(media.playing, label = "playpause") { playing ->
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(52.dp))
                    }
                    // It doesn't (older server, or Bluetooth): both, rather than a guess.
                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(40.dp))
                        Icon(Icons.Rounded.Pause, "Play or pause", Modifier.size(34.dp))
                    }
                }
            }
            FilledTonalIconButton(onClick = { Link.send(Protocol.NEXT) }, modifier = Modifier.size(72.dp), shapes = IconButtonDefaults.shapes()) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(32.dp)) }
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            FilledTonalIconButton(onClick = { Link.send(Protocol.VOLUME_DOWN) }, modifier = Modifier.size(width = 120.dp, height = 64.dp), shapes = IconButtonDefaults.shapes()) { Icon(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down") }
            FilledTonalIconButton(onClick = { Link.send(Protocol.VOLUME_UP) }, modifier = Modifier.size(width = 120.dp, height = 64.dp), shapes = IconButtonDefaults.shapes()) { Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up") }
        }
        Text("The phone's volume buttons work too, while this screen is open.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
        Spacer(Modifier.height(32.dp))
        Text("Power", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth())
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Triple("Sleep", Protocol.SLEEP, Icons.Rounded.Bedtime),
                Triple("Restart", Protocol.RESTART, Icons.Rounded.RestartAlt),
                Triple("Shut down", Protocol.SHUT_DOWN, Icons.Rounded.PowerSettingsNew),
                Triple(if (mac) "Log out" else "Sign out", Protocol.LOG_OFF, Icons.AutoMirrored.Rounded.Logout),
            ).forEach { (label, cmd, icon) ->
                OutlinedButton(onClick = { confirm = label to cmd }) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(label) }
            }
        }
    }
    confirm?.let { (label, cmd) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("$label the computer?") },
            text = { Text(if (cmd == Protocol.SLEEP) "You can wake it again from the computer list, if it supports Wake on LAN." else "Anything unsaved on it may be lost.") },
            confirmButton = { TextButton(onClick = { Link.send(cmd); confirm = null }) { Text(label) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/**
 * What the computer is playing: a large tinted card with artwork-style music tile, title, artist and app, and
 * little bars that move while it plays. Before anything is known it says so quietly instead of staying blank.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NowPlayingCard(media: com.williamsfyi.keyboardmouse.NowPlaying.Media) {
    val scheme = MaterialTheme.colorScheme
    val hasTrack = media.known && (media.title.isNotBlank() || media.app.isNotBlank())
    androidx.compose.material3.Card(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = if (hasTrack) scheme.primaryContainer else scheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            // The "artwork": a soft expressive shape with a note, in the card's accent.
            val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "art")
            val angle by spin.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(12_000, easing = androidx.compose.animation.core.LinearEasing)), label = "angle")
            Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Surface(
                    shape = androidx.compose.material3.MaterialShapes.Cookie9Sided.toShape(),
                    color = if (hasTrack) scheme.primary else scheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxSize().graphicsLayer { rotationZ = if (media.playing) angle else 0f },
                ) {}
                Icon(Icons.Rounded.MusicNote, null, tint = if (hasTrack) scheme.onPrimary else scheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
            }
            Column(Modifier.weight(1f).padding(start = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when { !media.known -> "Now playing"; media.playing -> "Playing"; hasTrack -> "Paused"; else -> "Nothing playing" },
                        style = MaterialTheme.typography.labelLarge, color = if (hasTrack) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    )
                    if (media.playing) { Spacer(Modifier.width(8.dp)); Bars(scheme.onPrimaryContainer) }
                }
                Text(
                    if (hasTrack) media.title.ifBlank { media.app } else if (media.known) "Start something on the computer" else "Shows here when the computer shares it",
                    style = if (hasTrack) MaterialTheme.typography.titleLargeEmphasized else MaterialTheme.typography.bodyMedium,
                    color = if (hasTrack) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                )
                if (hasTrack && media.artist.isNotBlank()) Text(media.artist, style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onPrimaryContainer.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (hasTrack && media.app.isNotBlank() && media.title.isNotBlank()) {
                    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(50), color = scheme.primary.copy(alpha = 0.16f), modifier = Modifier.padding(top = 8.dp)) {
                        Text(media.app.substringAfterLast('.').removeSuffix(".exe").replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.labelMedium, color = scheme.onPrimaryContainer, maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }
    }
}

/** Three little bars bouncing out of step, while something plays. */
@Composable
private fun Bars(color: androidx.compose.ui.graphics.Color) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "bars")
    Row(Modifier.height(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        listOf(520, 380, 650).forEach { ms ->
            val h by t.animateFloat(0.25f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(ms), androidx.compose.animation.core.RepeatMode.Reverse), label = "bar")
            Box(Modifier.width(3.dp).fillMaxHeight(h).clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).background(color))
        }
    }
}
