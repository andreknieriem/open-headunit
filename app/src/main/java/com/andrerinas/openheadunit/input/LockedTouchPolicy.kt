package com.andrerinas.openheadunit.input

import android.view.KeyEvent

/**
 * What a two-finger gesture on a locked unit does, from the "Gestures while locked" and "Night
 * overlay while locked" settings.
 *
 * A gesture can send only a key from [GESTURE_KEYCODES]: next track, previous track, or
 * play/pause. The set is fixed on purpose. The shared action picker also offers calls, app
 * launches, Home and the D-pad, none of which may work on a locked unit, so these gestures do not
 * use it. The view swipes change only what this unit draws and send nothing.
 *
 * The projection screen asks this object and carries out what it answers; the touch itself never
 * goes to the phone. Kept free of Android calls so it can be unit tested (the key codes are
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

        /** Show the night overlay ([overlay] true) or the map; only this unit's screen changes. */
        data class ShowView(val overlay: Boolean) : Outcome()
    }

    /**
     * Whether the projection screen follows two-finger touches at all. Without a setting that gives
     * them a meaning, every touch only gets the "Locked" note.
     *
     * @param mediaKeys     the "Gestures while locked" setting.
     * @param overlaySwipes the "Night overlay while locked" setting.
     */
    fun followsGestures(mediaKeys: Boolean, overlaySwipes: Boolean): Boolean = mediaKeys || overlaySwipes

    /** What [gesture] does; the parameters are the settings of [followsGestures]. */
    fun outcome(gesture: LockedGestureTracker.Gesture, mediaKeys: Boolean, overlaySwipes: Boolean): Outcome =
        when (gesture) {
            LockedGestureTracker.Gesture.NIGHT_OVERLAY ->
                if (overlaySwipes) Outcome.ShowView(overlay = true) else Outcome.None
            LockedGestureTracker.Gesture.MAP ->
                if (overlaySwipes) Outcome.ShowView(overlay = false) else Outcome.None
            LockedGestureTracker.Gesture.NEXT_TRACK -> mediaKey(mediaKeys, KeyEvent.KEYCODE_MEDIA_NEXT)
            LockedGestureTracker.Gesture.PREVIOUS_TRACK -> mediaKey(mediaKeys, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            LockedGestureTracker.Gesture.PLAY_PAUSE -> mediaKey(mediaKeys, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }

    private fun mediaKey(mediaKeys: Boolean, keyCode: Int): Outcome =
        if (mediaKeys) Outcome.MediaKey(keyCode) else Outcome.None
}
