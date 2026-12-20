package com.andrerinas.openheadunit.connection.wifi.scan

/**
 * Classifies Android location and background Wi-Fi scanning sources that remain outside Shizuku's
 * `allowAutojoinGlobal` control (such as Google Play Services Location Accuracy), so the settings
 * screen can show observed status without modifying user-owned system settings.
 */
internal object ScanLocationGuidancePolicy {
    enum class Status {
        /** Network location (Google Location Accuracy) is on and can trigger periodic scans. */
        NETWORK_LOCATION_ON,
        /** Network location is off or unreadable, but background Wi-Fi scanning is enabled. */
        SCAN_ALWAYS_ONLY,
        /** Both observed background location and Wi-Fi scan sources are confirmed off. */
        QUIET,
        /** At least one source could not be read and neither is confirmed active. */
        UNKNOWN
    }

    fun assess(
        networkLocationEnabled: Boolean?,
        wifiScanAlwaysAvailable: Boolean?
    ): Status = when {
        networkLocationEnabled == true -> Status.NETWORK_LOCATION_ON
        wifiScanAlwaysAvailable == true -> Status.SCAN_ALWAYS_ONLY
        networkLocationEnabled == false && wifiScanAlwaysAvailable == false -> Status.QUIET
        else -> Status.UNKNOWN
    }
}
