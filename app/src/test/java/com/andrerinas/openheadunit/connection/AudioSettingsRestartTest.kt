package com.andrerinas.openheadunit.connection

import com.andrerinas.openheadunit.aap.AapAudio
import com.andrerinas.openheadunit.aap.AapTransport
import com.andrerinas.openheadunit.connection.projection.SocketProjectionConnection
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class AudioSettingsRestartTest {
    private fun field(manager: CommManager, name: String, value: Any?) {
        CommManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(manager, value)
    }

    @Test fun `quick audio restart ignores unapplied session settings`() {
        val manager = mock(CommManager::class.java, CALLS_REAL_METHODS)
        val transport = mock(AapTransport::class.java)
        val audio = mock(AapAudio::class.java)
        field(manager, "transportLifecycleLock", Any())
        field(manager, "_transport", transport)
        `when`(transport.aapAudio).thenReturn(audio)
        `when`(audio.needsSessionRestart()).thenReturn(true)
        manager.restartAudio()
        verify(audio).restartAudio()
        verify(audio, never()).needsSessionRestart()
        verify(manager, never()).applyAudioSettings()
    }

    @Test fun `intentional restart consumes session accounting without advancing starvation streak`() {
        val manager = mock(CommManager::class.java, CALLS_REAL_METHODS)
        val settings = mock(Settings::class.java)
        field(manager, "settings", settings)
        field(manager, "sessionReachedHandshake", true)
        field(manager, "starvedSessionStreak", 2)
        val end = CommManager::class.java.getDeclaredMethod("noteSessionEnded", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, VideoStarvationPolicy.Link::class.java)
        end.isAccessible = true
        end.invoke(manager, false, true, null)
        val streak = CommManager::class.java.getDeclaredField("starvedSessionStreak").apply { isAccessible = true }
        val reached = CommManager::class.java.getDeclaredField("sessionReachedHandshake").apply { isAccessible = true }
        assertEquals(2, streak.get(manager))
        assertEquals(false, reached.get(manager))
        verifyNoInteractions(settings)
    }

    @Test fun `a starved session with no radio link leaves the streak and the settings alone`() {
        val manager = mock(CommManager::class.java, CALLS_REAL_METHODS)
        val settings = mock(Settings::class.java)
        field(manager, "settings", settings)
        field(manager, "sessionReachedHandshake", true)
        field(manager, "starvedSessionStreak", 2)
        val end = CommManager::class.java.getDeclaredMethod("noteSessionEnded", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, VideoStarvationPolicy.Link::class.java)
        end.isAccessible = true
        end.invoke(manager, false, false, null)
        val streak = CommManager::class.java.getDeclaredField("starvedSessionStreak").apply { isAccessible = true }
        assertEquals(2, streak.get(manager))
        verifyNoInteractions(settings)
    }

    private fun noteEnded(manager: CommManager, link: VideoStarvationPolicy.Link?) {
        val end = CommManager::class.java.getDeclaredMethod("noteSessionEnded", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, VideoStarvationPolicy.Link::class.java)
        end.isAccessible = true
        end.invoke(manager, false, false, link)
    }

    private fun streakOf(manager: CommManager): Any? =
        CommManager::class.java.getDeclaredField("starvedSessionStreak").apply { isAccessible = true }.get(manager)

    @Test fun `a starved session on its streak's link caps that link only`() {
        val manager = mock(CommManager::class.java, CALLS_REAL_METHODS)
        val settings = mock(Settings::class.java)
        val other = VideoStarvationPolicy.Link(VideoStarvationPolicy.Route.OTHER)
        field(manager, "settings", settings)
        field(manager, "sessionReachedHandshake", true)
        field(manager, "starvedSessionStreak", 3)
        field(manager, "starvedStreakLink", other)
        noteEnded(manager, other)
        assertEquals(4, streakOf(manager))
        val order = inOrder(settings)
        order.verify(settings).videoProfileStarvationCapLinks = setOf("OTHER|")
        order.verify(settings).videoProfileStarvationCapStored = true
    }

    @Test fun `a starved session on another link starts its own streak`() {
        val manager = mock(CommManager::class.java, CALLS_REAL_METHODS)
        val settings = mock(Settings::class.java)
        field(manager, "settings", settings)
        field(manager, "sessionReachedHandshake", true)
        field(manager, "starvedSessionStreak", 2)
        field(manager, "starvedStreakLink", VideoStarvationPolicy.Link(VideoStarvationPolicy.Route.OTHER))
        noteEnded(manager, VideoStarvationPolicy.Link(VideoStarvationPolicy.Route.P2P_GROUP, VideoStarvationPolicy.Band.GHZ_5_UP))
        assertEquals(1, streakOf(manager))
        verifyNoInteractions(settings)
    }

    @Test fun `the earned cap applies only to the link it names`() {
        val manager = mock(CommManager::class.java, CALLS_REAL_METHODS)
        val settings = mock(Settings::class.java)
        val conn = mock(SocketProjectionConnection::class.java)
        `when`(settings.videoProfileStarvationCapStored).thenReturn(true)
        `when`(settings.videoProfileStarvationCapLinks).thenReturn(setOf("STATION|GHZ_2_4"))
        field(manager, "settings", settings)
        field(manager, "_connection", conn)
        field(manager, "sessionLink", conn to VideoStarvationPolicy.Link(VideoStarvationPolicy.Route.P2P_GROUP, VideoStarvationPolicy.Band.GHZ_5_UP))
        assertFalse(manager.linkProvedTooSlow)
        field(manager, "sessionLink", conn to VideoStarvationPolicy.Link(VideoStarvationPolicy.Route.STATION, VideoStarvationPolicy.Band.GHZ_2_4))
        assertTrue(manager.linkProvedTooSlow)
        field(manager, "sessionLink", null)
        assertTrue(manager.linkProvedTooSlow)
    }
}
