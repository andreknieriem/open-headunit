package com.andrerinas.openheadunit.connection.carplaynative.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbRawDescriptorsTest {

    private val iphone = UsbDescriptorBytes.iphone

    @Test
    fun `every configuration of the raw bytes comes back, and the CarPlay choice matches the model`() {
        val raw = UsbDescriptorBytes.encode(iphone)
        val parsed = UsbRawDescriptors.configurations(raw)
        assertEquals(6, UsbRawDescriptors.configurationCount(raw))
        assertEquals(iphone.map { it.id }, parsed.map { it.id })
        assertEquals(iphone.map(IphoneConfiguration::describe), parsed.map(IphoneConfiguration::describe))
        assertEquals(6, IphoneConfiguration.find(parsed)!!.id)
        val ncm = IphoneConfiguration.ncm(IphoneConfiguration.find(parsed)!!)!!
        assertEquals(0x86, ncm.bulkIn.address)
        assertEquals(0x05, ncm.bulkOut.address)
        assertEquals(0x87, ncm.statusIn!!.address)
        assertEquals(0x04 to 0x85, IphoneConfiguration.usbmuxEndpoints(parsed[5].interfaces[0])!!.let { it.first.address to it.second.address })
    }

    @Test
    fun `each endpoint keeps its max packet size`() {
        val fullSpeed = IphoneConfiguration.Configuration(1, listOf(IphoneConfiguration.Interface(0, 0, 0x0a, 0, 1, listOf(IphoneConfiguration.Endpoint(0x81, true, true, maxPacketSize = 64)))))
        val parsed = UsbRawDescriptors.configurations(UsbDescriptorBytes.encode(iphone + fullSpeed))
        assertEquals(64, parsed.last().interfaces.single().endpoints.single().maxPacketSize)
        assertEquals(512, parsed[5].interfaces[0].endpoints[0].maxPacketSize)
    }

    @Test
    fun `a descriptor length out of bounds gives no configurations`() {
        val raw = UsbDescriptorBytes.encode(iphone)
        assertTrue(UsbRawDescriptors.configurations(raw.copyOf(raw.size - 3)).isEmpty())
        val zero = raw.copyOf().also { it[DEVICE_LENGTH] = 0 }
        assertTrue(UsbRawDescriptors.configurations(zero).isEmpty())
    }

    @Test
    fun `no device descriptor gives a count of zero`() {
        assertEquals(0, UsbRawDescriptors.configurationCount(ByteArray(0)))
        assertEquals(0, UsbRawDescriptors.configurationCount(UsbDescriptorBytes.encode(iphone).copyOfRange(DEVICE_LENGTH, 40)))
    }

    private companion object {
        const val DEVICE_LENGTH = 18
    }
}
