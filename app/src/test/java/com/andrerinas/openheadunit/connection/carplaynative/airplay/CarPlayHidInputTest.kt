package com.andrerinas.openheadunit.connection.carplaynative.airplay

import android.view.KeyEvent
import com.andrerinas.openheadunit.input.InputAction
import com.andrerinas.openheadunit.input.MediaKeyRoutingPolicy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarPlayHidInputTest {

    @Test
    fun `media and Siri keys produce MEDIA_UID 1-byte press and release reports`() {
        val nextDown = CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_MEDIA_NEXT, true)!!
        assertEquals(HidDevices.MEDIA_UID, nextDown.uid)
        assertArrayEquals(byteArrayOf(0x04), nextDown.bytes)

        val nextUp = CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_MEDIA_NEXT, false)!!
        assertEquals(HidDevices.MEDIA_UID, nextUp.uid)
        assertArrayEquals(byteArrayOf(0x00), nextUp.bytes)

        val siriDown = CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_VOICE_ASSIST, true)!!
        assertEquals(HidDevices.MEDIA_UID, siriDown.uid)
        assertArrayEquals(byteArrayOf(0x06), siriDown.bytes)
    }

    @Test
    fun `telephony keys produce TELEPHONY_UID reports`() {
        val callDown = CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_CALL, true)!!
        assertEquals(HidDevices.TELEPHONY_UID, callDown.uid)
        assertArrayEquals(byteArrayOf(0x01), callDown.bytes)

        val endDown = CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_ENDCALL, true)!!
        assertEquals(HidDevices.TELEPHONY_UID, endDown.uid)
        assertArrayEquals(byteArrayOf(0x03), endDown.bytes)
    }

    @Test
    fun `dpad, select, and rotary keys produce KNOB_UID 4-byte reports`() {
        val select = CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_DPAD_CENTER, true)!!
        assertEquals(HidDevices.KNOB_UID, select.uid)
        assertArrayEquals(byteArrayOf(0x01, 0, 0, 0), select.bytes)

        val right = CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_DPAD_RIGHT, true)!!
        assertEquals(HidDevices.KNOB_UID, right.uid)
        assertArrayEquals(byteArrayOf(0, 1, 0, 0), right.bytes)

        val cw = CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_NAVIGATE_NEXT, true)!!
        assertEquals(HidDevices.KNOB_UID, cw.uid)
        assertArrayEquals(byteArrayOf(0, 0, 0, 1), cw.bytes)
    }

    @Test
    fun `volume, back, and NEVER-routed media keys return null so firmware keeps them`() {
        assertNull(CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_VOLUME_UP, true))
        assertNull(CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_BACK, true))
        assertNull(
            CarPlayHidInput.reportForKey(
                KeyEvent.KEYCODE_MEDIA_NEXT,
                true,
                MediaKeyRoutingPolicy.Mode.NEVER,
            )
        )
        assertNull(
            CarPlayHidInput.reportForKey(
                KeyEvent.KEYCODE_MEDIA_NEXT,
                true,
                MediaKeyRoutingPolicy.Mode.AUTO,
                btMediaLinkActive = true,
            )
        )
    }

    @Test
    fun `a wheel key bound in Keymap sends its bound media report`() {
        val bindings = mapOf(265 to (InputAction.AaKey(KeyEvent.KEYCODE_MEDIA_NEXT) as InputAction))
        val down = CarPlayHidInput.reportForKey(265, true, bindings = bindings)!!
        assertEquals(HidDevices.MEDIA_UID, down.uid)
        assertArrayEquals(byteArrayOf(0x04), down.bytes)
    }

    @Test
    fun `an ignored key sends no report`() {
        val bindings = mapOf(KeyEvent.KEYCODE_MEDIA_NEXT to (InputAction.Ignore as InputAction))
        assertNull(CarPlayHidInput.reportForKey(KeyEvent.KEYCODE_MEDIA_NEXT, true, bindings = bindings))
    }
}
