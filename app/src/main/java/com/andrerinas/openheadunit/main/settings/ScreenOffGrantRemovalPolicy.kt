package com.andrerinas.openheadunit.main.settings

/**
 * When the settings row of the screen-off grant may show its new value after "Remove".
 *
 * DevicePolicyManager.removeActiveAdmin returns before the removal is done, so the grant can
 * still read as held right after it. The row is checked again every [RECHECK_MS] and refreshed
 * once the grant is gone, or after [SETTLE_BUDGET_MS] at the latest.
 *
 * Kept free of Android calls so it can be unit tested.
 */
object ScreenOffGrantRemovalPolicy {

    /** The gap between two checks of the grant. */
    const val RECHECK_MS = 100L

    /** The longest wait for the removal before the row is refreshed anyway. */
    const val SETTLE_BUDGET_MS = 2_000L

    /**
     * Whether to check the grant again instead of refreshing the row now.
     *
     * @param stillGranted the grant still reads as held.
     * @param elapsedMs    time since the removal was asked for.
     */
    fun shouldCheckAgain(stillGranted: Boolean, elapsedMs: Long): Boolean =
        stillGranted && elapsedMs < SETTLE_BUDGET_MS
}
