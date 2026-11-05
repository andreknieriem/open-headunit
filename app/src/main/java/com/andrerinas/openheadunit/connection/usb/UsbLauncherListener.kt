package com.andrerinas.openheadunit.connection.usb

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.widget.Toast
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.ConnectionPriorityPolicy.Tier
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxPolicy
import com.andrerinas.openheadunit.connection.usb.UsbLauncherManager.Companion.ATTACH_FALLBACK_DELAY_MS
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.ToastUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Listens to USB attachements to ensure projection connections are automatically established.
 */
class UsbLauncherListener(private val manager: UsbLauncherManager) : UsbReceiver.Listener {

    private val service = manager.service

    override fun onUsbAttach(device: UsbDevice) {
        UsbBluetoothControllerNotice.review(service)
        // Android raises its own dialog only now, so a later scan for this path knows it may be up.
        UsbPermissionAsks.stampAttach(device.deviceName)
        if (manager.handleCarPlayBox(device)) return
        if (manager.handleCarPlayNative(device)) return
        if (!UsbDeviceCompat.isConnectable(service, device)) {
            AppLog.i("Ignoring USB device attached in service (${Settings.formatUsbVidPidDisplay(device.vendorId, device.productId)}): ${UsbDeviceCompat.connectableReason(service, device)}")
            return
        }

        val commManager = App.provide(service).commManager

        service.userExitedAA = false
        val selectionRefuses = UsbSelectionPolicy.refusesAutomatic(manager.usbChosen(), UsbUserAsk.ageMs())

        if (UsbDeviceCompat.isInAccessoryMode(device)) {
            // Device already in AOA mode (re-enumerated after UsbAttachedActivity switched it).
            AppLog.i("USB accessory device attached, connecting.")
            service.launchMainActivityIfNeeded("USB accessory attach", defersToAndroid(device), selectionRefuses)
            manager.checkAlreadyConnected(force = true, settingsRestart = manager.pendingSettingsRestart())
        } else {
            // UsbAttachedActivity normally handles normal-mode devices via the manifest filter.
            // If nothing has connected after a delay, the service checks too; the permission
            // policy still defers a device to Android when Android owns its ask.
            val deviceName = UsbDeviceCompat(device).uniqueName

            AppLog.i("Normal USB device attached: $deviceName. Will check auto-connect in ${ATTACH_FALLBACK_DELAY_MS}ms...")

            service.launchMainActivityIfNeeded("USB normal attach ($deviceName)", defersToAndroid(device), selectionRefuses)
            service.serviceScope.launch {
                delay(ATTACH_FALLBACK_DELAY_MS)
                // The manager retains this scan if its own AOA switch is still running.
                // An Activity-owned switch keeps its separate handoff guard.
                if (!commManager.isConnected && !manager.isActivitySwitchInFlight()) {
                    AppLog.i("UsbAttachedActivity didn't handle $deviceName. Trying from service...")
                    manager.checkAlreadyConnected(force = true, settingsRestart = manager.pendingSettingsRestart(),
                        trigger = UsbPlugInPolicy.Trigger.PLUG_IN)
                }
            }
        }
    }

    private fun defersToAndroid(device: UsbDevice): Boolean {
        val usbManager = UsbDeviceCompat.usbManager(service) ?: return false
        val inputs = UsbDeviceCompat.permissionDecisionInputs(
            service, App.provide(service).settings, device, UsbPermissionAskPolicy.Source.AUTOMATIC,
            usbManager.deviceList.values.map { it.deviceName },
        )
        return UsbPermissionAskPolicy.raiseDefersToAndroid(usbManager.hasPermission(device), inputs)
    }

    override fun onUsbDetach(device: UsbDevice) {
        UsbBluetoothControllerNotice.review(service, gone = device)
        manager.noteRecoveryDeviceDetached(device)
        manager.handleCarPlayNativeDetach(device)
        val commManager = App.provide(service).commManager

        if (CarPlayBoxPolicy.isBox(UsbDeviceCompat.describe(device))) {
            val box = service.carPlayBoxManager
            box.stop("unplugged")
            box.onBoxDetached()
        }

        service.userExitedAA = false

        if (commManager.isConnectedToUsbDevice(device)) {
            // Cable physically removed — the USB connection is already dead, so skip the
            // ByeByeRequest send (which would block ~1 s trying to write to a gone device).
            commManager.disconnect(sendByeBye = false, isUserExit = false, endedBy = CommManager.EndCause.DETACHED)
        }
    }

    override fun onUsbAccessoryDetach() {
        val commManager = App.provide(service).commManager

        AppLog.i("USB Accessory detached. This might be a transient state (e.g., 100% battery). Attempting to re-sync...")

        service.userExitedAA = false
        if (commManager.isConnected) {
            commManager.disconnect(sendByeBye = false, isUserExit = false, endedBy = CommManager.EndCause.DETACHED)
        }

        // Wait a bit and check if the device is still there in normal mode
        service.serviceScope.launch {
            delay(1500) // Give the phone/system time to settle its USB state
            AppLog.i("Accessory detach cooldown finished. Checking for re-connection...")
            manager.checkAlreadyConnected(force = true, settingsRestart = manager.pendingSettingsRestart(),
                trigger = UsbPlugInPolicy.Trigger.RECONNECT)
        }
    }

    override fun onUsbRecoveryPermission(token: String, granted: Boolean, device: UsbDevice) {
        manager.onRecoveryPermission(token, granted, device)
    }

    override fun onUsbPermission(granted: Boolean, connect: Boolean, device: UsbDevice) {
        if (manager.handleCarPlayNativePermission(device, granted)) return
        if (CarPlayBoxPolicy.isBox(UsbDeviceCompat.describe(device)) &&
            App.provide(service).settings.carPlayBoxEnabled) {
            if (granted) manager.handleCarPlayBox(device)
            else AppLog.w("CarPlayBox: USB permission denied for ${device.deviceName}")
            return
        }
        if (!UsbDeviceCompat.isConnectable(service, device)) {
            AppLog.i("Ignoring USB permission callback (VID: ${device.vendorId}): ${UsbDeviceCompat.matchReason(device)}")
            return
        }
        val usbManager = UsbDeviceCompat.usbManager(service) ?: return
        val deviceName = UsbDeviceCompat(device).uniqueName
        if (!granted && usbManager.hasPermission(device)) {
            // An older or rebuilt dialog answered after a grant; the permission stands.
            AppLog.i("USB permission: a denial for $deviceName arrived while permission is held; ignoring it")
            return
        }
        val restart = manager.takePermissionOwner(device)
        // Permission is not a new user request for projection. An explicit stop still wins.
        if (granted && manager.cancelledByUser) return
        if (granted) {
            if (restart?.isSettingsRestartCancelled == true) return
            if (restart != null &&
                (!restart.acceptsSettingsRestart(App.provide(service).commManager.connectionState.value) ||
                    SystemClock.elapsedRealtime() >= restart.settingsRestartUntilMs)) {
                // A grant may outlive Save or arrive after another connection has come and
                // gone. Use ordinary admission (including the Settings hold), without
                // renewing Save. Explicit cancellation above still rejects this old grant.
                manager.checkAlreadyConnected(force = true)
                return
            }
            AppLog.i("USB permission granted for $deviceName")
            if (!manager.beginAttempt(Tier.USB, "USB $deviceName", restart)) return
            if (UsbDeviceCompat.isInAccessoryMode(device)) {
                manager.launchAttempt(restart) {
                    manager.connectWithRetry(device, settingsRestart = restart)
                }
            } else {
                val settings = App.provide(service).settings
                val usbMode = UsbAccessoryMode(usbManager)
                manager.launchAttempt(restart, Dispatchers.IO) {
                    if (usbMode.connectAndSwitch(device, settings.useLibusb)) {
                        manager.noteAccessorySwitchRequested()
                        AppLog.i("Successfully requested switch to accessory mode for $deviceName")
                    } else {
                        AppLog.w("USB permission granted but connectAndSwitch failed for $deviceName")
                    }
                }
            }
        } else {
            AppLog.w("USB permission denied for $deviceName")
            ToastUtils.showToast(service, service.getString(R.string.usb_permission_denied), Toast.LENGTH_LONG)
        }
    }
}
