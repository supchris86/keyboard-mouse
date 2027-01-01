package com.williamsfyi.keyboardmouse

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Quick Settings tiles, for getting to the remote as fast as possible: the connection to the last computer starts
 * the moment a tile is tapped, while the remote opens, so it's usually ready by the time it's on screen.
 * Touchpad, Keyboard (the phone's keyboard already up) and Media open the remote at that place; Play/Pause
 * works without opening anything. Long-press any of them for the list of computers.
 */
object Tiles {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Connects to the last computer now, if it isn't already. */
    fun warmUp(): Boolean {
        val last = Computers.get(Prefs.now.lastComputer) ?: return false
        if (Link.state.value.phase == Link.Phase.Idle || Link.state.value.computer?.id != last.id) Link.connect(last)
        return true
    }

    fun open(service: TileService, start: String) {
        warmUp()
        val i = Intent(service, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(MainActivity.EXTRA_REMOTE, true).putExtra(MainActivity.EXTRA_START, start)
        if (Build.VERSION.SDK_INT >= 34) service.startActivityAndCollapse(
            PendingIntent.getActivity(service, start.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") service.startActivityAndCollapse(i)
    }

    /** Sends [cmd], connecting first if needed (waits up to 8 s). */
    fun sendSoon(cmd: String, after: () -> Unit = {}) {
        if (Link.state.value.connected) { Link.send(cmd); after(); return }
        if (!warmUp()) return
        scope.launch {
            withTimeoutOrNull(8000) { Link.state.first { it.connected } } ?: return@launch
            Link.send(cmd); after()
        }
    }

    fun status(s: Link.State): String = when (s.phase) {
        Link.Phase.Connected -> "Connected"
        Link.Phase.Connecting, Link.Phase.Reconnecting -> "Connecting…"
        Link.Phase.NotFound -> "Can't reach"
        else -> if (Prefs.now.lastComputer == null) "Pick a computer" else "Tap to open"
    }

    fun computerName(s: Link.State) = s.computer?.name ?: Computers.get(Prefs.now.lastComputer)?.name
}

/** Shared: follows the connection while Quick Settings is open. */
abstract class KmTileBase : TileService() {
    private var job: Job? = null
    abstract fun render(t: Tile, s: Link.State)

    override fun onStartListening() {
        job = CoroutineScope(Dispatchers.Main).launch {
            kotlinx.coroutines.flow.combine(Link.state, NowPlaying.media) { s, _ -> s }.collect { s -> qsTile?.let { render(it, s); it.updateTile() } }
        }
    }
    override fun onStopListening() { job?.cancel(); job = null }

    protected fun openOrPick(start: String) {
        if (Prefs.now.lastComputer == null) Tiles.open(this, "computers") else Tiles.open(this, start)
    }
    protected fun sub(t: Tile, text: String) { if (Build.VERSION.SDK_INT >= 29) t.subtitle = text }
}

/** The computer's name and connection; tap to open the touchpad (connecting at once). */
class KmTile : KmTileBase() {
    override fun onClick() = openOrPick("touchpad")
    override fun render(t: Tile, s: Link.State) {
        t.label = Tiles.computerName(s) ?: "Keyboard & Mouse"
        t.state = if (s.connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        sub(t, Tiles.status(s))
    }
}

/** Tap to open the remote with the phone's keyboard already up, for typing straight away. */
class KeyboardTile : KmTileBase() {
    override fun onClick() = openOrPick("type")
    override fun render(t: Tile, s: Link.State) {
        t.label = "Type"
        t.state = if (s.connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        sub(t, Tiles.computerName(s) ?: "Keyboard & Mouse")
    }
}

/** Tap to open the media remote (now playing, volume). */
class MediaTile : KmTileBase() {
    override fun onClick() = openOrPick("media")
    override fun render(t: Tile, s: Link.State) {
        t.label = "Media remote"
        t.state = if (s.connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        sub(t, NowPlaying.media.value.title.ifBlank { null } ?: Tiles.computerName(s) ?: "Keyboard & Mouse")
    }
}

/** Play/Pause on the computer without opening anything (connects first if needed). */
class PlayPauseTile : KmTileBase() {
    override fun onClick() {
        if (Prefs.now.lastComputer == null) { Tiles.open(this, "computers"); return }
        Tiles.sendSoon(Protocol.PLAY_PAUSE) { NowPlaying.toggled() }
    }
    override fun render(t: Tile, s: Link.State) {
        val m = NowPlaying.media.value
        val playing = m.known && m.playing
        t.label = if (playing) "Pause" else "Play"
        t.icon = Icon.createWithResource(this, if (playing) R.drawable.ic_tile_pause else R.drawable.ic_tile_play)
        t.state = if (s.connected && playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        sub(t, m.title.ifBlank { null } ?: Tiles.computerName(s) ?: "Keyboard & Mouse")
    }
}
