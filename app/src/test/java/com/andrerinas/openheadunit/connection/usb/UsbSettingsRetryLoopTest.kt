package com.andrerinas.openheadunit.connection.usb

import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.ConnectionPriorityPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class UsbSettingsRetryLoopTest {
    @Test fun `four physical open failures retain Save but an unrelated terminal stops the loop`() = runTest {
        mockStatic(android.os.SystemClock::class.java).use {
        mockStatic(androidx.appcompat.app.AppCompatDelegate::class.java).use {
            for (scenario in listOf("own", "unrelated", "gone", "reenumerated", "different-device", "normal-mode", "blacklisted", "expired")) {
                val service = mock(AapService::class.java)
                val app = mock(App::class.java)
                val component = mock(AppComponent::class.java)
                val comm = mock(CommManager::class.java)
                `when`(service.applicationContext).thenReturn(app)
                App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
                `when`(component.commManager).thenReturn(comm)
                val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART, settingsRestartUntilMs = if (scenario == "expired") 0 else Long.MAX_VALUE)
                val states = MutableStateFlow<CommManager.ConnectionState>(saved)
                `when`(comm.connectionState).thenReturn(states)
                val device = mock(android.hardware.usb.UsbDevice::class.java)
                `when`(device.deviceName).thenReturn("usb-1")
                `when`(device.vendorId).thenReturn(0x18d1)
                `when`(device.productId).thenReturn(0x2d00)
                val prefs = mock(android.content.SharedPreferences::class.java)
                `when`(service.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs)
                val usb = mock(android.hardware.usb.UsbManager::class.java)
                `when`(service.getSystemService(android.content.Context.USB_SERVICE)).thenReturn(usb)
                `when`(usb.deviceList).thenReturn(hashMapOf("usb-1" to device))
                `when`(usb.hasPermission(device)).thenReturn(true)
                val fresh = mock(android.hardware.usb.UsbDevice::class.java)
                `when`(fresh.deviceName).thenReturn(if (scenario == "different-device") "usb-1" else "usb-2")
                if (scenario == "different-device") `when`(fresh.vendorId).thenReturn(1)
                `when`(fresh.vendorId).thenReturn(if (scenario == "different-device") 1 else 0x18d1)
                `when`(fresh.productId).thenReturn(if (scenario == "normal-mode") 0x4ee7 else 0x2d00)
                `when`(usb.hasPermission(fresh)).thenReturn(true)
                val opened = mutableListOf<android.hardware.usb.UsbDevice>()
                for (candidate in listOf(device, fresh)) {
                    doAnswer {
                        states.value = CommManager.ConnectionState.Connecting
                        opened += candidate
                        if (scenario == "gone") `when`(usb.deviceList).thenReturn(hashMapOf())
                        if (scenario in listOf("reenumerated", "different-device", "normal-mode", "blacklisted")) {
                            `when`(usb.deviceList).thenReturn(hashMapOf("usb-2" to fresh))
                            `when`(usb.hasPermission(device)).thenReturn(false)
                            if (scenario == "blacklisted") `when`(prefs.getStringSet(anyString(), isNull()))
                                .thenReturn(setOf("vidpid:18d1:2d00"))
                        }
                        states.value = CommManager.ConnectionState.Disconnected(
                            settingsRetryOwner = if (scenario == "unrelated") null else saved)
                        Unit
                    }.`when`(comm).connect(candidate, ConnectionPriorityPolicy.Tier.USB, saved)
                }
                UsbLauncherManager(service).connectWithRetry(device, settingsRestart = saved)
                val expected = when (scenario) { "expired" -> 0; "gone", "unrelated", "different-device", "normal-mode", "blacklisted" -> 1; else -> 4 }
                assertEquals(scenario, expected, opened.size)
                if (scenario == "reenumerated") assertTrue(opened.drop(1).all { it === fresh })
            }
        }
        }
    }

    @Test fun `normal USB retry follows re-enumeration and stops when device disappears`() = runTest {
        mockStatic(android.os.SystemClock::class.java).use {
        mockStatic(androidx.appcompat.app.AppCompatDelegate::class.java).use {
            for (scenario in listOf("gone", "reenumerated", "reenumerated-no-perm")) {
                val service = mock(AapService::class.java)
                val app = mock(App::class.java)
                val component = mock(AppComponent::class.java)
                val comm = mock(CommManager::class.java)
                `when`(service.applicationContext).thenReturn(app)
                App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
                `when`(component.commManager).thenReturn(comm)
                val states = MutableStateFlow<CommManager.ConnectionState>(CommManager.ConnectionState.Disconnected())
                `when`(comm.connectionState).thenReturn(states)
                val device = mock(android.hardware.usb.UsbDevice::class.java)
                `when`(device.deviceName).thenReturn("usb-1")
                `when`(device.vendorId).thenReturn(0x18d1)
                `when`(device.productId).thenReturn(0x2d00)
                val prefs = mock(android.content.SharedPreferences::class.java)
                `when`(service.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs)
                val usb = mock(android.hardware.usb.UsbManager::class.java)
                `when`(service.getSystemService(android.content.Context.USB_SERVICE)).thenReturn(usb)
                `when`(usb.deviceList).thenReturn(hashMapOf("usb-1" to device))
                `when`(usb.hasPermission(device)).thenReturn(true)
                val fresh = mock(android.hardware.usb.UsbDevice::class.java)
                `when`(fresh.deviceName).thenReturn("usb-2")
                `when`(fresh.vendorId).thenReturn(0x18d1)
                `when`(fresh.productId).thenReturn(0x2d00)
                `when`(usb.hasPermission(fresh)).thenReturn(scenario == "reenumerated")
                val opened = mutableListOf<android.hardware.usb.UsbDevice>()
                for (candidate in listOf(device, fresh)) {
                    doAnswer {
                        states.value = CommManager.ConnectionState.Connecting
                        opened += candidate
                        if (scenario == "gone") `when`(usb.deviceList).thenReturn(hashMapOf())
                        else `when`(usb.deviceList).thenReturn(hashMapOf("usb-2" to fresh))
                        states.value = CommManager.ConnectionState.Disconnected()
                        Unit
                    }.`when`(comm).connect(candidate, ConnectionPriorityPolicy.Tier.USB, null)
                }
                UsbLauncherManager(service).connectWithRetry(device, settingsRestart = null)
                val expected = if (scenario == "reenumerated") 4 else 1
                assertEquals(scenario, expected, opened.size)
                if (scenario == "reenumerated") assertTrue(opened.drop(1).all { it === fresh })
            }
        }
        }
    }

    @Test fun `a dead entry loses the retry to a live one`() = runTest {
        mockStatic(android.os.SystemClock::class.java).use {
        mockStatic(androidx.appcompat.app.AppCompatDelegate::class.java).use {
            for (save in listOf(false, true)) for (live in listOf(0x2d00, 0x4ee1)) {
                DeadUsbEntries.reset()
                val service = mock(AapService::class.java)
                val app = mock(App::class.java)
                val component = mock(AppComponent::class.java)
                val comm = mock(CommManager::class.java)
                val settings = mock(com.andrerinas.openheadunit.utils.Settings::class.java)
                `when`(service.applicationContext).thenReturn(app)
                App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
                `when`(component.commManager).thenReturn(comm)
                `when`(component.settings).thenReturn(settings)
                `when`(settings.showsUsb()).thenReturn(true)
                `when`(comm.usbRecheckOwner()).thenReturn(Any())
                val saved = if (!save) null else CommManager.ConnectionState.Disconnected(
                    reason = CommManager.DisconnectReason.SETTINGS_RESTART, settingsRestartUntilMs = Long.MAX_VALUE)
                val states = MutableStateFlow<CommManager.ConnectionState>(saved ?: CommManager.ConnectionState.Disconnected())
                `when`(comm.connectionState).thenReturn(states)
                val usb = mock(android.hardware.usb.UsbManager::class.java)
                `when`(service.getSystemService(android.content.Context.USB_SERVICE)).thenReturn(usb)
                `when`(service.getSharedPreferences(anyString(), anyInt()))
                    .thenReturn(mock(android.content.SharedPreferences::class.java))
                val (ghost, other) = listOf("usb-1" to 0x2d00, "usb-2" to live).map { (path, pid) ->
                    mock(android.hardware.usb.UsbDevice::class.java).also {
                        `when`(it.deviceName).thenReturn(path)
                        `when`(it.vendorId).thenReturn(0x18d1)
                        `when`(it.productId).thenReturn(pid)
                        `when`(it.manufacturerName).thenReturn("Maker")
                        `when`(it.productName).thenReturn("Dongle")
                        // A debugging interface, so the normal-mode identity counts as an Android device.
                        val adb = mock(android.hardware.usb.UsbInterface::class.java)
                        `when`(adb.interfaceClass).thenReturn(255)
                        `when`(adb.interfaceSubclass).thenReturn(66)
                        `when`(adb.interfaceProtocol).thenReturn(1)
                        `when`(it.interfaceCount).thenReturn(1)
                        `when`(it.getInterface(0)).thenReturn(adb)
                        `when`(usb.hasPermission(it)).thenReturn(true)
                    }
                }
                `when`(usb.deviceList).thenReturn(hashMapOf("usb-1" to ghost, "usb-2" to other))
                val opened = mutableListOf<android.hardware.usb.UsbDevice>()
                for (candidate in listOf(ghost, other)) {
                    doAnswer {
                        opened += candidate
                        if (candidate === ghost) DeadUsbEntries.mark("usb-1")
                        states.value = CommManager.ConnectionState.Disconnected(settingsRetryOwner = saved)
                        Unit
                    }.`when`(comm).connect(candidate, ConnectionPriorityPolicy.Tier.USB, saved)
                }
                val manager = UsbLauncherManager(service)
                manager.describeEntry = {
                    DeadUsbEntryPolicy.Entry(it.deviceName, it.productId == 0x2d00, "maker dongle")
                }
                manager.setSwitchingToProjection(true)
                // A Save picks its entry before the first open, so the ghost is already known.
                if (save) DeadUsbEntries.mark("usb-1")
                manager.connectWithRetry(ghost, settingsRestart = saved)
                val queued = UsbLauncherManager::class.java.getDeclaredField("pendingCheck")
                    .apply { isAccessible = true }.get(manager)
                val name = "save=$save live=$live"
                if (live == 0x2d00) {
                    assertTrue(name, opened.drop(if (save) 0 else 1).all { it === other })
                    assertEquals(name, 4, opened.size)
                } else {
                    assertEquals(name, if (save) 0 else 1, opened.size)
                    assertNotNull(name, queued)
                }
            }
            DeadUsbEntries.reset()
        }
        }
    }
}
