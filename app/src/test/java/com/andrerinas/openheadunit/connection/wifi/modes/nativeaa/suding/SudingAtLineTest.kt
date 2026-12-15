package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SudingAtLineTest {

    @Test
    fun `parses sdsdk816 AT control sequence`() {
        assertEquals(SudingAtLine.Event.LocalAddress("AA:BB:CC:11:22:33"), SudingAtLine.parse("DBAABBCC112233\r\n"))
        assertEquals(SudingAtLine.Event.FirmwareVersion("1000SUDING"), SudingAtLine.parse("BV1000SUDING\r\n"))
        assertEquals(SudingAtLine.Event.LocalName("Car BT"), SudingAtLine.parse("NACar BT\r\n"))
        assertEquals(SudingAtLine.Event.BluetoothConnected, SudingAtLine.parse("IB\r\n"))
        assertEquals(
            SudingAtLine.Event.PhoneLinked("11:22:33:AA:BB:CC", "112233AABBCC"),
            SudingAtLine.parse("JH112233AABBCC\r\n")
        )
        assertEquals(SudingAtLine.Event.PhoneName("Test Phone"), SudingAtLine.parse("SATest Phone\r\n"))
        assertEquals(SudingAtLine.Event.ChannelOpened, SudingAtLine.parse("AA\r\n"))
        assertEquals(SudingAtLine.Event.ChannelClosed, SudingAtLine.parse("SS\r\n"))
        assertEquals(SudingAtLine.Event.IapConnected, SudingAtLine.parse("SV\r\n"))
        assertEquals(SudingAtLine.Event.BluetoothDisconnected, SudingAtLine.parse("IA\r\n"))
    }

    @Test
    fun `parsing is tolerant of lowercase and whitespace while preserving phone name case`() {
        assertEquals(SudingAtLine.Event.ChannelOpened, SudingAtLine.parse("  aa  "))
        assertEquals(SudingAtLine.Event.ChannelClosed, SudingAtLine.parse("ss"))
        assertEquals(SudingAtLine.Event.IapConnected, SudingAtLine.parse("sv"))
        assertEquals(
            SudingAtLine.Event.PhoneLinked("11:22:33:AA:BB:CC", "112233AABBCC"),
            SudingAtLine.parse("jh112233aabbcc")
        )
        assertEquals(
            SudingAtLine.Event.LocalAddress("AA:BB:CC:11:22:33"),
            SudingAtLine.parse("dbaabbcc112233")
        )
        assertEquals(SudingAtLine.Event.PhoneName("My Phone"), SudingAtLine.parse("saMy Phone"))
        assertEquals(SudingAtLine.Event.LocalName("HeadUnit-BT"), SudingAtLine.parse("naHeadUnit-BT"))
        assertEquals(SudingAtLine.Event.FirmwareVersion("1000SUDING"), SudingAtLine.parse("bv1000SUDING"))
    }

    @Test
    fun `parses SDP UUID list framing separately from unknown lines`() {
        assertEquals(SudingAtLine.Event.SdpUuidFrame, SudingAtLine.parse("US\r\n"))
        assertEquals(SudingAtLine.Event.SdpUuidFrame, SudingAtLine.parse("UE\r\n"))
        assertEquals(
            SudingAtLine.Event.SdpUuidFrame,
            SudingAtLine.parse("UU0000113200001000800000805F9B34FB\r\n")
        )
        assertEquals(SudingAtLine.Event.SdpUuidFrame, SudingAtLine.parse("uu00000000decafadedecadeafdecacafe"))
        assertEquals(SudingAtLine.Event.Other("UU"), SudingAtLine.parse("UU"))
        assertEquals(SudingAtLine.Event.Other("UUNOTHEX"), SudingAtLine.parse("UUNOTHEX"))
    }

    @Test
    fun `malformed addresses and unknown lines fall back to Other`() {
        assertEquals(SudingAtLine.Event.Other("JH1234"), SudingAtLine.parse("JH1234"))
        assertEquals(SudingAtLine.Event.Other("JHZZZZZZZZZZZZ"), SudingAtLine.parse("JHZZZZZZZZZZZZ"))
        assertEquals(SudingAtLine.Event.Other("DB123"), SudingAtLine.parse("DB123"))
        assertEquals(SudingAtLine.Event.Other("SA"), SudingAtLine.parse("SA"))
        assertEquals(SudingAtLine.Event.Other("NA"), SudingAtLine.parse("NA"))
        assertEquals(SudingAtLine.Event.Other("BV"), SudingAtLine.parse("BV"))
        assertEquals(SudingAtLine.Event.Other("P1"), SudingAtLine.parse("P1"))
        assertEquals(SudingAtLine.Event.Other(""), SudingAtLine.parse("   \r\n"))
    }

    @Test
    fun `parses SI and ZB hex data echoes separately from unknown lines`() {
        assertEquals(SudingAtLine.Event.DataEcho, SudingAtLine.parse("SI0007000801020304050607\r\n"))
        assertEquals(SudingAtLine.Event.DataEcho, SudingAtLine.parse("si00040004"))
        assertEquals(SudingAtLine.Event.DataEcho, SudingAtLine.parse("ZB0007000801020304050607\r\n"))
        assertEquals(SudingAtLine.Event.DataEcho, SudingAtLine.parse("zb00040004"))
        assertEquals(SudingAtLine.Event.Other("SI"), SudingAtLine.parse("SI"))
        assertEquals(SudingAtLine.Event.Other("SI123"), SudingAtLine.parse("SI123"))
        assertEquals(SudingAtLine.Event.Other("SIZZZZ"), SudingAtLine.parse("SIZZZZ"))
        assertEquals(SudingAtLine.Event.Other("ZB"), SudingAtLine.parse("ZB"))
        assertEquals(SudingAtLine.Event.Other("ZB123"), SudingAtLine.parse("ZB123"))
        assertEquals(SudingAtLine.Event.Other("ZBZZZZ"), SudingAtLine.parse("ZBZZZZ"))
    }

    @Test
    fun `attach preamble formats bare and colon MACs as 12 uppercase ASCII hex bytes`() {
        val expected = "112233AABBCC".toByteArray(Charsets.US_ASCII)
        assertArrayEquals(expected, SudingAtLine.formatAttachPreamble("11:22:33:AA:BB:CC"))
        assertArrayEquals(expected, SudingAtLine.formatAttachPreamble("11:22:33:aa:bb:cc"))
        assertArrayEquals(expected, SudingAtLine.formatAttachPreamble("112233aabbcc"))
        assertArrayEquals(expected, SudingAtLine.formatAttachPreamble(" 11-22-33-AA-BB-CC "))
    }

    @Test
    fun `attach preamble rejects invalid addresses`() {
        assertNull(SudingAtLine.formatAttachPreamble(null))
        assertNull(SudingAtLine.formatAttachPreamble(""))
        assertNull(SudingAtLine.formatAttachPreamble("112233AABBC"))
        assertNull(SudingAtLine.formatAttachPreamble("112233AABBCCDD"))
        assertNull(SudingAtLine.formatAttachPreamble("G12233AABBCC"))
    }
}
