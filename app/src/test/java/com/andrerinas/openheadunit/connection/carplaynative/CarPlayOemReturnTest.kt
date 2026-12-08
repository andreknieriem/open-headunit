package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxLinkSession
import com.andrerinas.openheadunit.connection.carplaynative.airplay.InfoPlist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayOemReturnTest {

    private val product = CarPlayNativeProduct("Open Headunit", "OpenHU1,1", "Open Headunit", "4.2", "1.0")
    private val sampleIcons = listOf(InfoPlist.Icon(120, 120, byteArrayOf(1, 2, 3)))

    @Test
    fun `native info includes OEM icon when showOemIcon is on and icons are provided`() {
        val cfg = CarPlayNativeInfo.config(
            product, "AA:BB:CC:DD:EE:FF", 1280, 720, 160,
            CarPlayNativeOptions(showOemIcon = true, oemIcons = sampleIcons),
        )
        val plist = InfoPlist.build(cfg)
        assertEquals(true, plist["oemIconVisible"]?.asBool)
        assertEquals("Open Headunit", plist["oemIconLabel"]?.asText)
        assertEquals(1, plist["oemIcons"]?.asItems?.size)
    }

    @Test
    fun `native info omits OEM icon when showOemIcon is off`() {
        val cfg = CarPlayNativeInfo.config(
            product, "AA:BB:CC:DD:EE:FF", 1280, 720, 160,
            CarPlayNativeOptions(showOemIcon = false, oemIcons = sampleIcons),
        )
        val plist = InfoPlist.build(cfg)
        assertNull(plist["oemIconVisible"])
        assertNull(plist["oemIcons"])
    }

    @Test
    fun `carplay box session emits RequestHostUi on command 3`() {
        val started = CarPlayBoxLinkSession.reduce(CarPlayBoxLinkSession.State(), CarPlayBoxLinkSession.Event.Started, 100L)
        val result = CarPlayBoxLinkSession.reduce(
            started.state,
            CarPlayBoxLinkSession.Event.BoxCommand(CarPlayBoxLinkSession.BOX_CMD_REQUEST_HOST_UI),
            200L,
        )
        assertTrue(result.actions.contains(CarPlayBoxLinkSession.Action.RequestHostUi))
    }
}
