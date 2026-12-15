package com.andrerinas.openheadunit.main.settings

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.view.PerformanceOverlayField
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class OverlayLineAdapterTest {

    private val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)

    @Test
    fun `a field with no line row is not bound and keeps its slot after a move`() {
        val lines = listOf(
            OverlayLine(PerformanceOverlayField.FPS, R.string.overlay_field_fps, null),
            OverlayLine(PerformanceOverlayField.TEMP, R.string.overlay_field_temperature, null),
            OverlayLine(PerformanceOverlayField.FRAME, R.string.overlay_field_frame_age, null)
        ).associateBy { it.field }
        var saved: List<PerformanceOverlayField>? = null
        val adapter = OverlayLineAdapter(
            listOf(PerformanceOverlayField.FPS, PerformanceOverlayField.CPU, PerformanceOverlayField.TEMP, PerformanceOverlayField.FRAME),
            lines, { true }, { _, _ -> }, { saved = it }
        )
        val parent = FrameLayout(context)
        assertEquals(3, adapter.itemCount)

        val holders = (0 until 3).map { adapter.onCreateViewHolder(parent, 0) }
        holders.forEachIndexed { i, h -> adapter.onBindViewHolder(h, i) }
        assertEquals(
            listOf("FPS", "Temperature", "Frame age"),
            holders.map { it.name.text.toString() }
        )
        assertEquals(View.INVISIBLE, holders[2].btnMoveDown.visibility)

        adapter.swapItems(0, 1)
        assertEquals(
            listOf(PerformanceOverlayField.TEMP, PerformanceOverlayField.CPU, PerformanceOverlayField.FPS, PerformanceOverlayField.FRAME),
            saved
        )
        adapter.onBindViewHolder(holders[0], 0)
        assertEquals("Temperature", holders[0].name.text.toString())
    }
}
