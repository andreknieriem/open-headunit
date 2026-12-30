package com.andrerinas.openheadunit.phonecall

import android.media.AudioManager
import com.andrerinas.openheadunit.phonecall.fyt.FytCallScreenPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRaiseControllerTest {

    /** A host with a clock and a scheduler that the test moves by hand. */
    private class FakeHost : CallRaiseController.Host {
        var now = 100_000L
        var mode = AudioManager.MODE_NORMAL
        var self = true
        var session = false
        var pip = false
        var enabled = true
        var foreground = false
        var userLeft = false
        var heldMode = AudioManager.MODE_NORMAL
        var screenOn: Boolean? = true
        var unlocked: Boolean? = true
        override fun interactive() = screenOn
        override fun keyguardLocked() = unlocked.let { if (it == null) null else !it }
        var exitMarked = false
        var fytSuppresses = true
        var raises = 0
        var restores = 0
        var suppressCalls = 0
        val logs = mutableListOf<String>()
        private val queue = mutableListOf<Pair<Long, Runnable>>()

        override fun nowMs() = now
        override fun post(delayMs: Long, task: Runnable) { queue += (now + delayMs) to task }
        override fun cancel(task: Runnable) { queue.removeAll { it.second === task } }
        override fun audioMode() = mode
        override fun holdsAudioMode(mode: Int) = heldMode != AudioManager.MODE_NORMAL && mode == heldMode
        override fun selfMode() = self
        override fun sessionConnected() = session
        override fun pipActive() = pip
        override fun raiseEnabled() = enabled
        override fun isForeground() = foreground
        override fun userLeft() = userLeft
        override fun exitCounts() = exitMarked
        override fun callControlVerdict() = "test"
        override fun raiseProjection() { raises++ }
        override fun suppressFytCallScreen(): Boolean { suppressCalls++; return fytSuppresses }
        override fun restoreFytCallScreen() { restores++ }
        override fun log(message: String) { logs += message }

        val pending: Int get() = queue.size

        /** Moves the clock forward and runs every task that falls due, in order. */
        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = queue.filter { it.first <= end }.minByOrNull { it.first } ?: break
                queue.remove(next)
                now = maxOf(now, next.first)
                next.second.run()
            }
            now = end
        }
    }

    private val host = FakeHost()
    private val controller = CallRaiseController(host)

    @Test
    fun `a cover that becomes a call raises the projection`() {
        controller.onCovered()
        assertTrue(controller.isEpisodeOpen)
        host.mode = AudioManager.MODE_IN_CALL
        host.advance(CallRaisePolicy.FIRST_ATTEMPT_DELAY_MS + CallRaisePolicy.TICK_MS)
        assertEquals(1, host.raises)
    }

    @Test
    fun `no episode opens when no call follows and nothing is raised`() {
        controller.onCovered()
        host.advance(CallRaisePolicy.CALL_CONFIRM_WINDOW_MS + 2_000L)
        assertEquals(0, host.raises)
        assertFalse(controller.isEpisodeOpen)
    }

    @Test
    fun `a call gets three attempts and then silence`() {
        host.mode = AudioManager.MODE_IN_CALL
        controller.onCovered()
        host.advance(20_000L)
        assertEquals(CallRaisePolicy.MAX_ATTEMPTS_PER_CALL, host.raises)
    }

    @Test
    fun `attempts spent are carried into the next episode inside the window`() {
        host.mode = AudioManager.MODE_IN_CALL
        controller.onCovered()
        host.advance(4_000L)
        assertEquals(CallRaisePolicy.MAX_ATTEMPTS_PER_CALL, host.raises)
        controller.close("the projection is back in front")
        controller.onCovered()
        host.advance(20_000L)
        assertEquals(CallRaisePolicy.MAX_ATTEMPTS_PER_CALL, host.raises)
    }

    @Test
    fun `a later call after the carry window gets a full budget`() {
        host.mode = AudioManager.MODE_IN_CALL
        controller.onCovered()
        host.advance(20_000L)
        controller.close("back")
        host.now += CallRaisePolicy.ATTEMPT_CARRY_WINDOW_MS + 60_000L
        controller.onCovered()
        host.advance(20_000L)
        assertEquals(2 * CallRaisePolicy.MAX_ATTEMPTS_PER_CALL, host.raises)
    }

    @Test
    fun `no episode opens after an app exit`() {
        host.mode = AudioManager.MODE_IN_CALL
        host.exitMarked = true
        controller.onCovered()
        host.advance(10_000L)
        assertFalse(controller.isEpisodeOpen)
        assertEquals(0, host.raises)
    }

    @Test
    fun `no episode opens after the user left on purpose`() {
        host.mode = AudioManager.MODE_IN_CALL
        host.userLeft = true
        controller.onCovered()
        host.advance(10_000L)
        assertEquals(0, host.raises)
    }

    @Test
    fun `a ring while covered opens an episode from the audio mode`() {
        host.mode = AudioManager.MODE_RINGTONE
        controller.onAudioModeChanged(AudioManager.MODE_RINGTONE)
        assertTrue(controller.isEpisodeOpen)
        host.mode = AudioManager.MODE_NORMAL
        controller.close("test")
        controller.onAudioModeChanged(AudioManager.MODE_NORMAL)
        assertFalse(controller.isEpisodeOpen)
    }

    @Test
    fun `an audio mode change while in front opens nothing`() {
        host.foreground = true
        controller.onAudioModeChanged(AudioManager.MODE_IN_CALL)
        assertFalse(controller.isEpisodeOpen)
    }

    @Test
    fun `no tick runs after the episode is closed for destroy`() {
        host.mode = AudioManager.MODE_IN_CALL
        controller.onCovered()
        controller.close("the projection is going away")
        assertEquals(0, host.pending)
        host.advance(20_000L)
        assertEquals(0, host.raises)
    }

    @Test
    fun `the projection coming back ends the ticks`() {
        host.mode = AudioManager.MODE_IN_CALL
        controller.onCovered()
        host.foreground = true
        host.advance(5_000L)
        assertEquals(0, host.raises)
        assertFalse(controller.isEpisodeOpen)
        assertEquals(0, host.pending)
    }

    @Test
    fun `the FYT ask repeats while it has something to suppress`() {
        controller.startFytRepeat()
        host.advance(0L)
        host.advance(FytCallScreenPolicy.REPEAT_MS * 3)
        assertEquals(4, host.suppressCalls)
    }

    @Test
    fun `the FYT repeat stops when it has nothing to suppress`() {
        host.fytSuppresses = false
        controller.startFytRepeat()
        host.advance(FytCallScreenPolicy.REPEAT_MS * 5)
        assertEquals(1, host.suppressCalls)
        assertEquals(0, host.pending)
    }

    @Test
    fun `leaving cancels the FYT repeat and hands the call screen back`() {
        controller.startFytRepeat()
        host.advance(0L)
        controller.stopFytRepeat()
        controller.restoreFytCallScreen()
        host.advance(FytCallScreenPolicy.REPEAT_MS * 5)
        assertEquals(1, host.suppressCalls)
        assertEquals(1, host.restores)
    }

    @Test
    fun `starting the FYT repeat twice leaves one repeat running`() {
        controller.startFytRepeat()
        controller.startFytRepeat()
        host.advance(0L)
        host.advance(FytCallScreenPolicy.REPEAT_MS)
        assertEquals(2, host.suppressCalls)
    }

    @Test
    fun `a second look at an open cover from a mode change keeps one tick`() {
        controller.onCovered()
        controller.onAudioModeChanged(AudioManager.MODE_IN_CALL)
        assertEquals(1, host.pending)
    }

    @Test
    fun `picture-in-picture opens no episode`() {
        host.pip = true
        controller.onCovered()
        assertFalse(controller.isEpisodeOpen)
    }

    @Test
    fun `the setting off opens no episode`() {
        host.enabled = false
        controller.onCovered()
        assertFalse(controller.isEpisodeOpen)
    }

    @Test
    fun `no session and no Self Mode opens no episode`() {
        host.self = false
        host.session = false
        controller.onCovered()
        assertFalse(controller.isEpisodeOpen)
    }

    @Test
    fun `another session that is connected opens an episode`() {
        host.self = false
        host.session = true
        controller.onCovered()
        assertTrue(controller.isEpisodeOpen)
    }

    @Test
    fun `a call seen at the cover that ends before the first tick still gets the post-call raise`() {
        host.mode = AudioManager.MODE_IN_CALL
        controller.onCovered()
        host.mode = AudioManager.MODE_NORMAL
        host.advance(3_000L)
        assertEquals(1, host.raises)
    }

    @Test
    fun `a new cover restarts the episode and its confirm window`() {
        controller.onCovered()
        host.advance(4_000L)
        controller.onCovered()
        host.advance(2_000L)
        assertTrue(controller.isEpisodeOpen)
        assertEquals(1, host.pending)
    }

    private fun ring() {
        host.mode = AudioManager.MODE_RINGTONE
        controller.onAudioModeChanged(AudioManager.MODE_RINGTONE)
    }

    @Test
    fun `a long ring in Self Mode raises once and the episode stays open`() {
        ring()
        host.advance(30_000L)
        assertEquals(1, host.raises)
        assertTrue(controller.isEpisodeOpen)
    }

    @Test
    fun `the projection back and covered again in the same ring raises nothing more`() {
        ring()
        host.advance(2_000L)
        assertEquals(1, host.raises)
        host.foreground = true
        host.advance(CallRaisePolicy.TICK_MS)
        controller.close("the projection is back in front")
        host.foreground = false
        host.advance(10_000L)
        controller.onCovered()
        host.advance(30_000L)
        assertEquals(1, host.raises)
    }

    @Test
    fun `a ring raise leaves the call its three attempts, in the same episode and a new one`() {
        ring()
        host.advance(2_000L)
        assertEquals(1, host.raises)
        host.mode = AudioManager.MODE_IN_CALL
        host.advance(20_000L)
        assertEquals(1 + CallRaisePolicy.MAX_ATTEMPTS_PER_CALL, host.raises)
        controller.close("back")
        host.now += CallRaisePolicy.ATTEMPT_CARRY_WINDOW_MS + 1_000L
        controller.onCovered()
        host.advance(20_000L)
        assertEquals(1 + 2 * CallRaisePolicy.MAX_ATTEMPTS_PER_CALL, host.raises)
    }

    @Test
    fun `a gap between the ring and the call does not end the watch`() {
        ring()
        host.advance(8_000L)
        host.mode = AudioManager.MODE_NORMAL
        host.advance(1_000L)
        assertTrue(controller.isEpisodeOpen)
        host.mode = AudioManager.MODE_IN_CALL
        host.advance(1_000L)
        assertEquals(2, host.raises)
    }

    @Test
    fun `an unanswered ring ends the episode with no post-call raise`() {
        ring()
        host.advance(3_000L)
        assertEquals(1, host.raises)
        host.mode = AudioManager.MODE_NORMAL
        host.advance(CallRaisePolicy.CALL_CONFIRM_WINDOW_MS + 2_000L)
        assertEquals(1, host.raises)
        assertFalse(controller.isEpisodeOpen)
    }

    @Test
    fun `a second ring after a mode change in front raises again`() {
        ring()
        host.advance(2_000L)
        assertEquals(1, host.raises)
        host.foreground = true
        host.advance(CallRaisePolicy.TICK_MS)
        controller.close("the projection is back in front")
        host.mode = AudioManager.MODE_NORMAL
        controller.onAudioModeChanged(AudioManager.MODE_NORMAL)
        host.foreground = false
        ring()
        host.advance(2_000L)
        assertEquals(2, host.raises)
    }

    @Test
    fun `outside Self Mode a ring raises nothing and the call still does`() {
        host.self = false
        host.session = true
        ring()
        host.advance(8_000L)
        assertEquals(0, host.raises)
        assertTrue(controller.isEpisodeOpen)
        host.mode = AudioManager.MODE_IN_CALL
        host.advance(1_000L)
        assertEquals(1, host.raises)
    }

    @Test
    fun `a ring raises nothing after the user left or with the setting off`() {
        host.userLeft = true
        ring()
        host.advance(8_000L)
        assertEquals(0, host.raises)
        host.userLeft = false
        host.enabled = false
        controller.onCovered()
        host.advance(8_000L)
        assertEquals(0, host.raises)
    }

    @Test
    fun `the cover log keeps the audio mode`() {
        ring()
        assertTrue(host.logs.any { it.contains("audioMode=${AudioManager.MODE_RINGTONE}") })
    }

    @Test
    fun `a ring on a locked phone raises nothing and the answer still gets its raise`() {
        host.unlocked = false
        ring()
        host.advance(8_000L)
        assertEquals(0, host.raises)
        host.mode = AudioManager.MODE_IN_CALL
        host.advance(1_000L)
        assertEquals(1, host.raises)
    }

    @Test
    fun `a ring with the screen off or an unknown screen state raises nothing`() {
        host.screenOn = false
        ring()
        host.advance(8_000L)
        assertEquals(0, host.raises)
        host.screenOn = null
        host.advance(8_000L)
        assertEquals(0, host.raises)
        host.screenOn = true
        host.unlocked = null
        host.advance(8_000L)
        assertEquals(0, host.raises)
    }

    @Test
    fun `unlocking during the ring allows its raise`() {
        host.unlocked = false
        ring()
        host.advance(8_000L)
        assertEquals(0, host.raises)
        host.unlocked = true
        host.advance(1_000L)
        assertEquals(1, host.raises)
    }

    @Test
    fun `our own microphone mode does not end the ring`() {
        ring()
        host.advance(2_000L)
        assertEquals(1, host.raises)
        controller.close("back")
        host.heldMode = AudioManager.MODE_IN_COMMUNICATION
        host.mode = AudioManager.MODE_IN_COMMUNICATION
        controller.onAudioModeChanged(AudioManager.MODE_IN_COMMUNICATION)
        ring()
        host.advance(8_000L)
        assertEquals(1, host.raises)
    }

    @Test
    fun `our own call screening mode does not end the ring`() {
        ring()
        host.advance(2_000L)
        assertEquals(1, host.raises)
        controller.close("back")
        host.heldMode = AudioManager.MODE_CALL_SCREENING
        host.mode = AudioManager.MODE_CALL_SCREENING
        controller.onAudioModeChanged(AudioManager.MODE_CALL_SCREENING)
        ring()
        host.advance(8_000L)
        assertEquals(1, host.raises)
    }

    @Test
    fun `a mode 3 call while the microphone holds call screening ends the ring and raises`() {
        ring()
        host.advance(2_000L)
        assertEquals(1, host.raises)
        controller.close("back")
        host.heldMode = AudioManager.MODE_CALL_SCREENING
        host.mode = AudioManager.MODE_IN_COMMUNICATION
        controller.onAudioModeChanged(AudioManager.MODE_IN_COMMUNICATION)
        host.advance(CallRaisePolicy.FIRST_ATTEMPT_DELAY_MS + CallRaisePolicy.TICK_MS)
        assertEquals(2, host.raises)
    }
}
