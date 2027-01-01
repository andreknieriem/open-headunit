package com.andrerinas.openheadunit.connection.bluetooth.goc

/**
 * Spots a `gocsdk` unit paging a paired phone that never connects, from `com.bt.bc03`'s broadcasts.
 * Each failed try ends in a hands-free release with no disconnect beside it; a real disconnect sends one.
 */
class VendorBtRetryLoopDetector {

    enum class Verdict { NONE, RAISE, CLEAR }

    private val bareReleases = ArrayList<Long>()
    private var lastDisconnectAtMs = Long.MIN_VALUE / 2

    fun onRelease(nowMs: Long): Verdict {
        if (nowMs - lastDisconnectAtMs <= PAIR_MS) return Verdict.NONE
        bareReleases.add(nowMs)
        while (bareReleases.isNotEmpty() && nowMs - bareReleases[0] > WINDOW_MS) bareReleases.removeAt(0)
        return if (bareReleases.size >= RELEASES_TO_RAISE) Verdict.RAISE else Verdict.NONE
    }

    /** [event] is bc03's `extra_bt_connection_event`: 1 connected, 0 disconnected. */
    fun onConnectionChange(event: Int, nowMs: Long): Verdict {
        if (event == 1) {
            bareReleases.clear()
            return Verdict.CLEAR
        }
        lastDisconnectAtMs = nowMs
        // The disconnect can land just after its own release.
        if (bareReleases.isNotEmpty() && nowMs - bareReleases[bareReleases.size - 1] <= PAIR_MS) {
            bareReleases.removeAt(bareReleases.size - 1)
        }
        return Verdict.NONE
    }

    companion object {
        /** The retry settles at one try per 96 s, so 4 bare releases in 10 min is the loop, not a one-off. */
        const val RELEASES_TO_RAISE = 4
        const val WINDOW_MS = 600_000L
        const val PAIR_MS = 2_000L

        const val ACTION_HFP_RELEASE = "com.bt.ACTION_BT_HFP_RELEASE"
        const val ACTION_CONNECTION_CHANGE = "com.bt.ACTION_BT_CONNECTION_CHANGE"
        const val EXTRA_CONNECTION_EVENT = "extra_bt_connection_event"
    }
}
