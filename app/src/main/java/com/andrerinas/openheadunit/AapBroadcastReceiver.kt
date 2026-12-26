package com.andrerinas.openheadunit

import com.andrerinas.openheadunit.app.ProjectionCoverPolicy
import com.andrerinas.openheadunit.app.ProjectionRaiseGate
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.Intent.FLAG_ACTIVITY_NEW_TASK
import android.content.IntentFilter
import android.view.KeyEvent
import com.andrerinas.openheadunit.aap.AapProjectionActivity
import com.andrerinas.openheadunit.aap.ScreenlessSessionPolicy
import com.andrerinas.openheadunit.aap.ScreenlessSessionPolicy.ProjectionRequestAction
import com.andrerinas.openheadunit.aap.protocol.messages.LocationSourceAnnouncementPolicy
import com.andrerinas.openheadunit.aap.protocol.messages.LocationUpdateEvent
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.contract.KeyIntent
import com.andrerinas.openheadunit.contract.LocationUpdateIntent
import com.andrerinas.openheadunit.contract.MediaKeyIntent
import com.andrerinas.openheadunit.contract.ProjectionActivityRequest
import com.andrerinas.openheadunit.location.LastKnownLocationStorePolicy
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.DisplayTargets
import android.os.UserManager
import android.os.Build

class AapBroadcastReceiver : BroadcastReceiver() {

    companion object {
        val filter: IntentFilter by lazy {
            val filter = IntentFilter()
            filter.addAction(LocationUpdateIntent.action)
            filter.addAction(MediaKeyIntent.action)
            filter.addAction(ProjectionActivityRequest.action)
            filter
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val isLocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && 
                      !(context.getSystemService(Context.USER_SERVICE) as UserManager).isUserUnlocked
        
        if (isLocked) return

        val component = App.provide(context)
        if (intent.action == LocationUpdateIntent.action) {
            val location = LocationUpdateIntent.extractLocation(intent)

            // Feed the single source of truth for geofence / night-by-area evaluation.
            com.andrerinas.openheadunit.location.LocationHolder.update(location)

            if (LocationSourceAnnouncementPolicy.announcesLocation(
                    component.settings.useGpsForNavigation,
                    component.commManager.isLoopbackSession)) {
                component.commManager.send(LocationUpdateEvent(location))
            }

            if (location.latitude != 0.0 && location.longitude != 0.0) {
                // Only after a real move: each write rewrites the whole preferences file, and a
                // fix arrives every second. See LastKnownLocationStorePolicy.
                val stored = component.settings.lastKnownLocation
                if (LastKnownLocationStorePolicy.shouldStore(
                        stored.latitude, stored.longitude, location.latitude, location.longitude)) {
                    component.settings.lastKnownLocation = location
                }
            }
        } else if (intent.action == MediaKeyIntent.action) {
            val event: KeyEvent? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(KeyIntent.extraEvent, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(KeyIntent.extraEvent)
            }
            event?.let {
                component.commManager.sendKey(
                    it.keyCode, it.action == KeyEvent.ACTION_DOWN, it.downTime, "media-key-intent"
                )
            }
        } else if (intent.action == ProjectionActivityRequest.action) {
            val screenless = com.andrerinas.openheadunit.aap.AapService.screenlessSession
            if (screenless) {
                AppLog.i(
                    "AapBroadcastReceiver: not raising the projection, " +
                        "this session was asked for with no_ui"
                )
            }
            val state = component.commManager.connectionState.value
            val transportStarted = state is CommManager.ConnectionState.TransportStarted
            val projectionForeground = AapProjectionActivity.isForeground && !App.isPiPActive
            when (ScreenlessSessionPolicy.projectionRequestAction(
                screenless, transportStarted, projectionForeground
            )) {
                ProjectionRequestAction.RAISE -> {
                    if (ProjectionRaiseGate.allows(
                            ProjectionCoverPolicy.Trigger.SINK_SETUP, opensProjection = true
                        )
                    ) {
                        val aapIntent = Intent(context, AapProjectionActivity::class.java)
                        aapIntent.putExtra(AapProjectionActivity.EXTRA_FOCUS, true)
                        aapIntent.flags = FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        val displayOptions = DisplayTargets
                            .projectionLaunchOptions(context, component.settings)
                        try {
                            context.startActivity(aapIntent, displayOptions)
                        } catch (e: Exception) {
                            AppLog.e("AapBroadcastReceiver: Projection launch failed: ${e.message}")
                        }
                    }
                }
                ProjectionRequestAction.RETAKE_VIDEO_FOCUS -> {
                    component.commManager.retakeVideoFocusForKeyframe()
                }
                ProjectionRequestAction.IGNORE -> Unit
            }
        }
    }
}

