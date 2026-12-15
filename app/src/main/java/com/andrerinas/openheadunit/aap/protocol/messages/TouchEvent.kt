package com.andrerinas.openheadunit.aap.protocol.messages

import android.view.MotionEvent
import com.andrerinas.openheadunit.aap.AapMessage
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.MsgType
import com.andrerinas.openheadunit.aap.protocol.proto.Input
import com.andrerinas.openheadunit.input.RemoteTouchPolicy

class TouchEvent private constructor(frame: ByteArray)
    : AapMessage(Channel.ID_INP, frame[1], Input.MsgType.EVENT_VALUE, HEADER_SIZE + MsgType.SIZE, frame.size, frame) {

    constructor(timeStamp: Long, action: Input.TouchEvent.PointerAction, actionIndex: Int, pointerData: Iterable<Triple<Int, Int, Int>>)
        : this(TouchReportEncoder.frame(Channel.ID_INP, flags(Channel.ID_INP, Input.MsgType.EVENT_VALUE),
            Input.MsgType.EVENT_VALUE, timeStamp * 1_000_000L, action.number, actionIndex, pointerData))

    constructor(timeStamp: Long, action: Int, actionIndex: Int, pointerData: Iterable<Triple<Int, Int, Int>>)
        : this(timeStamp, Input.TouchEvent.PointerAction.forNumber(action), actionIndex, pointerData)

    constructor(timeStamp: Long, action: Input.TouchEvent.PointerAction, x: Int, y: Int)
        : this(timeStamp, action, 0, listOf(Triple(0, x, y)))

    companion object {
        fun pointerAction(action: RemoteTouchPolicy.Action): Input.TouchEvent.PointerAction =
            when (action) {
                RemoteTouchPolicy.Action.DOWN -> Input.TouchEvent.PointerAction.TOUCH_ACTION_DOWN
                RemoteTouchPolicy.Action.MOVE -> Input.TouchEvent.PointerAction.TOUCH_ACTION_MOVE
                RemoteTouchPolicy.Action.UP -> Input.TouchEvent.PointerAction.TOUCH_ACTION_UP
                RemoteTouchPolicy.Action.POINTER_DOWN -> Input.TouchEvent.PointerAction.TOUCH_ACTION_POINTER_DOWN
                RemoteTouchPolicy.Action.POINTER_UP -> Input.TouchEvent.PointerAction.TOUCH_ACTION_POINTER_UP
            }

        fun motionEventToAction(event: MotionEvent): Input.TouchEvent.PointerAction? {
            return when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> Input.TouchEvent.PointerAction.TOUCH_ACTION_DOWN
                MotionEvent.ACTION_POINTER_DOWN -> Input.TouchEvent.PointerAction.TOUCH_ACTION_POINTER_DOWN
                MotionEvent.ACTION_MOVE -> Input.TouchEvent.PointerAction.TOUCH_ACTION_MOVE
                MotionEvent.ACTION_UP -> Input.TouchEvent.PointerAction.TOUCH_ACTION_UP
                MotionEvent.ACTION_POINTER_UP -> Input.TouchEvent.PointerAction.TOUCH_ACTION_POINTER_UP
                // Android Auto accepts only DOWN/UP/MOVE/POINTER_DOWN/POINTER_UP in AAP input.
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE -> null
                else -> null
            }
        }
    }
}
