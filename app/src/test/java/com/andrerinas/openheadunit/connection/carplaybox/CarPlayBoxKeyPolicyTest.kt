package com.andrerinas.openheadunit.connection.carplaybox

import android.view.KeyEvent
import com.andrerinas.openheadunit.input.InputAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayBoxKeyPolicyTest {

    @Test fun mediaKeysSendTheirBoxCommandOnPressOnly() {
        assertEquals(204, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_MEDIA_NEXT, true))
        assertEquals(205, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_MEDIA_PREVIOUS, true))
        assertEquals(203, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true))
        assertEquals(201, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_MEDIA_PLAY, true))
        assertEquals(202, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_MEDIA_PAUSE, true))
        assertNull(CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_MEDIA_NEXT, false))
    }

    @Test fun selectSendsDownAndUp() {
        assertEquals(104, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_DPAD_CENTER, true))
        assertEquals(105, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_DPAD_CENTER, false))
    }

    @Test fun navigationCallAndSiriKeysMap() {
        assertEquals(100, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_DPAD_LEFT, true))
        assertEquals(101, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_DPAD_RIGHT, true))
        assertEquals(113, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_DPAD_UP, true))
        assertEquals(114, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_DPAD_DOWN, true))
        assertEquals(200, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_HOME, true))
        assertEquals(300, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_CALL, true))
        assertEquals(301, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_ENDCALL, true))
        assertEquals(5, CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_VOICE_ASSIST, true))
    }

    @Test fun aKeyTheBoxHasNoButtonForSendsNothing() {
        assertNull(CarPlayBoxKeyPolicy.commandFor(KeyEvent.KEYCODE_VOLUME_UP, true))
        assertNull(CarPlayBoxKeyPolicy.commandFor(265, true))
    }

    @Test fun theScreenTakesBoundAndBoxKeysButNotBackOrAFreeVolumeKey() {
        val bindings = mapOf(265 to (InputAction.AaKey(KeyEvent.KEYCODE_MEDIA_NEXT) as InputAction))
        assertTrue(CarPlayBoxKeyPolicy.screenTakes(265, bindings))
        assertTrue(CarPlayBoxKeyPolicy.screenTakes(KeyEvent.KEYCODE_MEDIA_NEXT, emptyMap()))
        assertFalse(CarPlayBoxKeyPolicy.screenTakes(KeyEvent.KEYCODE_BACK, emptyMap()))
        assertFalse(CarPlayBoxKeyPolicy.screenTakes(KeyEvent.KEYCODE_VOLUME_UP, emptyMap()))
    }
}
