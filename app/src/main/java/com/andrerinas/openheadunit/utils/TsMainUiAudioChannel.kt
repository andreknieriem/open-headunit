package com.andrerinas.openheadunit.utils

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Tengshi units with `com.ts.MainUI` move the speakers to the car while its stock screen shows. Work
 * mode 0 hands them back to Android. This sets it through MainUI's service, because the
 * `CLOSEMEDIA` broadcast also starts HOME on some builds and throws the projection off.
 */
object TsMainUiAudioChannel {

    const val MAINUI_PACKAGE = "com.ts.MainUI"
    private const val MAINUI_SERVICE = "com.ts.main.common.MainUI"
    private const val MAINUI_ACTION = "android.intent.action.MAIN_UI"
    private const val DESCRIPTOR = "com.ts.main.common.ITsCommon"
    private const val TRANSACTION_ENTER_MODE = 1
    private const val TRANSACTION_GET_WORK_MODE = 10
    private const val WORK_MODE_ANDROID = 0
    /** MainUI can still be closing its own screen when the projection resumes, so check once more. */
    private const val SECOND_CHECK_DELAY_MS = 1000L

    /** Set by [com.andrerinas.openheadunit.device.TengshiAudioHandbackHack] while it runs. */
    @Volatile internal var handbackEnabled = false
    @Volatile private var present: Boolean? = null
    /** MainUI can be slow to answer, so no call to it runs on the main thread. */
    private val worker by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "TsMainUi").apply { isDaemon = true } }
    }
    private var current: Request? = null
    /** The last work mode this replaced with 0, so the reverse camera still knows the stock screen's mode. */
    @Volatile internal var replacedMode: Int? = null
        private set

    fun isPresent(context: Context): Boolean = present ?: runCatching {
        context.packageManager.getPackageInfo(MAINUI_PACKAGE, 0)
    }.isSuccess.also { present = it }

    /**
     * Ask only when the user turned the handback on and this app plays the audio (Audio Sink on).
     * With Audio Sink off, work mode 0 moves OEM systems (iDrive, NTG5.2) off car Bluetooth.
     */
    internal fun shouldRestore(mainUiPresent: Boolean, audioSinkEnabled: Boolean, handbackEnabled: Boolean): Boolean =
        mainUiPresent && audioSinkEnabled && handbackEnabled

    /** Asks MainUI to hand the speakers back to Android, when [shouldRestore] allows it. */
    fun restore(context: Context, reason: String, audioSinkEnabled: Boolean) {
        if (!shouldRestore(isPresent(context), audioSinkEnabled, handbackEnabled)) return
        request(context, reason)
    }

    internal fun request(context: Context, reason: String) {
        val request = Request(context.applicationContext, reason)
        synchronized(this) {
            current?.close()
            current = request
        }
        request.open()
    }

    /** Drops a request that is still running, when leaving projection. */
    @Synchronized
    fun cancel() {
        current?.close()
        current = null
    }

    /** One bind, two checks 1 s apart, then unbind. */
    private class Request(private val app: Context, private val reason: String) : ServiceConnection {
        private var bound = false
        private var connected = false
        @Volatile private var closed = false

        @Synchronized
        fun open() {
            if (closed) return
            val intent = Intent(MAINUI_ACTION).setComponent(ComponentName(MAINUI_PACKAGE, MAINUI_SERVICE))
            val accepted = try {
                app.bindService(intent, this, Context.BIND_AUTO_CREATE)
            } catch (e: SecurityException) {
                false
            }
            // A refused bind still registers the connection, so close() unbinds it either way.
            bound = true
            if (!accepted) {
                AppLog.w("TsMainUiAudioChannel: MainUI refused the bind ($reason)")
                close()
            }
        }

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            // BIND_AUTO_CREATE connects again when MainUI restarts; one request asks only once.
            if (service == null || connected) return
            connected = true
            worker.execute { handBack(service) }
            worker.schedule({ handBack(service); close() }, SECOND_CHECK_DELAY_MS, TimeUnit.MILLISECONDS)
        }

        override fun onServiceDisconnected(name: ComponentName?) = Unit

        @Synchronized
        fun close() {
            closed = true
            if (!bound) return
            bound = false
            try { app.unbindService(this) } catch (_: IllegalArgumentException) {}
        }

        private fun handBack(service: IBinder) {
            if (closed) return
            try {
                val before = workMode(service)
                if (before == WORK_MODE_ANDROID) {
                    AppLog.i("TsMainUiAudioChannel: MainUI work mode is already 0 ($reason)")
                    return
                }
                replacedMode = before
                transact(service, TRANSACTION_ENTER_MODE, { it.writeInt(WORK_MODE_ANDROID) }) {}
                AppLog.i("TsMainUiAudioChannel: MainUI work mode $before -> ${workMode(service)} ($reason)")
            } catch (e: Exception) {
                AppLog.w("TsMainUiAudioChannel: MainUI refused the work mode call (${e.javaClass.simpleName}: ${e.message})")
            }
        }

        private fun workMode(service: IBinder): Int =
            transact(service, TRANSACTION_GET_WORK_MODE, {}) { it.readInt() }

        private fun <T> transact(service: IBinder, code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(DESCRIPTOR)
                write(data)
                if (!service.transact(code, data, reply, 0)) throw RemoteException("transaction $code refused")
                reply.readException()
                return read(reply)
            } finally {
                reply.recycle()
                data.recycle()
            }
        }
    }
}
