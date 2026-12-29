package com.andrerinas.openheadunit.connection

import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.app.SurfaceActivity
import com.andrerinas.openheadunit.connection.carkey.CarKeysManager
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxViewFit
import com.andrerinas.openheadunit.decoder.video.DecoderStopPolicy
import com.andrerinas.openheadunit.decoder.video.VideoSurfaceKind
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SystemUI
import com.andrerinas.openheadunit.view.IProjectionView
import com.andrerinas.openheadunit.view.ProjectionView

/**
 * What the box and the native CarPlay screens share: the window setup, the system bars, the picture
 * fit, the touch area, the surface hand-off and the OEM return. Each screen keeps its own session.
 */
abstract class CarPlayScreenActivity : SurfaceActivity(), IProjectionView.Callbacks {

    protected val settings: Settings by lazy { Settings(this) }
    protected open val carKeys: CarKeysManager by lazy { App.provide(this).carKeysManager }
    private val videoDecoder by lazy { App.provide(this).videoDecoder }
    private lateinit var container: FrameLayout
    private lateinit var picture: View
    private var projectionView: ProjectionView? = null
    private var ownedSurface: Surface? = null
    private var live = false
    private var keysStarted = false

    /** The size of the live picture, or null before the first frame. */
    protected abstract fun currentVideoSize(): Pair<Int, Int>?

    /** The surface is ready: tell the session. */
    protected abstract fun onSurfaceReady(width: Int, height: Int)

    /** Ends the session for the OEM return set to disconnect. The screen finishes after this. */
    protected abstract fun endSession()

    /** Inflates the shared layout and sets the screen up. Call it after `super.onCreate`. */
    protected fun setUpScreen() {
        setContentView(R.layout.activity_carplay_box)
        val view = findViewById<ProjectionView>(R.id.carplay_box_view)
        view.appliesProjectionScale = false
        projectionView = view
        bindScreen(findViewById(R.id.carplay_box_container), view)
    }

    // Split from setUpScreen so a test can pass a plain layout and a plain view, with no App.
    protected fun bindScreen(container: FrameLayout, picture: View) {
        this.container = container
        this.picture = picture
        // After super.onCreate, as AapProjectionActivity does: the window must exist before it locks.
        requestedOrientation = if (settings.screenOrientation == Settings.ScreenOrientation.AUTO) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } else {
            settings.screenOrientation.androidOrientation
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applySystemUi()
        container.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) refitView()
        }
    }

    /** Marks the session live and starts the surface hand-off. Call it only after the live check. */
    protected fun attachSurface() {
        live = true
        projectionView?.addCallback(this)
    }

    protected fun contentSize(): Pair<Int, Int> =
        CarPlayBoxViewFit.contentSize(
            container.width, container.height,
            container.paddingLeft, container.paddingTop, container.paddingRight, container.paddingBottom,
        )

    protected fun toContent(x: Float, y: Float): Pair<Float, Float> =
        CarPlayBoxViewFit.toContent(x, y, container.paddingLeft, container.paddingTop)

    protected fun setTouchListener(listener: (android.view.MotionEvent) -> Boolean) {
        container.setOnTouchListener { _, event -> listener(event) }
    }

    protected fun fitView(videoW: Int, videoH: Int) {
        container.post {
            val (cw, ch) = contentSize()
            val (w, h) = CarPlayBoxViewFit.size(cw, ch, videoW, videoH, settings.videoFitMode)
            val lp = picture.layoutParams as FrameLayout.LayoutParams
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                picture.layoutParams = lp
            }
        }
    }

    private fun refitView() {
        currentVideoSize()?.let { fitView(it.first, it.second) }
    }

    // The padding the bars and insets leave changes without a bounds change, so it refits too.
    private fun applySystemUi() {
        SystemUI.apply(window, container, settings.fullscreenMode, notesCanvas = false) { refitView() }
        // Android 4.2 and 4.3 have no sticky immersive mode: bring a swiped-in bar back down.
        SystemUI.keepLegacyBarsHidden(window, settings.fullscreenMode)
    }

    override fun onResume() {
        super.onResume()
        if (::container.isInitialized) applySystemUi()
        // The vendor key receivers register per session; a screen with no live session starts none.
        if (live) {
            carKeys.onSessionStarted(this, carPlay = true)
            keysStarted = true
        }
    }

    override fun onPause() {
        if (keysStarted) {
            carKeys.onSessionEnded()
            keysStarted = false
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::container.isInitialized) applySystemUi()
    }

    protected fun handleOemReturn() {
        val name = javaClass.simpleName
        when (settings.aaExitAction) {
            Settings.ExitAction.OEM_LAUNCHER -> {
                AppLog.i("$name: OEM return -> OEM launcher (keeping CarPlay alive)")
                try {
                    startActivity(
                        Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_HOME)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: Exception) {
                    moveTaskToBack(true)
                }
            }
            Settings.ExitAction.APP_HOME -> {
                AppLog.i("$name: OEM return -> Open Headunit home (keeping CarPlay alive)")
                startActivity(
                    Intent(this, com.andrerinas.openheadunit.main.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            }
            Settings.ExitAction.DISCONNECT -> {
                AppLog.i("$name: OEM return -> disconnecting CarPlay session")
                endSession()
                finish()
            }
            Settings.ExitAction.EXIT_DIALOG -> {
                AppLog.i("$name: OEM return -> opening exit dialog")
                runOnUiThread { onBackPressedDispatcher.onBackPressed() }
            }
        }
    }

    override fun onSurfaceCreated(surface: Surface) = Unit

    override fun onSurfaceChanged(surface: Surface, width: Int, height: Int, kind: VideoSurfaceKind) {
        videoDecoder.setSurface(surface, kind)
        ownedSurface = surface
        onSurfaceReady(width, height)
    }

    override fun onSurfaceDestroyed(surface: Surface) {
        videoDecoder.detachSurfaceIfCurrent(surface, DecoderStopPolicy.REASON_SURFACE_DESTROYED)
        if (ownedSurface === surface) ownedSurface = null
    }

    override fun onDestroy() {
        ownedSurface?.let { videoDecoder.detachSurfaceIfCurrent(it, DecoderStopPolicy.REASON_SURFACE_DESTROYED) }
        ownedSurface = null
        projectionView?.removeCallback(this)
        super.onDestroy()
    }
}
