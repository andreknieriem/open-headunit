package com.andrerinas.openheadunit.connection.self

import com.andrerinas.openheadunit.utils.ConnectionIssue

/** The legacy launch needs a non-null `activeNetwork`, so it needs the tun; the 5277 route does not. */
object SelfLaunchRoutePolicy {

    /** Android Auto's CDM registration call is gated on API 33 in every decompiled build. */
    private const val CDM_ROLE_MIN_SDK = 33

    /** What the package manager says about Android Auto's CDM permissions and install time. */
    data class AaRoleReads(val profileGranted: Boolean, val selfManagedGranted: Boolean, val aaUpdateTime: Long)

    /** True on API 33+ when either CDM permission is denied. Null reads (unreadable) give false. */
    fun lacksProjectionRole(sdkInt: Int, reads: AaRoleReads?): Boolean =
        reads != null && sdkInt >= CDM_ROLE_MIN_SDK && !(reads.profileGranted && reads.selfManagedGranted)

    /** True only when a session formed under this Android Auto install and this API level. */
    fun formedBefore(reads: AaRoleReads?, sdkInt: Int, storedAaUpdateTime: Long, storedSdk: Int): Boolean =
        reads != null && storedAaUpdateTime != 0L &&
            reads.aaUpdateTime == storedAaUpdateTime && sdkInt == storedSdk

    /**
     * The record a failed handshake raises. The role record only for the loopback server;
     * a remote phone on 5277 keeps the deaf-server rule. Null raises nothing.
     */
    fun failureRecord(
        endpoint: String?,
        loopback: Boolean,
        silent: Boolean,
        lacksRole: Boolean,
        formedBefore: Boolean
    ): ConnectionIssue? {
        if (endpoint?.endsWith(":5277") != true) return null
        if (loopback && lacksRole && !formedBefore) return ConnectionIssue.AA_LACKS_PROJECTION_ROLE
        return if (silent) ConnectionIssue.HEADUNIT_SERVER_NOT_ANSWERING else null
    }

    /**
     * Null when Android Auto is not installed: there is nothing to launch, so Self Mode refuses
     * before any launcher. An unreadable version stays [SelfLaunchPath.LEGACY], which keeps the VPN.
     */
    fun pathFor(aaInstalled: Boolean, aaVersionName: String?): SelfLaunchPath? {
        if (!aaInstalled) return null
        val parts = (aaVersionName ?: "").split(".")
        val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return if (major > 17 || (major == 17 && minor >= 4)) SelfLaunchPath.HEADUNIT_SERVER
        else SelfLaunchPath.LEGACY
    }

    fun needsDummyVpn(path: SelfLaunchPath?, offline: Boolean, vpnAvailable: Boolean): Boolean =
        path == SelfLaunchPath.LEGACY && offline && vpnAvailable
}
