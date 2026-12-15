package com.andrerinas.openheadunit.aap.protocol.messages

import android.view.MotionEvent
import com.andrerinas.openheadunit.aap.AapMessage
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.proto.Input
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class TouchEventTest {
    @Test
    fun `maps supported android touch actions to aap actions`() {
        assertAction(MotionEvent.ACTION_DOWN, Input.TouchEvent.PointerAction.TOUCH_ACTION_DOWN)
        assertAction(MotionEvent.ACTION_POINTER_DOWN, Input.TouchEvent.PointerAction.TOUCH_ACTION_POINTER_DOWN)
        assertAction(MotionEvent.ACTION_MOVE, Input.TouchEvent.PointerAction.TOUCH_ACTION_MOVE)
        assertAction(MotionEvent.ACTION_UP, Input.TouchEvent.PointerAction.TOUCH_ACTION_UP)
        assertAction(MotionEvent.ACTION_POINTER_UP, Input.TouchEvent.PointerAction.TOUCH_ACTION_POINTER_UP)
    }

    @Test
    fun `does not map cancel and outside actions`() {
        assertAction(MotionEvent.ACTION_CANCEL, null)
        assertAction(MotionEvent.ACTION_OUTSIDE, null)
    }

    private fun assertAction(action: Int, expected: Input.TouchEvent.PointerAction?) {
        val event = mock<MotionEvent>()
        whenever(event.actionMasked).thenReturn(action)
        assertEquals(expected, TouchEvent.motionEventToAction(event))
    }

    @Test
    fun `policy actions map to wire actions and none is a cancel`() {
        val wire = com.andrerinas.openheadunit.input.RemoteTouchPolicy.Action.values()
            .map { TouchEvent.pointerAction(it).number }
        assertEquals(setOf(0, 1, 2, 5, 6), wire.toSet())
    }

    /** The frame as the protobuf builders wrote it before the direct encoder. */
    private fun reference(timeStamp: Long, action: Input.TouchEvent.PointerAction, actionIndex: Int,
                          pointers: List<Triple<Int, Int, Int>>): AapMessage {
        val touchEvent = Input.TouchEvent.newBuilder().also {
            pointers.forEach { data ->
                it.addPointerData(Input.TouchEvent.Pointer.newBuilder().also { pointer ->
                    pointer.pointerId = data.first
                    pointer.x = data.second
                    pointer.y = data.third
                })
            }
            it.actionIndex = actionIndex
            it.action = action
        }
        val report = Input.InputReport.newBuilder().setTimestamp(timeStamp * 1000000L).setTouchEvent(touchEvent).build()
        return AapMessage(Channel.ID_INP, Input.MsgType.EVENT_VALUE, report)
    }

    private fun assertSameBytes(timeStamp: Long, action: Input.TouchEvent.PointerAction, actionIndex: Int,
                                pointers: List<Triple<Int, Int, Int>>) {
        val expected = reference(timeStamp, action, actionIndex, pointers)
        val event = TouchEvent(timeStamp, action, actionIndex, pointers)
        assertEquals("$action $actionIndex $pointers", expected, event)
        assertEquals(expected.size, event.data.size)
        assertArrayEquals("$action $actionIndex $pointers", expected.data, event.data)
    }

    private val edges = listOf(0, 1, 127, 128, 16383, 16384, 2097151, 2097152, 268435456, Int.MAX_VALUE)

    @Test
    fun `every pointer action matches the protobuf frame`() {
        for (action in Input.TouchEvent.PointerAction.values())
            assertSameBytes(0L, action, 0, listOf(Triple(0, 0, 0)))
    }

    @Test
    fun `varint edges of x, y and id match the protobuf frame`() {
        val move = Input.TouchEvent.PointerAction.TOUCH_ACTION_MOVE
        for (v in edges) {
            assertSameBytes(5L, move, 0, listOf(Triple(0, v, 0)))
            assertSameBytes(5L, move, 0, listOf(Triple(0, 0, v)))
            assertSameBytes(5L, move, 0, listOf(Triple(v, 0, 0)))
            assertSameBytes(5L, move, 0, listOf(Triple(v, v, v)))
        }
    }

    @Test
    fun `negative coordinates take the unsigned five byte form`() {
        val move = Input.TouchEvent.PointerAction.TOUCH_ACTION_MOVE
        assertSameBytes(5L, move, 0, listOf(Triple(0, -1, 0)))
        assertSameBytes(5L, move, 0, listOf(Triple(-1, Int.MIN_VALUE, -2)))
        assertSameBytes(5L, move, -1, listOf(Triple(0, 10, 10)))
    }

    @Test
    fun `action index edges match the protobuf frame`() {
        for (index in listOf(0, 1, 127, 128))
            assertSameBytes(7L, Input.TouchEvent.PointerAction.TOUCH_ACTION_POINTER_DOWN, index,
                listOf(Triple(0, 1, 2), Triple(1, 3, 4)))
    }

    @Test
    fun `pointer lists of every size match the protobuf frame`() {
        val move = Input.TouchEvent.PointerAction.TOUCH_ACTION_MOVE
        assertSameBytes(1L, move, 0, emptyList())
        assertSameBytes(1L, move, 0, listOf(Triple(0, 640, 360)))
        assertSameBytes(1L, move, 0, listOf(Triple(0, 640, 360), Triple(1, 20000, 128)))
        val ten = (0 until 10).map { Triple(it, edges[it], edges[9 - it]) }
        assertSameBytes(1L, move, 3, ten)
    }

    @Test
    fun `timestamps up to the 64 bit limit match the protobuf frame`() {
        val move = Input.TouchEvent.PointerAction.TOUCH_ACTION_MOVE
        for (ts in listOf(0L, 1L, 123456789L, 4_294_967_296L, Long.MAX_VALUE / 1_000_000))
            assertSameBytes(ts, move, 0, listOf(Triple(0, 100, 200), Triple(1, 300, 400)))
    }

    @Test
    fun `the short constructors give the same bytes as the main one`() {
        val down = Input.TouchEvent.PointerAction.TOUCH_ACTION_DOWN
        assertEquals(reference(9L, down, 0, listOf(Triple(0, 11, 12))), TouchEvent(9L, down, 11, 12))
        val viaInt = TouchEvent(9L, down.number, 2, listOf(Triple(0, 11, 12)))
        assertArrayEquals(reference(9L, down, 2, listOf(Triple(0, 11, 12))).data, viaInt.data)
    }
}
