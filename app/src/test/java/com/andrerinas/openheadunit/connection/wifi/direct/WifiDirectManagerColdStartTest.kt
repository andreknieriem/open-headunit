package com.andrerinas.openheadunit.connection.wifi.direct

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.RETURNS_DEFAULTS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.mockito.stubbing.Answer
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [30])
// No TLS here. Robolectric's Conscrypt provider is process-wide and breaks later plain-JVM TLS tests.
@ConscryptMode(ConscryptMode.Mode.OFF)
class WifiDirectManagerColdStartTest {

    @Test
    fun `cold start with no existing group skips removeGroup and the 500 ms wait`() {
        val f = Fixture(existingGroup = null)
        f.owner.startNativeAaQuietHost()
        assertEquals("Cold start with group == null must not call removeGroup", 0, f.removals)
        assertEquals("Cold start with group == null must call createGroup immediately", 1, f.creates)
        f.owner.stop()
    }

    @Test
    @Config(sdk = [28])
    fun `cold start with pending legacy rotation purges profiles and creates without removeGroup`() {
        val f = Fixture(existingGroup = null, rotationPending = true)
        f.owner.startNativeAaQuietHost()
        assertEquals(0, f.removals)
        assertTrue("Pending legacy rotation must still purge stored profiles", f.purgeRequested)
        assertEquals(0, f.creates)
        f.emitEmptyProfiles()
        assertEquals("Create must run immediately after purge when no group was removed", 1, f.creates)
        f.owner.stop()
    }

    @Test
    fun `bring-up with a non-matching existing group still removes it and waits 500 ms`() {
        val f = Fixture(existingGroup = Fixture.mockGroup(name = "DIRECT-ZZ-Other", freq = 2437))
        f.owner.startNativeAaQuietHost()
        assertEquals(1, f.removals)
        assertEquals("Create must wait for the 500 ms teardown settle delay", 0, f.creates)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(1, f.creates)
        f.owner.stop()
    }

    @Test
    fun `a valid group arrival cancels any pending 1 s null-group retry`() {
        val f = Fixture(existingGroup = null)
        // Simulate the immediate post-createGroup requestGroupInfo returning null.
        f.owner.onGroupInfoAvailable(null)
        // Before 1 s elapses, the CONNECTED broadcast delivers the real group.
        f.owner.onGroupInfoAvailable(Fixture.mockGroup(name = "DIRECT-AB-Car", freq = 5765))
        val queriesBefore = f.managerGroupInfoQueries
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertEquals(
            "Stale 1 s null-group retry must not fire after a valid group arrived",
            queriesBefore,
            f.managerGroupInfoQueries,
        )
        f.owner.stop()
    }

    @Test
    fun `an unnamed group arrival does not cancel a pending 1 s null-group retry`() {
        val f = Fixture(existingGroup = null)
        f.owner.onGroupInfoAvailable(null)
        f.owner.onGroupInfoAvailable(Fixture.mockGroup(name = "", freq = 5765))
        assertEquals(0, f.managerGroupInfoQueries)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(
            "An empty-name group must leave the pending 1 s retry armed",
            1,
            f.managerGroupInfoQueries,
        )
        f.owner.stop()
    }

    @Test
    fun `a pending 1 s null-group retry still fires when no group arrives`() {
        val f = Fixture(existingGroup = null)
        f.owner.onGroupInfoAvailable(null)
        assertEquals(0, f.managerGroupInfoQueries)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(1, f.managerGroupInfoQueries)
        f.owner.stop()
    }

    private class Fixture(
        private val existingGroup: WifiP2pGroup?,
        rotationPending: Boolean = false,
    ) {
        var creates = 0
        var removals = 0
        var purgeRequested = false
        var managerGroupInfoQueries = 0
        private val kept = StoredP2pIdentity("DIRECT-AB-Car", "abcdefgh1234")
        private lateinit var persistentInfoListener: Any
        private val infoClass = Class.forName("android.net.wifi.p2p.WifiP2pManager\$PersistentGroupInfoListener")
        private val groupListClass = Class.forName("android.net.wifi.p2p.WifiP2pGroupList")
        private val emptyGroupList = mock(groupListClass, Answer { call ->
            if (call.method.name == "getGroupList") emptyList<WifiP2pGroup>() else RETURNS_DEFAULTS.answer(call)
        })
        private val platform = mock(WifiP2pManager::class.java, Answer { call ->
            when (call.method.name) {
                "removeGroup" -> {
                    removals++
                    (call.arguments[1] as WifiP2pManager.ActionListener).onSuccess()
                    null
                }
                "requestPersistentGroupInfo" -> {
                    purgeRequested = true
                    persistentInfoListener = call.arguments[1]
                    null
                }
                "setWifiP2pChannels" -> {
                    (call.arguments[3] as WifiP2pManager.ActionListener).onSuccess()
                    null
                }
                "createGroup" -> {
                    creates++
                    null
                }
                "requestGroupInfo" -> {
                    val listener = call.arguments[1] as WifiP2pManager.GroupInfoListener
                    if (listener is WifiDirectManager) {
                        managerGroupInfoQueries++
                    } else {
                        listener.onGroupInfoAvailable(existingGroup)
                    }
                    null
                }
                else -> RETURNS_DEFAULTS.answer(call)
            }
        })
        val owner: WifiDirectManager

        init {
            val app = mock(App::class.java)
            val component = mock(AppComponent::class.java)
            val settings = mock(Settings::class.java)
            val context = mock(Context::class.java)
            `when`(context.applicationContext).thenReturn(app)
            `when`(context.packageManager).thenReturn(mock(PackageManager::class.java))
            `when`(context.getSystemService(Context.WIFI_P2P_SERVICE)).thenReturn(platform)
            val wifi = mock(WifiManager::class.java)
            `when`(wifi.isWifiEnabled).thenReturn(true)
            `when`(wifi.is5GHzBandSupported).thenReturn(true)
            `when`(app.getSystemService(Context.WIFI_SERVICE)).thenReturn(wifi)
            App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                .set(app, lazyOf(component))
            `when`(component.settings).thenReturn(settings)
            `when`(settings.wifiDirectStableIdentity).thenReturn(true)
            `when`(settings.wifiDirectRotationPending).thenReturn(rotationPending)
            `when`(settings.wifiDirectGroupIdentity).thenReturn(kept)
            `when`(settings.wifiDirectBand).thenReturn(0)
            owner = WifiDirectManager(context)
            WifiDirectManager::class.java.getDeclaredField("channel").apply { isAccessible = true }
                .set(owner, mock(WifiP2pManager.Channel::class.java))
            WifiDirectManager::class.java.getDeclaredField("isReceiverRegistered").apply { isAccessible = true }
                .set(owner, true)
        }

        fun emitEmptyProfiles() {
            infoClass.getMethod("onPersistentGroupInfoAvailable", groupListClass)
                .invoke(persistentInfoListener, emptyGroupList)
        }

        companion object {
            fun mockGroup(name: String, freq: Int): WifiP2pGroup =
                mock(WifiP2pGroup::class.java, Answer { call ->
                    when (call.method.name) {
                        "isGroupOwner" -> true
                        "getNetworkName" -> name
                        "getPassphrase" -> "abcdefgh1234"
                        "getFrequency" -> freq
                        "getClientList" -> emptyList<Any>()
                        else -> RETURNS_DEFAULTS.answer(call)
                    }
                })
        }
    }
}
