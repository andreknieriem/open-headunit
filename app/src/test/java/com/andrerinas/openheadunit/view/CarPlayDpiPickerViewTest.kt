package com.andrerinas.openheadunit.view

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.utils.SystemOptimizer.DisplaySizePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CarPlayDpiPickerViewTest {

    private fun picker(stored: Int): CarPlayDpiPickerView {
        val c = Robolectric.buildActivity(AppCompatActivity::class.java)
        c.get().setTheme(R.style.AppTheme)
        val activity = c.setup().get()
        val root = FrameLayout(activity)
        activity.setContentView(root)
        val p = CarPlayDpiPickerView(activity)
        root.addView(p)
        p.configure(2400, 1080, DisplaySizePreset.STANDARD_9_10, stored, fresh = true)
        return p
    }

    private fun CarPlayDpiPickerView.tap(id: Int) { findViewById<View>(id).performClick() }
    private val CarPlayDpiPickerView.field get() = findViewById<TextView>(R.id.carplay_dpi_input)

    @Test fun `auto stays auto when advanced is opened and nothing is typed`() {
        val p = picker(0)
        p.tap(R.id.carplay_dpi_advanced_toggle)
        p.commitPendingInput()
        assertEquals(0, p.selectedDpi)
    }

    @Test fun `auto stays auto over a stored number`() {
        val p = picker(333)
        p.tap(R.id.carplay_dpi_btn_auto)
        p.commitPendingInput()
        assertEquals(0, p.selectedDpi)
    }

    @Test fun `auto wins over the old number in a field that has focus`() {
        val p = picker(333)
        assertTrue("setup: the field took focus", p.field.requestFocus())
        p.tap(R.id.carplay_dpi_btn_auto)
        assertTrue("setup: the field kept focus", p.field.hasFocus())
        assertEquals("setup: auto was picked", 0, p.selectedDpi)
        p.commitPendingInput()
        assertEquals(0, p.selectedDpi)
    }

    @Test fun `a typed number is kept`() {
        val p = picker(0)
        p.tap(R.id.carplay_dpi_advanced_toggle)
        p.field.requestFocus()
        p.field.text = "150"
        p.commitPendingInput()
        assertEquals(150, p.selectedDpi)
    }
}
