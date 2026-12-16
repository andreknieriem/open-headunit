package com.andrerinas.openheadunit.location

import kotlin.math.abs

/**
 * Whether a new fix replaces the stored last known location.
 *
 * The location lives in the main preferences file, and each write rewrites that whole file. With
 * one fix a second, storing every changed coordinate is one full rewrite a second for as long as
 * the car moves. The stored value only seeds the sunrise/sunset calculation and the map picker's
 * fallback, and a hundredth of a degree (about a kilometre) shifts sunrise by seconds, so a
 * smaller move is not worth a write. Live consumers read `LocationHolder`, not this.
 */
object LastKnownLocationStorePolicy {

    const val MIN_MOVE_DEGREES = 0.01

    fun shouldStore(
        storedLatitude: Double,
        storedLongitude: Double,
        latitude: Double,
        longitude: Double
    ): Boolean =
        abs(latitude - storedLatitude) >= MIN_MOVE_DEGREES ||
            abs(longitude - storedLongitude) >= MIN_MOVE_DEGREES
}
