package com.andrerinas.openheadunit.connection.wifi.direct

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.utils.Settings
import org.junit.After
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
@ConscryptMode(ConscryptMode.Mode.OFF)
class WifiDirectManagerLockedCreateTest {

    @After
    fun clearTracker() {
        P2pTeardownTracker.adoptKeptGroup()
        P2pTeardownTracker.latest = null
    }

    @Test
    fun `a group refused behind the lock screen is asked for again at the unlock and only then`() {
        val f = Fixture(locked = true)
        f.owner.startNativeAaQuietHost()
        f.pass(60)
        val whileLocked = f.creates
        assertTrue("$whileLocked", whileLocked > 0)
        f.pass(120)
        assertEquals("nothing is asked while it stays locked", whileLocked, f.creates)

        f.locked = false
        f.owner.onUnitUnlocked()
        f.pass(2)
        assertTrue("asked again after the unlock", f.creates > whileLocked)
    }

    @Test
    fun `an unlock asks for nothing when no create failed behind the lock screen`() {
        val f = Fixture(locked = false)
        f.owner.startNativeAaQuietHost()
        f.pass(60)
        val refused = f.creates
        assertTrue("$refused", refused > 0)
        f.owner.onUnitUnlocked()
        f.pass(60)
        assertEquals(refused, f.creates)
    }

    @Test
    fun `a stop forgets the group that was waiting for the unlock`() {
        val f = Fixture(locked = true)
        f.owner.startNativeAaQuietHost()
        f.pass(60)
        f.owner.stop()
        val before = f.creates
        f.locked = false
        f.owner.onUnitUnlocked()
        f.pass(60)
        assertEquals(before, f.creates)
    }

    /** A platform that refuses every create with an internal error, as Android 10 does to a locked app. */
    private class Fixture(var locked: Boolean) {
        var creates = 0
        private val platform = mock(WifiP2pManager::class.java, Answer { call ->
            when (call.method.name) {
                "initialize" -> mock(WifiP2pManager.Channel::class.java)
                "createGroup" -> {
                    creates++
                    (call.arguments.last() as WifiP2pManager.ActionListener).onFailure(WifiP2pManager.ERROR)
                    null
                }
                "removeGroup" -> {
                    (call.arguments[1] as WifiP2pManager.ActionListener).onFailure(WifiP2pManager.BUSY)
                    null
                }
                "requestGroupInfo" -> {
                    (call.arguments[1] as WifiP2pManager.GroupInfoListener).onGroupInfoAvailable(null)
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
            val pm = mock(PackageManager::class.java)
            `when`(pm.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)).thenReturn(true)
            `when`(context.packageManager).thenReturn(pm)
            `when`(context.getSystemService(Context.WIFI_P2P_SERVICE)).thenReturn(platform)
            val keyguard = mock(KeyguardManager::class.java)
            `when`(keyguard.isKeyguardLocked).thenAnswer { locked }
            `when`(context.getSystemService(Context.KEYGUARD_SERVICE)).thenReturn(keyguard)
            val wifi = mock(WifiManager::class.java)
            `when`(wifi.isWifiEnabled).thenReturn(true)
            `when`(app.getSystemService(Context.WIFI_SERVICE)).thenReturn(wifi)
            App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }
                .set(app, lazyOf(component))
            `when`(component.settings).thenReturn(settings)
            owner = WifiDirectManager(context)
            WifiDirectManager::class.java.getDeclaredField("isReceiverRegistered").apply { isAccessible = true }
                .set(owner, true)
        }

        fun pass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
    }
}
