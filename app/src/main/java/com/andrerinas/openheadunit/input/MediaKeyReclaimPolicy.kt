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

    enum class Skip(val label: String) {
        NO_TRANSPORT("no-transport"), NOT_IN_FRONT("not-in-front"), BELOW_API_26("below-api-26"),
        SINK_OFF("sink-off"), SELF_MODE("self-mode"), NO_OUTPUT("no-output"),
        DRIVER_SOURCE("driver-source")
    }

    /** The count of outputs asked and the reason none was, from the audio path to the activity. */
    data class Outcome(val outputs: Int, val skip: Skip?)

    /** Null when the reclaim runs. */
    fun skipReason(sdk: Int, sinkEnabled: Boolean, outputCount: Int, selfMode: Boolean): Skip? = when {
        sdk < 26 -> Skip.BELOW_API_26
        !sinkEnabled -> Skip.SINK_OFF
        selfMode -> Skip.SELF_MODE
        outputCount <= 0 -> Skip.NO_OUTPUT
        else -> null
    }

    /** The FYT property that names the app that has the steering media keys. */
    const val APP_ID_PROPERTY = "sys.app_id"

    /** An app id request goes out only past the sink and Self Mode checks. */
    fun mayRequestAppId(skip: Skip?): Boolean = skip == null || skip == Skip.NO_OUTPUT

    /** The FYT app id for a third-party app in front. */
    private const val THIRD_PARTY_APP_ID = "10"

    /** Open an output only where the firmware names an app id that is not ours, or a call just ended. */
    fun mayOpenOutput(rawAppId: String?, callEnd: Boolean = false): Boolean =
        !rawAppId.isNullOrEmpty() && (callEnd || rawAppId != THIRD_PARTY_APP_ID)

    /** Ids with no other player behind them: no source, the phone channel and ours. */
    private val NO_PLAYER_IDS = setOf("0", "2", THIRD_PARTY_APP_ID)

    /** The keys were ours in this visit and a player has the id now: the driver picked it. */
    fun leavesDriverSource(keysMet: Boolean, rawAppId: String?): Boolean =
        keysMet && !rawAppId.isNullOrEmpty() && rawAppId !in NO_PLAYER_IDS

    /** The platform returns "" for an absent or denied property. */
    fun appIdLabel(raw: String?): String = if (raw.isNullOrEmpty()) UNREADABLE else raw
}
