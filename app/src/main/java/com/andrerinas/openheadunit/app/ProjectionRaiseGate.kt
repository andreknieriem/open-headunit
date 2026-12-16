package com.andrerinas.openheadunit.app

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.CoverVerdict
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.Trigger
import com.andrerinas.openheadunit.device.DeviceProfiles
import com.andrerinas.openheadunit.device.DeviceSpecificHeadUnitSettings
import com.andrerinas.openheadunit.device.ReverseCameraHold
import com.andrerinas.openheadunit.device.TengshiReverseCameraHack
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ScreenPower

/**
 * The one gate before every automatic start of our screens. It holds the cover fact: another app
 * covered one of our screens with no user leave. The rule itself is [SelfModeCallRaisePolicy].
 */
object ProjectionRaiseGate {

    @Volatile private var coveredBy: String? = null

    /** Called from each activity's onPause. Sets the cover fact when nothing explains the pause. */
    fun onPaused(activity: Activity, owner: String, userLeft: Boolean) {
        val covered = isCoverPause(activity, userLeft)
        if (!covered) return
        if (coveredBy == null) {
            AppLog.i("ProjectionRaiseGate: $owner covered by another app without a user leave, " +
                "automatic raises wait until our screen is back")
        }
        coveredBy = owner
    }

    /** Whether this pause is a foreign cover: nothing explains it (leave hint, PiP, screen state). */
    fun isCoverPause(activity: Activity, userLeft: Boolean): Boolean {
        val pipOrMultiWindow = App.isPiPActive ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                (activity.isInPictureInPictureMode || activity.isInMultiWindowMode))
        return SelfModeCallRaisePolicy.isForeignCover(
            userLeft = userLeft,
            interactive = ScreenPower.isInteractive(activity),
            keyguardLocked = ScreenPower.isKeyguardLocked(activity),
            pipOrMultiWindow = pipOrMultiWindow,
            finishing = activity.isFinishing,
            changingConfigurations = activity.isChangingConfigurations,
        )
    }

    /** Our screen is in front, so nothing covers it. */
    fun noteOurScreenInFront() {
        coveredBy = null
    }

    /** The owner is gone. With no screen of ours under the cover, nothing would clear the fact. */
    fun noteGone(owner: String) {
        if (coveredBy == owner) coveredBy = null
    }

    fun allows(trigger: Trigger, opensProjection: Boolean): Boolean {
        val now = SystemClock.elapsedRealtime()
        val hold = ReverseCameraHold.process
        val configured = App.instance?.let {
            DeviceProfiles.isHackOn(DeviceSpecificHeadUnitSettings(it), TengshiReverseCameraHack.ID)
        } == true
        val reverseHeld = hold.holds(now) || hold.heldBeforeArm(configured, now)
        val verdict = SelfModeCallRaisePolicy.coverVerdict(
            userLeft = false,
            selfMode = true,
            sessionConnected = true,
            pipActive = false,
            enabled = true,
            episodeOpen = false,
            appExit = false,
            trigger = trigger,
            covered = coveredBy != null,
            reverseHeld = reverseHeld,
        )
        if (verdict == CoverVerdict.OPEN) {
            if (opensProjection) hold.noteAutoRaise(now)
            return true
        }
        if (verdict == CoverVerdict.REVERSE) hold.markOwed(opensProjection, bluetooth = trigger == Trigger.BLUETOOTH)
        val what = if (opensProjection) "the projection" else "the home screen"
        AppLog.i("ProjectionRaiseGate: not raising $what ($trigger) - ${verdict.reason}")
        return false
    }
}
