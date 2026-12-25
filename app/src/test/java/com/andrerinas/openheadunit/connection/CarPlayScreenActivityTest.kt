package com.andrerinas.openheadunit.connection

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.andrerinas.openheadunit.connection.carkey.CarKeysManager
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxViewFit
import com.andrerinas.openheadunit.utils.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The shared CarPlay screen, on a plain layout: no App, no session. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w1000dp-h600dp-land-mdpi")
class CarPlayScreenActivityTest {

    class TestScreen : CarPlayScreenActivity() {
        companion object {
            var hasSession = true
        }

        var videoSize: Pair<Int, Int>? = null
        lateinit var picture: View
        lateinit var root: FrameLayout

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(androidx.appcompat.R.style.Theme_AppCompat)
            super.onCreate(savedInstanceState)
            root = FrameLayout(this)
            picture = View(this)
            root.addView(picture, FrameLayout.LayoutParams(1, 1))
            setContentView(root)
            bindScreen(root, picture)
            if (hasSession) attachSurface()
        }

        val keyLog = mutableListOf<String>()
        override val carKeys = object : CarKeysManager() {
            override fun onSessionStarted(context: Context, carPlay: Boolean) { keyLog += "start carplay=$carPlay" }
            override fun onSessionEnded() { keyLog += "end" }
        }

        override fun currentVideoSize() = videoSize
        override fun onSurfaceReady(width: Int, height: Int) = Unit
        override fun endSession() = Unit
    }

    private lateinit var controller: ActivityController<TestScreen>
    private lateinit var settings: Settings
    private var originalTarget = 0

    private val hiddenFlags = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION

    private fun hidden(): Boolean =
        controller.get().window.decorView.systemUiVisibility and hiddenFlags == hiddenFlags

    private fun create(mode: Settings.FullscreenMode, resume: Boolean = true) {
        val app = RuntimeEnvironment.getApplication()
        originalTarget = app.applicationInfo.targetSdkVersion
        app.applicationInfo.targetSdkVersion = 36
        settings = Settings(app)
        settings.fullscreenMode = mode
        controller = Robolectric.buildActivity(TestScreen::class.java)
        if (resume) controller.setup() else controller.create()
    }

    @After
    fun tearDown() {
        TestScreen.hasSession = true
        if (::controller.isInitialized) controller.pause().stop().destroy()
        RuntimeEnvironment.getApplication().applicationInfo.targetSdkVersion = originalTarget
    }

    @Test
    fun `immersive hides the bars at create, before the first resume`() {
        create(Settings.FullscreenMode.IMMERSIVE, resume = false)
        assertTrue(hidden())
    }

    @Test
    fun `none keeps the bars`() {
        create(Settings.FullscreenMode.NONE)
        assertFalse(hidden())
    }

    @Test
    fun `a mode changed during the session applies on resume`() {
        create(Settings.FullscreenMode.NONE)
        settings.fullscreenMode = Settings.FullscreenMode.IMMERSIVE
        assertFalse(hidden())
        controller.pause().resume()
        assertTrue(hidden())
    }

    @Test
    fun `a mode changed during the session applies on window focus`() {
        create(Settings.FullscreenMode.NONE)
        settings.fullscreenMode = Settings.FullscreenMode.IMMERSIVE
        controller.get().onWindowFocusChanged(false)
        assertFalse(hidden())
        controller.get().onWindowFocusChanged(true)
        assertTrue(hidden())
    }

    @Test
    fun `the picture refits when only the padding changes`() {
        create(Settings.FullscreenMode.NONE)
        val screen = controller.get()
        screen.videoSize = 1600 to 900
        screen.root.measure(
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
        )
        // A bounds change fits the picture; settle it, so the insets below start from a known size.
        screen.root.layout(0, 0, 900, 500)
        screen.root.layout(0, 0, 1000, 600)
        ShadowLooper.idleMainLooper()
        val fitMode = settings.videoFitMode
        fun expected(): Pair<Int, Int> {
            val root = screen.root
            val (cw, ch) = CarPlayBoxViewFit.contentSize(
                1000, 600, root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom,
            )
            return CarPlayBoxViewFit.size(cw, ch, 1600, 900, fitMode)
        }
        val first = expected()
        assertEquals(first, screen.picture.layoutParams.width to screen.picture.layoutParams.height)
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 100))
            .build()
        // Same bounds, new padding: only the insets callback can trigger the refit.
        ViewCompat.dispatchApplyWindowInsets(screen.root, insets)
        ShadowLooper.idleMainLooper()
        assertTrue(screen.root.paddingBottom >= 100)
        val second = expected()
        assertTrue(second != first)
        assertEquals(second, screen.picture.layoutParams.width to screen.picture.layoutParams.height)
    }

    @Test
    fun `resume starts the session key receivers and pause ends them`() {
        create(Settings.FullscreenMode.NONE)
        val screen = controller.get()
        assertEquals(listOf("start carplay=true"), screen.keyLog)
        controller.pause()
        assertEquals(listOf("start carplay=true", "end"), screen.keyLog)
        controller.resume()
        assertEquals(listOf("start carplay=true", "end", "start carplay=true"), screen.keyLog)
    }

    @Test
    fun `a screen with no live session starts no key receivers`() {
        TestScreen.hasSession = false
        create(Settings.FullscreenMode.NONE)
        controller.pause()
        assertEquals(emptyList<String>(), controller.get().keyLog)
    }
}
