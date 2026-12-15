package com.andrerinas.openheadunit.aap

/**
 * One head unit, two vehicles: the type it announces follows the car's own Bluetooth.
 *
 * A unit that is really a phone moves between a car and a two-wheeler, and the phone chooses its
 * routes by the type announced when a session starts. The car gives itself away - its stereo
 * connects to the unit. Nothing announces a two-wheeler, so the absence of that link is what
 * leaves the user's own pick standing.
 *
 * The stereo is usually late: it boots with the ignition and connects well after the session is
 * up. So a session that went out under the pick is started again when the link appears, and a
 * link seen a short while ago still counts, which keeps a stop for fuel from costing a second
 * restart. Wrong in the other direction is the cheap mistake: a two-wheeler shown a car's route
 * loses a few minutes, a car sent down a two-wheeler's lane may not fit.
 *
 * Pure: no Android, no logging.
 */
object CarLinkPolicy {

    /** How long after the car's Bluetooth was last seen a new session still starts as the car. */
    const val MEMORY_MS = 30 * 60 * 1000L

    /**
     * @param named the user has named at least one device as the car's.
     * @param up one of them is connected now; null when that cannot be read.
     * @param sinceSeenMs time since one was last seen connected, on a clock that restarts with
     *   the unit, so a reboot reads as negative; null when none ever was.
     */
    fun isCar(named: Boolean, up: Boolean?, sinceSeenMs: Long?): Boolean =
        named && (up == true || (sinceSeenMs != null && sinceSeenMs in 0 until MEMORY_MS))

    /** The user's pick, unless this is the car. */
    fun vehicleType(selected: Int, isCar: Boolean): Int =
        if (isCar) VehicleTypePolicy.CAR else VehicleTypePolicy.sanitised(selected)

    /**
     * Whether a live session has to be started again. The phone reads the type once, at session
     * start, so a change can only reach it through a new one.
     *
     * @param announced what the live session went out as; null when none has.
     */
    fun restartsSession(announced: Int?, wanted: Int): Boolean = announced != null && announced != wanted
}
