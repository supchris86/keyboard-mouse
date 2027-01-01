package com.williamsfyi.keyboardmouse.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DesktopMac
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.williamsfyi.keyboardmouse.Bluetooth
import com.williamsfyi.keyboardmouse.Computer
import com.williamsfyi.keyboardmouse.Computers
import com.williamsfyi.keyboardmouse.Discovery
import com.williamsfyi.keyboardmouse.Link
import com.williamsfyi.keyboardmouse.viaOf
import kotlinx.coroutines.delay

/** Every computer: saved ones first (with where each was last seen), then ones found on the network. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ComputersScreen(bluetoothAllowed: Boolean, onAllow: () -> Unit, onOpen: () -> Unit, onSettings: () -> Unit) {
    val computers by Computers.all.collectAsState()
    val seen by Discovery.seen.collectAsState()
    val link by Link.state.collectAsState()
    val problem by Discovery.problem.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Computer?>(null) }
    val nearby by Bluetooth.found.collectAsState()
    val settings by com.williamsfyi.keyboardmouse.Prefs.settings.collectAsState()
    val by = settings.connectBy
    DisposableEffect(by.wifi) { if (by.wifi) Discovery.startScan(); onDispose { if (by.wifi) Discovery.stopScan() } }
    DisposableEffect(bluetoothAllowed, by.bluetooth) { if (by.bluetooth) Bluetooth.startScan(); onDispose { if (by.bluetooth) Bluetooth.stopScan() } }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val found = remember(seen, computers, now, by) { if (by.wifi) Discovery.unsaved() else emptyList() }
    // A computer found both ways is one card (Wi-Fi first); the Bluetooth list keeps only the others.
    val bleAll = remember(nearby, computers, now, by) { if (by.bluetooth) Bluetooth.unsaved() else emptyList() }
    val bleByName = bleAll.associateBy { Computer.idFor(it.name) }
    val bleFound = bleAll.filter { b -> found.none { Computer.idFor(it.name) == Computer.idFor(b.name) } }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Keyboard & Mouse") },
                subtitle = { Text("Computers running Remote Mouse") },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, "Settings") } },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { adding = true }, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("Add by address") })
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { LocalNetworkNotice(onAllow) }
            if (by.wifi) problem?.let { p -> item { OutlinedCard(Modifier.fillMaxWidth()) { Text(p, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp)) } } }
            items(computers, key = { it.id }) { c ->
                val live = c.allAddresses.mapNotNull { a -> seen[a]?.takeIf { now - it.at < 8000 } }.maxByOrNull { it.at }
                    ?: seen.values.filter { Computer.idFor(it.name) == c.id && now - it.at < 8000 }.maxByOrNull { it.at }
                val bleLive = c.ble != null && now - Bluetooth.lastSeen(c.ble) < 20_000
                ComputerCard(c, live, bleLive, link, onConnect = { Link.connect(c); onOpen() }, onEdit = { editing = c })
            }
            if (found.isNotEmpty()) {
                item { Text("Found on this network", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, start = 4.dp)) }
                items(found, key = { "found-" + it.address }) { s ->
                    val ble = bleByName[Computer.idFor(s.name)]
                    OutlinedCard(onClick = {
                        val c = Computer(Computer.idFor(s.name), s.name, addresses = listOf(s.address), ble = ble?.mac, lastUsed = System.currentTimeMillis())
                        Computers.save(c); Link.connect(c); onOpen()
                    }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Computer, null)
                            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                                Text(s.name, style = MaterialTheme.typography.titleMedium)
                                Text("${viaOf(s.address)} · ${s.address}" + (if (ble != null) " · Bluetooth" else ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("Connect", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            if (bleFound.isNotEmpty()) {
                item { Text("Nearby by Bluetooth", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, start = 4.dp)) }
                items(bleFound, key = { "ble-" + it.mac }) { f ->
                    OutlinedCard(onClick = {
                        val c = Computer(Computer.idFor(f.name), f.name, ble = f.mac, lastUsed = System.currentTimeMillis())
                        Computers.save(c); Link.connect(c); onOpen()
                    }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Bluetooth, null)
                            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                                Text(f.name, style = MaterialTheme.typography.titleMedium)
                                Text(when {
                                    f.confirmed -> "Bluetooth · " + signal(f.rssi)
                                    f.paired -> "Paired by Bluetooth · checked when you connect"
                                    else -> "Bluetooth · checked when you connect"
                                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("Connect", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            if (!by.bluetooth) Unit
            else if (!bluetoothAllowed) item {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bluetooth, null)
                        Text("Find computers by Bluetooth too", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(horizontal = 16.dp))
                        TextButton(onClick = onAllow) { Text("Allow") }
                    }
                }
            } else if (!Bluetooth.isOn()) item {
                Text("Bluetooth is off, so computers nearby by Bluetooth aren't shown.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
            }
            if (computers.isEmpty() && found.isEmpty() && bleFound.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
                        Surface(shape = MaterialShapes.Cookie9Sided.toShape(), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxSize()) {}
                        LoadingIndicator(Modifier.size(56.dp))
                    }
                    Text("Looking for computers…", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 20.dp))
                    Text("Open Remote Mouse on the computer and keep it on the same network, or add it by address (its Tailscale address works from anywhere).",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, start = 24.dp, end = 24.dp))
                }
            }
        }
    }
    if (adding) AddressDialog(null, onDismiss = { adding = false })
    editing?.let { c -> AddressDialog(c, onDismiss = { editing = null }) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ComputerCard(c: Computer, live: Discovery.Seen?, bleLive: Boolean, link: Link.State, onConnect: () -> Unit, onEdit: () -> Unit) {
    val current = link.computer?.id == c.id && link.phase != Link.Phase.Idle
    var menu by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf(false) }
    ElevatedCard(onClick = onConnect, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = MaterialShapes.Cookie6Sided.toShape(), color = if (current || live != null || bleLive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(when (c.os) { "Mac" -> Icons.Rounded.DesktopMac; "Linux" -> Icons.Rounded.Terminal; else -> Icons.Rounded.DesktopWindows }, null)
                }
            }
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(c.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = when {
                    current && link.connected -> if (link.via == "Bluetooth") "Connected · Bluetooth" else "Connected · ${link.via} · ${link.address}"
                    current -> "Connecting…"
                    live != null -> "Online · ${viaOf(live.address)} · ${live.address}" + (if (bleLive) " · Bluetooth" else "")
                    bleLive -> "Nearby · Bluetooth"
                    else -> "Not seen right now" + (c.addresses.firstOrNull()?.let { " · last at $it" } ?: "")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (live != null || bleLive || (current && link.connected)) { Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)); Spacer(Modifier.width(6.dp)) }
                    Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (live == null && !bleLive && !current && c.mac != null) {
                    FilledTonalButton(onClick = { Discovery.wake(c); Link.connect(c) }, modifier = Modifier.padding(top = 8.dp)) {
                        Icon(Icons.Rounded.PowerSettingsNew, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Wake")
                    }
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Name and addresses") }, onClick = { menu = false; onEdit() })
                    if (c.mac != null) DropdownMenuItem(text = { Text("Wake") }, onClick = { menu = false; Discovery.wake(c) })
                    DropdownMenuItem(text = { Text("Forget") }, onClick = { menu = false; forget = true })
                }
            }
        }
    }
    if (forget) AlertDialog(
        onDismissRequest = { forget = false },
        title = { Text("Forget ${c.name}?") },
        text = { Text("It will show up again when it's found on the network.") },
        confirmButton = { TextButton(onClick = { forget = false; if (current) Link.disconnect(); Computers.forget(c.id) }) { Text("Forget") } },
        dismissButton = { TextButton(onClick = { forget = false }) { Text("Cancel") } },
    )
}

/**
 * Adds a computer by address, or edits one's name and extra addresses. An address can be a Tailscale address
 * (100.x.y.z) or MagicDNS name, which reaches the computer from anywhere.
 */
@Composable
private fun AddressDialog(c: Computer?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(c?.name ?: "") }
    var addresses by remember { mutableStateOf((c?.manual ?: emptyList()).joinToString("\n")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (c == null) "Add a computer" else "Name and addresses") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name (as Remote Mouse shows it)") }, singleLine = true)
                OutlinedTextField(addresses, { addresses = it }, label = { Text("Addresses, one per line") },
                    supportingText = { Text("A local address, a Tailscale address (100.x.y.z) or name (pc.tailnet.ts.net).") }, minLines = 2)
                if (c != null && c.addresses.isNotEmpty()) Text("Also tried: " + c.addresses.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank() || addresses.isNotBlank(), onClick = {
                val list = addresses.split('\n', ',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                val n = name.trim().ifEmpty { list.firstOrNull() ?: "Computer" }
                if (c == null) {
                    val id = Computer.idFor(n)
                    val old = Computers.get(id)
                    Computers.save((old ?: Computer(id, n)).copy(name = n, manual = ((old?.manual ?: emptyList()) + list).distinct(), lastUsed = System.currentTimeMillis()))
                    list.forEach { Discovery.ping(it) }
                } else {
                    // The name is only what's shown: the computer is still found by the name its server announces.
                    Computers.save(c.copy(name = n, manual = list))
                    list.forEach { Discovery.ping(it) }
                }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A Bluetooth signal strength in words. */
private fun signal(rssi: Int) = when {
    rssi > -60 -> "strong signal"
    rssi > -75 -> "good signal"
    else -> "weak signal"
}
