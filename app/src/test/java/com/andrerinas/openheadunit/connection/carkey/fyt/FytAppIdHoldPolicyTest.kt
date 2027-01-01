package com.andrerinas.openheadunit.connection.carkey.fyt

import com.andrerinas.openheadunit.connection.carkey.fyt.FytAppIdHoldPolicy.Action
import com.andrerinas.openheadunit.connection.carkey.fyt.FytAppIdHoldPolicy.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FytAppIdHoldPolicyTest {
    private var state = FytAppIdHoldPolicy.State(connected = true)

    private fun on(event: Event, id: Int?, value: Int = 0): Action =
        FytAppIdHoldPolicy.next(state, event, id, value).also { state = it.state }.action

    private fun call(id: Int?) = on(Event.CALL_STATE, id, 5)
    private fun callEnds(id: Int?) = on(Event.CALL_STATE, id, 2)

    private fun metInFront() {
        on(Event.FRONT, 0)
        on(Event.RECLAIM_RAN, 0)
        on(Event.APP_ID, 10, 10)
    }

    @Test fun `sends the held request when the call ends`() {
        call(2)
        on(Event.FRONT, 2)
        assertEquals(Action.CHECK_LATER, on(Event.RECLAIM_RAN, 2))
        assertEquals(Action.NONE, on(Event.CHECK, 2))
        assertEquals(Action.RECLAIM, callEnds(0))
        assertEquals(Action.CHECK_LATER, on(Event.RECLAIM_RAN, 0))
        assertEquals(Action.SEND, on(Event.CHECK, 0))
        assertEquals(Action.NONE, on(Event.CHECK, 10))
    }

    @Test fun `asks at the call end with no app id update`() {
        for (saved in listOf(2, 8)) {
            state = FytAppIdHoldPolicy.State(connected = true)
            call(2)
            on(Event.FRONT, 2)
            assertEquals("id $saved", Action.RECLAIM, callEnds(saved))
            on(Event.RECLAIM_RAN, saved)
            assertEquals("id $saved", Action.SEND, on(Event.CHECK, saved))
        }
    }

    @Test fun `sends nothing while a call is active`() {
        for (code in listOf(3, 4, 5, 7)) {
            state = FytAppIdHoldPolicy.State(connected = true)
            on(Event.FRONT, 0)
            on(Event.RECLAIM_RAN, 0)
            assertEquals(Action.NONE, on(Event.CALL_STATE, 2, code))
            assertEquals("state $code", Action.NONE, on(Event.CHECK, 2))
            assertEquals("state $code", Action.NONE, on(Event.POWER_ON, 2))
        }
    }

    @Test fun `asks again when the MCU turns on`() {
        on(Event.FRONT, 0)
        on(Event.RECLAIM_RAN, 0)
        repeat(3) { on(Event.CHECK, 0) }
        assertEquals(Action.RECLAIM, on(Event.POWER_ON, 0))
        on(Event.RECLAIM_RAN, 0)
        assertEquals(Action.SEND, on(Event.CHECK, 0))
    }

    @Test fun `power on does nothing with no request open`() {
        metInFront()
        assertEquals(Action.NONE, on(Event.POWER_ON, 1))
        assertEquals(Action.NONE, on(Event.POWER_ON, 0))
    }

    @Test fun `leaves a source picked after the request was met`() {
        metInFront()
        on(Event.APP_ID, 1, 1)
        call(2)
        assertEquals(Action.NONE, callEnds(1))
        assertEquals(Action.NONE, on(Event.CHECK, 1))
    }

    @Test fun `leaves id 8 at the call end after the request was met`() {
        metInFront()
        call(2)
        assertEquals(Action.NONE, callEnds(8))
        assertEquals(Action.NONE, on(Event.CHECK, 8))
    }

    @Test fun `leaves a source picked between the call end reclaim and the request`() {
        metInFront()
        call(2)
        assertEquals(Action.RECLAIM, callEnds(2))
        on(Event.RECLAIM_RAN, 2)
        assertEquals(Action.NONE, on(Event.CHECK, 1))
        assertFalse(state.wanted)
    }

    @Test fun `asks at the call end for id 0 and 2 after the request was met`() {
        for (id in listOf(0, 2)) {
            state = FytAppIdHoldPolicy.State(connected = true)
            metInFront()
            call(2)
            assertEquals("id $id", Action.RECLAIM, callEnds(id))
            on(Event.RECLAIM_RAN, id)
            assertEquals("id $id", Action.SEND, on(Event.CHECK, id))
        }
    }

    @Test fun `runs the reclaim once at the call end`() {
        metInFront()
        call(2)
        assertEquals(Action.RECLAIM, callEnds(2))
        assertEquals(Action.NONE, on(Event.CALL_STATE, 2, 1))
        assertEquals(Action.NONE, on(Event.CALL_STATE, 2, 0))
    }

    @Test fun `reclaims without a request when the id is 10 at the call end`() {
        metInFront()
        call(2)
        assertEquals(Action.RECLAIM, callEnds(10))
        on(Event.RECLAIM_RAN, 10)
        assertEquals(Action.NONE, on(Event.CHECK, 10))
    }

    @Test fun `reclaims before it sends the request at the call end`() {
        call(2)
        on(Event.FRONT, 2)
        assertEquals(Action.RECLAIM, callEnds(0))
        assertEquals("no request before the reclaim ran", Action.NONE, on(Event.CHECK, 0))
        on(Event.RECLAIM_RAN, 0)
        assertEquals(Action.SEND, on(Event.CHECK, 0))
    }

    @Test fun `stops after three sends with no change`() {
        on(Event.FRONT, 0)
        on(Event.RECLAIM_RAN, 0)
        assertEquals(List(3) { Action.SEND } + List(3) { Action.NONE }, List(6) { on(Event.CHECK, 0) })
    }

    @Test fun `does nothing behind another screen`() {
        on(Event.FRONT, 0)
        on(Event.RECLAIM_RAN, 0)
        call(2)
        on(Event.LEFT, 2)
        assertEquals(Action.NONE, on(Event.RECLAIM_RAN, 2))
        assertEquals(Action.NONE, callEnds(0))
        assertEquals(Action.NONE, on(Event.CHECK, 0))
    }

    @Test fun `does nothing when the app id is unreadable`() {
        on(Event.FRONT, null)
        on(Event.RECLAIM_RAN, null)
        assertEquals(Action.NONE, on(Event.CHECK, null))
        call(null)
        assertEquals(Action.NONE, callEnds(null))
    }

    @Test fun `a new connection drops the old call state and checks an open request again`() {
        on(Event.FRONT, 0)
        on(Event.RECLAIM_RAN, 0)
        call(2)
        on(Event.DISCONNECTED, 0)
        assertEquals(Action.NONE, on(Event.CHECK, 0))
        assertEquals(Action.CHECK_LATER, on(Event.CONNECTED, 0))
        assertEquals(Action.SEND, on(Event.CHECK, 0))
    }

    @Test fun `leaves a source picked before a reconnect in the same visit`() {
        metInFront()
        on(Event.APP_ID, 1, 1)
        state = FytAppIdHoldPolicy.State(connected = true)
        on(Event.FRONT, 1, FytAppIdHoldPolicy.OUR_ID)
        call(2)
        assertEquals(Action.NONE, callEnds(1))
        assertEquals(Action.NONE, on(Event.CHECK, 1))
    }

    @Test fun `asks over a player on a new visit`() {
        metInFront()
        on(Event.LEFT, 1)
        on(Event.FRONT, 1)
        assertEquals(Action.CHECK_LATER, on(Event.RECLAIM_RAN, 1))
        assertEquals(Action.SEND, on(Event.CHECK, 1))
    }
}
