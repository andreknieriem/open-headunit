package com.andrerinas.openheadunit.utils

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOrientationPolicyTest {

    private fun normalisation(
        setting: Settings.ScreenOrientation,
        landscape: Boolean = false,
        portrait: Boolean = false,
    ) = ScreenOrientationPolicy.normalisation(setting, landscape, portrait)

    @Test
    fun `an explicit orientation ignores what the configuration says`() {
        assertEquals(
            ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            normalisation(Settings.ScreenOrientation.LANDSCAPE, portrait = true)
        )
        assertEquals(
            ScreenOrientationPolicy.Normalisation.PORTRAIT,
            normalisation(Settings.ScreenOrientation.PORTRAIT, landscape = true)
        )
    }

    @Test
    fun `a reversed orientation normalises like its forward twin`() {
        assertEquals(
            normalisation(Settings.ScreenOrientation.LANDSCAPE),
            normalisation(Settings.ScreenOrientation.LANDSCAPE_REVERSE)
        )
        assertEquals(
            normalisation(Settings.ScreenOrientation.PORTRAIT),
            normalisation(Settings.ScreenOrientation.PORTRAIT_REVERSE)
        )
    }

    // The rig runs AUTO/SYSTEM, and the surface path used to omit this fallback entirely: it took
    // the four explicit settings only, so on the rig every surface reading was left as it came.
    @Test
    fun `auto and system take the orientation the configuration is in`() {
        assertEquals(
            ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            normalisation(Settings.ScreenOrientation.AUTO, landscape = true)
        )
        assertEquals(
            ScreenOrientationPolicy.Normalisation.PORTRAIT,
            normalisation(Settings.ScreenOrientation.SYSTEM, portrait = true)
        )
    }

    @Test
    fun `a configuration in neither orientation leaves the reading alone`() {
        assertEquals(
            ScreenOrientationPolicy.Normalisation.AS_READ,
            normalisation(Settings.ScreenOrientation.AUTO)
        )
        val read = ScreenOrientationPolicy.normalise(1080, 2400, ScreenOrientationPolicy.Normalisation.AS_READ)
        assertEquals(1080, read.width)
        assertEquals(2400, read.height)
    }

    // Measured: a 2400x1080 phone reported its window content as the portrait 1080x2400 for 61 ms
    // and the head unit announced a portrait resolution from it.
    @Test
    fun `a portrait window reading becomes the landscape canvas`() {
        val turned = ScreenOrientationPolicy.normalise(1080, 2400, ScreenOrientationPolicy.Normalisation.LANDSCAPE)
        assertEquals(2400, turned.width)
        assertEquals(1080, turned.height)
    }

    @Test
    fun `a reading already the right way up is left as it is`() {
        val turned = ScreenOrientationPolicy.normalise(1440, 720, ScreenOrientationPolicy.Normalisation.LANDSCAPE)
        assertEquals(1440, turned.width)
        assertEquals(720, turned.height)
    }

    private fun normalisation(
        setting: Settings.ScreenOrientation,
        landscape: Boolean = false,
        portrait: Boolean = false,
        ourWindow: Boolean,
        remembered: ScreenOrientationPolicy.Normalisation?,
    ) = ScreenOrientationPolicy.normalisation(setting, landscape, portrait, ourWindow, remembered)

    // Measured on a Note8 locked to landscape: a reconnect that landed behind the keyguard read the
    // keyguard's portrait configuration, announced 1080x1920 and locked it, and the projection then
    // came up in landscape around a portrait stream.
    @Test
    fun `a configuration that is not one of our windows gives way to the shape last projected`() {
        assertEquals(
            ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            normalisation(
                Settings.ScreenOrientation.SYSTEM, portrait = true,
                ourWindow = false, remembered = ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            )
        )
        assertEquals(
            ScreenOrientationPolicy.Normalisation.PORTRAIT,
            normalisation(
                Settings.ScreenOrientation.AUTO, landscape = true,
                ourWindow = false, remembered = ScreenOrientationPolicy.Normalisation.PORTRAIT,
            )
        )
    }

    @Test
    fun `one of our windows describes the projection, so its configuration still decides`() {
        assertEquals(
            ScreenOrientationPolicy.Normalisation.PORTRAIT,
            normalisation(
                Settings.ScreenOrientation.SYSTEM, portrait = true,
                ourWindow = true, remembered = ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            )
        )
    }

    @Test
    fun `with nothing projected yet the configuration is all there is`() {
        assertEquals(
            ScreenOrientationPolicy.Normalisation.PORTRAIT,
            normalisation(Settings.ScreenOrientation.SYSTEM, portrait = true, ourWindow = false, remembered = null)
        )
        assertEquals(
            ScreenOrientationPolicy.Normalisation.AS_READ,
            normalisation(Settings.ScreenOrientation.AUTO, ourWindow = false, remembered = null)
        )
    }

    @Test
    fun `an explicit orientation ignores the remembered shape too`() {
        assertEquals(
            ScreenOrientationPolicy.Normalisation.PORTRAIT,
            normalisation(
                Settings.ScreenOrientation.PORTRAIT_REVERSE, landscape = true,
                ourWindow = false, remembered = ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            )
        )
    }

    @Test
    fun `a lit, unlocked, started window of ours describes the projection`() {
        assertTrue(ScreenOrientationPolicy.describesProjection(
            startedActivity = true, pictureInPicture = false, screenInteractive = true, keyguardLocked = false,
        ))
    }

    // Measured: the projection activity was resumed for 140 ms behind the keyguard, and service
    // discovery ran inside that window reading the keyguard's portrait.
    @Test
    fun `our window behind the keyguard does not describe the projection`() {
        assertFalse(ScreenOrientationPolicy.describesProjection(
            startedActivity = true, pictureInPicture = false, screenInteractive = true, keyguardLocked = true,
        ))
    }

    @Test
    fun `a dark screen, another app in front or picture-in-picture do not describe it either`() {
        assertFalse(ScreenOrientationPolicy.describesProjection(
            startedActivity = true, pictureInPicture = false, screenInteractive = false, keyguardLocked = false,
        ))
        assertFalse(ScreenOrientationPolicy.describesProjection(
            startedActivity = false, pictureInPicture = false, screenInteractive = true, keyguardLocked = false,
        ))
        assertFalse(ScreenOrientationPolicy.describesProjection(
            startedActivity = true, pictureInPicture = true, screenInteractive = true, keyguardLocked = false,
        ))
    }

    // A unit that cannot read its power or keyguard state keeps the behaviour it had.
    @Test
    fun `an unreadable screen or keyguard state is not held against the reading`() {
        assertTrue(ScreenOrientationPolicy.describesProjection(
            startedActivity = true, pictureInPicture = false, screenInteractive = null, keyguardLocked = null,
        ))
    }

    @Test
    fun `a stored canvas remembers the shape it was drawn in`() {
        assertEquals(ScreenOrientationPolicy.Normalisation.LANDSCAPE, ScreenOrientationPolicy.shapeOf(2220, 1080))
        assertEquals(ScreenOrientationPolicy.Normalisation.PORTRAIT, ScreenOrientationPolicy.shapeOf(1080, 2094))
    }

    @Test
    fun `a missing or square canvas remembers nothing`() {
        assertNull(ScreenOrientationPolicy.shapeOf(0, 0))
        assertNull(ScreenOrientationPolicy.shapeOf(2220, 0))
        assertNull(ScreenOrientationPolicy.shapeOf(1080, 1080))
    }

    // Measured in the car 2026-10-22 16:43: a session started on a unit whose rotation was locked
    // portrait came up portrait, and holding it there kept it portrait after rotation was turned
    // on. SYSTEM follows the system, and a turn to the other shape redraws the session instead.
    @Test
    fun `system holds no session shape`() {
        assertNull(ScreenOrientationPolicy.sessionOrientation(Settings.ScreenOrientation.SYSTEM, negotiatedLandscape = true))
        assertNull(ScreenOrientationPolicy.sessionOrientation(Settings.ScreenOrientation.SYSTEM, negotiatedLandscape = false))
    }

    private fun redraws(
        negotiated: ScreenOrientationPolicy.Normalisation? = ScreenOrientationPolicy.Normalisation.PORTRAIT,
        window: ScreenOrientationPolicy.Normalisation? = ScreenOrientationPolicy.Normalisation.LANDSCAPE,
        readingIsOurs: Boolean = true,
        setting: Settings.ScreenOrientation = Settings.ScreenOrientation.SYSTEM,
        alreadyRedrawnFor: ScreenOrientationPolicy.Normalisation? = null,
    ) = ScreenOrientationPolicy.redrawsSession(setting, negotiated, window, readingIsOurs, alreadyRedrawnFor)

    @Test
    fun `a session whose own window turns to the other shape is redrawn`() {
        assertTrue(redraws())
        assertTrue(redraws(
            negotiated = ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            window = ScreenOrientationPolicy.Normalisation.PORTRAIT,
        ))
    }

    // Reverse landscape is still landscape: the stream fits it as it is.
    @Test
    fun `a window still in the negotiated shape keeps its session`() {
        assertFalse(redraws(window = ScreenOrientationPolicy.Normalisation.PORTRAIT))
    }

    // Android 16 and later ignore a forced orientation on a large screen, so the window can stay in
    // a shape the setting will never negotiate. A redraw there repeats on every reconnect.
    @Test
    fun `a forced orientation the window does not follow keeps its session`() {
        val landscape = ScreenOrientationPolicy.Normalisation.LANDSCAPE
        val portrait = ScreenOrientationPolicy.Normalisation.PORTRAIT
        for (setting in listOf(Settings.ScreenOrientation.LANDSCAPE, Settings.ScreenOrientation.LANDSCAPE_REVERSE)) {
            assertFalse("$setting", redraws(negotiated = landscape, window = portrait, setting = setting))
        }
        for (setting in listOf(Settings.ScreenOrientation.PORTRAIT, Settings.ScreenOrientation.PORTRAIT_REVERSE)) {
            assertFalse("$setting", redraws(negotiated = portrait, window = landscape, setting = setting))
        }
    }

    @Test
    fun `a forced orientation changed during the session is redrawn in the new shape`() {
        assertTrue(redraws(
            negotiated = ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            window = ScreenOrientationPolicy.Normalisation.PORTRAIT,
            setting = Settings.ScreenOrientation.PORTRAIT,
        ))
        assertTrue(redraws(
            negotiated = ScreenOrientationPolicy.Normalisation.PORTRAIT,
            window = ScreenOrientationPolicy.Normalisation.LANDSCAPE,
            setting = Settings.ScreenOrientation.LANDSCAPE,
        ))
    }

    // The keyguard is portrait whatever the mount, and is gone again a moment later.
    @Test
    fun `a turn read behind the keyguard, in the dark or in picture-in-picture keeps the session`() {
        assertFalse(redraws(readingIsOurs = false))
    }


    // A session that came back in the old shape would otherwise be redrawn on every landing.
    @Test
    fun `a window shape is redrawn for once`() {
        assertFalse(redraws(alreadyRedrawnFor = ScreenOrientationPolicy.Normalisation.LANDSCAPE))
        assertTrue(redraws(alreadyRedrawnFor = ScreenOrientationPolicy.Normalisation.PORTRAIT))
    }

    @Test
    fun `an unknown negotiated or window shape keeps the session`() {
        assertFalse(redraws(negotiated = null))
        assertFalse(redraws(window = null))
        assertFalse(redraws(window = null, alreadyRedrawnFor = ScreenOrientationPolicy.Normalisation.LANDSCAPE))
    }

    @Test
    fun `auto keeps the hold it already had`() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            ScreenOrientationPolicy.sessionOrientation(Settings.ScreenOrientation.AUTO, negotiatedLandscape = true)
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ScreenOrientationPolicy.sessionOrientation(Settings.ScreenOrientation.AUTO, negotiatedLandscape = false)
        )
    }

    @Test
    fun `an explicit orientation is applied as set, with no session hold`() {
        for (setting in listOf(
            Settings.ScreenOrientation.LANDSCAPE,
            Settings.ScreenOrientation.LANDSCAPE_REVERSE,
            Settings.ScreenOrientation.PORTRAIT,
            Settings.ScreenOrientation.PORTRAIT_REVERSE,
        )) {
            assertNull(
                "setting=$setting",
                ScreenOrientationPolicy.sessionOrientation(setting, negotiatedLandscape = true)
            )
        }
    }

    private val forced = listOf(
        Settings.ScreenOrientation.LANDSCAPE, Settings.ScreenOrientation.LANDSCAPE_REVERSE,
        Settings.ScreenOrientation.PORTRAIT, Settings.ScreenOrientation.PORTRAIT_REVERSE,
    )

    @Test
    fun `a forced orientation acts as system on a large screen from Android 16`() {
        for (setting in forced) {
            assertEquals("$setting", Settings.ScreenOrientation.SYSTEM, ScreenOrientationPolicy.effective(setting, 36, 600, multiWindow = false))
            assertEquals("$setting", Settings.ScreenOrientation.SYSTEM, ScreenOrientationPolicy.effective(setting, 37, 800, multiWindow = false))
        }
    }

    @Test
    fun `a forced orientation in split screen or free form acts as system`() {
        for (setting in forced) {
            assertEquals("$setting", Settings.ScreenOrientation.SYSTEM, ScreenOrientationPolicy.effective(setting, 35, 400, multiWindow = true))
            assertEquals("$setting", Settings.ScreenOrientation.SYSTEM, ScreenOrientationPolicy.effective(setting, 24, 320, multiWindow = true))
        }
    }

    @Test
    fun `split screen counts from Android 7 and never in picture-in-picture`() {
        assertFalse(ScreenOrientationPolicy.splitOrFreeform(23, inMultiWindowMode = true, inPictureInPicture = false))
        assertTrue(ScreenOrientationPolicy.splitOrFreeform(24, inMultiWindowMode = true, inPictureInPicture = false))
        assertFalse(ScreenOrientationPolicy.splitOrFreeform(30, inMultiWindowMode = true, inPictureInPicture = true))
        assertFalse(ScreenOrientationPolicy.splitOrFreeform(30, inMultiWindowMode = false, inPictureInPicture = false))
    }

    @Test
    fun `a forced orientation stays on Android 15 or a screen under 600dp`() {
        for (setting in forced) {
            assertEquals("$setting", setting, ScreenOrientationPolicy.effective(setting, 35, 800, multiWindow = false))
            assertEquals("$setting", setting, ScreenOrientationPolicy.effective(setting, 36, 599, multiWindow = false))
        }
    }

    @Test
    fun `auto and system never change`() {
        for (setting in listOf(Settings.ScreenOrientation.AUTO, Settings.ScreenOrientation.SYSTEM)) {
            assertEquals(setting, ScreenOrientationPolicy.effective(setting, 36, 800, multiWindow = false))
            assertEquals(setting, ScreenOrientationPolicy.effective(setting, 36, 800, multiWindow = true))
        }
    }

    // The window is portrait and the stream was announced from it, so the session is not redrawn.
    @Test
    fun `a forced landscape session in a portrait large window is announced portrait and kept`() {
        val portrait = ScreenOrientationPolicy.Normalisation.PORTRAIT
        val effective = ScreenOrientationPolicy.effective(Settings.ScreenOrientation.LANDSCAPE, 36, 700, multiWindow = false)
        assertEquals(portrait, ScreenOrientationPolicy.normalisation(effective, configLandscape = false, configPortrait = true))
        assertFalse(redraws(negotiated = portrait, window = portrait, setting = effective))
    }

    @Test
    fun `a forced landscape session in a split screen pane is announced portrait and kept`() {
        val portrait = ScreenOrientationPolicy.Normalisation.PORTRAIT
        val effective = ScreenOrientationPolicy.effective(Settings.ScreenOrientation.LANDSCAPE, 35, 400, multiWindow = true)
        assertEquals(portrait, ScreenOrientationPolicy.normalisation(effective, configLandscape = false, configPortrait = true))
        assertFalse(redraws(negotiated = portrait, window = portrait, setting = effective))
    }

    // Measured: a split pane whose bounds read landscape (630x624) drew in a portrait 534x576 area.
    @Test
    fun `a near square split pane drawn portrait is read portrait`() {
        val landscape = android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val portrait = android.content.res.Configuration.ORIENTATION_PORTRAIT
        val read = ScreenOrientationPolicy.windowOrientation(landscape, multiWindow = true, drawnW = 534, drawnH = 576)
        assertEquals(portrait, read)
        val effective = ScreenOrientationPolicy.effective(Settings.ScreenOrientation.LANDSCAPE, 36, 400, multiWindow = true)
        val window = ScreenOrientationPolicy.normalisation(
            effective, configLandscape = read == landscape, configPortrait = read == portrait,
        )
        assertTrue(redraws(negotiated = ScreenOrientationPolicy.Normalisation.LANDSCAPE, window = window, setting = effective))
        assertFalse(redraws(negotiated = ScreenOrientationPolicy.Normalisation.PORTRAIT, window = window, setting = effective))
    }

    @Test
    fun `full screen, a square pane and an unmeasured pane keep the configuration`() {
        val landscape = android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val portrait = android.content.res.Configuration.ORIENTATION_PORTRAIT
        fun read(config: Int, multiWindow: Boolean, w: Int, h: Int) =
            ScreenOrientationPolicy.windowOrientation(config, multiWindow, w, h)
        assertEquals(landscape, read(landscape, false, 1280, 800))
        assertEquals(landscape, read(landscape, false, 534, 576))
        assertEquals(landscape, read(landscape, true, 600, 600))
        assertEquals(landscape, read(landscape, true, 0, 576))
        assertEquals(landscape, read(landscape, true, 534, 0))
        assertEquals(portrait, read(portrait, true, 640, 760))
        assertEquals(landscape, read(portrait, true, 576, 534))
    }
}
