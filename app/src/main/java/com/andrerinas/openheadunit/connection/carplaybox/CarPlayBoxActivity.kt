package com.andrerinas.openheadunit.connection.carplaybox

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.app.SurfaceActivity
import com.andrerinas.openheadunit.decoder.video.DecoderStopPolicy
import com.andrerinas.openheadunit.input.TouchCoordinateMapper
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.decoder.video.VideoSurfaceKind
import com.andrerinas.openheadunit.view.IProjectionView
import com.andrerinas.openheadunit.view.ProjectionView
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Shows a CarPlay box session full screen. It follows the box session, never the Android Auto state. */
class CarPlayBoxActivity : SurfaceActivity(), IProjectionView.Callbacks {

    private val settings: Settings by lazy { Settings(this) }
    private val videoDecoder by lazy { App.provide(this).videoDecoder }
    private val manager: CarPlayBoxManager? get() = AapService.instance?.carPlayBoxManager
    private lateinit var container: FrameLayout
    private lateinit var projectionView: ProjectionView
    private var ownedSurface: Surface? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // After super.onCreate, as AapProjectionActivity does: the window must exist before it locks.
        requestedOrientation = if (settings.screenOrientation == Settings.ScreenOrientation.AUTO) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } else {
            settings.screenOrientation.androidOrientation
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_carplay_box)
        container = findViewById(R.id.carplay_box_container)
        projectionView = findViewById(R.id.carplay_box_view)
        projectionView.appliesProjectionScale = false

        val box = manager
        if (box == null || !box.isLive) {
            AppLog.i("CarPlayBoxActivity: no live box session, closing")
            finish()
            return
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                manager?.stop("user exit")
                finish()
            }
        })
        container.setOnTouchListener { _, event -> onTouch(event) }
        projectionView.addCallback(this)

        val startUiRequests = box.hostUiRequests.value
        var sawPhoneConnected = (box.state.value as? CarPlayBoxLinkSession.Phase.Linked)?.phoneConnected == true
        lifecycleScope.launch {
            box.state.collect { phase ->
                if ((phase as? CarPlayBoxLinkSession.Phase.Linked)?.phoneConnected == true) {
                    sawPhoneConnected = true
                }
                if (CarPlayBoxLinkSession.shouldFinishScreen(phase, sawPhoneConnected)) {
                    finish()
                }
            }
        }
        lifecycleScope.launch {
            box.hostUiRequests.collect { if (it > startUiRequests) handleOemReturn() }
        }
        lifecycleScope.launch {
            box.videoSize.collect { size -> if (size != null) fitView(size.first, size.second) }
        }
        val waitOverlay = findViewById<View>(R.id.carplay_loading_overlay)
        val waitText = findViewById<TextView>(R.id.carplay_loading_text)
        val waitBtName = findViewById<TextView>(R.id.carplay_loading_bt_name)
        findViewById<View>(R.id.carplay_loading_cancel).setOnClickListener {
            manager?.stop("user exit")
            finish()
        }
        lifecycleScope.launch {
            combine(box.state, box.videoSize, box.boxBtName) { phase, size, name ->
                val panel = CarPlayBoxLinkSession.waitPanel(phase, size != null)
                panel to CarPlayBoxLinkSession.waitBtName(panel, name)
            }.collect { (panel, btName) ->
                waitBtName.visibility = if (btName == null) View.GONE else View.VISIBLE
                if (btName != null) waitBtName.text = getString(R.string.carplay_box_bt_name, btName)
                waitOverlay.visibility = if (panel == CarPlayBoxLinkSession.WaitPanel.NONE) View.GONE else View.VISIBLE
                if (panel == CarPlayBoxLinkSession.WaitPanel.PLUG_PHONE) waitText.setText(R.string.carplay_box_plug_phone)
                if (panel == CarPlayBoxLinkSession.WaitPanel.CONNECTING) waitText.setText(R.string.carplay_connecting)
            }
        }
    }

    private fun handleOemReturn() {
        when (settings.aaExitAction) {
            com.andrerinas.openheadunit.utils.Settings.ExitAction.OEM_LAUNCHER -> {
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
            com.andrerinas.openheadunit.utils.Settings.ExitAction.APP_HOME -> {
                startActivity(
                    Intent(this, com.andrerinas.openheadunit.main.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            }
            com.andrerinas.openheadunit.utils.Settings.ExitAction.DISCONNECT -> {
                manager?.stop("oem exit")
                finish()
            }
        }
    }

    private fun fitView(videoW: Int, videoH: Int) {
        container.post {
            val (cw, ch) = CarPlayBoxViewFit.contentSize(
                container.width, container.height,
                container.paddingLeft, container.paddingTop, container.paddingRight, container.paddingBottom,
            )
            val (w, h) = CarPlayBoxViewFit.size(cw, ch, videoW, videoH, settings.videoFitMode)
            val lp = projectionView.layoutParams as FrameLayout.LayoutParams
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                projectionView.layoutParams = lp
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val edge = event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP
        if (edge && CarPlayBoxKeyPolicy.screenTakes(event.keyCode, settings.keyBindings) &&
            App.provide(this).commManager.sendKey(
                event.keyCode, event.action == KeyEvent.ACTION_DOWN, event.downTime, "carplay-box",
            )
        ) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun onTouch(event: MotionEvent): Boolean {
        val box = manager ?: return false
        val size = box.videoSize.value ?: return true
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> CarPlayBoxTouchScaler.ACTION_DOWN
            MotionEvent.ACTION_MOVE -> CarPlayBoxTouchScaler.ACTION_MOVE
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> CarPlayBoxTouchScaler.ACTION_UP
            else -> return true
        }
        // Single touch only: the first pointer. No HUD mirroring: this activity never mirrors the picture.
        val (cw, ch) = CarPlayBoxViewFit.contentSize(
            container.width, container.height,
            container.paddingLeft, container.paddingTop, container.paddingRight, container.paddingBottom,
        )
        val (x, y) = CarPlayBoxViewFit.toContent(event.getX(0), event.getY(0), container.paddingLeft, container.paddingTop)
        val mapped = TouchCoordinateMapper.map(
            x, y, cw.toFloat(), ch.toFloat(),
            size.first, size.second, 0f, 0f, settings.videoFitMode, hudMirroring = false,
        )
        box.sendTouch(action, CarPlayBoxTouchScaler.scale(mapped, size.first, size.second))
        return true
    }

    override fun onSurfaceCreated(surface: Surface) = Unit

    override fun onSurfaceChanged(surface: Surface, width: Int, height: Int, kind: VideoSurfaceKind) {
        videoDecoder.setSurface(surface)
        ownedSurface = surface
        manager?.onSurfaceReady(width, height)
    }

    override fun onSurfaceDestroyed(surface: Surface) {
        videoDecoder.detachSurfaceIfCurrent(surface, DecoderStopPolicy.REASON_SURFACE_DESTROYED)
        if (ownedSurface === surface) ownedSurface = null
    }

    override fun onDestroy() {
        ownedSurface?.let { videoDecoder.detachSurfaceIfCurrent(it, DecoderStopPolicy.REASON_SURFACE_DESTROYED) }
        ownedSurface = null
        projectionView.removeCallback(this)
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, CarPlayBoxActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
