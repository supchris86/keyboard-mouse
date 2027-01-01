package com.williamsfyi.keyboardmouse

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Quick Settings: shows the computer and the connection; tap to open the touchpad, or to disconnect when connected. */
class KmTile : TileService() {
    private var job: Job? = null

    override fun onStartListening() {
        job = CoroutineScope(Dispatchers.Main).launch { Link.state.collect { update(it) } }
    }

    override fun onStopListening() { job?.cancel(); job = null }

    override fun onClick() {
        if (Link.state.value.connected) { Link.disconnect(); return }
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.EXTRA_REMOTE, true)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }

    private fun update(s: Link.State) {
        val t = qsTile ?: return
        val name = s.computer?.name ?: Computers.get(Prefs.now.lastComputer)?.name
        t.label = name ?: "Keyboard & Mouse"
        t.state = if (s.connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = when (s.phase) {
            Link.Phase.Connected -> "Connected"
            Link.Phase.Connecting, Link.Phase.Reconnecting -> "Connecting…"
            Link.Phase.NotFound -> "Can't reach"
            else -> "Tap to connect"
        }
        t.updateTile()
    }
}
