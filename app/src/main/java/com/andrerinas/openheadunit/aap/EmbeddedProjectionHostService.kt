package com.andrerinas.openheadunit.aap

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

/** A system host binds while it has a window for projection, including the wait between sessions. */
class EmbeddedProjectionHostService : Service() {
    private val binder = Binder()
    // Android shares a binding between clients using equivalent intents and calls onUnbind
    // when the last one leaves. Distinct binding intents have independent lifetimes.
    private val bindings = mutableSetOf<Intent.FilterComparison>()

    override fun onBind(intent: Intent): IBinder {
        addBinding(intent)
        return binder
    }

    override fun onRebind(intent: Intent) = addBinding(intent)

    private fun addBinding(intent: Intent) {
        bindings.add(Intent.FilterComparison(intent))
        isBound = true
    }

    override fun onUnbind(intent: Intent): Boolean {
        bindings.remove(Intent.FilterComparison(intent))
        isBound = bindings.isNotEmpty()
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        bindings.clear()
        isBound = false
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isBound = false
            private set
    }
}
