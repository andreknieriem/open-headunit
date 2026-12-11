package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import com.andrerinas.openheadunit.connection.CommManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class SettingsRestartWakeTest {
    /** The gate reads the last connection; these cases run with none, so it does not hold. */
    private fun noLastConnection(native: NativeAaHandshakeManager) {
        val service = mock(com.andrerinas.openheadunit.aap.AapService::class.java)
        val app = mock(com.andrerinas.openheadunit.App::class.java)
        val component = mock(com.andrerinas.openheadunit.AppComponent::class.java)
        val settings = mock(com.andrerinas.openheadunit.utils.Settings::class.java)
        doReturn(app).`when`(service).applicationContext
        com.andrerinas.openheadunit.App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
        `when`(component.settings).thenReturn(settings)
        `when`(settings.lastConnectionType).thenReturn("")
        NativeAaHandshakeManager::class.java.getDeclaredField("context").apply { isAccessible = true }.set(native, service)
    }

    private fun set(target: Any, field: String, value: Any?) =
        NativeAaHandshakeManager::class.java.getDeclaredField(field).apply { isAccessible = true }.set(target, value)

    /** A real-method manager whose service reports [last] as the last connection and [asked] as the ask. */
    private fun gateAfter(last: String, asked: Boolean): NativeAaHandshakeManager {
        val service = mock(com.andrerinas.openheadunit.aap.AapService::class.java)
        val app = mock(com.andrerinas.openheadunit.App::class.java)
        val component = mock(com.andrerinas.openheadunit.AppComponent::class.java)
        val settings = mock(com.andrerinas.openheadunit.utils.Settings::class.java)
        val comm = mock(CommManager::class.java)
        doReturn(app).`when`(service).applicationContext
        com.andrerinas.openheadunit.App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
        `when`(component.settings).thenReturn(settings)
        `when`(settings.lastConnectionType).thenReturn(last)
        `when`(service.wakeAsked).thenReturn(asked)
        `when`(comm.connectionState).thenReturn(MutableStateFlow<CommManager.ConnectionState>(CommManager.ConnectionState.Disconnected()))
        val native = mock(NativeAaHandshakeManager::class.java, CALLS_REAL_METHODS)
        set(native, "context", service)
        set(native, "commManager", comm)
        return native
    }

    private fun withClock(block: () -> Unit) = mockStatic(android.os.SystemClock::class.java).use { clock ->
        clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenReturn(100L)
        block()
    }

    @Test fun `automatic wakes hold after a wired session until someone asks`() = withClock {
        val results = mutableListOf<String>()
        for (last in listOf("usb", "self", "wifi", "nearby", "")) {
            val native = gateAfter(last, asked = false)
            if (native.wakesPhone()) { results += "'$last':wakes"; continue }
            native.triggerPoke()
            results += "'$last':held,pokeJob=${NativeAaHandshakeManager::class.java.getDeclaredField("pokeJob").apply { isAccessible = true }.get(native) != null}"
        }
        assertEquals(listOf("'usb':held,pokeJob=false", "'self':held,pokeJob=false", "'wifi':wakes", "'nearby':wakes", "'':wakes"), results)
        assertTrue(gateAfter("usb", asked = true).wakesPhone())
    }

    @Test fun `a user ask wakes a fresh manager on the module route after a USB session`() = withClock {
        val woke = mutableListOf<Boolean>()
        for (asked in listOf(false, true)) {
            val native = gateAfter("usb", asked)
            val carrier = mock(ExternalModuleCarrier::class.java)
            `when`(carrier.sendsWake).thenReturn(true)
            set(native, "moduleCarrier", carrier)
            native.triggerPoke()
            woke += mockingDetails(carrier).invocations.any { it.method.name == "requestWake" }
        }
        assertEquals(listOf(false, true), woke)
    }

    @Test fun `save wake gate expires without a connection and keeps ordinary stand down intact`() {
        mockStatic(android.os.SystemClock::class.java).use { clock ->
            var now = 100L
            clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenAnswer { now }
            val comm = mock(CommManager::class.java)
            val state = CommManager.ConnectionState.Disconnected(
                reason = CommManager.DisconnectReason.SETTINGS_RESTART,
                settingsRestartUntilMs = 200L,
            )
            val flow = MutableStateFlow<CommManager.ConnectionState>(state)
            `when`(comm.connectionState).thenReturn(flow)
            val native = mock(NativeAaHandshakeManager::class.java, CALLS_REAL_METHODS)
            // A mock skips the constructor, so the admission state needs its initial value here.
            NativeAaHandshakeManager::class.java.getDeclaredField("alwaysAdmission")
            .apply { isAccessible = true }.set(native, java.util.concurrent.atomic.AtomicReference(NativeDriverSelectionPolicy.AlwaysAdmission()))
            NativeAaHandshakeManager::class.java.getDeclaredField("commManager")
                .apply { isAccessible = true }.set(native, comm)
            noLastConnection(native)
            assertFalse(native.wakesPhone())
            native.noteSessionEnded(true)
            now = 199L
            assertFalse(native.wakesPhone())
            now = 200L
            assertSame(state, flow.value)
            assertTrue(native.wakesPhone())
            native.noteSessionEnded(false)
            assertFalse(native.wakesPhone())
            flow.value = CommManager.ConnectionState.Disconnected()
            assertFalse(native.wakesPhone())
        }
    }
    @Test fun `Save rearm can wake immediately but user stand-down still wins`() {
        mockStatic(android.os.SystemClock::class.java).use {
            val comm = mock(CommManager::class.java)
            val saved = CommManager.ConnectionState.Disconnected(
                reason = CommManager.DisconnectReason.SETTINGS_RESTART,
                settingsRestartUntilMs = 30_000L,
            )
            `when`(comm.connectionState).thenReturn(MutableStateFlow(saved))
            val native = mock(NativeAaHandshakeManager::class.java, CALLS_REAL_METHODS)
            // A mock skips the constructor, so the admission state needs its initial value here.
            NativeAaHandshakeManager::class.java.getDeclaredField("alwaysAdmission")
            .apply { isAccessible = true }.set(native, java.util.concurrent.atomic.AtomicReference(NativeDriverSelectionPolicy.AlwaysAdmission()))
            NativeAaHandshakeManager::class.java.getDeclaredField("commManager")
                .apply { isAccessible = true }.set(native, comm)
            noLastConnection(native)
            saved.releaseSettingsWake()
            native.noteSessionEnded(true)
            assertTrue(native.wakesPhone())
            native.noteSessionEnded(false)
            saved.cancelSettingsRestart()
            assertFalse(native.wakesPhone())
        }
    }
    @Test fun `settings stand-down leaves job ownership intact while automatic workers use the wake gate`() {
        mockStatic(android.os.SystemClock::class.java).use {
            for (manual in listOf(false, true)) {
                val native = mock(NativeAaHandshakeManager::class.java, CALLS_REAL_METHODS)
                NativeAaHandshakeManager::class.java.getDeclaredField("alwaysAdmission")
                .apply { isAccessible = true }.set(native, java.util.concurrent.atomic.AtomicReference(NativeDriverSelectionPolicy.AlwaysAdmission()))
                val job = kotlinx.coroutines.Job()
                fun set(name: String, value: Any?) = NativeAaHandshakeManager::class.java.getDeclaredField(name)
                    .apply { isAccessible = true }.set(native, value)
                set("pokeJob", job)
                set("manualPokeInFlight", manual)
                native.noteSessionEnded(false)
                assertFalse(job.isCancelled)
                val owner = NativeAaHandshakeManager::class.java.getDeclaredField("pokeJob").apply { isAccessible = true }
                assertSame(job, owner.get(native))
                job.cancel()
            }
        }
    }

    @Test fun `deadline refresh preserves an in-flight handshake and rereads credentials`() {
        val launcher = mock(com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative::class.java, CALLS_REAL_METHODS)
        val manager = mock(com.andrerinas.openheadunit.connection.wifi.WifiLauncherManager::class.java)
        val shared = mock(com.andrerinas.openheadunit.connection.wifi.WifiLauncherSharedServices::class.java)
        doReturn(manager).`when`(launcher).manager
        `when`(manager.sharedServices).thenReturn(shared)
        doNothing().`when`(launcher).triggerWifiDirectRefresh(anyBoolean())
        val native = mock(NativeAaHandshakeManager::class.java, CALLS_REAL_METHODS)
        val handshake = kotlinx.coroutines.Job()
        NativeAaHandshakeManager::class.java.getDeclaredField("activeHandshakeJob")
            .apply { isAccessible = true }.set(native, handshake)
        com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative::class.java
            .getDeclaredField("handshakeManager").apply { isAccessible = true }.set(launcher, native)
        launcher.refreshAfterWake()
        assertTrue(handshake.isActive)
        verify(native, never()).rearmForNextSession()
        verify(launcher).triggerWifiDirectRefresh(true)
        handshake.cancel()
    }

}
