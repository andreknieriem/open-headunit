package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative
import com.andrerinas.openheadunit.utils.Settings
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [28])
class NativeAaHandshakeManagerTest {

    /** A phone whose session is up and whose Bluetooth channel then closes. */
    @Test
    fun `a held channel the phone closes is noted as the phone starting over`() = runBlocking {
        val commManager = mock(CommManager::class.java)
        // Free for the first check, then the session lands.
        `when`(commManager.isConnected).thenReturn(false, true)
        `when`(commManager.connectionState).thenReturn(MutableStateFlow(CommManager.ConnectionState.Disconnected()))
        val component = mock(AppComponent::class.java)
        `when`(component.commManager).thenReturn(commManager)
        `when`(component.settings).thenReturn(mock(Settings::class.java))
        val app = mock(App::class.java)
        App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
        `when`(app.applicationContext).thenReturn(RuntimeEnvironment.getApplication())
        val service = mock(AapService::class.java)
        `when`(service.applicationContext).thenReturn(app)
        val manager = NativeAaHandshakeManager(service, mock(WifiLauncherNative::class.java), this)
        NativeAaHandshakeManager::class.java.getDeclaredField("isRunning").apply { isAccessible = true }.set(manager, true)
        val link = object : HandshakeLink {
            override val input = ByteArrayInputStream(ByteArray(0))
            override val output = ByteArrayOutputStream()
            override val peerName = "phone"
            override val peerAddress: String? = null
            override val radioLabel = "test"
            override val persistPeerForAutoStart = false
            override val peerReportedPresent = true
            override val retransmitsWhileSilent = false
            override val versionRequestAlreadySent = true
            override fun close() {}
        }
        val handle = NativeAaHandshakeManager::class.java
            .getDeclaredMethod("handleHandshake", HandshakeLink::class.java, Continuation::class.java)
            .apply { isAccessible = true }
        withTimeout(20_000) {
            suspendCoroutineUninterceptedOrReturn<Any?> { handle.invoke(manager, link, it) }
        }
        verify(commManager).endSessionIfPhoneLeft(any())
    }

    @Test
    fun `single-radio device has no secondaries`() {
        val result = NativeAaHandshakeManager.filterSecondaryServiceNames(
            "bluetooth_manager",
            listOf("bluetooth_manager")
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `default primary plus one extra radio flags the extra as secondary`() {
        val result = NativeAaHandshakeManager.filterSecondaryServiceNames(
            "bluetooth_manager",
            listOf("bluetooth_manager", "bluetooth_manager_1")
        )
        assertEquals(listOf("bluetooth_manager_1"), result)
    }

    @Test
    fun `empty primary setting falls back to bluetooth_manager as primary`() {
        val result = NativeAaHandshakeManager.filterSecondaryServiceNames(
            "",
            listOf("bluetooth_manager", "bluetooth_manager_1")
        )
        assertEquals(listOf("bluetooth_manager_1"), result)
    }

    @Test
    fun `user-selected non-default primary makes the other radio the secondary`() {
        val result = NativeAaHandshakeManager.filterSecondaryServiceNames(
            "bluetooth_manager_1",
            listOf("bluetooth_manager", "bluetooth_manager_1")
        )
        assertEquals(listOf("bluetooth_manager"), result)
    }

    @Test
    fun `three radios with one selected as primary leaves the other two as secondaries`() {
        val result = NativeAaHandshakeManager.filterSecondaryServiceNames(
            "bluetooth_manager_1",
            listOf("bluetooth_manager", "bluetooth_manager_1", "bluetooth_manager_2")
        )
        assertEquals(listOf("bluetooth_manager", "bluetooth_manager_2"), result)
    }

    @Test
    fun `duplicate service names in the input collapse to one secondary entry`() {
        val result = NativeAaHandshakeManager.filterSecondaryServiceNames(
            "bluetooth_manager",
            listOf("bluetooth_manager", "bluetooth_manager_1", "bluetooth_manager_1")
        )
        assertEquals(listOf("bluetooth_manager_1"), result)
    }

    @Test
    fun `no services reported at all yields no secondaries`() {
        val result = NativeAaHandshakeManager.filterSecondaryServiceNames(
            "bluetooth_manager",
            emptyList()
        )
        assertTrue(result.isEmpty())
    }
}
