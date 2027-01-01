package com.andrerinas.openheadunit.utils

/**
 * Determines the order and conditions under which hotspot invocation mechanisms
 * are attempted.
 *
 * Background:
 * On Android 11+ (API 30 / Build.VERSION_CODES.R), the official TetheringManager API is preferred.
 * On earlier Android versions, or if TetheringManager reflection fails, the app falls back to
 * ConnectivityManager's reflection path (startTethering).
 * Finally, if ConnectivityManager is unavailable or fails, it falls back to legacy
 * WifiManager.setWifiApEnabled.
 *
 * Crucially, these mechanisms must be attempted sequentially as FALLBACKS:
 * once a mechanism successfully posts a start/stop request without throwing, subsequent
 * mechanisms must NOT be invoked. Concurrently invoking multiple mechanisms (e.g. TetheringManager
 * and ConnectivityManager ~20-40ms apart) causes the OS tethering service to abort or tear down
 * the soft AP that was just starting up (#1230).
 */
object HotspotDispatchPolicy {

    enum class Method {
        TETHERING_MANAGER,
        CONNECTIVITY_MANAGER,
        LEGACY_WIFI_MANAGER
    }

    /**
     * Returns the list of invocation methods to attempt in order of priority.
     *
     * @param sdkInt Build.VERSION.SDK_INT
     * @param hasWriteSettings whether WRITE_SETTINGS permission is granted
     */
    fun candidateMethods(sdkInt: Int, hasWriteSettings: Boolean): List<Method> {
        val list = mutableListOf<Method>()
        if (sdkInt >= 30 /* Build.VERSION_CODES.R */) {
            list.add(Method.TETHERING_MANAGER)
        }
        if (hasWriteSettings) {
            list.add(Method.CONNECTIVITY_MANAGER)
            list.add(Method.LEGACY_WIFI_MANAGER)
        }
        return list
    }

    /**
     * Determines whether subsequent candidate methods should be skipped given the result
     * of the last attempted method.
     *
     * If an invocation method returned true (request was posted without throwing),
     * it must NOT be followed by another method call.
     */
    fun shouldStopAfterAttempt(attemptSucceeded: Boolean): Boolean = attemptSucceeded

    /** Whether this app can start tethering at all; [NOT_KNOWN] keeps today's behaviour. */
    enum class StartAbility { CANNOT, NOT_KNOWN }

    enum class StartPlan { ALREADY_UP, REFUSE, TRY }

    enum class UpVerdict { ACCEPT, FAIL, SWITCH_OFF_AND_BLOCK }

    /**
     * The probe is `ConnectivityManager.isTetheringSupported()`, the check `startTethering` fails
     * on. Only Android 7 refuses an app there, so a refusal on any other version is no verdict.
     */
    fun probeApplies(sdkInt: Int, hasWriteSettings: Boolean): Boolean =
        hasWriteSettings && sdkInt in 24..25 /* Build.VERSION_CODES.N and N_MR1 */

    /** A SecurityException, bare or wrapped by reflection, is "cannot". Anything else is not known. */
    fun startAbility(failure: Throwable?): StartAbility {
        var cause = failure
        var depth = 0
        while (cause != null && depth++ < 5) {
            if (cause is SecurityException) return StartAbility.CANNOT
            cause = cause.cause
        }
        return StartAbility.NOT_KNOWN
    }

    /**
     * What a start request does first. A unit that cannot start tethering keeps a good access
     * point as it is, and after one failed fallback ([blocked]) is not asked again.
     */
    fun beforeStart(ability: StartAbility, blocked: Boolean, apUp: Boolean, addressed: Boolean?): StartPlan = when {
        ability != StartAbility.CANNOT -> StartPlan.TRY
        apUp && addressed != false -> StartPlan.ALREADY_UP
        blocked -> StartPlan.REFUSE
        else -> StartPlan.TRY
    }

    /**
     * What to make of an access point that is up. Only a unit that cannot start tethering is judged
     * by its address; every other unit accepts it, as before. [addressed] is null when the
     * interfaces could not be read, which is not a failure. [stillUp] is read after the address
     * wait: an access point that fell meanwhile is a plain failure and proves nothing about the unit.
     */
    fun afterUp(ability: StartAbility, addressed: Boolean?, stillUp: Boolean): UpVerdict = when {
        ability != StartAbility.CANNOT || addressed != false -> UpVerdict.ACCEPT
        !stillUp -> UpVerdict.FAIL
        else -> UpVerdict.SWITCH_OFF_AND_BLOCK
    }
}
