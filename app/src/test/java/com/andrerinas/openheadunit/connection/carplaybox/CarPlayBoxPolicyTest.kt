package com.andrerinas.openheadunit.connection.carplaybox

import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxPolicy.Attach
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxPolicy.HandOff
import com.andrerinas.openheadunit.connection.usb.UsbDeviceFixtures
import com.andrerinas.openheadunit.connection.usb.UsbDeviceIdentityPolicy
import com.andrerinas.openheadunit.connection.usb.UsbDeviceIdentityPolicy.Device
import com.andrerinas.openheadunit.connection.usb.UsbDeviceIdentityPolicy.Interface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayBoxPolicyTest {

    @Test
    fun `the accepted box shapes`() {
        assertTrue(CarPlayBoxPolicy.isBox(UsbDeviceFixtures.carlinkitCcpm))
        assertTrue(CarPlayBoxPolicy.isBox(UsbDeviceFixtures.boxStock1520))
        assertTrue(CarPlayBoxPolicy.isBox(UsbDeviceFixtures.boxStock1521))
        val bare1521AutoBox = UsbDeviceFixtures.box1521Bare.copy(
            manufacturerName = "Magic Communication Tec.",
            productName = "Auto Box",
        )
        assertTrue(CarPlayBoxPolicy.isBox(bare1521AutoBox))
        val bare1521AutoBoxF0 = bare1521AutoBox.copy(
            interfaces = listOf(Interface(0xFF, 0xF0, 0x00, hasBulkIn = true, hasBulkOut = true)),
        )
        assertTrue(CarPlayBoxPolicy.isBox(bare1521AutoBoxF0))
    }

    @Test
    fun `shapes that are not a box`() {
        assertFalse(CarPlayBoxPolicy.isBox(UsbDeviceFixtures.box1521Bare))
        val bare1521F0Unnamed = UsbDeviceFixtures.box1521Bare.copy(
            interfaces = listOf(Interface(0xFF, 0xF0, 0x00, hasBulkIn = true, hasBulkOut = true)),
        )
        assertFalse(CarPlayBoxPolicy.isBox(bare1521F0Unnamed))
        assertFalse(CarPlayBoxPolicy.isBox(UsbDeviceFixtures.carlinkitCcpa))
        assertFalse(CarPlayBoxPolicy.isBox(UsbDeviceFixtures.phoneAccessory))
        assertFalse(CarPlayBoxPolicy.isBox(UsbDeviceFixtures.phoneMtp))
        val pixel = Device(0x18D1, 0x4EE1, 0, listOf(UsbDeviceFixtures.vendorClass(null)))
        assertFalse(CarPlayBoxPolicy.isBox(pixel))
        val apple = Device(0x05AC, 0x12A8, 0, listOf(Interface(0xFF, 0xFD, 0x01, hasBulkIn = true, hasBulkOut = true)))
        assertFalse(CarPlayBoxPolicy.isBox(apple))
        val mtpExtra = Device(0x1314, 0x1520, 0, listOf(Interface(0xFF, 0xFF, 0x00, "MTP", true, true, extraEndpoints = 1)))
        assertFalse(CarPlayBoxPolicy.isBox(mtpExtra))
        val two = UsbDeviceFixtures.boxStock1520.copy(
            interfaces = UsbDeviceFixtures.boxStock1520.interfaces + UsbDeviceFixtures.boxStock1520.interfaces,
        )
        assertFalse(CarPlayBoxPolicy.isBox(two))
    }

    private fun attach(
        isBox: Boolean = true, enabled: Boolean = true, live: Boolean = false,
        exited: Boolean = false, aa: Boolean = false, permission: Boolean = true,
    ) = CarPlayBoxPolicy.attach(isBox, enabled, live, exited, aa, permission)

    @Test
    fun `attach verdicts in order`() {
        assertEquals(Attach.NotABox, attach(isBox = false, enabled = false))
        assertEquals(Attach.Disabled, attach(enabled = false, live = true))
        assertEquals(Attach.AlreadyLive, attach(live = true, exited = true, aa = true))
        assertEquals(Attach.UserExited, attach(exited = true, aa = true))
        assertEquals(Attach.RefusedAaLive, attach(aa = true, permission = false))
        assertEquals(Attach.AskPermission, attach(permission = false))
        assertEquals(Attach.Open, attach())
    }

    @Test
    fun `a live session wins over permission and the exit latch wins over permission`() {
        assertEquals(Attach.AlreadyLive, attach(live = true, permission = true))
        assertEquals(Attach.UserExited, attach(exited = true, permission = true))
    }

    @Test
    fun `the Android Auto identity verdicts are unchanged`() {
        val ccpm = UsbDeviceIdentityPolicy.evaluate(UsbDeviceFixtures.carlinkitCcpm)
        assertFalse(ccpm.accepted)
        assertEquals("Carlinkit box on its own protocol (bare bulk pair), not a phone", ccpm.reason)
        for (box in listOf(UsbDeviceFixtures.boxStock1520, UsbDeviceFixtures.boxStock1521)) {
            val v = UsbDeviceIdentityPolicy.evaluate(box)
            assertFalse(v.accepted)
            assertEquals("no Android interface", v.reason)
        }
        assertTrue(UsbDeviceIdentityPolicy.evaluate(UsbDeviceFixtures.box1521Bare).accepted)
        val bare1521AutoBox = UsbDeviceFixtures.box1521Bare.copy(
            manufacturerName = "Magic Communication Tec.",
            productName = "Auto Box",
        )
        val ccpaBare = UsbDeviceIdentityPolicy.evaluate(bare1521AutoBox)
        assertFalse(ccpaBare.accepted)
        assertEquals("Carlinkit box on its own protocol (bare bulk pair), not a phone", ccpaBare.reason)
    }

    @Test
    fun `an exit holds through an absence as short as the box's own reset`() {
        assertTrue(CarPlayBoxPolicy.exitHolds(0))
        assertTrue(CarPlayBoxPolicy.exitHolds(CarPlayBoxPolicy.RESET_ABSENT_MS))
        assertFalse(CarPlayBoxPolicy.exitHolds(CarPlayBoxPolicy.RESET_ABSENT_MS + 1))
    }

    @Test
    fun `the box label is bare lowercase hex`() {
        assertEquals("1314:1520", CarPlayBoxPolicy.label(0x1314, 0x1520))
        assertEquals("1314:1521", CarPlayBoxPolicy.label(0x1314, 0x1521))
        assertEquals("0abc:00ef", CarPlayBoxPolicy.label(0x0ABC, 0x00EF))
    }

    @Test
    fun `a tap on a box row raises a live screen, starts a closed box, and never asks for the Android Auto switch`() {
        assertEquals(CarPlayBoxPolicy.RowTap.RaiseScreen, CarPlayBoxPolicy.rowTap(enabled = true, boxSessionLive = true))
        assertEquals(CarPlayBoxPolicy.RowTap.RaiseScreen, CarPlayBoxPolicy.rowTap(enabled = false, boxSessionLive = true))
        assertEquals(CarPlayBoxPolicy.RowTap.Start, CarPlayBoxPolicy.rowTap(enabled = true, boxSessionLive = false))
        assertEquals(CarPlayBoxPolicy.RowTap.SettingOff, CarPlayBoxPolicy.rowTap(enabled = false, boxSessionLive = false))
    }

    @Test
    fun `a user tap opens the box after a user exit, an automatic attach does not`() {
        assertEquals(Attach.UserExited, CarPlayBoxPolicy.attach(true, true, false, true, false, true))
        assertEquals(Attach.Open, CarPlayBoxPolicy.attach(true, true, false, true, false, true, userRequested = true))
        assertEquals(Attach.AlreadyLive, CarPlayBoxPolicy.attach(true, true, true, true, false, true, userRequested = true))
        assertEquals(Attach.RefusedAaLive, CarPlayBoxPolicy.attach(true, true, false, true, true, true, userRequested = true))
        assertEquals(Attach.Disabled, CarPlayBoxPolicy.attach(true, false, false, true, false, true, userRequested = true))
    }

    private fun handOff(
        isBox: Boolean = true, unlocked: Boolean = true, enabled: Boolean = true,
        connectOnPlugIn: Boolean = true, exitStopsEverything: Boolean = false,
        blacklisted: Boolean = false, serviceRunning: Boolean = false, phoneLeft: Boolean = false,
    ) = CarPlayBoxPolicy.handOff(
        isBox, unlocked, enabled, connectOnPlugIn, exitStopsEverything, blacklisted, serviceRunning, phoneLeft,
    )

    @Test
    fun `the attach screen hands a box to a stopped service only when every gate is open`() {
        assertEquals(HandOff.Start, handOff())
        assertEquals(HandOff.NotABox, handOff(isBox = false))
        assertEquals(HandOff.Locked, handOff(unlocked = false))
        assertEquals(HandOff.SettingOff, handOff(enabled = false))
        assertEquals(HandOff.ConnectOnPlugInOff, handOff(connectOnPlugIn = false))
        assertEquals(HandOff.ExitStopsEverything, handOff(exitStopsEverything = true))
        assertEquals(HandOff.Blacklisted, handOff(blacklisted = true))
        assertEquals(HandOff.ServiceRunning, handOff(serviceRunning = true))
    }

    @Test
    fun `only the handed off box starts in the background and a user request never does`() {
        val name = "/dev/bus/usb/001/005"
        assertTrue(CarPlayBoxPolicy.startsInBackground(name, name, userRequested = false, userExitAgeMs = null))
        assertFalse(CarPlayBoxPolicy.startsInBackground(name, "/dev/bus/usb/001/006", false, null))
        assertFalse(CarPlayBoxPolicy.startsInBackground(null, name, userRequested = false, userExitAgeMs = null))
        assertFalse(CarPlayBoxPolicy.startsInBackground(name, name, userRequested = true, userExitAgeMs = null))
    }

    @Test
    fun `a re-attach soon after a Back with no phone starts in the background`() {
        val name = "/dev/bus/usb/001/008"
        fun quiet(age: Long?, userRequested: Boolean = false) =
            CarPlayBoxPolicy.startsInBackground(null, name, userRequested, age)
        assertTrue(quiet(0L))
        assertTrue(quiet(18_000L))
        assertTrue(quiet(CarPlayBoxPolicy.REATTACH_AFTER_EXIT_MS))
        assertFalse(quiet(CarPlayBoxPolicy.REATTACH_AFTER_EXIT_MS + 1))
        assertFalse(quiet(null))
        assertFalse(quiet(18_000L, userRequested = true))
    }

    @Test
    fun `no hand off after an Exit that left the phone in the box`() {
        assertEquals(HandOff.PhoneLeftPlugged, handOff(phoneLeft = true))
    }

    @Test
    fun `only a user stop with a phone connected leaves the phone plugged`() {
        val connected = CarPlayBoxLinkSession.Phase.Linked(true)
        assertTrue(CarPlayBoxPolicy.phoneLeftPlugged(userStop = true, phase = connected))
        assertFalse(CarPlayBoxPolicy.phoneLeftPlugged(userStop = false, phase = connected))
        assertFalse(CarPlayBoxPolicy.phoneLeftPlugged(true, CarPlayBoxLinkSession.Phase.Linked(false)))
        assertFalse(CarPlayBoxPolicy.phoneLeftPlugged(true, CarPlayBoxLinkSession.Phase.Opening))
        assertFalse(CarPlayBoxPolicy.phoneLeftPlugged(true, CarPlayBoxLinkSession.Phase.Ended("unplugged")))
        assertFalse(CarPlayBoxPolicy.phoneLeftPlugged(true, null))
    }
}
