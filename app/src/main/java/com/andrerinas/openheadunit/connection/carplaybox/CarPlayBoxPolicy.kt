package com.andrerinas.openheadunit.connection.carplaybox

import com.andrerinas.openheadunit.connection.usb.UsbDeviceIdentityPolicy.Device
import java.util.Locale

/** Which USB devices are a CarPlay box, and whether an attach may open one. */
object CarPlayBoxPolicy {

    /** A box with no app session resets itself and is back within 18 s; a later attach is a real plug-in. */
    const val REATTACH_AFTER_EXIT_MS = 30_000L
    /** A box that resets itself is off the bus about 3 s; a longer absence is a real unplug. */
    const val RESET_ABSENT_MS = 10_000L
    private const val CARLINKIT_VID = 0x1314
    private const val PID_1520 = 0x1520
    private const val PID_1521 = 0x1521
    private const val CLASS_MISC = 0xEF

    enum class Attach { NotABox, Disabled, AlreadyLive, UserExited, RefusedAaLive, AskPermission, Open }

    /**
     * One bare bulk pair. 1520 comes bare or in the stock FF/F0/00 shape; 1521 comes in the stock
     * shape, or bare when its USB strings explicitly identify it as a "Magic Communication Tec." /
     * "Auto Box" dongle (e.g. Carlinkit CPC200-CCPA, #1442), because an unnamed bare 1521 can pose
     * as an Android Auto phone. A bare 1521 reports interface subclass F0 as well as FF.
     */
    fun isBox(device: Device): Boolean {
        if (device.vendorId != CARLINKIT_VID) return false
        if (device.productId != PID_1520 && device.productId != PID_1521) return false
        val only = device.interfaces.singleOrNull() ?: return false
        if (!only.hasBulkIn || !only.hasBulkOut || only.extraEndpoints != 0) return false
        val stock = device.deviceClass == CLASS_MISC &&
            only.ifaceClass == 0xFF && only.subclass == 0xF0 && only.protocol == 0x00
        val bareShape = device.deviceClass == 0x00 &&
            only.ifaceClass == 0xFF && only.protocol == 0x00 &&
            (only.subclass == 0xFF || only.subclass == 0xF0)
        val bare = bareShape && (device.productId == PID_1520 ||
            com.andrerinas.openheadunit.connection.usb.UsbDeviceIdentityPolicy
                .isMagicAutoBoxNames(device.manufacturerName, device.productName))
        return stock || bare
    }

    fun attach(
        isBox: Boolean,
        enabled: Boolean,
        boxSessionLive: Boolean,
        boxUserExited: Boolean,
        aaSessionLive: Boolean,
        hasPermission: Boolean,
        userRequested: Boolean = false,
    ): Attach = when {
        !isBox -> Attach.NotABox
        !enabled -> Attach.Disabled
        boxSessionLive -> Attach.AlreadyLive
        boxUserExited && !userRequested -> Attach.UserExited
        aaSessionLive -> Attach.RefusedAaLive
        !hasPermission -> Attach.AskPermission
        else -> Attach.Open
    }

    /** Whether a user exit still holds for a box that was off the bus this long. */
    fun exitHolds(absentMs: Long): Boolean = absentMs <= RESET_ABSENT_MS

    enum class HandOff { NotABox, Locked, SettingOff, ConnectOnPlugInOff, ExitStopsEverything, Blacklisted, ServiceRunning, PhoneLeftPlugged, Start }

    /**
     * Whether the attach screen starts the stopped service for a box. A live service hears the attach
     * itself. "Exit stops everything" refuses, or the box's own reset would undo the Exit.
     */
    fun handOff(
        isBox: Boolean,
        unlocked: Boolean,
        enabled: Boolean,
        connectOnPlugIn: Boolean,
        exitStopsEverything: Boolean,
        blacklisted: Boolean,
        serviceRunning: Boolean,
        phoneLeftPlugged: Boolean,
    ): HandOff = when {
        !isBox -> HandOff.NotABox
        !unlocked -> HandOff.Locked
        !enabled -> HandOff.SettingOff
        !connectOnPlugIn -> HandOff.ConnectOnPlugInOff
        exitStopsEverything -> HandOff.ExitStopsEverything
        blacklisted -> HandOff.Blacklisted
        serviceRunning -> HandOff.ServiceRunning
        phoneLeftPlugged -> HandOff.PhoneLeftPlugged
        else -> HandOff.Start
    }

    /** The box reports a phone that never left, so a hand-off after that Exit would reopen CarPlay. */
    fun phoneLeftPlugged(userStop: Boolean, phase: CarPlayBoxLinkSession.Phase?): Boolean =
        userStop && (phase as? CarPlayBoxLinkSession.Phase.Linked)?.phoneConnected == true

    /**
     * No screen for the plug the attach screen handed on, or for the box's own reset after a Back with
     * no phone, which would reopen the screen after every Back.
     */
    fun startsInBackground(handedOff: String?, deviceName: String, userRequested: Boolean, userExitAgeMs: Long?): Boolean =
        !userRequested &&
            (handedOff == deviceName || (userExitAgeMs != null && userExitAgeMs <= REATTACH_AFTER_EXIT_MS))

    enum class RowTap { RaiseScreen, Start, SettingOff }

    /** What a tap on a box row in the USB list does. It never asks for the Android Auto switch. */
    fun rowTap(enabled: Boolean, boxSessionLive: Boolean): RowTap = when {
        boxSessionLive -> RowTap.RaiseScreen
        !enabled -> RowTap.SettingOff
        else -> RowTap.Start
    }

    /** The box id the CarPlayBox log lines carry, as `1314:1520`. */
    fun label(vendorId: Int, productId: Int): String =
        String.format(Locale.US, "%04x:%04x", vendorId, productId)
}
