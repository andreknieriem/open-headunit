package com.andrerinas.openheadunit.aap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainVideoFocusRequestPolicyTest {

    @Test
    fun `granted when the projection is in front and can draw`() {
        assertTrue(MainVideoFocusRequestPolicy.shouldGrant(projectionInFront = true, decoderHasSurface = true))
    }

    @Test
    fun `not granted while something else covers the projection, even if the decoder kept its surface`() {
        assertFalse(MainVideoFocusRequestPolicy.shouldGrant(projectionInFront = false, decoderHasSurface = true))
    }

    @Test
    fun `not granted before the surface exists`() {
        assertFalse(MainVideoFocusRequestPolicy.shouldGrant(projectionInFront = true, decoderHasSurface = false))
    }
}
