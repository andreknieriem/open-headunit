package com.andrerinas.openheadunit.connection.wifi.scan

import android.content.Context
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings

/**
 * Reads read-only Android background scan sources without mutating user-owned settings.
 *
 * Kept out of pure Kotlin policy objects so both diagnostics and settings UI share the same
 * API-level guards and Android 11+ airplane-mode handling.
 */
internal object ScanSourceProbe {

    data class Snapshot(
        val networkLocationEnabled: Boolean?,
        val wifiScanAlwaysAvailable: Boolean?
    )

    fun read(context: Context): Snapshot {
        val app = context.applicationContext
        val networkLocation = runCatching {
            val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            lm?.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
        @Suppress("DEPRECATION")
        val scanAlways = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
            // Android 11+ incorporates airplane mode into WifiManager.isScanAlwaysAvailable,
            // so a false result while airplane mode is enabled cannot confirm the stored setting.
            val hiddenByAirplaneMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    Settings.Global.getInt(
                        app.contentResolver,
                        Settings.Global.AIRPLANE_MODE_ON,
                        0
                    ) != 0
                }.getOrDefault(false)
            } else {
                false
            }
            if (hiddenByAirplaneMode) {
                null
            } else {
                runCatching {
                    val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    wm?.isScanAlwaysAvailable
                }.getOrNull()
            }
        } else {
            null
        }
        return Snapshot(
            networkLocationEnabled = networkLocation,
            wifiScanAlwaysAvailable = scanAlways
        )
    }
}
