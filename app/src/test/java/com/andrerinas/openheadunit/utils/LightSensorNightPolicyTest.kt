package com.andrerinas.openheadunit.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LightSensorNightPolicyTest {

    @Test
    fun `hysteresis margin scales proportionally with threshold and enforces minimum floor`() {
        // High overcast threshold: 20% of 1000 Lux = 200 Lux
        assertEquals(200f, LightSensorNightPolicy.hysteresisMarginLux(1000, 20), 0.01f)
        // Medium threshold: 20% of 100 Lux = 20 Lux
        assertEquals(20f, LightSensorNightPolicy.hysteresisMarginLux(100, 20), 0.01f)
        // Low threshold: 20% of 20 Lux = 4 Lux -> floored to 10 Lux
        assertEquals(10f, LightSensorNightPolicy.hysteresisMarginLux(20, 20), 0.01f)
        // Explicit 0% disables hysteresis completely
        assertEquals(0f, LightSensorNightPolicy.hysteresisMarginLux(1000, 0), 0.01f)
    }

    @Test
    fun `hysteresis margin clamps out of range percent`() {
        assertEquals(0f, LightSensorNightPolicy.hysteresisMarginLux(500, -10), 0.01f)
        assertEquals(500f, LightSensorNightPolicy.hysteresisMarginLux(500, 150), 0.01f)
    }

    @Test
    fun `resolveNight uses separate day and night thresholds to hold inside deadband`() {
        // Threshold 1000 Lux, 20% hysteresis -> night < 1000, day >= 1200
        assertFalse(LightSensorNightPolicy.resolveNight(1050f, currentlyNight = false, 1000, 20))
        assertTrue(LightSensorNightPolicy.resolveNight(999f, currentlyNight = false, 1000, 20))

        // Inside deadband [1000..1200): stays night once night
        assertTrue(LightSensorNightPolicy.resolveNight(1050f, currentlyNight = true, 1000, 20))
        assertTrue(LightSensorNightPolicy.resolveNight(1199f, currentlyNight = true, 1000, 20))

        // At or above 1200: switches back to day
        assertFalse(LightSensorNightPolicy.resolveNight(1200f, currentlyNight = true, 1000, 20))
    }

    @Test
    fun `resolveNight preserves state when no reading is available`() {
        assertTrue(LightSensorNightPolicy.resolveNight(-1f, currentlyNight = true, 100, 20))
        assertFalse(LightSensorNightPolicy.resolveNight(-1f, currentlyNight = false, 100, 20))
    }

    @Test
    fun `smoothLux initializes directly on first reading and damps short spikes`() {
        val first = LightSensorNightPolicy.smoothLux(previousSmoothed = -1f, rawLux = 1200f)
        assertEquals(1200f, first, 0.01f)

        // Brief shadow drop from 1200 -> 400 should only move 25% of the way (to 1000)
        val afterSpike = LightSensorNightPolicy.smoothLux(previousSmoothed = first, rawLux = 400f)
        assertEquals(1000f, afterSpike, 0.01f)
        assertFalse(LightSensorNightPolicy.resolveNight(afterSpike, currentlyNight = false, 1000, 20))
    }

    @Test
    fun `delayMs clamps to valid range`() {
        assertEquals(0L, LightSensorNightPolicy.delayMs(-5))
        assertEquals(0L, LightSensorNightPolicy.delayMs(0))
        assertEquals(5000L, LightSensorNightPolicy.delayMs(5))
        assertEquals(30000L, LightSensorNightPolicy.delayMs(30))
        assertEquals(30000L, LightSensorNightPolicy.delayMs(99))
    }
}
