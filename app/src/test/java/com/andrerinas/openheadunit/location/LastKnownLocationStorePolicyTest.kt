package com.andrerinas.openheadunit.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LastKnownLocationStorePolicyTest {

    private fun shouldStore(lat: Double, lon: Double) =
        LastKnownLocationStorePolicy.shouldStore(47.3769, 8.5417, lat, lon)

    @Test
    fun `the same position is not stored again`() {
        assertFalse(shouldStore(47.3769, 8.5417))
    }

    /** A parked receiver wanders in the last digits; that must not cost a file rewrite per fix. */
    @Test
    fun `receiver jitter is not stored`() {
        assertFalse(shouldStore(47.37693, 8.54168))
    }

    /** One second at motorway speed is about 30 m, far below the threshold. */
    @Test
    fun `successive fixes while driving are not stored`() {
        assertFalse(shouldStore(47.3772, 8.5419))
    }

    @Test
    fun `a move of more than a hundredth of a degree in latitude is stored`() {
        assertTrue(shouldStore(47.3880, 8.5417))
        assertTrue(shouldStore(47.3658, 8.5417))
    }

    @Test
    fun `a move of more than a hundredth of a degree in longitude is stored`() {
        assertTrue(shouldStore(47.3769, 8.5528))
        assertTrue(shouldStore(47.3769, 8.5306))
    }

    @Test
    fun `a move just under the threshold is not stored`() {
        assertFalse(shouldStore(47.3859, 8.5507))
    }

    /** The first fix ever is compared with the built-in default, which is far from most cars. */
    @Test
    fun `the first fix far from the default is stored`() {
        assertTrue(LastKnownLocationStorePolicy.shouldStore(32.0864169, 34.7557871, 47.3769, 8.5417))
    }
}
