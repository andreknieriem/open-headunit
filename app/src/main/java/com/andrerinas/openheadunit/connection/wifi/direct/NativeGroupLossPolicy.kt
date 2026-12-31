package com.andrerinas.openheadunit.connection.wifi.direct

/**
 * Some platforms remove our group on their own, and the connection broadcast is all that says so.
 * Credentials left standing after it send the phone to a network that no longer exists.
 */
object NativeGroupLossPolicy {

    fun invalidatesOnDisconnect(isNativeMode: Boolean, wasGroupOwner: Boolean): Boolean =
        isNativeMode && wasGroupOwner

    /**
     * Some platforms send the "not connected" broadcast late, while the group is still up. Before the
     * first group info [ourName] is null, so the requested name decides; none means the platform names it.
     */
    fun stillOurs(
        groupPresent: Boolean, isGroupOwner: Boolean, name: String?, ourName: String?, requestedName: String? = null,
    ): Boolean {
        if (!groupPresent || !isGroupOwner || name.isNullOrEmpty()) return false
        val expected = ourName ?: requestedName ?: return true
        return name == expected
    }
}
