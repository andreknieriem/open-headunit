package com.andrerinas.openheadunit.aap

import android.content.BroadcastReceiver
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.protocol.messages.TouchEvent
import com.andrerinas.openheadunit.aap.protocol.messages.VideoFocusEvent
import com.andrerinas.openheadunit.device.ReverseCameraHold
import com.andrerinas.openheadunit.app.ProjectionRaiseGate
import com.andrerinas.openheadunit.app.SurfaceActivity
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.contract.KeyIntent
import com.andrerinas.openheadunit.decoder.video.WarmRelaunchKeyframePolicy
import com.andrerinas.openheadunit.input.GestureOutcomePolicy
import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy
import com.andrerinas.openheadunit.utils.SystemProperties
import com.andrerinas.openheadunit.input.ProjectionKeyPolicy
import com.andrerinas.openheadunit.input.RemoteTouchPolicy
import com.andrerinas.openheadunit.input.TouchCoordinateMapper
import com.andrerinas.openheadunit.input.InputAction
import com.andrerinas.openheadunit.input.InputActionCodec
import com.andrerinas.openheadunit.input.LocalAction
import com.andrerinas.openheadunit.input.TwoFingerGestureTracker
import com.andrerinas.openheadunit.input.KeyBindingSnapshot
import com.andrerinas.openheadunit.main.AppLauncher
import com.andrerinas.openheadunit.utils.ActivityState
import kotlinx.coroutines.launch
import com.andrerinas.openheadunit.decoder.audio.MicRecorder
import com.andrerinas.openheadunit.decoder.video.DecoderStopPolicy
import com.andrerinas.openheadunit.decoder.video.SoftwareYuvFrameSink
import com.andrerinas.openheadunit.decoder.video.VideoDecoder
import com.andrerinas.openheadunit.decoder.video.VideoDimensions
import com.andrerinas.openheadunit.decoder.video.VideoDimensionsListener
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.AppThemeManager
import com.andrerinas.openheadunit.utils.ScreenPower
import com.andrerinas.openheadunit.input.KeyLearnPolicy
import com.andrerinas.openheadunit.input.LockedInputPolicy
import com.andrerinas.openheadunit.input.LockedViewPolicy
import com.andrerinas.openheadunit.input.LockedGestureTracker
import com.andrerinas.openheadunit.input.LockedGestureFeed
import com.andrerinas.openheadunit.input.LockedTouchPolicy
import com.andrerinas.openheadunit.input.IdleRelockPolicy
import com.andrerinas.openheadunit.utils.BluetoothHelper
import com.andrerinas.openheadunit.utils.CarLauncherManager
import com.andrerinas.openheadunit.utils.DisplayTargets
import com.andrerinas.openheadunit.view.AuxDisplayPresentation
import com.andrerinas.openheadunit.secondscreen.SecondScreenOutputPolicy
import com.andrerinas.openheadunit.secondscreen.SecondScreenHub
import com.andrerinas.openheadunit.decoder.video.AuxDisplayProfilePolicy
import com.andrerinas.openheadunit.connection.carkey.fyt.FytCallScreen
import com.andrerinas.openheadunit.connection.carkey.fyt.FytCallScreenPolicy
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy
import com.andrerinas.openheadunit.connection.usb.UsbSwitchClaim
import com.andrerinas.openheadunit.connection.usb.UsbDeviceCompat
import com.andrerinas.openheadunit.connection.projection.ProjectionConnection
import com.andrerinas.openheadunit.utils.IntentFilters
import com.andrerinas.openheadunit.view.IProjectionView
import com.andrerinas.openheadunit.decoder.video.VideoSurfaceKind
import com.andrerinas.openheadunit.view.GlProjectionView
import com.andrerinas.openheadunit.view.ProjectionView
import com.andrerinas.openheadunit.view.TextureProjectionView
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.ToastUtils
import com.andrerinas.openheadunit.utils.TsMainUiAudioChannel
import com.andrerinas.openheadunit.view.OverlayTouchView
import com.andrerinas.openheadunit.view.PerformanceOverlay
import com.andrerinas.openheadunit.view.NightProjectionOverlay
import com.andrerinas.openheadunit.utils.HeadUnitScreenConfig
import com.andrerinas.openheadunit.utils.ProjectionHealthRecorder
import com.andrerinas.openheadunit.utils.ScreenOrientationPolicy
import com.andrerinas.openheadunit.utils.SystemUI
import com.andrerinas.openheadunit.aap.AapService
import android.content.IntentFilter
import com.andrerinas.openheadunit.view.DimmerLayerPolicy
import com.andrerinas.openheadunit.view.ProjectionDimmerView
import com.andrerinas.openheadunit.view.ProjectionViewScaler
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.VideoView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.andrerinas.openheadunit.main.QuickSettingsFragment
import com.andrerinas.openheadunit.main.RenameNotice
import com.andrerinas.openheadunit.main.Aa174Notice
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.andrerinas.openheadunit.main.AutoStartOfferPolicy
import com.andrerinas.openheadunit.main.ExitActionPolicy
import com.andrerinas.openheadunit.main.MainActivity
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.ExternalBtTransportPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeAaHandshakeManager
import java.io.File

class AapProjectionActivity : SurfaceActivity(), IProjectionView.Callbacks, VideoDimensionsListener {

    private enum class OverlayState { STARTING, RECONNECTING, USB_IDLE, HIDDEN }

    private lateinit var projectionView: IProjectionView
    private val videoDecoder: VideoDecoder by lazy { App.provide(this).videoDecoder }
    private val settings: Settings by lazy { Settings(this) }
    private val keyBindingSnapshot = KeyBindingSnapshot { settings.keyBindings }
    private val cachedKeyBindings: Map<Int, InputAction> get() = keyBindingSnapshot.current

    // "Show over lock screen": the open exit dialog (closed when the unit locks), the last
    // "Locked" hint, and the receiver that follows screen-off and unlock.
    private var exitDialog: androidx.appcompat.app.AlertDialog? = null
    private var lastLockedHintMs = 0L
    /** Follows the current touch on a locked unit when "Gestures while locked" is on. */
    private var lockedGesture: LockedGestureTracker? = null

    // "Lock again when idle": the countdown, and the screen-on that follows the lock. Its own
    // handler, because the wake has to outlive the pause that the dark screen brings.
    private val relockHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val relockRunnable = Runnable { lockIdleUnit() }
    private val relockWakeRunnable = Runnable { wakeAfterRelock() }
    private val relockWakeExpiryRunnable = Runnable { relockWakeOwed = false }
    private var relockWakeOwed = false
    private var lastRelockArmMs = 0L
    private var isLockStateReceiverRegistered = false
    private val lockStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    refreshLockedInput("screen off", screenOff = true)
                    onScreenOffAfterRelock()
                }
                Intent.ACTION_SCREEN_ON -> refreshLockedInput("screen on")
                Intent.ACTION_USER_PRESENT -> refreshLockedInput("unlocked")
            }
        }
    }
    private var isSurfaceSet = false
    private var ownedSurface: android.view.Surface? = null
    private var overlayState = OverlayState.STARTING
    private val watchdogHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val isProjectionPausedByDevice: Boolean
        get() = commManager.isProjectionVideoFocusSuppressed

    /** When the session dropped, and when the reconnect last showed a sign of life. Realtime, so a
     * unit that sleeps mid-reconnect does not come back with the whole wait still ahead of it. */
    private var disconnectedAtMs = 0L
    private var lastReconnectProgressAtMs = 0L
    private var reconnectIsUsb = false

    /**
     * True when the user themselves left the projection (Home, Recents), which fires
     * onUserLeaveHint just before onPause. An activity launching over us does not, and that is
     * what separates a call screen covering the projection from the user walking away from it.
     */
    private var userLeftDeliberately = false

    /** The open call-raise episode, or null when the projection is not covered by a call. */
    private var callRaiseEpisode: SelfModeCallRaisePolicy.Episode? = null

    /** What the last episode spent, so a call screen that relaunches cannot keep buying more. */
    private var lastCallRaiseAttempts = 0
    private var lastCallRaiseAtMs = 0L

    private val callRaiseTick = Runnable { tickCallRaise() }

    /**
     * Ken Burns scale animation applied to a static image loading screen.
     * Stored in a field so it can be cancelled when the loading overlay is
     * torn down or the activity is destroyed — otherwise the infinite-repeat
     * animator keeps consuming frame callbacks even when the view is gone.
     */
    private var kenBurnsAnimator: ObjectAnimator? = null

    private var twoFingerTracker: TwoFingerGestureTracker? = null
    private var twoFingerFirstId = -1
    private var lastTwoFingerEvent: MotionEvent? = null
    private var consumeGestureUntilUp = false
    private val remoteTouch = RemoteTouchPolicy()
    // Set by dispatchTouchEvent, sent by the next sendTouchEvent, which always gets a point in the overlay's frame.
    private var remoteGiveUpPending = false
    // The overlay's offset in the window, so the tracker reads the same frame as mayStartAt.
    private val overlayOrigin = IntArray(2)
    private val gestureHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val twoFingerLongPress = Runnable {
        val action = settings.gestureAction(Settings.GestureSlot.LONG_PRESS)
        if (twoFingerTracker?.still == true && action != InputAction.None) {
            lastTwoFingerEvent?.let { finishTwoFingerGesture(action, it, "LONG_PRESS") }
        }
    }
    // A pending tap whose last finger stays down past the window: the phone gets that finger.
    private val twoFingerTapExpired = Runnable {
        clearTwoFingerTracking()
        remoteGeometry()?.let { sendRemote(remoteTouch.giveUp(emptyList()), it, SystemClock.elapsedRealtime()) }
    }
    private val remoteHoldExpired = Runnable {
        remoteGeometry()?.let { sendRemote(remoteTouch.holdExpired(), it, SystemClock.elapsedRealtime()) }
    }

    // Activity-local override for fullscreen mode. If non-null, setFullscreen() will use this
    // instead of persisting to Settings. This keeps toggles local to the Activity lifecycle.
    private var activityFullscreenOverride: Settings.FullscreenMode? = null
    private var touchOverlayView: OverlayTouchView? = null
    private var nightOverlay: NightProjectionOverlay? = null
    /** True while the night overlay is up because "Night overlay while locked" put it up. */
    private var lockedUnitOwnsOverlay = false

    /** The "Night overlay while locked" setting, read when the lock state is, not on every touch event. */
    private var nightOverlayWhileLockedOn = false
    private var dimmerView: ProjectionDimmerView? = null
    private val performanceOverlay by lazy {
        PerformanceOverlay(
            settings,
            { videoDecoder.lastFrameRenderedMs },
            { commManager.inboundTotals },
            { commManager.inboundWindowEdge }
        )
    }

    private var isOrientationReceiverRegistered = false
    private var isNightModeReceiverRegistered = false
    private var isFinishReceiverRegistered = false
    private var isKeyEventReceiverRegistered = false
    private var isSettingsReceiverRegistered = false

    /**
     * Asks for video while the surface the decoder holds has never shown a picture.
     *
     * Deliberately **not** gated on the loading overlay any more. It was, and that let a cosmetic
     * decision end recovery: `onCreate` hides the overlay when the previous instance had rendered,
     * and this runnable does not re-post when it declines, so one relaunch in two lost the loop on
     * its first tick and sat black with nothing asking. See
     * [ProjectionWatchdogPolicy.shouldNudgeForFirstFrame].
     *
     * It still hides the overlay when it finds a picture, because that is a fact about the picture
     * rather than a condition on running.
     */
    private val videoWatchdogRunnable = object : Runnable {
        override fun run() {
            val rendered = videoDecoder.lastFrameRenderedMs > 0
            if (rendered) {
                val loadingOverlay = findViewById<View>(R.id.loading_overlay)
                if (loadingOverlay?.visibility == View.VISIBLE) {
                    AppLog.i("Watchdog: Decoder is already rendering frames. Hiding overlay.")
                    hideLoadingOverlay(loadingOverlay)
                }
            }
            if (isProjectionPausedByDevice) {
                watchdogHandler.postDelayed(this, 1500)
                return
            }
            if (!ProjectionWatchdogPolicy.shouldNudgeForFirstFrame(
                    sessionLive = ProjectionWatchdogPolicy.isSessionLive(commManager.connectionState.value),
                    surfaceSet = isSurfaceSet,
                    crediblePictureOnSurface = videoDecoder.hasCrediblePicture,
                    warmRelaunchCycleSpent = relaunchRecovery.cycleSpent,
                )
            ) return

            AppLog.w("Watchdog: No video received yet. Requesting Keyframe (Unsolicited Focus)...")
            // Shares one throttle clock with the reconnecting watchdog's mid-session
            // re-request, so the two never double-fire across the overlay transition.
            lastVideoFocusRequestMs = SystemClock.elapsedRealtime()
            sendProjectionVideoFocus(gain = true, unsolicited = true)
            watchdogHandler.postDelayed(this, 1500)
        }
    }
    private val reconnectingWatchdog = object : Runnable {
        override fun run() {
            // Bail without re-posting only when the session is genuinely over; onResume re-arms
            // on the next entry. The steady state during projection is TransportStarted, and
            // checking only HandshakeComplete here killed this watchdog on its first tick of
            // every session - which is why a video stream that died mid-session stayed black
            // with nothing ever asking for it back.
            if (!ProjectionWatchdogPolicy.isSessionLive(commManager.connectionState.value)) {
                return
            }
            if (isProjectionPausedByDevice) {
                watchdogHandler.postDelayed(this, ProjectionWatchdogPolicy.WATCHDOG_TICK_MS)
                return
            }
            // Every tick, not only before the first frame: a codec rebuilt with cached parameter
            // sets renders gray P-frame output, so lastFrameRenderedMs is set while there is still
            // no picture, and gating this on it left the 850 ms check as the only attempt.
            maybeRecoverWarmRelaunch()
            val lastFrame = videoDecoder.lastFrameRenderedMs
            if (lastFrame == 0L) {
                // First frame hasn't arrived yet — handled by the starting overlay.
                watchdogHandler.postDelayed(this, ProjectionWatchdogPolicy.WATCHDOG_TICK_MS)
                return
            }
            val gap = SystemClock.elapsedRealtime() - lastFrame
            val linkQuiet = linkQuietMs()
            val pictureStopped = gap > ProjectionWatchdogPolicy.FRAME_GAP_MS
            val quiet = ProjectionWatchdogPolicy.shouldShowReconnecting(gap, linkQuiet)
            val usb = commManager.isUsbSession
            val watchingIdle = overlayState == OverlayState.HIDDEN || overlayState == OverlayState.USB_IDLE
            val showLost = watchingIdle && quiet && (!usb || commManager.usbIdleProbeTimedOut())
            if (overlayState == OverlayState.HIDDEN && showLost) {
                AppLog.w(
                    "AapProjectionActivity: picture idle for ${gap}ms and the link has been silent " +
                        "for ${describeQuiet(linkQuiet)} - treating this as a lost connection"
                )
                showReconnectingOverlay(if (usb) OverlayState.USB_IDLE else OverlayState.RECONNECTING)
            } else if (overlayState == OverlayState.USB_IDLE && !showLost) {
                hideReconnectingOverlay("USB idle check cleared")
            } else if (overlayState == OverlayState.RECONNECTING && gap < 2000) {
                hideReconnectingOverlay("frames resumed")
            } else {
                if (!pictureStopped) {
                    lastIdleReportMs = 0L
                } else if (overlayState == OverlayState.HIDDEN && !quiet) {
                    reportIdlePicture(gap, linkQuiet)
                }
                // Decoder producing but display possibly frozen (issue #650).
                maybeRecoverFromDisplayStall()
            }
            maybeRequestVideoFocus(pictureStopped)
            watchdogHandler.postDelayed(this, ProjectionWatchdogPolicy.WATCHDOG_TICK_MS)
        }
    }

    private var lastVideoFocusRequestMs = 0L

    // Throttle for the idle-picture line. Cleared the moment frames resume, so each idle stretch
    // reports immediately instead of inheriting the previous one's window.
    private var lastIdleReportMs = 0L
    private val idleReportCooldownMs = 10000L

    // Age and escalation state of the surface the decoder currently renders to. Reset together in
    // onSurfaceChanged, so each relaunch gets exactly one focus cycle.
    /** When a touch of ours last completed, for [VideoFocusReleasePolicy.coverFollowsTouch]. */
    private var lastProjectionTouchMs = 0L

    private var lastSurfaceSetMs = 0L
    private val relaunchRecovery = com.andrerinas.openheadunit.decoder.video.SurfaceRecoveryState()

    /** The dialog Stop: ends the service when Exit stops everything is on, else the session. */
    private fun requestProjectionStop() {
        val action = if (ExitActionPolicy.dialogStop(settings.exitStopsEverything) == ExitActionPolicy.Action.STOP_SERVICE)
            AapService.ACTION_STOP_SERVICE else AapService.ACTION_DISCONNECT
        ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).apply { this.action = action })
    }

    /** The service revokes the retained WPP lease before publishing Disconnected. */
    private fun requestProjectionExit() {
        ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).apply {
            action = AapService.ACTION_DISCONNECT
        })
    }

    /**
     * A relaunch handed the decoder a fresh surface and no picture has followed it.
     *
     * The phone is the bottleneck here, not the rebuild: measured across ten TextureView/GLES
     * returns, the relaunch took 384-507 ms and codec creation 49-308 ms, while waiting for a
     * decodable picture afterwards took 6.3-115.9 s - 97-99% of the whole return. On the SurfaceView
     * backend, whose teardown releases video focus and so makes the phone re-run sink setup, the
     * same wait was 42-96 ms.
     *
     * Repeating the unsolicited gain does not close that gap; dozens go out per slow return and none
     * is ever followed by a picture. [WarmRelaunchKeyframePolicy] decides when to escalate to the
     * release/regain cycle instead, and why each gate is there.
     */
    private fun maybeRecoverWarmRelaunch() {
        if (isProjectionPausedByDevice) return
        if (lastSurfaceSetMs == 0L) return
        val now = SystemClock.elapsedRealtime()
        if (!relaunchRecovery.loggedKeyframelessPicture &&
            videoDecoder.lastFrameRenderedMs != 0L && !videoDecoder.hasCrediblePicture
        ) {
            relaunchRecovery.loggedKeyframelessPicture = true
            AppLog.w(
                "AapProjectionActivity: frames are rendering but no keyframe has decoded since the " +
                    "codec started - counting this surface as having no picture"
            )
        }
        val action = WarmRelaunchKeyframePolicy.decide(
            sessionHasRendered = videoDecoder.hasRenderedThisSession,
            crediblePictureOnSurface = videoDecoder.hasCrediblePicture,
            transportStarted = commManager.connectionState.value is CommManager.ConnectionState.TransportStarted,
            msSinceSurfaceSet = now - lastSurfaceSetMs,
            // The link, not the video channel. An idle Android Auto screen sends no video for
            // minutes at a time and still answers on the link, and reading video bytes here shut
            // this escalation for the whole of exactly the case it is needed in.
            msSinceLinkActivity = linkQuietMs(),
            linkQuietThresholdMs = ProjectionWatchdogPolicy.LINK_QUIET_MS,
            cycleAlreadySpent = relaunchRecovery.cycleSpent,
            msSinceLastRequest = now - lastVideoFocusRequestMs
        )
        when (action) {
            WarmRelaunchKeyframePolicy.Action.NONE -> return
            WarmRelaunchKeyframePolicy.Action.NUDGE -> {
                lastVideoFocusRequestMs = now
                AppLog.w("AapProjectionActivity: relaunched surface still has no picture - requesting video focus (unsolicited)")
                sendProjectionVideoFocus(gain = true, unsolicited = true)
            }
            WarmRelaunchKeyframePolicy.Action.CYCLE_FOCUS -> {
                // The transport's own escalation spends the same lever. If it holds it, no release
                // went out for this policy to complete, so nothing here may be marked as spent -
                // and the keyframe that cycle brings is the one this was asking for anyway.
                val cycle = commManager.releaseVideoFocusForKeyframe()
                if (cycle == null) {
                    AppLog.w("AapProjectionActivity: relaunched surface has no picture, but a focus cycle is already in flight - waiting for it")
                    return
                }
                relaunchRecovery.cycleSpent = true
                lastVideoFocusRequestMs = now
                AppLog.w("AapProjectionActivity: relaunched surface has no picture after ${now - lastSurfaceSetMs}ms - cycling video focus")
                focusCycle = cycle
                focusCycleGainPending = true
                watchdogHandler.removeCallbacks(focusCycleGainRunnable)
                watchdogHandler.postDelayed(
                    focusCycleGainRunnable,
                    WarmRelaunchKeyframePolicy.FOCUS_CYCLE_GAP_MS
                )
            }
        }
    }

    /**
     * Runs the escalation check one window after a surface is claimed, instead of waiting for the
     * reconnecting watchdog to reach it.
     *
     * That watchdog is the backstop, not the trigger: it first ticks 5 s after onResume and every
     * 2 s after that, so leaving the escalation to it would put a floor under the recovery well
     * above the window the policy actually specifies. Driving it from the surface keeps the cost at
     * the window itself.
     */
    private val warmRelaunchCheckRunnable = Runnable { maybeRecoverWarmRelaunch() }

    /** The window shape the session was last redrawn for while this stayed in front, or null. */
    private var shapeRedrawnFor: ScreenOrientationPolicy.Normalisation? = null
    private val shapeCheckRunnable = Runnable { redrawIfTurned() }

    /** Starts the no-picture window afresh, for a new surface or a return to a kept one. */
    private fun armWarmRelaunch() {
        lastSurfaceSetMs = SystemClock.elapsedRealtime()
        watchdogHandler.removeCallbacks(warmRelaunchCheckRunnable)
        watchdogHandler.postDelayed(
            warmRelaunchCheckRunnable,
            WarmRelaunchKeyframePolicy.ESCALATE_AFTER_SURFACE_MS
        )
    }

    private var resumedAtMs = 0L
    private var reclaimAtMs = 0L
    private val appIdReadbackRunnable = object : Runnable {
        override fun run() {
            val left = MediaKeyReclaimPolicy.remainingMs(reclaimAtMs, SystemClock.elapsedRealtime(),
                MediaKeyReclaimPolicy.APP_ID_READBACK_MS)
            if (left > 0) { watchdogHandler.postDelayed(this, left); return }
            AppLog.i("AapProjectionActivity: media key reclaim sys.app_id after=" +
                MediaKeyReclaimPolicy.appIdLabel(SystemProperties.get("sys.app_id")))
        }
    }
    // One request per return, after the front has settled; the mixers do the work on their threads.
    private val mediaKeyReclaimRunnable = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val left = MediaKeyReclaimPolicy.remainingMs(resumedAtMs, now, MediaKeyReclaimPolicy.FRONT_SETTLE_MS)
            if (left > 0) { watchdogHandler.postDelayed(this, left); return }
            if (!isForeground) return
            val before = MediaKeyReclaimPolicy.appIdLabel(SystemProperties.get("sys.app_id"))
            val outputs = commManager.requestMediaKeyReclaim()
            if (outputs <= 0) return
            AppLog.i("AapProjectionActivity: media key reclaim outputs=$outputs sys.app_id=$before")
            reclaimAtMs = now
            watchdogHandler.removeCallbacks(appIdReadbackRunnable)
            watchdogHandler.postDelayed(appIdReadbackRunnable, MediaKeyReclaimPolicy.APP_ID_READBACK_MS)
        }
    }
    // The unit forgets the ask at every call end, so it repeats while the projection is in front.
    private val fytCallScreenRunnable = object : Runnable {
        override fun run() {
            if (!FytCallScreen.suppress(this@AapProjectionActivity, settings.raiseProjectionDuringCall, isForeground)) return
            watchdogHandler.postDelayed(this, FytCallScreenPolicy.REPEAT_MS)
        }
    }

    private val returnRearmRunnable = Runnable {
        // A kept TextureView can return without a surface callback. Consume the same stop
        // generation here so a later callback cannot grant another recovery cycle.
        val stopped = isSurfaceSet && lastSurfaceSetMs < resumedAtMs &&
            relaunchRecovery.onSurfaceChanged(false, videoDecoder.surfaceStopGeneration)
        if (ReturnRearmPolicy.shouldRearm(stopped, isSurfaceSet, lastSurfaceSetMs, resumedAtMs)) {
            AppLog.i("AapProjectionActivity: returned to a kept surface with a stopped decoder; re-arming keyframe recovery")
            armWarmRelaunch()
            if (commManager.connectionState.value is CommManager.ConnectionState.TransportStarted) {
                sendProjectionVideoFocus(gain = true, unsolicited = true)
            }
        }
    }

    private var focusCycleGainPending = false
    private var focusCycle: CommManager.VideoFocusCycle? = null

    /**
     * Second half of the focus cycle - see [WarmRelaunchKeyframePolicy.FOCUS_CYCLE_GAP_MS] for why
     * it is not sent with the release.
     */
    private val focusCycleGainRunnable = Runnable {
        focusCycleGainPending = false
        val cycle = focusCycle ?: return@Runnable
        focusCycle = null
        if (commManager.retakeVideoFocusForKeyframe(cycle)) {
            AppLog.w("AapProjectionActivity: retaking video focus to complete the keyframe cycle")
        }
    }

    /**
     * Completes a focus cycle early rather than dropping it.
     *
     * The release and the gain are one operation split across a delay, so anything that cancels the
     * pending half has to send it instead of forgetting it. Left released, the phone stops the video
     * sink and nothing ever asks for it back - a permanent black screen with audio still playing,
     * which is a worse outcome than the slow return the cycle exists to fix.
     */
    private fun settleFocusCycle() {
        if (!focusCycleGainPending) return
        watchdogHandler.removeCallbacks(focusCycleGainRunnable)
        focusCycleGainRunnable.run()
    }

    /**
     * How long ago the phone last sent anything at all, on any AAP channel.
     *
     * [Long.MAX_VALUE] when it has not sent anything yet this session. That case has to be spelled
     * out rather than left to arithmetic: `lastAapMessageMs` is 0 until the first message arrives,
     * and `now - 0` is a very large number that reads as a *silent* link - so the obvious
     * subtraction would report a session that has merely not started as one that has died.
     */
    private fun linkQuietMs(): Long {
        val last = commManager.lastAapMessageMs
        if (last == 0L) return Long.MAX_VALUE
        return SystemClock.elapsedRealtime() - last
    }

    /** Renders [linkQuietMs] for a log line, so "not yet" never prints as 9223372036854775807ms. */
    private fun describeQuiet(quietMs: Long): String =
        if (quietMs == Long.MAX_VALUE) "the whole session" else "${quietMs}ms"

    /**
     * Records that the picture stopped without the link doing so - the case that used to be shown
     * to the user as a lost connection.
     *
     * Android Auto sends no video at all while nothing on screen animates, so this is the normal
     * state of a paused full-screen music player, and the overlay it produced was the whole of
     * issue #852. The line stays because [ProjectionWatchdogPolicy.LINK_QUIET_MS] is a judgement
     * and not yet a measurement: every one of these carries the phone's real idle cadence, so two
     * reporter logs are enough to replace the guess with a number.
     *
     * Rate-limited to one per idle stretch rather than one per 2s tick.
     */
    private fun reportIdlePicture(gapMs: Long, quietMs: Long) {
        val now = SystemClock.elapsedRealtime()
        if (lastIdleReportMs != 0L && now - lastIdleReportMs < idleReportCooldownMs) return
        lastIdleReportMs = now
        AppLog.w(
            "AapProjectionActivity: picture idle for ${gapMs}ms but the link spoke " +
                "${describeQuiet(quietMs)} ago - Android Auto has stopped sending, not disconnected"
        )
    }

    /**
     * Mid-session recovery: the connection is proven live (the state check above) but no frame has
     * arrived for [ProjectionWatchdogPolicy.FRAME_GAP_MS], so ask the phone for video again.
     * Without this, the one unsolicited focus gain sent when a surface appears was the only request
     * in the whole session - if the stream stopped after that, nothing ever asked for it back and
     * the screen stayed black until the app was killed.
     *
     * Gated on [pictureStopped] and deliberately **not** on the reconnecting overlay, which is what
     * it used to read. The overlay now also requires the link to have gone quiet (issue #852), and
     * an idle-looking stream is exactly the shape a genuinely stalled one has - so tying recovery
     * to the overlay would leave the stalled case with nothing asking for video back, which is the
     * failure this watchdog was revived to fix.
     */
    private fun maybeRequestVideoFocus(pictureStopped: Boolean) {
        if (isProjectionPausedByDevice) return
        val now = SystemClock.elapsedRealtime()
        if (!ProjectionWatchdogPolicy.shouldRequestVideoFocus(
                pictureStopped, now, lastVideoFocusRequestMs
            )
        ) return
        lastVideoFocusRequestMs = now
        AppLog.w("AapProjectionActivity: connected but no frames - requesting video focus (unsolicited)")
        sendProjectionVideoFocus(gain = true, unsolicited = true)
    }

    /**
     * Sends video-focus changes without allowing a gain request to reclaim the screen while
     * a device feature, such as the reverse camera, has paused projection. Loss is still allowed.
     */
    private fun sendProjectionVideoFocus(gain: Boolean, unsolicited: Boolean) {
        if (gain && isProjectionPausedByDevice) return
        commManager.send(VideoFocusEvent(gain = gain, unsolicited = unsolicited))
    }

    /** The service owns suppression; this screen cancels recovery and resumes only while visible. */
    private fun onDeviceVideoSuppressionChanged(paused: Boolean) {
        if (paused) settleFocusCycle()
        AppLog.i("AapProjectionActivity: device projection pause changed to $paused")
        if (!paused && isForeground && isSurfaceSet &&
            commManager.connectionState.value is CommManager.ConnectionState.TransportStarted
        ) {
            sendProjectionVideoFocus(gain = true, unsolicited = true)
        }
    }

    /**
     * Re-asks [ReconnectGracePolicy] rather than firing at a fixed delay, because a reconnect that
     * is visibly in flight has to outlive the base grace: the AOA switch alone is sized at 10s.
     */
    private val exitRunnable = object : Runnable {
        override fun run() {
            if (commManager.connectionState.value !is CommManager.ConnectionState.Disconnected) return
            noteReconnectProgressIfSwitching()
            val now = SystemClock.elapsedRealtime()
            val sinceProgress =
                if (lastReconnectProgressAtMs == 0L) null else now - lastReconnectProgressAtMs
            val ended = ReconnectGracePolicy.endedBecause(
                reconnectIsUsb, now - disconnectedAtMs, sinceProgress
            )
            if (ended == null) {
                watchdogHandler.postDelayed(this, ProjectionWatchdogPolicy.WATCHDOG_TICK_MS)
                return
            }
            AppLog.i(
                "AapProjectionActivity: Reconnect gave up after ${(now - disconnectedAtMs) / 1000}s " +
                    "($ended). Finishing activity."
            )
            hideReconnectingOverlay("reconnect timed out")
            finish()
        }
    }

    /**
     * Opened with no session. Without this the loading screen stayed up over black for as long as
     * the user let it (#1147), since nothing else ends a session that never started.
     */
    private fun onOpenedWithoutSession(state: CommManager.ConnectionState.Disconnected) {
        val expectsSession = intent?.getBooleanExtra(EXTRA_EXPECT_SESSION, false) == true
        when (ProjectionColdOpenPolicy.onOpenedWithoutSession(expectsSession, state.isSettingsRestart)) {
            ProjectionColdOpenPolicy.Action.WAIT -> {
                AppLog.i(
                    "AapProjectionActivity: opened before the session (expected=$expectsSession, " +
                        "settings restart=${state.isSettingsRestart}), waiting for it under the reconnect grace."
                )
                reconnectIsUsb = settings.lastConnectionType == Settings.CONNECTION_TYPE_USB
                disconnectedAtMs = SystemClock.elapsedRealtime()
                lastReconnectProgressAtMs = 0L
                watchdogHandler.removeCallbacks(exitRunnable)
                watchdogHandler.postDelayed(exitRunnable, ProjectionWatchdogPolicy.WATCHDOG_TICK_MS)
            }
            ProjectionColdOpenPolicy.Action.LEAVE -> {
                AppLog.i("AapProjectionActivity: opened with no session and none on its way, going back to the home screen.")
                startActivity(Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                })
                finish()
            }
        }
    }

    /** The AOA switch runs with the session still Disconnected, so the claim is the only sign of it. */
    private fun noteReconnectProgressIfSwitching() {
        if (reconnectIsUsb && UsbSwitchClaim.isLive()) noteReconnectProgress("a USB switch is in flight")
    }

    private fun noteReconnectProgress(what: String) {
        if (disconnectedAtMs == 0L) return
        if (lastReconnectProgressAtMs == 0L) {
            AppLog.i("AapProjectionActivity: reconnect is under way ($what), holding the overlay")
        }
        lastReconnectProgressAtMs = SystemClock.elapsedRealtime()
    }
    private val watchdogRunnable = Runnable {
        if (!isSurfaceSet) {
            AppLog.w("Watchdog: Surface not set after 2s. Checking view state...")
            checkAndForceSurface()
        }
    }
    private fun checkAndForceSurface() {
        AppLog.i("Watchdog: checkAndForceSurface executing...")
        if (projectionView is TextureView) {
            val tv = projectionView as TextureView
            if (tv.isAvailable) {
                AppLog.w("Watchdog: TextureView IS available. Forcing onSurfaceChanged.")
                onSurfaceChanged(android.view.Surface(tv.surfaceTexture), tv.width, tv.height, VideoSurfaceKind.TEXTURE_CONSUMER)
            } else {
                AppLog.e("Watchdog: TextureView NOT available. Vis=${tv.visibility}, W=${tv.width}, H=${tv.height}")
            }
        } else if (projectionView is GlProjectionView) {
             val gles = projectionView as GlProjectionView
             if (gles.isSurfaceValid()) {
                 AppLog.w("Watchdog: GlProjectionView IS valid. Forcing onSurfaceChanged.")
                 onSurfaceChanged(gles.getSurface()!!, gles.width, gles.height, gles.videoSurfaceKind)
             } else {
                 AppLog.e("Watchdog: GlProjectionView NOT valid.")
             }
        } else if (projectionView is ProjectionView) {
             val sv = projectionView as ProjectionView
             if (sv.holder.surface.isValid) {
                 AppLog.w("Watchdog: SurfaceView IS valid. Forcing onSurfaceChanged.")
                 onSurfaceChanged(sv.holder.surface, sv.reportedSurfaceWidth, sv.reportedSurfaceHeight, sv.videoSurfaceKind)
             } else {
                 AppLog.e("Watchdog: SurfaceView NOT valid.")
             }
        }
    }

    private val settingsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val needsViewRecreate = intent.getBooleanExtra(QuickSettingsFragment.EXTRA_NEEDS_VIEW_RECREATE, false)
            val needsAudioRestart = intent.getBooleanExtra(QuickSettingsFragment.EXTRA_NEEDS_AUDIO_RESTART, false)
            val sensorRefresh = intent.getBooleanExtra(QuickSettingsFragment.EXTRA_SENSOR_REFRESH, false)
            val applyFullscreen = intent.getBooleanExtra(QuickSettingsFragment.EXTRA_APPLY_FULLSCREEN, false)

            if (needsViewRecreate) {
                recreateProjectionView()
            }
            if (applyFullscreen) {
                setFullscreen()
            }
            if (sensorRefresh) {
                sendBroadcast(Intent(AapService.ACTION_REFRESH_SENSORS).apply {
                    setPackage(packageName)
                })
            }
            if (needsAudioRestart) {
                sendBroadcast(Intent(AapService.ACTION_RESTART_AUDIO).apply {
                    setPackage(packageName)
                })
            }

            updateDesaturation(com.andrerinas.openheadunit.utils.NightMode(settings, false).current)

            applyOverlaySettings()
        }
    }

    /** Applies the stored overlay lines, side and visibility; in picture-in-picture only the lines. */
    private fun applyOverlaySettings() {
        performanceOverlay.reload()
        if (App.isPiPActive) return
        if (settings.showPerformanceOverlay && !performanceOverlay.isAttached) {
            attachPerformanceOverlay()
        } else if (!settings.showPerformanceOverlay && performanceOverlay.isAttached) {
            performanceOverlay.hide()
        } else if (settings.showPerformanceOverlay && performanceOverlay.isAttached) {
            performanceOverlay.setVisible(true)
            performanceOverlay.start()
        }
    }

    private fun recreateProjectionView() {
        runOnUiThread {
            AppLog.i("Recreating projection view due to settings change...")
            val container = findViewById<FrameLayout>(R.id.container)
            if (::projectionView.isInitialized) {
                // Deregister before discarding the view: the GLES backend posts its
                // onSurfaceDestroyed to the main looper, so a still-registered callback from the
                // discarded view would land after the replacement's onSurfaceChanged and release
                // video focus for the new view's running stream.
                projectionView.removeCallback(this)
                videoDecoder.softwareYuvFrameSink = null
                ownedSurface?.let {
                    videoDecoder.detachSurfaceIfCurrent(it, DecoderStopPolicy.REASON_PROJECTION_VIEW_RECREATE)
                } ?: AppLog.i("Decoder detach (projection_view_recreate) skipped: activity has no owned surface")
                ownedSurface = null
                container.removeView(projectionView as View)
            }
            isSurfaceSet = false
            setupProjectionView()
            val mirror = if (settings.hudMirroring) -1.0f else 1.0f
            findViewById<View>(R.id.loading_overlay)?.scaleX = mirror
            performanceOverlay.setMirror(mirror)
            nightOverlay?.scaleX = mirror
        }
    }

    // Issue #650: on some head units (notably MediaTek in GLES mode) the display consumer
    // stops putting frames on screen while the phone keeps streaming video, so the picture
    // freezes (often on Android Auto's boot logo) even though audio keeps playing. The known
    // manual workaround is Home + reopen, which rebuilds the surface. This reproduces that
    // automatically, and if a device keeps stalling it escalates to SurfaceView (the most
    // direct path, which avoids the external-texture route that is the demonstrated bottleneck)
    // for the rest of the session.
    //
    // Detection is gated on the phone still sending video bytes (videoDecoder.lastInputBytesReceivedMs)
    // so it never fights a genuine phone-side pause (which stops the input too and is left to the
    // reconnecting overlay). It then looks for two failure shapes on the consumer side:
    //   - a full freeze: nothing drawn for ProjectionWatchdogPolicy.DISPLAY_FREEZE_MS, and
    //   - a throughput collapse: several abnormally long frames within a sliding window. On MediaTek
    //     the GL consumer does not fully stop but drops to 2-5fps with single frames taking ~2s, so
    //     a plain "no frame for N seconds" check misses it (issue #650).
    // "The phone is still streaming video" - for [maybeRecoverFromDisplayStall] only, where that is
    // the right question: that path is about the display consumer freezing while video flows. The
    // warm-relaunch escalation used to share it and asks about the link instead, because there a
    // stream with no video is the normal idle screen rather than evidence of anything.
    private val phoneAliveThresholdMs = 1500L
    private val displayStallRecoveryCooldownMs = 10000L
    private val displayStallRecoveryResetMs = 60000L
    private val maxDisplayStallRecoveries = 4
    private val collapseLongFrameFloor = 10L
    private var displayStallRecoveries = 0
    private var lastDisplayStallRecoveryMs = 0L
    private var firstUndrawnMs = 0L
    // Sliding window of long frames per tick, with the clock reading each slot was written at.
    // The times are what make it a window: this check returns early whenever the phone is not
    // currently sending video, so the ticks that run are not evenly spaced and counting slots alone
    // turns ten seconds into however long five surviving ticks happened to span. See
    // ProjectionWatchdogPolicy.longFramesInWindow.
    private val longFrameTickWindow = LongArray(5)
    private val longFrameTickTimes = LongArray(5)
    private var longFrameTickIndex = 0
    private var prevLongFrameCount = 0L
    private var prevLongFrameTickMs = 0L
    // Session-scoped backend override applied after repeated stalls. Never persisted, so the
    // user's chosen viewMode is restored on the next launch.
    private var forcedViewModeOverride: Settings.ViewMode? = null

    // Renderer confirmation banner (issue #767): lets the user escape a wrong/broken renderer that
    // leaves a black screen while audio keeps working. A broken SurfaceView cannot be detected
    // automatically (it reports no drawn frames), so we ask the user directly.
    private var rendererBanner: View? = null
    private var autoStartOfferBanner: View? = null
    private var autoStartOfferResolved = false
    private var autoStartOfferTimer: CountDownTimer? = null
    private var rendererConfirmResolved = false
    private val rendererBannerAutoDismissMs = 10_000L
    private val rendererBannerDismissRunnable = Runnable {
        rendererConfirmResolved = true
        dismissRendererConfirmBanner()
    }

    private fun maybeRecoverFromDisplayStall() {
        if (!::projectionView.isInitialized) return
        if (overlayState != OverlayState.HIDDEN) return
        // SurfaceView has no per-frame draw callback (-1) and is already the robust fallback path.
        val drawn = projectionView.lastFrameDrawnMs()
        if (drawn < 0L) return
        val input = videoDecoder.lastInputBytesReceivedMs
        if (input <= 0L) return
        val now = SystemClock.elapsedRealtime()
        // Only act while the phone is still streaming video.
        if (now - input > phoneAliveThresholdMs) return

        // If the view is actively drawing frames (drawn within the last 2s), DO NOT tear down the surface.
        // Recreating the view mid-stream causes black screen flashes, EGL disconnection, and touch loss.
        if (drawn > 0L && (now - drawn < 2000L)) {
            return
        }

        // Slide the long-frame window (this runs ~every 2s from the reconnecting watchdog, but only
        // on the ticks that get past the gates above, which is why each slot carries its time).
        val longFrames = projectionView.longFrameEvents()
        longFrameTickWindow[longFrameTickIndex] = ProjectionWatchdogPolicy.longFramesThisTick(
            longFrameEvents = longFrames,
            previousEvents = prevLongFrameCount,
            previousTickMs = prevLongFrameTickMs,
            nowMs = now
        )
        longFrameTickTimes[longFrameTickIndex] = now
        longFrameTickIndex = (longFrameTickIndex + 1) % longFrameTickWindow.size
        prevLongFrameCount = longFrames
        prevLongFrameTickMs = now
        val longFramesInWindow = ProjectionWatchdogPolicy.longFramesInWindow(
            longFrameTickWindow, longFrameTickTimes, now
        )

        // Baseline for the case where the consumer never drew a single frame after the overlay was
        // dismissed (drawn stays 0): time it from when that state was first seen.
        if (drawn == 0L) {
            if (firstUndrawnMs == 0L) firstUndrawnMs = now
        } else {
            firstUndrawnMs = 0L
        }
        val effectiveDrawn = if (drawn == 0L) firstUndrawnMs else drawn

        val frozen = effectiveDrawn > 0L && now - effectiveDrawn >= ProjectionWatchdogPolicy.DISPLAY_FREEZE_MS
        val collapsed = longFramesInWindow >= collapseLongFrameFloor

        if (!frozen && !collapsed) {
            // Healthy: after a sustained good period, re-arm recovery so a later stall on a long
            // drive is still handled.
            if (displayStallRecoveries > 0 && now - lastDisplayStallRecoveryMs > displayStallRecoveryResetMs) {
                displayStallRecoveries = 0
            }
            return
        }

        if (now - lastDisplayStallRecoveryMs < displayStallRecoveryCooldownMs) return
        if (displayStallRecoveries >= maxDisplayStallRecoveries) return
        displayStallRecoveries++
        lastDisplayStallRecoveryMs = now
        val reason = if (collapsed) "$longFramesInWindow slow frames in window" else "no draw for ${now - effectiveDrawn}ms"

        val effectiveMode = forcedViewModeOverride ?: settings.viewMode
        // Both MediaCodec and FFmpeg can render to a Surface after a consumer stalls.
        val shouldFallBack = ProjectionWatchdogPolicy.shouldFallBackToSurface(
            displayStallRecoveries, effectiveMode == Settings.ViewMode.SURFACE
        )
        ProjectionHealthRecorder.noteRendererRecovery(shouldFallBack)
        if (shouldFallBack) {
            AppLog.w("Display stall ($reason) again on $effectiveMode. Falling back to SurfaceView for this session. See issue #650.")
            forcedViewModeOverride = Settings.ViewMode.SURFACE
            com.andrerinas.openheadunit.utils.ToastUtils.showToast(this, R.string.renderer_fallback_surface, duration = android.widget.Toast.LENGTH_LONG, force = true)
            // SurfaceView can't be observed for stalls (issue #767); if it too shows black, offer the
            // manual escape so the user isn't stranded on the terminal fallback.
            showRendererConfirmBanner("the SurfaceView fallback is also showing black")
        } else {
            AppLog.w("Display stall ($reason). Rebuilding projection view (attempt $displayStallRecoveries). See issue #650.")
        }
        // The rebuilt view starts its counters from zero.
        firstUndrawnMs = 0L
        prevLongFrameCount = 0L
        prevLongFrameTickMs = 0L
        longFrameTickWindow.fill(0L)
        longFrameTickTimes.fill(0L)
        recreateProjectionView()
    }

    /**
     * A dismissible bottom bar: "Do you see the screen?" with Yes / Switch renderer.
     * Shown only after an explicit renderer change or fallback, and auto-dismissed after
     * [rendererBannerAutoDismissMs] so it never stays stuck on screen (#1324).
     *
     * @param reason which situation armed it, for the log.
     */
    private fun showRendererConfirmBanner(reason: String) {
        runOnUiThread {
            if (rendererBanner != null || rendererConfirmResolved) return@runOnUiThread
            val container = findViewById<FrameLayout>(R.id.container) ?: return@runOnUiThread
            // Said out loud because until now nothing was. A session sitting behind this banner
            // logs exactly like a connected one showing a static screen, and a hardware round lost
            // a whole capture to the difference - only a screenshot told the two apart.
            AppLog.w(
                "AapProjectionActivity: the renderer confirmation banner is up (%s) - projection " +
                    "is waiting on the user to answer it, and the screen will not change until " +
                    "they do.",
                reason
            )
            fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(0xE6000000.toInt())
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            val label = TextView(this).apply {
                text = getString(R.string.renderer_confirm_question)
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val yes = Button(this).apply {
                text = getString(R.string.renderer_confirm_yes)
                setOnClickListener {
                    settings.pendingRendererConfirm = false
                    rendererConfirmResolved = true
                    dismissRendererConfirmBanner()
                }
            }
            val switch = Button(this).apply {
                text = getString(R.string.renderer_confirm_switch)
                setOnClickListener { cycleRenderer() }
            }
            bar.addView(label)
            bar.addView(yes)
            bar.addView(switch)
            bar.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            container.addView(bar)
            rendererBanner = bar
            bar.bringToFront()
            nightOverlay?.takeIf { it.visibility == View.VISIBLE }?.bringToFront()
            // One-shot: offering the escape once is enough. Clearing the flag here (not only on
            // "Yes") stops the banner from re-appearing on every future session if the user drives
            // off without tapping. Auto-dismiss after 10 s so it never blocks the bottom bar (#1324).
            settings.pendingRendererConfirm = false
            bar.postDelayed(rendererBannerDismissRunnable, rendererBannerAutoDismissMs)
        }
    }

    private fun dismissRendererConfirmBanner() {
        runOnUiThread {
            rendererBanner?.let {
                it.removeCallbacks(rendererBannerDismissRunnable)
                (it.parent as? FrameLayout)?.removeView(it)
            }
            rendererBanner = null
        }
    }

    /**
     * Offers Bluetooth auto-start for the one phone that just connected, once, over the picture.
     *
     * Asked here rather than on the home screen: a phone can wake this unit by itself, so nobody is
     * on that screen for the sessions the question is about. [AutoStartOfferPolicy] holds the rules.
     */
    private fun maybeOfferAutoStart() {
        if (autoStartOfferResolved || autoStartOfferBanner != null) return
        // One bottom bar at a time - both sit at Gravity.BOTTOM and would stack on each other.
        if (rendererBanner != null) return
        if (settings.wifiConnectionMode !=
            com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode.NATIVE
        ) return
        if (ExternalBtTransportPolicy.usesExternalModule(NativeAaHandshakeManager.transportRoute(this))) return
        val adapter = BluetoothHelper.getBluetoothAdapter(this)
        if (adapter == null || !adapter.isEnabled) return

        val connectedMac = settings.lastConnectedNativeMac
        val cands = BluetoothHelper.driverCandidates(
            this, settings.nativePhonesList, settings.nativeProvenPhones
        )
        // The connected phone is pinned PROVEN here, so the offered tier really is the phones.
        val offers = AutoStartOfferPolicy.offers(
            phonesPaired = cands.offered.size,
            connectedMac = connectedMac,
            answeredMacs = settings.autoStartOfferAnsweredMacs,
            autoStartConfigured = settings.autoStartBluetoothDeviceMacs.isNotEmpty(),
        )
        if (!offers) return
        showAutoStartOfferBanner(connectedMac, cands.deviceFor(connectedMac)?.name ?: connectedMac)
    }

    /** A dismissible bottom bar: "Start automatically?" with Yes / No and a countdown to No. */
    private fun showAutoStartOfferBanner(mac: String, name: String) {
        runOnUiThread {
            if (autoStartOfferResolved || autoStartOfferBanner != null) return@runOnUiThread
            val container = findViewById<FrameLayout>(R.id.container) ?: return@runOnUiThread
            // Said out loud, both halves: a prompt that leaves no trace in a capture has cost this
            // thread three rounds, and the answer decides whether the app starts itself from now on.
            AppLog.i("AapProjectionActivity: the Bluetooth auto-start offer is up for %s (%s).", name, mac)

            fun resolve(outcome: String, turnOn: Boolean) {
                if (autoStartOfferResolved) return
                autoStartOfferResolved = true
                autoStartOfferTimer?.cancel()
                autoStartOfferTimer = null
                // Marked on every outcome, the timeout included, so the question is put once per
                // phone. An expiry is the No it counts as.
                settings.autoStartOfferAnsweredMacs = settings.autoStartOfferAnsweredMacs + mac
                if (turnOn) {
                    settings.autoStartBluetoothDeviceMacs = setOf(mac)
                    settings.autoStartBluetoothDeviceName = name
                    Settings.syncAutoStartBtMacsToDeviceStorage(this, setOf(mac))
                }
                AppLog.i("AapProjectionActivity: the Bluetooth auto-start offer was answered %s.", outcome)
                dismissAutoStartOfferBanner()
            }

            fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(0xE6000000.toInt())
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            val label = TextView(this).apply {
                text = getString(R.string.auto_start_offer_message, name)
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val countdown = TextView(this).apply {
                setTextColor(Color.LTGRAY)
                setPadding(dp(8), 0, dp(8), 0)
                text = getString(
                    R.string.auto_start_offer_countdown,
                    (AutoStartOfferPolicy.OFFER_TIMEOUT_MS / 1000L).toInt()
                )
            }
            val yes = Button(this).apply {
                text = getString(R.string.auto_start_offer_yes)
                setOnClickListener { resolve("yes", turnOn = true) }
            }
            val no = Button(this).apply {
                text = getString(R.string.auto_start_offer_no)
                setOnClickListener { resolve("no", turnOn = false) }
            }
            bar.addView(label)
            bar.addView(countdown)
            bar.addView(yes)
            bar.addView(no)
            bar.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            container.addView(bar)
            autoStartOfferBanner = bar
            bar.bringToFront()
            nightOverlay?.takeIf { it.visibility == View.VISIBLE }?.bringToFront()

            autoStartOfferTimer?.cancel()
            autoStartOfferTimer = object : CountDownTimer(AutoStartOfferPolicy.OFFER_TIMEOUT_MS, 1000L) {
                override fun onTick(millisUntilFinished: Long) {
                    countdown.text = getString(
                        R.string.auto_start_offer_countdown,
                        ((millisUntilFinished + 999) / 1000).toInt()
                    )
                }

                override fun onFinish() {
                    resolve("by running out", turnOn = false)
                }
            }
            autoStartOfferTimer?.start()
        }
    }

    private fun dismissAutoStartOfferBanner() {
        runOnUiThread {
            autoStartOfferBanner?.let { (it.parent as? FrameLayout)?.removeView(it) }
            autoStartOfferBanner = null
        }
    }

    /** Rotate the rendering backend live (TextureView -> SurfaceView -> GLES) and rebuild, so the
     * user can find one that draws. Clears any stall-recovery override so the manual choice wins. */
    private fun cycleRenderer() {
        val order = listOf(Settings.ViewMode.TEXTURE, Settings.ViewMode.SURFACE, Settings.ViewMode.GLES)
        val current = forcedViewModeOverride ?: settings.viewMode
        val next = order[(order.indexOf(current).coerceAtLeast(0) + 1) % order.size]
        forcedViewModeOverride = null
        settings.viewMode = next
        settings.commit()
        // Reset stall recovery so the #650 watchdog does not immediately re-escalate the new backend.
        displayStallRecoveries = 0
        lastDisplayStallRecoveryMs = 0L
        val label = when (next) {
            Settings.ViewMode.SURFACE -> "SurfaceView"
            Settings.ViewMode.TEXTURE -> "TextureView"
            Settings.ViewMode.GLES -> "GLES20"
        }
        ToastUtils.showToast(this, getString(R.string.renderer_switched_to, label), Toast.LENGTH_SHORT)
        // Drop the current bar and rebuild on the new backend, then re-offer so the user can keep
        // cycling if this one is also blank (the new backend may decode frames yet still show black,
        // which nothing can detect automatically).
        dismissRendererConfirmBanner()
        recreateProjectionView()
        showRendererConfirmBanner("the renderer was just switched and may still be blank")
    }

    private val nightModeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val isNight = intent.getBooleanExtra("isNight", false)
            updateDesaturation(isNight)
        }
    }

    private fun updateDesaturation(isNight: Boolean) {
        if (settings.aaMonochromeEnabled && projectionView is GlProjectionView) {
            val level = if (isNight) settings.aaDesaturationLevel / 100f else 0f
            (projectionView as GlProjectionView).setDesaturation(level)
        } else if (projectionView is GlProjectionView) {
            (projectionView as GlProjectionView).setDesaturation(0f)
        }
    }

    private val orientationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AapService.ACTION_ORIENTATION_CHANGED) {
                AppLog.i("AapProjectionActivity: Orientation change broadcast received. Updating.")
                applyOrientationSettings()
            }
        }
    }

    private val keyEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val event: KeyEvent? = IntentCompat.getParcelableExtra(intent, KeyIntent.extraEvent, KeyEvent::class.java)
            event?.let {
                onKeyEvent(it.keyCode, it.action == KeyEvent.ACTION_DOWN, intent.getStringExtra(KeyLearnPolicy.EXTRA_ROUTE))
            }
        }
    }

    private val finishReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == "com.andrerinas.openheadunit.ACTION_FINISH_ACTIVITIES") {
                AppLog.i("AapProjectionActivity: Received finish request. Closing.")
                if (ExitActionPolicy.removeFromRecents(settings.exitStopsEverything) &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    finishAndRemoveTask()
                } else {
                    finish()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        live = java.lang.ref.WeakReference(this)
        ReverseCameraHold.process.noteStart(SystemClock.elapsedRealtime())
        applyShowOverLockScreen()
        applyTurnScreenOn(intent)
        // [FIX] applyOrientationSettings() must be called AFTER super.onCreate() so that the
        // Activity window is fully initialized before we lock the orientation. Calling it before
        // super.onCreate() caused SCREEN_ORIENTATION_LOCKED to inherit the orientation context
        // from the launching task (e.g. MainActivity in portrait), resulting in the projection
        // Activity locking to portrait on a landscape head unit when started via the Self Mode
        // button in the app. With the long-press shortcut the bug was absent because the Activity
        // started without an existing task context. Moving this call after super.onCreate()
        // ensures the window manager has correctly resolved the display's physical orientation
        // before we lock it.
        applyOrientationSettings()
        logLandedDisplay()

        // In onCreate and not onStart: the whole point is to hear a call while the activity is
        // stopped behind the phone's call screen.
        registerAudioModeListener()

        setContentView(R.layout.activity_headunit)

        // This screen is not a BaseActivity, so a change of the app theme does not reach it as a
        // recreate. The own bar color of the theme is applied again right away instead.
        val appliedThemeVersion = AppThemeManager.themeVersion.value
        AppThemeManager.themeVersion.observe(this) { version ->
            if (version != appliedThemeVersion) window.decorView.post { refreshBarColors() }
        }

        if (settings.showPerformanceOverlay) {
            attachPerformanceOverlay()
        }

        videoDecoder.dimensionsListener = this
        lifecycleScope.launch {
            commManager.deviceVideoControl.suppressed.collect { paused ->
                onDeviceVideoSuppressionChanged(paused)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // While locked, Back is the way to unlock: the system shows its PIN screen.
                if (LockedInputPolicy.engaged) requestUnlock() else showExitDialog()
            }
        })

        // Observe session boundaries even while the Activity is stopped. A reconnect may
        // complete in the background without creating a new Surface.
        lifecycleScope.launch {
            commManager.connectionState.collect { state ->
                if (state is CommManager.ConnectionState.Disconnected ||
                    state is CommManager.ConnectionState.Connecting ||
                    state is CommManager.ConnectionState.HandshakeComplete) {
                    // This collector also runs while the Activity is stopped. StateFlow may skip
                    // Disconnected during a fast reconnect, so the new attempt's states retire
                    // any pending regain too. The old surface clock cannot qualify the new
                    // session for warm-relaunch recovery.
                    watchdogHandler.removeCallbacks(focusCycleGainRunnable)
                    focusCycleGainPending = false
                    focusCycle = null
                    lastSurfaceSetMs = 0L
                    relaunchRecovery.resetSession()
                }
            }
        }

        // Keys bound to a projection-screen action reach the service first; this screen runs them.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                commManager.localActions.collect { performLocalAction(it) }
            }
        }

        var isFirstEmission = true
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                commManager.connectionState.collect { state ->
                    val first = isFirstEmission
                    isFirstEmission = false

                    if (first && state is CommManager.ConnectionState.Disconnected) {
                        onOpenedWithoutSession(state)
                        return@collect
                    }

                    when (state) {
                        is CommManager.ConnectionState.Disconnected -> {
                            watchdogHandler.removeCallbacksAndMessages(null)
                            // Don't leave the renderer bar floating over the reconnecting/exit UI;
                            // if the renderer is still broken after a reconnect it re-offers itself.
                            dismissRendererConfirmBanner()
                            if (!state.isClean && !state.isUserExit && !state.isSettingsRestart) {
                                AppLog.w("AapProjectionActivity: Disconnected unexpectedly.")
                            }
                            if (state.transport == ProjectionConnection.Type.USB) {
                                watchdogHandler.postDelayed({ showDisconnectNotice(state) }, DisconnectNoticePolicy.USB_SETTLE_MS)
                            } else {
                                showDisconnectNotice(state)
                            }
                            // Only finish immediately if the user explicitly exited, it was a clean close, or killOnDisconnect is enabled.
                            if (!state.isSettingsRestart && (state.isUserExit || state.isClean || settings.killOnDisconnect)) {
                                AppLog.i("AapProjectionActivity: Finishing because state isUserExit=${state.isUserExit}, isClean=${state.isClean}, killOnDisconnect=${settings.killOnDisconnect}")
                                hideReconnectingOverlay("the session ended")
                                finish()
                            } else {
                                // Show the reconnecting overlay immediately. How long it stays is
                                // ReconnectGracePolicy's: the base below, extended while a reconnect
                                // is visibly in flight, because an AOA switch outlasts the USB base.
                                reconnectIsUsb = settings.lastConnectionType == Settings.CONNECTION_TYPE_USB
                                disconnectedAtMs = SystemClock.elapsedRealtime()
                                lastReconnectProgressAtMs = 0L
                                val baseMs = ReconnectGracePolicy.baseFor(reconnectIsUsb)
                                AppLog.i("AapProjectionActivity: Unexpected disconnect. Showing reconnecting overlay and waiting at least ${baseMs / 1000}s for recovery.")
                                showReconnectingOverlay()

                                // Re-initialize the first frame listener to hide the reconnecting overlay when video starts flowing
                                videoDecoder.onFirstFrameListener = {
                                    runOnUiThread {
                                        hideReconnectingOverlay("frames resumed")
                                    }
                                }

                                watchdogHandler.removeCallbacks(exitRunnable)
                                watchdogHandler.postDelayed(exitRunnable, ProjectionWatchdogPolicy.WATCHDOG_TICK_MS)
                            }
                        }
                        is CommManager.ConnectionState.HandshakeComplete -> {
                            watchdogHandler.removeCallbacks(exitRunnable)

                            // Restart the video watchdog so it can request keyframes for the new session
                            watchdogHandler.removeCallbacks(videoWatchdogRunnable)
                            watchdogHandler.postDelayed(videoWatchdogRunnable, 1000)

                            // Lock the resolution so that orientation changes don't cause re-negotiation
                            HeadUnitScreenConfig.lockResolution()
                            HeadUnitScreenConfig.onMarginsDiverged = ::onMarginsDiverged
                            HeadUnitScreenConfig.onFallbackAdopted = ::onFallbackAdopted
                            applyOrientationSettings()

                            // Handshake done. If the surface is already ready (e.g. reconnect
                            // while the activity is in the foreground), start reading immediately.
                            // If not, onSurfaceChanged() will call startReading() when the surface
                            // becomes available.
                            if (isSurfaceSet) {
                                commManager.startReading()
                            }
                        }
                        is CommManager.ConnectionState.TransportStarted -> {
                            watchdogHandler.removeCallbacks(exitRunnable)
                        }
                        // The reconnect is answering. Each of these refreshes the grace.
                        is CommManager.ConnectionState.Connecting -> noteReconnectProgress("connecting")
                        is CommManager.ConnectionState.Connected -> noteReconnectProgress("connected")
                        is CommManager.ConnectionState.StartingTransport ->
                            noteReconnectProgress("starting the transport")
                        else -> {}
                    }
                }
            }
        }

        ContextCompat.registerReceiver(this, finishReceiver, android.content.IntentFilter("com.andrerinas.openheadunit.ACTION_FINISH_ACTIVITIES"), ContextCompat.RECEIVER_NOT_EXPORTED)
        isFinishReceiverRegistered = true

        // Registered for the activity's whole life, not onResume/onPause: screen-off pauses it,
        // and screen-off is exactly the moment the input hold has to engage.
        ContextCompat.registerReceiver(this, lockStateReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        isLockStateReceiverRegistered = true
        refreshLockedInput("create")

        AppLog.i("HeadUnit for Android Auto (tm) - Copyright 2011-2015 Michael A. Reid., since 2025 André Rinas All Rights Reserved...")

        val container = findViewById<FrameLayout>(R.id.container)
        setupProjectionView()

        val overlayView = OverlayTouchView(this)
        this.touchOverlayView = overlayView
        overlayView.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        overlayView.isFocusable = true
        overlayView.isFocusableInTouchMode = true

        overlayView.setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    overlayView.requestFocus()
                }
                if (!RemoteTouchPolicy.sentFromDispatch(Build.VERSION.SDK_INT)) sendTouchEvent(event)
                true
            }

        container.addView(overlayView)
        nightOverlay = NightProjectionOverlay(this).also { night ->
            container.addView(night, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    App.provide(this@AapProjectionActivity).nightOverlayState.content.collect(night::render)
                }
            }
            night.onHidden = { commManager.dimState.resumeAfterOverlay() }
        }
        dimmerView = ProjectionDimmerView(this).also { dimmer ->
            container.addView(dimmer, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    commManager.dimState.on.collect { on -> renderDimmer(dimmer, on) }
                }
            }
        }
        placeDimmer()
        // The overlay is built hidden, so one lost to a recreation counts as closed.
        commManager.dimState.resumeAfterOverlay()
        // A screen rebuilt on a locked unit goes back to the locked unit's view.
        syncLockedView()
        overlayView.requestFocus()
        setFullscreen() // Call setFullscreen here as well

        val loadingOverlay = findViewById<View>(R.id.loading_overlay)
        if (settings.hudMirroring) {
            loadingOverlay?.scaleX = -1.0f
        }

        // [FIX] If we are already connected and frames are flowing (e.g. activity recreation),
        // hide the overlay immediately to prevent the "Android Auto is starting" flicker.
        if (commManager.isConnected && videoDecoder.lastFrameRenderedMs > 0) {
            loadingOverlay?.visibility = View.GONE
            overlayState = OverlayState.HIDDEN
        }

        // Ensure loading overlay is on top of everything
        loadingOverlay?.bringToFront()
        performanceOverlay.bringToFront()

        // Set up custom loading screen if configured
        setupCustomLoadingScreen()

        findViewById<Button>(R.id.disconnect_button)?.setOnClickListener {
            requestProjectionExit()
            finish()
        }

        videoDecoder.onFirstFrameListener = {
            runOnUiThread {
                hideLoadingOverlay(loadingOverlay)

                // The wizard changed the renderer: the picture is up, so ask the user to confirm it
                // (issue #767). If they don't, the auto-offer above still catches a broken renderer.
                if (settings.pendingRendererConfirm && !rendererConfirmResolved) {
                    showRendererConfirmBanner("the setup wizard changed the renderer")
                }

                // Show one-time gesture hint
                if (!settings.gestureHintShown) {
                    ToastUtils.showToast(this@AapProjectionActivity, R.string.gesture_hint, Toast.LENGTH_LONG, force = true)
                    settings.gestureHintShown = true
                }

                maybeOfferAutoStart()
            }
        }

        commManager.onUpdateUiConfigReplyReceived = {
            AppLog.i("[UI_DEBUG_FIX] UpdateUiConfig reply received. AA acknowledged new margins.")
        }
    }

    override fun onPause() {
        clearTwoFingerTracking()
        isForeground = false
        stopIdleRelock()
        AppLog.i("AapProjectionActivity: onPause")
        super.onPause()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) setTurnScreenOn(false)
        RenameNotice.dismiss()
        Aa174Notice.dismiss()
        // Clear any activity-local fullscreen override when leaving the Activity so
        // the stored settings remain authoritative on next resume.
        activityFullscreenOverride = null
        // Before the handler is cleared below, and never after it.
        settleFocusCycle()
        watchdogHandler.removeCallbacks(warmRelaunchCheckRunnable)
        watchdogHandler.removeCallbacks(returnRearmRunnable)
        watchdogHandler.removeCallbacks(shapeCheckRunnable)
        watchdogHandler.removeCallbacks(watchdogRunnable)
        watchdogHandler.removeCallbacks(videoWatchdogRunnable)
        watchdogHandler.removeCallbacks(reconnectingWatchdog)
        watchdogHandler.removeCallbacks(exitRunnable)
        watchdogHandler.removeCallbacks(fytCallScreenRunnable)
        watchdogHandler.removeCallbacks(mediaKeyReclaimRunnable)
        watchdogHandler.removeCallbacks(appIdReadbackRunnable)
        FytCallScreen.restore(this)
        TsMainUiAudioChannel.cancel()
        if (isOrientationReceiverRegistered) {
            unregisterReceiver(orientationReceiver)
            isOrientationReceiverRegistered = false
        }
        if (isNightModeReceiverRegistered) {
            unregisterReceiver(nightModeReceiver)
            isNightModeReceiverRegistered = false
        }
        if (isKeyEventReceiverRegistered) {
            unregisterReceiver(keyEventReceiver)
            isKeyEventReceiverRegistered = false
        }
        if (isSettingsReceiverRegistered) {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(settingsReceiver)
            isSettingsReceiverRegistered = false
        }
        // After the removeCallbacks above, never before: the tick posts on the same handler.
        maybeOpenCallRaiseEpisode()
        ProjectionRaiseGate.onPaused(this, "AapProjectionActivity", userLeftDeliberately)
    }

    /**
     * Releases the decoder once the projection has been covered for long enough. Posted from onStop
     * and cancelled from onStart, so a camera that comes and goes leaves the decoder, and with it
     * the picture, alone.
     */
    private val releaseDecoderAfterCoverRunnable = Runnable { releaseDecoderAfterCover() }

    override fun onStart() {
        super.onStart()
        watchdogHandler.removeCallbacks(releaseDecoderAfterCoverRunnable)
    }

    override fun onStop() {
        super.onStop()
        AppLog.i("AapProjectionActivity: onStop")
        if (com.andrerinas.openheadunit.main.LauncherProjectionResumePolicy.shouldMarkCoveredOnStop(
                isFinishing = isFinishing,
                isChangingConfigurations = isChangingConfigurations,
                isPiPActive = App.isPiPActive,
                userMovedToHome = userMovedToHome,
                mainActivityForeground = MainActivity.isForeground
            )
        ) {
            coveredByOtherApp = true
        }
        if (!DecoderCoverPolicy.shouldReleaseOnCover(App.isPiPActive, isChangingConfigurations)) return
        watchdogHandler.removeCallbacks(releaseDecoderAfterCoverRunnable)
        watchdogHandler.postDelayed(releaseDecoderAfterCoverRunnable, DecoderCoverPolicy.KEEP_DECODER_MS)
    }

    private fun releaseDecoderAfterCover() {
        val surface = ownedSurface
        if (surface == null) {
            AppLog.i("Decoder stop (activity_stopped) skipped: activity has no owned surface")
        } else {
            AppLog.i("AapProjectionActivity: the projection stayed covered, releasing the decoder")
            videoDecoder.stopIfCurrentSurface(surface, DecoderStopPolicy.REASON_ACTIVITY_STOPPED)
        }
    }

    override fun onResume() {
        super.onResume()
        ProjectionRaiseGate.noteOurScreenInFront()
        isForeground = true
        userLeftDeliberately = false
        userMovedToHome = false
        coveredByOtherApp = false
        // Only an exit that already covered us ends here: a queued raise's resume must not drop a newer exit.
        if (exitActionCovered) { exitActionAtMs = 0L; exitActionCovered = false }
        // Again here: the setting may have changed in the settings screen.
        applyShowOverLockScreen()
        refreshLockedInput("resume")
        keyBindingSnapshot.reload()
        armIdleRelock()
        closeCallRaiseEpisode("the projection is back in front")
        AppLog.i("AapProjectionActivity: onResume")
        applyOverlaySettings()
        // Coming back from the stock car screen on a Tengshi unit leaves the speakers on the car.
        // Sends nothing unless the Tengshi device profile turned the handback on.
        TsMainUiAudioChannel.restore(this, "projection resumed", settings.enableAudioSink)
        showAuxDisplay()
        // Show the one-time rename notice even here, on top of an active projection.
        RenameNotice.maybeShow(this, App.provide(this).settings)
        Aa174Notice.maybeShow(this, App.provide(this).settings)
        // The whole rule, not only the session hold: an orientation changed in Settings while this
        // was paused arrived while its receiver was unregistered.
        applyOrientationSettings()
        // Back in front, a window turned while it was away (behind the keyguard, say) is a new turn.
        shapeRedrawnFor = null
        scheduleShapeCheck()
        if (!isProjectionPausedByDevice && isSurfaceSet && commManager.connectionState.value is CommManager.ConnectionState.TransportStarted) {
            commManager.retakeVideoFocusForKeyframe()
        }
        resumedAtMs = SystemClock.elapsedRealtime()
        watchdogHandler.removeCallbacks(mediaKeyReclaimRunnable)
        watchdogHandler.postDelayed(mediaKeyReclaimRunnable, MediaKeyReclaimPolicy.FRONT_SETTLE_MS)
        watchdogHandler.removeCallbacks(returnRearmRunnable)
        watchdogHandler.postDelayed(returnRearmRunnable, RETURN_REARM_DELAY_MS)
        watchdogHandler.postDelayed(watchdogRunnable, 2000)
        watchdogHandler.postDelayed(videoWatchdogRunnable, 3000)
        watchdogHandler.postDelayed(reconnectingWatchdog, 5000)
        watchdogHandler.removeCallbacks(fytCallScreenRunnable)
        watchdogHandler.post(fytCallScreenRunnable)


        if (!isKeyEventReceiverRegistered) {
            ContextCompat.registerReceiver(this, keyEventReceiver, IntentFilters.keyEvent, ContextCompat.RECEIVER_EXPORTED)
            isKeyEventReceiverRegistered = true
        }

        // Register orientation receiver
        ContextCompat.registerReceiver(this, orientationReceiver, IntentFilter(AapService.ACTION_ORIENTATION_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        isOrientationReceiverRegistered = true

        // Register night mode receiver for AA monochrome filter
        ContextCompat.registerReceiver(this, nightModeReceiver, IntentFilter(AapService.ACTION_NIGHT_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        isNightModeReceiverRegistered = true

        if (!isSettingsReceiverRegistered) {
            LocalBroadcastManager.getInstance(this).registerReceiver(settingsReceiver, IntentFilter(QuickSettingsFragment.ACTION_SETTINGS_CHANGED))
            isSettingsReceiverRegistered = true
        }

        // Request current night mode state for initial desaturation
        sendBroadcast(Intent(AapService.ACTION_REQUEST_NIGHT_MODE_UPDATE).apply {
            setPackage(packageName)
        })

        setFullscreen()
    }


    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        AppLog.i("AapProjectionActivity: onNewIntent received")
        ReverseCameraHold.process.noteStart(SystemClock.elapsedRealtime())
        applyTurnScreenOn(intent)
    }

    /** Lights the panel, and asks to lift a keyguard, for a service-raised screen-on; onPause clears it so a later resume does not. */
    private fun applyTurnScreenOn(launchIntent: Intent?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 &&
            launchIntent?.getBooleanExtra(EXTRA_TURN_SCREEN_ON, false) == true) {
            setTurnScreenOn(true)
            // Shown over the lock screen, the map needs no unlock; Back asks for it when wanted.
            if (!settings.showOverLockScreen) {
                ScreenPower.requestDismissKeyguard(this, "AapProjectionActivity")
            }
        }
    }

    /** Lets the window cover the keyguard when "Show over lock screen" is on. */
    private fun applyShowOverLockScreen() {
        val on = settings.showOverLockScreen
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(on)
        } else {
            @Suppress("DEPRECATION")
            val flag = android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            if (on) window.addFlags(flag) else window.clearFlags(flag)
        }
    }

    /** True when the unit needs its PIN, pattern or password; null when the system would not say. */
    private fun isDeviceLockedNow(): Boolean? = try {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) km.isDeviceLocked
        else km.isKeyguardLocked && km.isKeyguardSecure
    } catch (e: Exception) {
        null
    }

    /**
     * Turns the input hold on or off from the current lock state. Turning it on closes this
     * screen's dialogs and brings Android Auto's map to the front.
     */
    private fun refreshLockedInput(reason: String, screenOff: Boolean = false) {
        LockedInputPolicy.mediaKeys = settings.lockedGestures
        nightOverlayWhileLockedOn = settings.nightOverlayWhileLocked
        val enabled = settings.showOverLockScreen
        val deviceLocked = if (LockedInputPolicy.needsLockState(enabled, screenOff)) isDeviceLockedNow() else null
        val engage = LockedInputPolicy.shouldEngage(enabled, deviceLocked, screenOff)
        if (engage == LockedInputPolicy.engaged) return
        LockedInputPolicy.engaged = engage
        AppLog.i("AapProjectionActivity: locked-unit input hold ${if (engage) "on" else "off"} ($reason)")
        if (!engage) {
            syncLockedView()
            armIdleRelock()
            return
        }
        stopIdleRelock()
        exitDialog?.dismiss()
        exitDialog = null
        (supportFragmentManager.findFragmentByTag("quick_settings") as? androidx.fragment.app.DialogFragment)
            ?.dismissAllowingStateLoss()
        clearTwoFingerTracking()
        // Straight to the transport, past the keymap: this is Android Auto's own map key.
        commManager.send(LockedInputPolicy.KEYCODE_AA_NAVIGATION, true)
        commManager.send(LockedInputPolicy.KEYCODE_AA_NAVIGATION, false)
        syncLockedView()
    }

    /**
     * Puts the night overlay up or takes it away so a locked unit shows what "Night overlay while
     * locked" asks for. Safe to call at any time; it does nothing before the overlay exists.
     */
    private fun syncLockedView() {
        val overlay = nightOverlay ?: return
        val visible = overlay.visibility == View.VISIBLE
        if (!visible) lockedUnitOwnsOverlay = false
        when (LockedViewPolicy.decide(LockedInputPolicy.engaged, settings.nightOverlayWhileLocked,
            visible, lockedUnitOwnsOverlay, settings.lockedOverlayChosen)) {
            LockedViewPolicy.Step.SHOW -> {
                showNightOverlay()
                lockedUnitOwnsOverlay = true
                AppLog.i("AapProjectionActivity: locked unit shows the night overlay")
            }
            LockedViewPolicy.Step.HIDE -> {
                overlay.hide()
                lockedUnitOwnsOverlay = false
                AppLog.i("AapProjectionActivity: locked unit shows the picture again")
            }
            LockedViewPolicy.Step.KEEP -> Unit
        }
    }

    /** A swipe on the locked unit chose the night overlay or the map; the choice is kept for the next lock. */
    private fun chooseLockedView(overlay: Boolean) {
        settings.lockedOverlayChosen = overlay
        syncLockedView()
    }

    /** Restarts the countdown of "Lock again when idle", or stops it when it should not run. */
    private fun armIdleRelock() {
        relockHandler.removeCallbacks(relockRunnable)
        lastRelockArmMs = SystemClock.elapsedRealtime()
        val seconds = IdleRelockPolicy.normalize(settings.relockIdleSeconds)
        if (!IdleRelockPolicy.shouldRun(settings.showOverLockScreen, seconds, LockedInputPolicy.engaged, isForeground)) return
        relockHandler.postDelayed(relockRunnable, seconds * 1000L)
    }

    private fun stopIdleRelock() {
        relockHandler.removeCallbacks(relockRunnable)
    }

    /** A touch or key on the unlocked projection restarts the countdown, at most once a second. */
    private fun noteUseForIdleRelock() {
        if (SystemClock.elapsedRealtime() - lastRelockArmMs >= RELOCK_REARM_MIN_MS) armIdleRelock()
    }

    /**
     * The countdown ran out: lock the unit. The lock darkens the screen; [onScreenOffAfterRelock]
     * lights it again, and the map is back over the lock screen with input held.
     */
    private fun lockIdleUnit() {
        val seconds = IdleRelockPolicy.normalize(settings.relockIdleSeconds)
        if (!IdleRelockPolicy.shouldRun(settings.showOverLockScreen, seconds, LockedInputPolicy.engaged, isForeground)) return
        relockWakeOwed = true
        if (!ScreenPower.turnOff(this)) {
            relockWakeOwed = false
            AppLog.w("AapProjectionActivity: untouched for ${seconds}s but the unit cannot be locked, no device admin grant")
            return
        }
        AppLog.i("AapProjectionActivity: untouched for ${seconds}s while unlocked, locking the unit again")
        // Hold input from this moment, not from the screen-off broadcast that follows.
        refreshLockedInput("idle lock", screenOff = true)
        relockHandler.removeCallbacks(relockWakeExpiryRunnable)
        relockHandler.postDelayed(relockWakeExpiryRunnable, RELOCK_WAKE_WINDOW_MS)
    }

    /** The screen went dark. When the idle lock did that, light it again shortly after. */
    private fun onScreenOffAfterRelock() {
        if (!relockWakeOwed) return
        relockWakeOwed = false
        relockHandler.removeCallbacks(relockWakeExpiryRunnable)
        relockHandler.postDelayed(relockWakeRunnable, RELOCK_WAKE_DELAY_MS)
    }

    /** Asks the service for its screen-on, the one that also follows returning power. */
    private fun wakeAfterRelock() {
        AppLog.i("AapProjectionActivity: lighting the screen again after the idle lock")
        try {
            ContextCompat.startForegroundService(this, Intent(this, AapService::class.java).apply {
                action = AapService.ACTION_TURN_SCREEN_ON
            })
        } catch (e: Exception) {
            AppLog.w("AapProjectionActivity: screen-on request after the idle lock failed: ${e.message}")
            ScreenPower.wakeBriefly(this)
        }
    }

    /** Asks the system to lift the keyguard; a secure one shows its PIN, pattern or password screen. */
    private fun requestUnlock() {
        ScreenPower.requestDismissKeyguard(this, "AapProjectionActivity (Back on a locked unit)")
    }

    /** A short "Locked" note on a touch, at most once every few seconds (rain on the panel). */
    private fun showLockedHint() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLockedHintMs < LOCKED_HINT_INTERVAL_MS) return
        lastLockedHintMs = now
        ToastUtils.showToast(this, getString(R.string.show_over_lock_screen_locked_toast), Toast.LENGTH_SHORT)
    }

    /**
     * A touch on a locked unit. Nothing of it goes to the phone. With "Gestures while locked" on,
     * two fingers can swipe or tap for the media keys; with "Night overlay while locked" on, they
     * can swipe down or up to change the view. One finger alone gets the "Locked" note.
     */
    private fun onLockedTouch(ev: MotionEvent) {
        val overlaySwipes = nightOverlayWhileLockedOn
        if (!LockedTouchPolicy.followsGestures(LockedInputPolicy.mediaKeys, overlaySwipes)) {
            lockedGesture = null
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) showLockedHint()
            return
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                lockedGesture = LockedGestureTracker(resources.displayMetrics.density)
            MotionEvent.ACTION_UP -> {
                if (lockedGesture?.sawSecondFinger != true) showLockedHint()
                lockedGesture = null
            }
            MotionEvent.ACTION_CANCEL -> lockedGesture = null
            else -> {
                // The feed reads the fingers; this screen reads coordinates only in the overlay's frame.
                val tracker = lockedGesture ?: return
                val gesture = LockedGestureFeed.feed(tracker, ev) ?: return
                performLockedGesture(LockedTouchPolicy.outcome(gesture, LockedInputPolicy.mediaKeys, overlaySwipes))
            }
        }
    }

    /** Carries out what [LockedTouchPolicy] answered for a locked-unit gesture. */
    private fun performLockedGesture(outcome: LockedTouchPolicy.Outcome) {
        val keyCode = when (outcome) {
            LockedTouchPolicy.Outcome.None -> return
            is LockedTouchPolicy.Outcome.ShowView -> {
                chooseLockedView(overlay = outcome.overlay)
                return
            }
            is LockedTouchPolicy.Outcome.MediaKey -> outcome.keyCode
        }
        val label = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> R.string.key_media_next
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> R.string.key_media_prev
            else -> R.string.key_media_play_pause
        }
        AppLog.i("AapProjectionActivity: locked-unit gesture sends key $keyCode")
        // Straight to the transport, past the keymap: a gesture is not a learned hardware key.
        commManager.send(keyCode, true)
        commManager.send(keyCode, false)
        ToastUtils.showToast(this, label, Toast.LENGTH_SHORT)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            refreshLockedInput("focus")
            setFullscreen() // Reapply fullscreen mode if window gains focus
            touchOverlayView?.requestFocus()
        }
    }

    // One notice per lost session; a recovery loop of failed attempts must not repeat it.
    private var disconnectNoticeShown = false

    private fun showDisconnectNotice(state: CommManager.ConnectionState.Disconnected) {
        if (isFinishing || lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val notice = DisconnectNoticePolicy.notice(
            state.endedBy, state.transport, state.reachedSsl, state.wasLoopbackSession,
            disconnectNoticeShown, UsbDeviceCompat.accessoryOnBus(this),
        )
        if (notice == DisconnectNoticePolicy.Notice.NONE) return
        disconnectNoticeShown = true
        AppLog.i("AapProjectionActivity: showing the $notice notice for a session lost on ${state.transport}")
        val text = if (notice == DisconnectNoticePolicy.Notice.USB_LOST) R.string.usb_disconnect_toast
            else R.string.wifi_disconnect_toast
        ToastUtils.showToast(this, getString(text), Toast.LENGTH_LONG)
    }

    private fun showReconnectingOverlay(state: OverlayState = OverlayState.RECONNECTING) {
        AppLog.i("Showing reconnecting overlay")
        overlayState = state
        val overlay = findViewById<View>(R.id.loading_overlay) ?: return
        if (settings.hudMirroring) {
            overlay.scaleX = -1.0f
        }

        // Ensure default content is shown, custom media is hidden
        findViewById<View>(R.id.loading_default_content)?.visibility = View.VISIBLE
        findViewById<View>(R.id.loading_custom_image)?.visibility = View.GONE
        findViewById<View>(R.id.loading_custom_text_overlay)?.visibility = View.GONE
        stopCustomLoadingMedia()
        findViewById<View>(R.id.loading_custom_video)?.visibility = View.GONE
        overlay.setBackgroundColor(Color.parseColor("#CC000000"))

        val title = findViewById<TextView>(R.id.overlay_text)
        val detail = findViewById<TextView>(R.id.overlay_detail)
        val button = findViewById<Button>(R.id.disconnect_button)
        overlay.visibility = View.VISIBLE
        title?.text = getString(R.string.connection_interrupted)
        detail?.text = getString(R.string.connection_interrupted_detail)
        detail?.visibility = View.VISIBLE
        button?.visibility = View.VISIBLE
    }

    /**
     * [reason] is the caller's, not this method's. Two of the four callers are teardown paths, and
     * with the reason hard-coded both of them logged that frames had resumed on a session that was
     * ending - which is exactly the kind of line these logs get read literally for.
     */
    private fun hideReconnectingOverlay(reason: String) {
        AppLog.i("Hiding reconnecting overlay - $reason")
        if (reason == "frames resumed") disconnectNoticeShown = false
        overlayState = OverlayState.HIDDEN
        val overlay = findViewById<View>(R.id.loading_overlay) ?: return
        val detail = findViewById<TextView>(R.id.overlay_detail)
        val button = findViewById<Button>(R.id.disconnect_button)
        overlay.visibility = View.GONE
        detail?.visibility = View.GONE
        button?.visibility = View.GONE
        stopCustomLoadingMedia()
        touchOverlayView?.requestFocus()
    }

    private fun setupCustomLoadingScreen() {
        // Apply any context-specific status text handed over by MainActivity
        // (e.g. "Connecting to Pixel 8…") to BOTH the default-content text and
        // the custom-media text overlay. Done before the early-return paths so
        // the override applies whether or not custom media is configured. Read
        // once and cleared so the value can't leak into a later connection.
        val handover = pendingStatusText
        pendingStatusText = null
        if (handover != null) {
            findViewById<TextView>(R.id.overlay_text)?.text = handover
            findViewById<TextView>(R.id.loading_custom_text)?.text = handover
        }

        val overlay = findViewById<View>(R.id.loading_overlay)
        if (settings.hudMirroring) {
            overlay?.scaleX = -1.0f
        }

        val mediaPath = settings.loadingScreenMediaPath
        val mediaType = settings.loadingScreenMediaType
        if (mediaPath.isEmpty() || mediaType.isEmpty()) return

        val file = File(mediaPath)
        if (!file.exists()) {
            settings.loadingScreenMediaPath = ""
            settings.loadingScreenMediaType = ""
            return
        }

        val defaultContent = findViewById<View>(R.id.loading_default_content)
        val customTextOverlay = findViewById<View>(R.id.loading_custom_text_overlay)
        val customImage = findViewById<ImageView>(R.id.loading_custom_image)
        val customVideo = findViewById<VideoView>(R.id.loading_custom_video)

        // Always hide the default content when custom media is active
        defaultContent?.visibility = View.GONE
        overlay?.setBackgroundColor(Color.BLACK)

        // Show the dedicated custom text overlay if the user wants status text
        if (settings.loadingScreenShowText) {
            customTextOverlay?.visibility = View.VISIBLE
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
                    customImage?.visibility = View.VISIBLE
                    customImage?.let { ActivityState.glide(this).load(file).into(it) }
                    if (keepRatio) {
                        customImage?.let { imageView ->
                            kenBurnsAnimator?.cancel()
                            val scaleAnim = ObjectAnimator.ofPropertyValuesHolder(
                                imageView,
                                PropertyValuesHolder.ofFloat("scaleX", 1.0f, 1.05f),
                                PropertyValuesHolder.ofFloat("scaleY", 1.0f, 1.05f)
                            )
                            scaleAnim.duration = 8000
                            scaleAnim.repeatMode = ObjectAnimator.REVERSE
                            scaleAnim.repeatCount = ObjectAnimator.INFINITE
                            scaleAnim.start()
                            kenBurnsAnimator = scaleAnim
                        }
                    }
                }
                "gif" -> {
                    customImage?.visibility = View.VISIBLE
                    customImage?.let { ActivityState.glide(this).asGif().load(file).into(it) }
                }
                "video" -> {
                    customVideo?.visibility = View.VISIBLE
                    customVideo?.setVideoPath(file.absolutePath)
                    customVideo?.setOnPreparedListener { mp ->
                        mp.isLooping = settings.loadingScreenLoopVideo
                        mp.setVolume(0f, 0f)

                        try {
                            val vw = mp.videoWidth
                            val vh = mp.videoHeight
                            val ov = overlay
                            val cv = customVideo
                            if (ov != null && cv != null) {
                                val cw = ov.width
                                val ch = ov.height
                                if (cw > 0 && ch > 0) {
                                    val lp = cv.layoutParams as FrameLayout.LayoutParams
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
                                    cv.layoutParams = lp
                                }
                            }
                        } catch (e: Exception) {
                            AppLog.w("Could not resize video: ${e.message}")
                        }
                    }
                    customVideo?.setOnErrorListener { _, _, _ ->
                        AppLog.e("Error playing custom loading video")
                        fallbackToDefaultOverlay()
                        true
                    }
                    customVideo?.start()
                }
                else -> return
            }
        } catch (e: Exception) {
            AppLog.e("Failed to load custom loading screen: ${e.message}")
            fallbackToDefaultOverlay()
        }
    }

    override fun onRetainCustomNonConfigurationInstance(): Any? {
        return true
    }

    private var auxPresentation: AuxDisplayPresentation? = null

    /**
     * Shows the auxiliary display's window. Hosted here, not in the service, because a Presentation
     * from a service needs the overlay permission.
     */
    private fun showAuxDisplay() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) return
        if (!settings.auxDisplayEnabled) return
        if (settings.auxOutput != SecondScreenOutputPolicy.Output.ANDROID_DISPLAY) return
        if (auxPresentation?.isShowing == true) return
        val display = DisplayTargets.display(this, settings.auxDisplayId) ?: run {
            AppLog.w("AapProjectionActivity: the auxiliary display ${settings.auxDisplayId} is not attached")
            return
        }
        // Read from the panel, not the announcement: this runs before the session's service discovery.
        val panel = SecondScreenHub.androidDisplayTarget(this, settings) ?: run {
            AppLog.w("AapProjectionActivity: display ${settings.auxDisplayId} cannot carry a second screen")
            return
        }
        try {
            // The size announced for this panel says how much margin each frame carries.
            val (scaleX, scaleY) = AuxDisplayProfilePolicy.marginCropScale(
                AuxDisplayProfilePolicy.profileFor(panel.widthPx, panel.heightPx, panel.densityDpi)
            )
            val presentation = AuxDisplayPresentation(this, display, App.provide(this).requireAuxVideoDecoder(), scaleX, scaleY) {
                commManager.requestAuxKeyframe("the auxiliary surface was recreated")
            }
            presentation.show()
            auxPresentation = presentation
            AppLog.i("AapProjectionActivity: the auxiliary display is up on ${display.displayId}")
        } catch (e: Exception) {
            // Never fatal to the session: the main picture is the one the driver is using.
            AppLog.e("AapProjectionActivity: could not open the auxiliary display: ${e.message}")
            auxPresentation = null
        }
    }

    private fun dismissAuxDisplay() {
        try { auxPresentation?.dismiss() } catch (_: Exception) {}
        auxPresentation = null
    }

    /**
     * Logs where the projection came up against where it was aimed. A launch refused a display fails
     * silently, and the session then keeps a geometry measured on the wrong panel.
     */
    private fun logLandedDisplay() {
        val landedOn = DisplayTargets.displayIdOf(this)
        val asked = DisplayTargets.choose(this, settings).displayId
        if (landedOn == asked) {
            AppLog.i("AapProjectionActivity: projecting on display $landedOn")
        } else {
            AppLog.w("AapProjectionActivity: asked for display $asked but came up on $landedOn")
        }
    }

    private fun applyVirtualDisplayFix() {
        // fixes projected picture being frozen within DUDU PiP
        // does not fix the root cause, where there is a redraw (or something?) of the whole launcher
        //  right before the first frame is shown
        // there is also no public API to get the type of the display
        // if this also causes issues with other virtual displays, try to obtain #getType() via reflection
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
            return
        if (intent.getBooleanExtra("applied_vd_fix", false))
            return
        if (display?.name?.startsWith("DUDU-launcher-split") != true)
            return

        intent.putExtra("applied_vd_fix", true) // avoid infinite-loop

        AppLog.i("Detected VirtualDisplay: Recreating projection to fix stuck picture shortly")

        lifecycleScope.launch {
            kotlinx.coroutines.delay(1000)
            if (!ActivityState.isGone(this@AapProjectionActivity)) {
                recreate()
            }
        }
    }

    private fun hideLoadingOverlay(loadingOverlay: View?) {
        overlayState = OverlayState.HIDDEN
        AppLog.i("Hiding loading overlay after first video frame")

        // CRITICAL: Stop custom video FIRST — VideoView/SurfaceView has its own
        // rendering layer that ignores parent alpha animations and can stay visible
        // even when the parent is animated to alpha=0
        stopCustomLoadingMedia()
        findViewById<View>(R.id.loading_custom_video)?.visibility = View.GONE
        findViewById<View>(R.id.loading_custom_image)?.visibility = View.GONE
        findViewById<View>(R.id.loading_custom_text_overlay)?.visibility = View.GONE

        // Now hide the overlay — if no custom video, do a smooth fade
        val hasCustomVideo = settings.loadingScreenMediaType == "video"
        if (hasCustomVideo) {
            // Direct hide — animation won't work with SurfaceView
            loadingOverlay?.visibility = View.GONE
            touchOverlayView?.requestFocus()
        } else {
            // Smooth fade for images/GIFs
            loadingOverlay?.animate()
                ?.alpha(0f)
                ?.setDuration(300)
                ?.withEndAction {
                    loadingOverlay?.visibility = View.GONE
                    loadingOverlay?.alpha = 1f
                    touchOverlayView?.requestFocus()
                }?.start()
                ?: run {
                    loadingOverlay?.visibility = View.GONE
                    touchOverlayView?.requestFocus()
                }
        }

        applyVirtualDisplayFix()
        touchOverlayView?.requestFocus()
    }

    private fun fallbackToDefaultOverlay() {
        findViewById<View>(R.id.loading_custom_image)?.visibility = View.GONE
        stopCustomLoadingMedia()
        findViewById<View>(R.id.loading_custom_video)?.visibility = View.GONE
        findViewById<View>(R.id.loading_custom_text_overlay)?.visibility = View.GONE
        findViewById<View>(R.id.loading_default_content)?.visibility = View.VISIBLE
        findViewById<View>(R.id.loading_overlay)?.setBackgroundColor(Color.parseColor("#CC000000"))
    }

    private fun stopCustomLoadingMedia() {
        kenBurnsAnimator?.cancel()
        kenBurnsAnimator = null
        findViewById<VideoView>(R.id.loading_custom_video)?.let {
            try {
                if (it.isPlaying) it.stopPlayback()
                it.suspend()
            } catch (_: Exception) {}
        }
    }

    /** Paints the bars with the own color of the theme that is showing now, or takes it off. */
    private fun refreshBarColors() {
        if (ActivityState.isGone(this)) return
        val mode = activityFullscreenOverride ?: settings.fullscreenMode
        SystemUI.applyBarColors(window, settings.systemBarColorFor(SystemUI.isNightUi(this)), mode)
    }

    private fun setFullscreen() {
        val container = findViewById<View>(R.id.container)

        // Use activity-local override if present, otherwise use stored settings
        val mode = activityFullscreenOverride ?: settings.fullscreenMode

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT && mode != Settings.FullscreenMode.NONE) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }

        SystemUI.apply(window, container, mode) {
            if (::projectionView.isInitialized) {
                val dimensions = videoDecoder.videoSize
                ProjectionViewScaler.updateScale(projectionView as View, dimensions.width, dimensions.height)
            }
        }

        // Workaround for API < 19 (Jelly Bean) where Sticky Immersive Mode doesn't exist.
        // If bars appear (e.g. on touch), hide them again after a delay.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT && mode != Settings.FullscreenMode.NONE) {
            window.decorView.setOnSystemUiVisibilityChangeListener { visibility ->
                if ((visibility and View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
                    // Bars are visible. Hide them again.
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        val effectiveMode = activityFullscreenOverride ?: settings.fullscreenMode
                        SystemUI.apply(window, container, effectiveMode) {
                            if (::projectionView.isInitialized) {
                                val dimensions = videoDecoder.videoSize
                                ProjectionViewScaler.updateScale(projectionView as View, dimensions.width, dimensions.height)
                            }
                        }
                    }, 2000)
                }
            }
        }
    }

    private data class ExitOption(val titleResId: Int, val iconResId: Int, val iconColor: Int)

    private fun exitOption(option: ProjectionExitMenuPolicy.Option): ExitOption = when (option) {
        ProjectionExitMenuPolicy.Option.STOP -> ExitOption(R.string.exit_dialog_stop, R.drawable.ic_stop, Color.RED)
        ProjectionExitMenuPolicy.Option.END_STAY_ARMED ->
            ExitOption(R.string.exit_dialog_end_stay_armed, R.drawable.ic_stop, Color.LTGRAY)
        ProjectionExitMenuPolicy.Option.PIP -> ExitOption(R.string.exit_dialog_pip, R.drawable.ic_pip, Color.LTGRAY)
        ProjectionExitMenuPolicy.Option.BACKGROUND -> ExitOption(R.string.exit_dialog_background, R.drawable.ic_home, Color.LTGRAY)
        ProjectionExitMenuPolicy.Option.SETTINGS ->
            ExitOption(R.string.exit_dialog_settings, R.drawable.ic_settings_quick, Color.LTGRAY)
        ProjectionExitMenuPolicy.Option.SWITCH_PHONE -> ExitOption(R.string.switch_driver, R.drawable.ic_phone, Color.LTGRAY)
    }

    private fun showExitDialog() {
        // Its entries (stop, settings, background) are not for a locked unit.
        if (LockedInputPolicy.engaged) return
        // Copy the live configuration: a blank one resets the font scale on API 17-23.
        val exitScale = settings.uiScaleExitDialogPercent / 100f
        val dialogContext = if (exitScale != 1f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            androidx.appcompat.view.ContextThemeWrapper(this, theme).apply {
                val configuration = android.content.res.Configuration(this@AapProjectionActivity.resources.configuration)
                configuration.densityDpi = (this@AapProjectionActivity.resources.displayMetrics.densityDpi * exitScale).toInt()
                applyOverrideConfiguration(configuration)
            }
        } else {
            this
        }
        val builder = MaterialAlertDialogBuilder(dialogContext, R.style.DarkAlertDialog)
        val dialogInflater = android.view.LayoutInflater.from(builder.context)
        val options = ProjectionExitMenuPolicy.options(
            ProjectionExitMenuPolicy.Input(
                isHomeApp = CarLauncherManager.isDefaultLauncher(this),
                pipWorks = supportsPictureInPicture(),
                nativeWireless = settings.wifiConnectionMode ==
                    com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode.NATIVE,
                externalBtModule = ExternalBtTransportPolicy.usesExternalModule(NativeAaHandshakeManager.transportRoute(this)),
                // WiFi Direct only: the group is ours, created for the session. An access point is
                // usually the user's own, and UserExitHotspotPolicy already leaves it alone.
                wifiDirectGroup = settings.nativeApStrategy ==
                    com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy.WIFI_DIRECT
            )
        ).map(::exitOption)

        val adapter = object : android.widget.BaseAdapter() {
            override fun getCount(): Int = options.size
            override fun getItem(position: Int): Any = options[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val view = convertView ?: dialogInflater.inflate(R.layout.dialog_exit_item, parent, false)
                val option = options[position]
                val iconView = view.findViewById<android.widget.ImageView>(R.id.icon)
                val textView = view.findViewById<android.widget.TextView>(R.id.text)

                textView.setText(option.titleResId)
                iconView.setImageResource(option.iconResId)
                iconView.setColorFilter(option.iconColor)

                return view
            }
        }

        val dialog = builder
            .setTitle(R.string.exit_dialog_title)
            .setAdapter(adapter) { _, which ->
                val selected = options[which]
                when (selected.titleResId) {
                    R.string.exit_dialog_stop -> {
                        requestProjectionStop()
                        finish()
                    }
                    R.string.exit_dialog_end_stay_armed -> {
                        endSessionStayArmed()
                    }
                    R.string.exit_dialog_pip -> {
                        enterPiP()
                    }
                    R.string.exit_dialog_background -> {
                        moveToBackground()
                    }
                    R.string.exit_dialog_settings -> {
                        showQuickSettings()
                    }
                    R.string.switch_driver -> {
                        switchDriver()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .create()

        val mode = activityFullscreenOverride ?: settings.fullscreenMode
        val dialogWindow = dialog.window
        // Let the window inherit immersive flags before it takes focus, avoiding a flash of bars.
        dialogWindow?.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        dialogWindow?.let { SystemUI.applySystemBars(it, mode) }
        dialog.show()
        exitDialog = dialog
        dialogWindow?.let {
            SystemUI.applySystemBars(it, mode)
            it.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }

        if (settings.hudMirroring) {
            val root = dialog.window?.findViewById<View>(android.R.id.content) ?: dialog.window?.decorView
            root?.scaleX = -1.0f
        }
    }

    private fun showQuickSettings() {
        // We will implement QuickSettingsFragment as a DialogFragment for easy overlay
        val quickSettings = com.andrerinas.openheadunit.main.QuickSettingsFragment()
        quickSettings.show(supportFragmentManager, "quick_settings")
    }

    /**
     * Ends the session and leaves the network up, so the phone's saved profile still names one that
     * exists. Said out loud, because a phone that reconnects on its own reads as the stop failing.
     */
    private fun endSessionStayArmed() {
        AppLog.i("AapProjectionActivity: User ended the session and asked to stay ready")
        val intent = Intent(this, AapService::class.java).apply {
            action = AapService.ACTION_END_SESSION_STAY_ARMED
        }
        ContextCompat.startForegroundService(this, intent)
        ToastUtils.showToast(this, R.string.exit_dialog_end_stay_armed_note, Toast.LENGTH_LONG, force = true)
        finish()
    }

    private fun switchDriver() {
        AppLog.i("AapProjectionActivity: User requested switch driver")
        val intent = Intent(this, AapService::class.java).apply {
            action = AapService.ACTION_NATIVE_AA_SWITCH_DEVICE
        }
        ContextCompat.startForegroundService(this, intent)
        finish()
    }

    private fun enterPiP() {
        if (!supportsPictureInPicture()) {
            AppLog.i("PiP: this unit does not declare ${PackageManager.FEATURE_PICTURE_IN_PICTURE}")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val dimensions = videoDecoder.videoSize
                var width = dimensions.width.coerceAtLeast(1).toFloat()
                var height = dimensions.height.coerceAtLeast(1).toFloat()
                val ratio = width / height

                // Android supports PiP aspect ratios between 1/2.39 (0.418) and 2.39.
                // If we exceed this (e.g. on ultrawide headunits), PiP entry will fail.
                if (ratio > 2.39f) {
                    AppLog.i("PiP: Aspect ratio $ratio is too wide, clamping to 2.39")
                    width = height * 2.39f
                } else if (ratio < 0.418f) {
                    AppLog.i("PiP: Aspect ratio $ratio is too narrow, clamping to 0.418")
                    height = width / 0.418f
                }

                val paramsBuilder = android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(android.util.Rational(width.toInt(), height.toInt()))

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Smooth transition for Android 12+
                    paramsBuilder.setAutoEnterEnabled(true)
                    paramsBuilder.setSeamlessResizeEnabled(true)
                }

                App.isPiPActive = true
                enterPictureInPictureMode(paramsBuilder.build())
            } catch (e: Exception) {
                AppLog.e("Failed to enter PiP mode: ${e.message}")
                e.printStackTrace()
                ToastUtils.showToast(this, "PiP failed: ${e.localizedMessage}", Toast.LENGTH_SHORT, force = true)
            }
        } else {
            AppLog.w("PiP mode not supported on this Android version (SDK < 26)")
        }
    }

    /**
     * PiP needs both halves: the activity declaring it supports it, which it does in the manifest,
     * and the unit declaring the feature. A unit without the feature throws instead of entering,
     * which is what a user reported as "PiP does nothing".
     */
    // enterPiP acts from Android 8.0 only; offering it on 7.x left an option that did nothing.
    private fun supportsPictureInPicture(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun moveToBackground() {
        // Sending the home intent by itself leaves the front to whichever home app the system picks,
        // and on a unit that still has the factory launcher as its default that is not this app: the
        // user reported being dropped into the factory launcher with the session left behind. When
        // this app is the home app, it is named, so the projection goes behind our own home screen.
        val isHome = CarLauncherManager.isDefaultLauncher(this)
        userMovedToHome = true
        coveredByOtherApp = false
        val startMain = if (isHome) {
            Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_HOME)
            }
        } else {
            Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
        }
        startMain.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        AppLog.i("AapProjectionActivity: moving the projection to the background, home app is this one=$isHome")
        startActivity(startMain)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        App.isPiPActive = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            // Hide UI elements during PiP (like FPS counter, loading overlay)
            findViewById<View>(R.id.loading_overlay)?.visibility = View.GONE
            stopCustomLoadingMedia()
            performanceOverlay.setVisible(false)
        } else {
            // Restore UI if needed
            performanceOverlay.setVisible(settings.showPerformanceOverlay)
            setFullscreen()
        }
    }

    /**
     * Opens a call-raise episode when something covers the projection, in Self Mode or on any
     * connected session. The audio mode is the first observation, not a condition, because the
     * call screen covers us before the call registers.
     */
    private fun maybeOpenCallRaiseEpisode(fromModeChange: Boolean = false) {
        if (!fromModeChange) closeCallRaiseEpisode("covered again")

        val appExit = SelfModeCallRaisePolicy.exitCounts(exitActionAtMs, exitActionCovered, SystemClock.elapsedRealtime())
        if (appExit) exitActionCovered = true
        val verdict = SelfModeCallRaisePolicy.coverVerdict(
            userLeft = userLeftDeliberately,
            selfMode = isCallRaiseSelfMode(),
            sessionConnected = commManager.isConnected,
            pipActive = App.isPiPActive,
            enabled = settings.raiseProjectionDuringCall,
            episodeOpen = callRaiseEpisode != null,
            appExit = appExit,
        )
        val callControl = AapService.instance?.callControlVerdict() ?: "no service"
        if (verdict != SelfModeCallRaisePolicy.CoverVerdict.OPEN) {
            // Every cover accounts for itself, or a raise that never happens leaves nothing to read
            // in the log. A later look at the same cover has nothing new to say.
            if (!fromModeChange) {
                AppLog.i("AapProjectionActivity: leaving this cover alone - ${verdict.reason} (callControl=$callControl)")
            }
            return
        }

        val audioMode = audioModeOrNormal()
        val callActive = SelfModeCallRaisePolicy.isCallMode(
            audioMode, MicRecorder.holdsCommunicationMode, isCallRaiseSelfMode()
        )
        val nowMs = SystemClock.elapsedRealtime()
        val carried = SelfModeCallRaisePolicy.carriedAttempts(lastCallRaiseAttempts, lastCallRaiseAtMs, nowMs)
        val what = if (callActive) "covered during a call" else "covered, watching for a call"
        AppLog.i("AapProjectionActivity: $what (audioMode=$audioMode, $carried attempts already spent, callControl=$callControl)")
        callRaiseEpisode = SelfModeCallRaisePolicy.Episode(
            startedAtMs = nowMs,
            sawCallActive = callActive,
            attempts = carried,
            lastAttemptAtMs = if (carried > 0) lastCallRaiseAtMs else 0L,
        )
        watchdogHandler.postDelayed(callRaiseTick, SelfModeCallRaisePolicy.TICK_MS)
    }

    /**
     * Ends an open episode. The reason is logged only when there was one, because a successful raise
     * ends the episode from onResume before the tick that would otherwise have reported it can run.
     */
    private fun closeCallRaiseEpisode(reason: String) {
        if (callRaiseEpisode != null) {
            AppLog.i("AapProjectionActivity: call raise finished - $reason")
        }
        callRaiseEpisode = null
        watchdogHandler.removeCallbacks(callRaiseTick)
    }

    private fun tickCallRaise() {
        val episode = callRaiseEpisode ?: return
        val nowMs = SystemClock.elapsedRealtime()
        val selfMode = isCallRaiseSelfMode()
        val sessionConnected = commManager.isConnected
        val callActive = SelfModeCallRaisePolicy.isCallMode(
            audioModeOrNormal(), MicRecorder.holdsCommunicationMode, selfMode
        )
        val observed = SelfModeCallRaisePolicy.observe(episode, nowMs, callActive)
        val action = SelfModeCallRaisePolicy.decide(
            nowMs = nowMs,
            episode = observed,
            callActive = callActive,
            isForeground = isForeground,
            pipActive = App.isPiPActive,
            selfMode = selfMode,
            sessionConnected = sessionConnected,
        )
        val reason = SelfModeCallRaisePolicy.describe(
            action, observed, callActive, isForeground,
            SelfModeCallRaisePolicy.sessionEnded(selfMode, sessionConnected),
        )

        val next = when (action) {
            SelfModeCallRaisePolicy.Action.DONE -> {
                AppLog.i("AapProjectionActivity: call raise finished - $reason")
                callRaiseEpisode = null
                return
            }
            SelfModeCallRaisePolicy.Action.RAISE -> {
                AppLog.i("AapProjectionActivity: raising the projection - $reason")
                requestProjectionRaise()
                SelfModeCallRaisePolicy.onRaised(observed, nowMs, callActive).also {
                    lastCallRaiseAttempts = it.attempts
                    lastCallRaiseAtMs = nowMs
                }
            }
            SelfModeCallRaisePolicy.Action.WAIT -> observed
        }
        callRaiseEpisode = next
        watchdogHandler.postDelayed(callRaiseTick, SelfModeCallRaisePolicy.nextTickDelayMs(next))
    }

    private fun isCallRaiseSelfMode(): Boolean = AapService.instance?.isSelfModeActive() == true

    /** The service owns the overlay trampoline, and a paused activity cannot start itself. */
    private fun requestProjectionRaise() {
        sendBroadcast(Intent(AapService.ACTION_RAISE_PROJECTION).apply { setPackage(packageName) })
    }

    private fun audioModeOrNormal(): Int = try {
        (getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).mode
    } catch (e: Exception) {
        AppLog.w("AapProjectionActivity: Could not read the audio mode: ${e.message}")
        android.media.AudioManager.MODE_NORMAL
    }

    /**
     * The second way into an episode: a call that only registers after the cover.
     *
     * Exact where the confirm window is a guess, and it is what catches an outgoing call whose
     * dialling outlasts the window. API 31+; below it the window is the whole story.
     */
    // An opaque handle on purpose: the watcher names an interface that only exists from API 31, and
    // a field of that type would be resolved when this class is verified on an older unit.
    private var audioModeWatcher: Any? = null

    private fun registerAudioModeListener() {
        audioModeWatcher = AudioModeWatcher.start(this) { mode ->
            val callish = SelfModeCallRaisePolicy.isCallish(
                mode, MicRecorder.holdsCommunicationMode, isCallRaiseSelfMode()
            )
            if (!isForeground && callish) maybeOpenCallRaiseEpisode(fromModeChange = true)
        }
    }

    private fun unregisterAudioModeListener() {
        val handle = audioModeWatcher ?: return
        audioModeWatcher = null
        AudioModeWatcher.stop(handle)
    }

    override fun onUserLeaveHint() {
        // Optional: Auto-enter PiP if user presses home

        // For now, we only enter via dialog as requested.
        // Also the one signal that the next onPause is the user's own doing, so the call raise
        // below never argues with someone who chose to leave.
        userLeftDeliberately = true
        super.onUserLeaveHint()
    }

    private val commManager get() = App.provide(this).commManager

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // A locked unit passes no touch on: not to Android Auto, not to this screen's buttons or
        // its unlocked gestures. Re-read the lock state on each new touch in case a broadcast was
        // missed.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) refreshLockedInput("touch")
        if (LockedInputPolicy.engaged) {
            onLockedTouch(ev)
            return true
        }
        lockedGesture = null
        noteUseForIdleRelock()
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            consumeGestureUntilUp = false
            clearTwoFingerTracking()
        }
        if (consumeGestureUntilUp) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                consumeGestureUntilUp = false
            }
            return true
        }
        nightOverlay?.takeIf { it.visibility == View.VISIBLE }?.let {
            it.dispatchTouchEvent(ev)
            return true
        }
        touchOverlayView?.getLocationInWindow(overlayOrigin) ?: overlayOrigin.fill(0)
        when (ev.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                clearTwoFingerTracking()
                // Only a first finger the phone has not seen yet can start a gesture.
                if (ev.pointerCount == 2 && remoteTouch.mayStartGesture) {
                    val tracker = TwoFingerGestureTracker(
                        localX(ev, 0), localY(ev, 0), localX(ev, 1), localY(ev, 1),
                        gestureWidth(),
                        ViewConfiguration.get(this).scaledTouchSlop.toFloat(),
                        resources.displayMetrics.density,
                        settings.gestureEdgeZone.dp,
                        ev.eventTime
                    )
                    twoFingerTracker = tracker
                    twoFingerFirstId = ev.getPointerId(0)
                    // A touch that can never become an enabled gesture, such as a pinch on the map, stays with Android Auto.
                    if (tracker.mayBecome(enabledGestures())) {
                        lastTwoFingerEvent = MotionEvent.obtain(ev)
                        if (settings.gestureAction(Settings.GestureSlot.LONG_PRESS) != InputAction.None) {
                            gestureHandler.postDelayed(twoFingerLongPress, ViewConfiguration.getLongPressTimeout().toLong())
                        }
                    } else {
                        clearTwoFingerTracking()
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> if (ev.pointerCount == 1) {
                // One finger of a pending tap already lifted: only the tap can still fire.
                twoFingerTracker?.let { tracker ->
                    tracker.moveOne(ev.getPointerId(0) == twoFingerFirstId, localX(ev, 0), localY(ev, 0))
                    if (!tracker.mayTap(enabledGestures(), ev.eventTime)) {
                        clearTwoFingerTracking()
                        remoteGiveUpPending = true
                    }
                }
            } else if (ev.pointerCount == 2) {
                val tracker = twoFingerTracker
                val swipe = tracker?.move(localX(ev, 0), localY(ev, 0), localX(ev, 1), localY(ev, 1))
                if (tracker != null) {
                    if (!tracker.still) gestureHandler.removeCallbacks(twoFingerLongPress)
                    lastTwoFingerEvent?.recycle()
                    lastTwoFingerEvent = MotionEvent.obtain(ev)
                }
                val action = when (swipe) {
                    TwoFingerGestureTracker.Swipe.LEFT_EDGE -> settings.gestureAction(Settings.GestureSlot.LEFT)
                    TwoFingerGestureTracker.Swipe.RIGHT_EDGE -> settings.gestureAction(Settings.GestureSlot.RIGHT)
                    TwoFingerGestureTracker.Swipe.DOWN -> settings.gestureAction(Settings.GestureSlot.DOWN)
                    null -> InputAction.None
                }
                if (action != InputAction.None) {
                    finishTwoFingerGesture(action, ev, swipe?.name.orEmpty())
                    return true
                }
                if (tracker != null && !tracker.canStillFire(enabledGestures(), ev.eventTime)) {
                    // A pinch, a wrong direction or a slow tap: the withheld fingers join the phone's touch.
                    clearTwoFingerTracking()
                    remoteGiveUpPending = true
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val tracker = twoFingerTracker
                when {
                    tracker == null || ev.pointerCount != 2 -> clearTwoFingerTracking()
                    // Keep the tracker for the last finger up; the phone gets nothing meanwhile.
                    tracker.mayTap(enabledGestures(), ev.eventTime) -> {
                        gestureHandler.removeCallbacks(twoFingerLongPress)
                        gestureHandler.postDelayed(twoFingerTapExpired, tracker.tapEndsInMs(ev.eventTime) + 1)
                    }
                    // Still fingers that are not our tap: the phone gets both, where they landed.
                    tracker.still -> {
                        clearTwoFingerTracking()
                        remoteGiveUpPending = true
                    }
                    else -> clearTwoFingerTracking()
                }
            }
            MotionEvent.ACTION_UP -> {
                val tracker = twoFingerTracker
                tracker?.moveOne(ev.getPointerId(0) == twoFingerFirstId, localX(ev, 0), localY(ev, 0))
                val tap = tracker?.tap(enabledGestures(), ev.eventTime)
                if (tap != null) {
                    val action = when (tap) {
                        TwoFingerGestureTracker.Tap.LEFT_TAP -> settings.gestureAction(Settings.GestureSlot.LEFT_TAP)
                        TwoFingerGestureTracker.Tap.RIGHT_TAP -> settings.gestureAction(Settings.GestureSlot.RIGHT_TAP)
                    }
                    finishTwoFingerGesture(action, ev, tap.name)
                    return true
                }
                clearTwoFingerTracking()
            }
            MotionEvent.ACTION_CANCEL -> clearTwoFingerTracking()
        }

        // 2. Legacy Touch handling for older devices (API < 19), moved into the overlay's frame for mapRemote.
        if (RemoteTouchPolicy.sentFromDispatch(Build.VERSION.SDK_INT)) {
            val local = MotionEvent.obtain(ev)
            local.offsetLocation(-overlayOrigin[0].toFloat(), -overlayOrigin[1].toFloat())
            sendTouchEvent(local)
            local.recycle()
        }

        try {
            return super.dispatchTouchEvent(ev)
        } finally {
            remoteGiveUpPending = false
        }
    }

    private fun clearTwoFingerTracking() {
        gestureHandler.removeCallbacks(twoFingerLongPress)
        gestureHandler.removeCallbacks(twoFingerTapExpired)
        gestureHandler.removeCallbacks(remoteHoldExpired)
        twoFingerTracker = null
        twoFingerFirstId = -1
        lastTwoFingerEvent?.recycle()
        lastTwoFingerEvent = null
    }

    private fun finishTwoFingerGesture(action: InputAction, event: MotionEvent, source: String) {
        remoteTouch.recognise()
        AppLog.i("AapProjectionActivity: two-finger gesture $source -> ${InputActionCodec.encode(action)}, withheld from Android Auto")
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        consumeGestureUntilUp = true
        clearTwoFingerTracking()
        // End the stream in local views; remote forwarding deliberately does not support CANCEL.
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
        performTouchGesture(action)
    }

    private fun localX(ev: MotionEvent, i: Int) = ev.getX(i) - overlayOrigin[0]
    private fun localY(ev: MotionEvent, i: Int) = ev.getY(i) - overlayOrigin[1]

    private fun gestureWidth(): Float =
        (touchOverlayView?.width?.takeIf { it > 0 } ?: HeadUnitScreenConfig.getUsableWidth()).toFloat()

    private fun enabledGestures() = TwoFingerGestureTracker.Enabled(
        left = settings.gestureAction(Settings.GestureSlot.LEFT) != InputAction.None,
        right = settings.gestureAction(Settings.GestureSlot.RIGHT) != InputAction.None,
        longPress = settings.gestureAction(Settings.GestureSlot.LONG_PRESS) != InputAction.None,
        leftTap = settings.gestureAction(Settings.GestureSlot.LEFT_TAP) != InputAction.None,
        rightTap = settings.gestureAction(Settings.GestureSlot.RIGHT_TAP) != InputAction.None,
        down = settings.gestureAction(Settings.GestureSlot.DOWN) != InputAction.None
    )

    /** Runs on every start too, so a strength changed in settings while the dimmer is on takes effect. */
    private fun renderDimmer(dimmer: ProjectionDimmerView, on: Boolean) {
        val alpha = DimPolicy.alphaFor(settings.dimOpacityPercent)
        if (on == (dimmer.visibility == View.VISIBLE) && (!on || dimmer.shownAlpha == alpha)) return
        if (on) {
            dimmer.show(alpha)
            AppLog.i("AapProjectionActivity: dimmer on, alpha=$alpha")
        } else {
            dimmer.hide()
            AppLog.i("AapProjectionActivity: dimmer off")
        }
    }

    /** A rebuilt projection view lands at the end of the container, so the dimmer is re-seated above it. */
    private fun placeDimmer() {
        val container = findViewById<FrameLayout>(R.id.container)
        val dimmer = dimmerView ?: return
        container.removeView(dimmer)
        val kinds = List(container.childCount) {
            if (container.getChildAt(it) === projectionView) DimmerLayerPolicy.Kind.PROJECTION
            else DimmerLayerPolicy.Kind.OTHER
        }
        container.addView(dimmer, DimmerLayerPolicy.index(kinds))
    }

    /** What a gesture does: the same choices a key binding has. */
    private fun performTouchGesture(action: InputAction): Boolean = when (action) {
        InputAction.None, InputAction.Ignore -> false
        is InputAction.Local -> performLocalAction(action.kind)
        is InputAction.AaKey -> {
            commManager.sendLogicalKey(action.keyCode, true, source = "gesture")
            commManager.sendLogicalKey(action.keyCode, false, source = "gesture")
            true
        }
        is InputAction.LaunchApp -> AppLauncher.launch(this, action.target)
    }

    private fun performLocalAction(action: LocalAction): Boolean = when (GestureOutcomePolicy.decide(action)) {
        GestureOutcomePolicy.Outcome.ShowExitDialog -> {
            showExitDialog()
            true
        }
        GestureOutcomePolicy.Outcome.ToggleDimmer -> {
            commManager.dimState.toggle()
            true
        }
        GestureOutcomePolicy.Outcome.ToggleFullscreen -> {
            val currentEffective = activityFullscreenOverride ?: settings.fullscreenMode
            activityFullscreenOverride = if (currentEffective != Settings.FullscreenMode.NONE) {
                Settings.FullscreenMode.NONE
            } else {
                null
            }
            setFullscreen()
            true
        }
        GestureOutcomePolicy.Outcome.ShowOverlay -> {
            showNightOverlay()
            true
        }
    }

    /** Puts the night overlay up with the current settings; the gesture action and the locked unit share it. */
    private fun showNightOverlay() {
        commManager.dimState.suspendForOverlay()
        nightOverlay?.apply {
            applyOptions(NightOverlayOptions(
                textSize = settings.nightOverlayTextSize,
                background = settings.nightOverlayBackground,
                showClock = settings.nightOverlayShowClock,
                showNavigation = settings.nightOverlayShowNavigation,
                showTrack = settings.nightOverlayShowTrack
            ))
            render(App.provide(this@AapProjectionActivity).nightOverlayState.content.value)
            scaleX = if (settings.hudMirroring) -1f else 1f
            show()
        }
    }

    override fun onSurfaceCreated(surface: android.view.Surface) {
        AppLog.i("[UI_DEBUG] [AapProjectionActivity] onSurfaceCreated")
        // Decoder configuration is now in onSurfaceChanged
    }

    override fun onSurfaceChanged(surface: android.view.Surface, width: Int, height: Int, kind: VideoSurfaceKind) {
        AppLog.i("[UI_DEBUG] [AapProjectionActivity] onSurfaceChanged. Actual surface dimensions: width=$width, height=$height")
        val surfaceChanged = relaunchRecovery.onSurfaceChanged(
            ownedSurface !== surface || !videoDecoder.isCurrentSurface(surface),
            videoDecoder.surfaceStopGeneration,
        )
        isSurfaceSet = true

        videoDecoder.setSurface(surface, kind)
        ownedSurface = surface
        if (surfaceChanged) {
            // A replacement target must not strand a pending gain. A resize of the same
            // target must leave the deliberate release/regain gap intact.
            settleFocusCycle()
            // Size/layout callbacks for the same target must not postpone recovery or grant
            // another focus cycle after this surface has already spent its one attempt.
            armWarmRelaunch()
        }

        val measuredView = projectionView as View
        SystemUI.measureProjectionSurface(findViewById(R.id.container), measuredView) {
            val dimensionsCurrent = if (measuredView is ProjectionView) {
                val frame = measuredView.holder.surfaceFrame
                frame.width() == width && frame.height() == height
            } else {
                measuredView.width == width && measuredView.height == height
            }
            if (projectionView === measuredView && ownedSurface === surface &&
                videoDecoder.isCurrentSurface(surface) && dimensionsCurrent) {
                updateSurfaceGeometry(width, height)
            }
        }

        when (commManager.connectionState.value) {
            is CommManager.ConnectionState.Connected -> {
                // AapService should have started the handshake already, but as a fallback
                // (e.g. service restarted) kick it off here. The HandshakeComplete observer
                // will call startReading() once the handshake finishes.
                lifecycleScope.launch { commManager.startHandshake() }
            }
            is CommManager.ConnectionState.StartingTransport -> {
                // Handshake is in progress. The HandshakeComplete observer will call
                // startReading() when it finishes.
            }
            is CommManager.ConnectionState.HandshakeComplete -> {
                // Handshake already done before surface was ready — start reading now.
                lifecycleScope.launch { commManager.startReading() }
            }
            is CommManager.ConnectionState.TransportStarted -> {
                // Surface recreated while transport was already running; request a keyframe.
                if (surfaceChanged) sendProjectionVideoFocus(gain = true, unsolicited = true)
            }
            else -> {
                // Not in a state where video focus can be sent
            }
        }

        // A recreated activity can attach after dimensions are known. Reannounce through the
        // same source-owned notification path instead of posting an unfenced width/height pair.
        videoDecoder.notifyVideoDimensions()
    }

    /** Only a surface belonging to the completed root layout may change persistent geometry. */
    private fun updateSurfaceGeometry(width: Int, height: Int) {
        val prevUsableW = HeadUnitScreenConfig.getUsableWidth()
        val prevUsableH = HeadUnitScreenConfig.getUsableHeight()
        val anchorMoved = HeadUnitScreenConfig.updateSurfaceDimensions(width, height)
        // Only a projection on screen is remembered: a surface laid out behind the keyguard is the
        // keyguard's portrait, and the next session would be negotiated from it.
        val shouldCache = HeadUnitScreenConfig.readingDescribesProjection(this)

        // Cache the usable area, already normalised by the screen config, even when it matched.
        val canvasW = HeadUnitScreenConfig.getUsableWidth()
        val canvasH = HeadUnitScreenConfig.getUsableHeight()
        val canvasHash = HeadUnitScreenConfig.computeSettingsHash(settings)
        if (shouldCache && (settings.cachedSurfaceWidth != canvasW ||
                settings.cachedSurfaceHeight != canvasH ||
                settings.cachedSurfaceSettingsHash != canvasHash)
        ) {
            settings.cachedSurfaceWidth = canvasW
            settings.cachedSurfaceHeight = canvasH
            settings.cachedSurfaceSettingsHash = canvasHash
        } else if (!shouldCache) {
            AppLog.i("[UI_DEBUG_FIX] Not remembering the ${width}x${height} surface: the projection is not on screen (keyguard, dark screen or picture-in-picture)")
        }
        if (anchorMoved) {
            AppLog.i("[UI_DEBUG_FIX] Surface mismatch! Expected: ${prevUsableW}x${prevUsableH}, Actual: ${width}x${height}")
            reannounceMargins()
        }
    }

    override fun onSurfaceDestroyed(surface: android.view.Surface) {
        if (ownedSurface === surface) ownedSurface = null
        // A relaunched instance may already own the decoder: on a singleTask relaunch the old
        // instance's surface teardown is framework-ordered after its onDestroy, and for the GLES
        // backend one main-looper post later still, so it lands after the new instance's
        // setSurface. Acting on it then would release video focus for a stream the new instance
        // is rendering and stop a decoder that was just rebuilt. All surface ownership changes
        // happen on the main thread, so this read cannot race the send below.
        if (!videoDecoder.isCurrentSurface(surface)) {
            AppLog.i("SurfaceCallback: onSurfaceDestroyed for a stale surface - ignoring. Surface: $surface")
            return
        }
        AppLog.i("SurfaceCallback: onSurfaceDestroyed. Surface: $surface")
        isSurfaceSet = false
        val nowMs = SystemClock.elapsedRealtime()
        if (VideoFocusReleasePolicy.shouldReleaseOnSurfaceLost(
                coverFollowsTouch = VideoFocusReleasePolicy.coverFollowsTouch(lastProjectionTouchMs, nowMs),
                sessionConnected = commManager.isConnected,
                activityEnding = isFinishing || isChangingConfigurations,
                pipActive = App.isPiPActive,
                focusCycleInFlight = focusCycleGainPending,
                userMovedToHome = userMovedToHome,
            )
        ) {
            commManager.send(VideoFocusEvent(gain = false, unsolicited = false))
        } else {
            AppLog.i(
                "AapProjectionActivity: the surface went away ${nowMs - lastProjectionTouchMs}ms after " +
                    "a touch - holding video focus so Android Auto keeps its keyboard up"
            )
        }
        videoDecoder.detachSurfaceIfCurrent(surface, DecoderStopPolicy.REASON_SURFACE_DESTROYED)
    }


    override fun onVideoDimensionsChanged(dimensions: VideoDimensions) {
        // Registration precedes view setup in onCreate; onSurfaceChanged reannounces anything
        // received before the target exists. Capture it before logging/posting can yield.
        if (!::projectionView.isInitialized) return
        val target = projectionView
        AppLog.i("[AapProjectionActivity] Received video dimensions: ${dimensions.width}x${dimensions.height}")
        runOnUiThread {
            // Main-thread serialization covers the two mutations, not a decoder lock. Validate
            // the original notification here, never acquire replacement ownership for old work.
            if (projectionView !== target || !dimensions.isCurrent()) return@runOnUiThread
            target.setVideoSize(dimensions.width, dimensions.height)
            ProjectionViewScaler.updateScale(target as View, dimensions.width, dimensions.height)
        }
    }

    /**
     * Send the panel's per-side margins to a running session. False when there is no session to
     * tell, which leaves the announced margins standing so the next recalculate tries again.
     * A surface change reaches here twice, through recalculate and then directly; one send.
     */
    private fun reannounceMargins(): Boolean {
        if (commManager.connectionState.value !is CommManager.ConnectionState.TransportStarted) {
            return false
        }
        if (HeadUnitScreenConfig.marginsMatchAnnounced()) return true
        commManager.sendUpdateUiConfigRequest(
            HeadUnitScreenConfig.getLeftMargin(),
            HeadUnitScreenConfig.getTopMargin(),
            HeadUnitScreenConfig.getRightMargin(),
            HeadUnitScreenConfig.getBottomMargin()
        )
        HeadUnitScreenConfig.recordAnnouncedMargins(
            HeadUnitScreenConfig.getWidthMargin(), HeadUnitScreenConfig.getHeightMargin()
        )
        AppLog.i("[UI_DEBUG_FIX] AA is already running, send corrected via sendUpdateUiConfigRequest")
        return true
    }

    /**
     * The margins moved after they were announced, which on a device whose insets are still
     * settling also means the scale was computed against the old reading. Re-announce and redraw.
     */
    private fun onMarginsDiverged(): Boolean {
        val reannounced = reannounceMargins()
        runOnUiThread {
            val view = projectionView as? View ?: return@runOnUiThread
            val dimensions = videoDecoder.videoSize
            ProjectionViewScaler.updateScale(view, dimensions.width, dimensions.height)
        }
        return reannounced
    }

    /** Called from the receive thread; the layout belongs to the UI thread. */
    private fun onFallbackAdopted() {
        runOnUiThread {
            val view = projectionView as? View ?: return@runOnUiThread
            val dimensions = videoDecoder.videoSize
            ProjectionViewScaler.updateScale(view, dimensions.width, dimensions.height)
        }
    }

    private class RemoteGeometry(
        val videoW: Int, val videoH: Int, val viewW: Float, val viewH: Float,
        val marginW: Float, val marginH: Float
    )

    private fun remoteGeometry(): RemoteGeometry? {
        val videoW = HeadUnitScreenConfig.getNegotiatedWidth()
        val videoH = HeadUnitScreenConfig.getNegotiatedHeight()

        if (videoW <= 0 || videoH <= 0 || projectionView !is View) {
            AppLog.w("sendTouchEvent: Ignoring touch, screen config or view not ready.")
            return null
        }

        val view = projectionView as View
        // The coordinates come from the overlay, so only the overlay can be the denominator. The
        // screen config is the fallback for a touch that beats the first layout, and outside
        // immersive it describes the display rather than the window this event was measured in.
        val overlay = touchOverlayView
        val viewW = (overlay?.width ?: 0).takeIf { it > 0 }?.toFloat()
            ?: view.width.takeIf { it > 0 }?.toFloat()
            ?: HeadUnitScreenConfig.getUsableWidth().toFloat()
        val viewH = (overlay?.height ?: 0).takeIf { it > 0 }?.toFloat()
            ?: view.height.takeIf { it > 0 }?.toFloat()
            ?: HeadUnitScreenConfig.getUsableHeight().toFloat()

        if (viewW <= 0 || viewH <= 0) return null

        return RemoteGeometry(
            videoW, videoH, viewW, viewH,
            HeadUnitScreenConfig.getWidthMargin().toFloat(), HeadUnitScreenConfig.getHeightMargin().toFloat()
        )
    }

    private fun pointersOf(event: MotionEvent): List<RemoteTouchPolicy.Pointer> =
        List(event.pointerCount) { RemoteTouchPolicy.Pointer(event.getPointerId(it), event.getX(it), event.getY(it)) }

    private fun mapRemote(g: RemoteGeometry, x: Float, y: Float) = TouchCoordinateMapper.map(
        rawX = x,
        rawY = y,
        inputSurfaceWidth = g.viewW,
        inputSurfaceHeight = g.viewH,
        negotiatedWidth = g.videoW,
        negotiatedHeight = g.videoH,
        marginWidth = g.marginW,
        marginHeight = g.marginH,
        fitMode = settings.videoFitMode,
        hudMirroring = settings.hudMirroring
    )

    private fun sendRemote(sends: List<RemoteTouchPolicy.Send>, g: RemoteGeometry, ts: Long) {
        for (send in sends) {
            val pointerData = send.pointers.map { p ->
                val corrected = mapRemote(g, p.x, p.y)
                Triple(p.id, corrected.x, corrected.y)
            }
            if (AppLog.LOG_VERBOSE) AppLog.v("[UI_DEBUG] ${RemoteTouchPolicy.describe(send)}")
            commManager.send(TouchEvent(ts, TouchEvent.pointerAction(send.action), send.actionIndex, pointerData))
        }
    }

    private fun sendTouchEvent(event: MotionEvent) {
        val local = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> RemoteTouchPolicy.Local.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> RemoteTouchPolicy.Local.POINTER_DOWN
            MotionEvent.ACTION_MOVE -> RemoteTouchPolicy.Local.MOVE
            MotionEvent.ACTION_POINTER_UP -> RemoteTouchPolicy.Local.POINTER_UP
            MotionEvent.ACTION_UP -> RemoteTouchPolicy.Local.UP
            MotionEvent.ACTION_CANCEL -> RemoteTouchPolicy.Local.CANCEL
            else -> return
        }
        val g = remoteGeometry() ?: return
        val ts = SystemClock.elapsedRealtime()

        // The only instrument that says whether a tap reached the pixel it looked like it hit.
        // Verbose because it is one line per motion event.
        if (AppLog.LOG_VERBOSE) {
            val first = mapRemote(g, event.getX(0), event.getY(0))
            AppLog.v(
                "[UI_DEBUG] Touch map: raw=${event.getX(0).toInt()},${event.getY(0).toInt()} " +
                    "-> video=${first.x},${first.y} view=${g.viewW.toInt()}x${g.viewH.toInt()} " +
                    "video=${g.videoW}x${g.videoH} margin=${g.marginW.toInt()}x${g.marginH.toInt()} fit=${settings.videoFitMode}"
            )
        }

        val mayStart = local == RemoteTouchPolicy.Local.DOWN && TwoFingerGestureTracker.mayStartAt(
            event.getX(0), gestureWidth(), resources.displayMetrics.density, settings.gestureEdgeZone.dp, enabledGestures()
        )
        if (remoteGiveUpPending) {
            remoteGiveUpPending = false
            sendRemote(remoteTouch.giveUp(pointersOf(event)), g, ts)
        }
        val sends = remoteTouch.onEvent(
            local, event.actionIndex, pointersOf(event), mayStart, twoFingerTracker != null,
            ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        )
        sendRemote(sends, g, ts)
        if (!remoteTouch.mayStartGesture) {
            gestureHandler.removeCallbacks(remoteHoldExpired)
        } else if (local == RemoteTouchPolicy.Local.DOWN) {
            gestureHandler.removeCallbacks(remoteHoldExpired)
            gestureHandler.postDelayed(remoteHoldExpired, RemoteTouchPolicy.HOLD_MS)
        }
        // ACTION_UP only: a swipe-up-home or edge-back gesture ends in ACTION_CANCEL, and neither
        // must look like the text-field tap that opens Android Auto's phone keyboard.
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            lastProjectionTouchMs = ts
        }
    }


    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val action = event.action
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) {
            return super.dispatchKeyEvent(event)
        }

        // Locked: Back goes on to the back callback (which asks to unlock), volume stays local,
        // everything else is dropped here. The transport would drop it too.
        if (LockedInputPolicy.engaged) {
            return when (event.keyCode) {
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_VOLUME_UP,
                KeyEvent.KEYCODE_VOLUME_DOWN,
                KeyEvent.KEYCODE_VOLUME_MUTE -> super.dispatchKeyEvent(event)
                else -> true
            }
        }
        noteUseForIdleRelock()

        if (ProjectionKeyPolicy.isIgnored(cachedKeyBindings, event.keyCode, "projection")) {
            return true
        }

        // 1. Let the system handle unmapped back keys and local volume keys.
        // If Back was explicitly learned in Keymap and transport is running,
        // route it through CommManager so it can be remapped and sent to Android Auto.
        val transportStarted = commManager.connectionState.value is CommManager.ConnectionState.TransportStarted
        if (transportStarted && ProjectionKeyPolicy.shouldRouteBackKeyToProjection(cachedKeyBindings, event.keyCode)) {
            commManager.sendKey(event.keyCode, action == KeyEvent.ACTION_DOWN, event.downTime, "projection")
            return true
        }

        // 1b. Handle hardware/panel HOME key: return to App Home without dropping the connection (Option A).
        if (ProjectionKeyPolicy.isHomeKey(event.keyCode)) {
            if (action == KeyEvent.ACTION_DOWN) {
                AppLog.i("AapProjectionActivity: KEYCODE_HOME pressed -> returning to App Home")
                returnToAppHome(this)
            }
            return true
        }

        // 1c. Volume keys go to the phone when the user chose that: a phone that keeps its own audio
        // does not hear this head unit's volume.
        val volumeToPhone = settings.volumeKeysToPhone
        if (volumeToPhone && transportStarted && ProjectionKeyPolicy.isVolumeKey(event.keyCode)) {
            commManager.sendKey(event.keyCode, action == KeyEvent.ACTION_DOWN, event.downTime, "volume-to-phone")
            return true
        }

        // A bound volume key goes on to CommManager like any other key.
        // Unbound media keys that MediaKeyRoutingPolicy leaves to OEM Bluetooth/firmware must also
        // pass through via super.dispatchKeyEvent instead of being swallowed here.
        val btLinkForMedia = if (ProjectionKeyPolicy.isMediaKey(event.keyCode)) {
            commManager.btMediaLinkForKeys()
        } else {
            null
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK ||
            ProjectionKeyPolicy.isLocalKey(event.keyCode, cachedKeyBindings, volumeToPhone, "projection") ||
            (ProjectionKeyPolicy.isVolumeKey(event.keyCode) && !transportStarted) ||
            ProjectionKeyPolicy.mediaKeyLeftToFirmware(
                event.keyCode, cachedKeyBindings, settings.mediaKeyRouting, btLinkForMedia
            )) {
            return super.dispatchKeyEvent(event)
        }

        // 2. Funnel all other keys to CommManager. A media key it leaves to another consumer falls
        // through to the system, which routes it to the media session actually playing - without
        // this, holding a key back here only means the button does nothing at all.
        if (!commManager.sendKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN, event.downTime, "projection")) {
            return super.dispatchKeyEvent(event)
        }
        return true
    }

    private fun onKeyEvent(keyCode: Int, isPress: Boolean, route: String?) {
        // Broadcasts (e.g. from CarKeyReceiver) still use this path.
        if (LockedInputPolicy.engaged) {
            AppLog.i("AapProjectionActivity: key broadcast $keyCode ignored, the unit is locked")
            return
        }
        if (ProjectionKeyPolicy.isIgnored(cachedKeyBindings, keyCode, "key-broadcast")) return
        if (ProjectionKeyPolicy.isHomeKey(keyCode)) {
            if (isPress) {
                AppLog.i("AapProjectionActivity: KEYCODE_HOME broadcast received -> returning to App Home")
                returnToAppHome(this)
            }
            return
        }
        if (!ProjectionKeyPolicy.broadcastSendsKey(route)) return
        commManager.sendKey(keyCode, isPress, null, "key-broadcast")
    }

    /** Holds a locked session to the shape it negotiated; true when that hold is in force. */
    private fun applyStickyOrientation(): Boolean {
        if (!HeadUnitScreenConfig.isResolutionLocked) return false
        val target = ScreenOrientationPolicy.sessionOrientation(
            settings.screenOrientation,
            negotiatedLandscape = HeadUnitScreenConfig.getNegotiatedWidth() > HeadUnitScreenConfig.getNegotiatedHeight(),
        ) ?: return false
        if (requestedOrientation != target) {
            AppLog.i("[UI_DEBUG] Sticky Orientation: Session active (${settings.screenOrientation}), forcing orientation to $target")
            requestedOrientation = target
        }
        return true
    }

    override fun onDestroy() {
        if (live?.get() === this) live = null
        clearTwoFingerTracking()
        // TextureView/GLES destruction can arrive after this activity removes its callback.
        // Stop our target now, while it is still valid, without touching a replacement owner.
        ownedSurface?.let {
            videoDecoder.detachSurfaceIfCurrent(it, DecoderStopPolicy.REASON_SURFACE_DESTROYED)
        } ?: AppLog.i("Decoder detach (surfaceDestroyed) skipped: activity has no owned surface")
        ownedSurface = null
        isSurfaceSet = false
        super.onDestroy()
        ActivityState.release(this, findViewById(R.id.loading_custom_image))
        dismissAuxDisplay()
        autoStartOfferTimer?.cancel()
        autoStartOfferTimer = null
        HeadUnitScreenConfig.onMarginsDiverged = null
        HeadUnitScreenConfig.onFallbackAdopted = null
        HeadUnitScreenConfig.clearAnnouncedMargins()
        closeCallRaiseEpisode("the projection is going away")
        unregisterAudioModeListener()
        if (isFinishReceiverRegistered) {
            unregisterReceiver(finishReceiver)
            isFinishReceiverRegistered = false
        }
        if (isKeyEventReceiverRegistered) {
            unregisterReceiver(keyEventReceiver)
            isKeyEventReceiverRegistered = false
        }
        // The input hold keeps its last state on purpose: a unit that was locked stays held
        // until the next projection screen reads the lock state again.
        if (isLockStateReceiverRegistered) {
            unregisterReceiver(lockStateReceiver)
            isLockStateReceiverRegistered = false
        }
        relockHandler.removeCallbacksAndMessages(null)
        exitDialog = null
        // Defensive cleanup: if the activity is destroyed while the loading
        // overlay is still up (early connection failure, system kill,
        // configuration change before first frame), the VideoView's surface
        // and the Ken Burns animator outlive the view hierarchy briefly.
        // stopCustomLoadingMedia releases both.
        stopCustomLoadingMedia()
        performanceOverlay.release()
        AppLog.i("AapProjectionActivity.onDestroy called. isFinishing=$isFinishing")
        if (isFinishing) ProjectionRaiseGate.noteGone("AapProjectionActivity")
        App.isPiPActive = false
        // On a singleTask relaunch the new instance's onCreate runs before this old instance's
        // onDestroy, so it has already registered its own view callback and decoder listeners.
        // Deregister only what still belongs to this instance, or the teardown of the old
        // instance strips the live one: its view callback stays armed to fire a stale
        // surface-destroy, and its listeners get nulled out from under it.
        if (::projectionView.isInitialized) projectionView.removeCallback(this)
        if (videoDecoder.onFpsChanged === performanceOverlay.fpsListener) videoDecoder.onFpsChanged = null
        (if (::projectionView.isInitialized) projectionView as? SoftwareYuvFrameSink else null)?.let {
            if (videoDecoder.softwareYuvFrameSink === it) videoDecoder.softwareYuvFrameSink = null
        }
        if (videoDecoder.dimensionsListener === this) videoDecoder.dimensionsListener = null
    }

    companion object {
        /** Long enough for a surface callback to arrive first on a return, short enough to beat the stall window. */
        private const val RETURN_REARM_DELAY_MS = 300L
        /** Shortest gap between two "Locked" hints. */
        private const val LOCKED_HINT_INTERVAL_MS = 5_000L
        /** Shortest gap between two restarts of the idle countdown by touches and keys. */
        private const val RELOCK_REARM_MIN_MS = 1_000L
        /** From the screen going dark after an idle lock to the request that lights it again. */
        private const val RELOCK_WAKE_DELAY_MS = 400L
        /** How long an idle lock waits for its screen-off before it stops expecting one. */
        private const val RELOCK_WAKE_WINDOW_MS = 3_000L
        const val EXTRA_FOCUS = "focus"

        /** Set by a caller that opens this screen just before it starts a session. */
        const val EXTRA_EXPECT_SESSION = "expect_session"
        const val EXTRA_TURN_SCREEN_ON = "turn_screen_on"
        @Volatile var isForeground = false
        @Volatile private var exitActionAtMs = 0L
        @Volatile private var exitActionCovered = false
        @Volatile private var live: java.lang.ref.WeakReference<AapProjectionActivity>? = null

        /** An exit from outside the activity fires no onUserLeaveHint: mark the leave before it starts. Returns the old mark. */
        private fun noteExitAction(): Long = exitActionAtMs.also { exitActionAtMs = SystemClock.elapsedRealtime() }

        /** The exit went out: close an open episode on the main thread, where it ticks. */
        private fun closeEpisodeForExit() {
            val activity = live?.get() ?: return
            activity.watchdogHandler.post {
                // An open episode means the projection is covered, so no onPause marks this exit: mark it here.
                if (activity.callRaiseEpisode != null) exitActionCovered = true
                activity.closeCallRaiseEpisode(SelfModeCallRaisePolicy.CoverVerdict.APP_EXIT.reason)
            }
        }

        /**
         * Optional one-shot override for the loading-screen status text. Set by
         * MainActivity when it begins an auto-connect with a context-specific
         * label (e.g. "Connecting to Pixel 8…" from the Nearby selector). Read
         * and cleared by [setupCustomLoadingScreen] on the next launch so the
         * value can't leak into a subsequent connection attempt.
         */
        @Volatile var pendingStatusText: String? = null

        /** Set when the user explicitly sends projection to Home / Background via Exit menu or AA Exit. */
        @Volatile var userMovedToHome: Boolean = false

        /** Set when projection stopped behind a foreign app (e.g. OEM NTG / radio), not our own Home. */
        @Volatile var coveredByOtherApp: Boolean = false

        fun intent(context: Context): Intent {
            val aapIntent = Intent(context, AapProjectionActivity::class.java)
            aapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return aapIntent
        }

        fun minimizeToHome(context: Context) {
            userMovedToHome = true
            coveredByOtherApp = false
            val before = noteExitAction()
            try {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(homeIntent)
                closeEpisodeForExit()
            } catch (e: Exception) {
                exitActionAtMs = before
                AppLog.w("[AapProjectionActivity] minimizeToHome failed: ${e.message}")
            }
        }

        fun returnToAppHome(context: Context) {
            userMovedToHome = true
            coveredByOtherApp = false
            val before = noteExitAction()
            try {
                val mainIntent = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                context.startActivity(mainIntent)
                closeEpisodeForExit()
            } catch (e: Exception) {
                exitActionAtMs = before
                AppLog.w("[AapProjectionActivity] returnToAppHome failed: ${e.message}")
            }
        }
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        nightOverlay?.updateTextSizes()
        AppLog.i("[AapProjectionActivity] onConfigurationChanged: orientation=${newConfig.orientation}")
        refreshBarColors()
        if (!HeadUnitScreenConfig.isResolutionLocked) {
            HeadUnitScreenConfig.init(this, resources.displayMetrics, settings)
        }
        scheduleShapeCheck()
    }

    private fun scheduleShapeCheck() {
        watchdogHandler.removeCallbacks(shapeCheckRunnable)
        watchdogHandler.postDelayed(shapeCheckRunnable, ScreenOrientationPolicy.SHAPE_SETTLE_MS)
    }

    /** Ends a session whose window settled in the other shape, so it lands again drawn in that one. */
    private fun redrawIfTurned() {
        val negotiated = HeadUnitScreenConfig.announcedShape()
        val window = when (resources.configuration.orientation) {
            android.content.res.Configuration.ORIENTATION_LANDSCAPE -> ScreenOrientationPolicy.Normalisation.LANDSCAPE
            android.content.res.Configuration.ORIENTATION_PORTRAIT -> ScreenOrientationPolicy.Normalisation.PORTRAIT
            else -> null
        }
        val connected = commManager.isConnected
        val ours = HeadUnitScreenConfig.readingDescribesProjection(this)
        if (!connected || !ScreenOrientationPolicy.redrawsSession(negotiated, window, ours, shapeRedrawnFor)) {
            // Only when the two disagree: the same shape is the common case and has nothing to say.
            if (window != null && window != negotiated) {
                AppLog.i(
                    "[AapProjectionActivity] The window is $window and the stream ${negotiated ?: "unknown"}, " +
                        "not redrawing: connected=$connected, our window=$ours, already redrawn for ${shapeRedrawnFor ?: "nothing"}."
                )
            }
            return
        }
        AppLog.i(
            "[AapProjectionActivity] The window turned $window under a session drawn $negotiated: " +
                "reconnecting so Android Auto draws it $window."
        )
        shapeRedrawnFor = window
        commManager.disconnect(
            isUserExit = false,
            honorKillOnDisconnect = false,
            reason = CommManager.DisconnectReason.SETTINGS_RESTART,
        )
    }

    private fun applyOrientationSettings() {
        if (applyStickyOrientation()) return
        val screenOrientation = settings.screenOrientation
        if (screenOrientation == Settings.ScreenOrientation.AUTO) {
            // Before resolution is locked, allow sensor to orient the activity
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } else {
            requestedOrientation = screenOrientation.androidOrientation
        }
    }

    private fun setupProjectionView() {
        val container = findViewById<FrameLayout>(R.id.container)
        val displayMetrics = resources.displayMetrics

        // forcedViewModeOverride is set by the display-stall recovery to pin SurfaceView for the
        // rest of the session (issue #650); otherwise honor the user's chosen viewMode.
        val mode = forcedViewModeOverride ?: settings.viewMode
        AppLog.i(
            "Projection backend: viewMode=$mode override=${forcedViewModeOverride != null} " +
                "SoC=${Build.HARDWARE} board=${Build.BOARD} mfr=${Build.MANUFACTURER} " +
                "model=${Build.MODEL} API=${Build.VERSION.SDK_INT}"
        )

        if (mode == Settings.ViewMode.TEXTURE) {
            AppLog.i("Using TextureView")
            val textureView = TextureProjectionView(this)
            textureView.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            projectionView = textureView
            container.setBackgroundColor(Color.BLACK)
        } else if (mode == Settings.ViewMode.GLES) {
            AppLog.i("Using GlProjectionView")
            val glView = GlProjectionView(this)
            glView.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            projectionView = glView
            container.setBackgroundColor(Color.BLACK)
        } else {
            AppLog.i("Using SurfaceView")
            projectionView = ProjectionView(this)
            (projectionView as View).layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        // Use the same screen conf for both views for negotiation
        HeadUnitScreenConfig.init(this, displayMetrics, settings)

        val view = projectionView as View
        container.addView(view)
        videoDecoder.softwareYuvFrameSink = projectionView as? SoftwareYuvFrameSink
        if (videoDecoder.softwareYuvFrameSink != null) {
            AppLog.i("GLES YUV output sink attached")
        }

        projectionView.addCallback(this)
        placeDimmer()
        performanceOverlay.bringToFront()
        nightOverlay?.takeIf { it.visibility == View.VISIBLE }?.bringToFront()
    }

    private fun attachPerformanceOverlay() {
        performanceOverlay.attachTo(findViewById(R.id.container))
        videoDecoder.onFpsChanged = performanceOverlay.fpsListener
        performanceOverlay.start()
        placeDimmer()
        nightOverlay?.takeIf { it.visibility == View.VISIBLE }?.bringToFront()
    }
}
