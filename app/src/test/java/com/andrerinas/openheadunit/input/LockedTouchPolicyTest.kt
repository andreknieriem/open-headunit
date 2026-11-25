package com.andrerinas.openheadunit.input

import android.view.KeyEvent
import com.andrerinas.openheadunit.input.LockedGestureTracker.Gesture
import com.andrerinas.openheadunit.input.LockedTouchPolicy.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedTouchPolicyTest {

    private val settings = listOf(false, true)
    private val viewGestures = listOf(Gesture.NIGHT_OVERLAY, Gesture.MAP)
    private val keyGestures = listOf(Gesture.NEXT_TRACK, Gesture.PREVIOUS_TRACK, Gesture.PLAY_PAUSE)

    @Test
    fun `with both settings off no gesture is followed and none does anything`() {
        assertFalse(LockedTouchPolicy.followsGestures(mediaKeys = false, overlaySwipes = false))
        for (gesture in Gesture.values()) {
            assertEquals(gesture.name, Outcome.None, LockedTouchPolicy.outcome(gesture, mediaKeys = false, overlaySwipes = false))
        }
    }

    @Test
    fun `either setting on makes the gestures followed`() {
        assertTrue(LockedTouchPolicy.followsGestures(mediaKeys = true, overlaySwipes = false))
        assertTrue(LockedTouchPolicy.followsGestures(mediaKeys = false, overlaySwipes = true))
        assertTrue(LockedTouchPolicy.followsGestures(mediaKeys = true, overlaySwipes = true))
    }

    @Test
    fun `swipe right is next, swipe left is previous, tap is play or pause`() {
        for (overlaySwipes in settings) {
            assertEquals(Outcome.MediaKey(KeyEvent.KEYCODE_MEDIA_NEXT),
                LockedTouchPolicy.outcome(Gesture.NEXT_TRACK, mediaKeys = true, overlaySwipes = overlaySwipes))
            assertEquals(Outcome.MediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS),
                LockedTouchPolicy.outcome(Gesture.PREVIOUS_TRACK, mediaKeys = true, overlaySwipes = overlaySwipes))
            assertEquals(Outcome.MediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
                LockedTouchPolicy.outcome(Gesture.PLAY_PAUSE, mediaKeys = true, overlaySwipes = overlaySwipes))
        }
    }

    @Test
    fun `with gestures off the media gestures do nothing, even with the overlay swipes on`() {
        for (gesture in keyGestures) {
            assertEquals(gesture.name, Outcome.None, LockedTouchPolicy.outcome(gesture, mediaKeys = false, overlaySwipes = true))
        }
    }

    @Test
    fun `swipe down shows the overlay and swipe up the map, with or without the media gestures`() {
        for (mediaKeys in settings) {
            assertEquals(Outcome.ShowView(overlay = true),
                LockedTouchPolicy.outcome(Gesture.NIGHT_OVERLAY, mediaKeys = mediaKeys, overlaySwipes = true))
            assertEquals(Outcome.ShowView(overlay = false),
                LockedTouchPolicy.outcome(Gesture.MAP, mediaKeys = mediaKeys, overlaySwipes = true))
        }
    }

    @Test
    fun `with the overlay setting off the view swipes do nothing`() {
        for (gesture in viewGestures) {
            assertEquals(gesture.name, Outcome.None, LockedTouchPolicy.outcome(gesture, mediaKeys = true, overlaySwipes = false))
        }
    }

    /** The security property: whatever the gesture and the settings, only these three keys come out. */
    @Test
    fun `no gesture in any setting sends anything but the three media keys`() {
        val expected = setOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        assertEquals(expected, LockedTouchPolicy.GESTURE_KEYCODES)
        for (mediaKeys in settings) for (overlaySwipes in settings) for (gesture in Gesture.values()) {
            val outcome = LockedTouchPolicy.outcome(gesture, mediaKeys, overlaySwipes)
            if (outcome is Outcome.MediaKey) {
                assertTrue("$gesture sends ${outcome.keyCode}", mediaKeys && outcome.keyCode in expected)
            }
            if (gesture in viewGestures) {
                assertFalse("$gesture sends a key", outcome is Outcome.MediaKey)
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
