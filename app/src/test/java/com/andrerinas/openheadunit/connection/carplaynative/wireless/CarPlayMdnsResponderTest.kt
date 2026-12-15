package com.andrerinas.openheadunit.connection.carplaynative.wireless

import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Csm
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Messages
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayMdnsResponderTest {

    private val ip = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 43, 1)) as Inet4Address
    private val config = CarPlayMdnsResponder.Config(
        displayName = "Open Headunit",
        deviceIdMac = "02:11:22:33:44:55",
        model = "OpenHeadunit1,1",
        pairingId = "12345678-1234-1234-1234-1234567890ab",
        publicKeyHex = "aabbccdd",
        airPlayPort = 7000,
    )

    @Test fun announcementEncodesPtrSrvTxtAndARecords() {
        val responder = CarPlayMdnsResponder(config, ip)
        assertEquals("Open Headunit._airplay._tcp.local", responder.instanceName)
        assertEquals("OHU-021122334455.local", responder.hostName)

        val pkt = responder.buildAnnouncement(ttlSeconds = 120)
        // Header: flags=0x8400, QD=0, AN=1, NS=0, AR=3
        assertEquals(0x8400, u16(pkt, 2))
        assertEquals(0, u16(pkt, 4))
        assertEquals(1, u16(pkt, 6))
        assertEquals(0, u16(pkt, 8))
        assertEquals(3, u16(pkt, 10))

        // Walk all 4 records and verify their types and key fields.
        var pos = 12
        val types = ArrayList<Int>()
        val txtStrings = ArrayList<String>()
        var srvPort = -1
        var aIp: ByteArray? = null
        repeat(4) {
            val (_, afterName) = CarPlayMdnsResponder.decodeName(pkt, pos)
            val type = u16(pkt, afterName)
            val rdLen = u16(pkt, afterName + 8)
            val rdataStart = afterName + 10
            types += type
            when (type) {
                33 -> srvPort = u16(pkt, rdataStart + 4)
                16 -> {
                    var p = rdataStart
                    while (p < rdataStart + rdLen) {
                        val len = pkt[p].toInt() and 0xff
                        txtStrings += String(pkt, p + 1, len, Charsets.UTF_8)
                        p += 1 + len
                    }
                }
                1 -> aIp = pkt.copyOfRange(rdataStart, rdataStart + rdLen)
            }
            pos = rdataStart + rdLen
        }
        assertEquals(listOf(12, 33, 16, 1), types)
        assertEquals(7000, srvPort)
        assertTrue(txtStrings.contains("deviceid=02:11:22:33:44:55"))
        assertTrue(txtStrings.contains("model=OpenHeadunit1,1"))
        assertTrue(txtStrings.contains("pi=12345678-1234-1234-1234-1234567890ab"))
        assertTrue(txtStrings.contains("pk=aabbccdd"))
        assertEquals("192.168.43.1", InetAddress.getByAddress(aIp!!).hostAddress)
    }

    @Test fun matchesQueriesForAirPlayServiceAndHostOnly() {
        val responder = CarPlayMdnsResponder(config, ip)
        assertTrue(responder.handleDatagram(buildQuery("_airplay._tcp.local")))
        assertTrue(responder.handleDatagram(buildQuery("Open Headunit._airplay._tcp.local")))
        assertTrue(responder.handleDatagram(buildQuery("OHU-021122334455.local")))
        assertTrue(responder.handleDatagram(buildQuery("_services._dns-sd._udp.local")))
        assertFalse(responder.handleDatagram(buildQuery("_http._tcp.local")))
    }

    @Test fun discoversPhoneCarPlayCtrlServiceFromResponse() {
        var found: CarPlayMdnsResponder.PhoneService? = null
        val responder = CarPlayMdnsResponder(config, ip) { found = it }

        val out = ByteArrayOutputStream()
        writeU16(out, 0)
        writeU16(out, 0x8400) // Response
        writeU16(out, 0)
        writeU16(out, 2) // 2 answers: SRV + A
        writeU16(out, 0)
        writeU16(out, 0)

        val srvName = "iPhone._carplay-ctrl._tcp.local"
        val phoneHost = "iPhone.local"
        val srvRdata = ByteArrayOutputStream().apply {
            writeU16(this, 0)
            writeU16(this, 0)
            writeU16(this, 49152)
            write(CarPlayMdnsResponder.encodeName(phoneHost))
        }.toByteArray()
        writeRr(out, srvName, 33, srvRdata)
        writeRr(out, phoneHost, 1, byteArrayOf(192.toByte(), 168.toByte(), 43, 42))

        responder.handleDatagram(out.toByteArray())
        assertNotNull(found)
        assertEquals(srvName, found!!.instanceName)
        assertEquals(phoneHost, found!!.hostName)
        assertEquals(49152, found!!.port)
        assertEquals("192.168.43.42", found!!.address.hostAddress)
    }

    @Test fun wirelessIap2MessagesEncodeAndDecodeCleanly() {
        val avail = Iap2Csm.build(Iap2Messages.CARPLAY_AVAILABILITY) {
            group(0) { u8(0, 1) }
            group(1) { u8(0, 1) }
        }
        assertEquals(true, Iap2Messages.wiredAvailable(avail))
        assertEquals(true, Iap2Messages.wirelessAvailable(avail))

        val update = Iap2Csm.build(Iap2Messages.WIRELESS_CARPLAY_UPDATE) { u8(0, 1) }
        assertEquals(true, Iap2Messages.wirelessUpdateAvailable(update))

        val transport = Iap2Csm.build(Iap2Messages.PHONE_TRANSPORT_INFO) { string(0, "AA:BB:CC:DD:EE:FF") }
        assertEquals("AA:BB:CC:DD:EE:FF", Iap2Messages.phoneBluetoothAddress(transport))

        val wifiInfo = Iap2Messages.wifiInformation("OpenHU-5G", "secret123", channel = 36)
        assertEquals(Iap2Messages.WIFI_INFORMATION, wifiInfo.messageId)
        assertEquals("OpenHU-5G", wifiInfo.first(1)!!.toString(Charsets.UTF_8).trimEnd('\u0000'))
        assertEquals("secret123", wifiInfo.first(2)!!.toString(Charsets.UTF_8).trimEnd('\u0000'))
        assertEquals(2, Iap2Csm.readU8(wifiInfo.first(3)!!))
        assertEquals(36, Iap2Csm.readU8(wifiInfo.first(4)!!))

        val startWireless = Iap2Messages.StartWirelessSession(
            addresses = listOf("192.168.43.1"),
            port = 7000,
            ssid = "OpenHU-5G",
            passphrase = "secret123",
            deviceIdentifier = "02:11:22:33:44:55",
            publicKey = "deadbeef",
            sourceVersion = "320.17",
        ).frame()
        assertEquals(Iap2Messages.CARPLAY_START_SESSION, startWireless.messageId)
        val group1 = Iap2Csm.parseParams(startWireless.first(1)!!)
        assertEquals("OpenHU-5G", group1.first { it.id == 0 }.payload.toString(Charsets.UTF_8).trimEnd('\u0000'))
        assertEquals("secret123", group1.first { it.id == 1 }.payload.toString(Charsets.UTF_8).trimEnd('\u0000'))
        assertEquals(36, Iap2Csm.readU8(group1.first { it.id == 2 }.payload))
        assertEquals("192.168.43.1", group1.first { it.id == 3 }.payload.toString(Charsets.UTF_8).trimEnd('\u0000'))
        assertEquals(2, Iap2Csm.readU8(group1.first { it.id == 4 }.payload))
    }

    private fun buildQuery(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, 0)
        writeU16(out, 0) // Query
        writeU16(out, 1) // QDCOUNT = 1
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, 0)
        out.write(CarPlayMdnsResponder.encodeName(name))
        writeU16(out, 12) // PTR
        writeU16(out, 1)  // IN
        return out.toByteArray()
    }

    private fun writeRr(out: ByteArrayOutputStream, name: String, type: Int, rdata: ByteArray) {
        out.write(CarPlayMdnsResponder.encodeName(name))
        writeU16(out, type)
        writeU16(out, 1)
        out.write(byteArrayOf(0, 0, 0, 120))
        writeU16(out, rdata.size)
        out.write(rdata)
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xff)
        out.write(v and 0xff)
    }

    private fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xff) shl 8) or (b[off + 1].toInt() and 0xff)
}
