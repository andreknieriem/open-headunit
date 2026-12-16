package com.andrerinas.openheadunit.aap

/**
 * How long a silent link may keep its session.
 *
 * A head unit with one radio for WiFi and Bluetooth can stop WiFi for a whole phone call. The phone
 * keeps its side open, so ending ours only costs the driver a reconnect into the same stall.
 * Outside a call a stall is not that, and waiting only prolongs it.
 */
object StalledLinkPolicy {

    /** Silence after which a radio session is ended, call or not. */
    const val RADIO_SILENCE_MS = 60_000L

    /** A read gives up after the watch, which polls once a second and logs why the session ended. */
    const val RADIO_READ_TIMEOUT_MS = 65_000

    /** Silence outside a call after which a radio session is ended. */
    const val STALL_SILENCE_MS = 15_000L

    /** Silence after which a phone that starts over has left the old session. */
    const val ABANDONED_SILENCE_MS = 10_000L

    /** Only a radio link stalls and comes back, so USB and loopback keep their [usualMs]. */
    fun readTimeoutMs(usualMs: Int, overRadio: Boolean): Int =
        if (overRadio) RADIO_READ_TIMEOUT_MS else usualMs

    /**
     * Whether a silent radio session ends now. [lastHeardMs] is the last byte or message (0 when
     * unknown). Outside a call the silence counts from the later of that and [callEndedAtMs];
     * past [RADIO_SILENCE_MS] it ends in any case, and past [ABANDONED_SILENCE_MS] if
     * [phoneStartedOver]: it opened a new connection or closed its Bluetooth channel, and nothing
     * arrived on this one since.
     */
    fun endsSession(
        inCall: Boolean, lastHeardMs: Long, callEndedAtMs: Long, nowMs: Long, phoneStartedOver: Boolean = false,
    ): Boolean {
        if (lastHeardMs <= 0L) return false
        val limitMs = if (phoneStartedOver) ABANDONED_SILENCE_MS else RADIO_SILENCE_MS
        if (nowMs - lastHeardMs >= limitMs) return true
        return !inCall && nowMs - maxOf(lastHeardMs, callEndedAtMs) >= STALL_SILENCE_MS
    }
}
