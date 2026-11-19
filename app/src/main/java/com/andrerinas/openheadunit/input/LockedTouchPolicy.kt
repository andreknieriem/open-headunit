package com.andrerinas.openheadunit.input

import android.view.KeyEvent

/**
 * What a two-finger gesture on a locked unit does, from the "Gestures while locked" setting.
 *
 * The answer can only be a key from [GESTURE_KEYCODES]: next track, previous track, or play/pause.
 * The set is fixed on purpose. The shared action picker also offers calls, app launches, Home and
 * the D-pad, none of which may work on a locked unit, so these gestures do not use it.
 *
 * The projection screen asks this object and sends what it answers; the touch itself never goes
 * to the phone. Kept free of Android calls so it can be unit tested (the key codes are
 * compile-time constants).
 */
internal object LockedTouchPolicy {

    /** Every key a locked-unit gesture can send. */
    val GESTURE_KEYCODES: Set<Int> = setOf(
        KeyEvent.KEYCODE_MEDIA_NEXT,
        KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
    )

    sealed class Outcome {
        /** Nothing happens; the touch is still held back. */
        object None : Outcome()

        /** Send this media key to the phone and name it in a short note. */
        data class MediaKey(val keyCode: Int) : Outcome()
    }

    /**
     * Whether the projection screen follows two-finger touches at all. Without a setting that gives
     * them a meaning, every touch only gets the "Locked" note.
     *
     * @param mediaKeys the "Gestures while locked" setting.
     */
    fun followsGestures(mediaKeys: Boolean): Boolean = mediaKeys

    /** What [gesture] does. @param mediaKeys the "Gestures while locked" setting. */
    fun outcome(gesture: LockedGestureTracker.Gesture, mediaKeys: Boolean): Outcome {
        if (!mediaKeys) return Outcome.None
        return Outcome.MediaKey(
            when (gesture) {
                LockedGestureTracker.Gesture.NEXT_TRACK -> KeyEvent.KEYCODE_MEDIA_NEXT
                LockedGestureTracker.Gesture.PREVIOUS_TRACK -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                LockedGestureTracker.Gesture.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
        )
    }
}
