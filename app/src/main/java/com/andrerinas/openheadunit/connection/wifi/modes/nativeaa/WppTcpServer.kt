package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import android.content.Context
import android.os.SystemClock
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStability
import com.andrerinas.openheadunit.aap.protocol.proto.Wireless
import com.andrerinas.openheadunit.connection.wifi.direct.WifiBandCapability
import com.andrerinas.openheadunit.ssl.SslContextFactory
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ConnectionIssue
import com.andrerinas.openheadunit.utils.ConnectionIssues
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * The WiFi Projection Protocol over TCP, with this head unit answering the phone's dial.
 *
 * From Android Auto 17.4 the phone can run the handshake over TCP instead of Bluetooth RFCOMM. It
 * learns where to dial from the endpoint we put in our WifiVersionRequest, stores it against our
 * Bluetooth address, and on later connections dials it directly. That is what makes a reconnect
 * work without the phone ever opening our RFCOMM channel again, and it is the only route open to
 * a unit whose Bluetooth adapter the phone cannot reach.
 *
 * We accept the connection but not the TLS server role: the phone dials us and then answers in
 * server mode with client authentication required, exactly as it does on 5288. So this is the same
 * side of TLS we play in AAP, with the same certificate, and [WppTcpTls] is where that is decided.
 *
 * The exchange itself is [WppHandshakeSession]'s, unchanged: a second transport under the same
 * state machine, not a second protocol.
 */
class WppTcpServer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val callbacks: Callbacks,
    private val createServerSocket: () -> ServerSocket = { ServerSocket() },
    private val createTlsFactory: () -> SSLSocketFactory = { SslContextFactory.create(context).socketFactory },
    private val elapsedRealtime: () -> Long = { SystemClock.elapsedRealtime() },
    /**
     * The channel this unit can name. Injected so the exchange's contract tests can describe a unit
     * that can name one, which no test Context can: [WifiBandCapability] reads a live group and a
     * live station, and neither exists behind a mock.
     */
    private val resolveChannel: () -> WppSessionChannel = {
        WppSessionChannelPolicy.resolve(
            groupFrequencyMhz = WifiBandCapability.sessionFrequencyMhz(),
            stationFrequencyMhz = WifiBandCapability.stationFrequencyMhz(context),
            associated = WifiBandCapability.stationAssociated(context),
        )
    },
) {

    /** What the server needs from its owner, so it does not have to reach into the manager. */
    interface Callbacks {
        /** This head unit's credentials, or null while they are still resolving. */
        fun credentials(): NativeNetworkCredentials?

        /** Which access point we are running, deciding the credentials' access-point type. */
        fun strategy(): NativeStrategy

        /** Our identity, built once by the owner so both transports announce the same thing. */
        fun carInfo(): Wireless.WppCarInfo

        /**
         * Whether the Bluetooth handshake could take this phone instead, right now. A dial is only
         * turned away with a rejection where there is a route left for the phone to fall back to.
         */
        fun canRunRfcomm(): Boolean

        /** True once the projection session has landed, which ends the handshake. */
        fun projectionSessionUp(): Boolean

        /**
         * The AAP projection address and port (5288) to put in Type 1 for [network], the network
         * this exchange already chose. Not the WPP endpoint (5299) Type 4 carries.
         */
        fun projectionEndpoint(network: NativeNetworkCredentials): Pair<String, Int>?

        /**
         * A dial was turned away. The owner tracks it, because what disproves the record is a
         * Bluetooth handshake landing without one, which only the owner sees.
         */
        fun noteDialRefused()

        /** The network being retired when the group on the air is one, so a rejection there is expected. */
        fun retiringNetworkName(): String?

        /** A rejection went out on the retiring network, which is what retires it. */
        fun noteEndpointRetired()

        /** An endpoint went out on a served dial, so the phone now stores this network. */
        fun noteEndpointAdvertised(credentials: NativeNetworkCredentials)

        /** True in "Always" and AUTO: an exchange sends Type 1 only for a phone the gate lets in. */
        fun gatesOnPick(): Boolean = false

        /** Whether the phone at [peerIp] with Bluetooth address [btAddress] may proceed now; [firstAsk] is the exchange's first ask. */
        fun admitsPhone(btAddress: String?, peerIp: String?, firstAsk: Boolean = true): Boolean = true
    }

    companion object {
        /**
         * The port we listen on. Distinct from 5288, which carries the projection session itself,
         * and from 5277, which is Android Auto's own head unit server that mode 1 dials outward.
         * Nothing on the phone constrains this value; it dials whatever we advertise.
         */
        const val PORT = 5299

        /** Bounded, because the port frees itself in seconds or the previous server is still up. */
        private const val BIND_ATTEMPTS = 3
        private const val BIND_RETRY_DELAY_MS = 700L

        /** How long the TLS handshake gets before we drop the socket. */
        private const val TLS_HANDSHAKE_TIMEOUT_MS = 15_000

        /** How often the exchange services its timers. Matches the Bluetooth path. */
        private const val TICK_MS = 250L

        /**
         * The phone's answer when no channel in our version request is one it can use.
         *
         * Kept next to the loop that sees it rather than in [WppStatus], which names codes for
         * logging; this one changes what the unit advertises.
         */
        private const val NO_SUPPORTED_WIFI_CHANNELS = -8

        /**
         * How long to wait for this head unit's own credentials before giving up.
         *
         * The session leaves AWAIT_CREDENTIALS with no deadline of its own, on the understanding
         * that the caller bounds it. Without this a phone that dialled in before the network came
         * up would hold the loop open for the life of the server.
         */
        private const val CREDENTIALS_WAIT_MS = 30_000L

        private const val MAX_CONTROL_PEERS = 4
        private const val INBOUND_QUEUE_CAPACITY = 16
    }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptJob: Job? = null
    @Volatile private var running = false
    @Volatile private var runGeneration = 0L
    // Reserve before TLS: repeated dials must not create parallel handshakes for one phone.
    private val connections = mutableMapOf<InetAddress, Socket>()

    /**
     * The port we are actually listening on, or null when we are not.
     *
     * The Bluetooth path reads this before advertising an endpoint. Advertising a port nothing
     * answers is worse than advertising none: the phone stores it and dials it on the next
     * connection instead of running the Bluetooth handshake again.
     */
    val listeningPort: Int?
        get() = if (running) serverSocket?.localPort?.takeIf { it > 0 } else null

    @Synchronized fun start() {
        if (running || !scope.isActive) return
        val generation = ++runGeneration
        running = true
        acceptJob = scope.launch(Dispatchers.IO + CoroutineName("WppTcp-Accept")) {
            var ownedServer: ServerSocket? = null
            try {
                val factory = createTlsFactory()
                // Unbound first, then the option, then bind: ServerSocket(int) binds inside the
                // constructor. holdOpen() keeps the control channel up all session, so this port is
                // in TIME_WAIT at the next bring-up and a plain constructor threw EADDRINUSE - after
                // which listeningPort stayed null and the endpoint was withheld for good.
                var bound: ServerSocket? = null
                var attempt = 0
                while (isCurrentRun(generation) && isActive && bound == null) {
                    attempt++
                    var candidate: ServerSocket? = null
                    try {
                        candidate = createServerSocket()
                        candidate.reuseAddress = true
                        candidate.bind(java.net.InetSocketAddress(PORT))
                        ownedServer = candidate
                        bound = candidate
                    } catch (e: Exception) {
                        try { candidate?.close() } catch (_: Exception) {}
                        if (attempt >= BIND_ATTEMPTS) throw e
                        AppLog.w("WppTcpServer: port $PORT did not bind on attempt $attempt of $BIND_ATTEMPTS (${e.javaClass.simpleName}: ${e.message}). Retrying in ${BIND_RETRY_DELAY_MS}ms.")
                        delay(BIND_RETRY_DELAY_MS)
                    }
                }
                val server = bound ?: run {
                    AppLog.i("WppTcpServer: stopped before port $PORT could be bound.")
                    return@launch
                }
                val published = synchronized(this@WppTcpServer) {
                    if (!isCurrentRun(generation) || !isActive) false else {
                        serverSocket = server
                        true
                    }
                }
                if (!published) return@launch
                AppLog.i("WppTcpServer: listening for Android Auto on TCP $PORT")
                while (isCurrentRun(generation) && isActive) {
                    val socket = try {
                        server.accept()
                    } catch (e: Exception) {
                        if (isCurrentRun(generation)) AppLog.e("WppTcpServer: accept failed", e)
                        break
                    }
                    val peer = socket.inetAddress
                    var sameOpen = false
                    val admitted = synchronized(connections) {
                        sameOpen = connections.containsKey(peer)
                        if (!isCurrentRun(generation) || sameOpen || connections.size >= MAX_CONTROL_PEERS) {
                            false
                        } else {
                            connections[peer] = socket
                            true
                        }
                    }
                    if (!admitted) {
                        if (sameOpen) AppLog.i("WppTcpServer: a dial from ${peer.hostAddress} is closed: an exchange with it is still open")
                        try { socket.close() } catch (_: Exception) {}
                        continue
                    }
                    AppLog.i("WppTcpServer: connection from ${peer.hostAddress}")
                    // Whether this dial is served is decided inside the session rather than here:
                    // turning one away means telling the phone so, and that needs TLS up first.
                    scope.launch(Dispatchers.IO + CoroutineName("WppTcp-Session")) {
                        handleConnection(socket, factory, generation)
                    }.invokeOnCompletion {
                        // Also runs if the scope was cancelled before the coroutine started.
                        try { socket.close() } catch (_: Exception) {}
                        synchronized(connections) {
                            if (connections[peer] === socket) connections.remove(peer)
                        }
                    }
                }
            } catch (e: Exception) {
                AppLog.e("WppTcpServer: could not listen on $PORT: ${e.message}", e)
            } finally {
                // Close our listener even when stop ran between bind and publication.
                try { ownedServer?.close() } catch (_: Exception) {}
                synchronized(this@WppTcpServer) {
                    if (serverSocket === ownedServer) serverSocket = null
                    if (runGeneration == generation) running = false
                }
            }
        }
    }

    private fun isCurrentRun(generation: Long): Boolean = running && runGeneration == generation

    @Synchronized fun stop() {
        running = false
        runGeneration++
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        val closing = synchronized(connections) {
            connections.values.toList().also { connections.clear() }
        }
        // Cancelling a coroutine alone does not interrupt a blocking TLS read/handshake.
        closing.forEach { try { it.close() } catch (_: Exception) {} }
    }

    /**
     * Runs one phone's handshake.
     *
     * The TLS handshake is forced before anything is written, so a phone that cannot agree on a
     * cipher fails here with a clear message rather than inside the first framed write.
     */
    private suspend fun handleConnection(
        raw: Socket,
        factory: SSLSocketFactory,
        generation: Long
    ) = withContext(Dispatchers.IO) {
        val inbound = Channel<NativeAaHandshakeManager.ProtobufMessage>(INBOUND_QUEUE_CAPACITY)
        var readerJob: Job? = null
        var socket: SSLSocket? = null
        try {
            if (!isCurrentRun(generation)) return@withContext
            val tls = WppTcpTls.clientSocket(factory, raw)
            socket = tls
            tls.soTimeout = TLS_HANDSHAKE_TIMEOUT_MS
            tls.startHandshake()
            if (!isCurrentRun(generation)) return@withContext
            tls.soTimeout = 0
            AppLog.i(
                "WppTcpServer: TLS handshake complete with ${tls.inetAddress?.hostAddress} " +
                    "(${tls.session?.protocol}, ${tls.session?.cipherSuite})"
            )

            // A phone dialling an endpoint from an earlier session, on a unit we have since judged
            // unsafe to be remembered by. Serving it hands out a name the next create replaces,
            // which it then retries instead of falling back to Bluetooth - fifteen minutes of it,
            // measured. See [WppTcpServePolicy].
            // Read once: the exchange below is held to the network admitted here.
            val admitted = callbacks.credentials()
            val identity = admitted?.identity ?: GroupIdentityStability.UNPROVEN
            // The channel the request that brought this phone here carried, so a dial is judged on
            // the same facts the advertisement was.
            val sessionChannel = resolveSessionChannel()
            val decision = WppEndpointPolicy.decide(
                callbacks.strategy(), listeningPort, identity, sessionChannel, refusedChannelMhz()
            )
            val servesDial = WppTcpServePolicy.servesDial(decision)
            if (!servesDial && !callbacks.projectionSessionUp()) {
                refuse(tls, decision, callbacks.projectionSessionUp(), identity)
                return@withContext
            }
            // A dial we serve is a phone whose stored endpoint is this one, so whatever it held
            // before is no longer the reason anything is failing.
            if (servesDial) ConnectionIssues.clear(context, ConnectionIssue.PHONE_HOLDS_STALE_ENDPOINT)

            val input = DataInputStream(tls.inputStream)
            val output = tls.outputStream

            readerJob = scope.launch(Dispatchers.IO + CoroutineName("WppTcp-Reader")) {
                try {
                    while (isActive) inbound.send(readFrame(input))
                } catch (e: Exception) {
                    AppLog.d("WppTcpServer: reader ended: ${e.message}")
                } finally {
                    inbound.close()
                }
            }

            if (servesDial && admitted != null) {
                runExchange(output, inbound, generation, admitted, tls.inetAddress?.hostAddress)
            } else {
                // An active projection is not stranded on the withheld endpoint. Keep its
                // control socket alive without sending setup or rejection messages. If the
                // projection ended during TLS setup, holdOpen returns without starting a new
                // handshake against an endpoint we must not advertise.
                holdOpen(output, inbound, generation)
            }
        } catch (e: Exception) {
            // The class and the cause, not just the message: a TLS refusal arrives here as an
            // outer "connection closed" with the real reason - the alert, the missing certificate,
            // the cipher - only in the cause chain.
            AppLog.e("WppTcpServer: session error: ${describe(e)}", e)
        } finally {
            readerJob?.cancel()
            try { (socket ?: raw).close() } catch (_: Exception) {}
            AppLog.i("WppTcpServer: session closed")
        }
    }

    /**
     * The channel this unit can name right now, resolved identically everywhere it is used.
     *
     * One function rather than three reads at each call site, so the endpoint decision and the
     * channel list in the same version request cannot be built from different instants.
     */
    private fun resolveSessionChannel(): WppSessionChannel = resolveChannel()

    private fun refusedChannelMhz(): Int = try {
        App.provide(context).settings.wppRefusedChannelMhz
    } catch (e: Exception) {
        AppLog.d("WppTcpServer: could not read the refused channel: ${e.message}")
        0
    }

    private fun recordRefusedChannel(channel: WppSessionChannel) {
        val mhz = WppSessionChannelPolicy.mhzOf(channel)
        if (mhz <= 0) return
        try {
            App.provide(context).settings.wppRefusedChannelMhz = mhz
        } catch (e: Exception) {
            AppLog.d("WppTcpServer: could not record the refused channel: ${e.message}")
        }
    }

    /**
     * Turns a dial away, and withdraws the endpoint that brought it here where that is safe.
     *
     * A bare close reads to the phone as a connect failure, which it retries against the same dead
     * endpoint for as long as Android Auto runs. The rejection is the only thing that ends that,
     * and it needs a Bluetooth route to send the phone back to.
     */
    private fun refuse(socket: SSLSocket, decision: WppEndpointDecision, projectionUp: Boolean, identity: GroupIdentityStability) {
        val reason = WppTcpServePolicy.refusalReason(decision)
        if (!WppTcpServePolicy.blamesStaleEndpoint(decision)) {
            AppLog.i("WppTcpServer: not serving this dial, and it says nothing about the phone: $reason")
            return
        }
        if (projectionUp) {
            // Projection won the race with the refusal decision. Do not reject a live phone.
            AppLog.i("WppTcpServer: projection started before refusal; closing without rejection: $reason")
            return
        }
        val retiring = callbacks.retiringNetworkName()
        if (retiring != null && WppTcpServePolicy.rejectsDial(decision, callbacks.canRunRfcomm(), projectionUp)) {
            // Expected, not a fault to show: this network is up only for this rejection.
            AppLog.w("WppTcpServer: rejecting this dial so the phone drops the endpoint it stored for $retiring and goes back to Bluetooth")
            send(socket.outputStream, WppMessages.connectionRejection().toByteArray(), WppMessageType.CONNECTION_REJECTION)
            callbacks.noteEndpointRetired()
            return
        }
        val rejects = WppTcpServePolicy.rejectsDial(decision, callbacks.canRunRfcomm(), projectionUp)
        if (WppTcpServePolicy.raisesStaleEndpointRecord(callbacks.strategy(), identity, rejects)) {
            // Once, not per dial: the phone re-dials on its own backoff and a moving stamp would
            // overtake the user's dismissal every time.
            ConnectionIssues.raiseOnce(context, ConnectionIssue.PHONE_HOLDS_STALE_ENDPOINT)
            // What retires it is a Bluetooth handshake landing with no dial beside it, which only the
            // owner sees. A served dial cannot do it: a rejection that works stops the dialling.
            callbacks.noteDialRefused()
        } else {
            AppLog.i("WppTcpServer: this dial reached the group's live address, so the rejection leaves nothing to forget")
        }
        if (!rejects) {
            AppLog.w(
                "WppTcpServer: not serving this dial, and not withdrawing the endpoint because the " +
                    "Bluetooth listeners are not open for the phone to fall back to: $reason"
            )
            return
        }
        AppLog.w("WppTcpServer: rejecting this dial so the phone drops our endpoint and goes back to Bluetooth: $reason")
        send(socket.outputStream, WppMessages.connectionRejection().toByteArray(), WppMessageType.CONNECTION_REJECTION)
    }

    /**
     * Drives [WppHandshakeSession] over the open socket.
     *
     * Same shape as the Bluetooth path's loop, and deliberately not shared with it: that one also
     * owns the wake poke, the RFCOMM listeners and the auto-start device list, none of which exist
     * here. What both must agree on is the message bytes, and that is [WppMessages]' job.
     *
     * [admitted] is the network this dial was served on: the phone reached us through a WPP
     * endpoint it stores for it. Type 4 (its WPP endpoint, 5299), Type 1 (the AAP address, 5288)
     * and Type 3 (the credentials) are each held to that network, re-read at the moment they are
     * written. When it has been replaced, withdrawn, left incomplete or re-judged as not to be
     * kept, the whole exchange ends rather than only the message: returning from here lets
     * [handleConnection] close the socket and the accept loop release this peer's reservation, so
     * the phone's next dial is admitted afresh.
     */
    private suspend fun runExchange(
        output: OutputStream,
        inbound: Channel<NativeAaHandshakeManager.ProtobufMessage>,
        generation: Long,
        admitted: NativeNetworkCredentials,
        peerIp: String?,
    ) {
        val gated = callbacks.gatesOnPick()
        val session = WppHandshakeSession(gatesOnPick = gated)
        // The phone's Bluetooth address from Type 5, the only identity a gated exchange has.
        var phoneAddress: String? = null
        // The first ask of an exchange is the dial; the ticks after it are not.
        var asked = false
        fun askGate(): Boolean {
            val first = !asked
            asked = true
            return callbacks.admitsPhone(phoneAddress, peerIp, first)
        }
        var stageEnteredAt = elapsedRealtime()
        var readerClosed = false
        // The network Type 1 sent the phone to, once it has.
        var startedOn: NativeNetworkCredentials? = null
        // Set by an action that found the network moved under it. Ends the exchange, not just the action.
        var abortReason: String? = null

        /** The live network when it is still the admitted one, else null after marking the abort. */
        fun admittedNetworkOrAbort(what: String): NativeNetworkCredentials? {
            val live = callbacks.credentials()
            if (live != null && CredentialFreshnessPolicy.isJoinable(live) &&
                CredentialFreshnessPolicy.keepsEndpoint(admitted, live)
            ) return live
            abortReason = "the network this dial was admitted on (${admitted.ssid}) is no longer the one to send before $what"
            return null
        }

        suspend fun runAction(action: WppAction, source: NativeAaHandshakeManager.ProtobufMessage?) {
            when (action) {
                WppAction.SendVersionRequest -> {
                    val snapshot = admittedNetworkOrAbort("Type 4") ?: return
                    // One resolution feeds both halves of this request: an endpoint is only
                    // advertised for a channel the phone can match, and the list it checks is the
                    // one resolved here, never a second read that could disagree.
                    val sessionChannel = resolveSessionChannel()
                    // The same rule as the Bluetooth path: an endpoint outlives the connection that
                    // carried it, so it only goes out for a network that will still be there.
                    val endpoint = when (val decision = WppEndpointPolicy.decide(
                        callbacks.strategy(), listeningPort, snapshot.identity,
                        sessionChannel, refusedChannelMhz()
                    )) {
                        is WppEndpointDecision.Withhold -> {
                            AppLog.i("WppTcpServer: not advertising WPP over TCP: ${decision.reason}")
                            null
                        }
                        is WppEndpointDecision.Advertise ->
                            WppMessages.endpoint(snapshot.ip, decision.port)
                                .also { callbacks.noteEndpointAdvertised(snapshot) }
                    }
                    AppLog.i("WppTcpServer: [TX] WifiVersionRequest (Type 4) v${WppHandshakeSession.WPP_VERSION_MAJOR}.${WppHandshakeSession.WPP_VERSION_MINOR}")
                    val channelType = WppChannelTypePolicy.forHeadUnit(WifiBandCapability.supports5Ghz(context))
                    val channels = WppSessionChannelPolicy.channelsFor(sessionChannel)
                    AppLog.i(
                        "WppTcpServer: [TX] version request channel type=$channelType channels=$channels" +
                            if (channelType == null || channels.isEmpty()) " ($sessionChannel)" else ""
                    )
                    send(output, WppMessages.versionRequest(callbacks.carInfo(), endpoint, channelType, channels).toByteArray(), WppMessageType.VERSION_REQUEST)
                }
                WppAction.SendStartRequest -> {
                    val network = admittedNetworkOrAbort("Type 1") ?: return
                    val endpoint = callbacks.projectionEndpoint(network)
                    if (endpoint == null) {
                        abortReason = "no projection endpoint for ${network.ssid}; cannot send WifiStartRequest"
                        return
                    }
                    startedOn = network
                    AppLog.i("WppTcpServer: [TX] WifiStartRequest (Type 1) -> ${endpoint.first}:${endpoint.second}")
                    send(output, WppMessages.startRequest(endpoint.first, endpoint.second).toByteArray(), WppMessageType.START_REQUEST)
                }
                WppAction.SendInfoResponse -> {
                    val creds = callbacks.credentials()
                    val started = startedOn
                    // Same rule as the Bluetooth path, with the admitted network as the endpoint
                    // the phone holds and Type 1's network as the address it was sent to.
                    if (creds == null || started == null ||
                        CredentialFreshnessPolicy.decide(started, creds, admitted) !=
                        CredentialFreshnessPolicy.Action.SEND_AS_CAPTURED
                    ) {
                        abortReason = "no complete credentials for the network this exchange sent the phone to"
                        return
                    }
                    AppLog.i("WppTcpServer: [TX] WifiInfoResponse (Type 3) with credentials")
                    send(
                        output,
                        WppMessages.infoResponse(
                            creds.ssid, creds.psk, creds.bssid, creds.identity
                        ).toByteArray(),
                        WppMessageType.INFO_RESPONSE
                    )
                }
                WppAction.SendPingResponse ->
                    send(output, source?.payload ?: ByteArray(0), WppMessageType.PING_RESPONSE)
                WppAction.CompleteSuccess ->
                    AppLog.i("WppTcpServer: handshake complete; projection session is up")
                is WppAction.Fail ->
                    AppLog.w("WppTcpServer: handshake failed: ${action.reason} (phone silent=${action.phoneWasSilent})")
                // The poke and the settling window belong to the Bluetooth path; over TCP the phone
                // is already on our network, so there is nothing to wake and nothing to extend.
                WppAction.ExtendSettle, WppAction.AwaitSession, WppAction.ResumePoke, is WppAction.Release -> {}
                WppAction.AwaitPick -> AppLog.i("WppTcpServer: holding $peerIp: the driver has not picked this phone")
            }
        }

        suspend fun feed(event: WppEvent, source: NativeAaHandshakeManager.ProtobufMessage? = null) {
            val before = session.stage
            for (action in session.on(event)) {
                runAction(action, source)
                // Nothing after an abandoned message may go out: a Type 3 behind a missing Type 1
                // would name a network the phone was never sent to.
                if (abortReason != null) break
            }
            if (session.stage != before) {
                stageEnteredAt = elapsedRealtime()
                AppLog.d("WppTcpServer: stage $before -> ${session.stage}")
            }
        }

        // A phone that re-dials while its projection is up must hear nothing: a version request
        // restarts wireless setup on its side and drops the live AAP session. Asked before the first
        // send and ahead of every message, because a phone that answers each tick never leaves the
        // loop idle long enough for a check that waits for silence.
        if (callbacks.projectionSessionUp()) {
            AppLog.i("WppTcpServer: projection already up; holding the re-dialled control channel open without a handshake")
            feed(WppEvent.TcpSessionUp)
        } else {
            feed(WppEvent.SocketReady)
            if (callbacks.credentials() != null) feed(WppEvent.CredentialsReady)
        }

        while (isCurrentRun(generation) && !session.isTerminal() && abortReason == null) {
            if (callbacks.projectionSessionUp()) {
                feed(WppEvent.TcpSessionUp)
                continue
            }
            var msg: NativeAaHandshakeManager.ProtobufMessage? = null
            if (readerClosed) {
                delay(TICK_MS)
            } else {
                val deadline = elapsedRealtime() + TICK_MS
                while (true) {
                    val result = inbound.tryReceive()
                    val received = result.getOrNull()
                    if (received != null) { msg = received; break }
                    if (result.isClosed) { readerClosed = true; break }
                    if (elapsedRealtime() >= deadline) break
                    delay(25)
                }
            }

            if (msg != null) {
                val status = parseStatus(msg)
                AppLog.i(
                    "WppTcpServer: [RX] Type ${msg.type} (${msg.payload.size} bytes)" +
                        if (status != null) " status=${WppStatus.describe(status)}" else ""
                )
                // The phone has told us this channel is unusable. Recording it is what stops the
                // next request from advertising an endpoint against the same wall: without it the
                // exchange ends, the group is re-formed, and the same advertisement goes out again.
                if (status == NO_SUPPORTED_WIFI_CHANNELS) {
                    val refused = resolveSessionChannel()
                    recordRefusedChannel(refused)
                    AppLog.w(
                        "WppTcpServer: the phone refused this unit's channel and no endpoint will " +
                            "be advertised for it again: ${WppSessionChannelPolicy.refusalReason(refused)}"
                    )
                }
                var pickedNow = false
                if (gated && msg.type == WppMessageType.VERSION_RESPONSE) {
                    phoneAddress = parseDeviceAddress(msg)
                    pickedNow = askGate()
                    // Presence only: the address itself is never logged.
                    AppLog.i(
                        "WppTcpServer: [RX] WifiVersionResponse device_info address=" +
                            "${if (phoneAddress != null) "present" else "absent"} picked=${if (pickedNow) "yes" else "no"}"
                    )
                }
                // Picked first: a picked phone then never enters AWAIT_PICK or logs "holding".
                if (pickedNow) feed(WppEvent.Picked)
                feed(WppEvent.MessageReceived(msg.type, status), msg)
                continue
            }

            val waitedInStage = elapsedRealtime() - stageEnteredAt

            if (session.stage == WppStage.AWAIT_PICK) {
                if (readerClosed) {
                    feed(WppEvent.PeerClosed)
                    continue
                }
                if (askGate()) {
                    feed(WppEvent.Picked)
                    continue
                }
            }
            if (session.stage == WppStage.AWAIT_CREDENTIALS) {
                if (callbacks.credentials() != null) {
                    feed(WppEvent.CredentialsReady)
                } else if (waitedInStage >= CREDENTIALS_WAIT_MS) {
                    AppLog.w("WppTcpServer: no credentials after ${CREDENTIALS_WAIT_MS / 1000}s; ending the exchange")
                    feed(WppEvent.CredentialsUnavailable)
                }
                continue
            }
            val timeout = session.currentStageTimeoutMs()
            if (timeout != null && waitedInStage >= timeout) {
                // SETTLING ends on its own event; it ignores StageTimeout, so feeding that one here
                // left a settled exchange waiting forever, holding this peer's reservation with it.
                feed(if (session.awaitsSession) WppEvent.SettleTimeout else WppEvent.StageTimeout)
                continue
            }
            // Nothing left to wait for: the phone has gone and this stage has no deadline to end
            // it. Without this the loop would spin until the server itself was stopped.
            if (readerClosed && timeout == null) {
                AppLog.w("WppTcpServer: phone closed the socket in stage ${session.stage}; ending the exchange")
                return
            }
        }

        abortReason?.let {
            AppLog.w("WppTcpServer: ending the exchange: $it")
            return
        }
        if (session.stage == WppStage.DONE && !readerClosed) holdOpen(output, inbound, generation)
    }

    /** The phone's Bluetooth address from a Type 5, or null when it sent none or the message is unreadable. */
    private fun parseDeviceAddress(msg: NativeAaHandshakeManager.ProtobufMessage): String? = try {
        Wireless.WifiVersionResponse.parseFrom(msg.payload).let { v ->
            if (v.hasDeviceInfo() && v.deviceInfo.hasBluetoothAddress()) v.deviceInfo.bluetoothAddress.takeIf { it.isNotEmpty() } else null
        }
    } catch (_: Exception) { null }

    /**
     * Holds the control channel open once the handshake is done, answering the phone's pings.
     *
     * WPP pings are the phone's to send: Android Auto's own dispatcher lists WifiPingRequest among
     * the messages it does not expect to receive, so we answer pings and never open with one. 17.5
     * sends none over TCP and drops the channel about ten seconds after the exchange, which costs
     * nothing because projection has its own connection; we hold it anyway, because a build that
     * does ping counts the answers as a health check and reads our closing as a failure.
     */
    private suspend fun holdOpen(
        output: OutputStream,
        inbound: Channel<NativeAaHandshakeManager.ProtobufMessage>,
        generation: Long
    ) {
        AppLog.i("WppTcpServer: holding the control channel open for the session")
        var pings = 0
        while (isCurrentRun(generation) && callbacks.projectionSessionUp()) {
            val result = inbound.tryReceive()
            val msg = result.getOrNull()
            if (msg == null) {
                if (result.isClosed) {
                    AppLog.i("WppTcpServer: the phone closed the control channel after $pings pings")
                    return
                }
                delay(TICK_MS)
                continue
            }
            if (msg.type == WppMessageType.PING_REQUEST) {
                pings++
                // Quietly: one line per ping for the length of a drive is not worth reading.
                output.write(WppFraming.encodeFrame(msg.payload, WppMessageType.PING_RESPONSE))
                output.flush()
            } else {
                AppLog.i("WppTcpServer: [RX] Type ${msg.type} after the handshake (${msg.payload.size} bytes)")
            }
        }
        AppLog.i("WppTcpServer: the session ended; closing the control channel after $pings pings")
    }

    /** The exception and everything under it, so one log line carries the whole chain. */
    private fun describe(e: Throwable): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = e
        while (current != null && parts.size < 5) {
            parts += "${current.javaClass.simpleName}: ${current.message ?: "no message"}"
            current = current.cause.takeIf { it !== current }
        }
        return parts.joinToString(" <- ")
    }

    private fun send(output: OutputStream, payload: ByteArray, type: Int) {
        output.write(WppFraming.encodeFrame(payload, type))
        output.flush()
        AppLog.i("WppTcpServer: [TX] wrote type $type (${payload.size} bytes)")
    }

    private fun readFrame(input: DataInputStream): NativeAaHandshakeManager.ProtobufMessage {
        val header = ByteArray(WppFraming.HEADER_SIZE)
        input.readFully(header)
        val size = WppFraming.decodePayloadSize(header)
        val type = WppFraming.decodeType(header)
        val payload = if (size > 0) ByteArray(size).also { input.readFully(it) } else ByteArray(0)
        return NativeAaHandshakeManager.ProtobufMessage(type, payload)
    }

    /** The status field of the types that carry one; null when absent or unparseable. */
    private fun parseStatus(msg: NativeAaHandshakeManager.ProtobufMessage): Int? = try {
        when (msg.type) {
            WppMessageType.VERSION_RESPONSE ->
                Wireless.WifiVersionResponse.parseFrom(msg.payload).status
            WppMessageType.CONNECT_STATUS ->
                Wireless.WifiConnectStatus.parseFrom(msg.payload).status
            WppMessageType.START_RESPONSE ->
                Wireless.WifiStartResponse.parseFrom(msg.payload).status
            else -> null
        }
    } catch (e: Exception) {
        AppLog.d("WppTcpServer: type ${msg.type} did not parse for status: ${e.message}")
        null
    }
}
