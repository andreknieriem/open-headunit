package com.andrerinas.openheadunit.connection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.andrerinas.openheadunit.connection.VideoStarvationPolicy.Band
import com.andrerinas.openheadunit.connection.VideoStarvationPolicy.Link
import com.andrerinas.openheadunit.connection.VideoStarvationPolicy.Route

class VideoStarvationPolicyTest {

    private fun streakAfter(vararg sessions: Pair<Boolean, Boolean>): Int =
        sessions.fold(0) { streak, (reachedHandshake, rendered) ->
            VideoStarvationPolicy.nextStreak(streak, reachedHandshake, rendered)
        }

    private val starved = true to false
    private val healthy = true to true
    private val neverConnected = false to false

    @Test
    fun `a starved session lengthens the streak`() {
        assertEquals(1, streakAfter(starved))
        assertEquals(3, streakAfter(starved, starved, starved))
    }

    @Test
    fun `a session with no radio link neither lengthens nor clears the streak`() {
        assertEquals(2, VideoStarvationPolicy.nextStreak(2, reachedHandshake = true, renderedAnyFrame = false, offRadio = true))
        assertEquals(2, VideoStarvationPolicy.nextStreak(2, reachedHandshake = true, renderedAnyFrame = true, offRadio = true))
    }

    @Test
    fun `a radio session is counted`() {
        assertEquals(3, VideoStarvationPolicy.nextStreak(2, true, false, offRadio = false))
        assertEquals(0, VideoStarvationPolicy.nextStreak(2, true, true, offRadio = false))
    }

    @Test
    fun `one rendered frame clears it`() {
        assertEquals(0, streakAfter(starved, starved, healthy))
    }

    @Test
    fun `a session that never handshook neither counts nor clears`() {
        assertEquals(2, streakAfter(starved, starved, neverConnected))
        assertEquals(0, streakAfter(neverConnected, neverConnected))
    }

    @Test
    fun `advises only once the run is long enough to mean something`() {
        assertFalse(VideoStarvationPolicy.shouldAdvise(0))
        assertFalse(VideoStarvationPolicy.shouldAdvise(1))
        assertFalse(VideoStarvationPolicy.shouldAdvise(2))
        assertTrue(VideoStarvationPolicy.shouldAdvise(3))
    }

    @Test
    fun `says it once, not on every reconnect after`() {
        // The 2.4GHz measurement produced 32 of these in under five minutes.
        val advised = (1..32).count { VideoStarvationPolicy.shouldAdvise(it) }

        assertEquals(1, advised)
    }

    // --- acting on the streak, not only reporting it ---------------------------------------------

    @Test
    fun `the cap holds for as long as the streak does, unlike the advice`() {
        assertFalse(VideoStarvationPolicy.shouldCap(2))
        assertTrue(VideoStarvationPolicy.shouldCap(3))
        // The advice is an edge and says itself once; the cap is a standing condition.
        for (streak in 4..32) {
            assertFalse("advice at $streak", VideoStarvationPolicy.shouldAdvise(streak))
            assertTrue("cap at $streak", VideoStarvationPolicy.shouldCap(streak))
        }
    }

    @Test
    fun `the cap and the advice agree on when the run is long enough`() {
        assertEquals(
            VideoStarvationPolicy.shouldAdvise(VideoStarvationPolicy.ADVISE_AFTER_STARVED_SESSIONS),
            VideoStarvationPolicy.shouldCap(VideoStarvationPolicy.ADVISE_AFTER_STARVED_SESSIONS)
        )
    }

    @Test
    fun `a capped session that renders clears the streak, which is why the cap is kept elsewhere`() {
        // The oscillation this guards: capping is what makes the session render, so a cap released
        // on a cleared streak would be earned again three sessions later, forever. shouldCap goes
        // false here on purpose and Settings.videoProfileStarvationCapStored is what does not.
        var streak = streakAfter(starved, starved, starved)
        assertTrue(VideoStarvationPolicy.shouldCap(streak))
        streak = VideoStarvationPolicy.nextStreak(streak, reachedHandshake = true, renderedAnyFrame = true)
        assertEquals(0, streak)
        assertFalse(VideoStarvationPolicy.shouldCap(streak))
    }

    @Test
    fun `a cleared streak can advise again on the next run`() {
        var streak = streakAfter(starved, starved, starved)
        assertTrue(VideoStarvationPolicy.shouldAdvise(streak))

        streak = VideoStarvationPolicy.nextStreak(streak, reachedHandshake = true, renderedAnyFrame = true)
        assertEquals(0, streak)

        repeat(VideoStarvationPolicy.ADVISE_AFTER_STARVED_SESSIONS) {
            streak = VideoStarvationPolicy.nextStreak(streak, reachedHandshake = true, renderedAnyFrame = false)
        }
        assertTrue(VideoStarvationPolicy.shouldAdvise(streak))
    }

    @Test
    fun `bandOf reads the frequency or says nothing`() {
        assertNull(VideoStarvationPolicy.bandOf(0))
        assertNull(VideoStarvationPolicy.bandOf(-1))
        assertEquals(Band.GHZ_2_4, VideoStarvationPolicy.bandOf(2437))
        assertEquals(Band.GHZ_5_UP, VideoStarvationPolicy.bandOf(5180))
        assertEquals(Band.GHZ_5_UP, VideoStarvationPolicy.bandOf(5955))
    }

    @Test
    fun `linkOf asks Nearby first, then the station, then the group`() {
        assertEquals(Link(Route.NEARBY), VideoStarvationPolicy.linkOf(true, true, true, 5180))
        assertEquals(Link(Route.STATION, Band.GHZ_2_4), VideoStarvationPolicy.linkOf(false, true, true, 2437))
        assertEquals(Link(Route.P2P_GROUP, Band.GHZ_5_UP), VideoStarvationPolicy.linkOf(false, false, true, 5180))
        assertEquals(Link(Route.P2P_GROUP), VideoStarvationPolicy.linkOf(false, false, true, 0))
        assertEquals(Link(Route.OTHER), VideoStarvationPolicy.linkOf(false, false, false, 2437))
    }

    @Test
    fun `sameIpv4 reads the WifiInfo int low octet first`() {
        val ip = byteArrayOf(192.toByte(), 168.toByte(), 1, 20)
        val asInt = 192 or (168 shl 8) or (1 shl 16) or (20 shl 24)
        assertTrue(VideoStarvationPolicy.sameIpv4(ip, asInt))
        assertFalse(VideoStarvationPolicy.sameIpv4(ip, asInt + (1 shl 24)))
        assertFalse(VideoStarvationPolicy.sameIpv4(ip, 0))
        assertFalse(VideoStarvationPolicy.sameIpv4(null, asInt))
        assertFalse(VideoStarvationPolicy.sameIpv4(ByteArray(16), asInt))
    }

    @Test
    fun `sameLink needs one route and tolerates an unread band`() {
        val g5 = Link(Route.STATION, Band.GHZ_5_UP)
        assertTrue(VideoStarvationPolicy.sameLink(g5, g5))
        assertTrue(VideoStarvationPolicy.sameLink(Link(Route.STATION), g5))
        assertTrue(VideoStarvationPolicy.sameLink(g5, Link(Route.STATION)))
        assertFalse(VideoStarvationPolicy.sameLink(Link(Route.STATION, Band.GHZ_2_4), g5))
        assertFalse(VideoStarvationPolicy.sameLink(Link(Route.STATION), Link(Route.P2P_GROUP)))
        assertFalse(VideoStarvationPolicy.sameLink(Link(Route.STATION), Link(Route.OTHER)))
    }

    @Test
    fun `a link survives encode and decode`() {
        for (route in Route.values()) for (band in listOf(null, Band.GHZ_2_4, Band.GHZ_5_UP)) {
            val link = Link(route, band)
            assertEquals(link, VideoStarvationPolicy.decode(VideoStarvationPolicy.encode(link)))
        }
        assertNull(VideoStarvationPolicy.decode("junk"))
        assertNull(VideoStarvationPolicy.decode("NOPE|GHZ_2_4"))
    }

    @Test
    fun `capsLink names the links the cap covers`() {
        val other = Link(Route.OTHER)
        val group5 = Link(Route.P2P_GROUP, Band.GHZ_5_UP)
        assertFalse(VideoStarvationPolicy.capsLink(false, emptySet(), other))
        assertTrue(VideoStarvationPolicy.capsLink(true, emptySet(), group5))
        assertTrue(VideoStarvationPolicy.capsLink(true, setOf("OTHER|"), other))
        assertFalse(VideoStarvationPolicy.capsLink(true, setOf("OTHER|"), group5))
        assertTrue(VideoStarvationPolicy.capsLink(true, setOf("STATION|GHZ_2_4"), Link(Route.STATION)))
        assertFalse(VideoStarvationPolicy.capsLink(true, setOf("STATION|GHZ_2_4"), Link(Route.STATION, Band.GHZ_5_UP)))
    }

    @Test
    fun `linksAfterCap adds a link, keeps a known one and falls back to every link at the bound`() {
        val other = Link(Route.OTHER)
        assertEquals(setOf("OTHER|"), VideoStarvationPolicy.linksAfterCap(false, emptySet(), other))
        assertEquals(setOf("OTHER|"), VideoStarvationPolicy.linksAfterCap(false, setOf("STATION|"), other))
        assertEquals(emptySet<String>(), VideoStarvationPolicy.linksAfterCap(true, emptySet(), other))
        assertEquals(setOf("OTHER|"), VideoStarvationPolicy.linksAfterCap(true, setOf("OTHER|"), other))
        assertEquals(setOf("STATION|", "OTHER|"), VideoStarvationPolicy.linksAfterCap(true, setOf("STATION|"), other))
        val four = setOf("STATION|GHZ_2_4", "STATION|GHZ_5_UP", "P2P_GROUP|GHZ_2_4", "P2P_GROUP|GHZ_5_UP")
        assertEquals(emptySet<String>(), VideoStarvationPolicy.linksAfterCap(true, four, other))
    }

    @Test
    fun `a starved session on another link starts a new streak`() {
        assertEquals(1, VideoStarvationPolicy.nextStreak(2, true, false, sameLink = false))
        assertEquals(0, VideoStarvationPolicy.nextStreak(2, true, true, sameLink = false))
        assertEquals(2, VideoStarvationPolicy.nextStreak(2, false, false, sameLink = false))
    }

    @Test
    fun `a cap earned on the unit's hotspot does not follow it to a 5 GHz group`() {
        val hotspot = Link(Route.OTHER)
        var streak = 0
        repeat(3) { streak = VideoStarvationPolicy.nextStreak(streak, true, false) }
        assertTrue(VideoStarvationPolicy.shouldCap(streak))
        val links = VideoStarvationPolicy.linksAfterCap(false, emptySet(), hotspot)
        assertTrue(VideoStarvationPolicy.capsLink(true, links, hotspot))
        assertFalse(VideoStarvationPolicy.capsLink(true, links, Link(Route.P2P_GROUP, Band.GHZ_5_UP)))
    }

    @Test
    fun `a station that alternates bands earns the cap on each band it starved on`() {
        val s24 = Link(Route.STATION, Band.GHZ_2_4)
        val s5 = Link(Route.STATION, Band.GHZ_5_UP)
        assertTrue(VideoStarvationPolicy.sameRoute(s24, s5))
        assertFalse(VideoStarvationPolicy.sameRoute(s24, Link(Route.P2P_GROUP, Band.GHZ_2_4)))
        var streak = 0
        var last: Link? = null
        var capped = false
        var links = emptySet<String>()
        for (link in listOf(s24, s5, s24, s5)) {
            val same = last?.let { VideoStarvationPolicy.sameRoute(it, link) } ?: true
            streak = VideoStarvationPolicy.nextStreak(streak, true, false, sameLink = same)
            last = link
            if (VideoStarvationPolicy.shouldCap(streak)) {
                links = VideoStarvationPolicy.linksAfterCap(capped, links, link)
                capped = true
            }
        }
        assertEquals(4, streak)
        assertTrue(VideoStarvationPolicy.capsLink(capped, links, s24))
        assertTrue(VideoStarvationPolicy.capsLink(capped, links, s5))
        assertFalse(VideoStarvationPolicy.capsLink(capped, links, Link(Route.P2P_GROUP, Band.GHZ_5_UP)))
    }
}
