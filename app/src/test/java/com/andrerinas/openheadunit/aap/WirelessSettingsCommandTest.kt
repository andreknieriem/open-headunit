package com.andrerinas.openheadunit.aap

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.wifi.NetworkDiscovery
import com.andrerinas.openheadunit.connection.SettingsRestartRecovery
import com.andrerinas.openheadunit.connection.wifi.WifiLauncher
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherSharedServices
import com.andrerinas.openheadunit.connection.wifi.server.WirelessServer
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.ToastUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class WirelessSettingsCommandTest {
    private fun serviceWithoutHctOwner(): AapService {
        val service = mock(AapService::class.java, CALLS_REAL_METHODS)
        // Mockito bypasses the Service constructor. Preserve the real lazy-owner state so
        // settings cleanup exercises releaseParkedHct without creating an OEM connection.
        AapService::class.java.getDeclaredField("hctWppOwnerDelegate").apply { isAccessible = true }
            .set(service, lazy<com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctWppOwner> {
                error("Settings cleanup must not initialize an unused HCT owner")
            })
        return service
    }

    @Test fun `queued wireless refresh preserves the same Save but explicit stop revokes it`() {
        mockStatic(SystemClock::class.java).use {
        mockStatic(AppCompatDelegate::class.java).use {
            for (fromSave in listOf(true, false)) {
                val service = serviceWithoutHctOwner()
                val app = mock(App::class.java)
                val component = mock(AppComponent::class.java)
                doReturn(app).`when`(service).applicationContext
                App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                    .set(app, lazyOf(component))
                val comm = mock(CommManager::class.java, CALLS_REAL_METHODS)
                `when`(component.commManager).thenReturn(comm)
                val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART)
                val state = MutableStateFlow<CommManager.ConnectionState>(saved)
                for ((name, value) in listOf("_connectionState" to state, "transportLifecycleLock" to Any())) {
                    CommManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(comm, value)
                }
                val retry = Job()
                saved.trackSettingsLaunch(retry)
                val wireless = mock(WifiLauncherManager::class.java)
                AapService::class.java.getDeclaredField("wifiLauncherManager").apply { isAccessible = true }
                    .set(service, wireless)
                service.stopWirelessForCommand(fromSettings = fromSave)
                assertSame(saved, state.value)
                assertEquals(fromSave, saved.acceptsSettingsRestart(state.value))
                assertEquals(!fromSave, retry.isCancelled)
                verify(wireless).stop()
                retry.cancel()
            }
        }
        }
    }
    @Test fun `wireless cleanup finishes before Save can publish a replacement Self listener`() {
        mockStatic(SystemClock::class.java).use {
        mockStatic(AppCompatDelegate::class.java).use {
            val service = serviceWithoutHctOwner()
            val app = mock(App::class.java)
            val component = mock(AppComponent::class.java)
            doReturn(app).`when`(service).applicationContext
            App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                .set(app, lazyOf(component))
            val comm = mock(CommManager::class.java, CALLS_REAL_METHODS)
            `when`(component.commManager).thenReturn(comm)
            val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART)
            val state = MutableStateFlow<CommManager.ConnectionState>(saved)
            for ((name, value) in listOf("_connectionState" to state, "transportLifecycleLock" to Any())) {
                CommManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(comm, value)
            }
            val manager = mock(WifiLauncherManager::class.java, CALLS_REAL_METHODS)
            val shared = com.andrerinas.openheadunit.connection.wifi.WifiLauncherSharedServices(service)
            WifiLauncherManager::class.java.getDeclaredField("sharedServices").apply { isAccessible = true }.set(manager, shared)
            AapService::class.java.getDeclaredField("wifiLauncherManager").apply { isAccessible = true }.set(service, manager)
            val instance = AapService::class.java.getDeclaredField("instance").apply { isAccessible = true }
            val previous = instance.get(null)
            val serverField = shared.javaClass.getDeclaredField("wirelessServer").apply { isAccessible = true }
            val oldServer = mock(com.andrerinas.openheadunit.connection.wifi.server.WirelessServer::class.java)
            val replacement = mock(com.andrerinas.openheadunit.connection.wifi.server.WirelessServer::class.java)
            serverField.set(shared, oldServer)
            val context = mock(android.content.Context::class.java)
            try {
                instance.set(null, service)
                AapService.applyWirelessSettings(context, startWireless = false)
                verify(oldServer).stopServer()
                assertNull(shared.wirelessServer)
                verify(context, never()).startService(org.mockito.kotlin.any())
                // This is the listener publication performed by the later Self retry. There is
                // no queued service command left to tear it down after this boundary.
                serverField.set(shared, replacement)
                assertTrue(saved.acceptsSettingsRestart(state.value))
                verifyNoInteractions(replacement)
                service.stopWirelessForCommand(fromSettings = false)
                verify(replacement).stopServer()
                assertNull(shared.wirelessServer)
                assertFalse(saved.acceptsSettingsRestart(state.value))
            } finally {
                instance.set(null, previous)
                com.andrerinas.openheadunit.connection.ConnectionStageTracker.clear()
            }
        }
        }
    }

    @Test fun `a discovery call the server wait refused comes back after the wait`() {
        val scheduler = TestCoroutineScheduler()
        mockStatic(SystemClock::class.java).use { clock ->
            fun at(ms: Long) = clock.`when`<Long> { SystemClock.elapsedRealtime() }.thenReturn(ms)
            for (end in listOf("replayed", "stopped", "Native")) {
                at(0L)
                val service = serviceWithoutHctOwner()
                val app = mock(App::class.java)
                val component = mock(AppComponent::class.java)
                doReturn(app).`when`(service).applicationContext
                App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                    .set(app, lazyOf(component))
                AapService::class.java.getDeclaredField("serviceScope").apply { isAccessible = true }
                    .set(service, CoroutineScope(StandardTestDispatcher(scheduler)))
                val comm = mock(CommManager::class.java, CALLS_REAL_METHODS)
                `when`(component.commManager).thenReturn(comm)
                val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART,
                    restartEndpoint = "10.0.2.2" to 5277, settingsRestartUntilMs = SettingsRestartRecovery.WINDOW_MS)
                CommManager::class.java.getDeclaredField("connectionState").apply { isAccessible = true }
                    .set(comm, MutableStateFlow<CommManager.ConnectionState>(saved))
                val shared = WifiLauncherSharedServices(service)
                fun field(name: String, value: Any?) =
                    shared.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(shared, value)
                val discovery = mock(NetworkDiscovery::class.java)
                field("localDiscovery", discovery)
                field("wirelessServer", mock(WirelessServer::class.java))
                val launcher = mock(WifiLauncher::class.java)
                `when`(launcher.hasLocalDiscovery()).thenReturn(true)
                val wireless = mock(WifiLauncherManager::class.java)
                `when`(wireless.active).thenReturn(launcher)
                AapService::class.java.getDeclaredField("wifiLauncherManager").apply { isAccessible = true }
                    .set(service, wireless)

                shared.startLocalDiscovery(oneShot = true)
                if (end == "stopped") field("wirelessServer", null)
                // Native keeps the Auto server listening and has no discovery.
                if (end == "Native") `when`(launcher.hasLocalDiscovery()).thenReturn(false)
                at(3_499L)
                scheduler.advanceTimeBy(3_499L)
                scheduler.runCurrent()
                verifyNoInteractions(discovery)
                at(3_500L)
                scheduler.advanceTimeBy(1L)
                scheduler.runCurrent()
                if (end == "replayed") verify(discovery).startScan(true) else verifyNoInteractions(discovery)
            }
        }
    }

    @Test fun `the rescan loop ends when the mode no longer runs discovery`() {
        val scheduler = TestCoroutineScheduler()
        mockStatic(SystemClock::class.java).use {
            for (discovers in listOf(true, false)) {
                val service = serviceWithoutHctOwner()
                val app = mock(App::class.java)
                val component = mock(AppComponent::class.java)
                doReturn(app).`when`(service).applicationContext
                App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                    .set(app, lazyOf(component))
                AapService::class.java.getDeclaredField("serviceScope").apply { isAccessible = true }
                    .set(service, CoroutineScope(StandardTestDispatcher(scheduler)))
                val comm = mock(CommManager::class.java)
                `when`(component.commManager).thenReturn(comm)
                val launcher = mock(WifiLauncher::class.java)
                `when`(launcher.hasLocalDiscovery()).thenReturn(discovers)
                val wireless = mock(WifiLauncherManager::class.java)
                `when`(wireless.active).thenReturn(launcher)
                AapService::class.java.getDeclaredField("wifiLauncherManager").apply { isAccessible = true }
                    .set(service, wireless)
                val shared = WifiLauncherSharedServices(service)
                shared.javaClass.getDeclaredField("wirelessServer").apply { isAccessible = true }
                    .set(shared, mock(WirelessServer::class.java))
                var listener: NetworkDiscovery.Listener? = null
                mockConstruction(NetworkDiscovery::class.java) { _, context ->
                    listener = context.arguments()[1] as NetworkDiscovery.Listener
                }.use { built ->
                    shared.startLocalDiscovery()
                    listener!!.onScanFinished(false)
                    scheduler.advanceUntilIdle()
                    verify(built.constructed().single(), times(if (discovers) 2 else 1)).startScan(false)
                }
            }
        }
    }

    @Test fun `a phone the user picks or names cancels the pending server redial`() {
        mockStatic(SystemClock::class.java).use {
            for ((mode, explicit) in listOf(WifiLauncherMode.NATIVE to true,
                WifiLauncherMode.NATIVE to false, WifiLauncherMode.AUTO to true)) {
                val service = mock(AapService::class.java)
                val app = mock(App::class.java)
                val component = mock(AppComponent::class.java)
                val settings = mock(Settings::class.java)
                doReturn(app).`when`(service).applicationContext
                doReturn("Test").`when`(service).getString(anyInt())
                App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                    .set(app, lazyOf(component))
                `when`(component.settings).thenReturn(settings)
                `when`(settings.wifiConnectionMode).thenReturn(mode)
                AapService::class.java.getDeclaredField("settings\$delegate").apply { isAccessible = true }
                    .set(service, lazyOf(settings))
                val comm = mock(CommManager::class.java)
                `when`(component.commManager).thenReturn(comm)
                val wireless = mock(WifiLauncherManager::class.java)
                `when`(wireless.activeMode).thenReturn(mode)
                AapService::class.java.getDeclaredField("wifiLauncherManager").apply { isAccessible = true }
                    .set(service, wireless)
                AapService::class.java.getDeclaredField("carPlayWirelessLazy").apply { isAccessible = true }
                    .set(service, lazy<Any?> { null }.also { lazy -> lazy.value })
                val command = mock(Intent::class.java)
                `when`(command.action).thenReturn(AapService.ACTION_NATIVE_AA_POKE)
                `when`(command.getStringExtra(AapService.EXTRA_MAC)).thenReturn("AA:BB:CC:DD:EE:FF")
                `when`(command.getBooleanExtra(AapService.EXTRA_EXPLICIT_PICK, false)).thenReturn(explicit)
                doCallRealMethod().`when`(service).onStartCommand(command, 0, 1)

                mockConstruction(NotificationCompat.Builder::class.java,
                    withSettings().defaultAnswer(RETURNS_SELF)) { builder, _ ->
                    `when`(builder.build()).thenReturn(mock(Notification::class.java))
                }.use {
                mockStatic(PendingIntent::class.java).use {
                mockConstruction(Intent::class.java, withSettings().defaultAnswer(RETURNS_SELF)).use {
                mockStatic(ToastUtils::class.java).use {
                    service.onStartCommand(command, 0, 1)
                } } } }

                val picked = mode == WifiLauncherMode.NATIVE && explicit
                verify(comm, times(if (picked) 1 else 0)).cancelPendingSettingsRestart()
            }
        }
    }
}
