package com.andrerinas.openheadunit.connection.carplaybox

import android.view.KeyEvent
import com.andrerinas.openheadunit.input.InputAction

/**
 * The box command for a key edge, after Keymap bindings. The box takes one command per button
 * press, so a release sends nothing, except select, which has its own down and up commands.
 */
object CarPlayBoxKeyPolicy {

    const val CMD_SIRI = 5
    const val CMD_LEFT = 100
    const val CMD_RIGHT = 101
    const val CMD_SELECT_DOWN = 104
    const val CMD_SELECT_UP = 105
    const val CMD_UP = 113
    const val CMD_DOWN = 114
    const val CMD_HOME = 200
    const val CMD_PLAY = 201
    const val CMD_PAUSE = 202
    const val CMD_PLAY_PAUSE = 203
    const val CMD_NEXT = 204
    const val CMD_PREV = 205
    const val CMD_ACCEPT_CALL = 300
    const val CMD_REJECT_CALL = 301

    /** Whether the box screen hands a key it gets to the key route. Back stays: it ends the session. */
    fun screenTakes(keyCode: Int, bindings: Map<Int, InputAction>): Boolean =
        keyCode != KeyEvent.KEYCODE_BACK &&
            (bindings.containsKey(keyCode) || commandFor(keyCode, true) != null)

    fun commandFor(logicalCode: Int, isPress: Boolean): Int? = when (logicalCode) {
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (isPress) CMD_SELECT_DOWN else CMD_SELECT_UP
        else -> if (isPress) pressCommand(logicalCode) else null
    }

    private fun pressCommand(code: Int): Int? = when (code) {
        KeyEvent.KEYCODE_MEDIA_NEXT -> CMD_NEXT
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> CMD_PREV
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> CMD_PLAY_PAUSE
        KeyEvent.KEYCODE_MEDIA_PLAY -> CMD_PLAY
        KeyEvent.KEYCODE_MEDIA_PAUSE -> CMD_PAUSE
        KeyEvent.KEYCODE_DPAD_LEFT -> CMD_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> CMD_RIGHT
        KeyEvent.KEYCODE_DPAD_UP -> CMD_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> CMD_DOWN
        KeyEvent.KEYCODE_HOME -> CMD_HOME
        KeyEvent.KEYCODE_CALL -> CMD_ACCEPT_CALL
        KeyEvent.KEYCODE_ENDCALL -> CMD_REJECT_CALL
        KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_ASSIST -> CMD_SIRI
        else -> null
    }
}
