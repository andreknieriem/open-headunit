package com.andrerinas.openheadunit.connection.carplaybox

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CarPlayScreenActivity
import com.andrerinas.openheadunit.input.TouchCoordinateMapper
import com.andrerinas.openheadunit.utils.AppLog
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Shows a CarPlay box session full screen. It follows the box session, never the Android Auto state. */
class CarPlayBoxActivity : CarPlayScreenActivity() {

    private val manager: CarPlayBoxManager? get() = AapService.instance?.carPlayBoxManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setUpScreen()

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
        setTouchListener { onTouch(it) }
        attachSurface()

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

    override fun currentVideoSize(): Pair<Int, Int>? = manager?.videoSize?.value

    override fun onSurfaceReady(width: Int, height: Int) {
        manager?.onSurfaceReady(width, height)
    }

    override fun endSession() {
        manager?.stop("oem exit")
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
        val (cw, ch) = contentSize()
        val (x, y) = toContent(event.getX(0), event.getY(0))
        val mapped = TouchCoordinateMapper.map(
            x, y, cw.toFloat(), ch.toFloat(),
            size.first, size.second, 0f, 0f, settings.videoFitMode, hudMirroring = false,
        )
        box.sendTouch(action, CarPlayBoxTouchScaler.scale(mapped, size.first, size.second))
        return true
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, CarPlayBoxActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
