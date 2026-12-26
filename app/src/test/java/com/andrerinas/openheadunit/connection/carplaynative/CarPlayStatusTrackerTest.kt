package com.andrerinas.openheadunit.connection.carplaynative

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayStatusTrackerTest {

    @After
    fun tearDown() {
        CarPlayStatusTracker.clear()
    }

    @Test
    fun `beginConnecting sets device name and activeOrConnecting`() {
        CarPlayStatusTracker.beginConnecting("iPhone 15 Pro")
        val state = CarPlayStatusTracker.state.value
        assertTrue(state.connecting)
        assertFalse(state.live)
        assertTrue(state.activeOrConnecting)
        assertEquals("iPhone 15 Pro", state.deviceName)
    }

    @Test
    fun `clearConnecting drops connecting and deviceName when not live`() {
        CarPlayStatusTracker.beginConnecting("iPhone")
        CarPlayStatusTracker.clearConnecting()
        val state = CarPlayStatusTracker.state.value
        assertFalse(state.connecting)
        assertFalse(state.live)
        assertFalse(state.activeOrConnecting)
        assertNull(state.deviceName)
    }

    @Test
    fun `setLive transitions from connecting to live preserving deviceName and clears on end`() {
        CarPlayStatusTracker.beginConnecting("Benson's iPhone")
        CarPlayStatusTracker.setLive(true)
        assertFalse(CarPlayStatusTracker.state.value.connecting)
        assertTrue(CarPlayStatusTracker.state.value.live)
        assertTrue(CarPlayStatusTracker.state.value.activeOrConnecting)
        assertEquals("Benson's iPhone", CarPlayStatusTracker.state.value.deviceName)

        CarPlayStatusTracker.setLive(false)
        assertFalse(CarPlayStatusTracker.state.value.live)
        assertFalse(CarPlayStatusTracker.state.value.activeOrConnecting)
        assertNull(CarPlayStatusTracker.state.value.deviceName)
    }
}
