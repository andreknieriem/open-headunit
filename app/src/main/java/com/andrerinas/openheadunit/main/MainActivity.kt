package com.andrerinas.openheadunit.main

import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOff
import android.net.wifi.WifiManager
import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.ImageView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.andrerinas.openheadunit.connection.ConnectionPriorityPolicy
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapProjectionActivity
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.aap.NativeTransport
import com.andrerinas.openheadunit.aap.ProjectionWatchdogPolicy
import com.andrerinas.openheadunit.app.BaseActivity
import com.andrerinas.openheadunit.app.BtAutoStartRearmPolicy
import com.andrerinas.openheadunit.app.ProjectionRaiseGate
import com.andrerinas.openheadunit.app.ProjectionCoverPolicy
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.ConnectionNetworkDetail
import com.andrerinas.openheadunit.connection.ConnectionNetworkDetailPolicy
import com.andrerinas.openheadunit.connection.ConnectionStage
import com.andrerinas.openheadunit.connection.ConnectionStageTracker
import com.andrerinas.openheadunit.connection.PhoneExitQuietPolicy
import com.andrerinas.openheadunit.utils.ActivityState
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ScreenPower
import com.andrerinas.openheadunit.utils.AppPermissions
import com.andrerinas.openheadunit.utils.CarLauncherManager
import com.andrerinas.openheadunit.utils.OnboardingLauncherPolicy
import com.andrerinas.openheadunit.utils.ConnectionIssue
import com.andrerinas.openheadunit.utils.ConnectionIssues
import com.andrerinas.openheadunit.utils.DisplayTargets
import android.content.res.Configuration
import com.andrerinas.openheadunit.utils.Settings
import android.os.SystemClock
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy
import com.andrerinas.openheadunit.utils.SystemUI
import com.andrerinas.openheadunit.utils.ToastUtils
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.andrerinas.openheadunit.utils.WifiStackRecovery
import com.andrerinas.openheadunit.utils.OemAppManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : BaseActivity() {

    private var lastBackPressTime: Long = 0
    var keyListener: KeyListener? = null

    private var isOrientationReceiverRegistered = false
    private var isFinishReceiverRegistered = false
    private var isRecreateReceiverRegistered = false

    private val viewModel: MainViewModel by viewModels()

    private var autoConnectWatchdog: Job? = null
    private var renderedStage: ConnectionStage? = null
    private var loggedStage: ConnectionStage? = null

    /** Ends the hold after a clean phone-side exit; the flow itself emits nothing at that moment. */
    private var phoneExitQuietJob: Job? = null
    private var renderedNetwork: ConnectionNetworkDetail? = null
    private var autoConnectKenBurnsAnim: ObjectAnimator? = null

    /**
     * Visual mode for an in-progress auto-connect attempt. PILL is a small,
     * non-blocking status indicator at the top of the home screen used for
     * fully automatic background attempts so the home buttons stay tappable.
     * OVERLAY is the full-screen custom loading screen used for connections
     * the user explicitly triggered with a button. PILL_THEN_OVERLAY starts as
     * the pill and becomes the overlay once the connection actually advances,
     * for an attempt whose phone still has to be woken and may never answer.
     */
    enum class ConnectionUiMode { PILL, OVERLAY, PILL_THEN_OVERLAY }
    enum class AutoConnectProtocol { ANDROID_AUTO, CARPLAY }

    private val finishReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            if (intent.action == "com.andrerinas.openheadunit.ACTION_FINISH_ACTIVITIES") {
                AppLog.i("MainActivity: Received finish request. Closing.")
                if (ExitActionPolicy.removeFromRecents(App.provide(this@MainActivity).settings.exitStopsEverything) &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    finishAndRemoveTask()
                } else {
                    finishAffinity()
                }
            }
        }
    }

    private val recreateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_RECREATE_MAIN) {
                AppLog.i("MainActivity: Received recreate request. Recreating.")
                try {
                    recreate()
                } catch (e: Exception) {
                    AppLog.e("MainActivity: Failed to recreate activity", e)
                }
            }
        }
    }

    interface KeyListener {
        fun onKeyEvent(event: KeyEvent?): Boolean
    }

    private val orientationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AapService.ACTION_ORIENTATION_CHANGED) {
                AppLog.i("MainActivity: Orientation change broadcast received. Updating.")
                requestedOrientation = Settings(this@MainActivity).screenOrientation.androidOrientation
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val settings  = Settings(newBase)
        val scale = settings.uiScaleHomePercent / 100.0f
        if (scale != 1.0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            val cfg = Configuration(newBase.resources.configuration)
            val metrics = newBase.resources.displayMetrics
            cfg.densityDpi = (metrics.densityDpi * scale).toInt()
            val ctx = newBase.createConfigurationContext(cfg)
            super.attachBaseContext(ctx)
        } else {
            super.attachBaseContext(newBase)
        }
    }

    private var userLeftDeliberately = false

    override fun onCreate(savedInstanceState: Bundle?) {
        requestedOrientation = Settings(this).screenOrientation.androidOrientation
        super.onCreate(savedInstanceState)
        ProjectionRaiseGate.noteOurScreenInFront()

        applyTurnScreenOn(intent)
        logLaunchSource()
        clearBootLoopGuardIfOpenedByHand()

        // If an Android Auto session is active, bring the projection activity to front
        if (App.provide(this).commManager.isConnected && !App.isPiPActive) {
            AppLog.i("MainActivity: Active session detected in onCreate, bringing projection to front")
            bringProjectionToFront()

            // If we are auto-forwarding, hide the splash immediately to avoid flashing it twice
            if (savedInstanceState == null) {
                findViewById<View>(R.id.splash_overlay)?.visibility = View.GONE
            }
        }

        setTheme(R.style.AppTheme)
        val mainSettings = Settings(this)
        val isNightActive = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val isExtremeDark = mainSettings.appTheme == Settings.AppTheme.EXTREME_DARK ||
            (mainSettings.useExtremeDarkMode && isNightActive)
        if (isExtremeDark) {
            theme.applyStyle(R.style.ThemeOverlay_ExtremeDark, true)
        } else if (mainSettings.useGradientBackground) {
            theme.applyStyle(R.style.ThemeOverlay_GradientBackground, true)
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        if (Build.VERSION.SDK_INT >= 26) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    var notice: com.google.android.material.snackbar.Snackbar? = null
                    try {
                        while (true) {
                            val state = com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl.state.value
                            val adbRecovery = com.andrerinas.openheadunit.connection.wifi.scan.FytShizukuStarter.needsRecovery(this@MainActivity)
                            if (adbRecovery || state == com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl.State.RECOVERY) {
                                if (notice == null) {
                                    notice = com.google.android.material.snackbar.Snackbar.make(
                                        findViewById(android.R.id.content), if (adbRecovery) R.string.wifi_scan_fyt_recovery else R.string.wifi_scan_recovery_notice,
                                        com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE
                                    ).setAction(R.string.wifi_scan_restore_short) {
                                        startActivity(Intent(this@MainActivity, SettingsActivity::class.java)
                                            .putExtra(SettingsActivity.EXTRA_SEARCH_QUERY, getString(R.string.wifi_scan_title)))
                                    }
                                    notice?.show()
                                }
                            } else if (state != com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl.State.WORKING) {
                                notice?.dismiss(); notice = null
                            }
                            kotlinx.coroutines.delay(1_000)
                        }
                    } finally { notice?.dismiss() }
                }
            }
        }
        if (isExtremeDark) {
            findViewById<View>(R.id.splash_overlay)?.setBackgroundColor(
                ContextCompat.getColor(this, R.color.extreme_dark_background)
            )
        }
        applyWindowBackground()

        val appSettings = Settings(this)
        requestedOrientation = appSettings.screenOrientation.androidOrientation

        // Sync UsbAttachedActivity and CarLauncher component states with settings.
        lifecycleScope.launch(Dispatchers.IO) {
            Settings.setUsbAttachedActivityEnabled(applicationContext, appSettings.listenForUsbDevices)
            val launcherStored = appSettings.enableCarLauncher
            val held = CarLauncherManager.isDefaultLauncher(applicationContext)
            if (OnboardingLauncherPolicy.syncsAlias(launcherStored, held)) {
                CarLauncherManager.syncWithSettings(applicationContext, launcherStored)
            } else {
                // A granted home role starts this screen and clears the one that asked, before it can store the mode.
                appSettings.enableCarLauncher = OnboardingLauncherPolicy.launcherModeOnOpen(launcherStored, held)
                AppLog.i("MainActivity: the app is the home app with launcher mode not stored yet, storing car launcher mode")
            }
        }

        setFullscreen()

        val navHostFragment = supportFragmentManager.findFragmentById(R.id.main_content) as androidx.navigation.fragment.NavHostFragment
        val navController = navHostFragment.navController

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // While the full-screen overlay is up, treat Back as cancel so the
                // user isn't trapped if a manual connection attempt hangs. Pill
                // mode is non-blocking, so Back falls through to its normal
                // navigation behavior there.
                if (overlayOwnsScreen()) {
                    cancelAutoConnect()
                    return
                }
                if (navController.navigateUp()) {
                    return
                } else if (appSettings.enableCarLauncher || CarLauncherManager.isDefaultLauncher(this@MainActivity)) {
                    // When in Car Launcher mode or active system Home launcher,
                    // back press at the root of the app should not finish the launcher.
                    return
                } else if (System.currentTimeMillis() - lastBackPressTime < 2000) {
                    finish()
                } else {
                    lastBackPressTime = System.currentTimeMillis()
                    ToastUtils.showToast(this@MainActivity, R.string.press_back_again_to_exit, Toast.LENGTH_SHORT, force = true)
                }
            }
        })

        val launchSource = if (savedInstanceState == null) intent?.getStringExtra(EXTRA_LAUNCH_SOURCE) else null

        if (ServiceStartPolicy.waitsForFirstFrame(launchSource, AapService.instance != null)) {
            armDeferredServiceStart()
        } else {
            startPlainService()
        }

        if (launchSource == LAUNCH_SOURCE_USB) {
            findViewById<View>(R.id.splash_overlay)?.visibility = View.GONE
            beginUsbAutoConnect()
        } else if (launchSource == LAUNCH_SOURCE_BLUETOOTH) {
            // The connect pill and the Self Mode launch are raised from handleLaunchIntent, so a
            // warm activity handed the same intent behaves the same way.
            findViewById<View>(R.id.splash_overlay)?.visibility = View.GONE
        } else if (savedInstanceState == null) {
            val elapsedSinceStart = SystemClock.elapsedRealtime() - App.appStartTime
            val targetTotalDuration = 1200L
            val actualDelay = (targetTotalDuration - elapsedSinceStart).coerceAtLeast(0L)
            findViewById<View>(R.id.splash_overlay)?.bringToFront()
            showSplashWithDelay(actualDelay)
        } else {
            findViewById<View>(R.id.splash_overlay)?.visibility = View.GONE
        }

        // Runtime permissions are requested by the setup wizard's permissions step on fresh
        // installs; for users who already finished onboarding we request them from checkSetupFlow().
        viewModel.register()
        handleLaunchIntent(intent)
        setupWifiDirectInfo()

        ContextCompat.registerReceiver(
            this, finishReceiver,
            android.content.IntentFilter("com.andrerinas.openheadunit.ACTION_FINISH_ACTIVITIES"),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isFinishReceiverRegistered = true

        // Wire cancel affordances. The pill's X stops the whole bring-up; the overlay's button
        // ends only the attempt it belongs to.
        findViewById<View>(R.id.auto_connect_pill_cancel)?.setOnClickListener {
            cancelBringUp()
        }
        findViewById<View>(R.id.auto_connect_loading_cancel)?.setOnClickListener {
            cancelAutoConnect()
        }

        observeConnectionStateForOverlay()
        observeConnectionStage()
    }

    /**
     * Mark that an automatic connection attempt has started and surface a status
     * indicator over the home screen. Called from HomeFragment auto-connect paths
     * and from MainActivity itself when launched via USB auto-attach.
     *
     * @param reason Diagnostic label written to the log.
     * @param mode PILL for non-blocking background attempts (home buttons stay
     *        usable), OVERLAY for user-initiated attempts (full-screen custom
     *        loading screen with cancel button).
     * @param customStatusText Optional override for the status text. If provided
     *        and the user has the show-text option enabled, this string is shown
     *        instead of the generic "Android Auto is starting…". Used by the
     *        Nearby selector to surface the picked device name.
     * @param statusTextIsWakeClaim true when [customStatusText] says the phone is
     *        disconnected and being woken; such a text is dropped once the phone
     *        answers, so it never follows onto the projection screen.
     */
    @JvmOverloads
    fun beginAutoConnect(
        reason: String,
        mode: ConnectionUiMode,
        customStatusText: String? = null,
        statusTextIsWakeClaim: Boolean = false,
        protocol: AutoConnectProtocol = AutoConnectProtocol.ANDROID_AUTO,
    ) {
        // The flag is on the companion and the watchdog on this instance's scope, so an attempt
        // can reach here with nothing watching it at all: spend it if it is over, re-arm it if not.
        endAutoConnectIfExpired()
        if (autoConnectInProgress) {
            if (autoConnectProtocol != protocol) {
                AppLog.i("Auto-connect: switching protocol UI from $autoConnectProtocol to $protocol ($reason)")
                endAutoConnect(success = false)
                hideAutoConnectPill()
            } else {
                if (customStatusText != null && customStatusText != autoConnectStatusText) {
                    autoConnectStatusText = customStatusText
                    autoConnectStatusIsWakeClaim = statusTextIsWakeClaim
                    if (protocol == AutoConnectProtocol.ANDROID_AUTO) {
                        AapProjectionActivity.pendingStatusText = customStatusText
                    }
                    showAutoConnectUi()
                }
                ensureAutoConnectWatchdog(rearmed = true)
                return
            }
        }
        val commManager = App.provide(this).commManager
        // If we are already past the connection phase, no indicator is needed.
        if (protocol == AutoConnectProtocol.ANDROID_AUTO && commManager.isConnected) return
        AppLog.i("Auto-connect: begin ($reason, mode=$mode, protocol=$protocol)")
        autoConnectInProgress = true
        autoConnectProtocol = protocol
        autoConnectMode = mode
        autoConnectDeadlineElapsed =
            AutoConnectAttemptPolicy.deadlineAt(mode, SystemClock.elapsedRealtime())
        // Seed hasAdvancedToActiveState from the current connection state. If
        // something else (e.g. AapService responding to a USB attach) already
        // moved the state into Connecting before we got here, the StateFlow
        // will not re-emit it, so the observer would never flip the flag to
        // true on its own. Without this seed, a subsequent failure transition
        // to Disconnected would be misread as the initial Disconnected on
        // launch and ignored until the 30 s watchdog kicks in.
        val currentState = commManager.connectionState.value
        hasAdvancedToActiveState = protocol == AutoConnectProtocol.ANDROID_AUTO && (
            currentState is CommManager.ConnectionState.Connecting ||
                currentState is CommManager.ConnectionState.Connected ||
                currentState is CommManager.ConnectionState.StartingTransport
            )
        autoConnectStatusText = customStatusText
        autoConnectStatusIsWakeClaim = statusTextIsWakeClaim
        // Hand the status text off to AapProjectionActivity so its own loading
        // screen continues to show the same context-specific label after the
        // handshake completes and AAP takes over the UI. AAP reads and clears
        // this on its first launch; we always overwrite it here (even with
        // null) so a stale value from a prior attempt can't leak across.
        AapProjectionActivity.pendingStatusText =
            if (protocol == AutoConnectProtocol.ANDROID_AUTO) customStatusText else null
        showAutoConnectUi()
    }

    /**
     * Immediately hides any stale pill/overlay belonging to the opposite platform when the user
     * explicitly starts [targetProtocol], so cross-protocol status pills never linger.
     */
    fun suppressAutoConnectUiFor(targetProtocol: AutoConnectProtocol) {
        if (autoConnectInProgress && autoConnectProtocol != targetProtocol) {
            AppLog.i("Auto-connect: suppressing $autoConnectProtocol UI for $targetProtocol")
            endAutoConnect(success = false)
            hideAutoConnectPill()
        }
        renderStagePill(ConnectionStageTracker.stage.value)
    }

    /**
     * A plugged-in phone opened the app: the loading screen goes up at once, not the home (#808).
     *
     * For the two places a launch arrives, not for [handleLaunchIntent]: a recreated activity runs
     * that again with the intent it was first opened with, long after the phone was plugged in.
     */
    private fun beginUsbAutoConnect() {
        if (autoConnectInProgress && !App.provide(this).commManager.isConnected &&
            AutoConnectAttemptPolicy.usbLaunchReplaces(autoConnectMode)
        ) {
            AppLog.i("Auto-connect: a phone was plugged in, replacing the attempt in the status pill")
            endAutoConnect(success = false)
        }
        beginAutoConnect(LAUNCH_SOURCE_USB, ConnectionUiMode.OVERLAY)
    }

    /**
     * Dispatches to the pill or overlay show-method based on [autoConnectMode].
     */
    private fun showAutoConnectUi() {
        // Here rather than in the show-methods, so no mode can start an attempt that outlives its
        // own UI. The promotion to OVERLAY comes back through here, and the bound belongs to the
        // attempt rather than to the UI it is wearing.
        ensureAutoConnectWatchdog(rearmed = false)
        when (autoConnectMode) {
            ConnectionUiMode.PILL,
            ConnectionUiMode.PILL_THEN_OVERLAY -> showAutoConnectPill()
            ConnectionUiMode.OVERLAY -> showAutoConnectOverlay()
        }
    }

    /**
     * Cancels an in-progress auto-connect attempt, regardless of whether it
     * has reached the Connecting state yet. Safe to call even if no attempt is
     * pending. Invoked by pill tap, overlay cancel button, and back-press when
     * the overlay is up.
     */
    private fun cancelAutoConnect() {
        if (!autoConnectInProgress) return
        AppLog.i("Auto-connect: cancelled by user (protocol=$autoConnectProtocol)")
        if (autoConnectProtocol == AutoConnectProtocol.CARPLAY) {
            com.andrerinas.openheadunit.connection.carplaynative.CarPlayStatusTracker.clearConnecting()
            AapService.instance?.carPlayWirelessManagerIfMade?.deferBackground(
                com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.CANCEL_REFUSAL_MS
            )
            AapService.instance?.carPlayNativeManagerIfMade?.stop(
                com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeManager.USER_EXIT
            )
            endAutoConnect(success = false)
            return
        }
        // Keep Exit ordering in the service: revoke any retained WPP lease before
        // publishing Disconnected. The overlay can finish without waiting for teardown.
        ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).apply {
            action = AapService.ACTION_DISCONNECT
        })
        endAutoConnect(success = false)
    }

    /**
     * The pill's X, and the new home's Cancel that took the pill's place there: ends the attempt
     * this activity may be tracking, then has the service stop the stack and hold it down.
     * [cancelAutoConnect] alone cannot reach the pre-handshake stages, which are the ones the pill
     * spends most of its life showing.
     */
    fun cancelBringUp(source: String = "status pill X") {
        AppLog.i("MainActivity: $source pressed, stopping the bring-up")
        // Read before the disconnect below, which drops the connection the service would ask.
        val stage = ConnectionStageTracker.stage.value
        val usbAttempt = App.provide(this).commManager.isUsbSession ||
            stage == ConnectionStage.USB_ATTACHED || stage == ConnectionStage.USB_SWITCHING
        // The home's own auto-connect countdown lives in HomeFragment, not here. The countdown
        // only runs while the home's view is up, so the home in the nav host is the one to tell.
        supportFragmentManager.findFragmentById(R.id.main_content)?.childFragmentManager?.fragments
            ?.filterIsInstance<HomeFragment>()?.forEach { it.stopAutoConnectCountdown() }
        cancelAutoConnect()
        ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).apply {
            action = AapService.ACTION_CANCEL_WIRELESS
            putExtra(AapService.EXTRA_USB_ATTEMPT, usbAttempt)
        })
    }

    /**
     * Subscribes to [CommManager.connectionState] to drive the auto-connect overlay.
     *
     * Show: when the overlay is requested via [beginAutoConnect] and the connection
     * advances out of the initial Disconnected state.
     *
     * Hide: on terminal states (HandshakeComplete/TransportStarted = success — AAP
     * projection activity will take over with its own overlay; Error/Disconnected =
     * failure — drop back to HomeFragment so the user can intervene).
     */
    private fun observeConnectionStateForOverlay() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                App.provide(this@MainActivity).commManager.connectionState.collect { state ->
                    when (state) {
                        is CommManager.ConnectionState.Connecting,
                        is CommManager.ConnectionState.Connected,
                        is CommManager.ConnectionState.StartingTransport -> {
                            hasAdvancedToActiveState = true
                            ConnectionStageTracker.report(
                                if (state is CommManager.ConnectionState.StartingTransport) {
                                    ConnectionStage.SECURING
                                } else {
                                    ConnectionStage.CONNECTING
                                }
                            )
                            // The pill/overlay should already be visible (set when auto-connect
                            // was requested); ensure it is in case the request raced with
                            // setContentView or the activity was recreated mid-attempt.
                            if (autoConnectInProgress) {
                                // A deferred attempt has now proven a phone is answering, so it
                                // may take the full screen.
                                if (autoConnectMode == ConnectionUiMode.PILL_THEN_OVERLAY) {
                                    AppLog.i("Auto-connect: a phone is answering, taking the full screen.")
                                    autoConnectMode = ConnectionUiMode.OVERLAY
                                    hideAutoConnectPill()
                                    // A pill that said this phone was disconnected is answered now,
                                    // so that text must not follow it onto the projection screen.
                                    if (autoConnectStatusIsWakeClaim) {
                                        autoConnectStatusText = null
                                        AapProjectionActivity.pendingStatusText = null
                                    }
                                }
                                showAutoConnectUi()
                            }
                        }
                        is CommManager.ConnectionState.HandshakeComplete,
                        is CommManager.ConnectionState.TransportStarted -> {
                            ConnectionStageTracker.report(ConnectionStage.STARTING_PROJECTION)
                            // AapProjectionActivity is launching (HandshakeComplete) or
                            // has launched (TransportStarted). Hide our overlay so we
                            // don't keep video/animation resources alive while AAP
                            // covers us.
                            if (autoConnectInProgress) {
                                AppLog.i("Auto-connect overlay: handshake complete, handing off to projection")
                                endAutoConnect(success = true)
                            }
                        }
                        is CommManager.ConnectionState.Error -> {
                            if (autoConnectInProgress) {
                                AppLog.w("Auto-connect overlay: connection error: ${state.message}")
                                endAutoConnect(success = false)
                            }
                        }
                        is CommManager.ConnectionState.Disconnected -> {
                            // Initial Disconnected on app launch is normal; only treat
                            // as failure if we previously advanced to an active state.
                            if (autoConnectInProgress && hasAdvancedToActiveState) {
                                AppLog.w("Auto-connect overlay: disconnected mid-attempt")
                                endAutoConnect(success = false)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun endAutoConnect(success: Boolean) {
        autoConnectWatchdog?.cancel()
        autoConnectWatchdog = null
        val endedProtocol = autoConnectProtocol
        autoConnectInProgress = false
        autoConnectProtocol = AutoConnectProtocol.ANDROID_AUTO
        autoConnectDeadlineElapsed = 0L
        hasAdvancedToActiveState = false
        autoConnectStatusText = null
        autoConnectStatusIsWakeClaim = false
        if (!success) {
            // Failure path: AAP is not going to launch, so clear the handover
            // value so it can't appear on a later, unrelated connection. On
            // success we leave it alone, AAP either already consumed it in
            // onCreate or is about to.
            AapProjectionActivity.pendingStatusText = null
            // The stack is still armed after a failure, so the pill stays up and falls back to its
            // resting line. beginAttempt, not report: ARMED ranks below whatever it reached.
            if (endedProtocol == AutoConnectProtocol.ANDROID_AUTO &&
                AutoConnectAttemptPolicy.resetsStageOnFailure(autoConnectMode) &&
                ConnectionStageTracker.stage.value != null
            ) {
                ConnectionStageTracker.beginAttempt(ConnectionStage.ARMED)
            }
            renderStagePill(ConnectionStageTracker.stage.value)
        }
        if (success) {
            if (endedProtocol == AutoConnectProtocol.ANDROID_AUTO) {
                bringProjectionToFront()
            }
            // Hiding without an animation avoids the fade competing with the
            // activity transition.
            findViewById<View>(R.id.auto_connect_loading_overlay)?.visibility = View.GONE
            stopAutoConnectVideo()
            autoConnectKenBurnsAnim?.cancel()
            autoConnectKenBurnsAnim = null
        } else {
            hideAutoConnectOverlay()
        }
    }

    private fun showAutoConnectPill() {
        if (viewModel.homeShowsBringUp.value == true) {
            hideAutoConnectPill()
            return
        }
        val pill = findViewById<View>(R.id.auto_connect_pill) ?: return
        val stage = ConnectionStageTracker.stage.value
        val title = applyPillTitle(stage)
        if (pill.visibility == View.VISIBLE) {
            // An attempt that starts while the pill only waited turns the step back into the
            // second line; nothing else would bring it back until the next step.
            applyStageText(stage.takeIf { title != StatusPillPolicy.Title.STEP }, animate = true)
            return
        }

        // After the guard, so a pill that is merely changing step still gets the crossfade below.
        // Reading the tracker here is what restores the step line after an activity recreate.
        applyStageText(stage.takeIf { title != StatusPillPolicy.Title.STEP }, animate = false)
        applyNetworkText(ConnectionStageTracker.network.value, animate = false)
        pill.visibility = View.VISIBLE
        // The pill lives in the notice stack, so the stack is what has to come up.
        findViewById<View>(R.id.status_notices)?.bringToFront()
        // If the splash overlay is still showing, keep it on top of the pill until the splash finishes
        findViewById<View>(R.id.splash_overlay)?.let { splash ->
            if (splash.visibility == View.VISIBLE) {
                splash.bringToFront()
            }
        }
    }

    /**
     * The pill's first line and its spinner. A stack that only waits for the phone shows the step
     * there, without the spinner, so the pill does not claim a start that is not happening (#1147).
     */
    private fun applyPillTitle(stage: ConnectionStage?): StatusPillPolicy.Title {
        val title = stage?.let {
            StatusPillPolicy.title(it, autoConnectInProgress, hasCustomText = autoConnectStatusText != null)
        } ?: if (autoConnectStatusText != null) StatusPillPolicy.Title.CUSTOM else StatusPillPolicy.Title.STARTING
        val startingFallback = if (App.provide(this).settings.showsAndroidAuto()) {
            R.string.android_auto_starting
        } else {
            R.string.carplay_connecting
        }
        findViewById<TextView>(R.id.auto_connect_pill_text)?.text = when (title) {
            StatusPillPolicy.Title.CUSTOM -> autoConnectStatusText
            StatusPillPolicy.Title.STEP -> stage?.let { getString(it.label) }
            StatusPillPolicy.Title.STARTING -> getString(startingFallback)
        }
        findViewById<View>(R.id.auto_connect_pill_spinner)?.visibility =
            if (title == StatusPillPolicy.Title.STEP) View.GONE else View.VISIBLE
        return title
    }

    private fun hideAutoConnectPill() {
        val pill = findViewById<View>(R.id.auto_connect_pill) ?: return
        if (pill.visibility != View.VISIBLE) return
        pill.visibility = View.GONE
    }

    /**
     * Drives the pill off [ConnectionStageTracker]: it is up whenever the connection stack is
     * armed, not only during an auto-connect attempt, and its second line names the current step.
     */
    private fun observeConnectionStage() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ConnectionStageTracker.stage.collect { renderStagePill(it) }
            }
        }
        // It does not move the tracker, so the pill has to be asked again when it changes.
        viewModel.homeShowsBringUp.observe(this) { renderStagePill(ConnectionStageTracker.stage.value) }
        // Nor does a session going live or ending: the tracker can hold the same step across both.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                App.provide(this@MainActivity).commManager.connectionState.collect { state ->
                    if (autoConnectInProgress && autoConnectProtocol == AutoConnectProtocol.CARPLAY &&
                        (state is CommManager.ConnectionState.Connecting ||
                            state is CommManager.ConnectionState.Connected ||
                            state is CommManager.ConnectionState.StartingTransport ||
                            state is CommManager.ConnectionState.HandshakeComplete ||
                            state is CommManager.ConnectionState.TransportStarted)
                    ) {
                        endAutoConnect(success = false)
                        hideAutoConnectPill()
                    }
                    renderStagePill(ConnectionStageTracker.stage.value)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.andrerinas.openheadunit.connection.carplaynative.CarPlayStatusTracker.state.collect { cp ->
                    if (autoConnectInProgress) {
                        when {
                            autoConnectProtocol == AutoConnectProtocol.ANDROID_AUTO && cp.activeOrConnecting -> {
                                endAutoConnect(success = false)
                                hideAutoConnectPill()
                            }
                            autoConnectProtocol == AutoConnectProtocol.CARPLAY && !cp.connecting -> {
                                endAutoConnect(success = cp.live)
                                hideAutoConnectPill()
                            }
                        }
                    }
                    renderStagePill(ConnectionStageTracker.stage.value)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ConnectionStageTracker.network.collect { renderNetworkLine(it) }
            }
        }
        // A refusal is found while this screen is up and the phone is being asked again, so the
        // reason cannot wait for the next resume.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ConnectionIssues.changes.collect { updateConnectionIssueBanner() }
            }
        }
    }

    /** The pill's third line, logged like the step so a screenshot can be read against the log. */
    private fun renderNetworkLine(detail: ConnectionNetworkDetail?) {
        if (detail != renderedNetwork) {
            renderedNetwork = detail
            AppLog.i("MainActivity: status pill network: ${detail?.let { networkText(it) } ?: "none"}")
        }
        applyNetworkText(detail, animate = true)
    }

    private fun networkText(detail: ConnectionNetworkDetail): String {
        val line = ConnectionNetworkDetailPolicy.lineFor(detail)
        return getString(line.id, *line.args.toTypedArray())
    }

    /** Sets the pill's third line. Not announced: the channel is not a step. */
    private fun applyNetworkText(detail: ConnectionNetworkDetail?, animate: Boolean) {
        val networkText = findViewById<TextView>(R.id.auto_connect_pill_network_text) ?: return
        if (detail == null) {
            networkText.animate().cancel()
            networkText.visibility = View.GONE
            return
        }
        val label = networkText(detail)
        if (networkText.visibility == View.VISIBLE && networkText.text == label) return

        networkText.animate().cancel()
        if (!animate || networkText.visibility != View.VISIBLE) {
            networkText.text = label
            networkText.alpha = if (animate) 0f else STAGE_TEXT_ALPHA
            networkText.visibility = View.VISIBLE
            if (animate) networkText.animate().alpha(STAGE_TEXT_ALPHA).setDuration(STAGE_FADE_IN_MS).start()
            return
        }
        networkText.animate().alpha(0f).setDuration(STAGE_FADE_OUT_MS).withEndAction {
            networkText.text = label
            networkText.animate().alpha(STAGE_TEXT_ALPHA).setDuration(STAGE_FADE_IN_MS).start()
        }.start()
    }

    /**
     * Applies the current stage to the pill. Called on every emission and again whenever an
     * attempt ends, because the flow conflates a repeat of the value it already holds.
     */
    private fun renderStagePill(stage: ConnectionStage?) {
        val now = SystemClock.elapsedRealtime()
        val phoneLeftQuiet =
            PhoneExitQuietPolicy.suppressesPill(ConnectionStageTracker.phoneLeftAtMs, now)
        val homeTellsIt = viewModel.homeShowsBringUp.value == true
        val cpState = com.andrerinas.openheadunit.connection.carplaynative.CarPlayStatusTracker.state.value
        if (autoConnectInProgress && autoConnectProtocol == AutoConnectProtocol.CARPLAY && cpState.connecting) {
            if (homeTellsIt || overlayOwnsScreen() || cpState.live) {
                hideAutoConnectPill()
            } else {
                showAutoConnectPill()
            }
            return
        }
        // PILL_THEN_OVERLAY hands the screen to the overlay part-way through an attempt.
        // Re-raising the pill under it would undo that promotion. A live session keeps the tracker
        // on its last step until it ends, and the home seen during one says so already.
        val withheld = StatusPillPolicy.withheld(
            stage = stage,
            sessionLive = ProjectionWatchdogPolicy.isSessionLive(App.provide(this).commManager.connectionState.value),
            overlayOwnsScreen = overlayOwnsScreen(),
            phoneLeftQuiet = phoneLeftQuiet,
            homeTellsIt = homeTellsIt,
            otherProtocolBusy = cpState.activeOrConnecting,
        )
        val shown = StatusPillPolicy.shown(stage, withheld)
        // What the user is actually being told, which no other line records. A reporter's
        // screenshot and their log can then be read against each other. A step the overlay hides
        // is still named: without that, a session where an auto-connect happened to be in flight
        // and one where it did not leave different traces of the same bring-up.
        if (stage != loggedStage || shown != renderedStage) {
            loggedStage = stage
            renderedStage = shown
            val step = when {
                shown != null -> shown.name
                stage == null -> "hidden"
                else -> "${stage.name} (not shown, " + when (withheld) {
                    StatusPillPolicy.Withheld.SESSION_LIVE -> "the session is live"
                    StatusPillPolicy.Withheld.OTHER_PROTOCOL -> "CarPlay is active or connecting"
                    StatusPillPolicy.Withheld.PHONE_LEFT -> "the phone ended the session"
                    StatusPillPolicy.Withheld.HOME_TELLS_IT -> "the home's main button tells it"
                    else -> "the overlay owns the screen"
                } + ")"
            }
            AppLog.i("MainActivity: status pill step: $step")
        }
        // Nothing emits at the end of the hold, so the step that was withheld needs asking for
        // again; without this the pill stays down until the stack's next step.
        phoneExitQuietJob?.cancel()
        if (phoneLeftQuiet) {
            val waitMs = PhoneExitQuietPolicy.remainingMs(ConnectionStageTracker.phoneLeftAtMs, now)
            phoneExitQuietJob = lifecycleScope.launch {
                delay(waitMs)
                renderStagePill(ConnectionStageTracker.stage.value)
            }
        }
        if (shown == null) {
            hideAutoConnectPill()
        } else {
            showAutoConnectPill()
            // Already the first line when the stack only waits, so not repeated under it.
            val title = applyPillTitle(shown)
            applyStageText(shown.takeIf { title != StatusPillPolicy.Title.STEP }, animate = true)
        }
    }

    /**
     * Sets the pill's second line. The crossfade doubles as cover for the pill resizing, which it
     * does on every step because it wraps its content and the labels are translated.
     */
    private fun applyStageText(stage: ConnectionStage?, animate: Boolean) {
        val stageText = findViewById<TextView>(R.id.auto_connect_pill_stage_text) ?: return
        if (stage == null) {
            stageText.animate().cancel()
            stageText.visibility = View.GONE
            return
        }
        val label = getString(stage.label)
        if (stageText.visibility == View.VISIBLE && stageText.text == label) return

        stageText.animate().cancel()
        if (!animate) {
            stageText.text = label
            stageText.alpha = STAGE_TEXT_ALPHA
            stageText.visibility = View.VISIBLE
            return
        }
        // A discrete announcement per step, not an accessibilityLiveRegion: the pill is now
        // permanently on screen, and a live region on one of those floods a screen reader.
        findViewById<View>(R.id.auto_connect_pill)?.announceForAccessibility(label)
        if (stageText.visibility != View.VISIBLE) {
            stageText.text = label
            stageText.alpha = 0f
            stageText.visibility = View.VISIBLE
            stageText.animate().alpha(STAGE_TEXT_ALPHA).setDuration(STAGE_FADE_IN_MS).start()
            return
        }
        stageText.animate().alpha(0f).setDuration(STAGE_FADE_OUT_MS).withEndAction {
            stageText.text = label
            stageText.animate().alpha(STAGE_TEXT_ALPHA).setDuration(STAGE_FADE_IN_MS).start()
        }.start()
    }

    /**
     * Arms the bound when nothing is watching it. The bound lives on the activity that armed it and
     * that activity does not survive a rebuild, so whoever is alive re-arms what is left of it.
     */
    private fun ensureAutoConnectWatchdog(rearmed: Boolean) {
        if (!autoConnectInProgress) return
        if (autoConnectWatchdog?.isActive == true) return
        startAutoConnectWatchdog(rearmed)
    }

    /** @param rearmed whether this activity inherited the attempt rather than starting it. */
    private fun startAutoConnectWatchdog(rearmed: Boolean) {
        autoConnectWatchdog?.cancel()
        val deadline = autoConnectDeadlineElapsed
        val left = AutoConnectAttemptPolicy.remainingMs(deadline, SystemClock.elapsedRealtime())
        val inherited = if (rearmed) ", re-armed" else ""
        AppLog.i(
            "Auto-connect: this attempt gives up in ${left / 1000}s (mode=$autoConnectMode$inherited)"
        )
        autoConnectWatchdog = lifecycleScope.launch {
            // delay() is a postDelayed on the uptime clock, which stops while the unit is
            // suspended, so the deadline is re-read after each sleep rather than assumed spent.
            var remaining = left
            while (autoConnectInProgress && remaining > 0L) {
                delay(remaining)
                remaining = AutoConnectAttemptPolicy.remainingMs(
                    deadline, SystemClock.elapsedRealtime()
                )
            }
            endAutoConnectIfExpired()
        }
    }

    /** Ends an attempt whose bound has passed, wherever that is first noticed. */
    private fun endAutoConnectIfExpired() {
        if (!autoConnectInProgress) return
        if (!AutoConnectAttemptPolicy.hasExpired(
                autoConnectDeadlineElapsed, SystemClock.elapsedRealtime()
            )
        ) return
        AppLog.w("Auto-connect: nothing answered this attempt (mode=$autoConnectMode), ending it")
        endAutoConnect(success = false)
    }

    private fun showAutoConnectOverlay() {
        val overlay = findViewById<View>(R.id.auto_connect_loading_overlay) ?: return
        if (overlay.visibility == View.VISIBLE) return

        overlay.alpha = 1f
        overlay.visibility = View.VISIBLE
        overlay.bringToFront()
        // Once the auto-connect overlay is up there is no point keeping the
        // launch splash around — they would just stack the same dark background.
        findViewById<View>(R.id.splash_overlay)?.visibility = View.GONE

        setupAutoConnectMedia()
    }

    private fun setupAutoConnectMedia() {
        val settings = App.provide(this).settings
        val mediaPath = settings.loadingScreenMediaPath
        val mediaType = settings.loadingScreenMediaType

        val defaultContent = findViewById<View>(R.id.auto_connect_loading_default_content)
        val customTextOverlay = findViewById<View>(R.id.auto_connect_loading_custom_text_overlay)
        val customImage = findViewById<ImageView>(R.id.auto_connect_loading_custom_image)
        val customVideo = findViewById<VideoView>(R.id.auto_connect_loading_custom_video)
        val overlay = findViewById<View>(R.id.auto_connect_loading_overlay)

        // Apply the optional custom status text (e.g. "Connecting to Pixel 8…").
        // Falls back to the default "Android Auto is starting…" when no override
        // is set. Both the default and custom-media text overlays share the same
        // string so the wording stays consistent regardless of media presence.
        val defaultStartingRes = if (App.provide(this).settings.showsAndroidAuto()) {
            R.string.android_auto_starting
        } else {
            R.string.carplay_connecting
        }
        val statusText = autoConnectStatusText ?: getString(defaultStartingRes)
        findViewById<android.widget.TextView>(R.id.auto_connect_loading_default_text)?.text = statusText
        findViewById<android.widget.TextView>(R.id.auto_connect_loading_custom_text)?.text = statusText

        if (mediaPath.isEmpty() || mediaType.isEmpty()) {
            // No custom media — show default text + spinner over the dark backdrop.
            defaultContent?.visibility = View.VISIBLE
            customTextOverlay?.visibility = View.GONE
            customImage?.visibility = View.GONE
            customVideo?.visibility = View.GONE
            overlay?.setBackgroundColor(Color.BLACK)
            return
        }

        val file = File(mediaPath)
        if (!file.exists()) {
            // Stored path is stale — reset and fall back to default.
            settings.loadingScreenMediaPath = ""
            settings.loadingScreenMediaType = ""
            defaultContent?.visibility = View.VISIBLE
            customTextOverlay?.visibility = View.GONE
            customImage?.visibility = View.GONE
            customVideo?.visibility = View.GONE
            overlay?.setBackgroundColor(Color.parseColor("#CC000000"))
            return
        }

        defaultContent?.visibility = View.GONE
        overlay?.setBackgroundColor(Color.BLACK)

        if (settings.loadingScreenShowText) {
            customTextOverlay?.visibility = View.VISIBLE
        } else {
            customTextOverlay?.visibility = View.GONE
        }

        val keepRatio = settings.loadingScreenKeepAspectRatio
        val scalePercent = settings.loadingScreenScalePercent
        val scale = scalePercent / 100f

        val ov = overlay
        val img = customImage
        if (ov != null && img != null) {
            ov.post {
                val cw = ov.width
                val ch = ov.height
                if (cw > 0 && ch > 0) {
                    val lp = img.layoutParams as? FrameLayout.LayoutParams
                    if (lp != null) {
                        lp.width = (cw * scale).toInt()
                        lp.height = (ch * scale).toInt()
                        lp.gravity = android.view.Gravity.CENTER
                        img.layoutParams = lp
                    }
                }
            }
        }
        customImage?.scaleType = if (keepRatio) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.FIT_XY

        try {
            when (mediaType) {
                "image" -> {
                    customVideo?.visibility = View.GONE
                    customImage?.visibility = View.VISIBLE
                    if (customImage != null) {
                        ActivityState.glide(this).load(file).into(customImage)
                        if (keepRatio) {
                            autoConnectKenBurnsAnim?.cancel()
                            val scaleAnim = ObjectAnimator.ofPropertyValuesHolder(
                                customImage,
                                PropertyValuesHolder.ofFloat("scaleX", 1.0f, 1.05f),
                                PropertyValuesHolder.ofFloat("scaleY", 1.0f, 1.05f)
                            )
                            scaleAnim.duration = 8000
                            scaleAnim.repeatMode = ObjectAnimator.REVERSE
                            scaleAnim.repeatCount = ObjectAnimator.INFINITE
                            scaleAnim.start()
                            autoConnectKenBurnsAnim = scaleAnim
                        }
                    }
                }
                "gif" -> {
                    customVideo?.visibility = View.GONE
                    customImage?.visibility = View.VISIBLE
                    if (customImage != null) {
                        ActivityState.glide(this).asGif().load(file).into(customImage)
                    }
                }
                "video" -> {
                    customImage?.visibility = View.GONE
                    customVideo?.visibility = View.VISIBLE
                    customVideo?.setVideoPath(file.absolutePath)
                    customVideo?.setOnPreparedListener { mp ->
                        mp.isLooping = settings.loadingScreenLoopVideo
                        mp.setVolume(0f, 0f)

                        try {
                            val vw = mp.videoWidth
                            val vh = mp.videoHeight
                            if (overlay != null) {
                                val cw = overlay.width
                                val ch = overlay.height
                                if (cw > 0 && ch > 0) {
                                    val lp = customVideo.layoutParams as FrameLayout.LayoutParams
                                    if (keepRatio && vw > 0 && vh > 0) {
                                        val videoRatio = vw.toFloat() / vh
                                        val containerRatio = cw.toFloat() / ch
                                        val baseWidth: Int
                                        val baseHeight: Int
                                        if (videoRatio > containerRatio) {
                                            baseWidth = cw
                                            baseHeight = (cw / videoRatio).toInt()
                                        } else {
                                            baseHeight = ch
                                            baseWidth = (ch * videoRatio).toInt()
                                        }
                                        lp.width = (baseWidth * scale).toInt()
                                        lp.height = (baseHeight * scale).toInt()
                                    } else {
                                        lp.width = (cw * scale).toInt()
                                        lp.height = (ch * scale).toInt()
                                    }
                                    lp.gravity = android.view.Gravity.CENTER
                                    customVideo.layoutParams = lp
                                }
                            }
                        } catch (e: Exception) {
                            AppLog.w("Auto-connect overlay: could not resize video: ${e.message}")
                        }
                    }
                    customVideo?.setOnErrorListener { _, _, _ ->
                        AppLog.e("Auto-connect overlay: error playing custom video")
                        // Fall back to default text on video error.
                        findViewById<View>(R.id.auto_connect_loading_custom_video)?.visibility = View.GONE
                        customTextOverlay?.visibility = View.GONE
                        defaultContent?.visibility = View.VISIBLE
                        overlay?.setBackgroundColor(Color.BLACK)
                        true
                    }
                    customVideo?.start()
                }
            }
        } catch (e: Exception) {
            AppLog.e("Auto-connect overlay: failed to load media: ${e.message}")
            customImage?.visibility = View.GONE
            customVideo?.visibility = View.GONE
            customTextOverlay?.visibility = View.GONE
            defaultContent?.visibility = View.VISIBLE
            overlay?.setBackgroundColor(Color.BLACK)
        }
    }

    private fun hideAutoConnectOverlay() {
        val overlay = findViewById<View>(R.id.auto_connect_loading_overlay) ?: return
        if (overlay.visibility != View.VISIBLE) return

        // Stop video FIRST — VideoView's SurfaceView ignores parent alpha animations
        // and would otherwise stay visible during the fade-out.
        stopAutoConnectVideo()
        autoConnectKenBurnsAnim?.cancel()
        autoConnectKenBurnsAnim = null
        findViewById<View>(R.id.auto_connect_loading_custom_video)?.visibility = View.GONE
        findViewById<View>(R.id.auto_connect_loading_custom_image)?.visibility = View.GONE
        findViewById<View>(R.id.auto_connect_loading_custom_text_overlay)?.visibility = View.GONE

        val hasCustomVideo = App.provide(this).settings.loadingScreenMediaType == "video"
        if (hasCustomVideo) {
            overlay.visibility = View.GONE
        } else {
            overlay.animate()
                .alpha(0f)
                .setDuration(300)
                .withEndAction {
                    overlay.visibility = View.GONE
                    overlay.alpha = 1f
                }
                .start()
        }
    }

    private fun stopAutoConnectVideo() {
        findViewById<VideoView>(R.id.auto_connect_loading_custom_video)?.let {
            try {
                if (it.isPlaying) it.stopPlayback()
                it.suspend()
            } catch (_: Exception) {}
        }

        // Register recreate receiver so SettingsFragment can request MainActivity recreate
        ContextCompat.registerReceiver(
            this, recreateReceiver,
            android.content.IntentFilter(ACTION_RECREATE_MAIN),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isRecreateReceiverRegistered = true
    }

    private fun showSplashWithDelay(delayMs: Long) {
        val overlay = findViewById<View>(R.id.splash_overlay) ?: return
        lifecycleScope.launch(Dispatchers.Main) {
            if (delayMs > 0) {
                delay(delayMs)
            }
            overlay.animate()
                .alpha(0f)
                .setDuration(300)
                .withEndAction {
                    overlay.visibility = View.GONE
                }
                .start()
        }
    }

    fun dismissSplashImmediately() {
        val overlay = findViewById<View>(R.id.splash_overlay) ?: return
        overlay.animate().cancel()
        overlay.visibility = View.GONE
    }

    private fun setupWifiDirectInfo() {
        val tvInfo = findViewById<android.widget.TextView>(R.id.wifi_direct_info)
        val settings = Settings(this)

        lifecycleScope.launch {
            AapService.wifiDirectName.collectLatest { name ->
                val isHelperMode = settings.wifiConnectionMode == WifiLauncherMode.HELPER
                if (isHelperMode && name != null) {
                    tvInfo.text = "WiFi Direct: $name"
                    tvInfo.visibility = View.VISIBLE
                } else {
                    tvInfo.visibility = View.GONE
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        // Free media resources whenever the activity is backgrounded. Covers user
        // pressing Home, AapProjectionActivity coming to front (success), and
        // navigating to SettingsActivity. The connection itself keeps running in
        // AapService; this only tears down the visual indicator. The watchdog is
        // intentionally NOT cancelled here so the flag is still cleared if every
        // remaining state transition happens while the activity is stopped.
        if (findViewById<View>(R.id.auto_connect_loading_overlay)?.visibility == View.VISIBLE) {
            stopAutoConnectVideo()
            autoConnectKenBurnsAnim?.cancel()
            autoConnectKenBurnsAnim = null
            findViewById<View>(R.id.auto_connect_loading_overlay)?.visibility = View.GONE
        }
        // Pill has no media resources but should also be hidden so it doesn't
        // briefly flash on resume before the observer re-applies the UI.
        findViewById<View>(R.id.auto_connect_pill)?.visibility = View.GONE
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            // Like any launcher, Home leaves whatever inner screen was open (USB list, network
            // list, app drawer) for the home itself. The home then shows its first page.
            returnToHomeRoot()
            viewModel.homePressed.value = SystemClock.uptimeMillis()
        }
        applyTurnScreenOn(intent)
        handleLaunchIntent(intent)
        if (intent.getStringExtra(EXTRA_LAUNCH_SOURCE) == LAUNCH_SOURCE_USB) beginUsbAutoConnect()
    }

    /**
     * Pops the nav back stack down to the home. super.onNewIntent has already marked the fragment
     * state as not saved, so the pop is legal here; the check only guards a host that changes that.
     */
    private fun returnToHomeRoot() {
        val navHost = supportFragmentManager.findFragmentById(R.id.main_content)
            as? androidx.navigation.fragment.NavHostFragment ?: return
        val navController = navHost.navController
        val current = navController.currentDestination?.id ?: return
        if (current == R.id.homeFragment) return
        if (supportFragmentManager.isStateSaved) {
            AppLog.w("MainActivity: Home key on an inner screen with the fragment state saved, not popping")
            return
        }
        if (navController.popBackStack(R.id.homeFragment, false)) {
            AppLog.i("MainActivity: Home key, back to the home from ${runCatching { resources.getResourceEntryName(current) }.getOrDefault(current.toString())}")
        } else {
            AppLog.w("MainActivity: Home key, the home is not on the back stack")
        }
    }

    /**
     * Releases the boot-loop guard, but only when a person opened the app.
     *
     * The distinction matters: the service launches this activity itself on every boot auto-start
     * ([AapService] passes "Boot auto-start"), so clearing unconditionally would reset the guard on
     * exactly the runs it exists to count. Tapping the guard's own notification does count as
     * opening it by hand — that is a person reading the notice and acting on it.
     */
    private fun clearBootLoopGuardIfOpenedByHand() {
        // No source at all is a launcher tap, which is as human as it gets.
        val source = intent?.getStringExtra(EXTRA_LAUNCH_SOURCE) ?: ""
        if (AUTOMATIC_LAUNCH_SOURCES.contains(source)) return
        Settings.clearBootLoopState(this)
    }

    private fun logLaunchSource() {
        val source = intent?.getStringExtra(EXTRA_LAUNCH_SOURCE)
        if (source != null) {
            AppLog.i("App launched via: $source")
            return
        }

        val referrer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            referrer?.toString()
        } else null

        val isLauncherTap = intent?.action == Intent.ACTION_MAIN &&
                intent.hasCategory(Intent.CATEGORY_LAUNCHER)

        if (isLauncherTap) {
            AppLog.i("App launched by user tap (referrer: ${referrer ?: "none"})")
        } else if (referrer != null) {
            AppLog.i("App launched by third party: $referrer (action: ${intent?.action})")
        } else {
            AppLog.i("App launched, source unknown (action: ${intent?.action})")
        }
    }

    private fun forceSelfModeLaunch() {
        HomeFragment.forceSelfModeLaunch = true
        val selfModeIntent = Intent(this, AapService::class.java).apply {
            this.action = AapService.ACTION_START_SELF_MODE
        }
        ContextCompat.startForegroundService(this, selfModeIntent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return

        if (intent.getBooleanExtra(EXTRA_SHOW_DRIVER_SELECTOR, false)) {
            AppLog.i("MainActivity: EXTRA_SHOW_DRIVER_SELECTOR received")
            HomeFragment.requestDriverSelection = true
            intent.removeExtra(EXTRA_SHOW_DRIVER_SELECTOR)
        }

        val intentData = intent.data
        val intentAction = intent.action

        if (intentAction == "com.andrerinas.openheadunit.ACTION_EXIT") {
            AppLog.i("MainActivity: Received exit action")
            serviceStartPending = false
            val exitIntent = Intent(this, AapService::class.java).apply {
                this.action = AapService.ACTION_STOP_SERVICE
            }
            ContextCompat.startForegroundService(this, exitIntent)
            finishAffinity()
            return
        }

        if (intentAction == AapService.ACTION_START_SELF_MODE ||
           (intentData?.scheme == "headunit" && intentData.host == "selfmode")) {
            AppLog.i("MainActivity: Forced self-mode start requested")
            forceSelfModeLaunch()
        }

        if (intent.getStringExtra(EXTRA_LAUNCH_SOURCE) == LAUNCH_SOURCE_BLUETOOTH) {
            // The service has already been told to arm wireless; this is the non-blocking pill
            // while it does, and the Self Mode launch, which only an activity can start because
            // HomeFragment owns the VPN consent and the projection needs a foreground window.
            val commManager = App.provide(this).commManager
            val settings = App.provide(this).settings
            // The service refuses this arrival while the pill's X holds, and a pill with nothing
            // behind it would otherwise sit there for the watchdog's full deadline.
            if (!commManager.isConnected && AapService.instance?.wirelessCancelledByUser() != true) {
                beginAutoConnect(LAUNCH_SOURCE_BLUETOOTH, ConnectionUiMode.PILL)
            }
            val launchesSelfMode = BtAutoStartRearmPolicy.launchesSelfMode(
                selfSelected = settings.showsSelf(),
                wirelessSelected = settings.showsWifi(),
                mode = settings.wifiConnectionMode,
                sessionUp = commManager.isConnected,
                nativeAttemptInFlight = AapService.instance?.nativeAttemptInFlight()
            )
            if (launchesSelfMode) {
                AppLog.i("MainActivity: Bluetooth auto-start: forcing a Self Mode launch")
                forceSelfModeLaunch()
            } else {
                AppLog.i("MainActivity: Bluetooth auto-start: leaving Self Mode alone")
            }
        }

        if (intent.action == Intent.ACTION_VIEW) {
            if (intentData?.scheme == "headunit" && intentData.host == "connect") {
                val ip = intentData.getQueryParameter("ip")
                if (!ip.isNullOrEmpty()) {
                    AppLog.i("Received connect intent for IP: $ip")
                    ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).apply {
                        action = AapService.ACTION_CONNECT_SOCKET
                    })
                    lifecycleScope.launch(Dispatchers.IO) { App.provide(this@MainActivity).commManager.connect(ip, 5277, ConnectionPriorityPolicy.Tier.USER) }
                } else {
                    AppLog.i("Received connect intent without IP -> triggering last session auto-connect")
                    val autoIntent = Intent(this, AapService::class.java).apply {
                        action = AapService.ACTION_CHECK_USB
                        putExtra(AapService.EXTRA_USER_REQUESTED, true)
                    }
                    ContextCompat.startForegroundService(this, autoIntent)
                }
            } else if (intentData?.scheme == "headunit" && intentData.host == "disconnect") {
                AppLog.i("Received disconnect intent")
                val stopIntent = Intent(this, AapService::class.java).apply {
                    action = AapService.ACTION_DISCONNECT
                }
                ContextCompat.startForegroundService(this, stopIntent)
            } else if (intentData?.scheme == "headunit" && intentData.host == "exit") {
                AppLog.i("Received full exit intent via deep link")
                serviceStartPending = false
                val exitIntent = Intent(this, AapService::class.java).apply {
                    action = AapService.ACTION_STOP_SERVICE
                }
                ContextCompat.startForegroundService(this, exitIntent)
                finishAffinity()
            }
        }
    }

    private fun requestPermissions() {
        if (hasRequestedPermissionsThisSession) return
        // Single source of truth: the same registry the wizard/Settings permissions screen use.
        val permissionsToRequest = AppPermissions.missingNormalPermissions(this)

        if (permissionsToRequest.isNotEmpty()) {
            hasRequestedPermissionsThisSession = true
            AppLog.i("Requesting missing permissions: $permissionsToRequest")
            ActivityCompat.requestPermissions(
                this,
                permissionsToRequest.toTypedArray(),
                permissionRequestCode
            )
        } else {
            AppLog.d("All required permissions already granted.")
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequestCode) {
            hasRequestedPermissionsThisSession = true
            AppLog.i("MainActivity: Permissions request completed.")
        }
    }

    private fun setFullscreen() {
        val root = findViewById<View>(R.id.root)
        val appSettings = Settings(this)
        SystemUI.apply(window, root, appSettings.fullscreenMode)
        SystemUI.keepLegacyBarsHidden(window, appSettings.fullscreenMode)
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        ProjectionRaiseGate.noteOurScreenInFront()
        userLeftDeliberately = false
        SettingsActivity.onMainScreenResumed()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        window.peekDecorView()?.let { v ->
            imm?.hideSoftInputFromWindow(v.windowToken, 0)
        }
        setFullscreen()
        applyWindowBackground()

        checkSetupFlow()

        requestedOrientation = Settings(this).screenOrientation.androidOrientation
        ContextCompat.registerReceiver(this, orientationReceiver, android.content.IntentFilter(AapService.ACTION_ORIENTATION_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        isOrientationReceiverRegistered = true

        // If an Android Auto session is active, bring the projection activity to front. As the
        // unit's launcher the home is the base screen and intentional backgrounding stays here;
        // if a foreign app (e.g. OEM NTG / radio / reverse camera) covered projection and then
        // returned via HOME, hand straight back to projection.
        val sessionConnected = App.provide(this).commManager.isConnected
        if (!sessionConnected) {
            AapProjectionActivity.userMovedToHome = false
            AapProjectionActivity.coveredByOtherApp = false
        } else if (LauncherProjectionResumePolicy.shouldResumeOnMainResume(
                isConnected = true,
                isPiPActive = App.isPiPActive,
                projectionForeground = AapProjectionActivity.isForeground,
                isDefaultLauncher = CarLauncherManager.isDefaultLauncher(this),
                userMovedToHome = AapProjectionActivity.userMovedToHome,
                coveredByOtherApp = AapProjectionActivity.coveredByOtherApp
            )
        ) {
            AapProjectionActivity.coveredByOtherApp = false
            AppLog.i("MainActivity: Active session detected, bringing projection to front")
            bringProjectionToFront()
        }

        // Every coroutine bound dies with the activity that owned it, and a resume is the one
        // thing a recreated one always does, so the deadline is read here and re-armed here.
        endAutoConnectIfExpired()
        ensureAutoConnectWatchdog(rearmed = true)

        // Coming back from a failed attempt lands here, so this is where the reason gets said.
        updateConnectionIssueBanner()

        checkOverlayPermission()
    }

    private fun checkOverlayPermission() {
        val settings = App.provide(this).settings
        if (settings.enableFloatingButton && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                FloatingButtonManager.requestOverlayPermission(this)
            }
        }
    }

    /**
     * Show why the last connection attempt failed, if anything is still wrong.
     *
     * Reads four stored stamps and nothing else - no sockets, no binder - so it is safe to run on
     * every resume. The conditions themselves are detected far from here, on the connection path,
     * and merely recorded; see [ConnectionIssues].
     *
     * Deliberately not driven by CommManager.connectionState. Its Error value is never delivered
     * to a collector - the flow is conflated and startHandshake() overwrites Error with
     * Disconnected before any collector resumes - so a banner hung off it would never appear.
     */
    /** The condition the banner is currently reporting, so the log line is not repeated. */
    private var loggedBannerIssue: ConnectionIssue? = null

    /** Whether the connection issue banner is on screen, so the home holds its own hints back. */
    fun connectionIssueBannerShown(): Boolean =
        findViewById<View>(R.id.connection_issue_banner)?.visibility == View.VISIBLE

    private fun updateConnectionIssueBanner() {
        val banner = findViewById<View>(R.id.connection_issue_banner) ?: return
        val text = findViewById<android.widget.TextView>(R.id.connection_issue_text)
        val dismiss = findViewById<View>(R.id.connection_issue_dismiss)

        val settings = Settings(this)
        val issue = try {
            ConnectionIssueBannerPolicy.bannerFor(
                standing = ConnectionIssues.standing(this),
                dismissedAtEpochMs = settings.connectionIssueDismissedAtEpochMs,
                sessionConnected = App.provide(this).commManager.isConnected,
                onboardingComplete =
                    settings.onboardingVersion >= OnboardingActivity.CURRENT_ONBOARDING_VERSION,
                relevant = ConnectionIssueBannerPolicy.relevantNow(
                    mode = settings.wifiConnectionMode.id,
                    transport = settings.nativeApStrategy,
                    wirelessSelected = settings.showsWifi(),
                    localHotspot = LocalHotspotPolicy.source(Build.VERSION.SDK_INT, settings.useSystemHotspot) ==
                        LocalHotspotPolicy.Source.LOCAL_ONLY,
                    wifiOn = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled,
                    sdkInt = Build.VERSION.SDK_INT
                ),
                remedyApplied = ConnectionIssueBannerPolicy.remedyApplied(
                    hotspotSsid = settings.hotspotSsid,
                    hotspotPassword = settings.hotspotPassword,
                    staticBssid = settings.staticBSSID,
                    staticP2pBssid = settings.staticP2pBSSID
                )
            )
        } catch (e: Exception) {
            AppLog.w("MainActivity: could not read the connection issue record: ${e.message}")
            null
        }

        if (issue == null) {
            banner.visibility = View.GONE
            loggedBannerIssue = null
            return
        }

        text?.setText(
            when (issue) {
                ConnectionIssue.BLUETOOTH_SENT_NO_DATA -> R.string.connection_issue_banner_bt_silent
                ConnectionIssue.BSSID_UNAVAILABLE -> R.string.connection_issue_banner_bssid
                ConnectionIssue.HOTSPOT_CONFIG_UNREADABLE -> R.string.connection_issue_banner_hotspot_config
                ConnectionIssue.HOTSPOT_NOT_RUNNING -> R.string.connection_issue_banner_hotspot_off
                ConnectionIssue.LOCAL_HOTSPOT_FAILED -> R.string.connection_issue_banner_local_hotspot
                ConnectionIssue.WIFI_DIRECT_GROUP_REFUSED ->
                    R.string.connection_issue_banner_wifi_direct_refused
                ConnectionIssue.WIFI_DIRECT_STACK_CYCLED ->
                    R.string.connection_issue_banner_wifi_direct_cycled
                ConnectionIssue.WIFI_DIRECT_STACK_STUCK ->
                    R.string.connection_issue_banner_wifi_direct_stuck
                ConnectionIssue.WIFI_DIRECT_RESTARTS_UNIT ->
                    R.string.connection_issue_banner_wifi_direct_restarts_unit
                ConnectionIssue.WIFI_RADIO_OFF ->
                    R.string.connection_issue_banner_wifi_radio_off
                ConnectionIssue.VIDEO_LINK_TOO_SLOW ->
                    R.string.connection_issue_banner_video_link_too_slow
                ConnectionIssue.FIVE_GHZ_CHANNEL_REFUSED ->
                    R.string.connection_issue_banner_five_ghz_channel_refused
                ConnectionIssue.HEADUNIT_SERVER_NOT_ANSWERING ->
                    R.string.connection_issue_banner_headunit_server_deaf
                ConnectionIssue.AA_LACKS_PROJECTION_ROLE ->
                    R.string.connection_issue_banner_aa_projection_role
                ConnectionIssue.HANDS_FREE_HELD_ELSEWHERE ->
                    R.string.connection_issue_banner_hands_free_held
                ConnectionIssue.HANDS_FREE_RECORD_REFUSED ->
                    R.string.connection_issue_banner_hands_free_record_refused
                ConnectionIssue.PHONE_REFUSED_HANDS_FREE ->
                    R.string.connection_issue_banner_phone_refused_hands_free
                ConnectionIssue.PHONE_HOLDS_STALE_ENDPOINT ->
                    R.string.connection_issue_banner_stale_endpoint
                ConnectionIssue.HOME_WIFI_REJOINED_BESIDE_GROUP ->
                    R.string.connection_issue_banner_home_wifi_rejoined
                ConnectionIssue.STALE_USB_ACCESSORY ->
                    R.string.connection_issue_banner_stale_usb_accessory
                ConnectionIssue.STATION_SCANS_STALL_LINK ->
                    R.string.connection_issue_banner_scan_stall
            }
        )
        banner.setOnClickListener { openRemedyFor(issue) }
        dismiss?.setOnClickListener {
            // Per occurrence, not permanent: the stamp is compared against the next raise, so the
            // banner comes back on its own the next time the same thing happens.
            Settings(this).connectionIssueDismissedAtEpochMs = System.currentTimeMillis()
            banner.visibility = View.GONE
        }
        banner.visibility = View.VISIBLE
        // Once per condition rather than once per resume: this screen is resumed constantly and a
        // line repeated fifty times in a reporter's log buries the one that explains the failure.
        if (loggedBannerIssue != issue) {
            loggedBannerIssue = issue
            AppLog.i("MainActivity: showing the connection issue banner for $issue")
        }
    }

    /**
     * The stuck-stack banner's action. Restarts WiFi itself when it can; otherwise opens the system
     * WiFi panel, where switching WiFi off and on is two taps.
     */
    private fun restartWifiFromBanner() {
        lifecycleScope.launch {
            val route = WifiStackRecovery.availableRoute()
            if (route == OemAppManager.ExecutionBackend.NONE && !Settings(this@MainActivity).wifiRestartRootGranted) {
                openWifiPanel()
                return@launch
            }
            ToastUtils.showToast(this@MainActivity, R.string.wifi_restart_running, Toast.LENGTH_SHORT, force = true)
            val (ok, _) = WifiStackRecovery.restartWifi(applicationContext, "banner tap")
            if (!ok) {
                ToastUtils.showToast(this@MainActivity, R.string.wifi_restart_failed, Toast.LENGTH_LONG, force = true)
                openWifiPanel()
            }
        }
    }

    private fun confirmScanStallRemedy() {
        MaterialAlertDialogBuilder(this, R.style.DarkAlertDialog)
            .setTitle(R.string.scan_stall_dialog_title)
            .setMessage(R.string.scan_stall_dialog_message)
            .setPositiveButton(R.string.scan_stall_dialog_switch) { _, _ -> applyScanStallRemedy() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** The same setup path as the settings row: prove the route now, or hand over the WiFi panel. */
    private fun applyScanStallRemedy() {
        HotspotWifiOff.switchFromScanStall(applicationContext) { noRoute ->
            // Never over another screen, such as a projection that started during the prompt.
            if (noRoute && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) openWifiPanel()
            // The screen may be gone by now.
            if (lifecycle.currentState != Lifecycle.State.DESTROYED) updateConnectionIssueBanner()
        }
    }

    private fun openWifiPanel() {
        try {
            startActivity(WifiStackRecovery.wifiPanelIntent())
        } catch (e: Exception) {
            AppLog.w("MainActivity: could not open the WiFi panel: ${e.message}")
        }
    }

    /**
     * Open Settings on the row that fixes [issue].
     *
     * Seeds the search box rather than using EXTRA_DESTINATION, which targets a whole screen: every
     * remedy is a row inside the settings list, and search is the only thing that reaches them
     * regardless of the Basic/Advanced tier. Static BSSID is Advanced-only, so a Basic-mode user
     * sent to Settings without this would not find the row the banner just named.
     *
     * The hotspot query is a phrase carried in both override rows' search keywords rather than
     * either row's title, because that condition needs *both* of them: with a manual name set the
     * device's own configuration is never read, so a blank password is sent as an open network
     * instead of falling back. Seeding the name alone landed the user on one row, with nothing on
     * screen saying the other was also required.
     */
    private fun openRemedyFor(issue: ConnectionIssue) {
        val query = when (issue) {
            // The remedy is on the phone, so there is no row here to send anyone to.
            ConnectionIssue.HEADUNIT_SERVER_NOT_ANSWERING -> return
            // No setting here reaches Android Auto's role.
            ConnectionIssue.AA_LACKS_PROJECTION_ROLE -> return
            // The remedy is the cable.
            ConnectionIssue.STALE_USB_ACCESSORY -> return
            // The remedy is the other device's Bluetooth connection, which no setting here reaches.
            ConnectionIssue.HANDS_FREE_HELD_ELSEWHERE -> return
            // This unit's own Bluetooth stack refused the record. No row here changes its answer.
            ConnectionIssue.HANDS_FREE_RECORD_REFUSED -> return
            // The remedy is one of the phone's other audio devices, which no setting here reaches.
            ConnectionIssue.PHONE_REFUSED_HANDS_FREE -> return
            // The remedy is on the phone, and this unit is already applying the one it has.
            ConnectionIssue.PHONE_HOLDS_STALE_ENDPOINT -> return
            // The remedy moves the route, so its cost is named before anything changes.
            ConnectionIssue.STATION_SCANS_STALL_LINK -> {
                confirmScanStallRemedy()
                return
            }
            // The remedy is a WiFi restart: done here when root or local ADB allows, else the panel.
            ConnectionIssue.WIFI_DIRECT_STACK_STUCK -> {
                restartWifiFromBanner()
                return
            }
            // Auto-reconnect is a per-network switch in Android's own WiFi settings.
            ConnectionIssue.HOME_WIFI_REJOINED_BESIDE_GROUP -> {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
                } catch (e: Exception) {
                    AppLog.w("MainActivity: could not open the WiFi settings: ${e.message}")
                }
                return
            }
            ConnectionIssue.BLUETOOTH_SENT_NO_DATA -> getString(R.string.wireless_mode)
            ConnectionIssue.BSSID_UNAVAILABLE -> getString(R.string.static_bssid_title)
            ConnectionIssue.HOTSPOT_CONFIG_UNREADABLE ->
                getString(R.string.connection_issue_remedy_hotspot_query)
            ConnectionIssue.HOTSPOT_NOT_RUNNING -> getString(R.string.auto_enable_hotspot)
            ConnectionIssue.LOCAL_HOTSPOT_FAILED -> getString(R.string.use_system_hotspot)
            ConnectionIssue.WIFI_DIRECT_GROUP_REFUSED -> getString(R.string.native_ap_transport)
            ConnectionIssue.WIFI_DIRECT_STACK_CYCLED -> getString(R.string.native_ap_transport)
            ConnectionIssue.WIFI_DIRECT_RESTARTS_UNIT -> getString(R.string.native_ap_transport)
            ConnectionIssue.WIFI_RADIO_OFF -> getString(R.string.native_ap_transport)
            ConnectionIssue.VIDEO_LINK_TOO_SLOW -> getString(R.string.fps_limit)
            ConnectionIssue.FIVE_GHZ_CHANNEL_REFUSED -> getString(R.string.wifi_direct_band)
        }
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_SEARCH_QUERY, query)
        )
    }

    /**
     * The one place the projection relaunch intent is built. The guards stay at the call sites
     * on purpose - they differ (post-connect must launch unconditionally, onResume checks
     * foreground) - but the flag recipe must not drift between copies: this launch is what
     * rebuilds the projection after singleTask semantics tore it down, and the torn-down
     * instance's late surface callback is exactly the stale-owner case the decoder's ownership
     * gate exists for.
     */
    private fun bringProjectionToFront() {
        if (!ProjectionRaiseGate.allows(ProjectionCoverPolicy.Trigger.HOME_SCREEN, opensProjection = true)) return
        val aapIntent = AapProjectionActivity.intent(this).apply {
            putExtra(AapProjectionActivity.EXTRA_FOCUS, true)
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(aapIntent, DisplayTargets.projectionLaunchOptions(this, Settings(this)))
    }

    private fun bringCarPlayToFront() {
        val cpIntent = Intent(this, com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(cpIntent, DisplayTargets.projectionLaunchOptions(this, Settings(this)))
    }

    /** Lights the panel, and asks to lift a keyguard, for a service-raised launch; onPause clears it so a later resume does not. */
    private fun applyTurnScreenOn(launchIntent: Intent?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 &&
            launchIntent?.getBooleanExtra(EXTRA_TURN_SCREEN_ON, false) == true) {
            setTurnScreenOn(true)
            ScreenPower.requestDismissKeyguard(this, "MainActivity")
        }
    }

    private var serviceStartPending = false
    private val deferredServiceStart = Runnable { runDeferredServiceStart() }

    private fun startPlainService() {
        ContextCompat.startForegroundService(this, Intent(this, AapService::class.java))
    }

    private fun runDeferredServiceStart() {
        if (!serviceStartPending) return
        serviceStartPending = false
        if (ServiceStartPolicy.sendsDeferredStart(AapService.instance != null)) startPlainService()
    }

    /** The plain start runs at the first frame, after 3 s, on pause or on destroy, whichever is first. */
    private fun armDeferredServiceStart() {
        serviceStartPending = true
        val decor = window.decorView
        decor.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val observer = decor.viewTreeObserver
                if (observer.isAlive) observer.removeOnPreDrawListener(this)
                decor.post(deferredServiceStart)
                return true
            }
        })
        decor.postDelayed(deferredServiceStart, ServiceStartPolicy.FALLBACK_MS)
    }

    /** The next onPause is the user's own doing: not a foreign cover. */
    override fun onUserLeaveHint() {
        userLeftDeliberately = true
        super.onUserLeaveHint()
    }

    override fun onPause() {
        super.onPause()
        isForeground = false
        ProjectionRaiseGate.onPaused(this, "MainActivity", userLeftDeliberately)
        runDeferredServiceStart()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) setTurnScreenOn(false)
        if (isOrientationReceiverRegistered) {
            unregisterReceiver(orientationReceiver)
            isOrientationReceiverRegistered = false
        }
    }

    fun checkSetupFlow() {
        val appSettings = Settings(this)
        // Show the intelligent onboarding wizard once whenever the stored version is
        // older than the current one (covers fresh installs and upgraders alike).
        val wizardPending = appSettings.onboardingVersion < OnboardingActivity.CURRENT_ONBOARDING_VERSION
        if (wizardPending && !OnboardingActivity.deferredThisSession) {
            // The wizard's permissions step handles runtime permissions, so don't also prompt here.
            // The wizard has a task of its own (see the manifest), so a Home intent that clears
            // this singleTask activity's task leaves it alive. NEW_TASK with the same plain intent
            // brings that task back as it was, at the step and screen the user left, instead of
            // starting a second wizard, however many times this runs.
            startActivity(Intent(this, OnboardingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else if (!wizardPending) {
            // Onboarding already completed (e.g. upgraders): request runtime permissions directly.
            requestPermissions()
        }
        // Wizard deferred this session ("Do it later"): wait until it runs on the next launch.
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            setFullscreen()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        AppLog.i("dispatchKeyEvent: keyCode=%d, action=%d", event.keyCode, event.action)

        // Always give the KeymapFragment (if active) a chance to see the key
        val handled = keyListener?.onKeyEvent(event) ?: false

        // If the key was handled by our listener (e.g. in KeymapFragment), stop here
        if (handled) return true

        // Otherwise continue with standard handling
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) ProjectionRaiseGate.noteGone("MainActivity")
        window.decorView.removeCallbacks(deferredServiceStart)
        runDeferredServiceStart()
        ActivityState.release(this, findViewById(R.id.auto_connect_loading_custom_image))
        if (isFinishReceiverRegistered) {
            unregisterReceiver(finishReceiver)
            isFinishReceiverRegistered = false
        }
        // Registered in stopAutoConnectVideo(), so without this it outlives the activity that owns
        // it: every destroyed instance leaves a receiver behind that answers the next recreate
        // request by calling recreate() on an activity that is already gone.
        if (isRecreateReceiverRegistered) {
            unregisterReceiver(recreateReceiver)
            isRecreateReceiverRegistered = false
        }
        if (isFinishing) {
            AppLog.i("MainActivity finishing, resetting auto-start flag.")
            HomeFragment.resetAutoStart()
            hasRequestedPermissionsThisSession = false
        }
    }

    companion object {
        private const val permissionRequestCode = 97
        @Volatile var hasRequestedPermissionsThisSession: Boolean = false
        const val EXTRA_LAUNCH_SOURCE = "launch_source"
        const val EXTRA_TURN_SCREEN_ON = "turn_screen_on"
        const val LAUNCH_SOURCE_BLUETOOTH = "Bluetooth auto-start"
        const val LAUNCH_SOURCE_USB = "USB auto-start"
        const val EXTRA_SHOW_DRIVER_SELECTOR = "show_driver_selector"

        /** Launch sources that mean the app opened itself, with nobody necessarily watching. */
        private val AUTOMATIC_LAUNCH_SOURCES = setOf(
            "Boot auto-start", LAUNCH_SOURCE_USB, "WiFi auto-start", LAUNCH_SOURCE_BLUETOOTH
        )

        private const val STAGE_TEXT_ALPHA = 0.8f
        private const val STAGE_FADE_OUT_MS = 100L
        private const val STAGE_FADE_IN_MS = 150L

        /**
         * `true` while the loading indicator should be (or is) covering the home
         * screen during an automatic connection attempt. Set by entry points
         * that initiate an auto-connect; cleared by [endAutoConnect].
         */
        @Volatile var autoConnectInProgress: Boolean = false
        @Volatile var autoConnectProtocol: AutoConnectProtocol = AutoConnectProtocol.ANDROID_AUTO

        /**
         * Visual mode for the in-progress attempt. Kept on the companion so a
         * recreated activity (e.g. after rotation) can re-apply the same UI
         * mode the original [beginAutoConnect] caller asked for.
         */
        @Volatile var autoConnectMode: ConnectionUiMode = ConnectionUiMode.OVERLAY

        /**
         * When the in-progress attempt runs out, on the clock that keeps running while the unit
         * sleeps. On the companion with the flag it bounds, so a recreated activity re-arms for
         * the time that is left instead of starting the bound again or losing it.
         */
        @Volatile var autoConnectDeadlineElapsed: Long = 0L

        /**
         * Whether the full-screen overlay is up, which is the only auto-connect UI that takes the
         * screen. The pill is not: it is up whenever the stack is armed, so treating it as busy
         * suppresses anything that waits for a free screen for as long as the app runs.
         */
        @JvmStatic
        fun overlayOwnsScreen(): Boolean =
            autoConnectInProgress && autoConnectMode == ConnectionUiMode.OVERLAY

        /**
         * Optional override for the status text (e.g. "Connecting to Pixel 8…"
         * from the Nearby selector). When `null`, the default
         * `R.string.android_auto_starting` is used. Kept on the companion so
         * the customized text isn't lost if the activity is recreated mid
         * attempt.
         */
        @Volatile var autoConnectStatusText: String? = null

        /** Whether [autoConnectStatusText] claims the phone is disconnected and being woken. */
        @Volatile var autoConnectStatusIsWakeClaim: Boolean = false

        /**
         * Tracks whether the connection attempt has reached an active state
         * (Connecting/Connected/StartingTransport). Used by the connection
         * observer to distinguish a genuine mid-attempt Disconnect (failure)
         * from the initial Disconnected state on app launch (expected). Kept
         * on the companion so a recreated activity does not lose this signal
         * and mistakenly treat a real failure as the initial state.
         */
        @Volatile var hasAdvancedToActiveState: Boolean = false

        @Volatile var isForeground: Boolean = false

        const val ACTION_RECREATE_MAIN = "com.andrerinas.openheadunit.ACTION_RECREATE_MAIN"
    }
}
