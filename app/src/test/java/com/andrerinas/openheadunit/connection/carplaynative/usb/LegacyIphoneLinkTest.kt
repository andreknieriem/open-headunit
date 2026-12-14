package com.andrerinas.openheadunit.connection.carplaynative.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LegacyIphoneLinkTest {

    /** Records every usbfs call in order. [claimResults] answers successive claims of one interface. */
    private class FakeHandle(private val claimResults: Map<Int, ArrayDeque<Int>> = emptyMap()) : UsbFsHandle {
        val calls = ArrayList<String>()
        override fun setConfiguration(value: Int): Int { calls += "config $value"; return 0 }
        override fun claim(number: Int): Int { calls += "claim $number"; return claimResults[number]?.removeFirstOrNull() ?: 0 }
        override fun release(number: Int): Int { calls += "release $number"; return 0 }
        override fun setAlternate(number: Int, alternate: Int): Int { calls += "alt $number/$alternate"; return 0 }
        override fun bulk(endpoint: Int, buffer: ByteArray, length: Int, timeoutMs: Int): Int { calls += "bulk 0x${endpoint.toString(16)} $length"; return length }
        override fun close() { calls += "close" }
    }

    private val controls = ArrayList<Int>()
    private var connectionClosed = 0

    private fun link(handle: UsbFsHandle, raw: ByteArray = UsbDescriptorBytes.encode(UsbDescriptorBytes.iphone)) =
        LegacyIphoneLink(raw, handle, { _, request, _, _, _, _, _ -> controls += request; -1 }, { connectionClosed++ }, pause = {})

    @Test
    fun `open sets the CarPlay configuration before it claims usbmux, and close puts configuration 4 back`() {
        val handle = FakeHandle()
        val opened = link(handle).open()
        assertEquals(6, opened.configuration.id)
        assertEquals(0x04 to 0x85, opened.usbmuxEndpoints)
        assertEquals(listOf("config 6", "claim 1"), handle.calls)

        handle.calls.clear()
        opened.pipe.close()
        opened.pipe.close()
        assertEquals(listOf("release 1", "config 4", "close"), handle.calls)
        assertEquals(1, connectionClosed)
    }

    @Test
    fun `usbmux reads and writes go to the usbmux endpoints`() {
        val handle = FakeHandle()
        val pipe = link(handle).open().pipe
        handle.calls.clear()
        pipe.write(ByteArray(10), 10, 100)
        pipe.read(ByteArray(64), 100)
        assertEquals(listOf("bulk 0x4 10", "bulk 0x85 64"), handle.calls)
    }

    @Test
    fun `no CarPlay configuration closes the handle and the connection, and claims nothing`() {
        val handle = FakeHandle()
        val plain = UsbDescriptorBytes.encode(UsbDescriptorBytes.iphone.take(4))
        try {
            link(handle, plain).open()
            fail("expected a protocol error")
        } catch (e: IphoneUsbException.Protocol) {
            assertEquals(listOf("close"), handle.calls)
            assertEquals(1, connectionClosed)
        }
    }

    @Test
    fun `a refused usbmux claim is a device error that closes everything`() {
        val handle = FakeHandle(mapOf(1 to ArrayDeque(listOf(-6))))
        try {
            link(handle).open()
            fail("expected a device error")
        } catch (e: IphoneUsbException.DeviceUnavailable) {
            assertEquals(listOf("config 6", "claim 1", "close"), handle.calls)
            assertEquals(1, connectionClosed)
        }
    }

    @Test
    fun `NCM claims control and data, selects alternate 0 then 1, sets the packet filter, and sends on the data endpoint`() {
        val handle = FakeHandle(mapOf(2 to ArrayDeque(listOf(-6, 0))))
        val link = link(handle)
        val opened = link.open()
        handle.calls.clear()
        val ncm = link.openNcm(opened.configuration) { 0L }
        assertEquals(listOf("claim 2", "claim 2", "claim 3", "alt 3/0", "alt 3/1"), handle.calls)
        assertTrue(0x43 in controls)

        handle.calls.clear()
        assertTrue(ncm.link.send(ByteArray(60), 100))
        assertTrue(handle.calls.any { it.startsWith("bulk 0x5 ") })
        ncm.link.close()
        assertTrue(handle.calls.containsAll(listOf("release 3", "release 2")))
    }
}
