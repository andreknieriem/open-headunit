package com.andrerinas.openheadunit.decoder.audio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.content.PermissionChecker
import com.andrerinas.openheadunit.utils.AppLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One hands-free link opened by voice recognition: Android can use it even while another app owns
 * the audio mode. Never call [open] on the main thread: it waits for a callback that arrives there.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("MissingPermission")
internal class MicVoiceLink(private val context: Context) {
    private val lock = Any()
    private var adapter: BluetoothAdapter? = null
    private var proxy: BluetoothHeadset? = null
    private var device: BluetoothDevice? = null
    private var retired = false
    private var started = false
    private val openedMs = SystemClock.elapsedRealtime()

    /** Takes the profile proxy and picks a headset. Null when ready, else why not. */
    fun open(preferred: MicInputDevicePolicy.Device?): String? = attempt {
        if (PermissionChecker.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
            PermissionChecker.PERMISSION_GRANTED) return "no BLUETOOTH_CONNECT permission"
        val bluetooth = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return "no Bluetooth adapter"
        adapter = bluetooth
        val ready = CountDownLatch(1)
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, service: BluetoothProfile) {
                val late = synchronized(lock) {
                    if (!retired) proxy = service as BluetoothHeadset
                    retired
                }
                if (late) close(bluetooth, service)
                ready.countDown()
            }
            override fun onServiceDisconnected(profile: Int) {}
        }
        if (!bluetooth.getProfileProxy(context.applicationContext ?: context, listener, BluetoothProfile.HEADSET) ||
            !ready.await(PROXY_WAIT_MS, TimeUnit.MILLISECONDS)) return "no headset profile proxy"
        val connected = synchronized(lock) { proxy }?.connectedDevices.orEmpty()
        val index = MicInputDevicePolicy.pickHeadset(
            preferred,
            connected.map { it.address.orEmpty() to runCatching { it.name }.getOrNull().orEmpty() },
        ) ?: return "no connected headset"
        device = connected[index]
        null
    }

    /** Null when the link was asked for and is ours to stop, else why not. */
    fun start(): String? = attempt {
        val accepted = synchronized(lock) { proxy }!!.startVoiceRecognition(device)
        started = accepted
        AppLog.i("MicRecorder: voice recognition link: start=$accepted after ${SystemClock.elapsedRealtime() - openedMs}ms")
        if (accepted) null else "start refused"
    }

    /** Stops what we started, once, then closes the proxy. A proxy that arrives later closes itself. */
    fun release() {
        val headset = synchronized(lock) {
            retired = true
            proxy.also { proxy = null }
        } ?: return
        if (started) {
            started = false
            val stopped = runCatching { headset.stopVoiceRecognition(device) }.getOrDefault(false)
            AppLog.i("MicRecorder: voice recognition link: stop=$stopped")
        }
        adapter?.let { close(it, headset) }
    }

    private fun close(bluetooth: BluetoothAdapter, profile: BluetoothProfile) {
        runCatching { bluetooth.closeProfileProxy(BluetoothProfile.HEADSET, profile) }
    }

    // The class name only: a Bluetooth exception message can carry the device address.
    private inline fun attempt(block: () -> String?): String? =
        try { block() } catch (e: Exception) { "error ${e.javaClass.simpleName}" }

    private companion object {
        const val PROXY_WAIT_MS = 500L
    }
}
