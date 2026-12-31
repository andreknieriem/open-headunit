package com.andrerinas.openheadunit.connection.wifi.direct

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherManager
import com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.SoftApAddressRecord
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.SoftApEndpointStabilityPolicy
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [30])
// No TLS here. Robolectric's Conscrypt provider is process-wide and breaks later plain-JVM TLS tests.
@ConscryptMode(ConscryptMode.Mode.OFF)
class WifiDirectManagerColdStartTest {

    private companion object {
        const val BSSID_A = "0A:11:22:33:44:55"
        const val BSSID_B = "0E:66:77:88:99:AA"
        const val MASKED = "02:00:00:00:00:00"
    }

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

    @Test
    fun `a group graded again in the same boot is not stable`() {
        val f = GradedGroup()
        f.deliver(BSSID_A)
        f.forgetGroup()
        assertEquals(GroupIdentityStability.UNPROVEN, f.deliver(BSSID_A))
        f.owner.stop()
    }

    @Test
    fun `the same BSSID in the next boot is stable`() {
        val f = GradedGroup()
        f.deliver(BSSID_A)
        f.forgetGroup()
        f.boot(6)
        assertEquals(GroupIdentityStability.STABLE, f.deliver(BSSID_A))
        assertEquals(BSSID_A, f.settings.wifiDirectAddressRecord?.bssid)
        f.owner.stop()
    }

    @Test
    fun `a create with a new BSSID starts the address proof again`() {
        val f = GradedGroup()
        f.deliver(BSSID_A)
        f.forgetGroup()
        f.boot(6)
        f.deliver(BSSID_A)
        f.forgetGroup()
        assertEquals(GroupIdentityStability.CHANGED, f.deliver(BSSID_B))
        assertEquals(false, f.settings.wifiDirectAddressRecord?.spannedBoot)
        assertEquals(BSSID_B, f.settings.wifiDirectAddressRecord?.bssid)
        f.owner.stop()
    }

    @Test
    fun `an old record without a BSSID earns its proof again`() {
        val f = GradedGroup()
        f.storeOldRecord(lastBssid = BSSID_A)
        assertEquals(GroupIdentityStability.UNPROVEN, f.deliver(BSSID_A))
        f.forgetGroup()
        assertEquals(GroupIdentityStability.UNPROVEN, f.deliver(BSSID_A))
        f.owner.stop()
    }

    @Test
    fun `an old record adopted on a moved BSSID is not proven by a second grade`() {
        val f = GradedGroup()
        f.storeOldRecord(lastBssid = BSSID_A)
        f.deliver(BSSID_B)
        f.forgetGroup()
        assertEquals(GroupIdentityStability.UNPROVEN, f.deliver(BSSID_B))
        f.owner.stop()
    }

    @Test
    fun `a BSSID read after the first delivery is still stored`() {
        val f = GradedGroup()
        f.deliver(MASKED)
        assertEquals(null, f.settings.wifiDirectAddressRecord?.bssid)
        f.deliver(BSSID_A)
        assertEquals(BSSID_A, f.settings.wifiDirectAddressRecord?.bssid)
        f.owner.stop()
    }

    @Test
    fun `a late not-connected broadcast keeps a group that is still up`() {
        val f = GradedGroup()
        f.deliver(BSSID_A)
        f.platformHas("DIRECT-AB-Car")
        f.notConnected()
        assertEquals(0, f.invalidations)
        assertEquals("the group must not be graded again", "DIRECT-AB-Car", f.gradedSsid())
        f.owner.stop()
    }

    @Test
    fun `a group the platform removed is invalidated once`() {
        val f = GradedGroup()
        f.deliver(BSSID_A)
        f.platformHas(null)
        f.notConnected()
        assertEquals(1, f.invalidations)
        assertEquals(null, f.gradedSsid())
        f.owner.stop()
    }

    @Test
    fun `a group under another name is a lost group`() {
        val f = GradedGroup()
        f.deliver(BSSID_A)
        f.platformHas("DIRECT-ZZ-Other")
        f.notConnected()
        assertEquals(1, f.invalidations)
        f.owner.stop()
    }

    @Test
    fun `an answer after stop does nothing`() {
        val f = GradedGroup()
        f.deliver(BSSID_A)
        val answer = f.holdAnswer()
        f.notConnected()
        f.owner.stop()
        val before = f.invalidations
        answer(null)
        assertEquals(before, f.invalidations)
    }

    @Test
    fun `a group already recreated is not invalidated twice`() {
        val f = GradedGroup()
        f.deliver(BSSID_A)
        val answer = f.holdAnswer()
        f.notConnected()
        f.forgetGroup()
        answer(null)
        assertEquals(1, f.invalidations)
        f.owner.stop()
    }

    @Test
    fun `a loss answer asked before the first group info keeps the group it graded`() {
        val f = GradedGroup()
        val answer = f.holdAnswer()
        f.notConnected()
        f.deliver(BSSID_A)
        answer(Fixture.mockGroup(name = "DIRECT-AB-Car", freq = 5765))
        assertEquals(0, f.invalidations)
        assertEquals("the group must not be graded again", "DIRECT-AB-Car", f.gradedSsid())
        f.owner.stop()
    }

    @Test
    fun `a broadcast answered before any group info keeps the group, which is then graded`() {
        val f = GradedGroup()
        f.platformHas("DIRECT-AB-Car")
        f.notConnected()
        assertEquals(0, f.invalidations)
        f.deliver(BSSID_A)
        assertEquals(0, f.invalidations)
        assertEquals("DIRECT-AB-Car", f.gradedSsid())
        f.owner.stop()
    }

    @Test
    fun `an access point stand-in is not reported as a moved group`() {
        val f = GradedGroup()
        f.wireLauncher()
        f.settings.staticBSSID = BSSID_B
        f.advertise(BSSID_A)
        f.deliver(MASKED)
        assertEquals(BSSID_A, f.settings.wifiDirectAdvertisedEndpoint?.bssid)
        f.owner.stop()
    }

    @Test
    fun `a moved group is reported through the launcher`() {
        val f = GradedGroup()
        f.wireLauncher()
        f.advertise(BSSID_A)
        f.deliver(BSSID_B)
        assertEquals(null, f.settings.wifiDirectAdvertisedEndpoint)
        f.owner.stop()
    }

    @Test
    fun `a typed address that is announced is not compared with a detected one`() {
        val f = GradedGroup()
        f.wireLauncher()
        f.settings.staticP2pBSSID = BSSID_B
        f.advertise(BSSID_A)
        f.deliver(MASKED)
        assertEquals(BSSID_A, f.settings.wifiDirectAdvertisedEndpoint?.bssid)
        f.owner.stop()
    }

    @Test
    fun `a typed advertised address is not compared with a detected one while it is set`() {
        val f = GradedGroup()
        f.wireLauncher()
        f.settings.staticP2pBSSID = BSSID_B
        f.advertise(BSSID_B)
        f.deliver(BSSID_A)
        assertEquals(BSSID_B, f.settings.wifiDirectAdvertisedEndpoint?.bssid)
        f.owner.stop()
    }

    @Test
    fun `a typed advertised address is not compared with a detected one after it is cleared`() {
        listOf<(Settings, String) -> Unit>({ s, v -> s.staticP2pBSSID = v }, { s, v -> s.staticBSSID = v }).forEach { type ->
            val f = GradedGroup()
            f.wireLauncher()
            type(f.settings, BSSID_B)
            f.advertise(BSSID_B)
            type(f.settings, "0")
            f.deliver(BSSID_A)
            assertEquals("192.168.49.1", f.settings.wifiDirectAdvertisedEndpoint?.ip)
            f.owner.stop()
        }
    }

    @Test
    fun `a moved group address is still reported while an address is typed`() {
        val f = GradedGroup()
        f.wireLauncher()
        f.settings.staticP2pBSSID = BSSID_B
        f.advertise(BSSID_B, ip = "192.168.85.190")
        f.deliver(MASKED)
        assertEquals(null, f.settings.wifiDirectAdvertisedEndpoint)
        f.owner.stop()
    }

    @Test
    fun `a typed address does not start the address proof again`() {
        val f = GradedGroup()
        f.storeRecord(BSSID_A)
        f.boot(6)
        f.settings.staticP2pBSSID = BSSID_B
        // Twice: the second delivery reads whatever the first one cached.
        repeat(2) { f.deliver(MASKED) }
        assertEquals(BSSID_A, f.settings.wifiDirectAddressRecord?.bssid)
        assertEquals(true, f.settings.wifiDirectAddressRecord?.spannedBoot)
        f.owner.stop()
    }

    /** A Native owner group delivered through the real callback, on real stored settings. */
    private class GradedGroup {
        private val app: Application = RuntimeEnvironment.getApplication()
        val settings = Settings(app).apply {
            wifiConnectionMode = WifiLauncherMode.NATIVE
            wifiDirectStableIdentity = true
        }
        private val delivered = LinkedBlockingQueue<GroupIdentityStability>()
        private val fixture = Fixture(existingGroup = null, realSettings = settings)
        val owner: WifiDirectManager = fixture.owner
        var invalidations = 0
            private set
        init {
            boot(5)
            owner.readGroupIp = { "192.168.49.1" }
            owner.setNativeGroupInvalidatedListener { invalidations++ }
            owner.setCredentialsListener { _, _, _, _, identity -> delivered.add(identity) }
            field("nativeAdoptDecisionPending").set(owner, false)
        }

        /** Puts the real Native launcher behind the listener, on a session that stops it before any poke. */
        @Suppress("UNCHECKED_CAST")
        fun wireLauncher() {
            val context = fixture.context
            val application = context.applicationContext
            val component = App.provide(context)
            val service = mock(AapService::class.java)
            `when`(service.applicationContext).thenReturn(application)
            val commManager = mock(CommManager::class.java)
            `when`(commManager.isConnected).thenReturn(true)
            `when`(component.commManager).thenReturn(commManager)
            val manager = mock(WifiLauncherManager::class.java)
            `when`(manager.service).thenReturn(service)
            val launcher = WifiLauncherNative(manager, NativeStrategy.DEFAULT)
            WifiLauncherNative::class.java.getDeclaredMethod("setupWifiDirect", WifiDirectManager::class.java)
                .apply { isAccessible = true }.invoke(launcher, owner)
            val real = field("onCredentialsReady").get(owner)
                as (String, String, String, String, GroupIdentityStability) -> Unit
            owner.setCredentialsListener { ssid, psk, ip, bssid, identity ->
                real(ssid, psk, ip, bssid, identity)
                delivered.add(identity)
            }
        }

        fun advertise(bssid: String, ip: String = "192.168.49.1") {
            settings.wifiDirectAdvertisedEndpoint =
                SoftApEndpointStabilityPolicy.advertisement("DIRECT-AB-Car", "abcdefgh1234", bssid, ip)
        }

        fun storeRecord(bssid: String) {
            settings.wifiDirectAddressRecord = SoftApAddressRecord(
                "192.168.49.1", SoftApEndpointStabilityPolicy.passphraseDigest("abcdefgh1234"), 5, true, bssid)
        }

        fun boot(count: Int) {
            android.provider.Settings.Global.putInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, count)
        }

        fun deliver(bssid: String): GroupIdentityStability {
            owner.onGroupInfoAvailable(Fixture.mockGroup(name = "DIRECT-AB-Car", freq = 5765, ownerAddress = bssid))
            return requireNotNull(delivered.poll(10, TimeUnit.SECONDS)) { "no credentials delivered" }
        }

        fun forgetGroup() {
            WifiDirectManager::class.java
                .getDeclaredMethod("invalidateNativeGroupCredentials", String::class.java, Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }
                .invoke(owner, "test", true)
        }

        fun platformHas(name: String?) {
            fixture.groupAnswer = name?.let { Fixture.mockGroup(name = it, freq = 5765) }
        }

        fun holdAnswer(): (WifiP2pGroup?) -> Unit {
            fixture.heldAnswers = mutableListOf()
            return { group -> fixture.heldAnswers!!.single().onGroupInfoAvailable(group) }
        }

        fun notConnected() {
            field("isGroupOwner").set(owner, true)
            val receiver = field("receiver").get(owner) as BroadcastReceiver
            receiver.onReceive(fixture.context, Intent(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION))
            shadowOf(Looper.getMainLooper()).idle()
        }

        fun gradedSsid() = field("nativeIdentityAssessedSsid").get(owner) as String?

        fun storeOldRecord(lastBssid: String) {
            settings.wifiDirectAddressRecord = SoftApAddressRecord(
                "192.168.49.1", SoftApEndpointStabilityPolicy.passphraseDigest("abcdefgh1234"), null, true)
            settings.wifiDirectLastGroup = ObservedP2pGroup("DIRECT-AB-Car", lastBssid)
        }

        private fun field(name: String) =
            WifiDirectManager::class.java.getDeclaredField(name).apply { isAccessible = true }
    }

    private class Fixture(
        private val existingGroup: WifiP2pGroup?,
        rotationPending: Boolean = false,
        realSettings: Settings? = null,
    ) {
        var creates = 0
        var removals = 0
        var purgeRequested = false
        var managerGroupInfoQueries = 0
        var groupAnswer: WifiP2pGroup? = existingGroup
        var heldAnswers: MutableList<WifiP2pManager.GroupInfoListener>? = null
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
                    } else if (heldAnswers != null) {
                        heldAnswers?.add(listener)
                    } else {
                        listener.onGroupInfoAvailable(groupAnswer)
                    }
                    null
                }
                else -> RETURNS_DEFAULTS.answer(call)
            }
        })
        val owner: WifiDirectManager
        val context: Context = mock(Context::class.java)

        init {
            val app = mock(App::class.java)
            val component = mock(AppComponent::class.java)
            val settings = realSettings ?: mock(Settings::class.java)
            `when`(context.applicationContext).thenReturn(app)
            `when`(context.packageManager).thenReturn(mock(PackageManager::class.java))
            `when`(context.getSystemService(Context.WIFI_P2P_SERVICE)).thenReturn(platform)
            `when`(context.contentResolver).thenReturn(RuntimeEnvironment.getApplication().contentResolver)
            val wifi = mock(WifiManager::class.java)
            `when`(wifi.isWifiEnabled).thenReturn(true)
            `when`(wifi.is5GHzBandSupported).thenReturn(true)
            `when`(app.getSystemService(Context.WIFI_SERVICE)).thenReturn(wifi)
            App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                .set(app, lazyOf(component))
            `when`(component.settings).thenReturn(settings)
            if (realSettings == null) {
                `when`(settings.wifiDirectStableIdentity).thenReturn(true)
                `when`(settings.wifiDirectRotationPending).thenReturn(rotationPending)
                `when`(settings.wifiDirectGroupIdentity).thenReturn(kept)
                `when`(settings.wifiDirectBand).thenReturn(0)
            }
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
            fun mockGroup(name: String, freq: Int, ownerAddress: String? = null): WifiP2pGroup =
                mock(WifiP2pGroup::class.java, Answer { call ->
                    when (call.method.name) {
                        "getInterface" -> ownerAddress?.let { "p2p-test0" }
                        "getOwner" -> ownerAddress?.let { address -> WifiP2pDevice().apply { deviceAddress = address } }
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
