package com.andrerinas.openheadunit.connection.projection

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.andrerinas.openheadunit.connection.usb.DeadUsbEntries
import com.andrerinas.openheadunit.connection.usb.UsbDeviceCompat
import com.andrerinas.openheadunit.utils.AppLog

abstract class AbstractUsbProjectionConnection(
    protected val usbMgr: UsbManager, protected val device: UsbDevice
) : ProjectionConnection {

    @Volatile protected var usbDeviceConnection: UsbDeviceConnection? = null
    protected val stateLock = Any()

    /** Actual bulk OUT endpoint capacity; zero means no endpoint is available. */
    abstract val outMaxPacketSize: Int

    /** The enumeration used by this attempt, even after disconnect has cleared the handle. */
    internal val accessoryDevice: UsbDevice get() = device

    /** Call after a whole round of openDevice returned null. */
    protected fun noteDeadEntry() {
        val listed = try {
            usbMgr.hasPermission(device) && usbMgr.deviceList.containsKey(device.deviceName)
        } catch (_: Throwable) { false }
        if (listed && DeadUsbEntries.mark(device.deviceName)) {
            AppLog.w("UsbConnection: dead entry ${device.deviceName}: listed and permitted, but it does not open")
        }
    }

    fun isDeviceRunning(device: UsbDevice): Boolean {
        synchronized(stateLock) {
            if (!isConnected)
                return false

            return UsbDeviceCompat.getUniqueName(device) == UsbDeviceCompat.getUniqueName(this.device)
        }
    }
}
