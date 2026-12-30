package com.andrerinas.openheadunit.main

import android.app.Application
import android.app.Instrumentation
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.main.settings.SettingsAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** The position screen itself: its sliders, its preview's text size and its drag. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [23])
class OverlayPositionFragmentTest {

    private fun open(): OverlayPositionFragment {
        // App.onCreate needs a native library directory the JVM lacks, so attach one without it.
        val base = RuntimeEnvironment.getApplication().baseContext
        val app = Instrumentation.newApplication(App::class.java, base)
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(base, "mPackageInfo"), "mApplication", app)

        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        controller.get().setTheme(R.style.AppTheme)
        val activity = controller.setup().get()
        val fragment = OverlayPositionFragment()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
        idle()
        return fragment
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    private fun <T> field(fragment: OverlayPositionFragment, name: String): T =
        ReflectionHelpers.getField(fragment, name)

    private fun redraw(fragment: OverlayPositionFragment) {
        ReflectionHelpers.callInstanceMethod<Unit>(fragment, "updateSettingsList")
        idle()
    }

    private fun xRow(fragment: OverlayPositionFragment) =
        field<SettingsAdapter>(fragment, "settingsAdapter").currentList
            .single { it.stableId == "overlayX" } as SettingItem.SliderSettingEntry

    @Test fun `a slider bound before an equal redraw still updates the row the list holds`() {
        val fragment = open()
        ReflectionHelpers.setField(fragment, "pendingX", 100)
        redraw(fragment)
        val bound = xRow(fragment)
        redraw(fragment)

        bound.onValueChanged(99f)

        assertEquals("99%", xRow(fragment).value)
        assertEquals(99f, xRow(fragment).sliderValue)
    }

    @Test fun `the preview keeps the system font size`() {
        RuntimeEnvironment.setFontScale(1.3f)
        val preview = field<TextView>(open(), "overlay")
        assertEquals(1.3f, preview.context.resources.configuration.fontScale)
    }

    @Test fun `lifting the dragging finger does not hand the drag to another one`() {
        val fragment = open()
        val box = fragment.requireView().findViewById<View>(R.id.preview_box)
        fun send(action: Int, vararg fingers: Triple<Int, Float, Float>) {
            val properties = fingers.map { f -> MotionEvent.PointerProperties().apply { id = f.first } }
            val coords = fingers.map { f -> MotionEvent.PointerCoords().apply { x = f.second; y = f.third } }
            val event = MotionEvent.obtain(0L, 0L, action, fingers.size, properties.toTypedArray(),
                coords.toTypedArray(), 0, 0, 1f, 1f, 0, 0, 0, 0)
            box.dispatchTouchEvent(event)
            event.recycle()
        }
        val first = Triple(0, 60f, 60f)
        val second = Triple(1, 200f, 120f)

        send(MotionEvent.ACTION_DOWN, Triple(0, 10f, 10f))
        send(MotionEvent.ACTION_MOVE, first)
        val x = field<Int>(fragment, "pendingX")
        assertTrue("the drag moved the box", x > 0)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), first, second)
        send(MotionEvent.ACTION_POINTER_UP, first, second)
        send(MotionEvent.ACTION_MOVE, second)

        assertEquals(x, field<Int>(fragment, "pendingX"))
    }
}
