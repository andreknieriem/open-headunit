package com.andrerinas.openheadunit.connection.carplaynative.wireless

import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayWirelessChannelTest {

    @Test
    fun `below API 21 the frequency is never read and the channel is 0`() {
        assertEquals(0, CarPlayWirelessManager.channelOf(20) { throw NoSuchMethodError("WifiInfo.getFrequency") })
        assertEquals(0, CarPlayWirelessManager.channelOf(16) { throw NoSuchMethodError("WifiInfo.getFrequency") })
    }

    @Test
    fun `from API 21 the frequency gives the channel, and an unknown one stays 36 as before`() {
        assertEquals(6, CarPlayWirelessManager.channelOf(21) { 2437 })
        assertEquals(149, CarPlayWirelessManager.channelOf(35) { 5745 })
        assertEquals(36, CarPlayWirelessManager.channelOf(35) { null })
    }
}
