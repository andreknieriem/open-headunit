package com.andrerinas.openheadunit.view

import com.andrerinas.openheadunit.input.TouchCoordinate
import com.andrerinas.openheadunit.utils.ProjectionGeometryPolicy
import kotlin.math.roundToInt

/** The encoded frame and its active touch area, fitted to the launcher's measured content bounds. */
internal data class EmbeddedProjectionFit(
    val scaleX: Float, val scaleY: Float,
    val left: Float, val top: Float, val width: Float, val height: Float,
    val inputWidth: Int, val inputHeight: Int,
) {
    fun contains(x: Float, y: Float) = x >= left && x < left + width && y >= top && y < top + height

    fun touchAt(x: Float, y: Float, mirror: Boolean): TouchCoordinate {
        val horizontal = ((x - left) / width).coerceIn(0f, 1f)
        val vertical = ((y - top) / height).coerceIn(0f, 1f)
        return TouchCoordinate(
            ((if (mirror) 1f - horizontal else horizontal) * inputWidth).roundToInt(),
            (vertical * inputHeight).roundToInt(),
        )
    }

    companion object {
        fun calculate(
            panelWidth: Int, panelHeight: Int, decodedWidth: Int, decodedHeight: Int,
            negotiatedWidth: Int, negotiatedHeight: Int, marginWidth: Int, marginHeight: Int,
            pixelAspectRatioE4: Int, cover: Boolean,
            touchWidth: Int = negotiatedWidth, touchHeight: Int = negotiatedHeight,
        ): EmbeddedProjectionFit? {
            if (panelWidth <= 0 || panelHeight <= 0 || decodedWidth <= 0 || decodedHeight <= 0 ||
                marginWidth !in 0 until negotiatedWidth || marginHeight !in 0 until negotiatedHeight
            ) return null

            val activeFractionX = (negotiatedWidth - marginWidth).toFloat() / negotiatedWidth
            val activeFractionY = (negotiatedHeight - marginHeight).toFloat() / negotiatedHeight
            // The phone keeps using the pixel shape from service discovery across a window handoff.
            val par = pixelAspectRatioE4.takeIf { it > 0 } ?: ProjectionGeometryPolicy.SQUARE_PIXELS_E4
            val frameWidth = decodedWidth.toFloat() * par / ProjectionGeometryPolicy.SQUARE_PIXELS_E4
            val frameHeight = decodedHeight.toFloat()
            val activeWidth = frameWidth * activeFractionX
            val activeHeight = frameHeight * activeFractionY
            val fitX = panelWidth / activeWidth
            val fitY = panelHeight / activeHeight
            val fit = if (cover) maxOf(fitX, fitY) else minOf(fitX, fitY)
            val width = activeWidth * fit
            val height = activeHeight * fit
            return EmbeddedProjectionFit(
                frameWidth * fit / panelWidth, frameHeight * fit / panelHeight,
                (panelWidth - width) / 2f, (panelHeight - height) / 2f, width, height,
                (touchWidth * activeFractionX).roundToInt(), (touchHeight * activeFractionY).roundToInt(),
            )
        }
    }
}
