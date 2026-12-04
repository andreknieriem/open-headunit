package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

/**
 * Pure policy for classifying a paired Bluetooth phone as Android Auto vs Apple CarPlay
 * and coordinating background CarPlay probing with the multi-driver selector.
 */
object DriverPlatformPolicy {

    enum class Platform { ANDROID_AUTO, CARPLAY }

    /** Apple iAP2 & Wireless CarPlay Bluetooth RFCOMM service UUIDs (lowercase). */
    val CARPLAY_UUIDS: Set<String> = setOf(
        "00000000-deca-fade-deca-deafdecacafe",
        "00000000-deca-fade-deca-deafdecacaff",
        "ec884348-cd41-40a2-9727-575d50bf1fd3",
    )

    fun detectPlatform(
        mac: String,
        name: String?,
        uuids: Collection<String>?,
        knownCarPlayMacs: Collection<String>,
        provenAaMacs: Collection<String>,
        carPlayEnabled: Boolean,
        androidAutoEnabled: Boolean,
    ): Platform {
        if (!carPlayEnabled) return Platform.ANDROID_AUTO
        if (!androidAutoEnabled) return Platform.CARPLAY
        if (knownCarPlayMacs.any { it.equals(mac, ignoreCase = true) }) return Platform.CARPLAY
        if (provenAaMacs.any { it.equals(mac, ignoreCase = true) }) return Platform.ANDROID_AUTO
        if (uuids.orEmpty().any { it.lowercase() in CARPLAY_UUIDS }) return Platform.CARPLAY
        if (name?.contains("iphone", ignoreCase = true) == true) return Platform.CARPLAY
        return Platform.ANDROID_AUTO
    }

    /**
     * Whether background CarPlay probing / unsolicited AirPlay must wait: either the driver
     * selector prompt is currently visible or an AA pick / cancel hold window is still active.
     */
    fun shouldDeferCarPlay(promptHeld: Boolean, nowMs: Long, holdUntilMs: Long): Boolean =
        promptHeld || nowMs < holdUntilMs
}
