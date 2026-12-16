package com.andrerinas.openheadunit.connection.carplaynative.usb

import com.andrerinas.openheadunit.connection.carplaynative.NcmOpened
import com.andrerinas.openheadunit.utils.AppLog

/**
 * The iPhone USB link below API 21: the same steps as [AndroidIphoneUsb] and [AndroidNcm], on the raw descriptors
 * and a [UsbFsHandle] instead of `UsbConfiguration` objects. [control] is the connection's control transfer and
 * [closeConnection] closes it; [close] runs after the handle is closed.
 */
class LegacyIphoneLink(
    private val raw: ByteArray,
    private val handle: UsbFsHandle,
    private val control: (requestType: Int, request: Int, value: Int, index: Int, buffer: ByteArray?, length: Int, timeoutMs: Int) -> Int,
    private val closeConnection: () -> Unit,
    private val pause: (Long) -> Unit = Thread::sleep,
) {
    class Opened(val configuration: IphoneConfiguration.Configuration, val pipe: IphoneUsbPipe, val usbmuxEndpoints: Pair<Int, Int>)

    /** Sets the CarPlay configuration and claims usbmux. Every step that fails closes the handle and the connection. */
    fun open(): Opened {
        try {
            val configurations = UsbRawDescriptors.configurations(raw)
            val configuration = IphoneConfiguration.find(configurations)
                ?: throw IphoneUsbException.Protocol("the iPhone shows no CarPlay configuration")
            val set = handle.setConfiguration(configuration.id)
            if (set < 0) AppLog.w("CarPlayNative: libusb setConfiguration ${configuration.id} failed ($set); claiming anyway")
            val mux = IphoneConfiguration.usbmuxInterface(configuration) ?: throw IphoneUsbException.Protocol("no usbmux interface")
            val (out, input) = IphoneConfiguration.usbmuxEndpoints(mux) ?: throw IphoneUsbException.Protocol("no usbmux bulk pair")
            val claim = handle.claim(mux.id)
            if (claim < 0) throw IphoneUsbException.DeviceUnavailable("libusb could not claim the usbmux interface ($claim)")
            AppLog.i("CarPlayNative: usbmux claimed through libusb (configuration ${configuration.id}, ${IphoneConfiguration.describe(configuration)})")
            val restore = configurations.firstOrNull { it.id == AndroidIphoneUsb.DEFAULT_CONFIGURATION }?.id
            return Opened(configuration, Pipe(mux.id, out.address, input.address, restore), out.address to input.address)
        } catch (e: Exception) {
            closeAll()
            throw e as? IphoneUsbException ?: IphoneUsbException.DeviceUnavailable("the iPhone USB open failed (${e.javaClass.simpleName})", e)
        }
    }

    /** Claims the NCM functions of [configuration] as [AndroidNcm.open] does, without the notification reader. */
    fun openNcm(configuration: IphoneConfiguration.Configuration, clock: () -> Long): NcmOpened {
        val functions = IphoneConfiguration.ncmFunctions(configuration)
        if (functions.isEmpty()) throw IphoneUsbException.Protocol("the iPhone configuration has no NCM function")
        // The function with an interrupt endpoint carries CarPlay; see AndroidNcm.
        val targets = functions.filter { it.statusIn != null }.ifEmpty { functions }
        val links = ArrayList<Pair<Int, NcmUsbLink>>(targets.size)
        var hostMac: ByteArray? = null
        try {
            for (function in targets) {
                val claimed = ArrayList<Int>(2)
                try {
                    if (hostMac == null) hostMac = readHostMac(function.control.id)
                    claimOrThrow(function.control.id, "control")
                    claimed += function.control.id
                    if (function.data.id != function.control.id) {
                        claimOrThrow(function.data.id, "data")
                        claimed += function.data.id
                    }
                    handle.setAlternate(function.data.id, 0)
                    val sizeRc = negotiateNtbInputSize(function.control.id)
                    if (NcmDescriptors.retry(pause = pause) { handle.setAlternate(function.data.id, function.data.alternate) >= 0 } == null) {
                        throw IphoneUsbException.DeviceUnavailable("libusb could not select NCM data ${function.data.id}/${function.data.alternate}")
                    }
                    val filter = control(OUT_CLASS_INTERFACE, SET_ETHERNET_PACKET_FILTER, PACKET_FILTER_DEFAULT, function.control.id, null, 0, CONTROL_TIMEOUT_MS)
                    AppLog.i("CarPlayNative: NCM claimed through libusb (control ${function.control.id}, data ${function.data.id}/${function.data.alternate}, setSize=$sizeRc, filter=$filter)")
                    val pipe = NcmPipeOverHandle(function.bulkIn.address, function.bulkOut.address, claimed)
                    links += function.control.id to NcmUsbLink(pipe, function.bulkIn.maxPacketSize.takeIf { it > 0 } ?: DEFAULT_PACKET_SIZE, clock)
                } catch (e: Exception) {
                    claimed.asReversed().forEach { handle.release(it) }
                    if (targets.size == 1) throw e
                    AppLog.w("CarPlayNative: skipping NCM control ${function.control.id} (${e.message})")
                }
            }
            if (links.isEmpty()) throw IphoneUsbException.DeviceUnavailable("libusb could not claim any NCM interface")
            val link: EthernetLink = links.singleOrNull()?.second ?: MultiNcmEthernetLink(links)
            return NcmOpened(link, hostMac)
        } catch (e: Exception) {
            links.forEach { runCatching { it.second.close() } }
            throw e as? IphoneUsbException ?: IphoneUsbException.DeviceUnavailable("NCM open failed (${e.javaClass.simpleName})", e)
        }
    }

    private fun claimOrThrow(number: Int, what: String) {
        if (NcmDescriptors.retry(pause = pause) { handle.claim(number) >= 0 } == null) {
            throw IphoneUsbException.DeviceUnavailable("libusb could not claim NCM $what $number")
        }
    }

    /** Caps the iPhone's NTB size at what one read takes, as AndroidNcm does. Returns the SET result, 0 when none was sent. */
    private fun negotiateNtbInputSize(controlId: Int): Int {
        val params = ByteArray(NTB_PARAMETERS_LENGTH)
        if (control(IN_CLASS_INTERFACE, GET_NTB_PARAMETERS, 0, controlId, params, params.size, CONTROL_TIMEOUT_MS) < NTB_PARAMETERS_LENGTH) return 0
        val inMax = (params[4].toInt() and 0xff) or ((params[5].toInt() and 0xff) shl 8) or
            ((params[6].toInt() and 0xff) shl 16) or ((params[7].toInt() and 0xff) shl 24)
        if (inMax <= NcmUsbLink.READ_BYTES) return 0
        val size = ByteArray(8) { if (it < 4) (NcmUsbLink.READ_BYTES ushr (8 * it)).toByte() else 0 }
        val rc = control(OUT_CLASS_INTERFACE, SET_NTB_INPUT_SIZE, 0, controlId, size, 4, CONTROL_TIMEOUT_MS)
        return if (rc < 0) control(OUT_CLASS_INTERFACE, SET_NTB_INPUT_SIZE, 0, controlId, size, 8, CONTROL_TIMEOUT_MS) else rc
    }

    private fun readHostMac(controlId: Int): ByteArray? {
        val index = NcmDescriptors.macStringIndex(raw, controlId) ?: return null
        val buffer = ByteArray(256)
        val length = control(IN_STANDARD_DEVICE, GET_DESCRIPTOR, (NcmDescriptors.STRING_DESCRIPTOR_TYPE shl 8) or index, NcmDescriptors.ENGLISH_US, buffer, buffer.size, CONTROL_TIMEOUT_MS)
        return NcmDescriptors.parseMac(buffer, length)
    }

    private fun closeAll() {
        runCatching { handle.close() }
        runCatching { closeConnection() }
    }

    private inner class Pipe(private val mux: Int, private val out: Int, private val input: Int, private val restore: Int?) : IphoneUsbPipe {
        private val closed = java.util.concurrent.atomic.AtomicBoolean(false)

        override fun control(requestType: Int, request: Int, value: Int, index: Int, buffer: ByteArray, length: Int, timeoutMs: Int) =
            this@LegacyIphoneLink.control(requestType, request, value, index, buffer, length, timeoutMs)

        override fun write(buffer: ByteArray, length: Int, timeoutMs: Int) = handle.bulk(out, buffer, length, timeoutMs)

        override fun read(buffer: ByteArray, timeoutMs: Int) = handle.bulk(input, buffer, buffer.size, timeoutMs)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            handle.release(mux)
            // The iPhone charges and syncs in its own configuration, so the link puts it back.
            if (restore != null) handle.setConfiguration(restore)
            closeAll()
        }
    }

    private inner class NcmPipeOverHandle(private val bulkIn: Int, private val bulkOut: Int, private val claimed: List<Int>) : NcmPipe {
        private val closed = java.util.concurrent.atomic.AtomicBoolean(false)

        override fun read(buffer: ByteArray, timeoutMs: Int) = handle.bulk(bulkIn, buffer, minOf(buffer.size, NcmUsbLink.READ_BYTES), timeoutMs)

        override fun write(buffer: ByteArray, length: Int, timeoutMs: Int) = handle.bulk(bulkOut, buffer, length, timeoutMs)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            claimed.asReversed().forEach { handle.release(it) }
        }
    }

    private companion object {
        const val IN_STANDARD_DEVICE = 0x80
        const val IN_CLASS_INTERFACE = 0xA1
        const val OUT_CLASS_INTERFACE = 0x21
        const val GET_DESCRIPTOR = 0x06
        const val SET_ETHERNET_PACKET_FILTER = 0x43
        const val PACKET_FILTER_DEFAULT = 0x000E
        const val GET_NTB_PARAMETERS = 0x80
        const val SET_NTB_INPUT_SIZE = 0x86
        const val NTB_PARAMETERS_LENGTH = 28
        const val CONTROL_TIMEOUT_MS = 1000
        const val DEFAULT_PACKET_SIZE = 512
    }
}
