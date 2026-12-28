package com.andrerinas.openheadunit.connection.usb

import android.app.PendingIntent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxManager
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.*

/** A denied box permission: a tap on the box asks again, a scan of the bus does not. */
class CarPlayBoxUserAskTest {

    private val path = "/dev/bus/usb/001/012"

    private fun endpoint(dir: Int): UsbEndpoint = mock(UsbEndpoint::class.java).also {
        `when`(it.type).thenReturn(UsbConstants.USB_ENDPOINT_XFER_BULK)
        `when`(it.direction).thenReturn(dir)
    }

    private fun box(): UsbDevice {
        val eps = listOf(endpoint(UsbConstants.USB_DIR_IN), endpoint(UsbConstants.USB_DIR_OUT))
        val iface = mock(UsbInterface::class.java)
        `when`(iface.interfaceClass).thenReturn(0xFF)
        `when`(iface.interfaceSubclass).thenReturn(0xFF)
        `when`(iface.endpointCount).thenReturn(2)
        `when`(iface.getEndpoint(anyInt())).thenAnswer { eps[it.getArgument(0)] }
        val device = mock(UsbDevice::class.java)
        `when`(device.deviceName).thenReturn(path)
        `when`(device.vendorId).thenReturn(0x1314)
        `when`(device.productId).thenReturn(0x1520)
        `when`(device.interfaceCount).thenReturn(1)
        `when`(device.getInterface(0)).thenReturn(iface)
        return device
    }

    /** How many system dialogs open when the box is handled 9 s after an ask the user denied. */
    private fun dialogsAfterDenial(userRequested: Boolean): Int =
        mockStatic(android.os.SystemClock::class.java).use { clock ->
            clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenReturn(10_000L)
            mockStatic(androidx.appcompat.app.AppCompatDelegate::class.java).use {
                mockStatic(PendingIntent::class.java, RETURNS_MOCKS).use {
                    mockStatic(android.net.Uri::class.java).use {
                        mockConstruction(android.content.Intent::class.java).use { countDialogs(userRequested) }
                    }
                }
            }
        }

    private fun countDialogs(userRequested: Boolean): Int {
        val old = AppLog.LOGGER
        AppLog.LOGGER = object : AppLog.Logger {
            override fun println(priority: Int, tag: String, msg: String) = Unit
        }
        val device = box()
        val usb = mock(UsbManager::class.java)
        `when`(usb.deviceList).thenReturn(hashMapOf(path to device))
        val service = mock(AapService::class.java)
        val app = mock(App::class.java)
        val component = mock(AppComponent::class.java)
        val settings = mock(Settings::class.java)
        val comm = mock(CommManager::class.java)
        val boxManager = mock(CarPlayBoxManager::class.java)
        `when`(settings.carPlayBoxEnabled).thenReturn(true)
        `when`(component.settings).thenReturn(settings)
        `when`(component.commManager).thenReturn(comm)
        `when`(comm.connectionState).thenReturn(MutableStateFlow(CommManager.ConnectionState.Disconnected()))
        `when`(service.applicationContext).thenReturn(app)
        `when`(service.getSystemService(android.content.Context.USB_SERVICE)).thenReturn(usb)
        `when`(service.carPlayBoxManager).thenReturn(boxManager)
        App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
        UsbPermissionAsks.resetForTest()
        UsbPermissionAsks.tryMark(path, listOf(path), "denied", nowMs = UsbPermissionAsks.nowMs() - 9_000)
        UsbPermissionAsks.answered(path, "denied", granted = false)
        try {
            UsbLauncherManager(service).handleCarPlayBox(device, userRequested)
            return mockingDetails(usb).invocations.count { it.method.name == "requestPermission" }
        } finally {
            UsbPermissionAsks.resetForTest()
            AppLog.LOGGER = old
        }
    }

    @Test
    fun `a tap on the box asks again after a denial`() = assertEquals(1, dialogsAfterDenial(userRequested = true))

    @Test
    fun `a bus scan stays quiet after a denial`() = assertEquals(0, dialogsAfterDenial(userRequested = false))
}
