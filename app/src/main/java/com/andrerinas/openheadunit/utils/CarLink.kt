package com.andrerinas.openheadunit.utils

import android.content.Context
import android.os.SystemClock
import com.andrerinas.openheadunit.aap.CarLinkPolicy
import com.andrerinas.openheadunit.aap.VehicleTypePolicy

/**
 * The Android half of [CarLinkPolicy]: reads the car's Bluetooth, remembers when it was last
 * there, and remembers what the live session announced so a late link can be told from an early one.
 */
object CarLink {

    // Runtime state, not a setting: kept out of the settings file so backup and reset leave it alone.
    private const val PREFS = "car_link"
    private const val KEY_SEEN = "car-link-seen"

    /** What the live session announced; null between sessions. */
    @Volatile
    private var announced: Int? = null

    /** At service discovery: the type this session goes out as. */
    fun typeForSession(context: Context, settings: Settings): Int {
        val read = read(context, settings, knownUp = null)
        announced = read.type
        AppLog.i("CarLink: this session is a ${name(read.type)} - ${read.why}")
        return read.type
    }

    /** A session ended or a new one is on its way: nothing is announced any more. */
    fun onSessionEnded() {
        announced = null
    }

    /**
     * A Bluetooth link came or went. Remembers the car's, and answers whether the live session
     * has to be started again because it went out as something else.
     */
    fun onAclEvent(context: Context, settings: Settings, mac: String?, connected: Boolean): Boolean {
        if (mac == null || settings.carBluetoothDeviceMacs.none { it.equals(mac, ignoreCase = true) }) return false
        noteSeen(context)
        if (!connected) return false
        return CarLinkPolicy.restartsSession(announced, read(context, settings, knownUp = true).type)
    }

    /** After the settings changed: whether the live session no longer says what it should. */
    fun sessionNeedsRestart(context: Context, settings: Settings): Boolean =
        CarLinkPolicy.restartsSession(announced, read(context, settings, knownUp = null).type)

    fun name(type: Int): String = when (type) {
        VehicleTypePolicy.MOTORCYCLE -> "motorcycle"
        VehicleTypePolicy.TRUCK -> "truck"
        else -> "car"
    }

    private class Read(val type: Int, val why: String)

    /** @param knownUp true when the caller has just been told the link is up. */
    private fun read(context: Context, settings: Settings, knownUp: Boolean?): Read {
        val picked = settings.vehicleType
        val mic = settings.useHeadUnitMicrophone
        val macs = settings.carBluetoothDeviceMacs
        if (macs.isEmpty()) {
            return Read(VehicleTypePolicy.vehicleType(picked, mic), "the type picked in settings; no car Bluetooth is named")
        }
        val up = knownUp ?: isUp(context, macs)
        if (up == true) noteSeen(context)
        val since = sinceSeen(context)
        val car = CarLinkPolicy.isCar(named = true, up = up, sinceSeenMs = since)
        val type = VehicleTypePolicy.vehicleType(CarLinkPolicy.vehicleType(picked, car), mic)
        val why = when {
            !mic && type != CarLinkPolicy.vehicleType(picked, car) -> "the head unit microphone is off"
            up == true -> "the car's Bluetooth is connected"
            car -> "the car's Bluetooth was connected ${(since ?: 0) / 1000}s ago"
            up == null -> "the car's Bluetooth could not be read, so the type picked in settings stands"
            else -> "the car's Bluetooth is not connected, so the type picked in settings stands"
        }
        return Read(type, why)
    }

    /** True when one of them is connected, false when none is, null when it cannot be read. */
    private fun isUp(context: Context, macs: Set<String>): Boolean? = try {
        val adapter = BluetoothHelper.getBluetoothAdapter(context)
        when {
            adapter == null -> null
            !adapter.isEnabled -> false
            else -> {
                val states = macs.map { BluetoothHelper.deviceConnectionState(adapter.getRemoteDevice(it)) }
                when {
                    states.any { it == true } -> true
                    states.all { it == null } -> null
                    else -> false
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun noteSeen(context: Context) {
        prefs(context).edit().putLong(KEY_SEEN, SystemClock.elapsedRealtime()).apply()
    }

    /** Null when the car was never seen. Negative after a reboot, which the policy reads as long ago. */
    private fun sinceSeen(context: Context): Long? {
        val at = prefs(context).getLong(KEY_SEEN, -1L)
        return if (at < 0) null else SystemClock.elapsedRealtime() - at
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
