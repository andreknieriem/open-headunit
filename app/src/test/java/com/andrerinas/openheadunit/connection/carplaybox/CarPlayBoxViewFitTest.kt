package com.andrerinas.openheadunit.connection.carplaybox

import com.andrerinas.openheadunit.input.TouchCoordinateMapper
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayBoxViewFitTest {

    @Test
    fun `contain letterboxes a wide picture in a narrower container`() {
        assertEquals(1024 to 576, CarPlayBoxViewFit.size(1024, 600, 1280, 720, Settings.VideoFitMode.CONTAIN))
    }

    @Test
    fun `contain pillarboxes a portrait picture`() {
        assertEquals(337 to 600, CarPlayBoxViewFit.size(1024, 600, 720, 1280, Settings.VideoFitMode.CONTAIN))
    }

    @Test
    fun `cover crops instead`() {
        assertEquals(1066 to 600, CarPlayBoxViewFit.size(1024, 600, 1280, 720, Settings.VideoFitMode.COVER))
    }

    @Test
    fun `fill takes the whole container and an unknown size changes nothing`() {
        assertEquals(1024 to 600, CarPlayBoxViewFit.size(1024, 600, 1280, 720, Settings.VideoFitMode.FILL))
        assertEquals(1024 to 600, CarPlayBoxViewFit.size(1024, 600, 0, 0, Settings.VideoFitMode.CONTAIN))
    }

    @Test
    fun `zero padding leaves the content size and touch unchanged`() {
        assertEquals(1024 to 600, CarPlayBoxViewFit.contentSize(1024, 600, 0, 0, 0, 0))
        assertEquals(10f to 20f, CarPlayBoxViewFit.toContent(10f, 20f, 0, 0))
    }

    @Test
    fun `padding shrinks the content and the picture fits inside it`() {
        val (cw, ch) = CarPlayBoxViewFit.contentSize(1024, 600, 100, 40, 0, 60)
        assertEquals(924 to 500, cw to ch)
        assertEquals(888 to 500, CarPlayBoxViewFit.size(cw, ch, 1280, 720, Settings.VideoFitMode.CONTAIN))
        assertEquals(924 to 519, CarPlayBoxViewFit.size(cw, ch, 1280, 720, Settings.VideoFitMode.COVER))
        assertEquals(924 to 500, CarPlayBoxViewFit.size(cw, ch, 1280, 720, Settings.VideoFitMode.FILL))
    }

    @Test
    fun `padding larger than the container gives an empty content`() {
        assertEquals(0 to 0, CarPlayBoxViewFit.contentSize(100, 50, 80, 40, 80, 40))
    }

    @Test
    fun `a touch at the content corners and quarter maps to the picture with asymmetric padding`() {
        // Content is 924x500 at left 100, top 40. Fill maps it straight onto 1280x720.
        val (cw, ch) = CarPlayBoxViewFit.contentSize(1024, 600, 100, 40, 0, 60)
        fun map(rawX: Float, rawY: Float): Pair<Int, Int> {
            val (x, y) = CarPlayBoxViewFit.toContent(rawX, rawY, 100, 40)
            val c = TouchCoordinateMapper.map(x, y, cw.toFloat(), ch.toFloat(), 1280, 720, 0f, 0f, Settings.VideoFitMode.FILL, false)
            return c.x to c.y
        }
        assertEquals(0 to 0, map(100f, 40f))
        assertEquals(1280 to 720, map(1024f, 540f))
        assertEquals(320 to 180, map(100f + 231f, 40f + 125f))
    }

    @Test
    fun `the content centre maps to the picture centre in every mode`() {
        val (cw, ch) = CarPlayBoxViewFit.contentSize(1024, 600, 100, 40, 0, 60)
        val (x, y) = CarPlayBoxViewFit.toContent(100f + cw / 2f, 40f + ch / 2f, 100, 40)
        for (mode in Settings.VideoFitMode.values()) {
            val c = TouchCoordinateMapper.map(x, y, cw.toFloat(), ch.toFloat(), 1280, 720, 0f, 0f, mode, false)
            assertEquals(640 to 360, c.x to c.y)
        }
    }
}
