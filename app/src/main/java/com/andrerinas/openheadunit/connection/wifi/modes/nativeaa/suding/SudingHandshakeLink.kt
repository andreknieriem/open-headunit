package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding

import android.net.LocalSocket
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HandshakeLink
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctLocalSocket
import com.andrerinas.openheadunit.utils.ExternalBtPolicy
import java.io.InputStream
import java.io.OutputStream

/**
 * A [HandshakeLink] backed by an attached Android [LocalSocket] to Suding's
 * `/dev/socket/goc_rfcom`.
 *
 * Once the 12-byte uppercase hex phone MAC preamble has been written and matched against
 * `sdsdk816`'s active Android Auto RFCOMM peer, the Unix stream socket carries raw, unframed
 * Android Auto WiFi Projection Protocol frames directly to and from the phone's RFCOMM channel.
 */
class SudingHandshakeLink(
    private val socket: LocalSocket,
    override val peerName: String?,
    override val peerAddress: String?,
    override val radioLabel: String =
        "Suding external Bluetooth module (${ExternalBtPolicy.SUDING_RFCOMM_SOCKET})"
) : HandshakeLink {

    override val input: InputStream by lazy { socket.inputStream }
    override val output: OutputStream by lazy { socket.outputStream }

    /** Phone is bonded to the external CSR/Suding module, not to `android.bluetooth`. */
    override val persistPeerForAutoStart: Boolean = false

    /** Only constructed after `/dev/rf_serial` reported `AA`, so the phone is known to be there. */
    override val peerReportedPresent: Boolean = true

    /** The phone's AA RFCOMM channel is already open before we attach and send Type 4. */
    override val retransmitsWhileSilent: Boolean = false

    override fun close() {
        HctLocalSocket.close(socket)
    }
}
