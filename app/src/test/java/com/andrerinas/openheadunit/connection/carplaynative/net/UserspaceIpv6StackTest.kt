package com.andrerinas.openheadunit.connection.carplaynative.net

import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeInfo
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeProduct
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayServer
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayStorage
import com.andrerinas.openheadunit.connection.carplaynative.airplay.RecordingAudioSink
import com.andrerinas.openheadunit.connection.carplaynative.airplay.RecordingVideoSink
import com.andrerinas.openheadunit.connection.carplaynative.airplay.StubSigner
import com.andrerinas.openheadunit.connection.carplaynative.airplay.awaitTrue
import com.andrerinas.openheadunit.connection.carplaynative.codec.BinaryPlist
import com.andrerinas.openheadunit.connection.carplaynative.codec.PlistValue
import com.andrerinas.openheadunit.connection.carplaynative.usb.EthernetIpv6
import com.andrerinas.openheadunit.connection.carplaynative.usb.EthernetLink
import java.io.File
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UserspaceIpv6StackTest {
    @get:Rule val folder = TemporaryFolder()

    private val hostMac = byteArrayOf(0x02, 0x11, 0x22, 0x33, 0x44, 0x55)
    private val phoneMac = byteArrayOf(0x0a, 0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte(), 0xdd.toByte(), 0xee.toByte())
    private val phoneIp = UserspaceIpv6Stack.linkLocalFromMac(phoneMac)

    private class MemoryEthernetLink : EthernetLink {
        val inbound = LinkedBlockingQueue<ByteArray>()
        val outbound = LinkedBlockingQueue<ByteArray>()
        @Volatile var closed = false

        override fun recv(timeoutMs: Long): ByteArray? =
            if (closed) null else inbound.poll(timeoutMs, TimeUnit.MILLISECONDS)

        override fun send(frame: ByteArray, timeoutMs: Int): Boolean {
            if (closed) return false
            outbound.offer(frame.copyOf())
            return true
        }

        override fun close() {
            closed = true
        }

        fun pollOut(timeoutMs: Long = 3000): ByteArray {
            return outbound.poll(timeoutMs, TimeUnit.MILLISECONDS)
                ?: throw AssertionError("timed out waiting for outbound Ethernet frame")
        }
    }

    @Test fun linkLocalFromMacFollowsRfc4291Eui64() {
        val ip = UserspaceIpv6Stack.linkLocalFromMac(hostMac)
        val expected = byteArrayOf(
            0xfe.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0,
            0x00, 0x11, 0x22, 0xff.toByte(), 0xfe.toByte(), 0x33, 0x44, 0x55,
        )
        assertArrayEquals(expected, ip)
    }

    @Test fun neighborSolicitationRepliesWithTargetLinkLayerOptionAndValidChecksum() {
        val link = MemoryEthernetLink()
        val firstSeen = AtomicInteger()
        val stack = UserspaceIpv6Stack(link, hostMac, onFirstInbound = { firstSeen.incrementAndGet() })
        stack.start()
        try {
            val target = stack.localIpv6Bytes
            val ns = ByteArray(32).apply {
                this[0] = 135.toByte() // Neighbor Solicitation
                target.copyInto(this, 8)
                this[24] = 1 // Source Link-Layer Address option
                this[25] = 1 // length = 8 bytes
                phoneMac.copyInto(this, 26)
            }
            val csum = UserspaceIpv6Stack.computeChecksum(phoneIp, target, 58, ns, 0, ns.size)
            ns[2] = (csum ushr 8).toByte()
            ns[3] = (csum and 0xff).toByte()

            val pkt = buildIpv6(phoneIp, target, 58, 255, ns)
            link.inbound.offer(EthernetIpv6.build(phoneMac, hostMac, pkt))

            val replyFrame = link.pollOut()
            assertEquals(1, firstSeen.get())
            val view = EthernetIpv6.parseIpv6View(replyFrame)!!
            assertArrayEquals(hostMac, view.sourceMac)
            assertArrayEquals(phoneMac, replyFrame.copyOfRange(0, 6))

            val ip = replyFrame.copyOfRange(view.payloadOffset, view.payloadOffset + view.payloadLength)
            assertEquals(58, ip[6].toInt() and 0xff)
            assertEquals(255, ip[7].toInt() and 0xff)
            val icmp = ip.copyOfRange(40, ip.size)
            assertEquals(136, icmp[0].toInt() and 0xff) // Neighbor Advertisement
            assertEquals(0x60, icmp[4].toInt() and 0xff) // Solicited + Override flags
            assertArrayEquals(target, icmp.copyOfRange(8, 24))
            assertEquals(2, icmp[24].toInt() and 0xff) // Target Link-Layer Address option
            assertEquals(1, icmp[25].toInt() and 0xff)
            assertArrayEquals(hostMac, icmp.copyOfRange(26, 32))
            assertEquals(0, UserspaceIpv6Stack.computeChecksum(target, phoneIp, 58, icmp, 0, icmp.size))
        } finally {
            stack.close()
        }
    }

    @Test fun icmpv6EchoRequestRepliesWithEchoReply() {
        val link = MemoryEthernetLink()
        val stack = UserspaceIpv6Stack(link, hostMac)
        stack.start()
        try {
            val target = stack.localIpv6Bytes
            val payload = "hello-carplay".toByteArray()
            val req = ByteArray(8 + payload.size).apply {
                this[0] = 128.toByte() // Echo Request
                this[4] = 0x12
                this[5] = 0x34
                this[6] = 0x00
                this[7] = 0x01
                payload.copyInto(this, 8)
            }
            val csum = UserspaceIpv6Stack.computeChecksum(phoneIp, target, 58, req, 0, req.size)
            req[2] = (csum ushr 8).toByte()
            req[3] = (csum and 0xff).toByte()

            link.inbound.offer(EthernetIpv6.build(phoneMac, hostMac, buildIpv6(phoneIp, target, 58, 64, req)))

            val replyFrame = link.pollOut()
            val view = EthernetIpv6.parseIpv6View(replyFrame)!!
            val ip = replyFrame.copyOfRange(view.payloadOffset, view.payloadOffset + view.payloadLength)
            val icmp = ip.copyOfRange(40, ip.size)
            assertEquals(129, icmp[0].toInt() and 0xff) // Echo Reply
            assertArrayEquals(payload, icmp.copyOfRange(8, icmp.size))
            assertEquals(0, UserspaceIpv6Stack.computeChecksum(target, phoneIp, 58, icmp, 0, icmp.size))
        } finally {
            stack.close()
        }
    }

    @Test fun udpReceiveAndSendRoundTripWithValidChecksums() {
        val link = MemoryEthernetLink()
        val stack = UserspaceIpv6Stack(link, hostMac)
        stack.start()
        try {
            val endpoint = stack.bindUdp(0)
            val serverPort = endpoint.localPort
            val clientPort = 54321
            val incoming = "ping-udp".toByteArray()
            link.inbound.offer(
                EthernetIpv6.build(phoneMac, hostMac, buildUdpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, serverPort, incoming)),
            )

            val buf = ByteArray(256)
            val datagram = endpoint.receive(buf)
            assertEquals(incoming.size, datagram.length)
            assertEquals(clientPort, datagram.port)
            assertArrayEquals(phoneIp, datagram.address.address)
            assertArrayEquals(incoming, buf.copyOf(datagram.length))

            val reply = "pong-udp".toByteArray()
            endpoint.send(reply, reply.size, InetAddress.getByAddress(phoneIp), clientPort)
            val outFrame = link.pollOut()
            val view = EthernetIpv6.parseIpv6View(outFrame)!!
            val ip = outFrame.copyOfRange(view.payloadOffset, view.payloadOffset + view.payloadLength)
            assertEquals(17, ip[6].toInt() and 0xff)
            val udp = ip.copyOfRange(40, ip.size)
            assertEquals(serverPort, readU16(udp, 0))
            assertEquals(clientPort, readU16(udp, 2))
            assertEquals(8 + reply.size, readU16(udp, 4))
            assertEquals(0, UserspaceIpv6Stack.computeChecksum(stack.localIpv6Bytes, phoneIp, 17, udp, 0, udp.size))
            assertArrayEquals(reply, udp.copyOfRange(8, udp.size))
            endpoint.close()
        } finally {
            stack.close()
        }
    }

    @Test fun tcpHandshakeOutOfOrderReassemblyTimeoutAndBidirectionalTransfer() {
        val link = MemoryEthernetLink()
        val stack = UserspaceIpv6Stack(link, hostMac)
        stack.start()
        try {
            val listener = stack.bindTcp(7000)
            val clientPort = 41000
            val clientIsn = 10_000
            // 1. Send SYN with MSS=1440 and WScale=4
            val synOpts = byteArrayOf(2, 4, 0x05, 0xa0.toByte(), 3, 3, 4, 1)
            link.inbound.offer(
                EthernetIpv6.build(
                    phoneMac, hostMac,
                    buildTcpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, 7000, clientIsn, 0, 0x02, 65535, synOpts, ByteArray(0)),
                ),
            )

            // 2. Receive SYN-ACK
            val synAckTcp = extractTcp(link.pollOut(), stack.localIpv6Bytes, phoneIp)
            assertEquals(0x12, synAckTcp.flags) // SYN + ACK
            assertEquals(clientIsn + 1, synAckTcp.ack)
            val serverIsn = synAckTcp.seq

            // 3. Send ACK to complete handshake
            link.inbound.offer(
                EthernetIpv6.build(
                    phoneMac, hostMac,
                    buildTcpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, 7000, clientIsn + 1, serverIsn + 1, 0x10, 65535, ByteArray(0), ByteArray(0)),
                ),
            )

            val stream = listener.accept()
            assertArrayEquals(phoneIp, stream.peerAddress.address)

            // 4. Verify soTimeout throws SocketTimeoutException when idle
            stream.setSoTimeout(80)
            try {
                stream.inputStream.read(ByteArray(16))
                fail("expected SocketTimeoutException")
            } catch (_: SocketTimeoutException) {
                // expected
            }
            stream.setSoTimeout(2000)

            // 5. Deliver out-of-order segments: second chunk first, then first chunk
            val part1 = "Hello ".toByteArray()
            val part2 = "Userspace TCP!".toByteArray()
            link.inbound.offer(
                EthernetIpv6.build(
                    phoneMac, hostMac,
                    buildTcpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, 7000, clientIsn + 1 + part1.size, serverIsn + 1, 0x18, 65535, ByteArray(0), part2),
                ),
            )
            // Duplicate ACK expected for OOO segment
            val dupAck = extractTcp(link.pollOut(), stack.localIpv6Bytes, phoneIp)
            assertEquals(clientIsn + 1, dupAck.ack)

            link.inbound.offer(
                EthernetIpv6.build(
                    phoneMac, hostMac,
                    buildTcpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, 7000, clientIsn + 1, serverIsn + 1, 0x18, 65535, ByteArray(0), part1),
                ),
            )
            val ackBoth = extractTcp(link.pollOut(), stack.localIpv6Bytes, phoneIp)
            assertEquals(clientIsn + 1 + part1.size + part2.size, ackBoth.ack)

            val received = ByteArray(part1.size + part2.size)
            var got = 0
            while (got < received.size) {
                val n = stream.inputStream.read(received, got, received.size - got)
                assertTrue(n > 0)
                got += n
            }
            assertEquals("Hello Userspace TCP!", String(received))

            // 6. Server writes back to client
            val serverReply = "Ack from OpenHU".toByteArray()
            stream.outputStream.write(serverReply)
            val dataSeg = extractTcp(link.pollOut(), stack.localIpv6Bytes, phoneIp)
            assertEquals(serverIsn + 1, dataSeg.seq)
            assertArrayEquals(serverReply, dataSeg.payload)

            // 7. Client ACKs and sends FIN
            link.inbound.offer(
                EthernetIpv6.build(
                    phoneMac, hostMac,
                    buildTcpIpv6(
                        phoneIp, stack.localIpv6Bytes, clientPort, 7000,
                        clientIsn + 1 + part1.size + part2.size,
                        serverIsn + 1 + serverReply.size,
                        0x11, 65535, ByteArray(0), ByteArray(0),
                    ),
                ),
            )
            val finAck = extractTcp(link.pollOut(), stack.localIpv6Bytes, phoneIp)
            assertEquals(clientIsn + 1 + part1.size + part2.size + 1, finAck.ack)
            assertEquals(-1, stream.inputStream.read())

            stream.close()
            listener.close()
        } finally {
            stack.close()
        }
    }

    @Test fun airPlayServerServesRtspInfoEndToEndOverUserspaceIpv6Stack() {
        val link = MemoryEthernetLink()
        val stack = UserspaceIpv6Stack(link, hostMac)
        stack.start()
        val storage = AirPlayStorage(File(folder.root, "airplay"))
        val identity = storage.identity()
        val pairings = storage.pairings()
        val product = CarPlayNativeProduct("Open Headunit", "OpenHeadunit1,1", "Open Headunit", "1.0", "1.0")
        val info = CarPlayNativeInfo.config(product, "02:11:22:33:44:55", 1280, 720, 160)
        val connectedPeers = ArrayList<String>()
        val listener = object : AirPlayServer.Listener {
            override fun onControlConnection(peer: String) { synchronized(connectedPeers) { connectedPeers += peer } }
            override fun onVideoSize(width: Int, height: Int) = Unit
            override fun onStreaming() = Unit
            override fun onEnded(reason: String) = Unit
            override fun onEndedBeforeSetup(reason: String) = Unit
        }
        val server = AirPlayServer(
            bindAddress = stack.localAddress,
            info = info,
            identity = identity,
            pairings = pairings,
            signer = StubSigner(),
            video = RecordingVideoSink(),
            audio = RecordingAudioSink(),
            listener = listener,
            elapsed = { System.nanoTime() / 1_000_000 },
            sockets = stack,
        )
        try {
            val port = server.start()
            val clientPort = 50001
            val clientIsn = 0x1000

            // TCP SYN
            link.inbound.offer(
                EthernetIpv6.build(
                    phoneMac, hostMac,
                    buildTcpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, port, clientIsn, 0, 0x02, 65535, ByteArray(0), ByteArray(0)),
                ),
            )
            val synAck = extractTcp(link.pollOut(), stack.localIpv6Bytes, phoneIp)
            assertEquals(0x12, synAck.flags)
            val serverIsn = synAck.seq

            // TCP ACK
            link.inbound.offer(
                EthernetIpv6.build(
                    phoneMac, hostMac,
                    buildTcpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, port, clientIsn + 1, serverIsn + 1, 0x10, 65535, ByteArray(0), ByteArray(0)),
                ),
            )
            assertTrue(awaitTrue { synchronized(connectedPeers) { connectedPeers.isNotEmpty() } })

            // RTSP GET /info
            val rtspReq = "GET /info RTSP/1.0\r\nCSeq: 1\r\n\r\n".toByteArray()
            link.inbound.offer(
                EthernetIpv6.build(
                    phoneMac, hostMac,
                    buildTcpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, port, clientIsn + 1, serverIsn + 1, 0x18, 65535, ByteArray(0), rtspReq),
                ),
            )

            // Collect response segments until we have the full RTSP header + Content-Length body
            val responseBytes = java.io.ByteArrayOutputStream()
            var expectedTotal = -1
            var serverSeq = serverIsn + 1
            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                val frame = link.pollOut()
                val seg = extractTcp(frame, stack.localIpv6Bytes, phoneIp)
                if (seg.payload.isNotEmpty() && seg.seq == serverSeq) {
                    responseBytes.write(seg.payload)
                    serverSeq += seg.payload.size
                    // ACK the server's data so it can keep sending if > 1 MSS
                    link.inbound.offer(
                        EthernetIpv6.build(
                            phoneMac, hostMac,
                            buildTcpIpv6(phoneIp, stack.localIpv6Bytes, clientPort, port, clientIsn + 1 + rtspReq.size, serverSeq, 0x10, 65535, ByteArray(0), ByteArray(0)),
                        ),
                    )
                    val cur = responseBytes.toByteArray()
                    val headerEnd = findHeaderEnd(cur)
                    if (headerEnd >= 0) {
                        val headerText = String(cur, 0, headerEnd)
                        val cl = Regex("Content-Length:\\s*(\\d+)", RegexOption.IGNORE_CASE).find(headerText)?.groupValues?.get(1)?.toInt() ?: 0
                        expectedTotal = headerEnd + 4 + cl
                        if (cur.size >= expectedTotal) break
                    }
                }
            }
            val full = responseBytes.toByteArray()
            assertTrue("expected full RTSP /info response", expectedTotal > 0 && full.size >= expectedTotal)
            val headerEnd = findHeaderEnd(full)
            val headerText = String(full, 0, headerEnd)
            assertTrue("expected 200 OK, got: $headerText", headerText.startsWith("RTSP/1.0 200 OK"))
            val body = full.copyOfRange(headerEnd + 4, expectedTotal)
            val plist = BinaryPlist.decode(body) as? PlistValue.Dict
            assertNotNull(plist)
            assertEquals("Open Headunit", plist!!["name"]?.asText)
            assertEquals("OpenHeadunit1,1", plist["model"]?.asText)
        } finally {
            server.close()
            stack.close()
        }
    }

    // -------------------------------------------------------------------------
    // Packet helpers
    // -------------------------------------------------------------------------

    private class ParsedTcp(val seq: Int, val ack: Int, val flags: Int, val payload: ByteArray)

    private fun extractTcp(frame: ByteArray, expectedSrc: ByteArray, expectedDst: ByteArray): ParsedTcp {
        val view = EthernetIpv6.parseIpv6View(frame)!!
        val ip = frame.copyOfRange(view.payloadOffset, view.payloadOffset + view.payloadLength)
        assertEquals(6, ip[6].toInt() and 0xff)
        val src = ip.copyOfRange(8, 24)
        val dst = ip.copyOfRange(24, 40)
        assertArrayEquals(expectedSrc, src)
        assertArrayEquals(expectedDst, dst)
        val payloadLen = readU16(ip, 4)
        val tcp = ip.copyOfRange(40, 40 + payloadLen)
        assertEquals(0, UserspaceIpv6Stack.computeChecksum(src, dst, 6, tcp, 0, tcp.size))
        val seq = readI32(tcp, 4)
        val ack = readI32(tcp, 8)
        val hdrLen = ((tcp[12].toInt() ushr 4) and 0x0f) * 4
        val flags = tcp[13].toInt() and 0xff
        val payload = tcp.copyOfRange(hdrLen, tcp.size)
        return ParsedTcp(seq, ack, flags, payload)
    }

    private fun buildIpv6(src: ByteArray, dst: ByteArray, nextHeader: Int, hopLimit: Int, payload: ByteArray): ByteArray {
        val out = ByteArray(40 + payload.size)
        out[0] = 0x60
        out[4] = (payload.size ushr 8).toByte()
        out[5] = (payload.size and 0xff).toByte()
        out[6] = nextHeader.toByte()
        out[7] = hopLimit.toByte()
        src.copyInto(out, 8)
        dst.copyInto(out, 24)
        payload.copyInto(out, 40)
        return out
    }

    private fun buildUdpIpv6(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray {
        val udp = ByteArray(8 + payload.size)
        writeU16(udp, 0, srcPort)
        writeU16(udp, 2, dstPort)
        writeU16(udp, 4, udp.size)
        payload.copyInto(udp, 8)
        val csum = UserspaceIpv6Stack.computeChecksum(src, dst, 17, udp, 0, udp.size).let { if (it == 0) 0xffff else it }
        writeU16(udp, 6, csum)
        return buildIpv6(src, dst, 17, 64, udp)
    }

    private fun buildTcpIpv6(
        src: ByteArray,
        dst: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seq: Int,
        ack: Int,
        flags: Int,
        window: Int,
        options: ByteArray,
        payload: ByteArray,
    ): ByteArray {
        val hdrLen = 20 + options.size
        val tcp = ByteArray(hdrLen + payload.size)
        writeU16(tcp, 0, srcPort)
        writeU16(tcp, 2, dstPort)
        writeI32(tcp, 4, seq)
        writeI32(tcp, 8, ack)
        tcp[12] = ((hdrLen / 4) shl 4).toByte()
        tcp[13] = flags.toByte()
        writeU16(tcp, 14, window)
        options.copyInto(tcp, 20)
        payload.copyInto(tcp, hdrLen)
        val csum = UserspaceIpv6Stack.computeChecksum(src, dst, 6, tcp, 0, tcp.size)
        writeU16(tcp, 16, csum)
        return buildIpv6(src, dst, 6, 64, tcp)
    }

    private fun findHeaderEnd(bytes: ByteArray): Int {
        for (i in 0..bytes.size - 4) {
            if (bytes[i] == '\r'.code.toByte() && bytes[i + 1] == '\n'.code.toByte() &&
                bytes[i + 2] == '\r'.code.toByte() && bytes[i + 3] == '\n'.code.toByte()
            ) return i
        }
        return -1
    }

    private fun readU16(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xff) shl 8) or (buf[off + 1].toInt() and 0xff)

    private fun readI32(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xff) shl 24) or
            ((buf[off + 1].toInt() and 0xff) shl 16) or
            ((buf[off + 2].toInt() and 0xff) shl 8) or
            (buf[off + 3].toInt() and 0xff)

    private fun writeU16(buf: ByteArray, off: Int, v: Int) {
        buf[off] = ((v ushr 8) and 0xff).toByte()
        buf[off + 1] = (v and 0xff).toByte()
    }

    private fun writeI32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = ((v ushr 24) and 0xff).toByte()
        buf[off + 1] = ((v ushr 16) and 0xff).toByte()
        buf[off + 2] = ((v ushr 8) and 0xff).toByte()
        buf[off + 3] = (v and 0xff).toByte()
    }
}
