package com.andrerinas.openheadunit.device

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import com.andrerinas.openheadunit.utils.AppLog

/**
 * Lynk & Co units ship a WifiManager whose `mIsIpcpService` flag makes the framework treat the
 * app as the car's IPCP service. That changes how Wi-Fi behaves for this app; clearing the flag
 * once on the process-wide WifiManager instance restores the ordinary behaviour for every caller.
 *
 * The field is modified on the singleton itself, so nothing else in the app needs to route its
 * WifiManager requests through a proxy: every `getSystemService(WIFI_SERVICE)` in this process
 * already returns the patched object.
 */
internal class LynkCoWifiHack(private val appContext: Context) : DeviceHack {
    override val id = ID
    private var active = false

    override fun start() {
        if (active) return
        active = true
        IpcpServiceFlag.clear(appContext)
        enableWifiOnce()
    }

    /**
     * These units come up with the station off; the user asked for it to be on once, at hack
     * start. Not on every WifiManager access: HotspotManager and the Wi-Fi Direct path rely on
     * finding the station off at times, and an unconditional re-enable would fight them.
     */
    @Suppress("DEPRECATION")
    private fun enableWifiOnce() {
        val wifi = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        try {
            when {
                wifi.isWifiEnabled -> AppLog.d("$TAG: Wi-Fi already on")
                wifi.setWifiEnabled(true) -> AppLog.i("$TAG: Wi-Fi enabled")
                else -> AppLog.w("$TAG: could not enable Wi-Fi (CHANGE_WIFI_STATE not granted or refused by the unit)")
            }
        } catch (e: Exception) {
            AppLog.w("$TAG: could not enable Wi-Fi: ${e.message}")
        }
    }

    override fun stop() {
        // The flag lives on a platform object for the life of the process; there is nothing
        // this app can restore without the original value, and the original was "true" only
        // on the ROM this hack exists for. Leaving it cleared is the safe side: a stopped
        // hack must not put back the behaviour the user turned off.
        active = false
    }

    companion object {
        const val ID = "lynk_co.wifi_ipcp_service"
        private const val TAG = "LynkCoWifi"
    }
}

/** Clears `WifiManager.mIsIpcpService` on this process's instance, once per process. */
object IpcpServiceFlag {
    private const val TAG = "LynkCoWifi"
    private const val FIELD = "mIsIpcpService"

    @Volatile
    private var cleared = false

    @SuppressLint("PrivateApi")
    fun clear(context: Context) {
        if (cleared) return
        synchronized(this) {
            if (cleared) return
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: run {
                    AppLog.w("$TAG: WifiManager unavailable, skipping the $FIELD fix")
                    return
                }
            try {
                val field = wifi.javaClass.getDeclaredField(FIELD)
                field.isAccessible = true
                field.setBoolean(wifi, false)
                cleared = true
                AppLog.i("$TAG: cleared WifiManager.$FIELD")
            } catch (_: NoSuchFieldException) {
                // Any other unit. Nothing to fix, and nothing to log as an error.
                cleared = true
                AppLog.d("$TAG: WifiManager.$FIELD not present, nothing to do")
            } catch (e: Exception) {
                AppLog.w("$TAG: could not clear WifiManager.$FIELD: ${e.message}")
            }
        }
    }
}
