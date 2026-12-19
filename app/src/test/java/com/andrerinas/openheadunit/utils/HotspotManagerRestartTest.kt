package com.andrerinas.openheadunit.utils

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.ApBand
import com.andrerinas.openheadunit.utils.HotspotDispatchPolicy.StartAbility
import com.andrerinas.openheadunit.utils.HotspotRestartPolicy.Result
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The start and restart decisions of [HotspotManager] against a scripted access point. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [25])
class HotspotManagerRestartTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val originalPlatform = HotspotManager.platform
    private val originalLogger = AppLog.LOGGER
    private var ability = StartAbility.NOT_KNOWN

    /** A radio that comes up on request, answers [addressed], and records what was asked of it. */
    private inner class Ap(
        var up: Boolean = false,
        var addressed: Boolean? = true,
        /** The access point comes up only after the start call has returned, so only a late look sees it. */
        val comesUpLate: Boolean = false,
        /** The access point drops as soon as its address is first asked after the start. */
        val fallsWhenAddressAsked: Boolean = false,
    ) {
        var starts = 0
        var stops = 0
        private var started = false

        init {
            HotspotManager.platform = HotspotManager.Platform(
                startOnBand = { _, enabled, _ ->
                    if (enabled) {
                        starts++
                        started = true
                        up = true
                        HotspotManager.BandOutcome(attempted = true, up = !comesUpLate, configured = true)
                    } else {
                        stops++
                        up = false
                        HotspotManager.BandOutcome(attempted = true, up = false, configured = true)
                    }
                },
                isApUp = { up },
                apAddressed = {
                    // Robolectric's clock only moves when told; the address wait reads it for its deadline.
                    SystemClock.sleep(400)
                    if (fallsWhenAddressAsked && started && up) up = false
                    if (up) addressed else if (started) false else null
                },
                startAbility = { ability },
            )
        }
    }

    private fun probe(answer: StartAbility) { ability = answer }

    /** This unit with a scripted [wifi]. */
    private fun unitWith(wifi: WifiManager): Context = object : ContextWrapper(context) {
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? =
            if (name == Context.WIFI_SERVICE) wifi else super.getSystemService(name)
    }

    @Before fun fresh() = HotspotManager.resetForTest()

    @After fun restore() {
        HotspotManager.platform = originalPlatform
        AppLog.LOGGER = originalLogger
        HotspotManager.resetForTest()
    }

    @Test fun `a refused check leaves a running hotspot untouched on restart`() {
        probe(StartAbility.CANNOT)
        val ap = Ap(up = true)
        val generation = HotspotManager.stopGeneration

        assertEquals(Result.SKIPPED, HotspotManager.restart(context))

        // Every disable request bumps this counter, so no bump means nothing was taken down.
        assertEquals(generation, HotspotManager.stopGeneration)
        assertEquals(0, ap.stops)
        assertTrue(ap.up)
    }

    @Test fun `a unit not known to refuse takes an access point without an address as up, as before`() {
        probe(StartAbility.NOT_KNOWN)
        val ap = Ap(addressed = false)
        val generation = HotspotManager.stopGeneration

        assertTrue(HotspotManager.setHotspotEnabled(context, true))

        assertEquals(generation, HotspotManager.stopGeneration)
        assertEquals(1, ap.starts)
        assertFalse(HotspotManager.startBlocked)
    }

    @Test fun `a unit not known to refuse takes the late access point as up, without an address check`() {
        probe(StartAbility.NOT_KNOWN)
        val ap = Ap(addressed = false, comesUpLate = true)

        assertTrue(HotspotManager.setHotspotEnabled(context, true))
        assertEquals(0, ap.stops)
    }

    @Test fun `a unit not known to refuse answers a start already running with the access point state alone`() {
        probe(StartAbility.NOT_KNOWN)
        Ap(up = true, addressed = false)
        HotspotManager.startInFlight = true

        assertTrue(HotspotManager.setHotspotEnabled(context, true))
    }

    @Test fun `a refusing unit with an access point that has no address switches it off and is not asked again`() {
        probe(StartAbility.CANNOT)
        val ap = Ap(addressed = false)

        assertFalse(HotspotManager.setHotspotEnabled(context, true))

        assertTrue(HotspotManager.startBlocked)
        assertEquals(1, ap.starts)
        assertEquals(1, ap.stops)
        assertFalse(ap.up)

        assertFalse(HotspotManager.setHotspotEnabled(context, true))
        assertEquals("a blocked process asks no more", 1, ap.starts)
    }

    @Test fun `a refusing unit judges the late access point by its address too`() {
        probe(StartAbility.CANNOT)
        val ap = Ap(addressed = false, comesUpLate = true)

        assertFalse(HotspotManager.setHotspotEnabled(context, true))

        assertTrue(HotspotManager.startBlocked)
        assertEquals(1, ap.stops)
    }

    @Test fun `a refusing unit whose access point fell while its address was awaited fails without a block`() {
        probe(StartAbility.CANNOT)
        val ap = Ap(addressed = false, fallsWhenAddressAsked = true)
        val generation = HotspotManager.stopGeneration

        assertFalse(HotspotManager.setHotspotEnabled(context, true))

        assertFalse(HotspotManager.startBlocked)
        assertEquals(0, ap.stops)
        assertEquals(generation, HotspotManager.stopGeneration)
    }

    @Test fun `a refusing unit answers a start already running only when the access point has an address`() {
        probe(StartAbility.CANNOT)
        val ap = Ap(up = true, addressed = false)
        HotspotManager.startInFlight = true
        // beforeStart refuses nothing here: no block yet and no good access point, so the in-flight rule decides.
        assertFalse(HotspotManager.setHotspotEnabled(context, true))

        ap.addressed = true
        assertTrue("an addressed access point is already up, nothing is started", HotspotManager.setHotspotEnabled(context, true))
        assertEquals(0, ap.starts)
    }

    @Test fun `a refusing unit with a good access point up is left as it is`() {
        probe(StartAbility.CANNOT)
        val ap = Ap(up = true, addressed = true)

        assertTrue(HotspotManager.setHotspotEnabled(context, true))
        assertEquals(0, ap.starts)
        assertEquals(0, ap.stops)
    }

    @Test fun `a refusing unit leaves an access point that came up during its own start alone on restart`() {
        probe(StartAbility.CANNOT)
        val ap = Ap(addressed = true)
        assertTrue(HotspotManager.setHotspotEnabled(context, true))
        val generation = HotspotManager.stopGeneration

        assertEquals(Result.SKIPPED, HotspotManager.restart(context))

        assertEquals("nothing asked the access point down", generation, HotspotManager.stopGeneration)
        assertEquals(0, ap.stops)
        assertEquals(1, ap.starts)
        assertTrue(ap.up)
    }

    @Test fun `a unit not known to refuse restarts, and asks once more after the access point fell`() {
        probe(StartAbility.NOT_KNOWN)
        val ap = Ap(up = true, fallsWhenAddressAsked = true)

        assertEquals(Result.RESTARTED, HotspotManager.restart(context))

        assertEquals(1, ap.stops)
        assertEquals("the start after the stop, then one more ask", 2, ap.starts)
        assertTrue(ap.up)
    }

    @Test fun `a stop during the WiFi wait leaves the start unposted`() {
        probe(StartAbility.NOT_KNOWN)
        val ap = Ap()
        val wifi = mock(WifiManager::class.java)
        val unit = unitWith(wifi)
        `when`(wifi.isWifiEnabled).thenReturn(true)
        // The wait reads the state, so the stop lands inside it.
        `when`(wifi.wifiState).thenAnswer {
            HotspotManager.setHotspotEnabled(unit, false)
            WifiManager.WIFI_STATE_DISABLED
        }

        assertFalse(HotspotManager.setHotspotEnabled(unit, true))

        assertEquals(1, ap.stops)
        assertEquals(0, ap.starts)
        assertFalse(ap.up)
    }

    @Test fun `a blocked start brings WiFi back only when it switched it off`() {
        probe(StartAbility.CANNOT)
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        for (wasOn in listOf(true, false)) {
            HotspotManager.resetForTest()
            wifi.isWifiEnabled = wasOn
            val ap = Ap(addressed = false)

            assertFalse(HotspotManager.setHotspotEnabled(context, true))

            assertTrue(HotspotManager.startBlocked)
            assertFalse(ap.up)
            assertEquals("WiFi was on before: $wasOn", wasOn, wifi.isWifiEnabled)
        }
    }

    @Test fun `a blocked start says WiFi stays off only when the platform refused to switch it on`() {
        probe(StartAbility.CANNOT)
        for (accepted in listOf(true, false)) {
            HotspotManager.resetForTest()
            Ap(addressed = false)
            var on = true
            val wifi = mock(WifiManager::class.java)
            `when`(wifi.isWifiEnabled).thenAnswer { on }
            `when`(wifi.wifiState).thenReturn(WifiManager.WIFI_STATE_DISABLED)
            `when`(wifi.setWifiEnabled(false)).thenAnswer { on = false; true }
            `when`(wifi.setWifiEnabled(true)).thenReturn(accepted)
            val lines = mutableListOf<String>()
            AppLog.LOGGER = object : AppLog.Logger {
                override fun println(priority: Int, tag: String, msg: String) { lines.add(msg) }
            }

            assertFalse(HotspotManager.setHotspotEnabled(unitWith(wifi), true))

            verify(wifi).setWifiEnabled(true)
            assertEquals("the request was taken: $accepted", !accepted, lines.any { "Nothing here can switch WiFi back on" in it })
        }
    }
}
