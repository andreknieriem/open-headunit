package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.AlwaysAdmission
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.mock
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.whenever
import java.util.concurrent.atomic.AtomicReference

/** The pick gates in the manager: AUTO's 5299 timed gate and wake, and "Always" on a module's route. */
class NativeAaAutoTcpGateTest {
    private lateinit var clock: org.mockito.MockedStatic<android.os.SystemClock>
    private lateinit var logger: AppLog.Logger
    private lateinit var manager: NativeAaHandshakeManager
    private var now = 0L

    private val phoneA = "AA:AA:AA:AA:AA:01"
    private val phoneB = "BB:BB:BB:BB:BB:02"
    private val phoneC = "CC:CC:CC:CC:CC:03"
    private val ipA = "192.168.49.10"
    private val ipB = "192.168.49.11"

    @Before fun setup() {
        clock = org.mockito.Mockito.mockStatic(android.os.SystemClock::class.java)
        clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenAnswer { now }
        logger = AppLog.LOGGER
        AppLog.LOGGER = object : AppLog.Logger {
            override fun println(priority: Int, tag: String, msg: String) = Unit
        }
        manager = mock(NativeAaHandshakeManager::class.java, CALLS_REAL_METHODS)
        // A mock skips the constructor, so the gate's own state needs its initial value here.
        set("settings", mock(Settings::class.java).also {
            whenever(it.nativeDriverSelectionMode).thenReturn(NativeDriverSelectionPolicy.Mode.AUTO)
        })
        set("alwaysAdmission", AtomicReference(AlwaysAdmission()))
        set("heldLinks", java.util.concurrent.ConcurrentHashMap<String, android.bluetooth.BluetoothSocket>())
        set("refusingPick", java.util.concurrent.atomic.AtomicStampedReference<HandsFreeRefusalPolicy.RefusingPick?>(null, 0))
    }

    @After fun restore() { AppLog.LOGGER = logger; clock.close() }

    private fun set(field: String, value: Any?) {
        NativeAaHandshakeManager::class.java.getDeclaredField(field).apply { isAccessible = true }.set(manager, value)
    }

    private fun getSettings(): Settings =
        NativeAaHandshakeManager::class.java.getDeclaredField("settings").apply { isAccessible = true }.get(manager) as Settings

    @Suppress("UNCHECKED_CAST")
    private fun state(): AlwaysAdmission =
        NativeAaHandshakeManager::class.java.getDeclaredField("alwaysAdmission").apply { isAccessible = true }
            .get(manager).let { (it as AtomicReference<AlwaysAdmission>).get() }

    private fun admits(btAddress: String?, ip: String, firstAsk: Boolean = true): Boolean =
        NativeAaHandshakeManager::class.java.getDeclaredMethod(
            "admitsAutoTcpPhone", String::class.java, String::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }.invoke(manager, btAddress, ip, firstAsk) as Boolean

    private fun handPickB() {
        set("pendingSelectionTargetMac", phoneB)
        set("chosenExplicit", true)
        set("selectionTargetSetAt", now)
    }

    @Test fun `a phone with no address waits out a hand pick of another phone`() {
        now = 1_000L
        handPickB()
        assertFalse(admits(null, ipA))
        assertFalse(admits(null, ipA, firstAsk = false))
        // The pick's lock lapses, so the unattended phone still gets in.
        now += NativeDriverSelectionPolicy.CHOSEN_EXCLUSIVE_MAX_MS
        assertTrue(admits(null, ipA, firstAsk = false))
    }

    @Test fun `a phone with no address gets in when nobody is picked`() {
        now = 1_000L
        assertTrue(admits(null, ipA))
        assertNull(state().admittedMac)
        assertEquals(ipA, state().handoffIp)
    }

    @Test fun `the Phones list does not hold a phone with no address`() {
        now = 1_000L
        // A listed phone dialled just now: it would hold any unlisted phone, but no MAC places this one.
        whenever(getSettings().nativePhonesList).thenReturn(listOf(phoneA))
        NativeAaHandshakeManager::class.java.getDeclaredField("listDialSeenAt").apply { isAccessible = true }
            .set(manager, java.util.concurrent.ConcurrentHashMap(mapOf(phoneA to now)))
        assertTrue(admits(null, ipB))
        // The pick's lock still holds it.
        handPickB()
        assertFalse(admits(null, ipB, firstAsk = false))
    }

    @Test fun `the unnamed left phone is refused when it names itself on the re-dial`() {
        now = 10_000L
        set("alwaysAdmission", AtomicReference(AlwaysAdmission(otherPhones = mapOf(NativeDriverSelectionPolicy.UNNAMED_PHONE to ipB))))
        set("switchedAwayFromMac", phoneC)
        set("driverSwitchStartedAt", 1L)
        assertFalse(admits(phoneB, ipB))
        // Another IP with the same address is not that listing.
        assertTrue(admits(phoneB, ipA))
        now = 1L + NativeDriverSelectionPolicy.SWITCH_AWAY_REFUSAL_MS
        assertTrue(admits(phoneB, ipB))
    }

    @Test fun `a pick landing during the verdict is not undone by the admit write`() {
        now = 1_000L
        var picked = false
        doAnswer {
            if (!picked) {
                picked = true
                NativeAaHandshakeManager::class.java.getDeclaredMethod(
                    "commitDriverSelection", String::class.java, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType
                ).apply { isAccessible = true }.invoke(manager, phoneB, false, false)
            }
            false
        }.whenever(manager).isHandshakeInFlight()
        assertFalse(admits(phoneA, ipA))
        assertTrue(picked)
        assertNull(state().handoffIp)
        // The next tick asks again under the new pick; a countdown pick locks nothing, so A gets in.
        assertTrue(admits(phoneA, ipA, firstAsk = false))
        assertEquals(ipA, state().handoffIp)
        assertEquals(phoneA, state().admittedMac)
    }

    @Test fun `a pick during a handshake leaves the running wake to hold the link`() {
        val lines = mutableListOf<String>()
        AppLog.LOGGER = object : AppLog.Logger {
            override fun println(priority: Int, tag: String, msg: String) { lines.add(msg) }
        }
        val app = mock(App::class.java)
        val component = mock(AppComponent::class.java)
        val context = mock(AapService::class.java)
        val ownSettings = getSettings()
        whenever(context.applicationContext).thenReturn(app)
        App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
        whenever(component.settings).thenReturn(ownSettings)
        whenever(ownSettings.bluetoothManagerServiceName).thenReturn("")
        set("context", context)
        set("joinsWithoutSession", java.util.concurrent.ConcurrentHashMap<String, Int>())
        // A cancelled scope, so a replacement wake is taken but never runs.
        set("scope", CoroutineScope(Job().apply { cancel() }))
        val adapter = mock(BluetoothAdapter::class.java)
        whenever(adapter.getRemoteDevice(phoneB)).thenReturn(mock(BluetoothDevice::class.java))
        org.mockito.Mockito.mockStatic(BluetoothAdapter::class.java).use { radio ->
            radio.`when`<BluetoothAdapter> { BluetoothAdapter.getDefaultAdapter() }.thenReturn(adapter)
            val wake = Job()
            set("pokeJob", wake)
            now = 1_000L
            set("handshakeStartedAt", now)

            manager.selectDriver(phoneB, explicit = false, fromPlan = true)

            assertTrue(wake.isActive)
            assertTrue(lines.any { it.endsWith("NativeAA: a handshake is running, so the wake that holds its phone's link is left alone.") })

            // A handshake that never ended stops counting, so the button works again.
            now += NativeHandoffPolicy.HANDSHAKE_TIMEOUT_MS
            manager.manualPoke(phoneB)
            assertTrue(wake.isCancelled)
        }
    }

    private fun alwaysMode(module: Boolean) {
        whenever(getSettings().nativeDriverSelectionMode).thenReturn(NativeDriverSelectionPolicy.Mode.ALWAYS)
        if (module) set("moduleCarrier", mock(ExternalModuleCarrier::class.java))
    }

    private fun admitsOn5288(): Boolean = manager.admitsAapClient(java.net.InetAddress.getByName(ipA))

    /** The 5299 hooks exactly as the manager hands them to the server. */
    private fun tcpHooks(): WppTcpServer.Callbacks {
        var hooks: WppTcpServer.Callbacks? = null
        set("context", mock(AapService::class.java))
        set("scope", CoroutineScope(Job()))
        org.mockito.Mockito.mockConstruction(WppTcpServer::class.java) { _, construction ->
            hooks = construction.arguments()[2] as WppTcpServer.Callbacks
        }.use {
            NativeAaHandshakeManager::class.java.getDeclaredMethod("startWppTcpServer")
                .apply { isAccessible = true }.invoke(manager)
        }
        return hooks!!
    }

    @Test fun `Always on a module route lets a phone in on 5288 with no pick`() {
        now = 1_000L
        alwaysMode(module = true)
        assertTrue(admitsOn5288())
    }

    @Test fun `Always on a module route lets a phone in on 5299 with no pick`() {
        now = 1_000L
        alwaysMode(module = true)
        val hooks = tcpHooks()
        assertFalse(hooks.gatesOnPick())
        assertTrue(hooks.admitsPhone(phoneA, ipA, true))
        assertTrue(hooks.admitsPhone(null, ipB, true))
    }

    @Test fun `Always on a module route lets the HCT carrier serve a phone with no pick`() {
        now = 1_000L
        alwaysMode(module = true)
        assertTrue(manager.shouldAcceptHandshake(phoneA))
    }

    @Test fun `Always on this unit's own radio still keeps an unpicked phone out`() {
        now = 1_000L
        alwaysMode(module = false)
        assertFalse(admitsOn5288())
        val hooks = tcpHooks()
        assertTrue(hooks.gatesOnPick())
        assertFalse(hooks.admitsPhone(phoneA, ipA, true))
    }
}
