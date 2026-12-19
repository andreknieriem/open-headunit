package com.andrerinas.openheadunit.utils

/**
 * What to do once a restarted access point has been read back after its hold.
 *
 * Asking again is only worth it when the access point came up and then fell; one that never came
 * up is the shape where repeated asks were measured to lose.
 */
object HotspotRestartPolicy {

    enum class Outcome { CONFIRMED, ASK_AGAIN, GIVE_UP, NO_ADDRESS }

    /**
     * [addressed] is whether the access point holds a private IPv4, or null when that could not be
     * read. An access point up without one serves no DHCP, and asking again takes the same path.
     */
    fun afterHold(
        upAfterAsk: Boolean,
        upAfterHold: Boolean,
        secondAskSpent: Boolean,
        addressed: Boolean? = null,
    ): Outcome = when {
        !upAfterAsk -> Outcome.GIVE_UP
        upAfterHold && addressed == false -> Outcome.NO_ADDRESS
        upAfterHold -> Outcome.CONFIRMED
        !secondAskSpent -> Outcome.ASK_AGAIN
        else -> Outcome.GIVE_UP
    }

    /** What [HotspotManager.restart] did, for the caller that decides whether the unit is marked unsafe. */
    enum class Result {
        RESTARTED,
        /** Left alone: says nothing about the hardware. */
        SKIPPED,
        FAILED
    }

    /**
     * A restart of a hotspot this app cannot start only turns it off for good. An access point that
     * came up during our own start is no proof either: the firmware may have brought it up.
     */
    fun leavesAlone(ability: HotspotDispatchPolicy.StartAbility): Boolean =
        ability == HotspotDispatchPolicy.StartAbility.CANNOT
}
