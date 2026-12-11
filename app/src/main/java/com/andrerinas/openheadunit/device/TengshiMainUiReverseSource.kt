package com.andrerinas.openheadunit.device

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.TsMainUiAudioChannel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.Future

/**
 * Reads the reverse state from MainUI's `ITsCommon` binder (transaction 8, an int). A tick every
 * 250 ms; a call that hangs never stops the ticks, and a failed call reads as null.
 */
internal class TengshiMainUiReverseSource(context: Context) : TengshiReverseSource {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var scheduler: ScheduledExecutorService? = null
    private var worker: java.util.concurrent.ExecutorService? = null
    // The stock-screen ask has its own thread so a slow ask never queues the tick's reads behind it.
    private var asker: java.util.concurrent.ExecutorService? = null
    @Volatile private var binder: IBinder? = null
    @Volatile private var active = false
    private var pending: Future<Int>? = null
    private var failing = false
    private var stopped = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) { binder = service }
        override fun onServiceDisconnected(name: ComponentName?) { binder = null }
    }

    override fun start(onReading: (Int?, Long) -> Unit) {
        check(!stopped) { "Stopped Tengshi source cannot be restarted" }
        if (active) return
        active = true
        val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "Tengshi-reverse-tick").apply { isDaemon = true } }
        val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "Tengshi-reverse-call").apply { isDaemon = true } }
        this.scheduler = scheduler
        this.worker = worker
        asker = Executors.newSingleThreadExecutor { r -> Thread(r, "Tengshi-stock-ask").apply { isDaemon = true } }
        try {
            app.bindService(bindIntent(), connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            AppLog.w("TengshiMainUi: bind refused (${e.message})")
        }
        scheduler.scheduleWithFixedDelay({
            val reading = tick(worker)
            val at = SystemClock.elapsedRealtime()
            main.post { if (active) onReading(reading, at) }
        }, 0L, TICK_MS, TimeUnit.MILLISECONDS)
    }

    /** Null when nothing answered. Runs on the tick thread. */
    private fun tick(worker: java.util.concurrent.ExecutorService): Int? {
        val service = binder
        val earlier = pending
        if (earlier != null && !earlier.isDone) return null
        if (service == null) return fail("not bound yet")
        val call = worker.submit<Int> { transact(service) }
        pending = call
        return try {
            call.get(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS).also { failing = false }
        } catch (e: TimeoutException) {
            fail("timeout")
        } catch (e: Exception) {
            fail(e.cause?.javaClass?.simpleName ?: e.javaClass.simpleName)
        }
    }

    private fun fail(reason: String): Int? {
        if (!failing) {
            failing = true
            AppLog.i("TengshiMainUi: MainUI did not answer ($reason), reading reverse as unknown")
        }
        return null
    }

    override fun askStockScreen() {
        val asker = asker ?: return
        try {
            asker.execute {
                try {
                    val service = binder ?: throw RemoteException("not bound")
                    val mode = transactWorkMode(service)
                    if (TengshiReverseCameraHack.stockScreenAllowed(mode, TsMainUiAudioChannel.replacedMode)) {
                        enterActivity(service, TengshiReverseCameraHack.STOCK_SCREEN_MODE)
                        AppLog.i("TengshiMainUi: stock screen asked (work mode $mode)")
                    } else {
                        AppLog.i("TengshiMainUi: stock screen not asked (work mode $mode)")
                    }
                } catch (e: Exception) {
                    AppLog.i("TengshiMainUi: stock screen call failed (${e.javaClass.simpleName}: ${e.message})")
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            AppLog.i("TengshiMainUi: stock screen call failed (source stopped)")
        }
    }

    override fun stop() {
        if (stopped) return
        stopped = true
        active = false
        scheduler?.shutdownNow()
        worker?.shutdownNow()
        asker?.shutdownNow()
        try { app.unbindService(connection) } catch (_: IllegalArgumentException) {}
        binder = null
    }

    companion object {
        private const val TICK_MS = 250L
        private const val CALL_TIMEOUT_MS = 400L
        private const val DESCRIPTOR = "com.ts.main.common.ITsCommon"
        private const val TRANSACTION_GET_REVERSE_STATE = 8
        private const val TRANSACTION_GET_WORK_MODE = 10
        private const val TRANSACTION_ENTER_ACTIVITY = 36
        private const val PROBE_TIMEOUT_MS = 3_000L

        private fun bindIntent() = Intent("android.intent.action.MAIN_UI").setComponent(
            ComponentName(TsMainUiAudioChannel.MAINUI_PACKAGE, "com.ts.main.common.MainUI")
        )

        private fun transact(service: IBinder): Int {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(DESCRIPTOR)
                if (!service.transact(TRANSACTION_GET_REVERSE_STATE, data, reply, 0)) {
                    throw RemoteException("transaction 8 refused")
                }
                reply.readException()
                return reply.readInt()
            } finally {
                reply.recycle()
                data.recycle()
            }
        }

        private fun transactWorkMode(service: IBinder): Int {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(DESCRIPTOR)
                if (!service.transact(TRANSACTION_GET_WORK_MODE, data, reply, 0)) {
                    throw RemoteException("transaction 10 refused")
                }
                reply.readException()
                return reply.readInt()
            } finally {
                reply.recycle()
                data.recycle()
            }
        }

        private fun enterActivity(service: IBinder, mode: Int) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(DESCRIPTOR)
                data.writeInt(mode)
                if (!service.transact(TRANSACTION_ENTER_ACTIVITY, data, reply, 0)) {
                    throw RemoteException("transaction 36 refused")
                }
                reply.readException()
            } finally {
                reply.recycle()
                data.recycle()
            }
        }

        /** The `isAvailable` probe: bind, wait up to 3 s, one transaction, unbind. Off the main thread. */
        fun canReach(context: Context): Boolean {
            val app = context.applicationContext
            val latch = CountDownLatch(1)
            val service = java.util.concurrent.atomic.AtomicReference<IBinder?>(null)
            val probe = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, s: IBinder?) { service.set(s); latch.countDown() }
                override fun onServiceDisconnected(name: ComponentName?) {}
            }
            val bound = try {
                app.bindService(bindIntent(), probe, Context.BIND_AUTO_CREATE)
            } catch (e: SecurityException) {
                AppLog.i("TengshiMainUi: probe failed (bind refused)")
                return false
            }
            if (!bound) {
                AppLog.i("TengshiMainUi: probe failed (bind refused)")
                return false
            }
            try {
                if (!latch.await(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS) || service.get() == null) {
                    AppLog.i("TengshiMainUi: probe failed (timeout)")
                    return false
                }
                val state = transact(service.get()!!)
                val workMode = try {
                    transactWorkMode(service.get()!!).toString()
                } catch (e: Exception) {
                    "unreadable"
                }
                AppLog.i("TengshiMainUi: probe ok, reverse reads $state, work mode reads $workMode")
                return true
            } catch (e: Exception) {
                AppLog.i("TengshiMainUi: probe failed (${e.javaClass.simpleName}: ${e.message})")
                return false
            } finally {
                try { app.unbindService(probe) } catch (_: IllegalArgumentException) {}
            }
        }
    }
}
