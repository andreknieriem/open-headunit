package com.andrerinas.openheadunit.aap

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.SystemClock
import android.media.AudioManager
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.bluetooth.goc.VendorBtWatch
import com.andrerinas.openheadunit.connection.bluetooth.goc.VendorCallState
import com.andrerinas.openheadunit.connection.projection.ProjectionConnection
import com.andrerinas.openheadunit.connection.projection.SocketProjectionConnection
import com.andrerinas.openheadunit.connection.wifi.modes.helper.NearbySocket
import com.andrerinas.openheadunit.connection.wifi.server.WirelessServer
import com.andrerinas.openheadunit.connection.wifi.server.WirelessServerHistory
import com.andrerinas.openheadunit.decoder.video.VideoDecoder
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong

/** A radio that stops for a phone call must not end the session; a phone that left must. */
@OptIn(ExperimentalCoroutinesApi::class)
class StalledLinkTest {

    /** Delivers [wire], silent for [stallMs] before the byte at [stallAt]. Time passes only in the timeout check. */
    private class StallingSocket(
        private val host: String, private val wire: ByteArray,
        private val stallAt: Int, private val stallMs: Int,
    ) : Socket() {
        private var timeoutMs = 0
        private var position = 0
        private var stalled = false
        private val stream = object : InputStream() {
            override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (position == wire.size) return -1
                if (position == stallAt && !stalled) {
                    if (timeoutMs in 1..stallMs) throw SocketTimeoutException()
                    stalled = true
                }
                val end = if (position < stallAt) minOf(stallAt, wire.size) else wire.size
                val count = minOf(len, end - position)
                wire.copyInto(b, off, position, position + count)
                position += count
                return count
            }
        }
        override fun getInetAddress(): InetAddress = InetAddress.getByName(host)
        override fun getPort() = 5288
        override fun isConnected() = true
        override fun isClosed() = false
        override fun setSoTimeout(timeout: Int) { timeoutMs = timeout }
        override fun getInputStream(): InputStream = stream
        override fun getOutputStream() = ByteArrayOutputStream()
    }

    private val phone = "192.0.2.1"
    private val loopback = "127.0.0.1"
    private val body = ByteArray(40) { it.toByte() }

    /** One first fragment: 4 header bytes, 4 bytes of total length, then the body. */
    private val wire = byteArrayOf(3, 9, 0, body.size.toByte(), 0, 0, 0, 80) + body
    private val inHeader = 2
    private val inTotal = 6
    private val inBody = 20

    /** What the real reader returns for one message over the real socket connection. */
    private fun read(host: String, stallAt: Int, stallMs: Int): Pair<Int, Int> =
        mockStatic(SystemClock::class.java).use {
            val connection = SocketProjectionConnection(
                StallingSocket(host, wire, stallAt, stallMs), mock(Context::class.java))
            val ssl = mock(AapSsl::class.java)
            var decrypted = 0
            `when`(ssl.decrypt(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(), any())).thenAnswer {
                val start = it.getArgument<Int>(0)
                val bytes = it.getArgument<ByteArray>(2).copyOfRange(start, start + it.getArgument<Int>(1))
                org.junit.Assert.assertArrayEquals("the body must arrive whole", body, bytes)
                decrypted++
                ByteArrayWithLimit(bytes, bytes.size)
            }
            val result = AapReadSingleMessage(connection, ssl, mock(AapMessageHandler::class.java)).read()
            result to decrypted
        }

    @Test fun `a radio stall inside any part of a message keeps the session and every byte`() {
        for (stallAt in listOf(0, inHeader, inTotal, inBody)) {
            assertEquals("stall at byte $stallAt", 0 to 1, read(phone, stallAt, 45_000))
        }
    }

    @Test fun `a radio silent past the limit still ends the session`() {
        for (stallAt in listOf(0, inHeader, inTotal, inBody)) {
            assertEquals("the watch ends it first, so the read still waits at byte $stallAt",
                0 to 1, read(phone, stallAt, StalledLinkPolicy.RADIO_SILENCE_MS.toInt() + 2_000))
            assertEquals("stall at byte $stallAt", -1 to 0, read(phone, stallAt, 66_000))
        }
    }

    @Test fun `loopback keeps its short limits because no radio can stall it`() {
        assertEquals(0 to 1, read(loopback, 0, 14_000))
        assertEquals(-1 to 0, read(loopback, 0, 16_000))
        assertEquals(-1 to 0, read(loopback, inBody, 11_000))
    }

    @Test fun `silence already spent counts toward the abandoned limit`() {
        assertFalse(StalledLinkPolicy.endsSession(true, 50_000, 0, 59_999, phoneStartedOver = true))
        assertTrue(StalledLinkPolicy.endsSession(true, 50_000, 0, 60_000, phoneStartedOver = true))
        assertTrue(StalledLinkPolicy.endsSession(true, 50_000, 0, 95_000, phoneStartedOver = true))
        assertFalse("nothing heard yet is not a verdict",
            StalledLinkPolicy.endsSession(true, 0, 0, 90_000, phoneStartedOver = true))
    }

    private class Session(connection: ProjectionConnection) {
        val time = TestCoroutineScheduler()
        val transport: AapTransport = mock(AapTransport::class.java)
        val manager: CommManager = mock(CommManager::class.java, CALLS_REAL_METHODS)
        val context: Context = mock(Context::class.java)
        val audioManager: AudioManager = mock(AudioManager::class.java)
        val state = MutableStateFlow<CommManager.ConnectionState>(CommManager.ConnectionState.HandshakeComplete)
        init {
            set("_scope", CoroutineScope(SupervisorJob() + StandardTestDispatcher(time)))
            set("_connection", connection)
            set("_transport", transport)
            set("transportLifecycleLock", Any())
            set("_connectionState", state)
            set("context", context)
            // Mode 0 is MODE_NORMAL: no call.
            `when`(context.getSystemService(Context.AUDIO_SERVICE)).thenReturn(audioManager)
            set("settings", mock(Settings::class.java))
            set("videoDecoder", mock(VideoDecoder::class.java))
            val audio = mock(AapAudio::class.java)
            `when`(audio.sessionConfig).thenReturn(mock(AudioSessionConfig::class.java))
            `when`(transport.aapAudio).thenReturn(audio)
            heardAt(50_000)
        }
        fun set(name: String, value: Any?) =
            CommManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(manager, value)
        fun heardAt(ms: Long) { `when`(transport.lastMessageReceivedMs).thenReturn(ms) }
        fun pass(ms: Long) { time.advanceTimeBy(ms); time.runCurrent() }
        fun ended(count: Int) = verify(transport, if (count == 0) never() else times(count)).quit(false)
    }

    private fun link(host: String) = SocketProjectionConnection(host, 5288, mock(Context::class.java))

    @Test fun `a phone that starts over ends the silent session after ten seconds, not sixty`() = Watch().use { w ->
        w.call = true
        w.pass(3)
        w.phoneReturns()
        w.pass(6); w.session.ended(0)
        w.pass(1); w.session.ended(1)
    }

    @Test fun `a message from the phone cancels the early end`() = Watch().use { w ->
        w.call = true
        w.pass(3)
        w.phoneReturns()
        w.pass(3)
        w.session.heardAt(w.now.get())
        w.pass(59); w.session.ended(0)
    }

    @Test fun `a slow body cancels the early end`() = Watch().use { w ->
        w.call = true
        w.pass(3)
        w.phoneReturns()
        repeat(5) { w.pass(4); w.byte() }
        w.session.ended(0)
        w.pass(59); w.session.ended(0)
    }

    @Test fun `a newer session is never ended for an old one`() = Watch().use { w ->
        w.phoneReturns()
        w.session.set("_transport", mock(AapTransport::class.java))
        w.pass(60)
        w.session.ended(0)
    }

    @Test fun `USB, loopback and Nearby sessions are left alone`() {
        val nearby = SocketProjectionConnection(NearbySocket(), mock(Context::class.java))
        for (connection in listOf(link(loopback), mock(ProjectionConnection::class.java), nearby)) {
            Watch(connection, reading = false).use { w ->
                w.startReading()
                w.phoneReturns()
                w.pass(60)
                w.session.ended(0)
            }
        }
    }

    @Test fun `a session that nothing reads yet is not silent, and reading starts one watch`() =
        Watch(reading = false).use { w ->
            w.handshake()
            w.pass(20); w.session.ended(0)
            w.startReading()
            w.startReading()
            w.pass(14); w.session.ended(0)
            w.pass(1); w.session.ended(1)
        }

    @Test fun `a phone noted during TLS or before reading harms no session`() = Watch(reading = false).use { w ->
        w.phoneReturns()
        w.pass(20)
        w.handshake()
        w.phoneReturns()
        w.pass(20); w.session.ended(0)
        w.startReading()
        w.pass(9); w.session.ended(0)
        w.byte()
        w.pass(14); w.session.ended(0)
    }

    @Test fun `a phone noted before reading counts from the start of reading`() = Watch(reading = false).use { w ->
        w.handshake()
        w.phoneReturns()
        w.pass(20)
        w.startReading()
        w.pass(9); w.session.ended(0)
        w.pass(1); w.session.ended(1)
    }

    @Test fun `time asleep is not silence`() {
        for (startedOver in listOf(false, true)) Watch().use { w ->
            w.pass(8)
            if (startedOver) w.phoneReturns()
            w.now.addAndGet(3_600_000)
            w.pass(1); w.session.ended(0)
            val limit = if (startedOver) 10 else 15
            w.pass(limit - 1); w.session.ended(0)
            w.pass(1); w.session.ended(1)
        }
    }

    @Test fun `a client the server refuses is noted as the phone starting over`() = mockStatic(SystemClock::class.java).use {
        val manager = mock(CommManager::class.java)
        `when`(manager.isConnected).thenReturn(true)
        val component = mock(AppComponent::class.java)
        `when`(component.commManager).thenReturn(manager)
        val app = mock(App::class.java)
        App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
        val service = mock(AapService::class.java)
        `when`(service.applicationContext).thenReturn(app)
        `when`(service.serviceScope).thenReturn(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val client = mock(Socket::class.java)
        // The server socket is replaced, so no port is bound.
        onThisThread {
            mockConstruction(ServerSocket::class.java) { server, _ ->
                `when`(server.accept()).thenReturn(client, null)
            }.use {
                WirelessServer(registerNsd = false, service, WirelessServerHistory()).start()
            }
        }
        verify(manager).endSessionIfPhoneLeft(any())
        verify(client).close()
    }

    /** Runs IO work on the calling thread, the only one where static and constructor mocks apply. */
    private fun onThisThread(block: suspend () -> Unit) {
        val here = Dispatchers.Unconfined
        mockStatic(Dispatchers::class.java, CALLS_REAL_METHODS).use { dispatchers ->
            dispatchers.`when`<CoroutineDispatcher> { Dispatchers.IO }.thenReturn(here)
            runBlocking { block() }
        }
    }

    @Test fun `the policy ends a radio session after 15 s of silence outside a call and 60 s in one`() {
        assertFalse(StalledLinkPolicy.endsSession(false, 1_000, 0, 15_999))
        assertTrue(StalledLinkPolicy.endsSession(false, 1_000, 0, 16_000))
        assertFalse(StalledLinkPolicy.endsSession(true, 1_000, 0, 46_000))
        assertFalse(StalledLinkPolicy.endsSession(true, 1_000, 0, 60_999))
        assertTrue(StalledLinkPolicy.endsSession(true, 1_000, 0, 61_000))
        assertFalse("nothing heard yet is not a verdict", StalledLinkPolicy.endsSession(false, 0, 0, 90_000))
    }

    /** The real watch over a socket link, with one clock for the policy and the scheduler. */
    private inner class Watch(
        val connection: ProjectionConnection =
            SocketProjectionConnection(StallingSocket(phone, wire, 0, 0), mock(Context::class.java)),
        reading: Boolean = true,
    ) : AutoCloseable {
        val now = AtomicLong(50_000)
        private val clock = mockStatic(SystemClock::class.java).also { c ->
            c.`when`<Long> { SystemClock.elapsedRealtime() }.thenAnswer { now.get() }
        }
        val session = Session(connection)
        var call = false

        init {
            if (reading) {
                session.manager.watchStalledLink(session.transport, connection as SocketProjectionConnection) { call }
                session.pass(0)
            } else session.heardAt(0)
        }

        /** The real end of TLS, up to the point where the projection screen is awaited. */
        fun handshake() {
            `when`(session.transport.startHandshake(any(), anyOrNull())).thenReturn(true)
            session.state.value = CommManager.ConnectionState.Connected
            onThisThread { session.manager.startHandshake() }
            assertEquals(CommManager.ConnectionState.HandshakeComplete, session.state.value)
            session.pass(0)
        }

        /** The real start of the read loop. */
        fun startReading() {
            onThisThread { session.manager.startReading() }
            assertEquals(CommManager.ConnectionState.TransportStarted, session.state.value)
            session.pass(0)
        }

        fun phoneReturns() = session.manager.endSessionIfPhoneLeft("test")

        /** Whole seconds, one watch tick each. */
        fun pass(seconds: Int) = repeat(seconds) { now.addAndGet(1_000); session.pass(1_000) }

        /** One byte arrives from the phone. */
        fun byte() { connection.recvBlocking(ByteArray(1), 1, 1_000, true) }

        override fun close() = clock.close()
    }

    @Test fun `45 s of silence inside a call keeps the session and 60 s ends it`() = Watch().use { w ->
        w.call = true
        w.pass(45); w.session.ended(0)
        w.pass(14); w.session.ended(0)
        w.pass(1); w.session.ended(1)
    }

    @Test fun `a call or a ring in the audio mode keeps the session the reader started past 15 s`() {
        for (mode in listOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_RINGTONE)) {
            Watch(reading = false).use { w ->
                `when`(w.session.audioManager.mode).thenReturn(mode)
                w.startReading()
                w.pass(59); w.session.ended(0)
                w.pass(1); w.session.ended(1)
            }
        }
    }

    @Test fun `a vendor ring keeps the session while the audio mode stays normal`() =
        Watch(reading = false).use { w ->
            val context = mock(Context::class.java)
            `when`(context.packageManager).thenReturn(mock(PackageManager::class.java))
            var receiver: BroadcastReceiver? = null
            fun send(action: String) = receiver!!.onReceive(context,
                mock(Intent::class.java).also { `when`(it.action).thenReturn(action) })
            mockConstruction(IntentFilter::class.java).use {
                mockStatic(ContextCompat::class.java).use { compat ->
                    compat.`when`<Any?> { ContextCompat.registerReceiver(any(), any(), any(), anyInt()) }
                        .thenAnswer { receiver = it.getArgument(1); null }
                    VendorBtWatch.start(context)
                }
            }
            try {
                send(VendorCallState.ACTION_INCOMING)
                w.startReading()
                w.pass(45); w.session.ended(0)
                send(VendorCallState.ACTION_END)
                w.pass(15); w.session.ended(1)
            } finally {
                VendorBtWatch.stop(context)
            }
            assertFalse(VendorBtWatch.isCallUp())
        }

    @Test fun `the same silence outside a call ends at 15 s`() = Watch().use { w ->
        w.pass(14); w.session.ended(0)
        w.pass(1); w.session.ended(1)
    }

    @Test fun `a call that starts after 8 s of silence extends the wait`() = Watch().use { w ->
        w.pass(8)
        w.call = true
        w.pass(30); w.session.ended(0)
    }

    @Test fun `a call that ends in the silence gives 15 s more, within the 60 s limit`() = Watch().use { w ->
        w.call = true
        w.pass(20)
        w.call = false
        w.pass(1)
        w.pass(14); w.session.ended(0)
        w.pass(1); w.session.ended(1)
    }

    @Test fun `a call that ends late in the silence does not push past 60 s`() = Watch().use { w ->
        w.call = true
        w.pass(50)
        w.call = false
        w.pass(9); w.session.ended(0)
        w.pass(1); w.session.ended(1)
    }

    @Test fun `a message from the phone restarts the 15 s`() = Watch().use { w ->
        w.pass(12)
        w.session.heardAt(w.now.get())
        w.pass(14); w.session.ended(0)
        w.pass(1); w.session.ended(1)
    }

    @Test fun `a body that arrives slowly but steadily is not silence`() = Watch().use { w ->
        repeat(5) { w.pass(10); w.byte() }
        w.session.ended(0)
        w.pass(14); w.session.ended(0)
        w.pass(1); w.session.ended(1)
    }

    @Test fun `a session that is gone is not watched or ended`() = Watch().use { w ->
        w.session.set("_transport", mock(AapTransport::class.java))
        w.pass(90)
        w.session.ended(0)
    }
}
