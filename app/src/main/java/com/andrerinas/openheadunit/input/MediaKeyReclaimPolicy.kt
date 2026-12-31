package com.andrerinas.openheadunit.input

/**
 * Whether the projection asks its AA outputs to start again after a return to the front, so the
 * platform and the FYT firmware route the steering media keys back to us.
 */
object MediaKeyReclaimPolicy {
    /** The FYT top-task poll runs every 500 ms: wait past two polls before the request. */
    const val FRONT_SETTLE_MS = 1000L
    const val APP_ID_READBACK_MS = 1000L
    private const val UNREADABLE = "unreadable"

    /** Time left of [waitMs] since [sinceMs], clamped to `0..waitMs`. */
    fun remainingMs(sinceMs: Long, nowMs: Long, waitMs: Long): Long =
        (waitMs - (nowMs - sinceMs)).coerceIn(0L, waitMs)

    /** [keepAlive]: HCN firmware closes the other player when we restart an output. */
    fun shouldReclaim(sdk: Int, sinkEnabled: Boolean, outputCount: Int, selfMode: Boolean,
                      keepAlive: Boolean): Boolean =
        sdk >= 26 && sinkEnabled && outputCount > 0 && !selfMode && !keepAlive

    /** The platform returns "" for an absent or denied property. */
    fun appIdLabel(raw: String?): String = if (raw.isNullOrEmpty()) UNREADABLE else raw
}
