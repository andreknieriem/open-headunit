package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import android.content.Context
import com.andrerinas.openheadunit.aap.protocol.proto.Wireless
import com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Runs whole WPP-over-TCP exchanges through the accept loop, with only the sockets, TLS and the
 * clock doubled. The admitted network has to hold from Type 4 (its WPP endpoint, 5299) through
 * Type 1 (the AAP address, 5288) to Type 3, and an exchange that cannot keep that promise has to
 * end whole, freeing the phone's reservation for its next dial.
 */
class WppTcpExchangeContractTest {

    private val stable = NativeNetworkCredentials(
        "DIRECT-AA-OHU", "12345678", "192.168.49.1", "02:11:22:33:44:55", GroupIdentityStability.STABLE
    )
    private val published = AtomicReference<NativeNetworkCredentials?>(stable)
    private val clock = AtomicLong(1_000L)
    private val dials = LinkedBlockingQueue<Socket>()
    private val listenerClosed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tlsFactory = mock(SSLSocketFactory::class.java)
    private val peer: InetAddress = InetAddress.getLoopbackAddress()
    private val gates = AtomicBoolean(false)
    private val admits = AtomicBoolean(false)
    private val allowsNoAddress = AtomicBoolean(false)
    private val asks = java.util.concurrent.CopyOnWriteArrayList<Boolean>()

    private val callbacks = object : WppTcpServer.Callbacks {
        override fun credentials() = published.get()
        override fun strategy() = NativeStrategy.WIFI_DIRECT
        override fun carInfo(): Wireless.WppCarInfo = WppMessages.carInfo("OHU", "HU", "2026", "1", "OHU", "HU")
        override fun canRunRfcomm() = true
        override fun projectionSessionUp() = false
        override fun projectionEndpoint(network: NativeNetworkCredentials) = network.ip to 5288
        override fun noteDialRefused() {}
        override fun retiringNetworkName(): String? = null
        override fun noteEndpointRetired() {}
        override fun noteEndpointAdvertised(credentials: NativeNetworkCredentials) {}
        override fun gatesOnPick() = gates.get()
        override fun admitsPhone(btAddress: String?, peerIp: String?, firstAsk: Boolean): Boolean {
            asks.add(firstAsk)
            return admits.get() && (allowsNoAddress.get() || !btAddress.isNullOrEmpty())
        }
    }

    /**
     * A channel the phone can match. Every exchange test here describes a unit whose group runs on
     * a nameable channel; a test Context cannot answer what the real one would, and the version
     * request is gated on that answer.
     */
    private val namedChannel: () -> WppSessionChannel = { WppSessionChannel.Measured(2447) }

    private val server = WppTcpServer(
        mock(Context::class.java), scope, callbacks,
        createServerSocket = { listener() },
        createTlsFactory = { tlsFactory },
        elapsedRealtime = { clock.get() + System.nanoTime() / 1_000_000 },
        resolveChannel = namedChannel,
    )

    @Before fun initializeAndroidStatics() {
        // App captures process start time once. Initialize it on the test thread while the
        // Android clock is mocked; Mockito static mocks do not propagate to IO workers.
        org.mockito.Mockito.mockStatic(android.os.SystemClock::class.java).use {
            Class.forName("com.andrerinas.openheadunit.App")
        }
    }

    @After fun tearDown() {
        server.stop()
        scope.cancel()
    }

    @Test fun `admitted network completes the exchange through a -8 version response and a redelivery`() = runBlocking {
        server.start()
        val phone = dial()
        val version = phone.expect(WppMessageType.VERSION_REQUEST)
        assertEquals("Type 4 advertises the WPP endpoint, not the AAP port",
            WppTcpServer.PORT, Wireless.WifiVersionRequest.parseFrom(version).wppInfo.port)
        // NO_SUPPORTED_WIFI_CHANNELS on Type 5 is not a failure; the exchange carries on.
        phone.send(WppMessageType.VERSION_RESPONSE, Wireless.WifiVersionResponse.newBuilder().setStatus(-8).build().toByteArray())
        val start = Wireless.WifiStartRequest.parseFrom(phone.expect(WppMessageType.START_REQUEST))
        assertEquals(stable.ip, start.ipAddress)
        assertEquals(5288, start.port)
        // The same network delivered again, its BSSID in another case: not a replacement.
        published.set(stable.copy(bssid = stable.bssid.lowercase()))
        phone.send(WppMessageType.INFO_REQUEST)
        val info = Wireless.WifiInfoResponse.parseFrom(phone.expect(WppMessageType.INFO_RESPONSE))
        assertEquals(stable.ssid, info.ssid)
        assertEquals(Wireless.AccessPointType.STATIC, info.accessPointType)
    }

    @Test fun `a unit that cannot name a channel still serves a stored endpoint`() = runBlocking {
        // The channel does not gate the endpoint: the phone stores it before it checks channels.
        val cannotName = WppSessionChannel.Unavailable("no group frequency and no station")
        val unnamed = WppTcpServer(
            mock(Context::class.java), scope, callbacks, { listener() }, { tlsFactory },
            { clock.get() + System.nanoTime() / 1_000_000 }, { cannotName },
        )
        unnamed.start()
        try {
            val phone = dial()
            val version = phone.expect(WppMessageType.VERSION_REQUEST)
            assertEquals(WppTcpServer.PORT, Wireless.WifiVersionRequest.parseFrom(version).wppInfo.port)
            val rest = generateSequence { phone.frames.poll() }.map { WppFraming.decodeType(it) }.toList()
            assertFalse("no rejection may follow, sent $rest", WppMessageType.CONNECTION_REJECTION in rest)
        } finally { unnamed.stop() }
    }

    @Test fun `a -8 on one dial does not refuse the next dial`() = runBlocking {
        server.start()
        val first = dial()
        first.expect(WppMessageType.VERSION_REQUEST)
        first.send(WppMessageType.VERSION_RESPONSE, Wireless.WifiVersionResponse.newBuilder().setStatus(-8).build().toByteArray())
        first.expect(WppMessageType.START_REQUEST)
        // End this exchange the way an incomplete network does, so the peer may dial again.
        published.set(stable.copy(psk = ""))
        first.send(WppMessageType.INFO_REQUEST)
        first.expectClosedWithout(WppMessageType.INFO_RESPONSE)
        awaitNoReservations()
        published.set(stable)

        val version = dial().expect(WppMessageType.VERSION_REQUEST)
        assertEquals("the next dial is still given the endpoint",
            WppTcpServer.PORT, Wireless.WifiVersionRequest.parseFrom(version).wppInfo.port)
    }

    @Test fun `a dial before our credentials are read waits for them and is not rejected`() = runBlocking {
        published.set(null)
        server.start()
        val phone = dial()
        assertNull("nothing may go out yet", phone.frames.poll(700, TimeUnit.MILLISECONDS))
        published.set(stable)
        phone.expect(WppMessageType.VERSION_REQUEST)
        Unit
    }

    @Test fun `a dial whose credentials never come is closed so the phone keeps the endpoint`() = runBlocking {
        published.set(null)
        server.start()
        val phone = dial()
        assertNull("nothing may go out yet", phone.frames.poll(700, TimeUnit.MILLISECONDS))
        // Inside the phone's 10 s read limit.
        clock.addAndGet(9_000)
        phone.expectClosedWithout(WppMessageType.CONNECTION_REJECTION)
    }

    @Test fun `an incomplete network after Type 1 ends the whole exchange and frees the peer`() = runBlocking {
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.VERSION_RESPONSE)
        phone.expect(WppMessageType.START_REQUEST)
        // WifiDirectManager forwards a group whose passphrase it could not read as "".
        published.set(stable.copy(psk = ""))
        phone.send(WppMessageType.INFO_REQUEST)
        phone.expectClosedWithout(WppMessageType.INFO_RESPONSE)
        awaitNoReservations()

        published.set(stable)
        dial().expect(WppMessageType.VERSION_REQUEST)
        Unit
    }

    @Test fun `a same-IP replacement after Type 1 is not sent under the admitted endpoint`() = runBlocking {
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.VERSION_RESPONSE)
        phone.expect(WppMessageType.START_REQUEST)
        published.set(stable.copy(ssid = "DIRECT-BB-OHU", bssid = "02:66:77:88:99:AA", identity = GroupIdentityStability.UNPROVEN))
        phone.send(WppMessageType.INFO_REQUEST)
        phone.expectClosedWithout(WppMessageType.INFO_RESPONSE)
        awaitNoReservations()
    }

    @Test fun `the admitted network re-judged as not to be kept ends the exchange`() = runBlocking {
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.VERSION_RESPONSE)
        phone.expect(WppMessageType.START_REQUEST)
        published.set(stable.copy(identity = GroupIdentityStability.UNPROVEN))
        phone.send(WppMessageType.INFO_REQUEST)
        phone.expectClosedWithout(WppMessageType.INFO_RESPONSE)
    }

    @Test fun `a replacement between admission and Type 4 sends nothing for it`() = runBlocking {
        val replacement = stable.copy(ssid = "DIRECT-BB-OHU", ip = "192.168.50.1")
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val swapping = object : WppTcpServer.Callbacks by callbacks {
            // The first read is admission; the group is replaced right after it.
            override fun credentials() = if (reads.getAndIncrement() == 0) stable else replacement
        }
        val raced = WppTcpServer(mock(Context::class.java), scope, swapping, { listener() }, { tlsFactory }, { clock.get() + System.nanoTime() / 1_000_000 }, namedChannel)
        try {
            raced.start()
            dial().expectClosedWithout(WppMessageType.VERSION_REQUEST)
        } finally { raced.stop() }
    }

    @Test fun `settling ends on its own deadline and frees the peer`() = runBlocking {
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.VERSION_RESPONSE)
        phone.expect(WppMessageType.START_REQUEST)
        phone.send(WppMessageType.INFO_REQUEST)
        phone.expect(WppMessageType.INFO_RESPONSE)
        // Ping is a read-loop barrier: the Type 3 action has returned and the stage timer is set.
        phone.send(WppMessageType.PING_REQUEST)
        phone.expect(WppMessageType.PING_RESPONSE)
        // Past the whole settle budget with no session. StageTimeout alone never ended SETTLING.
        clock.addAndGet(NativeHandoffPolicy.MAX_SETTLE_MS + 1_000L)
        phone.expectClosedWithout(WppMessageType.INFO_RESPONSE)
        awaitNoReservations()
    }

    // --- "Always": an unpicked phone is held ---

    private fun versionResponse(address: String? = "AA:BB:CC:DD:EE:01"): ByteArray {
        val response = Wireless.WifiVersionResponse.newBuilder().setMajor(1).setMinor(7).setStatus(0)
        if (address != null) {
            response.setDeviceInfo(Wireless.WppWifiDeviceInfo.newBuilder().setBluetoothAddress(address))
        }
        return response.build().toByteArray()
    }

    /** Ping is a read-loop barrier: every earlier frame has been handled when the reply arrives. */
    private fun Phone.barrier() {
        send(WppMessageType.PING_REQUEST)
        expect(WppMessageType.PING_RESPONSE)
    }

    private suspend fun Phone.assertHeldSilently() {
        delay(800)
        assertTrue("a held phone hears nothing", frames.isEmpty())
        assertEquals("the socket stays open", 1L, closed.count)
    }

    @Test fun `an unpicked phone hears nothing after Type 5 and no rejection`() = runBlocking {
        gates.set(true)
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.VERSION_RESPONSE, versionResponse())
        phone.barrier()
        clock.addAndGet(WppHandshakeSession.VERSION_RESPONSE_TIMEOUT_MS + WppHandshakeSession.INFO_REQUEST_TIMEOUT_MS)
        phone.assertHeldSilently()
    }

    @Test fun `a held phone gets Type 1 once it is picked`() = runBlocking {
        gates.set(true)
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.VERSION_RESPONSE, versionResponse())
        phone.barrier()
        phone.assertHeldSilently()
        admits.set(true)
        assertEquals(stable.ip, Wireless.WifiStartRequest.parseFrom(phone.expect(WppMessageType.START_REQUEST)).ipAddress)
    }

    @Test fun `a held phone whose Type 5 says -8 is not failed and gets Type 1 once picked`() = runBlocking {
        // The gate (Picked) and the refused-channel record both act on the same Type 5.
        gates.set(true)
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        val refused = Wireless.WifiVersionResponse.parseFrom(versionResponse()).toBuilder().setStatus(-8).build()
        phone.send(WppMessageType.VERSION_RESPONSE, refused.toByteArray())
        phone.barrier()
        phone.assertHeldSilently()
        admits.set(true)
        assertEquals(stable.ip, Wireless.WifiStartRequest.parseFrom(phone.expect(WppMessageType.START_REQUEST)).ipAddress)
    }

    @Test fun `a phone that never answers Type 4 is held past the version timeout`() = runBlocking {
        gates.set(true)
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        clock.addAndGet(WppHandshakeSession.VERSION_RESPONSE_TIMEOUT_MS + 1_000L)
        delay(600)
        phone.barrier()
        clock.addAndGet(WppHandshakeSession.INFO_REQUEST_TIMEOUT_MS)
        phone.assertHeldSilently()
    }

    @Test fun `a gated phone with no address gets Type 1 when the gate admits it`() = runBlocking {
        gates.set(true)
        allowsNoAddress.set(true)
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.barrier()
        clock.addAndGet(WppHandshakeSession.VERSION_RESPONSE_TIMEOUT_MS + 1_000L)
        delay(600)
        phone.assertHeldSilently()
        // One dial: the first ask counts, the ticks after it do not.
        assertTrue("asked on the tick: $asks", asks.size >= 2)
        assertEquals(true, asks.first())
        assertTrue("later asks are not first: $asks", asks.drop(1).none { it })
        admits.set(true)
        assertEquals(stable.ip, Wireless.WifiStartRequest.parseFrom(phone.expect(WppMessageType.START_REQUEST)).ipAddress)
    }

    @Test fun `a phone that sends type 2 before type 5 gets no Type 1 and no Type 3 while unpicked`() = runBlocking {
        gates.set(true)
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.INFO_REQUEST)
        phone.barrier()
        clock.addAndGet(WppHandshakeSession.VERSION_RESPONSE_TIMEOUT_MS + WppHandshakeSession.INFO_REQUEST_TIMEOUT_MS)
        phone.assertHeldSilently()
    }

    @Test fun `a held exchange closes after PICK_HOLD_MS and the same IP can dial again`() = runBlocking {
        gates.set(true)
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.VERSION_RESPONSE, versionResponse())
        phone.barrier()
        clock.addAndGet(WppHandshakeSession.PICK_HOLD_MS + 1_000L)
        phone.expectClosedWithout(WppMessageType.CONNECTION_REJECTION)
        assertTrue("a plain close sends nothing", phone.frames.isEmpty())
        awaitNoReservations()
        dial().expect(WppMessageType.VERSION_REQUEST)
        Unit
    }

    @Test fun `an ungated server sends Type 1 after Type 5 as before`() = runBlocking {
        server.start()
        val phone = dial()
        phone.expect(WppMessageType.VERSION_REQUEST)
        phone.send(WppMessageType.VERSION_RESPONSE, versionResponse())
        phone.expect(WppMessageType.START_REQUEST)
        Unit
    }

    // --- doubles ---

    private fun listener(): ServerSocket = mock(ServerSocket::class.java).also { socket ->
        `when`(socket.localPort).thenReturn(WppTcpServer.PORT)
        doAnswer {
            while (!listenerClosed.get()) dials.poll(50, TimeUnit.MILLISECONDS)?.let { return@doAnswer it }
            throw SocketException("closed")
        }.`when`(socket).accept()
        doAnswer { listenerClosed.set(true); null }.`when`(socket).close()
    }

    private inner class Phone(val tls: SSLSocket, private val toServer: OutputStream) {
        val frames = LinkedBlockingQueue<ByteArray>()
        val closed = CountDownLatch(1)

        fun send(type: Int, payload: ByteArray = ByteArray(0)) {
            toServer.write(WppFraming.encodeFrame(payload, type))
            toServer.flush()
        }

        /** The next frame's payload, asserting its type. */
        fun expect(type: Int): ByteArray {
            val frame = frames.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("no Type $type within 5s")
            assertEquals(type, WppFraming.decodeType(frame))
            return frame.copyOfRange(WppFraming.HEADER_SIZE, frame.size)
        }

        fun expectClosedWithout(type: Int) {
            assertTrue("the exchange must end, closing TLS", closed.await(5, TimeUnit.SECONDS))
            val sent = generateSequence { frames.poll() }.map { WppFraming.decodeType(it) }.toList()
            assertTrue("Type $type must not go out, sent $sent", type !in sent)
        }
    }

    private fun dial(): Phone {
        val inputBytes = LinkedBlockingQueue<Int>()
        val fromPhone = object : java.io.InputStream() {
            private var ended = false
            override fun read(): Int {
                if (ended) return -1
                return inputBytes.take().also { if (it < 0) ended = true }
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val value = read()
                if (value < 0) return -1
                b[off] = value.toByte()
                return 1
            }
            override fun close() { inputBytes.offer(-1) }
        }
        val toServer = object : OutputStream() {
            override fun write(b: Int) { inputBytes.put(b and 255) }
        }
        val raw = mock(Socket::class.java)
        val tls = mock(SSLSocket::class.java)
        lateinit var phone: Phone
        val output = object : OutputStream() {
            override fun write(b: Int) = throw UnsupportedOperationException()
            override fun write(b: ByteArray, off: Int, len: Int) { phone.frames.put(b.copyOfRange(off, off + len)) }
        }
        `when`(raw.inetAddress).thenReturn(peer)
        `when`(raw.port).thenReturn(40_000)
        `when`(tlsFactory.createSocket(raw, peer.hostAddress, 40_000, true)).thenReturn(tls)
        `when`(tls.inputStream).thenReturn(fromPhone)
        `when`(tls.outputStream).thenReturn(output)
        phone = Phone(tls, toServer)
        doAnswer { fromPhone.close(); phone.closed.countDown(); null }.`when`(tls).close()
        dials.put(raw)
        return phone
    }

    private suspend fun awaitNoReservations() {
        val field = WppTcpServer::class.java.getDeclaredField("connections").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val connections = field.get(server) as Map<InetAddress, Socket>
        withTimeout(5_000) {
            while (synchronized(connections) { connections.isNotEmpty() }) delay(10)
        }
        assertNull(synchronized(connections) { connections[peer] })
    }
}
