package com.andrerinas.openheadunit.connection.bluetooth.hzbhd

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.DeviceAction
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.Dialect
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.Failure
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.BluetoothHelper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Client for the hzbhd head-unit Bluetooth service. It sends no real action before the descriptor
 * check and the probe pass for the binder, and never one outside [HzbhdBtServicePolicy.ALLOWED_ACTIONS].
 * Every call blocks: run it off the main thread. [open] and [send] take undo = true for a restore.
 */
class HzbhdBtService(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val lock = Any()

    // Set by open(), restored by close().
    private var binder: IBinder? = null
    private var dialect: Dialect? = null
    private var connection: ServiceConnection? = null

    /** What [send] reached: [sent] actions got a clean reply, [failure] is why it stopped. */
    data class Outcome(val sent: List<DeviceAction>, val failure: Failure?)

    private class Reply(val exceptionClass: String?, val message: String?) {
        val ok get() = exceptionClass == null
    }

    /** True when the unit has the vendor package. Asked each time, so an install shows at once. */
    fun isHzbhdUnit(): Boolean {
        val pm = appContext.packageManager
        val intent = Intent(HzbhdBtServicePolicy.ACTION).setPackage(HzbhdBtServicePolicy.PACKAGE)
        if (runCatching { pm.resolveService(intent, 0) != null }.getOrDefault(false)) return true
        return runCatching { pm.getPackageInfo(HzbhdBtServicePolicy.PACKAGE, 0); true }.getOrDefault(false)
    }

    /** Finds a binder, checks its descriptor and probes it. Returns null when real actions may go. */
    fun open(undo: Boolean = false): Failure? = synchronized(lock) {
        if (onMainThread()) { AppLog.w("HzbhdBtService: open refused on the main thread."); return Failure.NO_SERVICE }
        if (blocked(undo)) return Failure.UNSUPPORTED
        val current = binder
        if (current != null && current.isBinderAlive && current === verified) return null
        close()
        var mismatch = false
        val seen = ArrayList<Pair<String, String>>()
        for (candidate in candidates()) {
            val (descriptor, error) = readDescriptor(candidate.second)
            seen.add(candidate.first to HzbhdBtServicePolicy.describeDescriptor(descriptor, error))
            lastRoutes = seen.toList()
            val found = HzbhdBtServicePolicy.dialectOf(descriptor)
            if (found == null) {
                logOther(candidate.first, HzbhdBtServicePolicy.describeDescriptor(descriptor, error), everyTime = false)
                mismatch = true
                continue
            }
            AppLog.i("HzbhdBtService: route ${candidate.first}, descriptor matches ($descriptor).")
            val verdict = if (found == Dialect.NAMES) {
                val reply = transact(candidate.second, HzbhdBtServicePolicy.PROBE_ACTION, "")
                HzbhdBtServicePolicy.probeVerdict(reply.exceptionClass, reply.message)
            } else {
                val (reply, address) = readString(candidate.second, HzbhdBtServicePolicy.TRANSACTION_V2_GET_BT_ADDRESS)
                if (!reply.ok) {
                    // A service still starting throws here; that is no verdict on its table.
                    AppLog.i("HzbhdBtService: getBtAddress failed: ${reply.exceptionClass}: ${reply.message}.")
                    close()
                    return Failure.NO_SERVICE
                }
                HzbhdBtServicePolicy.addressProbeVerdict(address)
            }
            AppLog.i("HzbhdBtService: probe ${if (verdict.pass) "PASS" else "FAIL"}: ${verdict.reason}.")
            if (!verdict.pass) {
                probeFailed = true
                close()
                return Failure.PROBE_FAILED
            }
            binder = candidate.second
            verified = candidate.second
            dialect = found
            lastDialect = found
            return null
        }
        close()
        return if (mismatch) Failure.DESCRIPTOR_MISMATCH else Failure.NO_SERVICE
    }

    /**
     * Reads each route's descriptor and nothing else: no transaction, no probe, no flag. Returns
     * the cached routes while a binder is open. Run it off the main thread.
     */
    fun readDescriptors(): List<Pair<String, String>> = synchronized(lock) {
        if (onMainThread()) { AppLog.w("HzbhdBtService: readDescriptors refused on the main thread."); return emptyList() }
        val current = binder
        if (current != null && current.isBinderAlive && current === verified) return lastRoutes
        close()
        val missing = ArrayList<String>()
        val found = candidates(missing)
        vendorBuild = readVendorBuild()
        AppLog.i("HzbhdBtService: vendor package ${HzbhdBtServicePolicy.PACKAGE} $vendorBuild, " +
            "no binder from: ${if (missing.isEmpty()) "none" else missing.joinToString()}.")
        val seen = ArrayList<Pair<String, String>>()
        for (candidate in found) {
            val (descriptor, error) = readDescriptor(candidate.second)
            val text = HzbhdBtServicePolicy.describeDescriptor(descriptor, error)
            seen.add(candidate.first to text)
            if (HzbhdBtServicePolicy.dialectOf(descriptor) != null) {
                AppLog.i("HzbhdBtService: route ${candidate.first}, descriptor matches ($descriptor).")
            } else {
                logOther(candidate.first, text, everyTime = true)
            }
        }
        lastRoutes = seen
        close()
        seen
    }

    /** Sends in order and stops at the first failure. Call [open] first and get null. */
    fun send(actions: List<DeviceAction>, undo: Boolean = false): Outcome = synchronized(lock) {
        val sent = ArrayList<DeviceAction>()
        val target = binder
        val wire = dialect
        if (onMainThread() || target == null || wire == null || target !== verified || blocked(undo)) {
            AppLog.w("HzbhdBtService: no verified service, nothing sent.")
            return Outcome(sent, if (blocked(undo)) Failure.UNSUPPORTED else Failure.NO_SERVICE)
        }
        for (action in actions) {
            if (!HzbhdBtServicePolicy.mayTransmit(action)) {
                AppLog.w("HzbhdBtService: refused to send ${action.name}.")
                return Outcome(sent, Failure.ACTION_FAILED)
            }
            val numbers = HzbhdBtServicePolicy.numbered(action)
            if (wire == Dialect.NUMBERS && numbers == null) {
                AppLog.i("HzbhdBtService: ${action.name} is not sent on IBtService.")
                continue
            }
            if (wire == Dialect.NUMBERS && action.name == HzbhdBtServicePolicy.SET_AA_DEVICE) {
                val before = readStatus(target, action.address)
                if (before != null && HzbhdBtServicePolicy.aaFlagSet(before)) {
                    // Already set by someone else: nothing to send, and nothing of ours to undo.
                    AppLog.i("HzbhdBtService: the Android Auto flag is already set for this phone (status $before).")
                    continue
                }
            }
            val reply = if (wire == Dialect.NAMES) {
                HzbhdBtServicePolicy.named(action).let { transact(target, it.name, it.address) }
            } else {
                transactNumbered(target, action.address, numbers!!.first, numbers.second)
            }
            val form = if (wire == Dialect.NAMES) "" else " (action ${numbers!!.first}, ${numbers.second})"
            AppLog.i("HzbhdBtService: ${action.name}$form ${HzbhdBtServicePolicy.mask(action.address)}: " +
                if (reply.ok) "done." else "${reply.exceptionClass}: ${reply.message}.")
            if (reply.ok && wire == Dialect.NUMBERS && action.name == HzbhdBtServicePolicy.SET_AA_DEVICE) {
                // The numbers come from an older build: proof is the unit's own flag, read back.
                val status = readStatus(target, action.address)
                if (status == null) {
                    AppLog.w("HzbhdBtService: could not read the Android Auto flag back; counting the action as sent.")
                    sent.add(action)
                    continue
                }
                if (HzbhdBtServicePolicy.aaFlagSet(status)) {
                    AppLog.i("HzbhdBtService: the unit set its Android Auto flag for this phone (status $status).")
                    sent.add(action)
                    continue
                }
                // Not added to sent: an undo with the same numbers would be another unknown action.
                AppLog.w("HzbhdBtService: the Android Auto flag is not set (status $status); this unit numbers actions otherwise.")
                unknownAction = true
                return Outcome(sent, Failure.UNSUPPORTED)
            }
            if (reply.ok) { sent.add(action); continue }
            if (HzbhdBtServicePolicy.isUnknownAction(reply.exceptionClass, reply.message)) {
                unknownAction = true
                return Outcome(sent, Failure.UNSUPPORTED)
            }
            return Outcome(sent, Failure.ACTION_FAILED)
        }
        Outcome(sent, null)
    }

    fun close() = synchronized(lock) {
        binder = null
        verified = null
        dialect = null
        val c = connection
        connection = null
        if (c != null) runCatching { appContext.unbindService(c) }
    }

    /** The explicit bind first, then the ServiceManager names, each as (route, binder). */
    private fun candidates(missing: MutableList<String>? = null): List<Pair<String, IBinder>> {
        val list = ArrayList<Pair<String, IBinder>>()
        bind()?.let { list.add("bindService" to it) }
        val names = (HzbhdBtServicePolicy.SERVICE_NAMES +
            BluetoothHelper.listBluetoothServices().filter { it.startsWith(HzbhdBtServicePolicy.SERVICE_NAME_PREFIX) }).distinct()
        for (name in names) {
            val found = BluetoothHelper.serviceBinder(name)
            if (found != null) list.add("ServiceManager $name" to found) else missing?.add(name)
        }
        return list
    }

    /** The descriptor, or the simple name of the exception when the read threw. */
    private fun readDescriptor(target: IBinder): Pair<String?, String?> = try {
        target.interfaceDescriptor to null
    } catch (e: Exception) {
        null to e.javaClass.simpleName
    }

    @Suppress("DEPRECATION")
    private fun readVendorBuild(): String = runCatching {
        val info = appContext.packageManager.getPackageInfo(HzbhdBtServicePolicy.PACKAGE, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        "${info.versionName} ($code), build ${Build.DISPLAY}"
    }.getOrDefault("version unknown, build ${Build.DISPLAY}")

    private fun bind(): IBinder? {
        val got = arrayOfNulls<IBinder>(1)
        val latch = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) { got[0] = service; latch.countDown() }
            override fun onServiceDisconnected(name: ComponentName?) { got[0] = null }
        }
        val intent = Intent(HzbhdBtServicePolicy.ACTION).setPackage(HzbhdBtServicePolicy.PACKAGE)
        val started = try { appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE) } catch (e: Exception) {
            AppLog.w("HzbhdBtService: bindService failed: ${e.message}")
            false
        }
        if (!started || !latch.await(BIND_WAIT_MS, TimeUnit.MILLISECONDS)) {
            AppLog.i("HzbhdBtService: bindService gave no binder (started=$started).")
            runCatching { appContext.unbindService(conn) }
            return null
        }
        connection = conn
        return got[0]
    }

    /** [readDescriptors] logs each route once per session, so a reporter's log names an unknown interface. */
    private fun logOther(route: String, descriptor: String?, everyTime: Boolean) {
        if (!logged.add("$route|$descriptor") && !everyTime) return
        AppLog.i("HzbhdBtService: $route has descriptor $descriptor, not the one we speak.")
    }

    private fun transact(target: IBinder, action: String, address: String): Reply {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(HzbhdBtServicePolicy.DESCRIPTOR)
            data.writeString(action)
            data.writeString(address)
            if (!target.transact(HzbhdBtServicePolicy.TRANSACTION_SEND_DEVICE_ACTION, data, reply, 0)) {
                Reply("android.os.RemoteException", "transact returned false")
            } else {
                reply.readException()
                Reply(null, null)
            }
        } catch (e: Exception) {
            Reply(e.javaClass.name, e.message)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** IBtService sendDeviceAction(String device, int action, int arg). */
    private fun transactNumbered(target: IBinder, address: String, action: Int, arg: Int): Reply = call(
        target, HzbhdBtServicePolicy.TRANSACTION_V2_SEND_DEVICE_ACTION,
        { it.writeInterfaceToken(HzbhdBtServicePolicy.DESCRIPTOR_V2); it.writeString(address); it.writeInt(action); it.writeInt(arg) },
    ) { }.first

    /** IBtService getDeviceStatus(String device), or null when the call failed. */
    private fun readStatus(target: IBinder, address: String): Int? = call(
        target, HzbhdBtServicePolicy.TRANSACTION_V2_GET_DEVICE_STATUS,
        { it.writeInterfaceToken(HzbhdBtServicePolicy.DESCRIPTOR_V2); it.writeString(address) },
    ) { it.readInt() }.second

    /** An IBtService call with no arguments that returns a String. */
    private fun readString(target: IBinder, code: Int): Pair<Reply, String?> = call(
        target, code, { it.writeInterfaceToken(HzbhdBtServicePolicy.DESCRIPTOR_V2) },
    ) { it.readString() }

    private fun <T> call(target: IBinder, code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): Pair<Reply, T?> {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            write(data)
            if (!target.transact(code, data, reply, 0)) {
                Reply("android.os.RemoteException", "transact returned false") to null
            } else {
                reply.readException()
                Reply(null, null) to read(reply)
            }
        } catch (e: Exception) {
            Reply(e.javaClass.name, e.message) to null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** A failed probe blocks everything. An unknown action blocks only a begin: an undo may still go. */
    private fun blocked(undo: Boolean) = probeFailed || (unknownAction && !undo)

    private fun onMainThread() = Looper.myLooper() == Looper.getMainLooper()

    private var verified: IBinder? = null

    /** Reports for the log; nothing reads them to decide. */
    @Volatile var lastRoutes: List<Pair<String, String>> = emptyList()
        private set
    @Volatile var vendorBuild: String = "not read"
        private set
    /** The dialect of the last verified binder; it outlives close() so the caller can pick the hold. */
    @Volatile var lastDialect: Dialect? = null
        private set

    companion object {
        private const val BIND_WAIT_MS = 3_000L

        // Both last until the process restarts.
        @Volatile private var probeFailed = false
        @Volatile private var unknownAction = false
        private val logged = java.util.Collections.synchronizedSet(HashSet<String>())
    }
}
