package com.andrerinas.openheadunit.connection.wifi.modes

import android.app.Application
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherStopSequence
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy.CloseReason
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.SoftApCredentialsProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** Drives the real stop entries: a stop that skips the provider leaks the hotspot reservation. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class WifiLauncherNativeStopTest {

    private val manager = WifiLauncherManager(mock<AapService>())
    private val provider = mock<SoftApCredentialsProvider>()
    private val launcher = WifiLauncherNative(manager, NativeStrategy.HOTSPOT).also {
        set(WifiLauncherNative::class.java, "softApCredentialsProvider", it, provider)
        set(WifiLauncherManager::class.java, "active", manager, it)
    }

    private fun set(type: Class<*>, field: String, target: Any, value: Any) =
        type.getDeclaredField(field).apply { isAccessible = true }.set(target, value)

    @Test
    fun `a before-hotspot-disable stop stops the provider`() = stopsTheProvider(WifiLauncherStopSequence.BEFORE_HOTSPOT_DISABLE)

    @Test
    fun `a last stop stops the provider`() = stopsTheProvider(WifiLauncherStopSequence.LAST)

    @Test
    fun `an any stop stops the provider`() = stopsTheProvider(WifiLauncherStopSequence.ANY)

    private fun stopsTheProvider(seq: WifiLauncherStopSequence) {
        launcher.stop(seq)
        verify(provider).stop(any())
    }

    @Test
    fun `a last stop with no note is a session end`() {
        launcher.stop(WifiLauncherStopSequence.LAST)
        verify(provider).stop(CloseReason.SESSION_END)
    }

    @Test
    fun `a last stop after a user exit note is a user exit`() {
        launcher.noteUserExit()
        launcher.stop(WifiLauncherStopSequence.LAST)
        verify(provider).stop(CloseReason.USER_EXIT)
        verify(provider, never()).stop(CloseReason.SESSION_END)
    }

    @Test
    fun `an any stop with no note is a launcher replaced`() {
        launcher.stop(WifiLauncherStopSequence.ANY)
        verify(provider).stop(CloseReason.LAUNCHER_REPLACED)
    }

    @Test
    fun `the status pill Cancel closes the hotspot as a user exit`() {
        manager.stopForUser()
        verify(provider).stop(CloseReason.USER_EXIT)
    }

    @Test
    fun `a user-requested arm records the ask even when a refusal returns`() {
        for (asked in listOf(true, false)) {
            val service = mock<AapService>()
            val manager = WifiLauncherManager(service)
            runCatching { manager.setActive(WifiLauncherNative(manager, NativeStrategy.HOTSPOT), userRequested = asked) }
            if (asked) verify(service).wakeAsked = true else verify(service, never()).wakeAsked = true
        }
    }

    @Test
    fun `credentials before the handshake starts report no wake after a USB session`() {
        val service = mock<AapService>()
        val app = mock<com.andrerinas.openheadunit.App>()
        val component = mock<com.andrerinas.openheadunit.AppComponent>()
        val settings = mock<com.andrerinas.openheadunit.utils.Settings>()
        val comm = mock<com.andrerinas.openheadunit.connection.CommManager>()
        org.mockito.kotlin.doReturn(app).whenever(service).applicationContext
        set(com.andrerinas.openheadunit.App::class.java, "component\$delegate", app, lazyOf(component))
        org.mockito.kotlin.whenever(component.settings).thenReturn(settings)
        org.mockito.kotlin.whenever(settings.lastConnectionType).thenReturn(com.andrerinas.openheadunit.utils.Settings.CONNECTION_TYPE_USB)
        org.mockito.kotlin.whenever(comm.connectionState).thenReturn(
            kotlinx.coroutines.flow.MutableStateFlow<com.andrerinas.openheadunit.connection.CommManager.ConnectionState>(
                com.andrerinas.openheadunit.connection.CommManager.ConnectionState.Disconnected()))
        val native = org.mockito.Mockito.mock(com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeAaHandshakeManager::class.java)
        org.mockito.Mockito.doCallRealMethod().`when`(native).wakesPhone()
        org.mockito.Mockito.doReturn(true).`when`(native).reportsWake()
        val managerType = com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeAaHandshakeManager::class.java
        set(managerType, "context", native, service)
        set(managerType, "commManager", native, comm)
        val own = WifiLauncherNative(WifiLauncherManager(service), NativeStrategy.HOTSPOT)
        set(WifiLauncherNative::class.java, "handshakeManager", own, native)
        com.andrerinas.openheadunit.connection.ConnectionStageTracker.beginAttempt(com.andrerinas.openheadunit.connection.ConnectionStage.ARMED)
        WifiLauncherNative::class.java.getDeclaredMethod("onNativeCredentials", String::class.java, String::class.java,
            String::class.java, String::class.java, com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStability::class.java)
            .apply { isAccessible = true }
            .invoke(own, "DIRECT-ab", "longenoughpass", "192.168.49.1", "aa:bb:cc:dd:ee:ff",
                com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStability.UNPROVEN)
        org.junit.Assert.assertEquals(com.andrerinas.openheadunit.connection.ConnectionStage.ARMED,
            com.andrerinas.openheadunit.connection.ConnectionStageTracker.stage.value)
        verify(native, never()).triggerPoke()
        com.andrerinas.openheadunit.connection.ConnectionStageTracker.clear()
    }
}
