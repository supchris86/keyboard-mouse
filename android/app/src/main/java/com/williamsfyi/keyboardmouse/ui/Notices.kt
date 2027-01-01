package com.williamsfyi.keyboardmouse.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.williamsfyi.keyboardmouse.LocalNetwork

/** Shown while Android's local network permission is off: nothing can reach the computers without it. */
@Composable
fun LocalNetworkNotice(onAllow: () -> Unit, modifier: Modifier = Modifier) {
    val granted by LocalNetwork.granted.collectAsState()
    if (granted) return
    ElevatedCard(modifier.fillMaxWidth(), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("Allow local network access", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Text("Android needs your permission before Keyboard & Mouse can find and reach your computers, at home or over Tailscale.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            Button(onClick = onAllow) { Text("Allow") }
        }
    }
}
