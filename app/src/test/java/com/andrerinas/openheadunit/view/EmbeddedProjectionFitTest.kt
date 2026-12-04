package com.andrerinas.openheadunit.view

import com.andrerinas.openheadunit.input.TouchCoordinate
import org.junit.Assert.*
import org.junit.Test

class EmbeddedProjectionFitTest {
    @Test fun refittedPhoneCanvasFillsLauncherAndKeepsBothEdgesTappable() {
        fun tab(margins: Int) = EmbeddedProjectionFit.calculate(
            792, 864, 720, 1280, 720, 1280, 0, margins, 10000, cover = false,
        )!!
        // A phone still using the fullscreen layout must keep its complete navigation bar visible.
        assertEquals(486f, tab(0).width, 0.01f)
        // After the phone relays out, the encoded frame still has 1280 rows.
        val fit = tab(494)
        assertEquals(792f, fit.width, 1f)
        assertEquals(864f, fit.height, 1f)
        assertEquals(1f, (792 * fit.scaleX / 720) / (864 * fit.scaleY / 1280), 0.0001f)
        assertEquals(TouchCoordinate(0, 0), fit.touchAt(fit.left, fit.top, false))
        assertEquals(TouchCoordinate(720, 786), fit.touchAt(fit.left + fit.width, fit.top + fit.height, false))
    }

    @Test fun sessionStartedInTabKeepsItsPixelShapeInFullscreen() {
        fun fit(w: Int, h: Int) = EmbeddedProjectionFit.calculate(
            w, h, 720, 1280, 720, 1280, 0, 0, 16296, cover = false,
        )!!
        val tab = fit(792, 864)
        val full = fit(1080, 1680)
        assertEquals(792f, tab.width, 0.1f)
        assertEquals(864f, tab.height, 0.1f)
        assertEquals(1080f, full.width, 0.1f)
        assertEquals(1178.2f, full.height, 0.2f)
        assertEquals(tab.width / tab.height, full.width / full.height, 0.0001f)
        assertEquals(TouchCoordinate(360, 640), full.touchAt(540f, 840f, false))
    }

    @Test fun keepsFullscreenPixelShapeWhenSameStreamReturnsToNavigation() {
        fun fit(w: Int, h: Int) = EmbeddedProjectionFit.calculate(
            w, h, 720, 1280, 720, 1280, 0, 0, 11429, cover = false,
        )!!
        val full = fit(1080, 1680)
        val tab = fit(792, 864)
        assertEquals(1080f, full.width, 0.1f)
        assertEquals(1680f, full.height, 0.1f)
        assertEquals(full.width / full.height, tab.width / tab.height, 0.0001f)
        assertEquals(555.45f, tab.width, 0.1f)
        assertEquals(864f, tab.height, 0.1f)
        assertEquals(TouchCoordinate(360, 640), tab.touchAt(396f, 432f, false))
        assertEquals(TouchCoordinate(180, 640), tab.touchAt(tab.left + tab.width * 0.75f, 432f, true))
        assertFalse(tab.contains(10f, 432f))
        assertEquals(full, fit(1080, 1680))
    }

    @Test fun decodedPictureAndNegotiatedInputCanHaveDifferentSizes() {
        val fit = EmbeddedProjectionFit.calculate(792, 864, 360, 640, 720, 1280, 0, 160, 10000, false)!!
        assertEquals(864f * 720 / 1120, fit.width, 0.01f)
        assertEquals(864f, fit.height, 0.01f)
        assertEquals(720f / 1280, (792 * fit.scaleX) / (864 * fit.scaleY), 0.0001f)
        assertEquals(TouchCoordinate(540, 840),
            fit.touchAt(fit.left + 0.75f * fit.width, fit.top + 0.75f * fit.height, false))
    }

    @Test fun landscapeCoverCropsTheSidesAndMapsTheVisibleCentre() {
        val fit = EmbeddedProjectionFit.calculate(792, 864, 1280, 720, 1280, 720, 0, 0, 10000, true)!!
        assertEquals(1536f, fit.width, 0.001f)
        assertEquals(TouchCoordinate(640, 360), fit.touchAt(396f, 432f, false))
        assertTrue(fit.contains(0f, 1f))
    }

    @Test fun fallbackKeepsInputRangeFromServiceDiscovery() {
        val fit = EmbeddedProjectionFit.calculate(792, 864, 720, 1280, 720, 1280, 0, 0,
            10000, false, touchWidth = 1080, touchHeight = 1920)!!
        assertEquals(TouchCoordinate(540, 960), fit.touchAt(396f, 432f, false))
    }

    @Test fun waitsForValidLayoutAndActiveVideoArea() {
        assertNull(EmbeddedProjectionFit.calculate(0, 864, 720, 1280, 720, 1280, 0, 0, 10000, false))
        assertNull(EmbeddedProjectionFit.calculate(792, 864, 720, 1280, 720, 1280, 720, 0, 10000, false))
    }
}
