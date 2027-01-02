package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import android.app.Application
import android.content.Context
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy.RestartCause
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class LocalOnlyHotspotHostTest {

    private val ledger = LocalHotspotLedger<LocalOnlyHotspotHost>()
    private val wifi = mock(WifiManager::class.java)
    private val context = mock(Context::class.java).also {
        `when`(it.applicationContext).thenReturn(it)
        `when`(it.getSystemService(Context.WIFI_SERVICE)).thenReturn(wifi)
    }
    private val events = mutableListOf<LocalOnlyHotspotHost.Event>()
    private var callback: WifiManager.LocalOnlyHotspotCallback? = null

    private fun host() = LocalOnlyHotspotHost(context, ledger)

    private fun captureCallback() {
        doAnswer {
            callback = it.arguments[0] as WifiManager.LocalOnlyHotspotCallback
            null
        }.`when`(wifi).startLocalOnlyHotspot(any(), any())
    }

    private fun reservation() = mock(WifiManager.LocalOnlyHotspotReservation::class.java)

    @Test
    fun `a call that throws spends nothing and its close changes nothing`() {
        doThrow(IllegalStateException("already open")).`when`(wifi).startLocalOnlyHotspot(any(), any())
        val host = host()
        host.start({ null }) { events += it }
        assertTrue(events.single() is LocalOnlyHotspotHost.Event.Threw)
        host.close()
        assertEquals(emptyList<Long>(), ledger.recentStarts(SystemClock.elapsedRealtime()))
        assertNull(ledger.lastEnd)
        assertNotNull(ledger.lastRefusedAtMs)
        assertFalse(ledger.hasUnansweredStart())
    }

    @Test
    fun `an answer after close closes the reservation before the mark clears and records the pair`() {
        captureCallback()
        val host = host()
        host.start({ "wlan1" to "192.168.97.139" }) { events += it }
        host.close()
        assertTrue(ledger.hasUnansweredStart())
        val res = reservation()
        var markedWhenClosed = false
        doAnswer { markedWhenClosed = ledger.hasUnansweredStart(); null }.`when`(res).close()
        callback!!.onStarted(res)
        verify(res, times(1)).close()
        assertTrue(markedWhenClosed)
        assertFalse(ledger.hasUnansweredStart())
        assertEquals("wlan1" to "192.168.97.139", ledger.lastPair)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a normal start then close closes the reservation once`() {
        captureCallback()
        val host = host()
        host.start({ null }) { events += it }
        val res = reservation()
        callback!!.onStarted(res)
        assertTrue(events.single() is LocalOnlyHotspotHost.Event.Started)
        assertTrue(host.isLive)
        assertFalse(ledger.hasUnansweredStart())
        host.close()
        host.close()
        verify(res, times(1)).close()
        assertEquals(RestartCause.CLOSE, ledger.lastEnd)
    }

    @Test
    fun `a platform stop after a start is the end and a later close does not move it`() {
        captureCallback()
        val host = host()
        host.start({ null }) { events += it }
        val res = reservation()
        callback!!.onStarted(res)
        callback!!.onStopped()
        assertTrue(events.last() is LocalOnlyHotspotHost.Event.Stopped)
        assertEquals(RestartCause.PLATFORM_STOP, ledger.lastEnd)
        host.close()
        assertEquals(RestartCause.PLATFORM_STOP, ledger.lastEnd)
        verify(res, times(0)).close()
    }

    private var refusals = 0

    private fun start5Ghz(host: LocalOnlyHotspotHost) =
        host.start({ null }, ask5Ghz = true, onRefused = { refusals++ }) { events += it }

    @Test
    @Config(sdk = [36])
    fun `a refused 5 GHz request falls back to the plain call on one budget stamp`() {
        captureCallback()
        var first: WifiManager.LocalOnlyHotspotCallback? = null
        doAnswer { first = it.arguments[2] as WifiManager.LocalOnlyHotspotCallback; null }
            .`when`(wifi).startLocalOnlyHotspotWithConfiguration(any(), any(), any())
        start5Ghz(host())
        verify(wifi, times(0)).startLocalOnlyHotspot(any(), any())
        first!!.onFailed(2)
        verify(wifi, times(1)).startLocalOnlyHotspot(any(), any())
        assertEquals(1, refusals)
        assertTrue(events.isEmpty())
        assertEquals(1, ledger.recentStarts(SystemClock.elapsedRealtime()).size)
        // The plain call's own failure keeps its path: it goes out, and asks no third time.
        callback!!.onFailed(2)
        assertTrue(events.single() is LocalOnlyHotspotHost.Event.Failed)
        verify(wifi, times(1)).startLocalOnlyHotspot(any(), any())
    }

    @Test
    @Config(sdk = [36])
    fun `a 5 GHz request that throws falls back without a failure`() {
        captureCallback()
        doThrow(IllegalArgumentException("no 5 GHz")).`when`(wifi)
            .startLocalOnlyHotspotWithConfiguration(any(), any(), any())
        start5Ghz(host())
        verify(wifi, times(1)).startLocalOnlyHotspot(any(), any())
        assertEquals(1, refusals)
        assertTrue(events.isEmpty())
        assertEquals(1, ledger.recentStarts(SystemClock.elapsedRealtime()).size)
    }

    private val answers = Channel<LocalOnlyHotspotHost.Event>(Channel.UNLIMITED)
    private var first5Ghz: WifiManager.LocalOnlyHotspotCallback? = null

    private fun startAwaited(): LocalOnlyHotspotHost {
        captureCallback()
        doAnswer { first5Ghz = it.arguments[2] as WifiManager.LocalOnlyHotspotCallback; null }
            .`when`(wifi).startLocalOnlyHotspotWithConfiguration(any(), any(), any())
        return host().also { it.start({ null }, ask5Ghz = true, onRefused = { refusals++ }) { e -> answers.trySend(e) } }
    }

    private fun startedReservation() = reservation().also {
        val config = mock(SoftApConfiguration::class.java)
        `when`(it.softApConfiguration).thenReturn(config)
    }

    @Test
    @Config(sdk = [36])
    fun `an unanswered 5 GHz request gives its stamp back`() = runTest {
        val host = startAwaited()
        assertEquals(LocalOnlyHotspotHost.Event.Unanswered5Ghz, host.awaitAnswer(answers, 20_000L))
        assertEquals(1, refusals)
        assertTrue(ledger.recentStarts(SystemClock.elapsedRealtime()).isEmpty())
        assertTrue(ledger.hasUnansweredStart())
        assertFalse(host.isLive)
    }

    @Test
    @Config(sdk = [36])
    fun `a late refusal gives the plain call a wait of its own`() = runTest {
        val host = startAwaited()
        val res = startedReservation()
        launch { delay(18_000L); first5Ghz!!.onFailed(2) }
        launch { delay(30_000L); callback!!.onStarted(res) }
        assertTrue(host.awaitAnswer(answers, 20_000L) is LocalOnlyHotspotHost.Event.Started)
    }

    @Test
    @Config(sdk = [36])
    fun `a 5 GHz hotspot the platform ends at once counts as refused`() {
        startAwaited()
        first5Ghz!!.onStarted(startedReservation())
        first5Ghz!!.onStopped()
        assertEquals(1, refusals)
    }

    @Test
    @Config(sdk = [36])
    fun `a 5 GHz hotspot that held is not refused when it ends`() {
        startAwaited()
        first5Ghz!!.onStarted(startedReservation())
        ShadowSystemClock.advanceBy(Duration.ofMillis(LocalHotspotPolicy.EARLY_END_MS + 1))
        first5Ghz!!.onFailed(2)
        assertEquals(0, refusals)
        // A failure after a start makes no second call.
        verify(wifi, times(0)).startLocalOnlyHotspot(any(), any())
    }

    @Test
    @Config(sdk = [36])
    fun `a 5 GHz hotspot with no usable interface counts as refused`() {
        val host = startAwaited()
        first5Ghz!!.onStarted(startedReservation())
        host.noUsableInterface()
        assertEquals(1, refusals)
    }
}
