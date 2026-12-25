package com.andrerinas.openheadunit.decoder.audio

import com.andrerinas.openheadunit.decoder.audio.MicInputDevicePolicy.Device
import com.andrerinas.openheadunit.decoder.audio.MicInputDevicePolicy.Resolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicInputDevicePolicyTest {

    private val builtin = Device(id = 1, type = MicInputDevicePolicy.TYPE_BUILTIN_MIC, productName = "Built-in Mic", address = "bottom")
    private val budsSco = Device(id = 2, type = MicInputDevicePolicy.TYPE_BLUETOOTH_SCO, productName = "Buds3 Pro", address = "AA:BB:CC:DD:EE:01")
    private val tftSco = Device(id = 3, type = MicInputDevicePolicy.TYPE_BLUETOOTH_SCO, productName = "BMW TFT", address = "AA:BB:CC:DD:EE:02")
    private val usbMic = Device(id = 4, type = MicInputDevicePolicy.TYPE_USB_HEADSET, productName = "USB Mic", address = "")
    private val telephony = Device(id = 99, type = 18 /* TYPE_TELEPHONY */, productName = "Modem", address = "")

    @Test
    fun `empty or malformed key resolves to system default`() {
        assertEquals(Resolution.SystemDefault, MicInputDevicePolicy.resolve("", listOf(builtin, budsSco)))
        assertEquals(Resolution.SystemDefault, MicInputDevicePolicy.resolve(null, listOf(builtin)))
        assertEquals(Resolution.SystemDefault, MicInputDevicePolicy.resolve("not-a-key", listOf(builtin)))
    }

    @Test
    fun `exact key matches connected device even after AudioDeviceInfo id changes`() {
        val reconnectedBuds = budsSco.copy(id = 42)
        val res = MicInputDevicePolicy.resolve(budsSco.storageKey, listOf(builtin, reconnectedBuds))
        assertEquals(Resolution.Selected(reconnectedBuds), res)
    }

    @Test
    fun `address match survives Bluetooth device rename`() {
        val renamed = budsSco.copy(id = 50, productName = "Orazio Buds3 Pro")
        val res = MicInputDevicePolicy.resolve(budsSco.storageKey, listOf(builtin, renamed))
        assertEquals(Resolution.Selected(renamed), res)
    }

    @Test
    fun `name match works when address is masked or empty`() {
        val masked = usbMic.copy(id = 12)
        val res = MicInputDevicePolicy.resolve(usbMic.storageKey, listOf(builtin, masked))
        assertEquals(Resolution.Selected(masked), res)
    }

    @Test
    fun `disconnected Bluetooth device falls back cleanly to system default`() {
        val res = MicInputDevicePolicy.resolve(tftSco.storageKey, listOf(builtin, usbMic))
        assertTrue(res is Resolution.FallbackToDefault)
        val missing = (res as Resolution.FallbackToDefault).missing
        assertEquals("BMW TFT", missing.productName)
        assertEquals(MicInputDevicePolicy.TYPE_BLUETOOTH_SCO, missing.type)
    }

    @Test
    fun `non-microphone input types are filtered out of picker and resolution`() {
        assertFalse(MicInputDevicePolicy.isSelectableInputType(telephony.type))
        assertTrue(MicInputDevicePolicy.isSelectableInputType(MicInputDevicePolicy.TYPE_BLUETOOTH_SCO))
        assertTrue(MicInputDevicePolicy.isSelectableInputType(MicInputDevicePolicy.TYPE_BLE_HEADSET))
        assertTrue(MicInputDevicePolicy.isSelectableInputType(MicInputDevicePolicy.TYPE_BUILTIN_MIC))

        val picker = MicInputDevicePolicy.pickerDevices(listOf(builtin, telephony, usbMic, budsSco, budsSco.copy(id = 99)))
        assertEquals(listOf(budsSco, usbMic, builtin), picker)
    }

    @Test
    fun `API 31+ does not force global MODE_IN_COMMUNICATION`() {
        assertTrue(MicInputDevicePolicy.shouldSetCommunicationMode(30))
        assertTrue(MicInputDevicePolicy.shouldSetCommunicationMode(23))
        assertFalse(MicInputDevicePolicy.shouldSetCommunicationMode(31))
        assertFalse(MicInputDevicePolicy.shouldSetCommunicationMode(37))
    }

    @Test
    fun `communication sink lookup prefers matching Bluetooth address and product name`() {
        val commBuds = Device(id = 20, type = MicInputDevicePolicy.TYPE_BLUETOOTH_SCO, productName = "Buds3 Pro", address = "AA:BB:CC:DD:EE:01")
        val commTft = Device(id = 21, type = MicInputDevicePolicy.TYPE_BLUETOOTH_SCO, productName = "BMW TFT", address = "AA:BB:CC:DD:EE:02")
        val commSpeaker = Device(id = 22, type = 2 /* TYPE_BUILTIN_SPEAKER */, productName = "Speaker", address = "")

        assertEquals(commTft, MicInputDevicePolicy.findCommunicationSink(tftSco, listOf(commSpeaker, commBuds, commTft)))
        assertEquals(commBuds, MicInputDevicePolicy.findCommunicationSink(budsSco, listOf(commSpeaker, commBuds, commTft)))
        assertNull(MicInputDevicePolicy.findCommunicationSink(builtin, listOf(commSpeaker, commBuds)))
        assertNull(MicInputDevicePolicy.findCommunicationSink(tftSco, listOf(commSpeaker)))
    }
}
