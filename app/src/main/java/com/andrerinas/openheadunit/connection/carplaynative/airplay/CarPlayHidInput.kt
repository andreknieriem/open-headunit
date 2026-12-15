package com.andrerinas.openheadunit.connection.carplaynative.airplay

import android.view.KeyEvent
import com.andrerinas.openheadunit.input.InputAction
import com.andrerinas.openheadunit.input.KeyBindingPolicy
import com.andrerinas.openheadunit.input.MediaKeyRoutingPolicy
import com.andrerinas.openheadunit.input.ProjectionKeyPolicy

/**
 * Maps Android hardware / steering-wheel key events to the CarPlay HID reports declared in [HidDevices]:
 * - [HidDevices.MEDIA_UID] (1-byte array): Play, Pause, Play/Pause, Next, Previous, Voice/Siri
 * - [HidDevices.TELEPHONY_UID] (1-byte array): Answer/Hook, End Call, Phone Mute
 * - [HidDevices.KNOB_UID] (4-byte report `[buttons, x, y, wheel]`): Select, Home, D-Pad, Rotary
 */
object CarPlayHidInput {

    data class Report(val uid: Long, val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Report) return false
            return uid == other.uid && bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int = 31 * uid.hashCode() + bytes.contentHashCode()
    }

    /**
     * Converts [physicalKey] + [isDown], after Keymap [bindings], to a CarPlay HID [Report], or
     * `null` if the key should stay with Android / OEM firmware (e.g. volume keys, Back, or media
     * keys when [mediaKeyRouting] leaves them to OEM Bluetooth).
     */
    fun reportForKey(
        physicalKey: Int,
        isDown: Boolean,
        mediaKeyRouting: MediaKeyRoutingPolicy.Mode = MediaKeyRoutingPolicy.Mode.ALWAYS,
        btMediaLinkActive: Boolean? = null,
        bindings: Map<Int, InputAction> = emptyMap(),
    ): Report? {
        // A wheel key bound in Keymap goes on as its bound key; an Ignore or a local action sends nothing.
        val keyCode = when (val bound = KeyBindingPolicy.resolve(bindings, physicalKey, isDown)) {
            is KeyBindingPolicy.Resolution.SendToAa -> bound.logicalCode
            KeyBindingPolicy.Resolution.Unbound -> physicalKey
            else -> return null
        }
        if (ProjectionKeyPolicy.isMediaKey(keyCode) &&
            !MediaKeyRoutingPolicy.shouldForward(mediaKeyRouting, true, btMediaLinkActive)
        ) {
            return null
        }

        // 1. Media & Voice/Siri (1-byte consumer array matching HidDevices.MEDIA)
        val mediaUsage: Int? = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> 0x01
            KeyEvent.KEYCODE_MEDIA_PAUSE -> 0x02
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> 0x03
            KeyEvent.KEYCODE_MEDIA_NEXT -> 0x04
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> 0x05
            KeyEvent.KEYCODE_SEARCH,
            KeyEvent.KEYCODE_VOICE_ASSIST,
            KeyEvent.KEYCODE_ASSIST -> 0x06
            else -> null
        }
        if (mediaUsage != null) {
            return Report(HidDevices.MEDIA_UID, byteArrayOf(if (isDown) mediaUsage.toByte() else 0))
        }

        // 2. Telephony (1-byte array matching HidDevices.TELEPHONY)
        val telephonyUsage: Int? = when (keyCode) {
            KeyEvent.KEYCODE_CALL, KeyEvent.KEYCODE_HEADSETHOOK -> 0x01
            KeyEvent.KEYCODE_ENDCALL -> 0x03
            KeyEvent.KEYCODE_MUTE -> 0x04
            else -> null
        }
        if (telephonyUsage != null) {
            return Report(HidDevices.TELEPHONY_UID, byteArrayOf(if (isDown) telephonyUsage.toByte() else 0))
        }

        // 3. Knob / D-Pad (4 bytes: [buttons, x, y, wheel] matching HidDevices.KNOB)
        val knob: ByteArray? = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                byteArrayOf(if (isDown) 0x01 else 0, 0, 0, 0)
            KeyEvent.KEYCODE_HOME ->
                byteArrayOf(if (isDown) 0x02 else 0, 0, 0, 0)
            KeyEvent.KEYCODE_DPAD_LEFT ->
                byteArrayOf(0, if (isDown) -1 else 0, 0, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT ->
                byteArrayOf(0, if (isDown) 1 else 0, 0, 0)
            KeyEvent.KEYCODE_DPAD_UP ->
                byteArrayOf(0, 0, if (isDown) -1 else 0, 0)
            KeyEvent.KEYCODE_DPAD_DOWN ->
                byteArrayOf(0, 0, if (isDown) 1 else 0, 0)
            KeyEvent.KEYCODE_NAVIGATE_NEXT ->
                byteArrayOf(0, 0, 0, if (isDown) 1 else 0)
            KeyEvent.KEYCODE_NAVIGATE_PREVIOUS ->
                byteArrayOf(0, 0, 0, if (isDown) -1 else 0)
            else -> null
        }
        if (knob != null) {
            return Report(HidDevices.KNOB_UID, knob)
        }

        return null
    }
}
