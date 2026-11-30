package com.andrerinas.openheadunit.device

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import com.andrerinas.openheadunit.utils.AppLog

internal class LynkCoWifiHack(private val appContext: Context) : DeviceHack {
    override val id = ID
    private var active = false

    override fun start() {
        if (active) return
        active = true
        IpcpServiceFlag.clear(appContext)
        enableWifiOnce()
    }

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
        active = false
    }

    companion object {
        const val ID = "lynk_co.wifi_ipcp_service"
        private const val TAG = "LynkCoWifi"
    }
}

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
