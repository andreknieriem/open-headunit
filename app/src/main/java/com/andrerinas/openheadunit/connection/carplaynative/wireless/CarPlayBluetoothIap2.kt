package com.andrerinas.openheadunit.connection.carplaynative.wireless

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import com.andrerinas.openheadunit.connection.carplaynative.usb.BlockingDuplexByteStream
import com.andrerinas.openheadunit.utils.AppLog
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bluetooth RFCOMM transport for Wireless CarPlay iAP2 handshakes.
 *
 * Registers Apple's iAP2 Accessory (`00000000-deca-fade-deca-deafdecacaff`) and CarPlay
 * (`ec884348-cd41-40a2-9727-575d50bf1fd3`) RFCOMM service records, and can also initiate an outbound
 * RFCOMM connection to a paired iPhone's iAP2 Device UUID (`00000000-deca-fade-deca-deafdecacafe`).
 *
 * Each accepted or initiated iAP2 socket is wrapped as a [BlockingDuplexByteStream] so it plugs
 * directly into the existing `Iap2Link` + `Iap2Control` + `Iap2Pump` pipeline.
 */
class CarPlayBluetoothIap2(
    private val adapter: BluetoothAdapter,
    private val isBusy: () -> Boolean = { false },
    private val onIap2Connected: (BluetoothDevice, BlockingDuplexByteStream) -> Unit,
) : Closeable {

    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    @Volatile private var iap2Server: BluetoothServerSocket? = null
    @Volatile private var carPlayServer: BluetoothServerSocket? = null
    @Volatile private var activeIap2Socket: BluetoothSocket? = null
    private val carPlayChannelSockets = ArrayList<BluetoothSocket>()

    val isIap2Connected: Boolean
        get() = activeIap2Socket?.isConnected == true

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (closed.get() || !running.compareAndSet(false, true)) return false
        val enabled = try { adapter.isEnabled } catch (_: SecurityException) { false }
        if (!enabled) {
            AppLog.i("CarPlayWireless: Bluetooth adapter is off; waiting for Bluetooth")
            running.set(false)
            return false
        }
        return try {
            val iap2 = adapter.listenUsingRfcommWithServiceRecord("iAP2Link", UUID_IAP2_ACCESSORY)
            val cp = adapter.listenUsingRfcommWithServiceRecord("CarPlay", UUID_CARPLAY_SERVICE)
            iap2Server = iap2
            carPlayServer = cp
            Thread({ acceptLoop(iap2, isIap2 = true) }, "carplay-bt-iap2").apply { isDaemon = true; start() }
            Thread({ acceptLoop(cp, isIap2 = false) }, "carplay-bt-ctrl").apply { isDaemon = true; start() }
            AppLog.i("CarPlayWireless: Bluetooth iAP2 and CarPlay RFCOMM services registered")
            true
        } catch (e: Exception) {
            AppLog.w("CarPlayWireless: failed to register Bluetooth RFCOMM services (${e.javaClass.simpleName}: ${e.message})")
            close()
            false
        }
    }

    /** Actively initiates an outbound RFCOMM iAP2 connection to a paired iPhone. Blocking: call off main thread. */
    @SuppressLint("MissingPermission")
    fun connectTo(device: BluetoothDevice): Boolean {
        if (closed.get() || isIap2Connected) return isIap2Connected
        var sock: BluetoothSocket? = null
        return try {
            AppLog.i("CarPlayWireless: initiating Bluetooth iAP2 to ${device.address}")
            runCatching { adapter.cancelDiscovery() }
            sock = device.createRfcommSocketToServiceRecord(UUID_IAP2_DEVICE)
            sock.connect()
            AppLog.i("CarPlayWireless: Bluetooth iAP2 connected to ${device.address}")
            handOffIap2(sock)
            true
        } catch (e: Exception) {
            AppLog.w("CarPlayWireless: Bluetooth iAP2 connect to ${device.address} failed (${e.message})")
            runCatching { sock?.close() }
            false
        }
    }

    /** Drops the current active Bluetooth iAP2 link (e.g. once Wi-Fi AirPlay is up). */
    fun dropActiveLink() {
        val sock = synchronized(this) { activeIap2Socket.also { activeIap2Socket = null } }
        if (sock != null) runCatching { sock.close() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        running.set(false)
        runCatching { iap2Server?.close() }
        iap2Server = null
        runCatching { carPlayServer?.close() }
        carPlayServer = null
        dropActiveLink()
        synchronized(carPlayChannelSockets) {
            carPlayChannelSockets.forEach { runCatching { it.close() } }
            carPlayChannelSockets.clear()
        }
    }

    @SuppressLint("MissingPermission")
    private fun acceptLoop(server: BluetoothServerSocket, isIap2: Boolean) {
        while (running.get()) {
            val sock = try {
                server.accept()
            } catch (e: IOException) {
                if (running.get()) AppLog.w("CarPlayWireless: BT accept ended (${e.message})")
                return
            }
            val remote = sock.remoteDevice
            if (isBusy()) {
                AppLog.i("CarPlayWireless: BT ${remote?.address} refused (CarPlay session already active)")
                runCatching { sock.close() }
                continue
            }
            if (isIap2) {
                AppLog.i("CarPlayWireless: BT iAP2 accepted from ${remote?.address}")
                handOffIap2(sock)
            } else {
                AppLog.i("CarPlayWireless: BT CarPlay channel accepted from ${remote?.address}")
                synchronized(carPlayChannelSockets) { carPlayChannelSockets += sock }
            }
        }
    }

    private fun handOffIap2(sock: BluetoothSocket) {
        synchronized(this) {
            activeIap2Socket?.let { runCatching { it.close() } }
            activeIap2Socket = sock
        }
        val stream = BluetoothDuplexStream(sock)
        onIap2Connected(sock.remoteDevice, stream)
    }

    /** Wraps a [BluetoothSocket] in [BlockingDuplexByteStream] so [com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Pump] can drive it. */
    private class BluetoothDuplexStream(private val socket: BluetoothSocket) : BlockingDuplexByteStream {
        private val closed = AtomicBoolean(false)
        private val rxQueue = LinkedBlockingQueue<ByteArray>(64)
        private val reader = Thread({ readLoop() }, "carplay-bt-iap2-rx").apply { isDaemon = true; start() }

        private fun readLoop() {
            val buf = ByteArray(1024)
            try {
                val input = socket.inputStream
                while (!closed.get()) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) rxQueue.put(buf.copyOf(n))
                }
            } catch (_: IOException) {
                // Socket closed
            } catch (_: InterruptedException) {
                // Closed
            } finally {
                closed.set(true)
            }
        }

        override fun send(bytes: ByteArray) {
            if (closed.get()) throw IOException("Bluetooth iAP2 stream closed")
            socket.outputStream.write(bytes)
            socket.outputStream.flush()
        }

        override fun recv(maxBytes: Int, timeoutMs: Long): ByteArray? {
            if (closed.get() && rxQueue.isEmpty()) return null
            return try {
                rxQueue.poll(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                null
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { socket.close() }
            reader.interrupt()
        }
    }

    companion object {
        /** Apple iAP2 Accessory RFCOMM UUID (head unit listens on this). */
        val UUID_IAP2_ACCESSORY: UUID = UUID.fromString("00000000-deca-fade-deca-deafdecacaff")

        /** Apple iAP2 Device RFCOMM UUID (iPhone listens on this). */
        val UUID_IAP2_DEVICE: UUID = UUID.fromString("00000000-deca-fade-deca-deafdecacafe")

        /** Apple Wireless CarPlay Bluetooth RFCOMM service UUID. */
        val UUID_CARPLAY_SERVICE: UUID = UUID.fromString("ec884348-cd41-40a2-9727-575d50bf1fd3")
    }
}
