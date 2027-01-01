package com.williamsfyi.keyboardmouse

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the connection while the app is closed, with play/pause and volume on the notification. */
class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Connection", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while Keyboard & Mouse stays connected to a computer in the background"
            setShowBadge(false)
        })
        ServiceCompat.startForeground(this, ID, build(Link.state.value),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        scope.launch { Link.state.collect { nm.notify(ID, build(it)) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PLAY -> { Link.send(Protocol.PLAY_PAUSE); NowPlaying.toggled() }
            DOWN -> Link.send(Protocol.VOLUME_DOWN)
            UP -> Link.send(Protocol.VOLUME_UP)
            NEXT -> Link.send(Protocol.NEXT)
            STOP -> { Link.disconnect(); stopSelf() }
        }
        return START_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun action(a: String) = PendingIntent.getService(this, a.hashCode(), Intent(this, LinkService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)

    private fun build(s: Link.State): Notification {
        val name = s.computer?.name ?: "your computer"
        val text = when (s.phase) {
            Link.Phase.Connected -> "Connected" + (s.via?.let { " · $it" } ?: "")
            Link.Phase.Connecting -> "Connecting…"
            Link.Phase.Reconnecting -> "Reconnecting…"
            Link.Phase.NotFound -> "Can't reach it right now; still trying"
            else -> "Not connected"
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(name)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Vol −", action(DOWN))
            .addAction(0, "Play/Pause", action(PLAY))
            .addAction(0, "Vol +", action(UP))
            .addAction(0, "Disconnect", action(STOP))
            .build()
    }

    companion object {
        const val CHANNEL = "connection"
        const val ID = 7
        const val PLAY = "play"; const val DOWN = "down"; const val UP = "up"; const val NEXT = "next"; const val STOP = "stop"
    }
}
