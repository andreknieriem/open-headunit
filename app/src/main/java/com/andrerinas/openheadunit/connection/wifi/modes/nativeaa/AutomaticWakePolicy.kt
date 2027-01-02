package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import com.andrerinas.openheadunit.utils.Settings

/**
 * Whether the phone is woken by itself. Only after a wireless session or none: after a wired one
 * it dials in or the user asks.
 */
object AutomaticWakePolicy {
    fun wakes(lastConnectionType: String): Boolean = lastConnectionType.isEmpty() ||
        lastConnectionType == Settings.CONNECTION_TYPE_WIFI || lastConnectionType == Settings.CONNECTION_TYPE_NEARBY

    /** "Always" holds every phone until a pick, so it must ask; its selector wakes nothing by itself. */
    fun asksDriverAtStartup(mode: NativeDriverSelectionPolicy.Mode, lastConnectionType: String): Boolean =
        mode == NativeDriverSelectionPolicy.Mode.ALWAYS || wakes(lastConnectionType)
}
