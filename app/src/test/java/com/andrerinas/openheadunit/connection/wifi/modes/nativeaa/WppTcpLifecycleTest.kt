package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import android.content.Context
import com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStability
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*
import org.mockito.kotlin.argumentCaptor
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** Drives the production TLS-to-hold path, with only the socket and Android context doubled. */
class WppTcpLifecycleTest {
    @Test fun `stop while bind is blocked closes the unpublished listener`() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val listener = mock(ServerSocket::class.java)
        val bound = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val closed = CountDownLatch(1)
        doAnswer {
            bound.countDown()
            check(resume.await(3, TimeUnit.SECONDS))
            null
        }.`when`(listener).bind(any())
        doAnswer { closed.countDown(); null }.`when`(listener).close()
        val server = WppTcpServer(
            mock(Context::class.java), owner, mock(WppTcpServer.Callbacks::class.java),
            createServerSocket = { listener }, createTlsFactory = { mock(SSLSocketFactory::class.java) }
        )
        try {
            server.start()
            assertTrue(bound.await(3, TimeUnit.SECONDS))
            server.stop()
            resume.countDown()
            assertTrue("the unpublished listener must not leak after stop", closed.await(3, TimeUnit.SECONDS))
            assertNull(server.listeningPort)
            verify(listener, never()).accept()
            Unit
        } finally { resume.countDown(); server.stop(); owner.cancel() }
    }

    @Test fun `listener binds to the resolved group address not every interface`() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val listener = mock(ServerSocket::class.java)
        val bound = CountDownLatch(1)
        val resume = CountDownLatch(1)
        doAnswer {
            bound.countDown()
            check(resume.await(3, TimeUnit.SECONDS))
            null
        }.`when`(listener).bind(any())
        val address = InetAddress.getByName("192.168.49.1")
        val server = WppTcpServer(
            mock(Context::class.java), owner, mock(WppTcpServer.Callbacks::class.java),
            createServerSocket = { listener }, createTlsFactory = { mock(SSLSocketFactory::class.java) },
            resolveBindAddress = { address }
        )
        try {
            server.start()
            assertTrue(bound.await(3, TimeUnit.SECONDS))
            server.stop()
            resume.countDown()
            val captor = argumentCaptor<SocketAddress>()
            verify(listener).bind(captor.capture())
            val boundAddress = captor.firstValue as InetSocketAddress
            assertEquals("192.168.49.1", boundAddress.address.hostAddress)
            assertEquals(WppTcpServer.PORT, boundAddress.port)
            Unit
        } finally { resume.countDown(); server.stop(); owner.cancel() }
    }

    @Test fun `a group address that cannot bind falls back to every interface`() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val listener = mock(ServerSocket::class.java)
        val attempts = AtomicInteger(0)
        val bound = CountDownLatch(1)
        val resume = CountDownLatch(1)
        doAnswer {
            if (attempts.incrementAndGet() == 1) throw BindException("cannot assign requested address")
            bound.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            null
        }.`when`(listener).bind(any())
        val address = InetAddress.getByName("192.168.49.1")
        val server = WppTcpServer(
            mock(Context::class.java), owner, mock(WppTcpServer.Callbacks::class.java),
            createServerSocket = { listener }, createTlsFactory = { mock(SSLSocketFactory::class.java) },
            resolveBindAddress = { address }
        )
        try {
            server.start()
            assertTrue(bound.await(5, TimeUnit.SECONDS))
            server.stop()
            resume.countDown()
            val captor = argumentCaptor<SocketAddress>()
            verify(listener, times(2)).bind(captor.capture())
            val addresses = captor.allValues.map { it as InetSocketAddress }
            assertEquals("192.168.49.1", addresses[0].address.hostAddress)
            assertTrue(addresses[1].address.isAnyLocalAddress)
            assertEquals(WppTcpServer.PORT, addresses[1].port)
            Unit
        } finally { resume.countDown(); server.stop(); owner.cancel() }
    }

    @Test fun `an accepted job from a retired server cannot begin TLS on the next run`() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = WppTcpServer(mock(Context::class.java), owner, mock(WppTcpServer.Callbacks::class.java))
        val raw = mock(Socket::class.java)
        val factory = mock(SSLSocketFactory::class.java)
        server.stop() // invalidates generation zero before its accepted coroutine starts
        WppTcpServer::class.java.getDeclaredField("running").apply {
            isAccessible = true
            setBoolean(server, true) // a later run is live; running alone is insufficient
        }
        try {
            withTimeout(3000) { runConnection(server, raw, factory) }
            verifyNoInteractions(factory)
            verify(raw).close()
        } finally {
            server.stop()
            owner.cancel()
        }
    }

    @Test fun `withheld endpoint stays open and answers only pings until projection ends`() = runBlocking {
        val projecting = AtomicBoolean(true)
        val callbacks = mock(WppTcpServer.Callbacks::class.java)
        `when`(callbacks.strategy()).thenReturn(NativeStrategy.WIFI_DIRECT)
        `when`(callbacks.credentials()).thenReturn(NativeNetworkCredentials("DIRECT-AA", "12345678", "192.168.49.1", "02:11:22:33:44:55", GroupIdentityStability.RENAMED))
        `when`(callbacks.projectionSessionUp()).thenAnswer { projecting.get() }
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = WppTcpServer(mock(Context::class.java), owner, callbacks)
        WppTcpServer::class.java.getDeclaredField("running").apply {
            isAccessible = true
            setBoolean(server, true)
        }
        val input = PipedInputStream()
        val phone = PipedOutputStream(input)
        val output = ByteArrayOutputStream()
        val raw = mock(Socket::class.java)
        val tls = mock(SSLSocket::class.java)
        val factory = mock(SSLSocketFactory::class.java)
        val handshaken = CountDownLatch(1)
        `when`(raw.inetAddress).thenReturn(InetAddress.getLoopbackAddress())
        `when`(raw.port).thenReturn(5299)
        `when`(factory.createSocket(raw, raw.inetAddress.hostAddress, 5299, true)).thenReturn(tls)
        `when`(tls.inputStream).thenReturn(input)
        `when`(tls.outputStream).thenReturn(output)
        doAnswer { handshaken.countDown(); null }.`when`(tls).startHandshake()
        doAnswer { input.close(); null }.`when`(tls).close()
        val session = async(Dispatchers.IO) { runConnection(server, raw, factory) }
        try {
            assertTrue(handshaken.await(3, TimeUnit.SECONDS))
            val payload = byteArrayOf(8, 1)
            phone.write(WppFraming.encodeFrame(payload, WppMessageType.PING_REQUEST))
            phone.flush()
            withTimeout(3000) {
                while (output.size() == 0 && !session.isCompleted) delay(10)
            }
            // The old early-refusal path completes with no reply and a closed TLS socket.
            assertFalse("active projection must retain its control connection", session.isCompleted)
            assertArrayEquals(WppFraming.encodeFrame(payload, WppMessageType.PING_RESPONSE), output.toByteArray())
            verify(tls, never()).close()
            verify(callbacks, never()).noteDialRefused()
            verify(callbacks, never()).noteEndpointAdvertised(org.mockito.kotlin.any())
            projecting.set(false)
            withTimeout(3000) { session.await() }
            verify(tls).close()
        } finally {
            projecting.set(false)
            server.stop()
            phone.close()
            input.close()
            session.cancelAndJoin()
            owner.cancel()
        }
    }

    @Test fun `version endpoint and advertisement record use the selected network`() = runBlocking {
        val original = NativeNetworkCredentials("DIRECT-AA", "12345678", "192.168.49.1",
            "02:11:22:33:44:55", GroupIdentityStability.STABLE)
        var published = original
        val callbacks = mock(WppTcpServer.Callbacks::class.java)
        `when`(callbacks.credentials()).thenAnswer { published }
        // Replace the group between selecting its credentials and deciding whether to advertise.
        `when`(callbacks.strategy()).thenAnswer {
            published = original.copy(ip = "192.168.50.1", identity = GroupIdentityStability.RENAMED)
            NativeStrategy.WIFI_DIRECT
        }
        `when`(callbacks.carInfo()).thenReturn(WppMessages.carInfo("OHU", "HU", "2026", "1", "OHU", "HU"))
        val scope = CoroutineScope(SupervisorJob())
        val server = WppTcpServer(
            mock(Context::class.java), scope, callbacks,
            // A nameable channel: the endpoint gate is a separate question from the identity one
            // this test asks about, and a mock Context reports neither a group nor a station.
            resolveChannel = { WppSessionChannel.Measured(2447) },
        )
        val running = WppTcpServer::class.java.getDeclaredField("running").apply { isAccessible = true }
        val listener = mock(ServerSocket::class.java)
        `when`(listener.localPort).thenReturn(5289)
        WppTcpServer::class.java.getDeclaredField("serverSocket").apply { isAccessible = true }.set(server, listener)
        running.setBoolean(server, true)
        val output = object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray) {
                super.write(bytes)
                running.setBoolean(server, false) // End the exchange after its opening frame.
            }
        }
        val inbound = kotlinx.coroutines.channels.Channel<NativeAaHandshakeManager.ProtobufMessage>()
        try {
            mockStatic(android.os.SystemClock::class.java).use { clock ->
                clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenReturn(1_000L)
                suspendCoroutineUninterceptedOrReturn<Unit> { continuation ->
                    WppTcpServer::class.java.getDeclaredMethod("runExchange", java.io.OutputStream::class.java,
                        kotlinx.coroutines.channels.Channel::class.java, Long::class.javaPrimitiveType,
                        NativeNetworkCredentials::class.java, Continuation::class.java).apply { isAccessible = true }
                        .invoke(server, output, inbound, 0L, original, continuation)
                }
            }
            val bytes = output.toByteArray()
            assertEquals(WppMessageType.VERSION_REQUEST, WppFraming.decodeType(bytes))
            val version = com.andrerinas.openheadunit.aap.protocol.proto.Wireless.WifiVersionRequest
                .parseFrom(bytes.copyOfRange(4, bytes.size))
            assertEquals(original.ip, version.wppInfo.ipAddress)
            verify(callbacks).noteEndpointAdvertised(original)
        } finally { inbound.close(); scope.cancel() }
    }

    private suspend fun runConnection(server: WppTcpServer, raw: Socket, factory: SSLSocketFactory): Unit =
        suspendCoroutineUninterceptedOrReturn { continuation ->
            val method = WppTcpServer::class.java.getDeclaredMethod(
                "handleConnection", Socket::class.java, SSLSocketFactory::class.java,
                Long::class.javaPrimitiveType, Continuation::class.java
            ).apply { isAccessible = true }
            method.invoke(server, raw, factory, 0L, continuation)
        }
}
