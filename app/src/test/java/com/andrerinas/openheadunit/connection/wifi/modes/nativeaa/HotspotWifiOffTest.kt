package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import org.robolectric.shadows.ShadowWifiInfo
import org.robolectric.shadows.ShadowNetworkInfo
import com.andrerinas.openheadunit.app.WifiAutoStartReceiver
import android.net.wifi.WifiManager
import android.net.NetworkInfo
import android.net.ConnectivityManager
import android.content.ContextWrapper
import android.content.Intent
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.self.SelfLauncherManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.WirelessSleepHold
import com.andrerinas.openheadunit.main.SettingsActivity
import com.andrerinas.openheadunit.utils.OemAppManager
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.WifiStackRecovery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** Drives the object itself, with a fake Wi-Fi and route on a virtual clock. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class HotspotWifiOffTest {

    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val settings by lazy { Settings(context) }
    private val dispatcher = StandardTestDispatcher()
    private val clock = TestScope(dispatcher).testScheduler

    /** The platform switches [SWITCH_MS] after a command, so Wi-Fi still reads as before at first. */
    private inner class FakeRadio : HotspotWifiOff.Io() {
        var wifi = true
        var comesBack = true
        var hangs = false
        var probe: CompletableDeferred<Unit>? = null
        var proven = true
        var setup: CompletableDeferred<Unit>? = null
        var usb = false
        val commands = mutableListOf<Boolean>()
        override fun settings(context: Context) = this@HotspotWifiOffTest.settings
        override fun wifiOn(app: Context) = wifi
        override fun apUp(app: Context) = true
        override fun now() = clock.currentTime
        override suspend fun proveRoute(app: Context): OemAppManager.ExecutionBackend {
            setup?.await()
            return OemAppManager.ExecutionBackend.ADB
        }
        override fun usbSession(app: Context) = usb
        override suspend fun route(app: Context, reason: String): OemAppManager.ExecutionBackend {
            probe?.await()
            return if (proven) OemAppManager.ExecutionBackend.ADB else OemAppManager.ExecutionBackend.NONE
        }
        override suspend fun setWifi(app: Context, on: Boolean, reason: String, unless: () -> Boolean) {
            if (unless()) return
            commands += on
            if (hangs) awaitCancellation()
            if (on && !comesBack) return
            CoroutineScope(dispatcher).launch { delay(SWITCH_MS); wifi = on }
        }
    }

    private val radio = FakeRadio()

    @Before fun setUp() {
        context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        settings.hotspotWifiOff = true
        settings.wifiConnectionMode = WifiLauncherMode.NATIVE
        settings.nativeApStrategy = NativeStrategy.HOTSPOT
        newProcess()
    }

    @After fun tearDown() {
        AapService::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        HotspotWifiOff.resetForTest()
        WifiStackRecovery.resetForTest()
        AapService.killProcessOnDestroy = false
        AapService.destroyIsUserStop = false
        SettingsActivity.isVisible = false
    }

    private fun newProcess() = HotspotWifiOff.resetForTest(radio, dispatcher, dispatcher)

    /** Wi-Fi off by the app, as after a confirmed switch. */
    private fun switchedOff() {
        settings.hotspotWifiOffByApp = true
        radio.wifi = false
    }

    @Test fun `an exit during the probe lets no off command out`() {
        radio.probe = CompletableDeferred()
        HotspotWifiOff.onHotspotPublished(context)
        clock.runCurrent()
        HotspotWifiOff.settle(context, "service stop", userExit = true)
        radio.probe!!.complete(Unit)
        clock.advanceUntilIdle()
        assertEquals(emptyList<Boolean>(), radio.commands)
        assertFalse(settings.hotspotWifiOffByApp)
    }

    @Test fun `an exit straight after the off command still brings Wi-Fi back`() {
        HotspotWifiOff.onHotspotPublished(context)
        clock.runCurrent()
        assertEquals(listOf(false), radio.commands)
        assertTrue("the platform has not switched yet", radio.wifi)
        HotspotWifiOff.settle(context, "service stop", userExit = true)
        clock.advanceUntilIdle()
        assertEquals(listOf(false, true), radio.commands)
        assertTrue(radio.wifi)
        assertFalse(settings.hotspotWifiOffByApp)
    }

    @Test fun `a process that dies before the restore restores at the next start`() {
        switchedOff()
        HotspotWifiOff.settle(context, "user exit", userExit = true)
        newProcess()
        clock.advanceUntilIdle()
        assertEquals("the process died before the command", emptyList<Boolean>(), radio.commands)
        HotspotWifiOff.onServiceCreated(context)
        HotspotWifiOff.onBringUp(context)
        clock.advanceUntilIdle()
        assertEquals(listOf(true), radio.commands)
        assertTrue(radio.wifi)
        assertFalse(settings.hotspotWifiOffByApp)
    }

    @Test fun `a process that dies with no exit holds Wi-Fi off`() {
        switchedOff()
        HotspotWifiOff.onServiceCreated(context)
        clock.advanceUntilIdle()
        assertEquals(emptyList<Boolean>(), radio.commands)
        assertTrue(settings.hotspotWifiOffByApp)
    }

    @Test fun `an exit with no mark resets the state and holds until the next bring-up`() {
        // The user turned Wi-Fi on by hand, so the feature stood down.
        HotspotWifiOff.onHotspotPublished(context)
        clock.advanceUntilIdle()
        radio.wifi = true
        HotspotWifiOff.onWifiEnabled(context)
        clock.advanceUntilIdle()
        radio.commands.clear()
        HotspotWifiOff.settle(context, "service stop", userExit = true)
        HotspotWifiOff.onHotspotPublished(context)
        clock.advanceUntilIdle()
        assertEquals("a publish after the exit", emptyList<Boolean>(), radio.commands)
        HotspotWifiOff.onBringUp(context)
        HotspotWifiOff.onHotspotPublished(context)
        clock.advanceUntilIdle()
        assertEquals(listOf(false), radio.commands)
    }

    @Test fun `an on command that Wi-Fi never confirms keeps the mark`() {
        switchedOff()
        radio.comesBack = false
        HotspotWifiOff.settle(context, "user exit", userExit = true)
        clock.advanceUntilIdle()
        assertEquals(listOf(true), radio.commands)
        assertTrue("never confirmed, so still owed", settings.hotspotWifiOffByApp)
    }

    private val launcher = Mockito.mock(WifiLauncherManager::class.java)
    private val service = Mockito.mock(AapService::class.java, Mockito.CALLS_REAL_METHODS)

    private fun field(owner: Class<*>, name: String) = owner.getDeclaredField(name).apply { isAccessible = true }

    private fun liveService() {
        field(AapService::class.java, "wifiLauncherManager").set(service, launcher)
        field(AapService::class.java, "instance").set(null, service)
    }

    /** The notification's Stop on a service with no session and no launcher running. */
    private fun stopService() {
        val component = Mockito.mock(AppComponent::class.java)
        val idle = Mockito.mock(CommManager::class.java)
        Mockito.`when`(idle.connectionState).thenReturn(MutableStateFlow(CommManager.ConnectionState.Disconnected()))
        Mockito.`when`(component.commManager).thenReturn(idle)
        val app = Mockito.mock(App::class.java)
        field(App::class.java, "component\$delegate").set(app, lazyOf(component))
        Mockito.doReturn(app).`when`(service).applicationContext
        Mockito.doReturn(context.packageName).`when`(service).packageName
        Mockito.doReturn("").`when`(service).getString(Mockito.anyInt())
        Mockito.doReturn(null).`when`(service).getSystemService(Mockito.anyString())
        Mockito.doNothing().`when`(service).sendBroadcast(Mockito.any())
        Mockito.doNothing().`when`(service).startForeground(Mockito.anyInt(), Mockito.any(), Mockito.anyInt())
        Mockito.doNothing().`when`(service).stopForeground(true)
        Mockito.doNothing().`when`(service).stopSelf()
        liveService()
        field(AapService::class.java, "selfLauncherManager").set(service, Mockito.mock(SelfLauncherManager::class.java))
        field(AapService::class.java, "settings\$delegate").set(service, lazyOf(settings))
        command(AapService.ACTION_STOP_SERVICE)
        Mockito.verify(service).stopForeground(true) // the Stop branch, not the start failure path
    }

    private fun command(action: String) {
        val command = Mockito.mock(Intent::class.java)
        Mockito.`when`(command.action).thenReturn(action)
        Mockito.mockStatic(PendingIntent::class.java).use {
            Mockito.mockConstruction(
                NotificationCompat.Builder::class.java, Mockito.withSettings().defaultAnswer(Mockito.RETURNS_SELF),
            ) { builder, _ -> Mockito.`when`(builder.build()).thenReturn(Mockito.mock(Notification::class.java)) }.use {
                service.onStartCommand(command, 0, 1)
            }
        }
    }

    private val connection = MutableStateFlow<CommManager.ConnectionState>(CommManager.ConnectionState.Disconnected())

    /** The real service, with only what the settings screen's pause and re-arm read. */
    private fun serviceBehindSettings() {
        val manager = Mockito.mock(CommManager::class.java)
        Mockito.`when`(manager.connectionState).thenReturn(connection)
        val component = Mockito.mock(AppComponent::class.java)
        Mockito.`when`(component.commManager).thenReturn(manager)
        Mockito.`when`(component.settings).thenReturn(settings)
        val app = Mockito.mock(App::class.java)
        field(App::class.java, "component\$delegate").set(app, lazyOf(component))
        Mockito.doReturn(app).`when`(service).applicationContext
        liveService()
        field(AapService::class.java, "serviceScope").set(service, CoroutineScope(Dispatchers.Main))
        field(AapService::class.java, "hctWppOwnerDelegate").set(service, lazy { error("never built") })
        field(AapService::class.java, "settings\$delegate").set(service, lazyOf(settings))
    }

    private fun openSettings() {
        SettingsActivity.isVisible = true
        service.onSettingsScreenChanged(inForeground = true)
    }

    /** A dialog takes the focus, so the screen is still on show. */
    private fun promptOverSettings() = service.onSettingsScreenChanged(inForeground = false)

    private fun closeSettings() {
        SettingsActivity.isVisible = false
        service.onSettingsScreenChanged(inForeground = false)
        settle()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)

    private fun save() = AapService.applyWirelessSettings(context, startWireless = true)

    private fun forcedRearms(count: Int) =
        Mockito.verify(launcher, Mockito.times(count)).setActiveFromSettings(true, true, false)

    @Test fun `a Save handled under a prompt is still re-armed by the close`() {
        serviceBehindSettings()
        openSettings()
        promptOverSettings()
        save()
        openSettings()
        forcedRearms(0)
        closeSettings()
        forcedRearms(1)
    }

    @Test fun `a Save before the prompt is re-armed under it and again by the close`() {
        serviceBehindSettings()
        openSettings()
        save()
        promptOverSettings()
        settle()
        forcedRearms(1)
        openSettings()
        closeSettings()
        forcedRearms(2)
    }

    @Test fun `a visit with no Save leaves the stack down`() {
        serviceBehindSettings()
        openSettings()
        promptOverSettings()
        openSettings()
        closeSettings()
        forcedRearms(0)
    }

    @Test fun `a Save during a session owes nothing to a later visit`() {
        serviceBehindSettings()
        connection.value = CommManager.ConnectionState.Connecting
        SettingsActivity.isVisible = true
        save()
        connection.value = CommManager.ConnectionState.Disconnected()
        openSettings()
        closeSettings()
        forcedRearms(0)
    }

    @Test fun `a phone arriving under a prompt is still re-armed by the close`() {
        serviceBehindSettings()
        Mockito.doReturn(context.packageName).`when`(service).packageName
        Mockito.doReturn("").`when`(service).getString(Mockito.anyInt())
        Mockito.doReturn(null).`when`(service).getSystemService(Mockito.anyString())
        Mockito.doNothing().`when`(service).startForeground(Mockito.anyInt(), Mockito.any(), Mockito.anyInt())
        openSettings()
        promptOverSettings()
        command(AapService.ACTION_BT_AUTO_START)
        // The arrival itself started the stack.
        Mockito.verify(launcher).setActiveFromSettings(Mockito.anyBoolean(), Mockito.eq(true), Mockito.eq(false))
        openSettings()
        Mockito.clearInvocations(launcher)
        closeSettings()
        forcedRearms(1)
    }

    @Test fun `a wake under a prompt is still re-armed by the close`() {
        serviceBehindSettings()
        openSettings()
        promptOverSettings()
        WirelessSleepHold.hold(force = false)
        AapService::class.java.getDeclaredMethod("replaySleepHold", String::class.java)
            .apply { isAccessible = true }.invoke(service, "test")
        settle()
        // The wake itself started the stack.
        Mockito.verify(launcher).setActiveFromSettings(Mockito.anyBoolean(), Mockito.eq(true), Mockito.eq(false))
        openSettings()
        Mockito.clearInvocations(launcher)
        closeSettings()
        forcedRearms(1)
    }

    @Test fun `Stop returns with the on command still pending`() {
        switchedOff()
        radio.hangs = true
        stopService()
        Mockito.verify(service).stopSelf()
        assertTrue("owed before Stop returns", settings.hotspotWifiRestoreOwed)
        clock.runCurrent()
        assertEquals(listOf(true), radio.commands)
    }

    @Test fun `a reopen straight after an exit ends with Wi-Fi as the row asks`() {
        switchedOff()
        stopService()
        Mockito.verify(service).stopSelf()
        HotspotWifiOff.onBringUp(context)
        HotspotWifiOff.onHotspotPublished(context)
        clock.advanceUntilIdle()
        assertEquals(listOf(true, false), radio.commands)
        assertFalse(radio.wifi)
        assertTrue(settings.hotspotWifiOffByApp)
    }

    @Test fun `close on disconnect sends the on command ahead of its delay and waits for nothing`() {
        switchedOff()
        radio.hangs = true
        val manager = Mockito.mock(CommManager::class.java, Mockito.CALLS_REAL_METHODS)
        val state = MutableStateFlow<CommManager.ConnectionState>(CommManager.ConnectionState.HandshakeComplete)
        field(CommManager::class.java, "context").set(manager, context)
        field(CommManager::class.java, "settings").set(manager, settings)
        field(CommManager::class.java, "transportLifecycleLock").set(manager, Any())
        field(CommManager::class.java, "_connectionState").set(manager, state)
        field(CommManager::class.java, "_scope").set(manager, CoroutineScope(StandardTestDispatcher()))
        settings.killOnDisconnect = true
        manager.disconnect(isUserExit = false)
        clock.runCurrent()
        assertEquals("before the delay has passed", listOf(true), radio.commands)
        assertNull(shadowOf(context).nextStoppedService)
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
        assertNotNull("the close did not wait", shadowOf(context).nextStoppedService)
        assertTrue(AapService.killProcessOnDestroy)
    }

    @Test fun `CarPlay only brings Wi-Fi back`() {
        switchedOff()
        settings.projectionPlatform = Settings.ProjectionPlatform.CARPLAY
        AapService.applyWirelessSettings(context, startWireless = false)
        clock.advanceUntilIdle()
        assertEquals(listOf(true), radio.commands)
    }

    @Test fun `a wireless stop from automation settles like a user stop`() {
        switchedOff()
        liveService()
        val component = Mockito.mock(AppComponent::class.java)
        Mockito.`when`(component.commManager).thenReturn(Mockito.mock(CommManager::class.java))
        val app = Mockito.mock(App::class.java)
        field(App::class.java, "component\$delegate").set(app, lazyOf(component))
        Mockito.doReturn(app).`when`(service).applicationContext
        field(AapService::class.java, "hctWppOwnerDelegate").set(service, lazy { error("never built") })
        service.stopWirelessForCommand(fromSettings = false)
        assertTrue(settings.hotspotWifiRestoreOwed)
        clock.advanceUntilIdle()
        assertEquals(listOf(true), radio.commands)
    }

    @Test fun `a new bring-up takes over the restore an exit left owed`() {
        switchedOff()
        settings.hotspotWifiRestoreOwed = true
        HotspotWifiOff.onBringUp(context)
        assertFalse(settings.hotspotWifiRestoreOwed)
    }

    @Test fun `a wireless change that drops the route restores Wi-Fi`() {
        switchedOff()
        settings.wifiConnectionMode = WifiLauncherMode.MANUAL
        AapService.applyWirelessSettings(context, startWireless = false)
        clock.advanceUntilIdle()
        assertEquals(listOf(true), radio.commands)
        assertFalse(settings.hotspotWifiOffByApp)
    }

    @Test fun `Wi-Fi turned on by hand clears a stale mark`() {
        settings.hotspotWifiOffByApp = true
        HotspotWifiOff.onWifiEnabled(context)
        clock.advanceUntilIdle()
        assertFalse(settings.hotspotWifiOffByApp)
    }

    @Test fun `Wi-Fi off with the row on is not blamed for a failed start`() {
        radio.wifi = false
        val failure = LocalHotspotFailure.fromReason(2, wifiOn = false, offOnPurpose = HotspotWifiOff.offOnPurpose(context))
        assertNotEquals(LocalHotspotFailure.WIFI_OFF, failure)
        settings.hotspotWifiOff = false
        assertFalse(HotspotWifiOff.offOnPurpose(context))
    }

    @Test fun `the scan banner switch needs no screen and writes only what differs`() {
        settings.hotspotWifiOff = false
        var noRoute: Boolean? = null
        HotspotWifiOff.switchFromScanStall(context) { noRoute = it }
        clock.advanceUntilIdle()
        assertEquals(false, noRoute)
        assertTrue(settings.hotspotWifiOff)
        val store = context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE)
        assertFalse("an unchanged source keeps its default live", store.contains("use-system-hotspot"))
        assertEquals(AapService.ACTION_START_WIRELESS, shadowOf(context).nextStartedService.action)
        assertEquals(listOf(false), radio.commands)
    }

    /** The real setup check, as the settings row runs it, on a unit whose ADB answers. */
    private fun setupCheckPasses() {
        radio.proven = true
        WifiStackRecovery.resetForTest(object : WifiStackRecovery.Probe() {
            override fun settings(context: Context) = this@HotspotWifiOffTest.settings
            override suspend fun root() = false
            override suspend fun backend() = OemAppManager.ExecutionBackend.ADB
            override val adb: suspend (Context, String, Int, Long) -> Pair<Int, String> = { _, _, _, _ -> 0 to "ok" }
        }, dispatcher)
        CoroutineScope(dispatcher).launch { WifiStackRecovery.proveRoute(context) }
        clock.advanceUntilIdle()
    }

    private fun stoodDownForNoRoute() {
        radio.proven = false
        HotspotWifiOff.onHotspotPublished(context)
        clock.advanceUntilIdle()
        assertEquals(emptyList<Boolean>(), radio.commands)
    }

    @Test fun `a route proven after a Save turns Wi-Fi off`() {
        stoodDownForNoRoute()
        setupCheckPasses()
        assertEquals(listOf(false), radio.commands)
    }

    @Test fun `a route proven for a row not saved leaves Wi-Fi on`() {
        settings.hotspotWifiOff = false
        stoodDownForNoRoute()
        setupCheckPasses()
        assertEquals(emptyList<Boolean>(), radio.commands)
    }

    @Test fun `a route proven after an exit leaves Wi-Fi on`() {
        stoodDownForNoRoute()
        HotspotWifiOff.settle(context, "user exit", userExit = true)
        setupCheckPasses()
        assertEquals(emptyList<Boolean>(), radio.commands)
    }

    @Test fun `a hotspot started again after a late approval turns Wi-Fi off`() {
        stoodDownForNoRoute()
        radio.proven = true
        HotspotWifiOff.onBringUp(context)
        HotspotWifiOff.onHotspotPublished(context)
        clock.advanceUntilIdle()
        assertEquals(listOf(false), radio.commands)
    }

    /** The platform's state covers the tethered hotspot only. */
    @Test fun `the app's own hotspot counts as up`() {
        val ledger = LocalOnlyHotspotHost.processLedger
        val host = LocalOnlyHotspotHost(context)
        assertFalse(HotspotWifiOff.Io().apUp(context))
        ledger.called(0L, host)
        ledger.answered(host)
        try {
            assertTrue(HotspotWifiOff.Io().apUp(context))
        } finally {
            ledger.closed(host)
        }
    }

    private fun switchWithPromptUp(meanwhile: () -> Unit): Boolean? {
        radio.setup = CompletableDeferred()
        var noRoute: Boolean? = null
        HotspotWifiOff.switchFromScanStall(context) { noRoute = it }
        clock.runCurrent()
        meanwhile()
        radio.setup!!.complete(Unit)
        clock.advanceUntilIdle()
        return noRoute
    }

    @Test fun `an exit during the banner's prompt starts no wireless`() {
        assertEquals(false, switchWithPromptUp { HotspotWifiOff.settle(context, "service stop", userExit = true) })
        assertNull(shadowOf(context).nextStartedService)
        assertEquals(emptyList<Boolean>(), radio.commands)
    }

    @Test fun `a USB session during the banner's prompt starts no wireless`() {
        assertEquals(false, switchWithPromptUp { radio.usb = true })
        assertNull(shadowOf(context).nextStartedService)
    }

    /** The auto-start receiver on a unit whose "auto-start on Wi-Fi" names the joined network. */
    private val autoStart by lazy {
        Settings.syncAutoStartOnWifiToDeviceStorage(context, true)
        Settings.syncAutoStartWifiSsidToDeviceStorage(context, "Home")
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val info = ShadowWifiInfo.newInstance()
        shadowOf(info).setSSID("Home")
        shadowOf(wifi).setConnectionInfo(info)
        val component = Mockito.mock(AppComponent::class.java)
        Mockito.`when`(component.commManager).thenReturn(Mockito.mock(CommManager::class.java))
        val app = Mockito.mock(App::class.java)
        field(App::class.java, "component\$delegate").set(app, lazyOf(component))
        Mockito.doReturn(wifi).`when`(app).getSystemService(Context.WIFI_SERVICE)
        object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = app
        }
    }

    private fun wifiLink(connected: Boolean) {
        val state = if (connected) NetworkInfo.State.CONNECTED else NetworkInfo.State.DISCONNECTED
        val detail = if (connected) NetworkInfo.DetailedState.CONNECTED else NetworkInfo.DetailedState.DISCONNECTED
        val info = ShadowNetworkInfo.newInstance(detail, ConnectivityManager.TYPE_WIFI, 0, true, state)
        WifiAutoStartReceiver().onReceive(
            autoStart,
            Intent(WifiManager.NETWORK_STATE_CHANGED_ACTION).putExtra(WifiManager.EXTRA_NETWORK_INFO, info),
        )
    }

    private fun autoStarted() = shadowOf(context).nextStartedService != null

    private fun restoredByUs() {
        switchedOff()
        HotspotWifiOff.settle(context, "user exit", userExit = true)
        clock.advanceUntilIdle()
    }

    @Test fun `the one join that follows our restore does not auto-start the app`() {
        wifiLink(true)
        assertTrue("with no restore of ours a join starts", autoStarted())
        restoredByUs()
        wifiLink(true)
        wifiLink(true) // the platform can report one join twice
        assertFalse(autoStarted())
        wifiLink(false)
        wifiLink(true)
        assertTrue("a later join is the car arriving", autoStarted())
    }

    @Test fun `a new process still knows its own join, for 30 s and until a reboot`() {
        val resolver = context.contentResolver
        android.provider.Settings.Global.putInt(resolver, android.provider.Settings.Global.BOOT_COUNT, 7)
        restoredByUs()
        newProcess()
        wifiLink(true)
        assertFalse(autoStarted())
        android.provider.Settings.Global.putInt(resolver, android.provider.Settings.Global.BOOT_COUNT, 8)
        wifiLink(true)
        assertTrue("a stamp from another boot", autoStarted())
        restoredByUs()
        clock.advanceTimeBy(30_001)
        wifiLink(true)
        assertTrue("too late to be ours", autoStarted())
    }

    private companion object {
        const val SWITCH_MS = 500L
    }
}
