package com.andrerinas.openheadunit.connection.carplaynative

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.main.ExitActionPolicy
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.CarPlayScreenActivity
import com.andrerinas.openheadunit.connection.carplaynative.airplay.CarPlayHidInput
import com.andrerinas.openheadunit.contract.KeyIntent
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.IntentFilters
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.launch

/** Shows a native CarPlay session full screen. It follows the native session and holds no session state. */
class CarPlayNativeActivity : CarPlayScreenActivity() {

    private val wiredManager: CarPlayNativeManager? get() = AapService.instance?.carPlayNativeManagerIfMade
    private val wirelessManager: com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager?
        get() = AapService.instance?.carPlayWirelessManagerIfMade
    private var usingWireless = false
    private val touch = CarPlayNativeTouch()
    private var loadingOverlay: android.view.View? = null
    private var isKeyEventReceiverRegistered = false

    private val keyEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val event = IntentCompat.getParcelableExtra(intent, KeyIntent.extraEvent, KeyEvent::class.java) ?: return
            if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
                dispatchCarPlayKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setUpScreen()
        loadingOverlay = findViewById(R.id.carplay_loading_overlay)
        findViewById<android.view.View>(R.id.carplay_loading_cancel)?.setOnClickListener {
            if (usingWireless) {
                wirelessManager?.stopSession(CarPlayNativeManager.USER_EXIT)
            } else {
                wiredManager?.stop(CarPlayNativeManager.USER_EXIT)
            }
            finish()
        }
        findViewById<View>(R.id.edge_back_button)?.setOnClickListener {
            AppLog.i("CarPlayNativeActivity: edge back button tapped")
            if (usingWireless) {
                wirelessManager?.stopSession(CarPlayNativeManager.USER_EXIT)
            } else {
                wiredManager?.stop(CarPlayNativeManager.USER_EXIT)
            }
            finish()
        }
        val wired = wiredManager
        val wireless = wirelessManager
        usingWireless = wired?.isLive != true && wireless?.isLive == true
        // Read before the live check, so an end between the two still moves the counter past this value.
        val startEnds = if (usingWireless) wireless?.ends?.value ?: 0 else wired?.ends?.value ?: 0
        val startUiRequests = if (usingWireless) wireless?.hostUiRequests?.value ?: 0 else wired?.hostUiRequests?.value ?: 0
        val live = if (usingWireless) wireless?.isLive == true else wired?.isLive == true
        if (!live) {
            AppLog.i("CarPlayNativeActivity: no live native session, closing")
            finish()
            return
        }
        val initialSize = if (usingWireless) wireless?.videoSize?.value else wired?.videoSize?.value
        loadingOverlay?.visibility = if (initialSize == null) android.view.View.VISIBLE else android.view.View.GONE

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // CarPlay Back → stop the session and return to home.
                // Unlike Android Auto (which shows an exit dialog with multiple options),
                // CarPlay gets a single action: disconnect and go back.
                if (usingWireless) {
                    wirelessManager?.stopSession(CarPlayNativeManager.USER_EXIT)
                } else {
                    wiredManager?.stop(CarPlayNativeManager.USER_EXIT)
                }
                finish()
            }
        })
        setTouchListener { onTouch(it) }
        attachSurface()

        if (usingWireless && wireless != null) {
            lifecycleScope.launch {
                wireless.phase.collect { if (CarPlayNativeScreenPolicy.finish(it, wireless.isLive)) finish() }
            }
            lifecycleScope.launch {
                wireless.ends.collect { if (CarPlayNativeScreenPolicy.finishOnEnds(startEnds, it)) finish() }
            }
            lifecycleScope.launch {
                wireless.hostUiRequests.collect { if (it > startUiRequests) handleOemReturn() }
            }
            lifecycleScope.launch {
                wireless.videoSize.collect { size ->
                    if (size != null) {
                        fitView(size.first, size.second)
                        hideLoadingOverlay()
                    }
                }
            }
        } else if (wired != null) {
            lifecycleScope.launch {
                wired.phase.collect { if (CarPlayNativeScreenPolicy.finish(it, wired.isLive)) finish() }
            }
            lifecycleScope.launch {
                wired.ends.collect { if (CarPlayNativeScreenPolicy.finishOnEnds(startEnds, it)) finish() }
            }
            lifecycleScope.launch {
                wired.hostUiRequests.collect { if (it > startUiRequests) handleOemReturn() }
            }
            lifecycleScope.launch {
                wired.videoSize.collect { size ->
                    if (size != null) {
                        fitView(size.first, size.second)
                        hideLoadingOverlay()
                    }
                }
            }
        }
    }

    private data class ExitOption(val titleResId: Int, val iconResId: Int, val iconColor: Int)

    override fun endSession() {
        if (usingWireless) {
            wirelessManager?.stopSession(CarPlayNativeManager.USER_EXIT)
        } else {
            wiredManager?.stop(CarPlayNativeManager.USER_EXIT)
        }
    }

    override fun currentVideoSize(): Pair<Int, Int>? =
        if (usingWireless) wirelessManager?.videoSize?.value else wiredManager?.videoSize?.value

    override fun onSurfaceReady(width: Int, height: Int) {
        if (usingWireless) wirelessManager?.onSurfaceReady(width, height) else wiredManager?.onSurfaceReady(width, height)
    }

    private fun showExitDialog() {
        val exitScale = settings.uiScaleExitDialogPercent / 100f
        val dialogContext = if (exitScale != 1f && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN_MR1) {
            androidx.appcompat.view.ContextThemeWrapper(this, theme).apply {
                val configuration = android.content.res.Configuration(this@CarPlayNativeActivity.resources.configuration)
                configuration.densityDpi = (this@CarPlayNativeActivity.resources.displayMetrics.densityDpi * exitScale).toInt()
                applyOverrideConfiguration(configuration)
            }
        } else {
            this
        }
        val builder = com.google.android.material.dialog.MaterialAlertDialogBuilder(dialogContext, R.style.DarkAlertDialog)
        val dialogInflater = android.view.LayoutInflater.from(builder.context)
        val options = buildList {
            add(ExitOption(R.string.exit_dialog_stop, R.drawable.ic_stop, android.graphics.Color.RED))
            if (usingWireless && settings.showsWifi()) {
                add(ExitOption(R.string.switch_driver, R.drawable.ic_phone, android.graphics.Color.LTGRAY))
            }
            add(ExitOption(R.string.exit_dialog_background, R.drawable.ic_home, android.graphics.Color.LTGRAY))
        }
        val adapter = object : android.widget.BaseAdapter() {
            override fun getCount(): Int = options.size
            override fun getItem(position: Int): Any = options[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val view = convertView ?: dialogInflater.inflate(R.layout.dialog_exit_item, parent, false)
                val option = options[position]
                view.findViewById<android.widget.TextView>(R.id.text).setText(option.titleResId)
                view.findViewById<android.widget.ImageView>(R.id.icon).apply {
                    setImageResource(option.iconResId)
                    setColorFilter(option.iconColor)
                }
                return view
            }
        }
        builder
            .setTitle(R.string.exit_dialog_title_carplay)
            .setAdapter(adapter) { _, which ->
                when (options[which].titleResId) {
                    R.string.exit_dialog_stop -> {
                        if (usingWireless) {
                            wirelessManager?.stopSession(CarPlayNativeManager.USER_EXIT)
                        } else {
                            wiredManager?.stop(CarPlayNativeManager.USER_EXIT)
                        }
                        if (ExitActionPolicy.dialogStop(settings.exitStopsEverything) == ExitActionPolicy.Action.STOP_SERVICE) {
                            ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).apply {
                                action = AapService.ACTION_STOP_SERVICE
                            })
                        }
                        finish()
                    }
                    R.string.switch_driver -> {
                        val switchIntent = Intent(this, AapService::class.java).apply {
                            action = AapService.ACTION_NATIVE_AA_SWITCH_DEVICE
                        }
                        androidx.core.content.ContextCompat.startForegroundService(this, switchIntent)
                        finish()
                    }
                    R.string.exit_dialog_background -> {
                        // Leave the session running and return to the app home screen.
                        finish()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun hideLoadingOverlay() {
        val overlay = loadingOverlay ?: return
        if (overlay.visibility != android.view.View.VISIBLE) return
        overlay.animate()
            .alpha(0f)
            .setDuration(200L)
            .withEndAction {
                overlay.visibility = android.view.View.GONE
                overlay.alpha = 1f
            }
            .start()
    }

    private fun onTouch(event: MotionEvent): Boolean {
        val size = if (usingWireless) wirelessManager?.videoSize?.value else wiredManager?.videoSize?.value
        if (size == null) return true
        val ending = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        val lifting = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        val (cw, ch) = contentSize()
        val points = (0 until event.pointerCount).map { i ->
            val (x, y) = toContent(event.getX(i), event.getY(i))
            CarPlayNativeTouch.Point(event.getPointerId(i), x, y, down = !ending && i != lifting)
        }
        val contacts = touch.contacts(points, cw.toFloat(), ch.toFloat(), size.first, size.second, settings.videoFitMode)
        if (contacts.isNotEmpty()) {
            if (usingWireless) wirelessManager?.sendTouch(contacts) else wiredManager?.sendTouch(contacts)
        }
        if (ending) touch.reset()
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if ((event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) &&
            dispatchCarPlayKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN)
        ) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun dispatchCarPlayKey(keyCode: Int, isDown: Boolean): Boolean {
        val btLink = App.provide(this).commManager.btMediaLinkForKeys()
        val report = CarPlayHidInput.reportForKey(
            keyCode, isDown, settings.mediaKeyRouting, btLink, settings.keyBindings,
        ) ?: return false
        return if (usingWireless) {
            wirelessManager?.sendHidReport(report.uid, report.bytes) == true
        } else {
            wiredManager?.sendHidReport(report.uid, report.bytes) == true
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isKeyEventReceiverRegistered) {
            ContextCompat.registerReceiver(this, keyEventReceiver, IntentFilters.keyEvent, ContextCompat.RECEIVER_EXPORTED)
            isKeyEventReceiverRegistered = true
        }
    }

    override fun onPause() {
        if (isKeyEventReceiverRegistered) {
            runCatching { unregisterReceiver(keyEventReceiver) }
            isKeyEventReceiverRegistered = false
        }
        super.onPause()
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, CarPlayNativeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
