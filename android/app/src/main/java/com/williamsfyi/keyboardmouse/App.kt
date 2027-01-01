package com.williamsfyi.keyboardmouse

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Starts everything once per process, and decides how long the connection lives: while the app is on screen,
 * and — with "Stay connected in the background" on — until you disconnect, with a notification (which keeps
 * Android from stopping it, and has play/pause and volume buttons).
 */
class App : Application() {
    private val main = Handler(Looper.getMainLooper())
    private var visible = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** With the app closed and background off: let go of the computer a minute later. */
    private val letGo = Runnable { if (visible == 0 && !Prefs.now.background) Link.disconnect() }

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Computers.init(this)
        Discovery.init(this)
        Bluetooth.init(this)
        Link.init(this)
        NowPlaying.init()
        Pebble.init(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { visible++; main.removeCallbacks(letGo) }
            override fun onActivityStopped(a: Activity) { visible--; if (visible == 0) main.postDelayed(letGo, 60_000) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        // The notification (and so the background connection) follows the connection and the setting.
        scope.launch {
            Link.state.map { it.phase != Link.Phase.Idle && it.phase != Link.Phase.NeedsPassword }
                .distinctUntilChanged()
                .collectLatest { on -> if (on) startBackgroundIfWanted() else stopService(android.content.Intent(this@App, LinkService::class.java)) }
        }
        scope.launch {
            Prefs.settings.map { it.background }.distinctUntilChanged().collectLatest { bg ->
                if (bg) startBackgroundIfWanted() else stopService(android.content.Intent(this@App, LinkService::class.java))
            }
        }
    }

    private fun startBackgroundIfWanted() {
        if (!Prefs.now.background || Link.state.value.phase == Link.Phase.Idle) return
        runCatching { ContextCompat.startForegroundService(this, android.content.Intent(this, LinkService::class.java)) }
    }
}
