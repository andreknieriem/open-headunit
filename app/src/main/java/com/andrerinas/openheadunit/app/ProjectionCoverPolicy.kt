package com.andrerinas.openheadunit.app

/**
 * Rules for a cover over our screens: which start asks the gate, which cover is worth watching,
 * and what counts as a foreign cover. Shared by calls, boot, wake, screen-on and Settings.
 */
object ProjectionCoverPolicy {

    /** Whether a cover is one to watch for a call, and if not, why not. */
    enum class CoverVerdict(val reason: String) {
        /** Nothing in the way. */
        OPEN("watching for a call"),

        /** Home or Recents. Someone who chose to leave is not argued with. */
        USER_LEFT("the user left deliberately"),

        /** An exit action started Home from outside the activity, so no onUserLeaveHint fired. */
        APP_EXIT("an exit action sent the projection away"),

        /** No Self Mode and no connected session: nothing is projected to keep in front. */
        NO_SESSION("no session is connected"),

        PIP("picture-in-picture owns the screen"),

        DISABLED("the setting is off"),

        /** The episode already running keeps its own clock and budget. */
        ALREADY_OPEN("already watching this cover"),

        FOREIGN_COVER("another app covered our screen without the user"),

        REVERSE("the reverse camera owns the screen"),
    }

    /** Which start asks the gate. [COVER] is the call episode's own check. */
    enum class Trigger {
        COVER, CALL_RAISE, AUTOMATION, SSL, RAISE_RETRY, SINK_SETUP, HOME_SCREEN, SCREEN_ON,
        TURN_SCREEN_ON, BOOT, WAKE, USB_REOPEN, WIFI_AUTO_START, BLUETOOTH, AFTER_REVERSE,
    }

    /**
     * Whether this cover is one to watch.
     *
     * Says nothing about the audio mode on purpose: the cover routinely arrives before the call
     * registers, so the mode is something the episode observes rather than a condition for opening
     * one.
     */
    fun coverVerdict(
        userLeft: Boolean,
        selfMode: Boolean,
        sessionConnected: Boolean,
        pipActive: Boolean,
        enabled: Boolean,
        episodeOpen: Boolean,
        appExit: Boolean,
        trigger: Trigger = Trigger.COVER,
        covered: Boolean = false,
        reverseHeld: Boolean = false,
    ): CoverVerdict = when {
        trigger != Trigger.COVER -> when {
            reverseHeld -> CoverVerdict.REVERSE
            trigger == Trigger.CALL_RAISE || trigger == Trigger.AUTOMATION -> CoverVerdict.OPEN
            covered -> CoverVerdict.FOREIGN_COVER
            else -> CoverVerdict.OPEN
        }
        episodeOpen -> CoverVerdict.ALREADY_OPEN
        userLeft -> CoverVerdict.USER_LEFT
        appExit -> CoverVerdict.APP_EXIT
        !selfMode && !sessionConnected -> CoverVerdict.NO_SESSION
        pipActive -> CoverVerdict.PIP
        !enabled -> CoverVerdict.DISABLED
        else -> CoverVerdict.OPEN
    }

    /** How long a noted exit action waits for the cover it causes. Past that, the exit never covered us. */
    const val EXIT_COVER_MS = 5_000L

    /** Whether a noted exit action explains this cover: the first cover in the window, or one it already covered. */
    fun exitCounts(exitAtMs: Long, covered: Boolean, nowMs: Long): Boolean =
        exitAtMs > 0L && (covered || nowMs - exitAtMs in 0L..EXIT_COVER_MS)

    /**
     * Whether a pause is a foreign cover: no leave hint, screen on and unlocked, no PiP, no split
     * screen, not finishing. An unknown screen state ([Boolean] null) is not a cover.
     */
    fun isForeignCover(
        userLeft: Boolean,
        interactive: Boolean?,
        keyguardLocked: Boolean?,
        pipOrMultiWindow: Boolean,
        finishing: Boolean,
        changingConfigurations: Boolean,
    ): Boolean = !userLeft && interactive == true && keyguardLocked == false &&
        !pipOrMultiWindow && !finishing && !changingConfigurations

    /**
     * Whether a settings pause puts the projection back. A foreign cover over settings raises only
     * for a Self Mode call, which the user can switch off.
     */
    fun raisesAfterSettingsPause(
        sessionConnected: Boolean,
        foreignCover: Boolean,
        selfMode: Boolean,
        callRaiseEnabled: Boolean,
    ): Boolean = sessionConnected && (!foreignCover || (selfMode && callRaiseEnabled))
}
