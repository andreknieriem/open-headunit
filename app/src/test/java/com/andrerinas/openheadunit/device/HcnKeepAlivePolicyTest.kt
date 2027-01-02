package com.andrerinas.openheadunit.device

import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import com.andrerinas.openheadunit.app.ScreenOffAdminReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class HcnKeepAlivePolicyTest {
    @Test
    fun `offered with either fact, active only with both`() {
        for (service in listOf(false, true)) for (owner in listOf(false, true)) {
            val name = "service=$service owner=$owner"
            assertEquals(name, service || owner, HcnKeepAlivePolicy.offered(service, owner))
            assertEquals(name, service && owner, HcnKeepAlivePolicy.active(service, owner))
        }
    }

    @Test
    fun `a device owner is offered the model but is not active without SourceService`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val settings = DeviceSpecificHeadUnitSettings(context)
        assertFalse(DeviceProfiles.offered(context, settings).any { it.id == "hcn" })

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        shadowOf(dpm).setDeviceOwner(ComponentName(context, ScreenOffAdminReceiver::class.java))

        assertTrue(DeviceProfiles.offered(context, settings).any { it.id == "hcn" })
        assertFalse(HcnKeepAlive.isActive(context))
        assertTrue(HcnKeepAlive.screenOffGrantBlockedRes(context) != 0)
    }

    @Test
    fun `keep-alive is active only with both SourceService and the device owner`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val real = HcnKeepAlive.sourceServiceCheck
        try {
            for (owner in listOf(false, true)) {
                if (owner) shadowOf(dpm).setDeviceOwner(ComponentName(context, ScreenOffAdminReceiver::class.java))
                for (service in listOf(false, true)) {
                    HcnKeepAlive.sourceServiceCheck = { service }
                    assertEquals("service=$service owner=$owner", service && owner, HcnKeepAlive.isActive(context))
                }
            }
        } finally {
            HcnKeepAlive.sourceServiceCheck = real
        }
    }

    @Test
    fun `command keeps the applicationId and namespace split`() {
        assertEquals(
            "adb shell dpm set-device-owner com.andrerinas.headunitrevived/" +
                "com.andrerinas.openheadunit.app.ScreenOffAdminReceiver",
            HcnKeepAlivePolicy.setOwnerCommand("com.andrerinas.headunitrevived", ScreenOffAdminReceiver::class.java.name)
        )
    }
}
