package com.andrerinas.openheadunit.connection.carplaynative.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.os.Build
import androidx.annotation.RequiresApi
import com.andrerinas.openheadunit.utils.AppLog
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * The Android side of the NCM link: claims all CDC NCM control and data interfaces on the connection the usbmux link opened,
 * selects data alternate 1, enables the Ethernet packet filter and reads our host MAC. When an iPhone exposes two NCM
 * functions (e.g. Tethering on 3/4 and CarPlay on 5/6), both are opened and the first one to deliver frames becomes active.
 */
@RequiresApi(Build.VERSION_CODES.LOLLIPOP)
object AndroidNcm {
    class Opened(val link: EthernetLink, val hostMac: ByteArray?)

    fun open(usb: AndroidIphoneUsb.Opened, clock: () -> Long): Opened {
        val functions = IphoneConfiguration.ncmFunctions(usb.configuration)
        if (functions.isEmpty()) throw IphoneUsbException.Protocol("the iPhone configuration has no NCM function")
        // The model came from the descriptors; a live device that no longer matches them is a protocol fault.
        val configuration = (0 until usb.device.configurationCount).map(usb.device::getConfiguration).firstOrNull { it.id == usb.configuration.id }
            ?: throw IphoneUsbException.Protocol("the iPhone has no configuration ${usb.configuration.id} now")
        val interfaces = (0 until configuration.interfaceCount).map(configuration::getInterface)
        fun find(model: IphoneConfiguration.Interface): UsbInterface = interfaces.firstOrNull { it.id == model.id && it.alternateSetting == model.alternate }
            ?: throw IphoneUsbException.Protocol("the iPhone configuration has no NCM interface ${model.id}/${model.alternate} now")

        val connection = usb.connection
        val interruptFunctions = functions.filter { fn ->
            val ctrl = find(fn.control)
            (0 until ctrl.endpointCount).any { idx ->
                val ep = ctrl.getEndpoint(idx)
                ep.type == UsbConstants.USB_ENDPOINT_XFER_INT && ep.direction == UsbConstants.USB_DIR_IN
            }
        }
        // On modern iOS, the CDC-NCM function WITH an interrupt endpoint is the CarPlay USB Ethernet interface (en2),
        // whereas the second interrupt-less NCM function is anpi0 (Apple Network Peer Interface, ignored by airplayd).
        val targetFunctions = interruptFunctions.ifEmpty { functions }
        val openedLinks = ArrayList<Pair<Int, NcmUsbLink>>(targetFunctions.size)
        var hostMac: ByteArray? = null
        try {
            for (function in targetFunctions) {
                val control = find(function.control)
                val data = find(function.data)
                val dataAlt0 = interfaces.firstOrNull { it.id == function.data.id && it.alternateSetting == 0 }
                val bulkIn = endpoint(data, function.bulkIn.address)
                val bulkOut = endpoint(data, function.bulkOut.address)
                val interruptIn = (0 until control.endpointCount)
                    .map(control::getEndpoint)
                    .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_INT && it.direction == UsbConstants.USB_DIR_IN }
                val claimed = ArrayList<UsbInterface>(2)
                try {
                    val mac = readHostMac(connection, function.control.id)
                    if (mac != null && hostMac == null) {
                        hostMac = mac
                    }
                    if (NcmDescriptors.retry(pause = Thread::sleep) { connection.claimInterface(control, true) } == null) {
                        throw IphoneUsbException.DeviceUnavailable("Android could not claim NCM control ${control.id}")
                    }
                    claimed.add(control)
                    if (data.id != control.id) {
                        if (NcmDescriptors.retry(pause = Thread::sleep) { connection.claimInterface(data, true) } == null) {
                            throw IphoneUsbException.DeviceUnavailable("Android could not claim NCM data ${data.id}")
                        }
                        claimed.add(data)
                    }
                    if (dataAlt0 != null) runCatching { connection.setInterface(dataAlt0) }
                    val ntbParams = ByteArray(28)
                    val ntbLen = connection.controlTransfer(
                        UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_CLASS or USB_RECIP_INTERFACE,
                        NCM_GET_NTB_PARAMETERS, 0, control.id, ntbParams, ntbParams.size, CONTROL_TIMEOUT_MS,
                    )
                    var ntbInMax = -1
                    var setSizeRc = 0
                    if (ntbLen >= 28) {
                        ntbInMax = (ntbParams[4].toInt() and 0xff) or ((ntbParams[5].toInt() and 0xff) shl 8) or
                            ((ntbParams[6].toInt() and 0xff) shl 16) or ((ntbParams[7].toInt() and 0xff) shl 24)
                        if (ntbInMax > NcmUsbLink.READ_BYTES) {
                            val sizeBuf8 = byteArrayOf(
                                (NcmUsbLink.READ_BYTES and 0xff).toByte(),
                                ((NcmUsbLink.READ_BYTES ushr 8) and 0xff).toByte(),
                                ((NcmUsbLink.READ_BYTES ushr 16) and 0xff).toByte(),
                                ((NcmUsbLink.READ_BYTES ushr 24) and 0xff).toByte(),
                                0, 0, 0, 0,
                            )
                            setSizeRc = connection.controlTransfer(
                                UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_CLASS or USB_RECIP_INTERFACE,
                                NCM_SET_NTB_INPUT_SIZE, 0, control.id, sizeBuf8, 4, CONTROL_TIMEOUT_MS,
                            )
                            if (setSizeRc < 0) {
                                setSizeRc = connection.controlTransfer(
                                    UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_CLASS or USB_RECIP_INTERFACE,
                                    NCM_SET_NTB_INPUT_SIZE, 0, control.id, sizeBuf8, 8, CONTROL_TIMEOUT_MS,
                                )
                            }
                        }
                    }
                    if (NcmDescriptors.retry(pause = Thread::sleep) { connection.setInterface(data) } == null) {
                        throw IphoneUsbException.DeviceUnavailable("Android could not select NCM data ${data.id}/${data.alternateSetting}")
                    }
                    val filterRc = connection.controlTransfer(
                        UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_CLASS or USB_RECIP_INTERFACE,
                        NCM_SET_ETHERNET_PACKET_FILTER, NCM_PACKET_FILTER_DEFAULT, control.id, null, 0, CONTROL_TIMEOUT_MS,
                    )
                    AppLog.i(
                        "CarPlayNative: NCM claimed (control ${control.id}, data ${data.id}/${data.alternateSetting}, " +
                            "ntb=$ntbLen, ntbInMax=$ntbInMax, setSize=$setSizeRc, filter=$filterRc, intEp=${interruptIn?.address ?: -1})",
                    )
                    val pipe = Pipe(connection, bulkIn, bulkOut, interruptIn, control.id, claimed)
                    val link = NcmUsbLink(pipe, bulkIn.maxPacketSize.takeIf { it > 0 } ?: DEFAULT_PACKET_SIZE, clock)
                    openedLinks += control.id to link
                } catch (e: Exception) {
                    claimed.asReversed().forEach { runCatching { connection.releaseInterface(it) } }
                    if (targetFunctions.size == 1) throw e
                    AppLog.w("CarPlayNative: skipping NCM control ${control.id} (${e.message})")
                }
            }
            if (openedLinks.isEmpty()) throw IphoneUsbException.DeviceUnavailable("Android could not claim any NCM interface")
            AppLog.i("CarPlayNative: NCM host MAC ${if (hostMac != null) "read from the descriptor" else "not in the descriptor"}")
            val link: EthernetLink = if (openedLinks.size == 1) {
                openedLinks.single().second
            } else {
                MultiNcmEthernetLink(openedLinks)
            }
            return Opened(link, hostMac)
        } catch (e: Exception) {
            openedLinks.forEach { runCatching { it.second.close() } }
            throw e as? IphoneUsbException ?: IphoneUsbException.DeviceUnavailable("NCM open failed (${e.javaClass.simpleName})", e)
        }
    }

    /** Multiplexes multiple CDC-NCM functions (e.g. 3/4 and 5/6) and locks outbound sends onto whichever one carries CarPlay frames. */
    private class MultiNcmEthernetLink(private val links: List<Pair<Int, NcmUsbLink>>) : EthernetLink {
        private val closed = AtomicBoolean(false)
        private val queue = LinkedBlockingQueue<ByteArray>(256)
        private val active = AtomicReference<NcmUsbLink>(links.last().second)
        private val activeLogged = AtomicBoolean(false)
        private val readers = links.map { (controlId, link) ->
            Thread({
                while (!closed.get()) {
                    val frame = try { link.recv(200) } catch (_: Exception) { break } ?: continue
                    active.set(link)
                    if (activeLogged.compareAndSet(false, true)) {
                        AppLog.i("CarPlayNative: active NCM traffic on control interface $controlId")
                    }
                    if (!queue.offer(frame)) {
                        queue.poll()
                        queue.offer(frame)
                    }
                }
            }, "carplay-ncm-rx-$controlId").apply { isDaemon = true; start() }
        }

        override fun recv(timeoutMs: Long): ByteArray? =
            if (closed.get()) null else try { queue.poll(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null }

        override fun send(frame: ByteArray, timeoutMs: Int): Boolean =
            if (closed.get()) false else active.get().send(frame, timeoutMs)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            links.forEach { runCatching { it.second.close() } }
            readers.forEach { runCatching { it.interrupt() } }
        }
    }

    private fun endpoint(usbInterface: UsbInterface, address: Int): UsbEndpoint =
        (0 until usbInterface.endpointCount).map(usbInterface::getEndpoint).firstOrNull { it.address == address }
            ?: throw IphoneUsbException.Protocol("the NCM data interface has no endpoint 0x${address.toString(16)} now")

    private fun readHostMac(connection: UsbDeviceConnection, controlInterfaceId: Int): ByteArray? {
        val index = connection.rawDescriptors?.let { NcmDescriptors.macStringIndex(it, controlInterfaceId) } ?: return null
        val buffer = ByteArray(256)
        val length = connection.controlTransfer(
            UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_STANDARD, GET_DESCRIPTOR,
            (NcmDescriptors.STRING_DESCRIPTOR_TYPE shl 8) or index, NcmDescriptors.ENGLISH_US, buffer, buffer.size, CONTROL_TIMEOUT_MS,
        )
        return NcmDescriptors.parseMac(buffer, length)
    }

    private class Pipe(
        private val connection: UsbDeviceConnection,
        private val bulkIn: UsbEndpoint,
        private val bulkOut: UsbEndpoint,
        private val interruptIn: UsbEndpoint?,
        private val controlId: Int,
        private val claimed: List<UsbInterface>,
    ) : NcmPipe {
        private val closed = AtomicBoolean(false)
        private val interruptThread = interruptIn?.let { ep ->
            Thread({
                val buf = ByteArray(maxOf(ep.maxPacketSize, 64))
                while (!closed.get()) {
                    val n = connection.bulkTransfer(ep, buf, buf.size, 500)
                    if (n >= 8) {
                        val notif = buf[1].toInt() and 0xff
                        val value = (buf[2].toInt() and 0xff) or ((buf[3].toInt() and 0xff) shl 8)
                        when (notif) {
                            0x00 -> AppLog.i("CarPlayNative: NCM $controlId link ${if (value != 0) "connected" else "disconnected"}")
                            0x2A -> if (n >= 16) {
                                val speed = ((buf[8].toLong() and 0xff) or ((buf[9].toLong() and 0xff) shl 8) or
                                    ((buf[10].toLong() and 0xff) shl 16) or ((buf[11].toLong() and 0xff) shl 24)) / 1_000_000L
                                AppLog.i("CarPlayNative: NCM $controlId link speed $speed Mbit/s")
                            }
                            else -> AppLog.d("CarPlayNative: NCM $controlId notification 0x${notif.toString(16)}")
                        }
                    }
                }
            }, "carplay-ncm-int-$controlId").apply { isDaemon = true; start() }
        }

        override fun read(buffer: ByteArray, timeoutMs: Int) = connection.bulkTransfer(bulkIn, buffer, minOf(buffer.size, NcmUsbLink.READ_BYTES), timeoutMs)

        override fun write(buffer: ByteArray, length: Int, timeoutMs: Int) = connection.bulkTransfer(bulkOut, buffer, length, timeoutMs)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            interruptThread?.interrupt()
            claimed.asReversed().forEach { runCatching { connection.releaseInterface(it) } }
        }
    }

    private const val GET_DESCRIPTOR = 0x06
    private const val USB_RECIP_INTERFACE = 0x01
    private const val NCM_SET_ETHERNET_PACKET_FILTER = 0x43
    private const val NCM_PACKET_FILTER_DEFAULT = 0x000E // DIRECTED | BROADCAST | ALL_MULTICAST
    private const val NCM_GET_NTB_PARAMETERS = 0x80
    private const val NCM_SET_NTB_INPUT_SIZE = 0x86
    private const val CONTROL_TIMEOUT_MS = 1000
    private const val DEFAULT_PACKET_SIZE = 512
}
