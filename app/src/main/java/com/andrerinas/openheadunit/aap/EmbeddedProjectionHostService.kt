package com.andrerinas.openheadunit.aap

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.view.Display
import com.andrerinas.openheadunit.main.MainActivity
import java.util.Collections
import java.util.WeakHashMap

/** A system host binds while it has a window for projection, including the wait between sessions. */
class EmbeddedProjectionHostService : Service() {
    private val binder = Binder()
    private val requests = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what == CLAIM && hasClaimBinding()) message.replyTo?.let(::claim)
        true
    })
    // Android shares a binding between clients using equivalent intents and calls onUnbind
    // when the last one leaves. Distinct binding intents have independent lifetimes.
    private val bindings = mutableSetOf<Intent.FilterComparison>()

    override fun onBind(intent: Intent): IBinder {
        addBinding(intent)
        return if (intent.action == ACTION_CLAIM_EMBEDDED_WINDOW) requests.binder else binder
    }

    override fun onRebind(intent: Intent) = addBinding(intent)

    private fun addBinding(intent: Intent) {
        bindings.add(Intent.FilterComparison(intent))
        isBound = true
    }

    private fun hasClaimBinding() = bindings.any { it.intent.action == ACTION_CLAIM_EMBEDDED_WINDOW }

    private fun claim(reply: Messenger) {
        // Snapshot once. A shortcut or a settings screen opened after this request belongs to the user.
        val windows = standaloneWindows.filter(::isOnPrimaryDisplay).toMutableSet()
        if (windows.isEmpty()) {
            answer(reply, false)
            return
        }
        pendingClaims.add(PendingClaim(reply, windows))
        for (window in windows.toList()) if (!window.isFinishing) window.finish()
    }

    override fun onUnbind(intent: Intent): Boolean {
        bindings.remove(Intent.FilterComparison(intent))
        isBound = bindings.isNotEmpty()
        if (!hasClaimBinding()) pendingClaims.clear()
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        bindings.clear()
        pendingClaims.clear()
        isBound = false
        super.onDestroy()
    }

    companion object {
        const val ACTION_CLAIM_EMBEDDED_WINDOW = "com.andrerinas.openheadunit.ACTION_CLAIM_EMBEDDED_WINDOW"
        private const val CLAIM = 1
        private class PendingClaim(val reply: Messenger, val windows: MutableSet<Activity>)
        private val pendingClaims = mutableListOf<PendingClaim>()
        private val standaloneWindows = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
        private val main = Handler(Looper.getMainLooper())

        internal fun onWindowCreated(activity: Activity) {
            if (activity is MainActivity || activity is AapProjectionActivity && activity !is EmbeddedProjectionActivity) {
                standaloneWindows.add(activity)
            }
        }

        internal fun onWindowDestroyed(activity: Activity) {
            standaloneWindows.remove(activity)
            for (claim in pendingClaims) {
                if (claim.windows.remove(activity) && claim.windows.isEmpty()) {
                    // Application receives onActivityDestroyed during super.onDestroy(). The
                    // following turn is after the subclass released its decoder callbacks.
                    main.post {
                        if (pendingClaims.remove(claim)) answer(claim.reply, true)
                    }
                }
            }
        }

        private fun answer(reply: Messenger, hadStandaloneWindows: Boolean) {
            try {
                reply.send(Message.obtain(null, CLAIM, if (hadStandaloneWindows) 1 else 0, 0))
            } catch (_: RemoteException) { /* The host left before the activities finished. */ }
        }

        @Suppress("DEPRECATION")
        private fun isOnPrimaryDisplay(activity: Activity): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) return true
            return activity.windowManager.defaultDisplay?.displayId == Display.DEFAULT_DISPLAY
        }

        @Volatile
        var isBound = false
            private set
    }
}
