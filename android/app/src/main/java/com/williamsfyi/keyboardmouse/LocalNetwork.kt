package com.williamsfyi.keyboardmouse

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Android 17's local network permission. Without it every packet to the home network (and Tailscale) is
 * refused, so the computers can't be found or reached. Asked for when the app opens; shown as a card until given.
 */
object LocalNetwork {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    private val _granted = MutableStateFlow(true)
    val granted: StateFlow<Boolean> = _granted

    fun needed() = Build.VERSION.SDK_INT >= 37

    fun check(context: Context): Boolean {
        val ok = !needed() || context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
        val was = _granted.value
        _granted.value = ok
        if (ok && !was) { Discovery.helloEverywhere(); Link.retryNow() }
        return ok
    }
}
