package com.andrerinas.openheadunit.connection.carplaynative

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.main.ExitActionPolicy
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.app.SurfaceActivity
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxViewFit
import com.andrerinas.openheadunit.connection.carplaynative.airplay.CarPlayHidInput
import com.andrerinas.openheadunit.contract.KeyIntent
import com.andrerinas.openheadunit.decoder.video.DecoderStopPolicy
import com.andrerinas.openheadunit.decoder.video.VideoSurfaceKind
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.IntentFilters
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SystemUI
import com.andrerinas.openheadunit.view.IProjectionView
import com.andrerinas.openheadunit.view.ProjectionView
import kotlinx.coroutines.launch

/** Shows a native CarPlay session full screen. It follows the native session and holds no session state. */
class CarPlayNativeActivity : SurfaceActivity(), IProjectionView.Callbacks {

    private val settings: Settings by lazy { Settings(this) }
    private val videoDecoder by lazy { App.provide(this).videoDecoder }
    private val wiredManager: CarPlayNativeManager? get() = AapService.instance?.carPlayNativeManagerIfMade
    private val wirelessManager: com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager?
        get() = AapService.instance?.carPlayWirelessManagerIfMade
    private var usingWireless = false
    private val touch = CarPlayNativeTouch()
    private lateinit var container: FrameLayout
    private lateinit var projectionView: ProjectionView
    private var loadingOverlay: android.view.View? = null
    private var ownedSurface: Surface? = null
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
        loadingOverlay = findViewById(R.id.carplay_loading_overlay)
        findViewById<android.view.View>(R.id.carplay_loading_cancel)?.setOnClickListener {
            if (usingWireless) {
                wirelessManager?.stopSession(CarPlayNativeManager.USER_EXIT)
            } else {
                wiredManager?.stop(CarPlayNativeManager.USER_EXIT)
            }
            finish()
        }
        projectionView.appliesProjectionScale = false
        applySystemUi()
        container.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                refitView()
            }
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
                showExitDialog()
            }
        })
        container.setOnTouchListener { _, event -> onTouch(event) }
        projectionView.addCallback(this)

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

    private fun handleOemReturn() {
        when (settings.aaExitAction) {
            com.andrerinas.openheadunit.utils.Settings.ExitAction.OEM_LAUNCHER -> {
                AppLog.i("CarPlayNativeActivity: OEM return -> OEM launcher (keeping CarPlay alive)")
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
                AppLog.i("CarPlayNativeActivity: OEM return -> Open Headunit home (keeping CarPlay alive)")
                startActivity(
                    Intent(this, com.andrerinas.openheadunit.main.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            }
            com.andrerinas.openheadunit.utils.Settings.ExitAction.DISCONNECT -> {
                AppLog.i("CarPlayNativeActivity: OEM return -> disconnecting CarPlay session")
                if (usingWireless) {
                    wirelessManager?.stopSession(CarPlayNativeManager.USER_EXIT)
                } else {
                    wiredManager?.stop(CarPlayNativeManager.USER_EXIT)
                }
                finish()
            }
        }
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

    private fun onTouch(event: MotionEvent): Boolean {
        val size = if (usingWireless) wirelessManager?.videoSize?.value else wiredManager?.videoSize?.value
        if (size == null) return true
        val ending = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        val lifting = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        val (cw, ch) = CarPlayBoxViewFit.contentSize(
            container.width, container.height,
            container.paddingLeft, container.paddingTop, container.paddingRight, container.paddingBottom,
        )
        val points = (0 until event.pointerCount).map { i ->
            val (x, y) = CarPlayBoxViewFit.toContent(event.getX(i), event.getY(i), container.paddingLeft, container.paddingTop)
            CarPlayNativeTouch.Point(event.getPointerId(i), x, y, down = !ending && i != lifting)
        }
        val contacts = touch.contacts(points, cw.toFloat(), ch.toFloat(), size.first, size.second, settings.videoFitMode)
        if (contacts.isNotEmpty()) {
            if (usingWireless) wirelessManager?.sendTouch(contacts) else wiredManager?.sendTouch(contacts)
        }
        if (ending) touch.reset()
        return true
    }

    override fun onSurfaceCreated(surface: Surface) = Unit

    override fun onSurfaceChanged(surface: Surface, width: Int, height: Int, kind: VideoSurfaceKind) {
        videoDecoder.setSurface(surface)
        ownedSurface = surface
        if (usingWireless) wirelessManager?.onSurfaceReady(width, height) else wiredManager?.onSurfaceReady(width, height)
    }

    override fun onSurfaceDestroyed(surface: Surface) {
        videoDecoder.detachSurfaceIfCurrent(surface, DecoderStopPolicy.REASON_SURFACE_DESTROYED)
        if (ownedSurface === surface) ownedSurface = null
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
        if (::container.isInitialized) {
            applySystemUi()
        }
        if (!isKeyEventReceiverRegistered) {
            ContextCompat.registerReceiver(this, keyEventReceiver, IntentFilters.keyEvent, ContextCompat.RECEIVER_EXPORTED)
            isKeyEventReceiverRegistered = true
        }
        App.provide(this).carKeysManager.onSessionStarted(this)
    }

    override fun onPause() {
        if (isKeyEventReceiverRegistered) {
            runCatching { unregisterReceiver(keyEventReceiver) }
            isKeyEventReceiverRegistered = false
        }
        App.provide(this).carKeysManager.onSessionEnded()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::container.isInitialized) {
            applySystemUi()
        }
    }

    private fun refitView() {
        val size = if (usingWireless) wirelessManager?.videoSize?.value else wiredManager?.videoSize?.value
        if (size != null) fitView(size.first, size.second)
    }

    // The padding the bars and insets leave changes without a bounds change, so it refits too.
    private fun applySystemUi() {
        SystemUI.apply(window, container, settings.fullscreenMode, notesCanvas = false) { refitView() }
    }

    override fun onDestroy() {
        ownedSurface?.let { videoDecoder.detachSurfaceIfCurrent(it, DecoderStopPolicy.REASON_SURFACE_DESTROYED) }
        ownedSurface = null
        projectionView.removeCallback(this)
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, CarPlayNativeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
