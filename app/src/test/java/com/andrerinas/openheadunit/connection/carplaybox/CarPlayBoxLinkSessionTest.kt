package com.andrerinas.openheadunit.connection.carplaybox

import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxLinkSession.Action
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxLinkSession.Event
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxLinkSession.Phase
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxLinkSession.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayBoxLinkSessionTest {

    private class Run(var state: State = State()) {
        val actions = ArrayList<Action>()
        fun step(event: Event, at: Long): List<Action> {
            val r = CarPlayBoxLinkSession.reduce(state, event, at)
            state = r.state
            actions.addAll(r.actions)
            return r.actions
        }
    }

    private fun started(): Run = Run().also { it.step(Event.Started, 0) }

    private fun List<Action>.ends() = filterIsInstance<Action.End>()

    @Test
    fun `started sends the heartbeat before init and open`() {
        val acts = Run().step(Event.Started, 0)
        assertEquals(listOf(Action.SendHeartBeat, Action.SendInit, Action.SendOpen), acts)
    }

    @Test
    fun `open repeats every second until the echo and never after`() {
        val run = started()
        assertTrue(run.step(Event.Tick, 900).isEmpty())
        assertTrue(run.step(Event.Tick, 1000).contains(Action.SendOpen))
        assertTrue(run.step(Event.Tick, 1500).none { it == Action.SendOpen })
        assertTrue(run.step(Event.Tick, 2000).contains(Action.SendOpen))
        run.step(Event.OpenEchoed, 2100)
        assertTrue(run.step(Event.Tick, 3500).none { it == Action.SendOpen })
        assertTrue(run.step(Event.Tick, 9000).none { it == Action.SendOpen })
    }

    @Test
    fun `heartbeat repeats every two seconds`() {
        val run = started()
        assertTrue(run.step(Event.Tick, 1999).none { it == Action.SendHeartBeat })
        assertTrue(run.step(Event.Tick, 2000).contains(Action.SendHeartBeat))
        assertTrue(run.step(Event.Tick, 3000).none { it == Action.SendHeartBeat })
        assertTrue(run.step(Event.Tick, 4000).contains(Action.SendHeartBeat))
    }

    @Test
    fun `silence ends nothing before or after the phone connects`() {
        val run = started()
        run.step(Event.OpenEchoed, 100)
        run.step(Event.SurfaceReady, 200)
        var t = 200L
        while (t < 60000) { t += 250; run.step(Event.Tick, t) }
        run.step(Event.PhoneConnected, 60000)
        while (t < 120000) { t += 250; run.step(Event.Tick, t) }
        assertTrue(run.actions.ends().isEmpty())
        assertEquals(Phase.Linked(true), run.state.phase)
    }

    @Test
    fun `stream ended ends once and a second one ends nothing`() {
        val run = started()
        assertEquals(1, run.step(Event.StreamEnded("read error"), 10).ends().size)
        assertTrue(run.step(Event.StreamEnded("again"), 11).isEmpty())
        assertTrue(run.step(Event.UserExit, 12).isEmpty())
        assertEquals(1, run.actions.ends().size)
    }

    @Test
    fun `user exit after a stream end gives one end`() {
        val run = started()
        run.step(Event.StreamEnded("unplugged"), 10)
        run.step(Event.UserExit, 11)
        assertEquals(listOf(Action.End("unplugged")), run.actions.ends())
    }

    private val start = CarPlayBoxLinkSession.BOX_CMD_MIC_START
    private val stop = CarPlayBoxLinkSession.BOX_CMD_MIC_STOP
    private val carMic = CarPlayBoxLinkSession.BOX_CMD_USE_CAR_MIC
    private val boxMic = CarPlayBoxLinkSession.BOX_CMD_USE_BOX_MIC

    @Test
    fun `box commands 1 and 2 start and stop the microphone`() {
        val run = started()
        assertEquals(listOf(Action.MicOn), run.step(Event.BoxCommand(start), 10))
        assertEquals(listOf(Action.MicOff), run.step(Event.BoxCommand(stop), 20))
        assertTrue(run.step(Event.BoxCommand(99), 30).isEmpty())
    }

    @Test
    fun `choosing the car microphone alone never starts it`() {
        assertTrue(started().step(Event.BoxCommand(carMic), 10).isEmpty())
        assertTrue(background().step(Event.BoxCommand(carMic), 200).none { it == Action.MicOn })
    }

    @Test
    fun `choosing the box microphone stops ours until the car is chosen again`() {
        val run = started()
        assertEquals(listOf(Action.MicOff), run.step(Event.BoxCommand(boxMic), 10))
        assertTrue(run.step(Event.BoxCommand(start), 20).isEmpty())
        assertTrue(run.step(Event.BoxCommand(carMic), 30).isEmpty())
        assertEquals(listOf(Action.MicOn), run.step(Event.BoxCommand(start), 40))
    }

    @Test
    fun `two keyframe asks 400 ms apart give one request`() {
        val run = started()
        assertEquals(listOf(Action.SendKeyframeRequest), run.step(Event.DecoderAskedKeyframe, 5000))
        assertTrue(run.step(Event.DecoderAskedKeyframe, 5400).isEmpty())
        assertEquals(listOf(Action.SendKeyframeRequest), run.step(Event.DecoderAskedKeyframe, 6000))
    }

    @Test
    fun `surface ready asks for a keyframe`() {
        val run = started()
        assertEquals(listOf(Action.SendKeyframeRequest), run.step(Event.SurfaceReady, 300))
    }

    @Test
    fun `no surface 16 seconds after the echo ends with no screen`() {
        val run = started()
        run.step(Event.OpenEchoed, 1000)
        assertTrue(run.step(Event.Tick, 16999).ends().isEmpty())
        assertEquals(listOf(Action.End("no screen")), run.step(Event.Tick, 17000).ends())
    }

    @Test
    fun `a surface keeps the session past 16 seconds`() {
        val run = started()
        run.step(Event.OpenEchoed, 1000)
        run.step(Event.SurfaceReady, 2000)
        assertTrue(run.step(Event.Tick, 40000).ends().isEmpty())
    }

    @Test
    fun `screen finishes when phone is unplugged from a linked box`() {
        assertEquals(false, CarPlayBoxLinkSession.shouldFinishScreen(Phase.Opening, sawPhoneConnected = false))
        assertEquals(false, CarPlayBoxLinkSession.shouldFinishScreen(Phase.Linked(false), sawPhoneConnected = false))
        assertEquals(false, CarPlayBoxLinkSession.shouldFinishScreen(Phase.Linked(true), sawPhoneConnected = true))
        assertEquals(true, CarPlayBoxLinkSession.shouldFinishScreen(Phase.Linked(false), sawPhoneConnected = true))
        assertEquals(true, CarPlayBoxLinkSession.shouldFinishScreen(Phase.Ended("unplugged"), sawPhoneConnected = false))
    }

    @Test
    fun `phone gone returns to linked without a phone and never ends`() {
        val run = started()
        run.step(Event.OpenEchoed, 10)
        run.step(Event.PhoneConnected, 20)
        run.step(Event.PhoneGone, 30)
        assertEquals(Phase.Linked(false), run.state.phase)
        assertTrue(run.actions.ends().isEmpty())
    }

    private fun List<Action>.raises() = filterIsInstance<Action.RaiseScreen>()

    private fun linkedWithPhone(): Run = started().also {
        it.step(Event.OpenEchoed, 10)
        it.step(Event.PhoneConnected, 20)
    }

    @Test
    fun `the first phone connect raises nothing, the attach path already raised the screen`() {
        val run = started()
        run.step(Event.OpenEchoed, 10)
        assertTrue(run.step(Event.PhoneConnected, 20).raises().isEmpty())
        assertTrue(run.step(Event.PhoneConnected, 25).raises().isEmpty())
    }

    @Test
    fun `a phone back after phone gone raises the screen once and clears the old picture`() {
        val run = linkedWithPhone()
        assertTrue(run.step(Event.PhoneGone, 30).contains(Action.ClearPicture))
        assertEquals(1, run.step(Event.PhoneConnected, 40).raises().size)
        assertTrue(run.step(Event.PhoneConnected, 50).raises().isEmpty())
    }

    @Test
    fun `after a replug no keyframe is asked until box command 4`() {
        val run = linkedWithPhone()
        run.step(Event.PhoneGone, 30)
        run.step(Event.PhoneConnected, 40)
        val held = run.step(Event.SurfaceReady, 50)
        assertTrue(held.none { it == Action.SendKeyframeRequest })
        assertTrue(held.any { it is Action.Log })
        run.step(Event.BoxCommand(4), 2000)
        assertEquals(listOf(Action.SendKeyframeRequest), run.step(Event.DecoderAskedKeyframe, 3000))
    }

    @Test
    fun `the first video frame after a plug also ends the keyframe hold`() {
        val run = linkedWithPhone()
        assertTrue(run.step(Event.DecoderAskedKeyframe, 5000).none { it == Action.SendKeyframeRequest })
        run.step(Event.FrameSeen, 5100)
        assertEquals(listOf(Action.SendKeyframeRequest), run.step(Event.DecoderAskedKeyframe, 6000))
    }

    @Test
    fun `a fresh session still asks at surface ready before any phone`() {
        val run = started()
        run.step(Event.OpenEchoed, 10)
        assertEquals(listOf(Action.SendKeyframeRequest), run.step(Event.SurfaceReady, 300))
        run.step(Event.PhoneConnected, 400)
        assertEquals(1, run.actions.count { it == Action.SendKeyframeRequest })
    }

    @Test
    fun `every gone and back pair raises again`() {
        val run = linkedWithPhone()
        run.step(Event.PhoneGone, 30)
        run.step(Event.PhoneConnected, 31)
        run.step(Event.PhoneGone, 32)
        run.step(Event.PhoneConnected, 33)
        assertEquals(2, run.actions.raises().size)
    }

    @Test
    fun `a gone event with no phone connected clears nothing and a phone back raises nothing`() {
        val run = started()
        run.step(Event.OpenEchoed, 10)
        assertTrue(run.step(Event.PhoneGone, 20).isEmpty())
        assertTrue(run.step(Event.PhoneConnected, 30).raises().isEmpty())
    }

    @Test
    fun `a phone back raises nothing after the session ended or the user left`() {
        val ended = linkedWithPhone()
        ended.step(Event.PhoneGone, 30)
        ended.step(Event.StreamEnded("read error"), 35)
        assertTrue(ended.step(Event.PhoneConnected, 40).raises().isEmpty())

        val left = linkedWithPhone()
        left.step(Event.PhoneGone, 30)
        left.step(Event.UserExit, 35)
        assertTrue(left.step(Event.PhoneConnected, 40).raises().isEmpty())
    }

    @Test
    fun `the first open echo sends the set-up once`() {
        val run = started()
        assertEquals(1, run.step(Event.OpenEchoed, 10).count { it == Action.SendConfig })
        assertTrue(run.step(Event.OpenEchoed, 20).isEmpty())
        run.step(Event.PhoneConnected, 30)
        assertEquals(1, run.actions.count { it == Action.SendConfig })
    }

    @Test
    fun `a phone before the echo sends the set-up once and the late echo none`() {
        val run = started()
        assertEquals(Action.SendConfig, run.step(Event.PhoneConnected, 10).first())
        assertTrue(run.step(Event.OpenEchoed, 20).none { it == Action.SendConfig })
        run.step(Event.PhoneGone, 30)
        run.step(Event.PhoneConnected, 40)
        assertEquals(1, run.actions.count { it == Action.SendConfig })
    }

    @Test
    fun `nothing happens before started`() {
        val run = Run()
        assertTrue(run.step(Event.Tick, 5000).isEmpty())
        assertTrue(run.step(Event.UserExit, 5001).isEmpty())
        assertEquals(Phase.Idle, run.state.phase)
    }

    @Test
    fun `no path sends command 22`() {
        assertEquals(23, CarPlayBoxMessages.CMD_AUDIO_OVER_USB)
        assertTrue(CarPlayBoxMessages.CMD_AUDIO_OVER_USB != 22)
    }

    @Test
    fun `the wait panel asks for the phone, then shows connecting, then goes at the first picture`() {
        assertEquals(CarPlayBoxLinkSession.WaitPanel.PLUG_PHONE, CarPlayBoxLinkSession.waitPanel(Phase.Opening, false))
        assertEquals(CarPlayBoxLinkSession.WaitPanel.PLUG_PHONE, CarPlayBoxLinkSession.waitPanel(Phase.Linked(false), false))
        assertEquals(CarPlayBoxLinkSession.WaitPanel.CONNECTING, CarPlayBoxLinkSession.waitPanel(Phase.Linked(true), false))
        assertEquals(CarPlayBoxLinkSession.WaitPanel.NONE, CarPlayBoxLinkSession.waitPanel(Phase.Linked(true), true))
        assertEquals("AutoBox", CarPlayBoxLinkSession.waitBtName(CarPlayBoxLinkSession.WaitPanel.PLUG_PHONE, "AutoBox"))
        assertEquals(null, CarPlayBoxLinkSession.waitBtName(CarPlayBoxLinkSession.WaitPanel.CONNECTING, "AutoBox"))
        assertEquals(null, CarPlayBoxLinkSession.waitBtName(CarPlayBoxLinkSession.WaitPanel.NONE, "AutoBox"))
    }

    private fun background(): Run = Run(State(raiseOnPhone = true)).also {
        it.step(Event.Started, 0)
        it.step(Event.OpenEchoed, 100)
    }

    @Test
    fun `a background session raises nothing until the phone connects, then raises once`() {
        val run = background()
        run.step(Event.Tick, 5000)
        assertTrue(run.actions.none { it == Action.RaiseScreen })
        assertEquals(1, run.step(Event.PhoneConnected, 6000).count { it == Action.RaiseScreen })
        run.step(Event.PhoneConnected, 6100)
        assertEquals(1, run.actions.count { it == Action.RaiseScreen })
    }

    @Test
    fun `a background session waits past 16 seconds with no screen and no phone`() {
        val run = background()
        run.step(Event.Tick, 100 + CarPlayBoxLinkSession.NO_SCREEN_MS)
        run.step(Event.Tick, 600_000)
        assertTrue(run.actions.ends().isEmpty())
    }

    @Test
    fun `no surface 16 seconds after a background raise ends with no screen`() {
        val run = background()
        run.step(Event.PhoneConnected, 60_000)
        assertTrue(run.step(Event.Tick, 60_000 + CarPlayBoxLinkSession.NO_SCREEN_MS - 1).ends().isEmpty())
        val end = run.step(Event.Tick, 60_000 + CarPlayBoxLinkSession.NO_SCREEN_MS)
        assertEquals(listOf(Action.End("no screen")), end.ends())
    }

    @Test
    fun `a phone connect never starts the microphone`() {
        val run = background()
        run.step(Event.BoxCommand(carMic), 200)
        assertTrue(run.step(Event.PhoneConnected, 300).none { it == Action.MicOn })

        val asked = background()
        asked.step(Event.BoxCommand(start), 200)
        assertTrue(asked.step(Event.PhoneConnected, 300).none { it == Action.MicOn })
    }

    @Test
    fun `a phone that leaves stops the microphone`() {
        val run = linkedWithPhone()
        run.step(Event.BoxCommand(start), 30)
        assertTrue(run.step(Event.PhoneGone, 40).contains(Action.MicOff))
        assertTrue(run.step(Event.PhoneConnected, 50).none { it == Action.MicOn })
    }
}
