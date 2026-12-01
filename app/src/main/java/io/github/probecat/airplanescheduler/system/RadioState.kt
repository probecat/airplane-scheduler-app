package io.github.probecat.airplanescheduler.system

import android.content.Context
import android.net.wifi.WifiManager
import android.provider.Settings
import io.github.probecat.airplanescheduler.core.Engine

// Reading radio state works without a switcher.
object RadioState {
    fun device(context: Context) = Engine.Device(airplaneOn(context), wifiOn(context))

    fun airplaneOn(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1

    fun wifiOn(context: Context): Boolean = context.getSystemService(WifiManager::class.java).isWifiEnabled
}
