package com.andrerinas.openheadunit.input

import android.view.KeyEvent
import com.andrerinas.openheadunit.input.LockedGestureTracker.Gesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedTouchPolicyTest {

    @Test
    fun `with the setting off no gesture is followed and none does anything`() {
        assertFalse(LockedTouchPolicy.followsGestures(mediaKeys = false))
        for (gesture in Gesture.values()) {
            assertEquals(gesture.name, LockedTouchPolicy.Outcome.None, LockedTouchPolicy.outcome(gesture, mediaKeys = false))
        }
    }

    @Test
    fun `with the setting on the gestures are followed`() {
        assertTrue(LockedTouchPolicy.followsGestures(mediaKeys = true))
    }

    @Test
    fun `swipe right is next, swipe left is previous, tap is play or pause`() {
        assertEquals(LockedTouchPolicy.Outcome.MediaKey(KeyEvent.KEYCODE_MEDIA_NEXT),
            LockedTouchPolicy.outcome(Gesture.NEXT_TRACK, mediaKeys = true))
        assertEquals(LockedTouchPolicy.Outcome.MediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS),
            LockedTouchPolicy.outcome(Gesture.PREVIOUS_TRACK, mediaKeys = true))
        assertEquals(LockedTouchPolicy.Outcome.MediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
            LockedTouchPolicy.outcome(Gesture.PLAY_PAUSE, mediaKeys = true))
    }

    /** The security property: whatever the gesture and the setting, only these three keys come out. */
    @Test
    fun `no gesture in any setting sends anything but the three media keys`() {
        val expected = setOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        assertEquals(expected, LockedTouchPolicy.GESTURE_KEYCODES)
        for (mediaKeys in listOf(false, true)) for (gesture in Gesture.values()) {
            val outcome = LockedTouchPolicy.outcome(gesture, mediaKeys)
            if (outcome is LockedTouchPolicy.Outcome.MediaKey) {
                assertTrue("$gesture sends ${outcome.keyCode}", outcome.keyCode in expected)
            }
        }
    }

    /** A key the gestures can send but the transport would hold back would be lost without a word. */
    @Test
    fun `every gesture key passes the transport of a locked unit with the setting on`() {
        for (keyCode in LockedTouchPolicy.GESTURE_KEYCODES) {
            assertTrue("$keyCode", LockedInputPolicy.allows(engaged = true, mediaKeys = true, keycode = keyCode))
        }
    }
}
