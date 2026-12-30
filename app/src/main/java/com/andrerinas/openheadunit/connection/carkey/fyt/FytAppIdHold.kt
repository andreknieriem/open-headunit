package com.andrerinas.openheadunit.connection.carkey.fyt

import android.os.Handler
import com.andrerinas.openheadunit.connection.carkey.ProjectionFront
import com.andrerinas.openheadunit.connection.carkey.fyt.FytAppIdHoldPolicy.Action
import com.andrerinas.openheadunit.connection.carkey.fyt.FytAppIdHoldPolicy.Event
import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy
import com.andrerinas.openheadunit.utils.AppLog

/** Runs [FytAppIdHoldPolicy]. Any thread may report an event; all state stays on the handler's thread. */
internal class FytAppIdHold(
    private val handler: Handler,
    private val readAppId: () -> Int?,
    private val send: () -> Unit,
) {
    private var state = FytAppIdHoldPolicy.State()
    private var front: ProjectionFront? = null
    private val check = Runnable { step(Event.CHECK) }

    fun onFront(front: ProjectionFront?) {
        handler.post {
            this.front = front
            if (front == null) step(Event.LEFT)
            else step(Event.FRONT, if (front.keysMet) FytAppIdHoldPolicy.OUR_ID else 0)
        }
    }

    fun onReclaimRan() = post(Event.RECLAIM_RAN)
    fun onConnected() = post(Event.CONNECTED)
    fun onDisconnected() = post(Event.DISCONNECTED)
    fun onAppId(appId: Int) = post(Event.APP_ID, appId)
    fun onCallState(callState: Int) = post(Event.CALL_STATE, callState)
    fun onPowerOn() = post(Event.POWER_ON)

    private fun post(event: Event, value: Int = 0) {
        handler.post { step(event, value) }
    }

    private fun step(event: Event, value: Int = 0) {
        val id = readAppId()
        val before = state
        val step = FytAppIdHoldPolicy.next(before, event, id, value)
        state = step.state
        if (state.front && state.met) front?.keysMet = true
        if (event == Event.LEFT) handler.removeCallbacks(check)

        val label = MediaKeyReclaimPolicy.appIdLabel(id?.toString())
        if (event == Event.CALL_STATE) AppLog.i("CarKeyReceiver: FYT call state $value sys.app_id=$label")
        if (before.inCall && !state.inCall && event == Event.CALL_STATE) {
            val action = if (step.action == Action.RECLAIM) "reclaim" else "leave"
            AppLog.i("CarKeyReceiver: FYT call ended, sys.app_id=$label, action=$action")
        }

        when (step.action) {
            Action.NONE -> {}
            Action.RECLAIM -> front?.reclaim?.invoke(event == Event.CALL_STATE)
            Action.CHECK_LATER -> checkIn(MediaKeyReclaimPolicy.APP_ID_READBACK_MS)
            Action.SEND -> {
                AppLog.i("CarKeyReceiver: FYT app id request ${state.sends} of ${FytAppIdHoldPolicy.MAX_SENDS}, sys.app_id=$label")
                try {
                    send()
                } catch (e: Exception) {
                    AppLog.w("CarKeyReceiver: FYT app id request failed: ${e.message}")
                }
                checkIn(FytAppIdHoldPolicy.RESEND_MS)
            }
        }
    }

    /** Only one check waits at a time. */
    private fun checkIn(delayMs: Long) {
        handler.removeCallbacks(check)
        handler.postDelayed(check, delayMs)
    }
}
