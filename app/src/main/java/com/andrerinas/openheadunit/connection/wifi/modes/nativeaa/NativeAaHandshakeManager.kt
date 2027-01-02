package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.app.BtAutoDisconnectPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctWppOwner
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctProjectionStage
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctOpening
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctServiceObserver
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctWakePolicy
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStability
import com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStabilityPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.P2pIdentityRotationPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.StoredP2pIdentity
import com.andrerinas.openheadunit.aap.AapService

import com.andrerinas.openheadunit.connection.wifi.direct.WifiBandCapability
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding.SudingAaCarrier
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding.SudingPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding.SudingProbe
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketCarrier
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketProbe
import com.andrerinas.openheadunit.utils.OemAppManager
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zbt.ZbtDiscovery
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zbt.ZbtDiscoveryPolicy
import com.andrerinas.openheadunit.utils.BluetoothAddressSeedPolicy
import com.andrerinas.openheadunit.utils.BluetoothHelper
import com.andrerinas.openheadunit.utils.bluetooth.BluetoothPeerDiscovery
import com.andrerinas.openheadunit.aap.protocol.proto.Wireless
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32RelaySession
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32RelayStore
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32RelayCarrier
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.blink.BlinkAaCarrier
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.blink.BlinkAutoSerialChannel
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.blink.BlinkRefusal
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.blink.StockCarLink
import com.andrerinas.openheadunit.utils.ToastUtils
import android.widget.Toast
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zbt.ZbtAaCarrier
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zbt.ZbtAttemptPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zbt.ZbtRetransmitPolicy
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ConnectionIssue
import com.andrerinas.openheadunit.utils.ConnectionIssues
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import android.os.Build
import android.os.SystemClock
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.app.FrameworkRestartWatch
import com.andrerinas.openheadunit.connection.ConnectionArbiter
import com.andrerinas.openheadunit.connection.ConnectionPriorityPolicy
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.decoder.audio.CallState
import com.andrerinas.openheadunit.decoder.audio.MicRecorder
import com.andrerinas.openheadunit.connection.ConnectionStage
import com.andrerinas.openheadunit.connection.ConnectionStageTracker
import com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.ExternalBtPolicy
import com.andrerinas.openheadunit.utils.SystemProperties
import java.io.DataInputStream
import java.io.OutputStream
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicStampedReference

/**
 * Manages the official Android Auto Wireless Bluetooth handshake.
 * This class implements the RFCOMM server protocol to exchange WiFi credentials with the phone.
 */
class NativeAaHandshakeManager(
    private val context: AapService,
    private val launcher: WifiLauncherNative,
    private val scope: CoroutineScope
) {
    companion object {
        /** Where the BLINK daemon keeps its module's Bluetooth address. BLINK only. */
        private const val BLINK_MODULE_ADDRESS_PROPERTY = "persist.blinkbt.addr"
        private val AA_UUID = UUID.fromString("4de17a00-52cb-11e6-bdf4-0800200c9a66")
        private val HFP_UUID = UUID.fromString("0000111e-0000-1000-8000-00805f9b34fb")
        // The phone-wake targets, and the rules for when a poke may run at all, live in
        // BluetoothWakePolicy — one of those records is also the one a phone call rides on.

        /** How long to wait for this head unit's own WiFi network to come up before giving up on
         *  a handshake. P2P group creation is the slow case. */
        private const val CREDENTIALS_WAIT_MS = 60_000L
        /** How often a held Bluetooth channel reports itself; the phone pings it once a second. */
        private const val HOLD_SUMMARY_INTERVAL_MS = 60_000L

        /** Wake-poke retry cadence, matching both reference implementations' 15 to 20 s interval. */
        private const val POKE_RETRY_GAP_MS = 15_000L
        /** How often the poke loop re-asks whether a prompt on screen still holds it off. */
        private const val PROMPT_POLL_MS = 1_000L

        /** Ceiling on waiting for the AA listeners before poking anyway, and how often to ask. */
        private const val POKE_READY_WAIT_MS = 2_000L
        private const val POKE_READY_POLL_MS = 100L

        /** How long to wait for the AAP TCP port to be bound before giving up on a handshake. */
        private const val PORT_WAIT_MS = 3_000L

        /**
         * How long to wait for the port after asking for the server to be (re)started.
         *
         * Deliberately short. [awaitWirelessServerListening] delays without pumping the session's
         * inbound channel, so everything spent here is time the phone's keepalives go unserviced;
         * the bind's own retry budget is under two seconds, so this only has to cover it.
         */
        private const val PORT_ENSURE_MS = 4_000L

        /** Which of [allServiceNames] are secondary Bluetooth radios, i.e. not [primaryServiceName]
         *  (dual-Bluetooth-radio head units). Pure and unit-testable: identity is by system
         *  service name, not MAC address, since BluetoothAdapter.getAddress() returns the fixed
         *  placeholder "02:00:00:00:00:00" for any non-privileged app on every device since
         *  Android 6.0 (API 23), so every real adapter instance looks identical by address alone. */
        internal fun filterSecondaryServiceNames(
            primaryServiceName: String,
            allServiceNames: List<String>
        ): List<String> {
            val primary = primaryServiceName.ifEmpty { "bluetooth_manager" }
            return allServiceNames.filter { it != primary }.distinct()
        }

        /**
         * Keep the existing external-module refusal text shared with settings. Its evidence now
         * comes from the same snapshot as routing, rather than a separate BluetoothHelper read:
         * a candidate allowed to fall back must not acquire this warning from a late marker.
         */
        fun externalBtDiagnostic(discovery: ZbtDiscoveryPolicy.Snapshot = ZbtDiscovery.snapshot()): String? =
            discovery.decision.takeUnless { it.allowsAndroidFallback }?.evidence?.let { evidence ->
                "NativeAA: external Bluetooth module detected ($evidence) — the phone is bonded to " +
                    "the head unit's own Bluetooth chip, not the one Android exposes, so nothing we " +
                    "write over RFCOMM reaches it. Bluetooth-based wireless cannot work on this unit; " +
                    "use USB, or one of the WiFi modes that does not need the Bluetooth handshake."
            }

        /**
         * Which Bluetooth route this unit takes on a flagged unit: its own radio, the external
         * module, or neither. The decision itself is pure and tested in [ExternalBtTransportPolicy];
         * this reads the settings and discovery snapshot. Every caller asks here rather than re-deriving
         * it, because four of them drifted apart once already.
         */
        fun transportRoute(
            context: Context,
            discovery: ZbtDiscoveryPolicy.Snapshot = ZbtDiscovery.snapshot()
        ): ExternalBtTransportPolicy.Route {
            val settings = App.provide(context).settings
            return ExternalBtTransportPolicy.route(
                discovery,
                settings.externalBtZbtTransport,
                settings.nativeAaIgnoreExternalBt,
                blinkTransportEnabled = settings.externalBtBlinkTransport,
                fytModuleEvidence = BluetoothHelper.fytModuleEvidence,
                hctServiceAvailable = HctServiceObserver.available(context),
                zjSocketEnabled = settings.externalBtZjSocketTransport,
                zjSocketConnects = ZjSocketProbe.answer(),
                sudingEnabled = settings.externalBtSudingTransport,
                sudingSocketConnects = SudingProbe.answer()
            )
        }

        /**
         * Whether this unit refuses mode 3 because of its external module, or null until the daemon
         * has answered once. An expired answer still counts: nothing re-measures a refused unit.
         */
        fun moduleRefusal(context: Context): Boolean? {
            val settings = App.provide(context).settings
            return ExternalBtTransportPolicy.moduleRefusal(
                ZbtDiscovery.lastKnownSnapshot(),
                settings.externalBtZbtTransport,
                settings.nativeAaIgnoreExternalBt,
                blinkTransportEnabled = settings.externalBtBlinkTransport,
                fytModuleEvidence = BluetoothHelper.fytModuleEvidence,
                hctServiceAvailable = HctServiceObserver.available(context),
                zjSocketEnabled = settings.externalBtZjSocketTransport,
                zjSocketConnects = ZjSocketProbe.lastAnswer()
            )
        }

        /** What the main screen's WiFi button arms; read here so the screen and the service agree. */
        fun wifiButtonRoute(context: Context): ExternalBtTransportPolicy.WifiButton {
            val settings = App.provide(context).settings
            return ExternalBtTransportPolicy.wifiButton(
                ZbtDiscovery.snapshot(),
                settings.externalBtZbtTransport,
                settings.nativeAaIgnoreExternalBt,
                blinkTransportEnabled = settings.externalBtBlinkTransport,
                fytModuleEvidence = BluetoothHelper.fytModuleEvidence,
                hctServiceAvailable = HctServiceObserver.available(context),
                zjSocketEnabled = settings.externalBtZjSocketTransport,
                zjSocketConnects = ZjSocketProbe.answer(),
                sudingEnabled = settings.externalBtSudingTransport,
                sudingSocketConnects = SudingProbe.answer()
            )
        }

        /** Whether a press of the WiFi button should forget a measured ZLink refusal first. */
        fun wifiButtonRemeasures(context: Context): Boolean {
            val settings = App.provide(context).settings
            return ExternalBtTransportPolicy.remeasuresOnPress(
                ZbtDiscovery.snapshot(),
                settings.externalBtZbtTransport,
                settings.nativeAaIgnoreExternalBt,
                blinkTransportEnabled = settings.externalBtBlinkTransport,
                fytModuleEvidence = BluetoothHelper.fytModuleEvidence,
                hctServiceAvailable = HctServiceObserver.available(context),
                zjSocketEnabled = settings.externalBtZjSocketTransport,
                zjSocketConnects = ZjSocketProbe.answer(),
                sudingEnabled = settings.externalBtSudingTransport,
                sudingSocketConnects = SudingProbe.answer()
            )
        }

        fun checkCompatibility(context: Context): Boolean {
            if (Esp32RelaySession.hasSavedEsp32Relay(context)) {
                AppLog.i("NativeAA: Bluetooth runs over the Bluetooth relay, so the RFCOMM compatibility check does not apply.")
                return true
            }
            val discovery = ZbtDiscovery.snapshot()
            when (transportRoute(context, discovery)) {
                // The raw Unix domain socket (/dev/socket/zj_bt_socket) directly carries RFCOMM frames.
                ExternalBtTransportPolicy.Route.ZJ_SOCKET -> {
                    AppLog.i("NativeAA: Bluetooth runs over raw Unix domain socket (/dev/socket/zj_bt_socket), compatibility check SUCCESS.")
                    return true
                }
                // Suding's sdsdk816 relays AT state on /dev/rf_serial and raw RFCOMM on /dev/socket/goc_rfcom.
                ExternalBtTransportPolicy.Route.SUDING -> {
                    AppLog.i("NativeAA: Bluetooth runs over Suding external module (${SudingProbe.path()}), compatibility check SUCCESS.")
                    return true
                }
                // The module has its own listener and its own compatibility, established by the
                // daemon answering at connection time. Nothing below measures that.
                ExternalBtTransportPolicy.Route.ZBT, ExternalBtTransportPolicy.Route.BLINK,
                ExternalBtTransportPolicy.Route.HCT -> {
                    AppLog.i("NativeAA: Bluetooth runs over the external module on this unit, so the RFCOMM compatibility check does not apply.")
                    return true
                }
                ExternalBtTransportPolicy.Route.BLOCKED -> {
                    externalBtDiagnostic(discovery)?.let { AppLog.w(it) }
                    return false
                }
                // Ordinary hardware, an unconfirmed candidate, or an explicit Android-radio override.
                ExternalBtTransportPolicy.Route.NORMAL -> externalBtDiagnostic(discovery)?.let {
                    AppLog.w(it)
                    AppLog.w("NativeAA: continuing anyway, because Settings chooses this unit's own Bluetooth for the phone.")
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                    AppLog.w("NativeAA: Compatibility Check skipped - Missing BLUETOOTH_CONNECT")
                    return false
                }
            }
            val adapter = BluetoothHelper.getBluetoothAdapter(context) ?: return false
            if (!adapter.isEnabled) return false
            return try {
                val socket = adapter.listenUsingRfcommWithServiceRecord("Compatibility Check", AA_UUID)
                socket.close()
                AppLog.i("NativeAA: Compatibility Check SUCCESS")
                true
            } catch (e: Exception) {
                AppLog.w("NativeAA: Compatibility Check FAILED: ${e.message}")
                false
            }
        }
    }

    private val settings = App.provide(context).settings
    private val commManager = App.provide(context).commManager
    // Lit from the phone's request for credentials until its join is over. See JoinScreenWakePolicy.
    private val joinScreenWake = JoinScreenWake(context)
    private var aaServerSocket: BluetoothServerSocket? = null
    private var hfpServerSocket: BluetoothServerSocket? = null

    // Whether this app is standing in for a radio with no hands-free stack of its own. Answered
    // once in start(), because the poke needs the same answer the HFP listener already acted on:
    // wakeDecision() only refuses while a link is actually up, so a radio that has a real hands-free
    // stack and no current link passes it, and driving a link from here would compete with it.
    @Volatile private var standingInForHfp = false
    // Extra RFCOMM listeners opened on secondary Bluetooth radios (dual-Bluetooth head units).
    // Split by UUID so a successful handoff can close just the AA listeners (see
    // closeAaListeners()) without taking down the HFP ones too.
    private val extraAaServerSockets = Collections.synchronizedList(mutableListOf<BluetoothServerSocket>())
    private val extraHfpServerSockets = Collections.synchronizedList(mutableListOf<BluetoothServerSocket>())
    // Read from the poke and handshake loops on Dispatchers.IO and written from start()/stop() on
    // the caller's thread, so the reads have to see the write.
    @Volatile private var isRunning = false

    /**
     * Why [start] gave up, kept for whoever asks later.
     *
     * The reason is logged once at arming time and has rotated out of a reporter's buffer long
     * before they press anything, so a poke on a manager that never started said nothing at all.
     */
    @Volatile private var notStartedReason: String? = null

    /** The route waits on the daemon's answer, and a wake asked for meanwhile is held for it. */
    @Volatile private var measuringDaemon = false
    @Volatile private var enablingAndroidBluetooth = false
    private var bluetoothStartupJob: Job? = null
    // Bumped by stop() so a measurement that outlives its arming cannot start the next one.
    @Volatile private var measureGeneration = 0
    @Volatile private var wakeAwaitingModule = false
    // Set by closeAaListeners() so the AA accept loops can tell "we closed this on purpose
    // after a successful handoff" apart from a real socket error, for logging only.
    @Volatile private var aaListenersClosedForSession = false
    // Set when the accept loop died under us rather than being closed. Separate from the flag above
    // because the two need opposite repairs and the manager is still running through both.
    @Volatile private var aaListenerLost = false
    private var aaReopenJob: Job? = null
    private var aaReopenAttempts = 0
    // The phone ended the last session itself, so it is listened for rather than woken. Lifted by
    // the phone coming back, a manual poke, or a start(), never by time.
    @Volatile private var wakeStoodDown = false
    // When the last session ended, so the first poke after it can let the phone's WiFi settle.
    @Volatile private var sessionEndedAt = 0L

    /**
     * The radio coming back is the event a lost listener is really waiting for, and nothing else in
     * the app watches for it.
     */
    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) != BluetoothAdapter.STATE_ON) return
            if (!isRunning || !aaListenerLost) return
            aaReopenAttempts = 0
            val adapter = BluetoothHelper.getBluetoothAdapter(this@NativeAaHandshakeManager.context)
            if (adapter != null) reopenAaListener(adapter, "now this unit's Bluetooth is back on")
        }
    }
    private var btStateReceiverRegistered = false
    // Which device the "already have a hands-free link, not poking" line was last said about at info
    // level. Kept per device, not per run: a switch stands the incoming phone down while the line on
    // screen names the outgoing one, and one info line for the wrong phone hid that for a whole round.
    @Volatile private var handsFreeSkipLoggedFor: String? = null
    // When the hands-free stand-down for each device began, so HandsFreeWakeEscalationPolicy can
    // tell a phone that is merely slow from one whose radio will never raise the Bluetooth event
    // Android Auto re-triggers on. Cleared the moment a device stops being stood down.
    private val handsFreeStandDownSince = ConcurrentHashMap<String, Long>()
    @Volatile private var escalatedWakes = 0
    @Volatile private var lastEscalatedWakeAt = 0L
    @Volatile private var escalationSpentLoggedFor: String? = null
    // Until when each device is left alone after an escalated wake took its hands-free slot. The
    // ordinary loop would otherwise re-take it every pass, which is why one wake cost five minutes
    // of link rather than one: the link never got an uninterrupted window to come back.
    private val escalationProbeUntil = ConcurrentHashMap<String, Long>()
    @Volatile private var wakeProbeJob: Job? = null
    // The radio cycle that replaces the wake below API 33, and its own probe. Budgeted per arming
    // like the wake, because it costs every Bluetooth device on the unit a few seconds.
    @Volatile private var radioCycles = 0
    @Volatile private var lastRadioCycleAt = 0L
    @Volatile private var radioCycleJob: Job? = null
    // Until when each device is left alone after a cycle, so the ordinary loop does not poke away
    // the very link the cycle handed back 15 s later.
    private val radioCycleQuietUntil = ConcurrentHashMap<String, Long>()
    // Failed wake passes per device, and when the first of the current streak landed. A phone whose
    // own link is down is poked over and over with nothing to show for it, and on a stack that will
    // not raise that link itself the loop never ends: this is the evidence that earns one radio
    // cycle. Per arming, like every other budget here, and cleared by a poke that answers.
    private val deadLinkFailures = ConcurrentHashMap<String, Int>()
    private val deadLinkSince = ConcurrentHashMap<String, Long>()
    // One line per arming explaining why a streak that earned a cycle did not get one.
    @Volatile private var deadLinkBlockedLoggedFor: String? = null
    // Whether any poke pass this arming was stood down over a hands-free link. Only those armings
    // count towards re-measuring a DESTRUCTIVE verdict; one the phone never reached says nothing.
    @Volatile private var standDownReachedThisArming = false
    // The wake plan last stated, so the INFO line prints on a change only.
    @Volatile private var wakePlanLogged: String? = null
    // When this manager last closed a socket to each phone, so a Bluetooth loss that follows one
    // can be told apart from the phone leaving. See BtAutoDisconnectPolicy.
    private val ownSocketCloseAt = ConcurrentHashMap<String, Long>()

    /**
     * Publish one complete Wi-Fi configuration together with its withdrawal generation.
     * The sender uses the same snapshot for SSID, key, BSSID and STATIC/DYNAMIC policy;
     * a later withdrawal is still visible while the phone is joining that network.
     */
    private val credentialStore = WppCredentialStore()
    private val credentials: NativeNetworkCredentials? get() = credentialStore.current.credentials

    /**
     * Whether the user is on a screen the wake poke must not interrupt. Answered by the launcher;
     * the default is the safe one for anything that builds this class without an opinion.
     */
    @Volatile
    var userConfiguringProvider: () -> Boolean = { false }

    /** Told the phone's address when the credentials are handed over, so a later session can name its phone. */
    @Volatile
    var handoffPeerListener: ((String) -> Unit)? = null

    /** Told when a daemon measurement ends, so a verdict that waited on the route can settle. */
    @Volatile
    var onRouteMeasured: (() -> Unit)? = null

    // Said once per run of deferred passes, so a long stay in settings is one line rather than one
    // every fifteen seconds.
    @Volatile private var pokeDeferralLogged = false

    /**
     * The WPP-over-TCP listener. From Android Auto 17.4 the phone prefers to run the handshake
     * over TCP once it knows where to dial, and it learns that from the endpoint we advertise in
     * WifiVersionRequest. Started with the Bluetooth listeners so the endpoint we advertise is
     * always one something answers on.
     */
    private var wppTcpServer: WppTcpServer? = null
    private var pokeJob: Job? = null
    // Last (ssid, ip, bssid) triggerPoke() restarted for - dedupes redundant restarts when
    // WifiDirectManager redelivers the same credentials, which was starving the poke before it
    // could ever finish.
    private var lastPokeTriggerCredentials: Triple<String, String, String>? = null

    /** Whether the running wake loop was started with no credentials, by the early wake. */
    private var pokeLoopStartedEmpty = false

    /**
     * Set once an early wake brought the phone back to a head unit with no network to hand it.
     * Cleared when credentials arrive, so the ordinary credential-driven wake still runs.
     */
    @Volatile
    private var earlyWakeSpent = false
    // elapsedRealtime() when handleHandshake() started, or 0 when no exchange is running; lets
    // WifiDirectManager's join watchdog know a real exchange is in progress.
    //
    // [BUG_FIX] A stamp rather than a boolean, because handleHandshake() cannot be relied on to
    // clear it: on stacks where closing the socket does not unblock the wait for Type 2, the
    // coroutine never reaches its finally. Seen as three failed handshakes and zero "BT Handshake
    // socket closed." lines, with the old boolean stuck true for the rest of the process. See
    // NativeHandoffPolicy.isHandshaking.
    @Volatile private var handshakeStartedAt = 0L
    // True for the duration of a single pokeDevice() attempt (its socket.connect() call itself
    // can fire an OS-level ACL_CONNECTED broadcast before any real handshake starts) - see
    // isAttemptInFlight().
    @Volatile private var pokeAttemptInFlight = false
    // The address a poke is inside socket.connect() for, or null when none is. Narrower than
    // pokeAttemptInFlight, which stays true for the whole hold as well - see PokeOverlapPolicy.
    @Volatile private var pokeConnectingTo: String? = null
    // elapsedRealtime() when the last WifiInfoResponse (Type 3) went out, or 0 when no handoff is
    // settling. The phone spends the next several seconds associating, doing WPS and getting a
    // DHCP lease; see isHandoffSettling() and NativeHandoffPolicy.
    @Volatile private var handoffSettlingSince = 0L
    // The link of the handshake currently being served. Kept so a phone that gives up and
    // reconnects during a settle supersedes the stale one instead of running a second
    // handleHandshake() alongside it.
    @Volatile private var activeHandshakeLink: HandshakeLink? = null
    // The external-Bluetooth-module transport, when that is the route this unit takes. Non-null
    // only between start() and stop() on that route; it replaces the RFCOMM listeners entirely
    // rather than running beside them.
    @Volatile private var moduleCarrier: ExternalModuleCarrier? = null
    // A WPP lease may finish after its carrier ends; only its own arming may clear the stage.
    @Volatile private var hctStageOwner: Any? = null
    // The coroutine serving [activeHandshakeLink]. Closing a superseded handshake's link only
    // ends it on stacks where close() interrupts a pending read; some do not, and it runs on for
    // minutes. Cancelling cannot break a blocking JNI read either, but it does end every real
    // suspension point in the handshake. Do both; whichever the stack honours wins.
    @Volatile private var activeHandshakeJob: Job? = null
    // Name of the primary Bluetooth radio we listen and poke on, captured in start(). A field
    // rather than a local so the diagnostic below can name the radio the phone is ignoring.
    @Volatile private var localRadioName: String = "?"
    // [BUG_FIX] Wake pokes answered since the phone last landed a session, and whether it ever
    // opened the AA channel at all. "Poke succeeds, nothing comes back" makes a broken unit's log
    // identical to a healthy one waiting for the user, while the phone is in fact talking to the
    // unit's own OEM Bluetooth module. See NativeHandoffPolicy.shouldWarnPhoneNeverCallsBack.
    @Volatile private var pokesSinceLastAccept = 0
    @Volatile private var everAcceptedAaConnection = false
    // The same fact scoped to this arming. everAcceptedAaConnection answers "has this pairing ever
    // worked here" and so is never reset; the join watchdog needs "has the phone dialled since we
    // armed", or a reconnect attempt recreates groups for a phone that has not asked for one.
    @Volatile private var acceptedAaConnectionThisArming = false
    // [BUG_FIX] Handshakes that timed out waiting for Type 2, back to back. Where close() does not
    // interrupt a pending read each one strands a Dispatchers.IO thread forever, so this bounds
    // how many we are willing to strand. See NativeHandoffPolicy.shouldServeHandshake.
    @Volatile private var consecutiveHandshakeFailures = 0
    // Whether the "not serving handshakes" warning has already been logged for the current
    // backoff, so a phone retrying every ~12 s does not repeat the long explanation each time.
    @Volatile private var loggedHandshakeBackoff = false
    // Handshakes the phone answered in full and then reported it could not join. Invisible to
    // consecutiveHandshakeFailures, which only counts the ones the phone was silent through.
    // See JoinRefusalPolicy.
    @Volatile private var consecutiveJoinRefusals = 0
    // When the last of those landed, so the widened gap can be waited by whichever wake round is
    // alive rather than only by the loop that earned it.
    @Volatile private var lastJoinRefusalAtMs = 0L
    // Joins each phone reported on the hotspot transport that opened no session, by address. The first
    // NativeHandoffPolicy.MAX_FAST_REWAKES get the short wait. Per phone, so a phone backed off after
    // its own does not spend the next phone's. Cleared with the join refusals.
    private val joinsWithoutSession = ConcurrentHashMap<String, Int>()

    private fun joinsFor(mac: String?): Int = joinsWithoutSession[mac.orEmpty().uppercase()] ?: 0

    /** Whether the driver selection UI prompt is currently presented to the user. */
    @Volatile var isSelectionPromptActive: Boolean = false
        private set
    /** When the prompt went up, so one nobody answers cannot hold the wake poke off for good. */
    @Volatile private var selectionPromptShownAt = 0L
    /** Whether the poke loop has already said it is holding for this prompt. */
    @Volatile private var promptHoldLogged = false
    /** Whether the driver selection UI was explicitly canceled by the user (stops the poke). */
    @Volatile var isSelectionCanceled: Boolean = false
        private set
    /** When the user cancelled, so the refusal window can expire. */
    @Volatile private var selectionCanceledAt = 0L
    /** Whether a poke aimed at one chosen phone owns the poke slot. */
    @Volatile private var manualPokeInFlight = false
    /** The phone the last connected poke was refused by, or null. Read by the chosen phone's wake loop. */
    @Volatile private var lastPokeRefusedMac: String? = null
    /** The phone that last raised the hands-free refusal record, so another phone's link does not clear it. */
    @Volatile private var handsFreeRefuserMac: String? = null
    /**
     * The chosen phone that still refuses after its ordinary rounds, so the wake plan asks it at its own slow gap.
     * Written only by compareAndSet. A clear moves the stamp, so a round that read it before cannot write it back.
     */
    private val refusingPick = AtomicStampedReference<HandsFreeRefusalPolicy.RefusingPick?>(null, 0)
    /** Whether a wake loop found the slot taken during this chosen wake, set before the pick may refuse. */
    @Volatile private var wakeLoopWaited = false

    /** The peer of the handshake in flight, learned if a wireless session forms; cleared when none can. */
    @Volatile private var phoneAwaitingSession: String? = null
    /** When a target device is selected, only this MAC is allowed to proceed. */
    @Volatile var pendingSelectionTargetMac: String? = null
        private set
    /** When that choice was made, so its exclusive window can expire. */
    @Volatile private var selectionTargetSetAt = 0L
    /** Whether the user picked that phone, and what its wake rounds have shown since. */
    @Volatile private var chosenExplicit = false
    /** Whether that pick came from outside the selector (the WiFi button, a task), not the driver. */
    @Volatile private var chosenFromPlan = false
    @Volatile private var chosenWakeAnswered = false
    @Volatile private var chosenWakeUnanswered = false
    /** The phone a driver switch moved away from, refused until somebody is chosen. */
    @Volatile private var switchedAwayFromMac: String? = null
    /** When that switch was asked for, so its refusal window can expire. */
    @Volatile private var driverSwitchStartedAt = 0L
    /** Refusals since the accept gate last let somebody in, and who the last one was. */
    @Volatile private var gateRefusalCount = 0
    @Volatile private var lastRefusedMac: String? = null
    @Volatile private var refusalSpokenAt = 0L
    /** Last dial of each listed phone, so a lower phone can tell a higher one is still trying. */
    private val listDialSeenAt = ConcurrentHashMap<String, Long>()
    /** The Phones list hold. Written only by compareAndSet, so a dial that read it before a clear cannot write it back. */
    private val listHold = AtomicReference(NativeDriverSelectionPolicy.ListHoldState())
    /** "Always" admission: the return window and the admitted phone. Moves through [updateAdmission]. */
    private val alwaysAdmission = AtomicReference(NativeDriverSelectionPolicy.AlwaysAdmission())
    /** The wake poke's socket while it blocks in connect() or holds. Closing it aborts the connect at once. */
    private val pokeSocketInFlight = AtomicReference<BluetoothSocket?>(null)
    /** RFCOMM sockets of held phones, one per MAC: the phone times out and re-dials, which closes the older one. */
    private val heldLinks = ConcurrentHashMap<String, BluetoothSocket>()
    /** Phones of the plan that refused the hands-free link, so the loop asks them at the slow gap too. */
    private val planRefusals = ConcurrentHashMap<String, HandsFreeRefusalPolicy.RefusingPick>()

    private fun updateAdmission(change: (NativeDriverSelectionPolicy.AlwaysAdmission) -> NativeDriverSelectionPolicy.AlwaysAdmission) {
        synchronized(alwaysAdmission) { alwaysAdmission.set(change(alwaysAdmission.get())) }
    }

    /** Decides [remote] and applies [onAdmit] under one lock, so a pick cannot land between the two. */
    private fun admitAtomically(
        remote: String?,
        now: Long,
        onHold: (NativeDriverSelectionPolicy.AlwaysAdmission) -> NativeDriverSelectionPolicy.AlwaysAdmission = { it },
        onAdmit: (NativeDriverSelectionPolicy.AlwaysAdmission) -> NativeDriverSelectionPolicy.AlwaysAdmission
    ): NativeDriverSelectionPolicy.Admission {
        var verdict = NativeDriverSelectionPolicy.Admission.ASK_GATE
        updateAdmission { state ->
            verdict = admissionFor(remote, now)
            when (verdict) {
                NativeDriverSelectionPolicy.Admission.ADMIT -> onAdmit(state)
                NativeDriverSelectionPolicy.Admission.HOLD -> onHold(state)
                NativeDriverSelectionPolicy.Admission.ASK_GATE -> state
            }
        }
        return verdict
    }

    /** The one mode read for the 5288 and 5299 gates; [moduleCarrier] is volatile, as they run off Main. */
    private fun gateMode() =
        NativeDriverSelectionPolicy.gateMode(settings.nativeDriverSelectionMode, moduleCarrier != null)

    /** What the "Always" gate says about [remote]; the return phone counts only while its window is live. */
    private fun admissionFor(remote: String?, now: Long): NativeDriverSelectionPolicy.Admission =
        NativeDriverSelectionPolicy.admission(
            gateMode(), remote, pendingSelectionTargetMac, alwaysAdmission.get().returnMacAt(now)
        )

    /** Whether a client on 5288 may claim the connection; the loopback client of Self Mode always may. */
    fun admitsAapClient(peer: java.net.InetAddress): Boolean {
        val mode = gateMode()
        val ip = peer.hostAddress.orEmpty()
        val loopback = peer.isLoopbackAddress
        val now = SystemClock.elapsedRealtime()
        val handoffPeer = handoffPeerAddress() ?: phoneAwaitingSession
        if (mode == NativeDriverSelectionPolicy.Mode.AUTO) {
            // Only a phone with a listed IP is asked; an unknown IP gets in, so a unit with no driver is never left with no session.
            val state = alwaysAdmission.get()
            val phone = NativeDriverSelectionPolicy.autoClientPhone(mode, ip, loopback, state.handoffIp, handoffPeer, state.phoneAt(ip))
            if (phone != null && !autoGateAdmitsKnown(phone, ip, now, countsAsDial = true)) return false
            updateAdmission { it.clientAdmitted(mode, ip, loopback, now) }
            return true
        }
        var admitted = false
        updateAdmission { state ->
            // Only the pick's (or the return phone's) handoff opens 5288, not one the pick moved away from.
            val outstanding = NativeDriverSelectionPolicy.handoffIsAdmitted(
                mode, handoffPeer, pendingSelectionTargetMac, state.returnMacAt(now)
            )
            admitted = NativeDriverSelectionPolicy.admitsProjectionClient(
                mode, ip, loopback, outstanding, state.handoffIp, state.returnIpAt(now), state.otherPhones.values
            )
            if (admitted) state.clientAdmitted(mode, ip, loopback, now) else state
        }
        return admitted
    }

    /** Drops the IPs kept for held phones; the last session's phone and an old TCP pick stay listed. */
    private fun noteHandoffEnded() {
        updateAdmission { state ->
            val next = state.handoffEnded()
            val dropped = state.otherPhones.size - next.otherPhones.size
            if (dropped > 0) {
                AppLog.i("NativeAA: the handoff is over, so $dropped IPs kept for held phones are dropped (${next.otherPhones.size} kept)")
            }
            next
        }
    }

    /** Keeps a held phone's socket open and silent; the phone's own timeout makes it dial again. */
    private fun parkHeldPhone(remote: String, socket: BluetoothSocket) {
        heldLinks.put(remote.uppercase(), socket)?.let { closePhoneSocket(it) }
    }

    private fun closeHeldLinks(mac: String? = null) {
        if (mac != null) {
            heldLinks.remove(mac.uppercase())?.let { closePhoneSocket(it) }
        } else {
            heldLinks.keys.toList().forEach { key -> heldLinks.remove(key)?.let { closePhoneSocket(it) } }
        }
    }

    /** Stops the handshake in flight when a hand pick moved the pick off its phone. Idempotent. */
    private fun stopHandshakeOfOldPick(pickMac: String, handPick: Boolean) {
        val link = activeHandshakeLink ?: return
        val claimed = commManager.isConnected ||
            commManager.connectionState.value is CommManager.ConnectionState.Connecting
        if (!NativeDriverSelectionPolicy.stopsHandshakeOnPick(settings.nativeDriverSelectionMode, link.peerAddress, pickMac, claimed, handPick)) return
        if (activeHandshakeLink !== link) return
        AppLog.i("NativeAA: the driver picked another phone, so the handshake in flight is stopped")
        val job = activeHandshakeJob
        // Ownership goes first, as in a supersede, so the old finally cannot write the new pick's state.
        activeHandshakeLink = null
        activeHandshakeJob = null
        handshakeStartedAt = 0L
        handoffSettlingSince = 0L
        if (phoneAwaitingSession.equals(link.peerAddress, ignoreCase = true)) phoneAwaitingSession = null
        job?.cancel()
        closePhoneLink(link)
    }

    /** Forgets the chosen driver and everything its wake learned. */
    private fun clearChosenDriver() {
        updateAdmission { pendingSelectionTargetMac = null; it.chosenCleared() }
        selectionTargetSetAt = 0L
        chosenExplicit = false
        chosenFromPlan = false
        chosenWakeAnswered = false
        chosenWakeUnanswered = false
        clearRefusingPick()
    }

    /**
     * Drops the refusing pick and moves the stamp. With [onlyMac] it drops only that phone's, and
     * moves the stamp when none stands, so a round that read the empty field cannot write it back.
     */
    private fun clearRefusingPick(onlyMac: String? = null) {
        val stamp = IntArray(1)
        while (true) {
            val pick = refusingPick.get(stamp)
            if (onlyMac != null && pick != null && !pick.mac.equals(onlyMac, ignoreCase = true)) return
            if (refusingPick.compareAndSet(pick, null, stamp[0], stamp[0] + 1)) return
        }
    }

    /** Past its hour a refusing pick is an ordinary phone again. */
    private fun dropExpiredRefusingPick() {
        val stamp = IntArray(1)
        val pick = refusingPick.get(stamp) ?: return
        if (HandsFreeRefusalPolicy.keepsAsking(pick.firstRefusalAtMs, SystemClock.elapsedRealtime())) return
        if (refusingPick.compareAndSet(pick, null, stamp[0], stamp[0] + 1)) {
            AppLog.i("NativeAA: ${deviceLabel(pick.mac)} refused the hands-free link for an hour, so the wake plan asks it like any phone again.")
        }
    }

    /** Writes [change] of the refusing pick unless it was cleared since [stamp] was read. Returns false when it was. */
    private inline fun changeRefusingPick(
        stamp: Int,
        change: (HandsFreeRefusalPolicy.RefusingPick?) -> HandsFreeRefusalPolicy.RefusingPick?
    ): Boolean {
        val now = IntArray(1)
        while (true) {
            val pick = refusingPick.get(now)
            if (now[0] != stamp) return false
            if (refusingPick.compareAndSet(pick, change(pick), stamp, stamp)) return true
        }
    }

    /**
     * Targets a specific driver device, ending the prompt window and waking only that device.
     */
    fun selectDriver(mac: String, explicit: Boolean, fromPlan: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            (moduleCarrier as? HctWppOwner.Client)?.let { carrier ->
                val accepted = carrier.requestWakeFor(mac, allowReplacePending = explicit) {
                    commitDriverSelection(mac, explicit, fromPlan)
                    wakeStoodDown = false
                    sessionEndedAt = 0L
                    resetHandshakeBackoff()
                    resetJoinRefusals()
                }
                if (!accepted) {
                    // Resolved UI selections close the picker even when the target is held.
                    // On success its hold is released inside the admission transaction; doing
                    // that earlier would let incoming AA reserve opening against the old target.
                    clearSelectionPrompt()
                    ToastUtils.showToast(context, context.getString(R.string.hct_aa_selection_pending),
                        Toast.LENGTH_LONG, force = true)
                }
                return
            }
        }
        commitDriverSelection(mac, explicit, fromPlan)
        manualPoke(mac)
    }

    private fun commitDriverSelection(mac: String, explicit: Boolean, fromPlan: Boolean) {
        AppLog.i("NativeAA: Driver selected: $mac (${if (explicit) "explicit" else "automatic"} pick)")
        clearSelectionPrompt()
        isSelectionCanceled = false
        selectionCanceledAt = 0L
        // Reset and set under the admission lock: a 5299 tick in between would keep the old pick's state.
        val mode = settings.nativeDriverSelectionMode
        val handPick = NativeDriverSelectionPolicy.handPick(mode, explicit, fromPlan)
        updateAdmission { pendingSelectionTargetMac = mac; it.pickChanged(mac, handPick, mode == NativeDriverSelectionPolicy.Mode.AUTO) }
        closeHeldLinks(mac)
        stopHandshakeOfOldPick(mac, handPick)
        selectionTargetSetAt = SystemClock.elapsedRealtime()
        chosenExplicit = explicit
        chosenFromPlan = fromPlan
        chosenWakeAnswered = false
        chosenWakeUnanswered = false
        clearRefusingPick()
        // Heads the learned phones on this unit's own radio, so the next loop pass starts with it.
        if (explicit && moduleCarrier == null) {
            if (WakePlanPolicy.learnsExplicitPick(unpinnedVerdict(mac), fromPlan)) {
                settings.nativeLearnedPhones = WakePlanPolicy.movedToFront(settings.nativeLearnedPhones, mac)
            } else if (fromPlan) {
                AppLog.i("NativeAA: ${deviceLabel(mac)} is not learned before a session: the driver did not pick it in the selector.")
            } else {
                AppLog.i("NativeAA: ${deviceLabel(mac)} is not learned: its records do not say phone.")
            }
        }
        // The switch-away stamps survive the pick: choosing a driver does not authorize
        // the phone just left to reconnect immediately.
        clearGateRefusals()
    }

    /**
     * The user asked to hand the session to a different phone.
     *
     * [previousMac] is the one projecting now. Ending the session reopens the Android Auto
     * listeners, so without this it simply reconnects before the driver has picked anybody.
     */
    fun beginDriverSwitch(previousMac: String) {
        // The session's own phone when known: the last RFCOMM phone is a guess, and empty after a WPP-only session.
        var left: String? = null
        updateAdmission { left = it.leftPhone(previousMac); if (left == null) it else it.switchedFrom() }
        val leftMac = left ?: return
        switchedAwayFromMac = leftMac
        AppLog.i("NativeAA: a driver switch is starting, so $leftMac is not let straight back in.")
        driverSwitchStartedAt = SystemClock.elapsedRealtime()
        clearChosenDriver()
        clearGateRefusals()
        clearListHold()
    }

    /**
     * The driver prompt is on screen. Holds the automated poke off, but only for a bounded window:
     * see [NativeDriverSelectionPolicy.promptDeferralMs].
     */
    fun onSelectionPromptShown() {
        isSelectionPromptActive = true
        selectionPromptShownAt = SystemClock.elapsedRealtime()
        isSelectionCanceled = false
        selectionCanceledAt = 0L
        promptHoldLogged = false
    }

    /**
     * The prompt left the screen without a choice. Backgrounding the app dismisses the dialog
     * without cancelling it, and that used to leave the accept gate shut on every phone.
     */
    fun onSelectionPromptDismissed() {
        if (!isSelectionPromptActive) return
        AppLog.i("NativeAA: the driver prompt is gone without a choice — the accept gate is open again.")
        clearSelectionPrompt()
    }

    /**
     * A phone arriving over Bluetooth is a driver asking for a session, so a cancel from an earlier
     * prompt does not outlive it.
     */
    fun clearSelectionCancel() {
        if (!isSelectionCanceled) return
        AppLog.i("NativeAA: a phone arrived over Bluetooth — the cancelled prompt no longer stands.")
        isSelectionCanceled = false
        selectionCanceledAt = 0L
    }

    private fun clearSelectionPrompt() {
        isSelectionPromptActive = false
        selectionPromptShownAt = 0L
    }

    /** Every driver-selection flag, back to how start() found them. */
    private fun resetSelectionState() {
        clearSelectionPrompt()
        isSelectionCanceled = false
        selectionCanceledAt = 0L
        clearChosenDriver()
        clearDriverSwitch()
        clearGateRefusals()
        clearListHold()
        planRefusals.clear()
        // A restart can renumber the group, so no IP survives it.
        updateAdmission { NativeDriverSelectionPolicy.AlwaysAdmission() }
    }

    /** Forgets the dials and the hold of the Phones list, so the next arming starts clean. */
    private fun clearListHold() {
        listDialSeenAt.clear()
        listHold.set(NativeDriverSelectionPolicy.ListHoldState())
    }

    /** The switch is over, however it ended. */
    private fun clearDriverSwitch() {
        switchedAwayFromMac = null
        driverSwitchStartedAt = 0L
    }

    /**
     * Refuse a phone at the accept gate: the first attempt of each is logged, the rest counted and
     * restated once a minute.
     *
     * A refused phone retries RFCOMM every 150 ms or so, which wrote 602 identical lines into one
     * 2.5 minute window on the rig.
     */
    private fun refuseAtGate(remoteAddress: String, message: String): Boolean {
        gateRefusalCount++
        val now = SystemClock.elapsedRealtime()
        if (!remoteAddress.equals(lastRefusedMac, ignoreCase = true)) {
            lastRefusedMac = remoteAddress
            refusalSpokenAt = now
            AppLog.i(message)
        } else if (NativeDriverSelectionPolicy.shouldRestateRefusal(now - refusalSpokenAt)) {
            refusalSpokenAt = now
            AppLog.i("NativeAA: $remoteAddress has been turned away $gateRefusalCount times since the gate closed.")
        }
        return false
    }

    /** The gate is open again. Say how many attempts it turned away first. */
    private fun clearGateRefusals(logSummary: Boolean = false) {
        if (logSummary && gateRefusalCount > 1) {
            AppLog.i("NativeAA: turned away $gateRefusalCount connection attempts before this one.")
        }
        gateRefusalCount = 0
        lastRefusedMac = null
        refusalSpokenAt = 0L
    }

    /** Whether an unanswered prompt has held the poke off for as long as it is allowed to. */
    private fun selectionPromptExpired(now: Long): Boolean =
        selectionPromptShownAt != 0L &&
            now - selectionPromptShownAt >=
            NativeDriverSelectionPolicy.promptDeferralMs(settings.nativeDriverSelectionTimeoutSec)

    /**
     * Cancels any active poke because the user explicitly cancelled the prompt.
     *
     * Cancel means "stop waking me", and it stops the poke for as long as the flag stands. It does
     * not deafen the unit: the refusal window in [shouldAcceptHandshake] is one poke cycle, so a
     * phone dialling us after that is accepted.
     */
    fun cancelPoke() {
        AppLog.i("NativeAA: cancelPoke() called — user explicitly canceled driver selection.")
        clearSelectionPrompt()
        isSelectionCanceled = true
        selectionCanceledAt = SystemClock.elapsedRealtime()
        updateAdmission { it.userEnded() }
        clearChosenDriver()
        clearDriverSwitch()
        clearGateRefusals()
        pokeJob?.cancel()
        pokeJob = null
        closePokeSocket()
    }

    /** Closes the poke's socket so a blocked connect() throws now. Always after the job is cancelled. */
    private fun closePokeSocket() {
        pokeSocketInFlight.getAndSet(null)?.let { closePhoneSocket(it) }
    }

    /**
     * Determines whether an incoming Bluetooth RFCOMM connection from a phone should be accepted.
     */
    fun shouldAcceptHandshake(remoteAddress: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val mode = settings.nativeDriverSelectionMode
        // Recorded before any refusal, so a higher phone the prompt turns away still counts as here.
        noteDial(remoteAddress, now)
        // In "Always" nothing below runs: only the pick or the return phone gets in.
        when (admitAtomically(remoteAddress, now) { it.admitted(mode, remoteAddress) }) {
            NativeDriverSelectionPolicy.Admission.HOLD -> return refuseAtGate(
                remoteAddress, "NativeAA: holding $remoteAddress: the driver has not picked it"
            )
            NativeDriverSelectionPolicy.Admission.ADMIT -> {
                clearGateRefusals(logSummary = true)
                return true
            }
            NativeDriverSelectionPolicy.Admission.ASK_GATE -> Unit
        }
        if (!autoGateAdmits(remoteAddress, now, countsAsDial = true)) return false
        if (remoteAddress.isNotEmpty()) updateAdmission { it.admitted(mode, remoteAddress) }
        return true
    }

    /** Stamps a listed phone's dial, so a lower phone can tell a higher one is still trying. */
    private fun noteDial(remoteAddress: String, now: Long) {
        if (remoteAddress.isNotEmpty() && settings.nativePhonesList.any { it.equals(remoteAddress, ignoreCase = true) }) {
            listDialSeenAt[remoteAddress.uppercase()] = now
        }
    }

    /**
     * The timed gate of AUTO, shared by RFCOMM, 5299 and 5288: cancel window, prompt, switch and Phones list.
     * With [countsAsDial] false a refusal is silent and uncounted, so a tick of one exchange is not a new dial.
     */
    private fun autoGateAdmits(remoteAddress: String, now: Long, countsAsDial: Boolean): Boolean {
        fun refuse(message: String): Boolean = if (countsAsDial) refuseAtGate(remoteAddress, message) else false
        if (isSelectionCanceled) {
            if (now - selectionCanceledAt < NativeDriverSelectionPolicy.CANCEL_REFUSAL_MS) {
                return refuse("NativeAA: User explicitly canceled driver selection — refusing connection from $remoteAddress")
            }
            // A phone opening the Android Auto UUID this long after the cancel is the driver asking
            // for a session on the phone, not our poke arriving late.
            AppLog.i("NativeAA: the cancelled prompt has expired — accepting $remoteAddress.")
            isSelectionCanceled = false
            selectionCanceledAt = 0L
        }
        if (isSelectionPromptActive) {
            if (selectionPromptExpired(now)) {
                // Falls through rather than returning: an expired prompt used to skip the switch
                // gate, so the phone a switch moved away from could come back through it.
                AppLog.i("NativeAA: the driver prompt has been unanswered too long — accepting $remoteAddress.")
                clearSelectionPrompt()
            } else {
                val target = pendingSelectionTargetMac
                if (target == null || (remoteAddress.isNotEmpty() && !remoteAddress.equals(target, ignoreCase = true))) {
                    return refuse("NativeAA: Selection prompt active (target=$target) — refusing connection from $remoteAddress")
                }
            }
        }
        // After a lapse, a handshake in flight can be another phone's, so only the chosen phone's
        // own handshake holds the lock past the floor.
        val chosenWakeActive = manualPokeInFlight || isHandshakeInFlight() || isHandoffSettling()
        val handshakePeer = if (isHandshakeInFlight() || isHandoffSettling()) activeHandshakeLink?.peerAddress else null
        when (NativeDriverSelectionPolicy.switchGate(
            remoteMac = remoteAddress,
            chosenMac = pendingSelectionTargetMac,
            chosenAgeMs = now - selectionTargetSetAt,
            switchedAwayFrom = switchedAwayFromMac,
            switchAgeMs = now - driverSwitchStartedAt,
            chosenWakeActive = chosenWakeActive,
            chosenExplicit = chosenExplicit,
            chosenWakeUnanswered = chosenWakeUnanswered,
            handshakePeerMac = handshakePeer
        )) {
            NativeDriverSelectionPolicy.SwitchGate.WRONG_PHONE -> return refuse(
                "NativeAA: the driver chose $pendingSelectionTargetMac, so $remoteAddress waits until that phone has had its turn."
            )
            NativeDriverSelectionPolicy.SwitchGate.SWITCHED_AWAY -> return refuse(
                "NativeAA: $remoteAddress is the phone this switch moved away from, so it is not let back in yet."
            )
            NativeDriverSelectionPolicy.SwitchGate.ACCEPT -> {
                if (holdForHigherPhone(remoteAddress, now, countsAsDial)) return false
                clearGateRefusals(logSummary = true)
            }
        }
        return true
    }

    /**
     * A lower or unlisted phone waits while a higher phone of the Phones list is linked, dialling
     * or connecting. Refused here, not held on a socket; the phone redials and gets in after the
     * ceiling. Returns true when it refuses, and says so once at the start and once at the end.
     */
    private fun holdForHigherPhone(remoteAddress: String, now: Long, countsAsDial: Boolean): Boolean {
        val list = settings.nativePhonesList
        // An external module's phones are bonded to the module, so their links are unreadable here.
        // A phone with no MAC has no place in the list, so it waits for no listed phone (itself included).
        if (moduleCarrier != null || list.isEmpty() || remoteAddress.isEmpty() || remoteAddress == NativeDriverSelectionPolicy.UNNAMED_PHONE) return false
        val adapter = BluetoothHelper.getBluetoothAdapter(context)
        val linked = HashSet<String>()
        // An unpaired phone can neither dial nor be woken, so nobody waits for it; an unreadable bond rules nothing out.
        val unpaired = HashSet<String>()
        for (mac in NativeDriverSelectionPolicy.phonesAbove(remoteAddress, list)) {
            val bond = adapter?.let { bondReadingFor(it, mac) }
            if (bond == BluetoothWakePolicy.BondReading.NOT_BONDED || bond == BluetoothWakePolicy.BondReading.MALFORMED) unpaired.add(mac)
            val device = try { adapter?.getRemoteDevice(mac) } catch (_: Exception) { null } ?: continue
            if (BluetoothHelper.deviceConnectionState(device) == true) linked.add(mac)
        }
        val dialAge = HashMap<String, Long>()
        for ((mac, at) in listDialSeenAt) dialAge[mac] = now - at
        val switchedAway = switchedAwayFromMac?.takeIf {
            now - driverSwitchStartedAt < NativeDriverSelectionPolicy.SWITCH_AWAY_REFUSAL_MS
        }
        val prior = listHold.get()
        val pick = if (chosenExplicit) pendingSelectionTargetMac else null
        val hold = NativeDriverSelectionPolicy.listHoldFor(
            remoteMac = remoteAddress,
            phonesList = list,
            explicitPickMac = pick,
            switchedAwayFrom = switchedAway,
            linked = linked,
            dialAgeMs = dialAge,
            handshakePeerMac = handoffPeerAddress(),
            holdAgeMs = prior.holdAgeMs(remoteAddress, now),
            ruledOut = unpaired
        )
        // A phone the wake plan poked and that stayed silent is ruled out: nobody waits for it.
        val backedOff = WakeBackoffs.snapshot()
        val graceAbove = NativeDriverSelectionPolicy.graceFor(
            remoteMac = remoteAddress,
            phonesList = list,
            explicitPickMac = pick,
            switchedAwayFrom = switchedAway,
            ruledOut = list.filterTo(HashSet(unpaired)) { WakePlanPolicy.isBackedOff(it, backedOff, now) }
        )
        val turn = NativeDriverSelectionPolicy.listHoldStep(
            prior, remoteAddress, hold, now, graceAbove, picked = pick.equals(remoteAddress, ignoreCase = true)
        )
        // An unchanged step returns prior itself. A lost race says nothing: the phone redials and reads the fresh state.
        if (turn.state !== prior && !listHold.compareAndSet(prior, turn.state)) {
            if (countsAsDial) gateRefusalCount++
            return true
        }
        val ceilingMs = NativeDriverSelectionPolicy.LIST_HOLD_MS
        val graceMs = NativeDriverSelectionPolicy.LIST_GRACE_MS
        val higher = turn.above.orEmpty()
        when (turn.step) {
            NativeDriverSelectionPolicy.HoldStep.NONE -> return false
            NativeDriverSelectionPolicy.HoldStep.END_CEILING -> {
                AppLog.i("NativeAA: ${deviceLabel(higher)} did not connect within ${ceilingMs / 1000}s, so ${deviceLabel(remoteAddress)} is let in.")
                return false
            }
            // The driver picked this phone: no "no longer here" line, the higher phone may still be linked.
            NativeDriverSelectionPolicy.HoldStep.END_PICKED -> return false
            NativeDriverSelectionPolicy.HoldStep.END_EARLY -> {
                AppLog.i("NativeAA: ${deviceLabel(higher)} is no longer here, so ${deviceLabel(remoteAddress)} is let in.")
                return false
            }
            NativeDriverSelectionPolicy.HoldStep.GRACE_START -> {
                AppLog.i("NativeAA: ${deviceLabel(remoteAddress)} waits up to ${graceMs / 1000}s, in case ${deviceLabel(higher)} is here: it is higher in the Phones list.")
                if (countsAsDial) gateRefusalCount++
                return true
            }
            NativeDriverSelectionPolicy.HoldStep.GRACE_KEEP -> {
                if (countsAsDial) gateRefusalCount++
                return true
            }
            NativeDriverSelectionPolicy.HoldStep.GRACE_END -> {
                AppLog.i("NativeAA: no higher phone dialled within ${graceMs / 1000}s, so ${deviceLabel(remoteAddress)} is let in.")
                return false
            }
            NativeDriverSelectionPolicy.HoldStep.START, NativeDriverSelectionPolicy.HoldStep.KEEP -> Unit
        }
        if (hold == null) return false
        // A held or told phone's line comes once per phone and leaves lastRefusedMac alone, so two phones do not flood.
        if (countsAsDial) gateRefusalCount++
        val told = turn.state.told.size > prior.told.size
        if (turn.step == NativeDriverSelectionPolicy.HoldStep.START || told) AppLog.i(holdLine(remoteAddress, hold))
        return true
    }

    private fun holdLine(remoteAddress: String, hold: NativeDriverSelectionPolicy.ListHold): String {
        val reason = when (hold.by) {
            NativeDriverSelectionPolicy.HereBy.LINKED -> "is connected over Bluetooth"
            NativeDriverSelectionPolicy.HereBy.DIALLED ->
                "dialled in the last ${NativeDriverSelectionPolicy.LIST_DIAL_PRESENT_MS / 1000}s"
            NativeDriverSelectionPolicy.HereBy.CONNECTING -> "is connecting"
        }
        return "NativeAA: ${deviceLabel(remoteAddress)} waits up to ${NativeDriverSelectionPolicy.LIST_HOLD_MS / 1000}s, because " +
            "${deviceLabel(hold.above)} is higher in the Phones list and $reason."
    }

    /** Polls until the AAP TCP port is bound, or [timeoutMs] passes. */
    private suspend fun awaitWirelessServerListening(timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (launcher.isWirelessServerListening()) return true
            if (SystemClock.elapsedRealtime() >= deadline) return false
            delay(250)
        }
    }

    /**
     * Updates the WiFi credentials that will be sent to the phone during the next handshake.
     */
    fun updateWifiCredentials(
        ssid: String,
        psk: String,
        ip: String,
        bssid: String,
        identity: GroupIdentityStability,
    ) {
        AppLog.i("NativeAA: Credentials updated. SSID=$ssid, IP=$ip, BSSID=$bssid, identity stable=${GroupIdentityStabilityPolicy.label(identity)}")
        credentialStore.publish(NativeNetworkCredentials(ssid, psk, ip, bssid, identity))
        earlyWakeSpent = false
    }

    /** Clears cached credentials so an in-progress wait doesn't hand out stale ones for a group
     *  that's about to be torn down. */
    fun invalidateCredentials() {
        credentialStore.withdraw()
        // Said before every teardown of our network, which renumbers its phones.
        updateAdmission { state ->
            if (state.otherPhones.isNotEmpty()) {
                AppLog.i("NativeAA: the network is going away, so the ${state.otherPhones.size} IPs kept for other phones are dropped")
            }
            state.groupLost()
        }
    }

    // isRunning alone isn't enough once closeAaListeners() can close the AA_UUID listener while
    // leaving the manager otherwise running (HFP stays up) — callers like AutoStartReceiver's
    // BT-reconnect re-arm need to know whether a connection can actually be accepted right now,
    // not just whether the manager was start()ed. See the "Re-arm on Bluetooth reconnect" fix
    // this restores the invariant for: isActive() must mean "genuinely able to accept," not
    // "believed to be running."
    fun isActive(): Boolean = isRunning && !aaListenersClosedForSession && !aaListenerLost

    /**
     * Whether the handshake servers were ever brought up, as opposed to [isActive]'s "can accept a
     * connection right now". The two answers need different repairs: a closed listener is reopened
     * by [rearmForNextSession], and only [start] can help one that was never opened.
     */
    fun isStarted(): Boolean = isRunning

    /** Why a poke-path wait gave up at once, in the words of the state it actually found. */
    private fun pokeNotReadyReason(): String? = when {
        !isRunning -> "the handshake servers are not running" + (notStartedReason?.let { " ($it)" } ?: "")
        aaListenersClosedForSession -> "the Android Auto listeners are closed after the last session"
        aaListenerLost -> "the Android Auto listener was lost when this unit's Bluetooth went away"
        else -> null
    }

    /** Why [start] gave up, for a caller that found [isStarted] false and has to say something useful. */
    fun notStartedReason(): String? = notStartedReason

    fun isHandshakeInFlight(): Boolean =
        NativeHandoffPolicy.isHandshaking(handshakeStartedAt, SystemClock.elapsedRealtime())

    /** The phone whose handshake or join is under way, or null when none is. */
    fun handoffPeerAddress(): String? =
        if (isHandshakeInFlight() || isHandoffSettling()) activeHandshakeLink?.peerAddress?.takeIf { it.isNotEmpty() } else null

    /**
     * True between delivering the WiFi credentials (Type 3) and the phone's TCP session actually
     * landing — the window in which it is still associating, doing WPS and getting a DHCP lease.
     *
     * [isHandshakeInFlight] deliberately goes false the instant Type 3 is written, because the
     * *credential exchange* is done at that point. The phone's work is not: measured joining the
     * group 0.73 s after Type 3 and still without an IP 2.4 s later. Anything that must not disturb
     * the phone mid-join — the wake poke, the BT auto-start re-arm, WifiDirectManager's join
     * watchdog — has to check this, not isHandshakeInFlight().
     */
    fun isHandoffSettling(): Boolean =
        NativeHandoffPolicy.isSettling(handoffSettlingSince, SystemClock.elapsedRealtime())

    /**
     * Whether the phone has ever opened the Android Auto channel on this unit, for the whole
     * process. Kept across a re-arm on purpose, so this answers "has this pairing ever worked
     * here", not "has it worked since the last mode change".
     */
    fun hasPhoneEverOpenedAaChannel(): Boolean = everAcceptedAaConnection

    /**
     * Whether the phone has opened the Android Auto channel since this manager was armed. What the
     * join watchdog asks: a group recreate repairs a phone that took credentials and could not join,
     * and on a fresh arming a phone that has not dialled has taken none, whatever it did last time.
     */
    fun hasPhoneOpenedAaChannelThisArming(): Boolean = acceptedAaConnectionThisArming

    /** Wake pokes sent since the phone last landed a session. Reset by a session, not by an RFCOMM
     *  accept: a phone that dials and never joins is exactly what the stale-group watchdog wants. */
    fun unansweredPokeCount(): Int = pokesSinceLastAccept

    /**
     * What a setup QR would carry right now, or null while nothing has been resolved.
     *
     * The live network and the live port, never the settings behind them: the QR writes a record on
     * the phone that outlives this session, so it may only name what something is actually
     * answering on. The Bluetooth address is the exception, being an identity rather than a route.
     * [ProjectionQrPolicy] decides whether that is enough.
     */
    @SuppressLint("MissingPermission")
    fun projectionQrSnapshot(): ProjectionQrSnapshot {
        val creds = credentials
        val adapter = BluetoothHelper.getBluetoothAdapter(context)
        val adapterName = try { adapter?.name } catch (e: SecurityException) { null }
        return ProjectionQrSnapshot(
            strategy = launcher.strategy,
            savedStrategy = settings.nativeApStrategy,
            ssid = creds?.ssid,
            passkey = creds?.psk,
            bssid = creds?.bssid,
            ip = creds?.ip,
            listeningPort = wppTcpServer?.listeningPort,
            // The stored address first, normalised: it is the same question ServiceDiscoveryResponse
            // asks for carAddress, and on a device that masks its own adapter it is the only answer.
            bluetoothMac = SoftApBssidPolicy.choose(
                settings.bluetoothAddress,
                listOf(BluetoothHelper.getBluetoothMacAddress(context, adapter))
            ).ifEmpty { null },
            bluetoothName = adapterName,
        )
    }

    // True while either a wake-up poke's socket.connect() or a real handshake is in progress, or
    // a delivered handoff is still settling. AutoStartReceiver's own poke can generate the
    // ACL_CONNECTED broadcast that re-triggers AapService's BT auto-start re-arm; callers
    // deciding whether it's safe to force-reinit should check this instead of isActive() alone.
    fun isAttemptInFlight(): Boolean = enablingAndroidBluetooth || isHandshakeInFlight() || pokeAttemptInFlight || isHandoffSettling()

    fun isMeasuringDaemon(): Boolean = measuringDaemon

    /** Finish the same arming; stop() invalidates its generation before a queued result can act. */
    internal fun resumeAfterDaemonMeasurement(
        generation: Int,
        arm: () -> Unit = { start(resumingMeasurement = true) }
    ) {
        if (measureGeneration != generation) return
        measuringDaemon = false
        val deferredWake = wakeAwaitingModule
        arm()
        wakeAwaitingModule = false
        // A module carrier consumes its queued wake in startOverExternalModule.
        // Android fallback still owes the picker its explicitly selected phone.
        if (deferredWake && moduleCarrier == null && isRunning && !isSelectionCanceled) {
            pendingSelectionTargetMac?.let { manualPoke(it) } ?: triggerPoke()
        }
    }

    /** Apply the result on Main only while this arming still owns discovery and its phone pick. */
    internal fun completeDaemonMeasurement(
        generation: Int,
        decision: ZbtDiscoveryPolicy.Decision,
        completion: ZbtDiscovery.Measurement.Completion,
        arm: () -> Unit = { start(resumingMeasurement = true) },
    ) {
        if (measureGeneration != generation || !measuringDaemon) return
        if (completion == ZbtDiscovery.Measurement.Completion.CANCELLED) return
        if (completion == ZbtDiscovery.Measurement.Completion.CARRIER_BUSY) {
            if (!decision.requiresIdentity) {
                // Known external-module markers cannot fall back to Android's separate radio.
                // Occupancy is not a daemon refusal either. Finish this arming without caching
                // failure or immediately re-arming against the same unknown result. The WiFi
                // button can start a fresh measurement after the previous owner has retired.
                measuringDaemon = false
                wakeAwaitingModule = false
                notStartedReason = "the Bluetooth module is still in use by another OHU operation; try again when it finishes"
                AppLog.w("NativeAA: $notStartedReason")
                return
            }
            ZbtDiscovery.deferIdentityForArming(decision)
            AppLog.w("NativeAA: Bluetooth module still busy after 10s; using Android Bluetooth for this arming.")
        }
        onRouteMeasured?.invoke()
        resumeAfterDaemonMeasurement(generation, arm)
    }

    /** The sockets are asked only once the ZBT daemon has refused and nothing else decided. */
    private fun wantsSocketProbe(): Boolean {
        val after = ZbtDiscovery.snapshot()
        return after.reachable == false && ExternalBtTransportPolicy.needsDaemonMeasurement(
            after,
            settings.externalBtZbtTransport,
            settings.nativeAaIgnoreExternalBt,
            blinkTransportEnabled = settings.externalBtBlinkTransport,
            fytModuleEvidence = BluetoothHelper.fytModuleEvidence,
            hctServiceAvailable = HctServiceObserver.available(context),
            zjSocketEnabled = settings.externalBtZjSocketTransport,
            zjSocketConnects = ZjSocketProbe.answer(),
            sudingEnabled = settings.externalBtSudingTransport,
            sudingSocketConnects = SudingProbe.answer()
        )
    }

    /** Runs inside the ZBT window, after each refusal: the measurement's own gates already passed. */
    private fun socketEndsZbtWait(refusals: Int): Boolean {
        if (ZjSocketPolicy.probesDuringZbtWait(refusals, ZjSocketProbe.answer())) ZjSocketProbe.measure()
        if (ZjSocketPolicy.endsZbtWait(refusals, ZjSocketProbe.answer())) return true
        if (SudingPolicy.probesDuringZbtWait(refusals, SudingProbe.answer())) SudingProbe.measure()
        return SudingPolicy.endsZbtWait(refusals, SudingProbe.answer())
    }

    fun start() = start(resumingMeasurement = false)

    @SuppressLint("MissingPermission")
    private fun start(resumingMeasurement: Boolean) {
        // A measurement in flight calls start() itself when it ends; a second one would ask twice.
        if (isRunning || measuringDaemon || enablingAndroidBluetooth) return
        if (!resumingMeasurement) {
            ZbtDiscovery.beginArming()
            ZjSocketProbe.beginArming()
            SudingProbe.beginArming()
            // Retain start()'s original fresh-arming reset: a cancellation from the previous
            // attempt must not reject every new phone, or leave the new session stood down.
            // Measurement completion belongs to the same arming, so preserve a phone selected
            // while it waited instead of clearing that selection a second time.
            resetSelectionState()
            wakeStoodDown = false
            sessionEndedAt = 0L
            noteWakeDamageVerdict()
        }

        // Ahead of every Bluetooth check below, because this listener does not need Bluetooth. A
        // unit whose adapter the phone cannot reach returns early from all of them, and that is
        // exactly the unit for which TCP is the only route left. isRunning stays the answer to
        // "are the RFCOMM listeners up", which is what isActive() callers are asking; stop() takes
        // this down either way.
        startWppTcpServer()

        // Ask the daemon before deciding, on the units where the answer can change the route.
        // Off the main thread when the selected cache has no answer, then resume the same arming.
        val discovery = ZbtDiscovery.snapshot()
        if (ExternalBtTransportPolicy.needsDaemonMeasurement(
                discovery,
                settings.externalBtZbtTransport,
                settings.nativeAaIgnoreExternalBt,
                blinkTransportEnabled = settings.externalBtBlinkTransport,
                fytModuleEvidence = BluetoothHelper.fytModuleEvidence,
                hctServiceAvailable = HctServiceObserver.available(context),
                zjSocketEnabled = settings.externalBtZjSocketTransport,
                zjSocketConnects = ZjSocketProbe.answer(),
                sudingEnabled = settings.externalBtSudingTransport,
                sudingSocketConnects = SudingProbe.answer()
            )
        ) {
            notStartedReason = "the vendor Bluetooth daemon is still being asked whether it will carry Android Auto."
            AppLog.i("NativeAA: vendor Bluetooth bridge candidate detected; checking the local daemon before choosing a route.")
            measuringDaemon = true
            val generation = measureGeneration
            scope.launch(Dispatchers.IO + CoroutineName("NativeAa-ZbtReachability")) {
                val measurement = ZbtDiscovery.measurement(discovery.decision)
                val completion = measurement.awaitResolution(
                    keepTrying = { measuringDaemon && measureGeneration == generation },
                    refusalIsFinal = ::socketEndsZbtWait
                )
                // A socket refused early in the window may be up by its end, so ask it again.
                ZjSocketProbe.forgetNegative()
                SudingProbe.forgetNegative()
                // Only after ZBT refused, so a daemon that answers is never joined by a second dial.
                if (completion != ZbtDiscovery.Measurement.Completion.CANCELLED &&
                    measuringDaemon && measureGeneration == generation && wantsSocketProbe()
                ) {
                    if (ZjSocketProbe.answer() == null) ZjSocketProbe.measure()
                    if (ZjSocketProbe.answer() != true && SudingProbe.answer() == null) SudingProbe.measure()
                }
                withContext(Dispatchers.Main.immediate) {
                    completeDaemonMeasurement(generation, discovery.decision, completion)
                }
            }
            return
        }

        // Leave isRunning false, like the "adapter disabled" case below: isActive() callers must
        // see this as genuinely stopped. Nothing here is retryable, but a listener that was never
        // opened must not be reported as up.
        // A saved Bluetooth relay wins like BLINK: the ESP32 owns Classic RFCOMM and BLE relays bytes.
        if (Esp32RelaySession.hasSavedEsp32Relay(context)) {
            startOverEsp32RelayModule()
            return
        }
        val selectedRoute = transportRoute(context, discovery)
        if (selectedRoute != ExternalBtTransportPolicy.Route.HCT) context.closeRetainedHct()
        when (selectedRoute) {
            // The raw Unix domain socket (/dev/socket/zj_bt_socket) carries the RFCOMM stream directly.
            ExternalBtTransportPolicy.Route.ZJ_SOCKET -> {
                startOverZjSocket()
                return
            }
            // Suding's sdsdk816: AT state on /dev/rf_serial + raw RFCOMM on /dev/socket/goc_rfcom.
            ExternalBtTransportPolicy.Route.SUDING -> {
                startOverSudingModule()
                return
            }
            // The module carries the handshake instead, over its own channel. None of the RFCOMM
            // setup below applies to it.
            ExternalBtTransportPolicy.Route.ZBT -> {
                startOverExternalModule()
                return
            }
            ExternalBtTransportPolicy.Route.HCT -> {
                startOverHctModule()
                return
            }
            ExternalBtTransportPolicy.Route.BLINK -> {
                startOverBlinkModule()
                return
            }
            ExternalBtTransportPolicy.Route.BLOCKED -> {
                val fyt = BluetoothHelper.fytModuleEvidence
                if (fyt != null) {
                    notStartedReason = "this FYT unit's Bluetooth is an external module ($fyt). Choose " +
                        "\"Car Bluetooth module (FYT BLINK)\" under Bluetooth your phone pairs with, or use USB or a WiFi mode."
                    AppLog.e("NativeAA: $notStartedReason")
                    return
                }
                externalBtDiagnostic(discovery)?.let { AppLog.e(it) }
                notStartedReason = "this unit's Bluetooth is an external module with no route through it " +
                    "(${discovery.decision.evidence}). Choose \"Car Bluetooth " +
                    "module (ZLink)\" under Bluetooth your phone pairs with, or use USB or a WiFi mode."
                return
            }
            // Ordinary hardware, an unconfirmed candidate, or an explicit Android-radio override.
            ExternalBtTransportPolicy.Route.NORMAL -> externalBtDiagnostic(discovery)?.let {
                AppLog.w("$it\nNativeAA: starting anyway, because Settings chooses this unit's own Bluetooth for the phone.")
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
                notStartedReason = "the app does not have the Bluetooth permission it needs."
                AppLog.e("NativeAA: Missing BLUETOOTH_CONNECT permission. Handshake server cannot start.")
                notStartedReason = "the app has no BLUETOOTH_CONNECT permission"
                return
            }
        }

        val adapter = BluetoothHelper.getBluetoothAdapter(context)
        if (adapter == null || !adapter.isEnabled) {
            if (adapter != null && settings.nativeAaEnableBluetooth &&
                BluetoothAdapterStartup.supported(Build.VERSION.SDK_INT)) {
                startSelectedAndroidBluetooth(adapter)
                return
            }
            // Leave isRunning false — isActive() callers (e.g. AapService's BT auto-start
            // re-arm check) need to see this as genuinely stopped so they retry later,
            // instead of believing the listener sockets are up when nothing was ever opened.
            notStartedReason = "this unit's Bluetooth is switched off or unavailable."
            AppLog.e("NativeAA: Bluetooth adapter not available or disabled")
            notStartedReason = "this unit's Bluetooth was off or unavailable when the mode was armed"
            return
        }

        isRunning = true
        notStartedReason = null
        earlyWakeSpent = false
        aaListenersClosedForSession = false
        aaListenerLost = false
        aaReopenAttempts = 0
        registerBtStateReceiver()
        // Local Bluetooth radio name; logged on every accept so a dual-radio head unit's logs
        // show which radio the phone actually reached (compare with the HU name in the phone's
        // log). Uses adapter.name, not adapter.address: getAddress() returns the fixed masked
        // placeholder "02:00:00:00:00:00" for any non-privileged app since Android 6.0 (API 23),
        // but getName() returns the real radio name (confirmed on-device: e.g. "Navegadortz2").
        localRadioName = try { adapter.name ?: "?" } catch (e: Exception) { "?" }
        AppLog.i("NativeAA: Starting Bluetooth Handshake Servers (primary radio [$localRadioName])...")

        // Start AA RFCOMM Server
        launchAaAcceptLoop(adapter, localRadioName)

        // Start HFP RFCOMM Server (Required by some phones to detect HU)
        launchHfpServer(adapter, localRadioName)

        // Some head units have two Bluetooth radios (e.g. "K706" and "CAR8032"). The phone may
        // be bonded to whichever one isn't the primary, so it never reaches the listener above.
        // Match radios by system service name, not MAC address: BluetoothAdapter.getAddress()
        // returns the fixed placeholder "02:00:00:00:00:00" for any non-privileged app since
        // Android 6.0 (API 23), on every device - primary and secondary always look identical
        // by address alone.
        val secondaries = secondaryRadioHandles()
        if (secondaries.isNotEmpty()) {
            AppLog.i("NativeAA: Opening AA listeners on ${secondaries.size} secondary Bluetooth radio(s) for dual-radio head units: ${secondaries.joinToString { it.serviceName }}")
            secondaries.forEach { launchExtraServers(it.serviceName, it.adapter) }
        }
    }

    /**
     * Publishes the stand-in Hands-Free record on the primary radio where it advertises none, and
     * answers on it. Withdrawn while a session is live, so a phone cannot attach calls to it.
     */
    private fun launchHfpServer(adapter: BluetoothAdapter, radioName: String) {
        standingInForHfp = shouldRegisterDummyHfp(adapter, radioName)
        if (!standingInForHfp) return
        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-HfpServer")) {
            val server = openHfpRecord(adapter, radioName)
            if (server == null) {
                if (isRunning) ConnectionIssues.raiseOnce(context, ConnectionIssue.HANDS_FREE_RECORD_REFUSED)
                return@launch
            }
            ConnectionIssues.clear(context, ConnectionIssue.HANDS_FREE_RECORD_REFUSED)
            hfpServerSocket = server
            try {
                while (isRunning && isActive) {
                    val socket = server.accept()
                    if (socket != null) {
                        logHfpAccept(socket, radioName)
                        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-HfpResponder-${socket.remoteDevice.address}")) {
                            // We publish the Hands-Free record, so the opening exchange is ours to
                            // start whoever opened the socket. Answering always runs; speaking
                            // first is what the gate decides.
                            serveHfpSocket(
                                socket,
                                "radio [$radioName]",
                                initiate = shouldInitiateSlc(standingInForHfp),
                                closeWhenDone = true
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (isRunning && !aaListenersClosedForSession) {
                    AppLog.e("NativeAA: HFP Server socket error: ${e.message}", e)
                } else {
                    AppLog.d("NativeAA: HFP Server socket closed cleanly.")
                }
            }
        }
    }

    /** The Bluetooth radios other than the primary, matched by system service name. */
    private fun secondaryRadioHandles() = run {
        val handles = try {
            BluetoothHelper.getAllBluetoothAdapterHandles(context)
        } catch (e: Exception) { emptyList() }
        val secondaryNames = filterSecondaryServiceNames(
            settings.bluetoothManagerServiceName,
            handles.map { it.serviceName }
        ).toSet()
        handles.filter { it.serviceName in secondaryNames }
    }

    /**
     * Opens the Android Auto listener on one radio and serves it until the socket closes. The
     * primary radio and every secondary one run this same loop; [serviceName] names a secondary.
     */
    private fun launchAaAcceptLoop(adapter: BluetoothAdapter, radioName: String, serviceName: String? = null) {
        val coroutineName = if (serviceName == null) "NativeAa-RfcommServer" else "NativeAa-RfcommServer-2"
        scope.launch(Dispatchers.IO + CoroutineName(coroutineName)) {
            val label = if (serviceName == null) "AA Server socket" else "Secondary AA server"
            val suffix = if (serviceName == null) "" else " ['$serviceName' $radioName]"
            try {
                val server = listenOnAaUuid(adapter)
                if (serviceName == null) {
                    aaServerSocket = server
                    AppLog.i("NativeAA: ACTIVELY LISTENING on Android Auto UUID ($AA_UUID) on radio [$radioName]... Waiting for phone to connect back!")
                    // A stood-down wake has nothing to show: the pill would claim an attempt that
                    // is only a socket waiting. The phone's own return below puts it back up.
                    if (!wakeStoodDown) ConnectionStageTracker.report(ConnectionStage.WAITING_FOR_PHONE)
                } else {
                    extraAaServerSockets.add(server)
                    AppLog.i("NativeAA: ACTIVELY LISTENING on Android Auto UUID on secondary radio '$serviceName' [$radioName]")
                }
                while (isRunning && isActive) {
                    val socket = server.accept()
                    if (socket != null) {
                        val remoteAddress = try { socket.remoteDevice.address } catch (_: Exception) { "" }
                        // A phone the gate is already turning away retries every 150 ms or so. Its
                        // first attempt is announced; refuseAtGate counts and restates the repeats.
                        if (!remoteAddress.equals(lastRefusedMac, ignoreCase = true) && !listHold.get().waits(remoteAddress)) {
                            if (serviceName == null) {
                                AppLog.i("NativeAA: Connection accepted from ${socket.remoteDevice.name} ($remoteAddress) on local radio [$radioName]")
                            } else {
                                AppLog.i("NativeAA: Connection accepted (secondary radio '$serviceName' [$radioName]) from ${socket.remoteDevice.name} ($remoteAddress)")
                            }
                        }
                        if (admissionFor(remoteAddress, SystemClock.elapsedRealtime()) == NativeDriverSelectionPolicy.Admission.HOLD) {
                            // Held, not closed: a close restarts the phone's WPP at once.
                            refuseAtGate(remoteAddress, "NativeAA: holding $remoteAddress: the driver has not picked it")
                            parkHeldPhone(remoteAddress, socket)
                            continue
                        }
                        if (!shouldAcceptHandshake(remoteAddress)) {
                            closePhoneSocket(socket)
                            continue
                        }
                        val link = BluetoothSocketLink(socket, radioName)
                        if (refuseWhileBackedOff(link)) continue
                        // After the gate, not at the log line above: a refused connection is not
                        // the phone answering.
                        wakeStoodDown = false
                        ConnectionStageTracker.report(ConnectionStage.PHONE_ANSWERED)
                        // [FIX] Launch handshake in a separate coroutine so the server can accept the next connection!
                        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-Handshake-${socket.remoteDevice.address}")) {
                            handleHandshake(link)
                        }
                    }
                }
            } catch (e: Exception) {
                when (AaListenerRecoveryPolicy.exitKind(aaListenersClosedForSession, isRunning)) {
                    AaListenerRecoveryPolicy.Exit.HANDOFF ->
                        AppLog.i("NativeAA: $label closed after successful handoff$suffix.")
                    AaListenerRecoveryPolicy.Exit.STOPPED ->
                        AppLog.d("NativeAA: $label closed cleanly$suffix.")
                    AaListenerRecoveryPolicy.Exit.FAILED -> {
                        AppLog.e("NativeAA: $label error$suffix: ${e.message}", e)
                        if (serviceName == null) onAaListenerLost()
                    }
                }
            }
        }
    }

    private fun registerBtStateReceiver() {
        if (btStateReceiverRegistered) return
        try {
            ContextCompat.registerReceiver(
                context,
                btStateReceiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            btStateReceiverRegistered = true
        } catch (e: Exception) {
            AppLog.w("NativeAA: could not watch this unit's Bluetooth state: ${e.message}")
        }
    }

    /** Only reached on the Android route, after external-module selection and permissions. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun startSelectedAndroidBluetooth(adapter: BluetoothAdapter) {
        val generation = measureGeneration
        enablingAndroidBluetooth = true
        notStartedReason = "waiting for the selected Android Bluetooth adapter to turn on"
        AppLog.i("NativeAA: enabling the selected Android Bluetooth adapter before the handshake.")
        bluetoothStartupJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    BluetoothAdapterStartup.awaitOn(
                        Build.VERSION.SDK_INT,
                        readState = {
                            when (adapter.state) {
                                BluetoothAdapter.STATE_OFF -> BluetoothAdapterStartup.State.OFF
                                BluetoothAdapter.STATE_TURNING_ON -> BluetoothAdapterStartup.State.TURNING_ON
                                BluetoothAdapter.STATE_ON -> BluetoothAdapterStartup.State.ON
                                BluetoothAdapter.STATE_TURNING_OFF -> BluetoothAdapterStartup.State.TURNING_OFF
                                else -> BluetoothAdapterStartup.State.UNAVAILABLE
                            }
                        },
                        requestEnable = { adapter.enable() },
                    )
                }
                if (measureGeneration != generation || !settings.nativeAaEnableBluetooth) return@launch
                enablingAndroidBluetooth = false
                bluetoothStartupJob = null
                if (result == BluetoothAdapterStartup.Result.READY) {
                    AppLog.i("NativeAA: the selected Android Bluetooth adapter is ON; starting the handshake.")
                    resumeAfterDaemonMeasurement(generation)
                } else {
                    notStartedReason = "the selected Android Bluetooth adapter did not turn on ($result); enable it in system Settings"
                    AppLog.w("NativeAA: $notStartedReason")
                    wakeAwaitingModule = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (measureGeneration == generation) {
                    notStartedReason = "the selected Android Bluetooth adapter could not be enabled; enable it in system Settings"
                    AppLog.w("NativeAA: $notStartedReason: ${e.message}")
                    wakeAwaitingModule = false
                }
            } finally {
                if (measureGeneration == generation && bluetoothStartupJob === coroutineContext[Job]) {
                    enablingAndroidBluetooth = false
                    bluetoothStartupJob = null
                }
            }
        }
    }

    private fun unregisterBtStateReceiver() {
        if (!btStateReceiverRegistered) return
        btStateReceiverRegistered = false
        try { context.unregisterReceiver(btStateReceiver) } catch (e: Exception) {}
    }

    /**
     * The primary Android Auto listener died with the manager still running, so nothing can answer
     * the phone until it is reopened. Says so, then reopens it as soon as there is a radio to
     * reopen it on: the head unit's own Bluetooth bouncing is routine on these units.
     */
    private fun onAaListenerLost() {
        if (aaListenerLost) return
        aaListenerLost = true
        aaServerSocket = null
        AppLog.w(
            "NativeAA: the Android Auto listener is down, so nothing can answer the phone. " +
                "Reopening it as soon as this unit's Bluetooth is back."
        )
        scheduleAaListenerReopen()
    }

    /** Reopens a lost listener, bounded, and gives up to the radio's own return once spent. */
    private fun scheduleAaListenerReopen() {
        if (aaReopenJob?.isActive == true) return
        aaReopenJob = scope.launch(Dispatchers.IO + CoroutineName("NativeAa-ListenerReopen")) {
            while (isRunning && isActive && aaListenerLost) {
                delay(AaListenerRecoveryPolicy.REOPEN_DELAY_MS)
                val adapter = BluetoothHelper.getBluetoothAdapter(context)
                val enabled = try { adapter != null && adapter.isEnabled } catch (e: Exception) { false }
                if (!AaListenerRecoveryPolicy.mayReopen(enabled, aaReopenAttempts)) {
                    if (!enabled) continue
                    AppLog.w(
                        "NativeAA: the Android Auto listener would not reopen after " +
                            "$aaReopenAttempts attempts; waiting for this unit's Bluetooth to come back."
                    )
                    return@launch
                }
                aaReopenAttempts++
                if (reopenAaListener(adapter!!, "after the listener was lost")) return@launch
            }
        }
    }

    /** Opens the primary Android Auto listener again. True when it is serving. */
    @SuppressLint("MissingPermission")
    private fun reopenAaListener(adapter: BluetoothAdapter, why: String): Boolean {
        if (!isRunning || !aaListenerLost) return true
        aaListenerLost = false
        AppLog.i("NativeAA: reopening the Android Auto listener $why.")
        launchAaAcceptLoop(adapter, localRadioName)
        secondaryRadioHandles().forEach {
            val radioName = try { it.adapter.name ?: "?" } catch (e: Exception) { "?" }
            launchAaAcceptLoop(it.adapter, radioName, it.serviceName)
        }
        return true
    }

    /**
     * A session just ended, and whether the phone is to be woken for the next one.
     *
     * Separate from [rearmForNextSession], which also runs for a manual poke and from inside the
     * poke loop itself: neither of those is a session ending and neither may move this.
     */
    fun noteSessionEnded(wakePhone: Boolean) {
        wakeStoodDown = !wakePhone
        sessionEndedAt = SystemClock.elapsedRealtime()
        // A link loss opens the return window; a deliberate end shuts it.
        updateAdmission { if (wakePhone) it.linkLost(sessionEndedAt) else it.userEnded() }
        phoneAwaitingSession = null
        if (!wakePhone) {
            // Automatic workers recheck wakesPhone after waits and before each poke.
            // Do not mutate the shared job slot: a concurrent manual request may now own it.
            AppLog.i("NativeAA: deliberate session end; reopening listeners without an automatic wake.")
        }
    }

    /** Whether an automatic poke may run, or the phone is only listened for. */
    fun wakesPhone(): Boolean = !wakeStoodDown &&
        (commManager.connectionState.value as? CommManager.ConnectionState.Disconnected)
            ?.holdsSettingsWake(SystemClock.elapsedRealtime()) != true

    /**
     * Whether a wake here sends anything. False on a module that opens Android Auto by itself,
     * where reporting a wake would leave the pill claiming one that never runs.
     */
    fun reportsWake(): Boolean = moduleCarrier?.sendsWake ?: true

    /** Credentials and carrier selection can complete in either order. Report readiness from both. */
    fun reportHctNetworkReady() {
        scope.launch(Dispatchers.Main.immediate) {
            if (!usesHctCarrier() || !isRunning || aaListenersClosedForSession || context.userExitedAA ||
                !wakesPhone() || credentials?.let { NativeCredentialsPolicy.isUsablePassphrase(it.psk) } != true ||
                commManager.isConnected || commManager.connectionState.value is CommManager.ConnectionState.Connecting) return@launch
            // A pre-selection credential callback can have reported an Android-radio wake.
            // This carrier waits for the OEM event; its command submission is not AA readiness.
            ConnectionStageTracker.reportWirelessWaiting()
        }
    }

    private fun usesHctCarrier(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && moduleCarrier is HctWppOwner.Client

    /**
     * Puts the Bluetooth side back where it was before the session, without taking it down.
     *
     * A completed handoff closes only the Android Auto listeners and leaves the rest running, so
     * a session that ends on its own needs those back and nothing else. A restart would also
     * rebind the WPP TCP port the phone may have just dialled, drop the hands-free record the
     * phone keys its reconnect on, and forget credentials that still name the live network.
     */
    @SuppressLint("MissingPermission")
    fun rearmForNextSession() {
        if (!isRunning) {
            // The one line whose absence made a reporter's capture unreadable: the caller has
            // already said it is reopening the listeners, and nothing here can.
            AppLog.w(
                "NativeAA: the Android Auto listeners cannot be reopened because the handshake " +
                    "servers are not running" + (notStartedReason?.let { " ($it)" } ?: "") + "."
            )
            return
        }
        // The session that just ended answered the question the prompt asks. The chosen target is
        // left alone: the switch-driver path sets it from a coroutine that races this one.
        clearSelectionPrompt()
        isSelectionCanceled = false
        selectionCanceledAt = 0L
        // A handshake cannot outlive the session it set up, and its stamps are what hold the wake
        // poke off and defer the join watchdog. Nothing else clears them once the socket is gone.
        activeHandshakeJob?.cancel()
        activeHandshakeJob = null
        activeHandshakeLink = null
        handshakeStartedAt = 0L
        handoffSettlingSince = 0L
        resetHandshakeBackoff()

        val route = transportRoute(context)
        if (moduleCarrier?.rearmsWithoutAndroidRadio == true ||
            ExternalBtTransportPolicy.rearmsWithoutAndroidRadio(route)
        ) {
            aaListenersClosedForSession = false
            aaListenerLost = false
            aaReopenAttempts = 0
            AppLog.i("NativeAA: [$route] session state re-armed; waiting for the next manufacturer phone channel.")
            return
        }

        if (!SessionEndGroupPolicy.shouldReopenAaListeners(isRunning, aaListenersClosedForSession)) {
            if (!aaListenerLost) {
                AppLog.i("NativeAA: the Android Auto listeners are still open, so the phone can come straight back.")
                return
            }
            // The listener died under us rather than being closed, so "still open" was a lie for as
            // long as this state had nowhere to be recorded.
        }
        val adapter = BluetoothHelper.getBluetoothAdapter(context)
        if (adapter == null || !adapter.isEnabled) {
            AppLog.e("NativeAA: Bluetooth adapter not available or disabled, so the Android Auto listeners stay closed.")
            return
        }
        // Cleared before the launch: the loop reads it to tell a handoff's close from a failure.
        aaListenersClosedForSession = false
        aaListenerLost = false
        aaReopenAttempts = 0
        AppLog.i("NativeAA: reopening the Android Auto listeners for the phone's return.")
        launchAaAcceptLoop(adapter, localRadioName)
        if (hfpServerSocket == null) launchHfpServer(adapter, localRadioName)
        secondaryRadioHandles().forEach {
            val radioName = try { it.adapter.name ?: "?" } catch (e: Exception) { "?" }
            launchAaAcceptLoop(it.adapter, radioName, it.serviceName)
        }
    }

    /**
     * Open supplementary AA + HFP RFCOMM listeners on a secondary Bluetooth radio, so a phone
     * bonded to that radio (dual-Bluetooth head units) can still reach us. Experimental, and
     * fully guarded so a bad radio cannot affect the primary listener.
     */
    private fun launchExtraServers(serviceName: String, extra: BluetoothAdapter) {
        // extra.name, not extra.address - see the comment on localRadioName in start(); the
        // address is always the masked placeholder, the name is the real, useful identifier.
        val radioName = try { extra.name ?: "?" } catch (e: Exception) { "?" }
        launchAaAcceptLoop(extra, radioName, serviceName)
        // Held rather than asked twice: this radio's own answer, because standingInForHfp speaks
        // only for the primary and a secondary stand-in still has to open its link.
        val standingInOnExtra = shouldRegisterDummyHfp(extra, "'$serviceName' $radioName")
        if (standingInOnExtra) scope.launch(Dispatchers.IO + CoroutineName("NativeAa-HfpServer-2")) {
            val server = openHfpRecord(extra, "'$serviceName' $radioName") ?: return@launch
            try {
                extraHfpServerSockets.add(server)
                while (isRunning && isActive) {
                    val socket = server.accept()
                    if (socket != null) {
                        logHfpAccept(socket, "$serviceName $radioName")
                        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-HfpResponder-${socket.remoteDevice.address}")) {
                            serveHfpSocket(
                                socket,
                                "radio [$serviceName $radioName]",
                                initiate = shouldInitiateSlc(standingInOnExtra),
                                closeWhenDone = true
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                if (isRunning) AppLog.e("NativeAA: Secondary HFP server error ['$serviceName' $radioName]: ${e.message}", e)
                else AppLog.d("NativeAA: Secondary HFP server closed cleanly ['$serviceName' $radioName].")
            }
        }
    }

    /**
     * Stop accepting AA_UUID connections once the handoff lands, because the phone's own channel is
     * held for the session. Closing that channel instead makes Android Auto re-dial every few
     * seconds while a Bluetooth profile keeps this unit present. The primary's stand-in HFP record
     * goes too, as nothing needs it once projection runs; [rearmForNextSession] reopens these.
     */
    private fun closeAaListeners() {
        aaListenersClosedForSession = true
        try { aaServerSocket?.close() } catch (e: Exception) {}
        hfpServerSocket?.let {
            AppLog.i("NativeAA: session is live, so the stand-in hands-free record is withdrawn until it ends.")
            try { it.close() } catch (e: Exception) {}
            hfpServerSocket = null
        }
        synchronized(extraAaServerSockets) {
            extraAaServerSockets.forEach { try { it.close() } catch (e: Exception) {} }
            extraAaServerSockets.clear()
        }
    }

    /**
     * Opens the Android Auto record on [adapter], secure unless the user has asked otherwise.
     *
     * An insecure record lets a phone connect before the link is authenticated, which only matters
     * where the bond or its link key is gone on one side. Everything behind it still applies: the
     * accept path refuses a device this unit is not bonded to.
     */
    private fun listenOnAaUuid(adapter: BluetoothAdapter): BluetoothServerSocket =
        if (settings.insecureAaRfcommListener) {
            AppLog.i("NativeAA: publishing the Android Auto record as insecure, at the user's request.")
            adapter.listenUsingInsecureRfcommWithServiceRecord("AndroidAuto", AA_UUID)
        } else {
            adapter.listenUsingRfcommWithServiceRecord("AndroidAuto", AA_UUID)
        }

    /**
     * Ask [adapter] for the stand-in Hands-Free record, giving a refusal a few more tries.
     *
     * One unit refused it 20 ms after the Android Auto record registered, in every capture it ever
     * sent, and then had no hands-free profile for Android Auto to see. Null means this radio will
     * not publish one at all, which is the caller's to report.
     */
    private suspend fun openHfpRecord(adapter: BluetoothAdapter, radio: String): BluetoothServerSocket? {
        var attempt = 1
        while (isRunning) {
            try {
                return adapter.listenUsingRfcommWithServiceRecord("Hands-Free Unit", HFP_UUID)
            } catch (e: Exception) {
                if (!isRunning) return null
                if (!HfpServiceRecordPolicy.registrationRefused(attempt)) {
                    AppLog.w("NativeAA: radio [$radio] refused the stand-in Hands-Free record (${e.message}); asking again in ${HfpServiceRecordPolicy.REGISTRATION_RETRY_GAP_MS}ms.")
                    delay(HfpServiceRecordPolicy.REGISTRATION_RETRY_GAP_MS)
                    attempt++
                } else {
                    AppLog.e("NativeAA: radio [$radio] would not publish a Hands-Free record in $attempt attempts (${e.message}). Android Auto will not start wireless setup against a head unit with no hands-free profile.", e)
                    return null
                }
            }
        }
        return null
    }

    /**
     * Whether to publish our stand-in Hands-Free record on [adapter].
     *
     * getUuids() is not public API, so it is read reflectively and a refusal means "register it",
     * which is what this did unconditionally before. [HfpServiceRecordPolicy] holds the rule.
     */
    private fun shouldRegisterDummyHfp(adapter: BluetoothAdapter, radio: String): Boolean {
        val uuids = try {
            when (val raw = adapter.javaClass.getMethod("getUuids").invoke(adapter)) {
                is Array<*> -> raw.mapNotNull { it?.toString() }
                is List<*> -> raw.mapNotNull { it?.toString() }
                else -> null
            }
        } catch (e: Throwable) {
            AppLog.d("NativeAA: could not read radio [$radio]'s service UUIDs: ${e.message}")
            null
        }
        val register = HfpServiceRecordPolicy.shouldRegisterDummyHfp(uuids)
        if (!register) {
            AppLog.i(
                "NativeAA: radio [$radio] already advertises Hands-Free, so the stand-in HFP " +
                    "record is not registered - the real stack answers calls, this app cannot."
            )
        } else {
            // Say which of the two reasons it was. A log that only prints the skip cannot tell a
            // radio with no hands-free stack apart from one whose records could not be read, and
            // that difference decides whether standing in was the right call.
            val why = if (uuids == null) "its records could not be read" else "it advertises no Hands-Free"
            AppLog.i("NativeAA: radio [$radio] gets the stand-in HFP record, because $why.")
        }
        return register
    }

    /**
     * Says what an accepted hands-free connection means, not only that it happened. On its own it
     * reads like success; it is the phone attaching its hands-free link to this app rather than to
     * the head unit's own Bluetooth stack, and the responder below can never carry call audio —
     * it answers OK to everything and negotiates neither a codec nor a SCO link.
     *
     * Whether it ever fires is still open: five rig rounds and every reporter log so far, no
     * accepts. Address as well as name, because getName() is null for an unbonded device.
     */
    private fun logHfpAccept(socket: BluetoothSocket, radio: String) {
        val device = socket.remoteDevice
        AppLog.i("NativeAA: HFP connection accepted from ${device.name ?: "unnamed"} (${device.address}) " +
            "on radio [$radio] — the phone's hands-free link now terminates in this app, " +
            "which cannot carry call audio. If calls are not heard on this unit, look here first.")
    }

    /**
     * Serves one hands-free channel, answering the phone and, when [initiate], opening the service
     * level connection ourselves.
     *
     * A phone will not start wireless Android Auto against a head unit that is merely ACL-connected;
     * it wants a profile that has actually reached connected, which only happens once the opening
     * exchange finishes. Accepting the socket and waiting to be spoken to leaves the phone's own
     * state machine half-open until it times out. [HfpSlcInitiator] holds the walk.
     *
     * [closeWhenDone] is false for the wake poke, whose own caller owns that socket.
     */
    private suspend fun serveHfpSocket(
        socket: BluetoothSocket,
        label: String,
        initiate: Boolean,
        closeWhenDone: Boolean,
        // How far the walk got, for a caller that has to report a hold nothing answered. The socket
        // outlives this coroutine's cancellation, so the stage cannot be returned.
        onStage: ((HfpSlcInitiator.Stage) -> Unit)? = null
    ) = withContext(Dispatchers.IO) {
        try {
            val input = socket.inputStream
            val output = socket.outputStream
            val buf = ByteArray(1024)
            // The keepalive writes to this same stream from its own coroutine, and two interleaved
            // partial writes on one RFCOMM channel is a corrupt command line.
            val writeLock = Any()
            fun write(lines: List<String>) {
                if (lines.isEmpty()) return
                synchronized(writeLock) {
                    lines.forEach { output.write(it.toByteArray(Charsets.US_ASCII)) }
                    output.flush()
                }
                AppLog.d("NativeAA: HFP TX ($label): ${lines.joinToString("|") { it.trim() }}")
            }

            AppLog.i("NativeAA: HFP responder active for $label")

            coroutineScope {
                var keepAlive: Job? = null
                var stage = HfpSlcInitiator.Stage.IDLE
                if (initiate) {
                    val opening = HfpSlcInitiator.open()
                    stage = opening.stage
                    onStage?.invoke(stage)
                    write(opening.writes)
                }

                while (isRunning && isActive && socket.isConnected) {
                    if (input.available() > 0) {
                        val read = input.read(buf)
                        if (read == -1) break

                        val buffer = String(buf, 0, read, Charsets.US_ASCII)
                        HfpAtResponder.split(buffer).forEach { AppLog.d("NativeAA: HFP RX ($label): $it") }

                        val step = HfpSlcInitiator.onReceived(stage, buffer)
                        stage = step.stage
                        onStage?.invoke(stage)
                        write(step.writes)

                        if (step.establishedNow && keepAlive == null) {
                            // Warning, not info: this is the moment the cost lands, and a reporter
                            // whose calls stop being heard needs it in a log exported at the
                            // default level.
                            AppLog.w(
                                "NativeAA: hands-free service level connection established ($label). " +
                                    "The phone now treats this head unit as its hands-free device, " +
                                    "and this app cannot carry call audio."
                            )
                            keepAlive = launch(CoroutineName("NativeAa-HfpKeepAlive")) {
                                try {
                                    while (isRunning && isActive && socket.isConnected) {
                                        write(listOf(HfpSlcInitiator.command(HfpSlcInitiator.KEEPALIVE_COMMAND)))
                                        delay(HfpSlcInitiator.KEEPALIVE_INTERVAL_MS)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    AppLog.d("NativeAA: HFP keepalive ended ($label): ${e.message}")
                                }
                            }
                        }
                    }
                    // Only while the walk is in flight: four steps at 200 ms would spend most of a
                    // poke's hold getting to a link the poke exists to establish.
                    delay(if (stage == HfpSlcInitiator.Stage.IDLE ||
                            stage == HfpSlcInitiator.Stage.ESTABLISHED) 200 else 50)
                }
                keepAlive?.cancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.d("NativeAA: HFP responder error ($label): ${e.message}")
        } finally {
            if (closeWhenDone) {
                closePhoneSocket(socket)
                AppLog.i("NativeAA: HFP socket for ${socket.remoteDevice.address} closed.")
            }
        }
    }

    /**
     * Read a device's pairing state, keeping "not paired" and "could not tell" apart.
     *
     * `getBondState()` answers `BOND_NONE` when the Bluetooth service is unavailable rather than
     * saying it does not know, so an adapter that is off would otherwise look exactly like a phone
     * the user unpaired. Everything that cannot be established reads as
     * [BluetoothWakePolicy.BondReading.UNREADABLE], and the policy decides what each is worth.
     */
    private fun bondReadingFor(device: BluetoothDevice): BluetoothWakePolicy.BondReading {
        val adapter = try {
            BluetoothHelper.getBluetoothAdapter(context)
        } catch (e: Exception) {
            null
        } ?: return BluetoothWakePolicy.BondReading.UNREADABLE
        val enabled = try { adapter.isEnabled } catch (e: Exception) { false }
        if (!enabled) return BluetoothWakePolicy.BondReading.UNREADABLE
        val state = try {
            device.bondState
        } catch (e: Exception) {
            return BluetoothWakePolicy.BondReading.UNREADABLE
        }
        return if (state == BluetoothDevice.BOND_BONDED) BluetoothWakePolicy.BondReading.BONDED
        else BluetoothWakePolicy.BondReading.NOT_BONDED
    }

    /** As [bondReadingFor], for a MAC that has not been resolved to a device yet. */
    private fun bondReadingFor(adapter: BluetoothAdapter, mac: String): BluetoothWakePolicy.BondReading {
        val device = try {
            adapter.getRemoteDevice(mac)
        } catch (e: IllegalArgumentException) {
            // Not a Bluetooth address. It can never become one, so this is the one reading that is
            // safe to forget without the adapter having said anything.
            return BluetoothWakePolicy.BondReading.MALFORMED
        } catch (e: Exception) {
            return BluetoothWakePolicy.BondReading.UNREADABLE
        }
        return bondReadingFor(device)
    }

    /** Closes a socket to a phone and records that the close was ours. */
    private fun closePhoneSocket(socket: BluetoothSocket) {
        val mac = try { socket.remoteDevice?.address } catch (_: Exception) { null }
        if (!mac.isNullOrEmpty()) ownSocketCloseAt[mac.uppercase()] = SystemClock.elapsedRealtime()
        try { socket.close() } catch (_: Exception) {}
    }

    /** Closes a handshake link to a phone and, unless [ours] is false, records that the close was ours. */
    private fun closePhoneLink(link: HandshakeLink, ours: Boolean = true) {
        if (ours) link.peerAddress?.takeIf { it.isNotEmpty() }?.let { ownSocketCloseAt[it.uppercase()] = SystemClock.elapsedRealtime() }
        try { link.close() } catch (_: Exception) {}
    }

    /** How long ago this manager last closed a socket to [mac], or null if it never has. */
    fun msSinceOwnSocketClose(mac: String): Long? =
        ownSocketCloseAt[mac.uppercase()]?.let { SystemClock.elapsedRealtime() - it }

    /** The verdict on [mac] from its own records, with no stored MAC vouching for it. */
    private fun unpinnedVerdict(mac: String): DriverCandidatePolicy.Verdict = try {
        BluetoothHelper.getBluetoothAdapter(context)?.getRemoteDevice(mac)
            ?.let { BluetoothHelper.classifyDevice(it, DriverCandidatePolicy.Pin.NONE).verdict }
            ?: DriverCandidatePolicy.Verdict.UNKNOWN
    } catch (_: Exception) {
        DriverCandidatePolicy.Verdict.UNKNOWN
    }

    /** "name (mac)" for a log line; the name is blank when the adapter does not know the address. */
    private fun deviceLabel(mac: String): String {
        val name = try { BluetoothHelper.getBluetoothAdapter(context)?.getRemoteDevice(mac)?.name } catch (_: Exception) { null }
        return "${name ?: "unnamed"} ($mac)"
    }

    /** The wake plan for this moment; an explicit pick heads it while it stands. */
    private fun currentWakePlan(candidates: BluetoothHelper.DriverCandidates): WakePlanPolicy.WakePlan =
        WakePlanPolicy.plan(
            phonesList = settings.nativePhonesList,
            onlyListed = settings.nativeOnlyListedPhones,
            learned = settings.nativeLearnedPhones,
            explicitPick = if (chosenExplicit) pendingSelectionTargetMac else null,
            linked = candidates.connectedOffered.map { it.address }.toSet(),
            phones = candidates.offered.map { it.address },
            backedOffUntil = WakeBackoffs.snapshot(),
            now = SystemClock.elapsedRealtime()
        )

    /** Whether the wake plan holds a phone other than [mac]. */
    private fun wakePlanHasAnother(mac: String): Boolean = WakePlanPolicy.hasAnother(
        currentWakePlan(
            BluetoothHelper.driverCandidates(context, settings.nativePhonesList, settings.nativeProvenPhones)
        ), mac
    )

    /** State the plan once per composition, then at debug: the loop asks again every pass. */
    private fun noteWakePlan(plan: WakePlanPolicy.WakePlan, candidates: BluetoothHelper.DriverCandidates) {
        val backedOff = WakeBackoffs.snapshot()
        val now = SystemClock.elapsedRealtime()
        val names = plan.order.joinToString { mac ->
            "${candidates.deviceFor(mac)?.name ?: "unnamed"} ($mac)"
        }
        val line = "NativeAA: wake plan: $names; listed ${settings.nativePhonesList.size}, " +
            "only listed ${settings.nativeOnlyListedPhones}, learned ${settings.nativeLearnedPhones.size}, " +
            "linked ${candidates.connectedOffered.size}, " +
            "backed off ${plan.order.count { WakePlanPolicy.isBackedOff(it, backedOff, now) }}"
        if (line != wakePlanLogged) {
            wakePlanLogged = line
            AppLog.i(line)
        } else {
            AppLog.d(line)
        }
    }

    /** A round the phone did not answer backs it off; an answer clears it. A stand-down says nothing. */
    private fun noteWakeOutcome(mac: String, outcome: BluetoothWakePolicy.WakeOutcome) {
        when (outcome) {
            BluetoothWakePolicy.WakeOutcome.DIALLED -> WakeBackoffs.noteUnanswered(mac, SystemClock.elapsedRealtime())
            BluetoothWakePolicy.WakeOutcome.ANSWERED -> WakeBackoffs.clear(mac)
            else -> {}
        }
    }

    /**
     * Say once per device that the poke stood down. Info first so it survives a log exported at the
     * default level, then debug: the retry loop asks again every ~30 s, and a line per half-minute
     * for a whole session buries everything around it.
     */
    private fun noteHandsFreePokeSkip(device: BluetoothDevice, reason: BluetoothWakePolicy.WakeReason) {
        val why = if (reason == BluetoothWakePolicy.WakeReason.TARGET_UNREADABLE) {
            "this head unit holds a Bluetooth hands-free link and could not read whether it is this " +
                "phone's, so a poke might take over somebody else's call."
        } else {
            "this head unit already holds a Bluetooth hands-free link to it, which a poke would take " +
                "over and leave disconnected. Waiting for the phone to start Android Auto itself."
        }
        val message = "NativeAA: Not poking ${device.name ?: "unnamed"} (${device.address}) — $why"
        if (!device.address.equals(handsFreeSkipLoggedFor, ignoreCase = true)) {
            handsFreeSkipLoggedFor = device.address
            AppLog.i(message)
        } else {
            AppLog.d(message)
        }
    }

    // Not everAcceptedAaConnection alone: it dies with the process, and a radio that
    // auto-connects hands-free at boot stands every poke down before anything can set it.
    private fun pairingMayBeWoken(device: BluetoothDevice): Boolean =
        HandsFreeWakeEscalationPolicy.pairingMayBeWoken(
            acceptedThisProcess = everAcceptedAaConnection,
            targetMac = device.address,
            explicitPickMac = if (chosenExplicit) pendingSelectionTargetMac else null,
            lastConnectedNativeMac = settings.lastConnectedNativeMac,
        )

    /**
     * Whether to wake a phone the hands-free guard stood down, and say so when it happens.
     *
     * Android Auto re-triggers on a Bluetooth connection event, not on a connected state, so a radio
     * that holds hands-free across a session and past its end never gives it one. The poke is what
     * raises that event, at the cost of the phone's hands-free slot.
     */
    private fun escalateHandsFreeWake(
        device: BluetoothDevice,
        reason: BluetoothWakePolicy.WakeReason,
        standDownSince: Long,
        now: Long,
    ): Boolean {
        val verdict = NativeAaWakeDamagePolicy.Verdict.of(settings.nativeAaWakeDamageVerdict)
        val escalate = HandsFreeWakeEscalationPolicy.shouldEscalate(
            unitAllowsWake = NativeAaWakeDamagePolicy.allowsEscalation(
                verdict, settings.nativeAaWakeArmingsWithoutSession
            ),
            reason = reason,
            phoneEverOpenedAaChannel = pairingMayBeWoken(device),
            sessionInProgress = commManager.isConnected || isHandshakeInFlight() || isHandoffSettling(),
            standDownSinceMs = standDownSince,
            lastEscalationMs = lastEscalatedWakeAt,
            escalationsUsed = escalatedWakes,
            now = now,
        )
        if (!escalate) return false
        escalatedWakes++
        lastEscalatedWakeAt = now
        AppLog.i(
            "NativeAA: waking ${device.name ?: "unnamed"} (${device.address}) despite the hands-free " +
                "link — it has not started Android Auto in ${(now - standDownSince) / 1000}s, and a " +
                "link that never changes raises no event for the phone to notice. Wake " +
                "$escalatedWakes of ${HandsFreeWakeEscalationPolicy.MAX_ESCALATED_WAKES}; " +
                "the link is left alone for " +
                "${NativeAaWakeDamagePolicy.PROBE_WINDOW_MS / 1000}s to come back."
        )
        armWakeProbe(device, verdict)
        return true
    }

    /**
     * Whether the radio cycle may take this stand-down instead of the wake. Reads the three live
     * facts the policy cannot: the release, a call on the link this would drop, and a session.
     */
    private fun allowsRadioCycle(
        device: BluetoothDevice,
        reason: BluetoothWakePolicy.WakeReason,
        standDownSince: Long,
        now: Long,
        waitMs: Long = BluetoothRadioCyclePolicy.CYCLE_AFTER_MS,
    ): Boolean = radioCycleBlocker(device, reason, standDownSince, now, waitMs) == null

    /**
     * Counts one failed wake pass for [address].
     *
     * Two RFCOMM records are tried per pass, so this runs twice for a pass that reached nothing and
     * never for one that opened a socket. The streak is deliberately per arming and per address:
     * one phone's dead link says nothing about another's, and a re-arm is a fresh start.
     */
    private fun noteDeadLinkFailure(address: String) {
        val now = SystemClock.elapsedRealtime()
        deadLinkFailures[address] = (deadLinkFailures[address] ?: 0) + 1
        deadLinkSince.getOrPut(address) { now }
    }

    /** The phone answered, or this arming ended: the next failure starts a new streak. */
    private fun clearDeadLinkRecord(address: String) {
        deadLinkFailures.remove(address)
        deadLinkSince.remove(address)
        if (deadLinkBlockedLoggedFor == address) deadLinkBlockedLoggedFor = null
    }

    /** The gate [allowsRadioCycle] is refusing on, for the one line that says so. */
    private fun radioCycleBlocker(
        device: BluetoothDevice,
        reason: BluetoothWakePolicy.WakeReason,
        standDownSince: Long,
        now: Long,
        waitMs: Long = BluetoothRadioCyclePolicy.CYCLE_AFTER_MS,
    ): BluetoothRadioCyclePolicy.Blocker? = BluetoothRadioCyclePolicy.blocker(
        sdkInt = Build.VERSION.SDK_INT,
        verdict = BluetoothRadioCyclePolicy.Verdict.of(settings.nativeAaRadioCycleVerdict),
        reason = reason,
        pairingHasRunAaHere = pairingMayBeWoken(device),
        callActive = isCallActiveNow(),
        sessionInProgress = commManager.isConnected || isHandshakeInFlight() || isHandoffSettling(),
        standDownSinceMs = standDownSince,
        lastCycleMs = lastRadioCycleAt,
        cyclesUsed = radioCycles,
        now = now,
        waitMs = waitMs,
        vendorCallStack = com.andrerinas.openheadunit.phonecall.hzbhd.HzbhdBtService(context).isHzbhdUnit(),
    )

    /** A call rides on the link a cycle would drop, and the audio mode is the read that needs no permission. */
    private fun isCallActiveNow(): Boolean = try {
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).mode
        CallState.isCallActive(mode, MicRecorder.holdsAudioMode(mode)) || CallState.isCallStarting(mode)
    } catch (e: Exception) {
        // Unreadable is not a licence to drop somebody's call.
        true
    }

    /**
     * Drops and re-raises this unit's own Bluetooth, so the phone sees a fresh `ACL_CONNECTED` and
     * hands-free connect for an address that is connected with its profile. Blocking on purpose:
     * nothing should poke while the radio is down.
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun cycleOwnRadio(
        device: BluetoothDevice,
        standDownSince: Long,
        now: Long,
        linkWasAbsent: Boolean = false,
    ) {
        val adapter = BluetoothHelper.getBluetoothAdapter(context)
        val enabled = try { adapter != null && adapter.isEnabled } catch (e: Exception) { false }
        if (adapter == null || !enabled) {
            AppLog.i("NativeAA: this unit's Bluetooth is already off, so there is nothing to cycle.")
            return
        }
        radioCycles++
        lastRadioCycleAt = now
        settings.nativeAaLastRadioCycleAtMs = System.currentTimeMillis()
        val verdict = BluetoothRadioCyclePolicy.Verdict.of(settings.nativeAaRadioCycleVerdict)
        AppLog.i(
            "NativeAA: cycling this unit's Bluetooth to wake ${device.name ?: "unnamed"} " +
                "(${device.address}) — it has not started Android Auto in " +
                "${(now - standDownSince) / 1000}s, and a hands-free link that never changes raises " +
                "no event for the phone to notice. A poke would take that link and keep it; this " +
                "hands it back."
        )
        // The reconnect this produces is a real ACL_CONNECTED, so AutoStartReceiver will fire once,
        // as it does for a poke. Once per arming against the poke loop's every 15 s.
        var disableCalled = false
        // Cancellation is rethrown rather than caught as a failure. stop() cancels this job on every
        // mode change and user exit, and reading that as "the radio never came back" condemned a
        // healthy unit for the life of the install, which is the latch this policy exists to avoid.
        val offReached = try {
            adapter.disable()
            disableCalled = true
            awaitAdapterState(adapter, BluetoothAdapter.STATE_OFF, BluetoothRadioCyclePolicy.ADAPTER_OFF_WAIT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("NativeAA: this unit would not turn its Bluetooth off: ${e.message}")
            false
        }
        // Unconditional after a disable() that did not throw: the radio may still be on its way
        // down, and leaving it there would cost the user Bluetooth entirely.
        val onReached = if (!disableCalled) false else try {
            adapter.enable()
            awaitAdapterState(adapter, BluetoothAdapter.STATE_ON, BluetoothRadioCyclePolicy.ADAPTER_ON_WAIT_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("NativeAA: this unit would not turn its Bluetooth back on: ${e.message}")
            false
        }
        if (onReached) {
            reopenListenersAfterCycle()
            radioCycleQuietUntil[device.address] =
                SystemClock.elapsedRealtime() + BluetoothRadioCyclePolicy.POST_CYCLE_QUIET_MS
        }
        // Null where the radio never went down: nothing was cycled, so nothing was measured either.
        noteRadioCycleOutcome(verdict, if (offReached) onReached else null, linkWasAbsent)
    }

    /**
     * Polls rather than listening: [btStateReceiver] is for a bounce nobody asked for. The adapter
     * is held across the transition on purpose - it is a binder proxy and survives one, while
     * re-resolving it would run the secondary-service reflection eighty times a cycle.
     */
    private suspend fun awaitAdapterState(adapter: BluetoothAdapter, target: Int, boundMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + boundMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val state = try { adapter.state } catch (e: Exception) { null }
            if (state == target) return true
            delay(250)
        }
        return false
    }

    /** The radio is back, so take the listeners up without waiting for the reopen loop's own delay. */
    @SuppressLint("MissingPermission")
    private fun reopenListenersAfterCycle() {
        if (!isRunning || !aaListenerLost) return
        aaReopenAttempts = 0
        val adapter = BluetoothHelper.getBluetoothAdapter(context) ?: return
        reopenAaListener(adapter, "after this unit's Bluetooth was cycled to wake the phone")
    }

    /**
     * Records what the cycle cost, on the first one this unit ever made. A radio that never came
     * back is settled immediately; anything else waits for the unit's own stack to reconnect.
     */
    private fun noteRadioCycleOutcome(
        verdict: BluetoothRadioCyclePolicy.Verdict,
        backOn: Boolean?,
        linkWasAbsent: Boolean = false,
    ) {
        when (backOn) {
            null -> AppLog.w(
                "NativeAA: this unit's Bluetooth never went down, so nothing was cycled and nothing " +
                    "was measured. The hands-free link is untouched."
            )
            false -> AppLog.w(
                "NativeAA: this unit's Bluetooth did not come back after the cycle, so it will not " +
                    "be cycled again — the phone has to raise the Bluetooth event itself."
            )
            true -> Unit
        }
        if (!BluetoothRadioCyclePolicy.isProbe(verdict)) return
        val window = BluetoothRadioCyclePolicy.RECOVERY_WINDOW_MS
        radioCycleJob?.cancel()
        radioCycleJob = scope.launch(CoroutineName("NativeAa-RadioCycleProbe")) {
            val link = if (backOn != true) false else {
                delay(window)
                BluetoothHelper.handsFreeLinkState(context, includeGatewayRole = false)
            }
            val measured = BluetoothRadioCyclePolicy.verdictFrom(backOn, link, linkWasAbsent)
            if (!BluetoothRadioCyclePolicy.recordable(measured)) {
                AppLog.i(
                    if (linkWasAbsent) {
                        "NativeAA: this cycle was taken for a phone that held no link at all, so a " +
                            "link that is still missing says nothing about this unit's radio — it " +
                            "stays unmeasured rather than being condemned to never cycle again."
                    } else {
                        "NativeAA: this unit would not say whether its hands-free link came back " +
                            "after the Bluetooth cycle, so whether cycling works here stays unmeasured."
                    }
                )
                return@launch
            }
            settings.nativeAaRadioCycleVerdict = measured.ordinal
            if (measured == BluetoothRadioCyclePolicy.Verdict.RECOVERS) {
                AppLog.i(
                    "NativeAA: this unit's Bluetooth came back and reconnected its hands-free link " +
                        "within ${window / 1000}s of the cycle, so cycling is how this unit wakes a " +
                        "phone from now on."
                )
            } else {
                AppLog.w(
                    "NativeAA: this unit's hands-free link is still down ${window / 1000}s after " +
                        "the Bluetooth cycle, so cycling costs more than it buys here and will not " +
                        "be used again."
                )
            }
        }
    }

    /**
     * Keep the durable record of another device holding this unit's hands-free link in step.
     *
     * The banner is the surface because the lever is the other device rather than a setting here,
     * and the poke loop retires it itself the first pass that reads the link free.
     */
    private fun noteForeignHandsFreeLink(verdict: BluetoothWakePolicy.ForeignLink) {
        when (verdict) {
            // Once, not on every pass: this runs each poke round, and a moving stamp would put the
            // banner back in front of a user who had just dismissed it.
            BluetoothWakePolicy.ForeignLink.RAISE ->
                ConnectionIssues.raiseOnce(context, ConnectionIssue.HANDS_FREE_HELD_ELSEWHERE)
            BluetoothWakePolicy.ForeignLink.CLEAR ->
                ConnectionIssues.clear(context, ConnectionIssue.HANDS_FREE_HELD_ELSEWHERE)
            BluetoothWakePolicy.ForeignLink.UNCHANGED -> Unit
        }
    }

    /** Say once per arming what this unit is known to do with its hands-free link when woken. */
    private fun noteWakeDamageVerdict() {
        val message = when (NativeAaWakeDamagePolicy.Verdict.of(settings.nativeAaWakeDamageVerdict)) {
            NativeAaWakeDamagePolicy.Verdict.UNKNOWN ->
                "not yet measured on this unit, so the first one is the measurement"
            NativeAaWakeDamagePolicy.Verdict.SAFE ->
                "measured safe on this unit: the hands-free link came back on its own"
            NativeAaWakeDamagePolicy.Verdict.DESTRUCTIVE ->
                "measured to cost this unit its hands-free link for good, so none will go out " +
                    "until ${NativeAaWakeDamagePolicy.REPROBE_AFTER_ARMINGS} armings have waited " +
                    "it out (${settings.nativeAaWakeArmingsWithoutSession} so far) or " +
                    "\"Re-measure the Bluetooth wake\" is used"
        }
        AppLog.i("NativeAA: waking a phone over a hands-free link it holds is $message.")
    }

    /**
     * Holds the poke loop off [device] while its hands-free link has a chance to return, then, on
     * the first escalated wake this unit has ever made, records whether it did. The hold is the
     * repair; the reading is what lets a unit that never recovers stop waking by itself.
     */
    private fun armWakeProbe(device: BluetoothDevice, verdict: NativeAaWakeDamagePolicy.Verdict) {
        val window = NativeAaWakeDamagePolicy.PROBE_WINDOW_MS
        escalationProbeUntil[device.address] = SystemClock.elapsedRealtime() + window
        if (!NativeAaWakeDamagePolicy.isProbe(verdict, settings.nativeAaWakeArmingsWithoutSession)) return
        val acceptedBefore = acceptedAaConnectionThisArming
        wakeProbeJob?.cancel()
        wakeProbeJob = scope.launch(CoroutineName("NativeAa-WakeProbe")) {
            delay(window)
            val returned = BluetoothHelper.handsFreeLinkState(context, includeGatewayRole = false)
            val measured = NativeAaWakeDamagePolicy.verdictFrom(
                linkReturned = returned,
                wakeStartedAaSession = !acceptedBefore && acceptedAaConnectionThisArming,
            )
            if (!NativeAaWakeDamagePolicy.recordable(measured)) {
                AppLog.i("NativeAA: this unit would not say whether its hands-free link came back " +
                    "after the wake, so whether a wake costs it the link stays unmeasured.")
                return@launch
            }
            settings.nativeAaWakeDamageVerdict = measured.ordinal
            settings.nativeAaWakeArmingsWithoutSession = 0
            if (measured == NativeAaWakeDamagePolicy.Verdict.SAFE) {
                AppLog.i("NativeAA: the wake either brought the phone in or the hands-free link " +
                    "came back within ${window / 1000}s, so waking over it costs this unit a blip " +
                    "and will keep being used.")
            } else {
                AppLog.w("NativeAA: the hands-free link is still down ${window / 1000}s after the " +
                    "wake. On this unit a wake costs the link for good, so it will not be used " +
                    "again — the phone has to raise the Bluetooth event itself.")
            }
        }
    }

    /**
     * Waits out a poke already inside `socket.connect()` for [device], and says whether this one
     * may now open its own. False means another poke has been connecting to this phone for the
     * whole bound: a second socket to a stuck one only made every record fail.
     */
    private suspend fun awaitPokeSlot(device: BluetoothDevice): Boolean {
        var waitedMs = 0L
        while (isRunning) {
            when (PokeOverlapPolicy.step(pokeConnectingTo, device.address, waitedMs)) {
                PokeOverlapPolicy.Step.PROCEED -> return true
                PokeOverlapPolicy.Step.ABANDON -> {
                    AppLog.i("NativeAA: another poke has been connecting to ${device.name} for " +
                        "${waitedMs}ms — not opening a second socket to it.")
                    return false
                }
                PokeOverlapPolicy.Step.WAIT -> {
                    if (waitedMs == 0L) {
                        AppLog.i("NativeAA: another poke is already connecting to ${device.name} — " +
                            "waiting for it rather than opening a second socket.")
                    }
                    delay(PokeOverlapPolicy.POLL_MS)
                    waitedMs += PokeOverlapPolicy.POLL_MS
                }
            }
        }
        // Falling out of the loop means isRunning went false, which used to return here in silence -
        // so a "Wake this device" a user pressed left no line at all saying why nothing happened.
        AppLog.i(
            "NativeAA: not waking ${device.name} — " +
                (pokeNotReadyReason() ?: "the handshake servers stopped while the poke was waiting")
        )
        return false
    }

    /**
     * Tries each of [BluetoothWakePolicy.POKE_TARGETS] in turn, holding whichever connects for
     * [holdMs]. Both poke entry points come through here, so one check covers the retry loop and the
     * manual poke alike. The outcome separates a stand-down, which opens nothing, from a dial that
     * nothing answered: a budget counted in attempts must not spend one on the first.
     */
    private suspend fun pokeDevice(device: BluetoothDevice, holdMs: Long): BluetoothWakePolicy.WakeOutcome {
        // Only a poke that connects can be refused; every other way out of here says nothing about it.
        lastPokeRefusedMac = null
        // Credentials may queue this worker before the OEM carrier is selected. Never let
        // that stale Android-radio job compete with the manufacturer's HFP/AA connection.
        if (usesHctCarrier()) return BluetoothWakePolicy.WakeOutcome.STOOD_DOWN
        // A poke that connects takes the phone's single hands-free slot, and this unit's own client
        // is dropped to make room. The link reads are adapter-wide, so the policy is told which role
        // is up and what the target itself is doing, and says whose link it takes it to be.
        val decision = BluetoothWakePolicy.wakeDecision(
            clientRoleLink = BluetoothWakePolicy.HandsFreeLink.of(
                BluetoothHelper.handsFreeLinkState(context, includeGatewayRole = false)
            ),
            gatewayRoleLink = BluetoothWakePolicy.HandsFreeLink.of(BluetoothHelper.gatewayHandsFreeLinkState(context)),
            targetLink = BluetoothWakePolicy.TargetLink.of(BluetoothHelper.deviceConnectionState(device)),
            linkIsAnotherPhones = NativeDriverSelectionPolicy.handsFreeLinkIsAnotherPhones(
                targetMac = device.address ?: "",
                switchedAwayFrom = switchedAwayFromMac,
                switchAgeMs = SystemClock.elapsedRealtime() - driverSwitchStartedAt
            )
        )
        if (!decision.poke) {
            val now = SystemClock.elapsedRealtime()
            // The stamp outlives an escalated wake on purpose: it dates the stand-down, so the
            // second wake is spaced by the cooldown rather than by a fresh 90 s wait. Only the guard
            // letting go of this device clears it.
            val standDownSince = handsFreeStandDownSince.getOrPut(device.address) { now }
            standDownReachedThisArming = true
            // The cycle and the wake are chosen between in one place so they can never both run for
            // one pass. Below API 33 the cycle goes first: it gives the link back, the wake cannot.
            val action = BluetoothRadioCyclePolicy.chooseAction(
                cycleAllowed = allowsRadioCycle(device, decision.reason, standDownSince, now),
                wakeAllowed = { escalateHandsFreeWake(device, decision.reason, standDownSince, now) },
            )
            when (action) {
                BluetoothRadioCyclePolicy.StandDownAction.CYCLE_RADIO -> {
                    cycleOwnRadio(device, standDownSince, now)
                    return BluetoothWakePolicy.standDownOutcome(decision.reason)
                }
                BluetoothRadioCyclePolicy.StandDownAction.NOTHING -> {
                    noteHandsFreePokeSkip(device, decision.reason)
                    return BluetoothWakePolicy.standDownOutcome(decision.reason)
                }
                BluetoothRadioCyclePolicy.StandDownAction.ESCALATED_WAKE -> Unit
            }
        } else {
            handsFreeStandDownSince.remove(device.address)
            // A link that is absent makes the poke the only thing that could raise it, so a failed
            // poke is retried rather than stood down. What it must not do is retry forever: where
            // this unit's stack will not raise the link, the loop used to poke every 15 s with no
            // end and the card sat at "Waking your phone" until the radio was cycled by hand. Once
            // the failures are evidence rather than a slow phone, the cycle that cured it is chosen
            // instead — under the same gates that make it safe, and once per arming.
            val now = SystemClock.elapsedRealtime()
            val firstFailure = deadLinkSince[device.address]
            if (firstFailure != null &&
                DeadLinkRecoveryPolicy.shouldCycle(
                    failedPokes = deadLinkFailures[device.address] ?: 0,
                    reason = decision.reason,
                    streakAgeMs = now - firstFailure,
                )
            ) {
                if (allowsRadioCycle(
                        device, decision.reason, firstFailure, now,
                        waitMs = DeadLinkRecoveryPolicy.MIN_STREAK_MS,
                    )
                ) {
                    cycleOwnRadio(device, firstFailure, now, linkWasAbsent = true)
                    clearDeadLinkRecord(device.address)
                    return BluetoothWakePolicy.WakeOutcome.STOOD_DOWN
                }
                // Said once per arming rather than every pass: the streak that earned the cycle is
                // the useful line, and a refusal nobody explains is what hid the previous version
                // of this policy never firing at all.
                if (deadLinkBlockedLoggedFor != device.address) {
                    deadLinkBlockedLoggedFor = device.address
                    val gate = radioCycleBlocker(device, decision.reason, firstFailure, now)
                    if (gate == BluetoothRadioCyclePolicy.Blocker.SDK_TOO_NEW) {
                        // From Android 13 up the app may not switch the unit's Bluetooth off, so
                        // the cure this streak earned is unreachable and the "waking" pill has no
                        // in-app way off. A warning, not an info: it is the one refusal a user can
                        // act on, and exports reach the log at the default level.
                        AppLog.w(
                            "NativeAA: ${deadLinkFailures[device.address] ?: 0} failed pokes at " +
                                "${device.name ?: "unnamed"} (${device.address}) over " +
                                "${(now - firstFailure) / 1000}s earn a radio cycle, but this " +
                                "Android version will not let the app cycle the unit's Bluetooth, " +
                                "so the wake needs a hand: toggle the phone's or the unit's " +
                                "Bluetooth off and on, or restart Open Headunit."
                        )
                        ToastUtils.showToast(
                            context,
                            R.string.native_aa_wake_stuck_hint,
                            Toast.LENGTH_LONG,
                            force = true
                        )
                    } else {
                        AppLog.i(
                            "NativeAA: ${deadLinkFailures[device.address] ?: 0} failed pokes at " +
                                "${device.name ?: "unnamed"} (${device.address}) over " +
                                "${(now - firstFailure) / 1000}s earn a radio cycle, but " +
                                "$gate refuses it."
                        )
                    }
                }
            }
        }
        // Recorded here rather than after a successful connect, so a target whose Bluetooth is off
        // still produces the verdict: it reads as absent, which is the arm that raises.
        val foreignLink = BluetoothWakePolicy.foreignHandsFreeLink(decision.reason)
        noteForeignHandsFreeLink(foreignLink)
        if (decision.reason != BluetoothWakePolicy.WakeReason.NO_LINK) {
            val why = when (decision.reason) {
                BluetoothWakePolicy.WakeReason.SWITCH_TARGET -> "the link is the phone being switched away from"
                BluetoothWakePolicy.WakeReason.GATEWAY_ONLY ->
                    "the link is in the gateway role, so its other end is this unit's own car kit or headset"
                else -> "the phone holds no connection to this unit, so the link is not its"
            }
            val cost = if (foreignLink == BluetoothWakePolicy.ForeignLink.RAISE) {
                " A unit that serves one hands-free link at a time has none left to give this " +
                    "phone, so Android Auto on it may never see a connected profile until the " +
                    "other device lets go."
            } else {
                ""
            }
            AppLog.i("NativeAA: poking ${device.name ?: "unnamed"} (${device.address}) " +
                "with a hands-free link up: $why.$cost")
        }
        handsFreeSkipLoggedFor = null

        // connect() against an unpaired device makes the OS solicit pairing as a side effect, and
        // the user meant "wake my phone", not "ask to pair with it again".
        if (!BluetoothWakePolicy.mayPoke(bondReadingFor(device))) {
            AppLog.w("NativeAA: Not poking ${device.name ?: "unnamed"} (${device.address}) — it is not " +
                "currently paired with this head unit, and connecting to an unpaired device would " +
                "ask the user to pair rather than wake anything.")
            return BluetoothWakePolicy.WakeOutcome.NOT_PAIRED
        }

        pokeAttemptInFlight = true
        val pokeStartedAt = SystemClock.elapsedRealtime()
        fun logCancelled() = AppLog.i(
            "NativeAA: the wake was cancelled after ${SystemClock.elapsedRealtime() - pokeStartedAt} ms"
        )
        try {
            for (uuid in BluetoothWakePolicy.POKE_TARGETS) {
                // cancel() cannot interrupt a blocking connect(), so a cancelled poke arrives here
                // with its first record already spent. Stop rather than spend the second one too.
                currentCoroutineContext().ensureActive()
                val profile = BluetoothWakePolicy.profileName(uuid)
                var socket: BluetoothSocket? = null
                try {
                    socket = device.createRfcommSocketToServiceRecord(uuid)
                    pokeSocketInFlight.set(socket)
                    currentCoroutineContext().ensureActive()
                    AppLog.i("NativeAA: Calling socket.connect() for ${device.name} via $profile ($uuid)...")
                    pokeConnectingTo = device.address
                    socket.connect()
                    // A cancel that closed the socket can still let connect() return: stop before the hold.
                    currentCoroutineContext().ensureActive()
                    // Cleared before the hold, not in the finally below: the marker means "inside
                    // connect()", and a hold that keeps it set would stall the next poke for
                    // nothing - the phone is already awake by then.
                    pokeConnectingTo = null
                    // The socket reached the phone, so whatever this unit's link was doing, the
                    // dead-link streak is over and the next session end starts from nothing.
                    clearDeadLinkRecord(device.address)
                    // Named, not just the UUID: which record we ended up on is the first thing to
                    // check when a reporter's calls come out of the phone instead of the car.
                    AppLog.i("NativeAA: Successfully poked ${device.name} via $profile. Holding ${holdMs}ms...")
                    // Counted before the hold, so a poke that is cancelled mid-hold still counts:
                    // the phone answered, which is the whole point of the count.
                    pokesSinceLastAccept++
                    val refused = holdPoke(socket, device, profile, uuid, holdMs)
                    lastPokeRefusedMac = if (refused) device.address else null
                    return BluetoothWakePolicy.WakeOutcome.ANSWERED
                } catch (e: CancellationException) {
                    // Rethrow instead of falling through to the next UUID: a cancelled poke (e.g.
                    // handleHandshake()'s pokeJob?.cancel() once a real handshake lands) must stop
                    // immediately, not fire another real, blocking socket.connect() on the same
                    // physical radio right as the critical WifiStartRequest send is about to happen.
                    logCancelled()
                    throw e
                } catch (e: Exception) {
                    // cancelPoke() closes the socket to abort connect(): that throw is a cancel, not a dead link.
                    val cancelled = !currentCoroutineContext().isActive
                    // Info, not debug: the success above is info, so a reporter at the default level
                    // saw the attempt and never its outcome. Address as well as name, because
                    // getName() is null for an unbonded device.
                    if (cancelled) {
                        logCancelled()
                    } else {
                        AppLog.i("NativeAA: Poke via $profile to ${device.name ?: "unnamed"} (${device.address}) failed: ${e.message}")
                    }
                    if (DeadLinkRecoveryPolicy.countsPokeFailure(cancelled)) noteDeadLinkFailure(device.address)
                    if (cancelled) throw CancellationException("the wake was cancelled")
                } finally {
                    pokeConnectingTo = null
                    socket?.let {
                        // Only this call's socket: an older poke must not clear a newer poke's.
                        pokeSocketInFlight.compareAndSet(it, null)
                        closePhoneSocket(it)
                    }
                }
            }
            return BluetoothWakePolicy.WakeOutcome.DIALLED
        } finally {
            pokeConnectingTo = null
            pokeAttemptInFlight = false
        }
    }

    /**
     * Whether to speak first on a hands-free socket rather than only answering on it.
     *
     * [standingIn] is per radio, not the field: only the primary radio writes `standingInForHfp`, so
     * a secondary radio publishing its own stand-in has to pass its own answer or it would never
     * open the link. The gateway role is excluded from the link read because it reports this unit's
     * own headset, which does not compete with standing in for the projecting phone.
     */
    private fun shouldInitiateSlc(standingIn: Boolean): Boolean {
        val handsFreeLink = BluetoothWakePolicy.HandsFreeLink.of(
            BluetoothHelper.handsFreeLinkState(context, includeGatewayRole = false)
        )
        val open = HfpServiceRecordPolicy.shouldOpenServiceLevelConnection(standingIn, handsFreeLink)
        // Standing down for a real link is the reason this is safe to have on by default, so say it
        // happened. Only reachable from an accepted socket: the poke's own guard refuses earlier on
        // the same reading, so this cannot repeat with the retry loop.
        if (!open && standingIn && handsFreeLink == BluetoothWakePolicy.HandsFreeLink.CONNECTED) {
            AppLog.i(
                "NativeAA: a real hands-free link is up, so the stand-in does not open one - " +
                    "the phone's own hands-free device answers it, this app cannot."
            )
        }
        return open
    }

    /**
     * Holds a connected poke for [holdMs], speaking hands-free over it where that is what it
     * reached.
     *
     * The targets, the hold and the retry cadence are unchanged; what is new is that the channel is
     * not silent. A phone moves its hands-free profile to connecting on our incoming connection and
     * then waits for us to open the exchange, so a silent hold times out there and never becomes the
     * connected profile Android Auto requires before it will start wireless setup.
     *
     * Returns true when the phone refused the hands-free connection outright. A refusing phone drops
     * its whole link within half a second, so the hold ends there and the caller asks again on
     * [HandsFreeRefusalPolicy]'s slower cadence.
     */
    @SuppressLint("MissingPermission")
    private suspend fun holdPoke(
        socket: BluetoothSocket,
        device: BluetoothDevice,
        profile: String,
        uuid: UUID,
        holdMs: Long
    ): Boolean {
        if (!shouldInitiateSlc(standingInForHfp) || !BluetoothWakePolicy.carriesServiceLevelConnection(uuid)) {
            delay(holdMs)
            return false
        }
        // Written from the walk's own coroutine. Read once mid-hold, for the refusal check, and again
        // after the scope below joins it, which is the ordering edge for the report. A poke cancelled
        // by a real handshake landing never reaches either.
        val reached = java.util.concurrent.atomic.AtomicReference(HfpSlcInitiator.Stage.IDLE)
        var linkAfterProbe = BluetoothWakePolicy.TargetLink.UNREADABLE
        coroutineScope {
            // A child of this poke, not of the service scope, so cancelling the poke job unwinds it
            // and joins it before pokeDevice()'s own finally closes the socket underneath it.
            val slc = launch(CoroutineName("NativeAa-HfpSlc-${device.address}")) {
                serveHfpSocket(socket, "$profile poke to ${device.address}", initiate = true, closeWhenDone = false) {
                    reached.set(it)
                }
            }
            try {
                // A refusing phone drops its whole link within half a second, and holding a socket it
                // has already let go of only delays the next ask.
                val probeMs = minOf(HandsFreeRefusalPolicy.LINK_PROBE_MS, holdMs)
                delay(probeMs)
                linkAfterProbe = BluetoothWakePolicy.TargetLink.of(BluetoothHelper.deviceConnectionState(device))
                if (!HandsFreeRefusalPolicy.refused(reached.get(), linkAfterProbe)) delay(holdMs - probeMs)
            } finally {
                slc.cancel()
            }
        }
        val stage = reached.get()
        if (stage == HfpSlcInitiator.Stage.ESTABLISHED) {
            if (HandsFreeRefusalPolicy.retiresRefusal(device.address, handsFreeRefuserMac)) {
                handsFreeRefuserMac = null
                ConnectionIssues.clear(context, ConnectionIssue.PHONE_REFUSED_HANDS_FREE)
            }
            return false
        }
        if (HandsFreeRefusalPolicy.refused(stage, linkAfterProbe)) {
            AppLog.w(
                "NativeAA: ${device.name ?: "unnamed"} (${device.address}) took the hands-free " +
                    "connection and dropped its whole link at once, so it is refusing another Bluetooth " +
                    "audio device. Phones hold two at a time, and the car's own Bluetooth plus earbuds " +
                    "or a headset fill them: disconnect one and this unit connects by itself."
            )
            handsFreeRefuserMac = device.address
            ConnectionIssues.raiseOnce(context, ConnectionIssue.PHONE_REFUSED_HANDS_FREE)
            return true
        }
        HfpServiceRecordPolicy.standInRefusalReason(initiated = true, stage = stage)?.let { why ->
            AppLog.i(
                "NativeAA: the hands-free connection to ${device.name ?: "unnamed"} " +
                    "(${device.address}) did not complete in ${holdMs}ms: $why. Android Auto will " +
                    "not start wireless setup without one."
            )
        }
        return false
    }

    /**
     * Wakes up the phone by attempting a brief connection to an HFP/HSP profile, signaling it
     * to start looking for the head unit. Retried every 15s (matching the retry cadence of both
     * nisargjhaveri/WirelessAndroidAutoDongle and mossyhub/openautolink) until a real handshake
     * starts or another session (USB/etc.) takes over, instead of giving up after a single pass.
     *
     * Never runs while a handoff is settling: AapService re-invokes this on every credential
     * re-delivery, and the phone *joining our group* is itself a P2P connection change, hence a
     * re-delivery. That put a real RFCOMM connect() in the middle of the phone's DHCP exchange.
     */
    /**
     * Wakes the phone while the group is still forming, rather than waiting for the credentials it
     * does not need yet. The handshake opens with the version exchange and waits for credentials
     * afterwards, so the phone's own wake latency runs alongside the bring-up instead of after it.
     */
    fun triggerEarlyWake(userExited: Boolean) {
        // isActive() is "started, and the listener not closed for this session": the accept loop
        // is launched in the same start() call, so this is as close to "accepting" as there is.
        if (!EarlyWakePolicy.mayWakeBeforeCredentials(
                listenersOpen = isActive() || measuringDaemon || enablingAndroidBluetooth,
                credentialsPresent = credentials != null,
                userExited = userExited,
                sessionUp = commManager.isConnected,
            )
        ) return
        AppLog.i("NativeAA: waking the phone while the WiFi group is still forming.")
        triggerPoke()
    }

    fun triggerPoke() {
        if (isHandoffSettling()) {
            // Info, not debug: this line is the evidence the suppression is working, and reporter
            // logs default to INFO.
            AppLog.i("NativeAA: Handoff still settling — not starting a poke that would compete with the phone's WiFi association.")
            return
        }
        if (!wakesPhone()) {
            // Info for the same reason as the line above: it is the evidence the stand-down holds.
            AppLog.i("NativeAA: the phone ended the last session itself — listening for it rather than waking it.")
            return
        }
        if (isSelectionCanceled) {
            AppLog.i("NativeAA: Driver selection was explicitly canceled by user — skipping automated poke.")
            return
        }
        // A chosen driver outranks the round-robin. manualPoke() takes this same slot and clears
        // lastPokeTriggerCredentials, so without this the next credential redelivery cancelled the
        // poke aimed at the phone the user had just picked and went back to waking everybody.
        if (manualPokeInFlight) {
            // A pick past its rounds that only refuses hands over after its next ask; none is cut short.
            wakeLoopWaited = true
            AppLog.i("NativeAA: a chosen driver's wake poke is running — not replacing it with the multi-device loop.")
            return
        }
        // On the module route the poke below is meaningless: it dials the phone over the radio the
        // phone is not paired to. Ask the module to bring the link up instead. Branching here rather
        // than at the callers covers the credential path and WppAction.ResumePoke at once.
        moduleCarrier?.let {
            if (it.sendsWake) ConnectionStageTracker.report(ConnectionStage.WAKING_PHONE)
            it.requestWake()
            return
        }
        // No route yet, and the one being measured is probably the module: an HFP poke is wasted.
        if (enablingAndroidBluetooth) {
            wakeAwaitingModule = true
            AppLog.i("NativeAA: the selected Android Bluetooth adapter is still turning on, so the wake waits.")
            return
        }
        if (measuringDaemon) {
            wakeAwaitingModule = true
            AppLog.i("NativeAA: the vendor daemon is still being asked for a route, so the wake waits for it.")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
                AppLog.w("NativeAA: Missing BLUETOOTH_CONNECT. Cannot triggerPoke.")
                return
            }
        }
        val adapter = BluetoothHelper.getBluetoothAdapter(context) ?: return

        // Named pokeKey, not credentials: the coroutine below tests the *property* for readiness, and
        // a local called credentials would shadow it with a Triple that is never null.
        val snapshot = credentials
        val pokeKey = Triple(snapshot?.ssid ?: "", snapshot?.ip ?: "", snapshot?.bssid ?: "")
        if (!EarlyWakePolicy.shouldRestartLoop(pokeJob?.isActive == true, lastPokeTriggerCredentials, pokeKey)) {
            AppLog.d("NativeAA: a wake poke is already running for these credentials - not restarting it.")
            lastPokeTriggerCredentials = pokeKey
            // The loop re-reads credentials every pass, so from here it is a credentialed one.
            if (!EarlyWakePolicy.isEmptyKey(pokeKey)) pokeLoopStartedEmpty = false
            return
        }
        if (!EarlyWakePolicy.mayStartWithoutCredentials(EarlyWakePolicy.isEmptyKey(pokeKey), earlyWakeSpent)) {
            AppLog.i("NativeAA: not waking the phone again before the WiFi group exists; the last wake brought it back to nothing.")
            return
        }
        lastPokeTriggerCredentials = pokeKey
        pokeLoopStartedEmpty = EarlyWakePolicy.isEmptyKey(pokeKey)

        pokeJob?.cancel()
        pokeDeferralLogged = false
        pokeJob = scope.launch(Dispatchers.IO + CoroutineName("NativeAa-Wakeup")) {
            // isActive() goes true in the same start() that launches the accept loop, so this
            // usually costs nothing; it is here for a poke triggered before start() has run.
            var waitedMs = 0L
            while (!isActive() && waitedMs < POKE_READY_WAIT_MS && isActive) {
                delay(POKE_READY_POLL_MS)
                waitedMs += POKE_READY_POLL_MS
            }
            if (usesHctCarrier()) {
                reportHctNetworkReady()
                return@launch
            }
            AppLog.d("NativeAA: wake poke starting (listeners ready after ${waitedMs}ms).")

            // A delay, not a gate that returns: triggerPoke() is edge triggered, so a deadline read
            // on entry would drop this poke and leave nothing to fire the next one.
            val settleMs = SessionEndGroupPolicy.wakeSettleRemainingMs(
                sessionEndedAt, SystemClock.elapsedRealtime()
            )
            if (settleMs > 0) {
                AppLog.i("NativeAA: the session just ended, so the first poke waits ${settleMs}ms for the phone's WiFi to settle.")
                delay(settleMs)
            }

            // Waited here as well as at the foot of the loop, because a refusal always arrives by
            // way of a handshake, and handing over the credentials cancels this loop - so a gap
            // held only at the foot is never reached. Measured held only there: a flat 15 s
            // cadence, eleven pokes past the widening.
            val refusalWaitMs = JoinRefusalPolicy.remainingDelayMs(
                consecutiveJoinRefusals, POKE_RETRY_GAP_MS, lastJoinRefusalAtMs,
                SystemClock.elapsedRealtime()
            )
            if (refusalWaitMs > 0) {
                AppLog.i(
                    "NativeAA: the phone has refused this network $consecutiveJoinRefusals times in " +
                        "a row, so the next wake waits ${refusalWaitMs}ms."
                )
                delay(refusalWaitMs)
            }

            // One re-arm per loop. rearmForNextSession() also clears the driver prompt and the
            // handshake backoff, so asking it every pass would wipe a selection the user is inside.
            var rearmAsked = false
            while (isActive) {
                if (!wakesPhone()) break
                when (PokeReadinessPolicy.step(isRunning, aaListenersClosedForSession, commManager.isConnected)) {
                    PokeReadinessPolicy.Step.STOP -> break
                    PokeReadinessPolicy.Step.REARM_FIRST -> {
                        if (rearmAsked) break
                        rearmAsked = true
                        AppLog.i("NativeAA: the Android Auto listeners are closed, so the wake poke reopens them before waking the phone.")
                        rearmForNextSession()
                        if (!isActive()) break
                    }
                    PokeReadinessPolicy.Step.POKE -> {}
                }
                if (settings.nativeDriverSelectionMode == NativeDriverSelectionPolicy.Mode.ALWAYS &&
                    pendingSelectionTargetMac == null
                ) {
                    AppLog.i("NativeAA: Driver selection is ALWAYS — waiting for explicit user pick instead of auto-poking.")
                    ConnectionStageTracker.retreat(ConnectionStage.WAKING_PHONE, ConnectionStage.WAITING_FOR_PHONE)
                    break
                }
                // Asked of the screen, never of the settings, and on every pass rather than once on
                // entry: deferring on shouldShowSelector() stranded a unit nobody was in front of,
                // and deciding it on entry made the deadline wait for the next credential delivery,
                // which is about a minute.
                when (NativeDriverSelectionPolicy.pokeHold(
                    promptActive = isSelectionPromptActive,
                    targetChosen = pendingSelectionTargetMac != null,
                    promptAgeMs = SystemClock.elapsedRealtime() - selectionPromptShownAt,
                    timeoutSec = settings.nativeDriverSelectionTimeoutSec
                )) {
                    NativeDriverSelectionPolicy.PokeHold.HOLD -> {
                        if (!promptHoldLogged) {
                            promptHoldLogged = true
                            AppLog.i("NativeAA: Multi-driver selection is active and awaiting user choice — deferring automated multi-device poke loop.")
                        }
                        delay(PROMPT_POLL_MS)
                        continue
                    }
                    NativeDriverSelectionPolicy.PokeHold.EXPIRED -> {
                        AppLog.i("NativeAA: the driver prompt went unanswered — waking every paired phone again.")
                        clearSelectionPrompt()
                        promptHoldLogged = false
                    }
                    NativeDriverSelectionPolicy.PokeHold.GO -> promptHoldLogged = false
                }

                val settling = isHandoffSettling()
                val handshaking = isHandshakeInFlight()
                val sessionUp = commManager.isConnected ||
                    commManager.connectionState.value is CommManager.ConnectionState.Connecting
                val userConfiguring = try { userConfiguringProvider() } catch (e: Exception) { false }
                when (NativeHandoffPolicy.loopStep(settling, handshaking, sessionUp, userConfiguring)) {
                    NativeHandoffPolicy.LoopStep.STOP -> {
                        AppLog.i(
                            "NativeAA: Stopping poke retry loop " +
                                "(settling=$settling, handshake=$handshaking, session=$sessionUp)."
                        )
                        break
                    }
                    NativeHandoffPolicy.LoopStep.DEFER -> {
                        if (!pokeDeferralLogged) {
                            pokeDeferralLogged = true
                            AppLog.i("NativeAA: the settings screen is open, so the wake poke waits until it closes.")
                        }
                        delay(POKE_RETRY_GAP_MS)
                        continue
                    }
                    NativeHandoffPolicy.LoopStep.POKE -> pokeDeferralLogged = false
                }

                // Two questions, two answers. Skipping a poke is retried seconds later; forgetting
                // a MAC is permanent, so it needs evidence the device is really gone rather than an
                // adapter that happened to be off. Both are in the policy.
                val manufacturerPairing = BluetoothPeerDiscovery.manufacturerInventory(context)
                val learnedMacs = settings.nativeLearnedPhones
                // Android's missing bond is not an unpair event from an external module, so the
                // manufacturer history is asked too before a learned phone is forgotten.
                val staleLearned = learnedMacs.filter { mac ->
                    BluetoothWakePolicy.shouldForget(
                        bondReadingFor(adapter, mac), manufacturerPairing.manufacturerPairing(mac)
                    )
                }
                if (staleLearned.isNotEmpty()) {
                    AppLog.w("NativeAA: Dropping learned phone(s) no longer paired: $staleLearned")
                    settings.nativeLearnedPhones = learnedMacs - staleLearned.toSet()
                }
                val candidates = BluetoothHelper.driverCandidates(
                    context, settings.nativePhonesList, settings.nativeProvenPhones
                )
                val plan = currentWakePlan(candidates)
                noteWakePlan(plan, candidates)
                val plannedDevices = plan.order.mapNotNull { mac ->
                    candidates.offered.firstOrNull { it.address.equals(mac, ignoreCase = true) }
                }
                // Each pass, not only a restart: a redelivery of the same credentials never restarts a running loop.
                dropExpiredRefusingPick()
                // Only these phones can leave the refusing pick out; a pick the driver named keeps its slow asks.
                val unplannedPick = HandsFreeRefusalPolicy.unplannedAsk(refusingPick.reference, plannedDevices.map { it.address })
                    ?.let { mac -> try { adapter.getRemoteDevice(mac) } catch (_: Exception) { null } }
                val carPlayEnabled = settings.showsCarPlay() &&
                    com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeWiring.enabled(context)
                val knownCarPlayMacs = if (carPlayEnabled) {
                    com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager.knownPhoneMacs(context)
                } else emptySet()
                val devicesToPoke = (plannedDevices + listOfNotNull(unplannedPick)).filterNot { dev ->
                    carPlayEnabled && DriverPlatformPolicy.detectPlatform(
                        mac = dev.address,
                        name = runCatching { dev.name }.getOrNull(),
                        uuids = runCatching { dev.uuids?.map { it.uuid.toString() } }.getOrNull(),
                        knownCarPlayMacs = knownCarPlayMacs,
                        provenAaMacs = settings.nativeProvenPhones,
                        carPlayEnabled = true,
                        androidAutoEnabled = settings.showsAndroidAuto(),
                    ) == DriverPlatformPolicy.Platform.CARPLAY
                }
                if (candidates.offered.isEmpty()) {
                    AppLog.w(
                        "NativeAA: no paired device advertises the Audio Gateway record, so nothing " +
                            "is poked. Choose the phone in Auto Start settings if this is wrong."
                    )
                } else if (candidates.hidden.isNotEmpty()) {
                    AppLog.i("NativeAA: ${candidates.hidden.size} paired device(s) are not phones and are not poked.")
                }

                if (devicesToPoke.isEmpty()) {
                    if (manufacturerPairing.peers.isNotEmpty()) {
                        AppLog.w(
                            "NativeAA: No eligible Android wake target; manufacturer pairing history " +
                                "exists but does not establish an Android RFCOMM route. " +
                                manufacturerPairing.diagnostic()
                        )
                    } else {
                        AppLog.w("NativeAA: No eligible paired Bluetooth devices found to poke.")
                    }
                    // The credentials handler already said "waking" before this loop ran.
                    ConnectionStageTracker.retreat(ConnectionStage.WAKING_PHONE, ConnectionStage.WAITING_FOR_PHONE)
                    return@launch
                }

                // The loop used to be cancelled outright when a prompt went up, which is what made
                // its own deadline unreachable. It stops at the next device and holds instead.
                var promptTookOver = false
                for (device in devicesToPoke) {
                    promptTookOver = isSelectionPromptActive && pendingSelectionTargetMac == null
                    if (!isActive() || !isActive || isHandshakeInFlight() ||
                        isHandoffSettling() || promptTookOver) break
                    if (commManager.isConnected) {
                        AppLog.i("NativeAA: USB/other session became active mid-poke. Stopping poke loop.")
                        break
                    }
                    val refusingStamp = IntArray(1)
                    val refusing = refusingPick.get(refusingStamp)?.takeIf { it.mac.equals(device.address, ignoreCase = true) }
                    if (refusing != null && !HandsFreeRefusalPolicy.askDue(refusing, SystemClock.elapsedRealtime())) continue
                    val planKey = device.address.uppercase()
                    val planRefusal = if (refusing == null) planRefusals[planKey] else null
                    if (!HandsFreeRefusalPolicy.planAskDue(planRefusal, SystemClock.elapsedRealtime())) continue

                    // Pre-flight: Ensure WiFi credentials (SSID/IP) are ready before connecting RFCOMM to phone.
                    // If RFCOMM connects before WiFi credentials exist, the phone times out after 10s waiting for WifiStartRequest.
                    if (credentials == null) {
                        AppLog.i("NativeAA: WiFi credentials not ready before poke. Requesting WiFi refresh...")
                        launcher.triggerWifiDirectRefresh()
                        var waitedMs = 0
                        while (credentials == null && waitedMs < 4000 && isActive() && isActive) {
                            delay(200)
                            waitedMs += 200
                        }
                        if (waitedMs == 0) pokeNotReadyReason()?.let {
                            AppLog.w("NativeAA: not waiting for credentials, because $it.")
                        }
                    }

                    // A credential redelivery cancels this loop and starts a fresh one, and cancel
                    // cannot interrupt a blocking connect() — so the poke we replaced may still be
                    // inside one aimed at this same phone.
                    if (!awaitPokeSlot(device)) continue

                    // An escalated wake has just taken this phone's hands-free slot. The guard now
                    // reads no link to defer to, so without this the ordinary loop re-takes the slot
                    // every pass and the link never gets a window in which to come back.
                    val cycleQuietUntil = radioCycleQuietUntil[device.address] ?: 0L
                    if (cycleQuietUntil > SystemClock.elapsedRealtime()) {
                        val leftMs = cycleQuietUntil - SystemClock.elapsedRealtime()
                        AppLog.i("NativeAA: leaving ${device.name ?: "unnamed"} (${device.address}) " +
                            "unpoked for another ${leftMs / 1000}s after cycling this unit's " +
                            "Bluetooth, so the phone can act on the connection it just saw.")
                        continue
                    }
                    radioCycleQuietUntil.remove(device.address)

                    val probeUntil = escalationProbeUntil[device.address] ?: 0L
                    if (probeUntil > SystemClock.elapsedRealtime()) {
                        val leftMs = probeUntil - SystemClock.elapsedRealtime()
                        AppLog.i("NativeAA: leaving ${device.name ?: "unnamed"} (${device.address}) " +
                            "unpoked for another ${leftMs / 1000}s so the hands-free link this unit " +
                            "took from it has a chance to come back.")
                        continue
                    }
                    escalationProbeUntil.remove(device.address)

                    // An escalated wake took this phone's hands-free slot and bought nothing. The
                    // ordinary loop would keep re-taking it, so the link would never come back.
                    // A refusing pick holds no link to give back.
                    if (refusing == null &&
                        HandsFreeWakeEscalationPolicy.escalationSpent(escalatedWakes, pokesSinceLastAccept)) {
                        if (escalationSpentLoggedFor != device.address) {
                            escalationSpentLoggedFor = device.address
                            AppLog.i("NativeAA: Leaving ${device.name ?: "unnamed"} (${device.address}) " +
                                "alone for now: this unit woke it over its hands-free link and it has " +
                                "ignored $pokesSinceLastAccept pokes since, so the link is given back " +
                                "rather than taken again. It is poked again on the next arming.")
                        }
                        continue
                    }

                    // Recheck after credential/listener waits, including jobs queued before Save.
                    if (!wakesPhone()) break
                    AppLog.i("NativeAA: Attempting active poke to device: ${device.name} (${device.address})...")
                    ConnectionStageTracker.report(ConnectionStage.WAKING_PHONE)
                    noteWakeOutcome(device.address, pokeDevice(device, holdMs = 15000))
                    if (refusing == null) {
                        val next = HandsFreeRefusalPolicy.afterPlanAsk(
                            device.address, planRefusal,
                            refused = lastPokeRefusedMac.equals(device.address, ignoreCase = true),
                            nowMs = SystemClock.elapsedRealtime()
                        )
                        // Conditional writes: a handshake from this phone that removed it meanwhile wins.
                        when {
                            planRefusal != null && next != null -> planRefusals.replace(planKey, planRefusal, next)
                            planRefusal != null -> planRefusals.remove(planKey, planRefusal)
                            next != null -> planRefusals.putIfAbsent(planKey, next)
                        }
                    }
                    if (refusing != null) changeRefusingPick(refusingStamp[0]) { pick ->
                        if (pick?.mac == refusing.mac && pick.firstRefusalAtMs == refusing.firstRefusalAtMs) {
                            pick.copy(lastAskAtMs = SystemClock.elapsedRealtime())
                        } else pick
                    }
                }

                // [BUG_FIX] Say out loud that the phone answers but never calls back. Untold, that
                // unit's log is indistinguishable from a healthy one waiting for the user, which is
                // what hid the real cause — Android Auto bound to the head unit's own OEM Bluetooth
                // module, still advertising the AA service record after its OEM app stopped
                // answering. Warning, not info, so it survives a log exported at the default
                // level.
                if (NativeHandoffPolicy.shouldWarnPhoneNeverCallsBack(
                        pokesSinceLastAccept, everAcceptedAaConnection
                    )
                ) {
                    AppLog.w(
                        "NativeAA: The phone has answered $pokesSinceLastAccept wake pokes but has " +
                            "never opened the Android Auto channel on radio [$localRadioName]. Its " +
                            "Android Auto is most likely bound to a different Bluetooth device that " +
                            "also advertises the Android Auto service — typically this head unit's " +
                            "own OEM/factory Bluetooth module (a second name alongside this one in " +
                            "the phone's paired list), or another car. Remove that device from the " +
                            "phone's Bluetooth paired list and retry. If this phone has never " +
                            "projected wirelessly to any head unit, check that it supports wireless " +
                            "Android Auto first."
                    )
                }

                // Straight back to the hold poll rather than through the 15 s gap, so the
                // prompt's own deadline is what ends the wait.
                if (promptTookOver) continue

                // This loop never gives up, so nothing else would take the pill off "waking" when
                // a round ends unanswered. A phone that did answer has already moved it higher.
                ConnectionStageTracker.retreat(ConnectionStage.WAKING_PHONE, ConnectionStage.WAITING_FOR_PHONE)
                // The only gap [JoinRefusalPolicy] governs here. The deferral above is not a
                // refusal, and the driver-selection rounds happen with the user standing there
                // having just pressed something. A refusal's own gap is usually spent at the head
                // of the loop instead, since a refusal cancels the loop that earned it.
                delay(JoinRefusalPolicy.retryDelayMs(consecutiveJoinRefusals, POKE_RETRY_GAP_MS))
            }
        }
    }


    /** The WiFi button on the module route: there is no Android device to name, only the module. */
    fun wakeOverModule(): Boolean {
        val carrier = moduleCarrier
        if (carrier == null) {
            // The route is still being measured; hold the wake for the channel, as triggerPoke does.
            if (!measuringDaemon && !enablingAndroidBluetooth) return false
            wakeAwaitingModule = true
            AppLog.i("NativeAA: the Bluetooth route is not ready yet, so the wake waits for it.")
            return true
        }
        wakeStoodDown = false
        sessionEndedAt = 0L
        if (carrier.sendsWake) ConnectionStageTracker.report(ConnectionStage.WAKING_PHONE)
        AppLog.i("NativeAA: Manual poke requested — asking the Bluetooth module to connect Android Auto.")
        resetHandshakeBackoff()
        resetJoinRefusals()
        carrier.requestWake(userAsked = true)
        return true
    }

    /**
     * Start a manual poke (wakeup) for a specific Bluetooth device.
     */
    fun manualPoke(address: String) {
        if (enablingAndroidBluetooth) {
            pendingSelectionTargetMac = address
            wakeAwaitingModule = true
            AppLog.i("NativeAA: holding the chosen phone's wake until the selected Bluetooth adapter is ON.")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            (moduleCarrier as? HctWppOwner.Client)?.let {
                wakeStoodDown = false
                sessionEndedAt = 0L
                resetHandshakeBackoff()
                resetJoinRefusals()
                it.requestWakeFor(address)
                return
            }
        }
        // Pressing the button is the way out of the stand-down and its settle, as well as of a
        // backoff: the user wants this phone woken now, whatever the last session ended on.
        // The user asking to try again is the way out of a backoff on either route.
        if (wakeOverModule()) return
        wakeStoodDown = false
        sessionEndedAt = 0L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
                AppLog.w("NativeAA: Missing BLUETOOTH_CONNECT. Cannot manualPoke.")
                return
            }
        }
        val adapter = BluetoothHelper.getBluetoothAdapter(context) ?: return
        try {
            val device = adapter.getRemoteDevice(address)
            AppLog.i("NativeAA: Manual poke requested for ${device.name} ($address)")
            // The user asking to try again is the way out of a handshake backoff — it is the only
            // gesture the UI offers, and it means they want another attempt whatever we concluded.
            resetHandshakeBackoff()
            resetJoinRefusals()

            // The running wake can hold this handshake's hands-free link, and closing it drops the setup.
            if (isHandshakeInFlight()) {
                AppLog.i("NativeAA: a handshake is running, so the wake that holds its phone's link is left alone.")
                return
            }
            pokeJob?.cancel()
            // The manual job takes the slot the retry loop uses, so forget what the loop last poked
            // for. Left set, a redelivery of unchanged credentials during this poke reads as "the
            // loop is already running for these" and the loop is never started again.
            lastPokeTriggerCredentials = null
            clearRefusingPick()
            wakeLoopWaited = false
            manualPokeInFlight = true
            pokeJob = scope.launch(Dispatchers.IO + CoroutineName("NativeAa-ManualWakeup")) {
                var handsOverToWakePlan = false
                var explicitWake = false
                var heldHandsFree = false
                var refusalHandsOver = false
                try {
                    // Pre-flight: Ensure WiFi credentials (SSID/IP) are ready before connecting RFCOMM to phone.
                    if (credentials == null) {
                        AppLog.i("NativeAA: WiFi credentials not ready before manual poke. Requesting WiFi refresh...")
                        launcher.triggerWifiDirectRefresh()
                        var waitedMs = 0
                        while (credentials == null && waitedMs < 4000 && isActive() && isActive) {
                            delay(200)
                            waitedMs += 200
                        }
                        val whyNotWaited =
                            if (waitedMs == 0) pokeNotReadyReason()?.let { ", because $it" }.orEmpty() else ""
                        AppLog.i("NativeAA: Pre-poke credential wait completed. SSID=${credentials?.ssid}, IP=${credentials?.ip} (waited ${waitedMs}ms$whyNotWaited)")
                    }

                    // pokeJob.cancel() above cannot interrupt a blocking connect(), so the
                    // automatic poke it replaced may still be inside one aimed at this same phone.
                    if (!awaitPokeSlot(device)) return@launch

                    // One hold used to be the whole wake, and it ended before the accept gate
                    // reopened, so the phone the driver had just left won the race back in.
                    val wakeStartedAt = SystemClock.elapsedRealtime()
                    var roundsDialled = 0
                    // Null until a real pokeDevice round returns: a skipped pass is not a stand-down.
                    var outcome: BluetoothWakePolicy.WakeOutcome? = null
                    // A phone that refused the link is asked again, slowly, past the ordinary rounds
                    // and whatever later rounds do, so the driver putting earbuds away is all it
                    // takes. See HandsFreeRefusalPolicy.
                    var firstRefusalAt = 0L
                    val pickStamp = selectionTargetSetAt
                    val explicitPick = chosenExplicit
                    val fromPlan = chosenFromPlan
                    fun ordinaryRoundsLeft() = NativeDriverSelectionPolicy.chosenWakeContinues(
                        outcome, roundsDialled, SystemClock.elapsedRealtime() - wakeStartedAt, explicitPick, fromPlan
                    )
                    fun keepWaking() = ordinaryRoundsLeft() ||
                        HandsFreeRefusalPolicy.keepsAsking(firstRefusalAt, SystemClock.elapsedRealtime())
                    // Asked before the slow asks hand over, not only after: a handover the plan cannot take ends both wakes.
                    fun planCanStart() = selectionTargetSetAt == pickStamp && isActive() && isActive &&
                        !commManager.isConnected && !isHandshakeInFlight() && !isHandoffSettling()
                    while (keepWaking()) {
                        if (!isActive() || !isActive || isHandshakeInFlight() || isHandoffSettling()) break
                        if (usesHctCarrier()) {
                            reportHctNetworkReady()
                            break
                        }
                        // The escalation now fires on this path too, so its give-back has to hold
                        // here as well: re-poking inside the window is what it exists to prevent.
                        val probeLeftMs = (escalationProbeUntil[device.address] ?: 0L) - SystemClock.elapsedRealtime()
                        if (probeLeftMs > 0) {
                            AppLog.i("NativeAA: leaving ${device.name ?: "unnamed"} (${device.address}) " +
                                "unpoked for another ${probeLeftMs / 1000}s so the hands-free link this " +
                                "unit took from it has a chance to come back.")
                            delay(POKE_RETRY_GAP_MS)
                            continue
                        }
                        escalationProbeUntil.remove(device.address)
                        AppLog.i("NativeAA: Attempting manual poke to ${device.name}...")
                        // The pill shows this wake like the retry loop's: waking while a round
                        // runs, back to waiting after one the phone did not answer.
                        ConnectionStageTracker.report(ConnectionStage.WAKING_PHONE)
                        // Read before the round: a handshake or a new pick that clears it meanwhile wins.
                        val roundStamp = refusingPick.stamp
                        outcome = pokeDevice(device, holdMs = 20000)
                        if (firstRefusalAt == 0L && lastPokeRefusedMac.equals(device.address, ignoreCase = true)) {
                            firstRefusalAt = SystemClock.elapsedRealtime()
                        }
                        AppLog.i("NativeAA: Manual poke to ${device.name} finished.")
                        noteWakeOutcome(device.address, outcome)
                        // A cancelled job's blocking connect can return after a newer pick.
                        if (selectionTargetSetAt == pickStamp &&
                            pendingSelectionTargetMac.equals(device.address, ignoreCase = true)) {
                            val lapsed = NativeDriverSelectionPolicy.pickLapsedAfterRound(
                                outcome, chosenWakeAnswered, chosenWakeUnanswered, fromPlan)
                            if (outcome == BluetoothWakePolicy.WakeOutcome.ANSWERED) chosenWakeAnswered = true
                            if (chosenExplicit && lapsed != chosenWakeUnanswered) {
                                chosenWakeUnanswered = lapsed
                                if (lapsed && outcome == BluetoothWakePolicy.WakeOutcome.HELD_LINK) {
                                    AppLog.i("NativeAA: ${device.name ?: "unnamed"} (${device.address}) " +
                                        "holds a hands-free link and was not woken, so other phones are let in once the first 30s pass.")
                                } else if (lapsed) {
                                    AppLog.i("NativeAA: ${device.name ?: "unnamed"} (${device.address}) did not answer a whole " +
                                        "wake round, so other phones are let in once the first 30s pass.")
                                } else {
                                    AppLog.i("NativeAA: ${device.name ?: "unnamed"} (${device.address}) answered a " +
                                        "wake round, so other phones wait for it again.")
                                }
                            }
                        }
                        if (outcome != BluetoothWakePolicy.WakeOutcome.ANSWERED) {
                            ConnectionStageTracker.retreat(ConnectionStage.WAKING_PHONE, ConnectionStage.WAITING_FOR_PHONE)
                        }
                        if (NativeDriverSelectionPolicy.wakeRoundSpent(outcome)) roundsDialled++
                        // Only the refusal keeps this wake alive, so the other phones get their turns.
                        if (!ordinaryRoundsLeft() && keepWaking() && isActive && selectionTargetSetAt == pickStamp) {
                            // Binder reads per bonded phone, so outside the compareAndSet below.
                            val otherPhones = wakePlanHasAnother(device.address)
                            val planReady = planCanStart()
                            var step = HandsFreeRefusalPolicy.AfterRounds.KEEP_SLOT
                            val written = selectionTargetSetAt == pickStamp && changeRefusingPick(roundStamp) { _ ->
                                step = HandsFreeRefusalPolicy.afterRounds(
                                    otherPhones = otherPhones,
                                    credentialsReady = credentials != null,
                                    namedByDriver = explicitPick && !fromPlan,
                                    wakeLoopWaits = wakeLoopWaited,
                                    planCanStart = planReady
                                )
                                if (step == HandsFreeRefusalPolicy.AfterRounds.KEEP_SLOT) null else
                                    HandsFreeRefusalPolicy.RefusingPick(
                                        device.address, firstRefusalAt, SystemClock.elapsedRealtime(),
                                        namedByDriver = explicitPick && !fromPlan
                                    )
                            }
                            if (written && step == HandsFreeRefusalPolicy.AfterRounds.HAND_OVER) {
                                refusalHandsOver = true
                                break
                            }
                        }
                        if (keepWaking()) {
                            val gap = HandsFreeRefusalPolicy.gapMs(firstRefusalAt, SystemClock.elapsedRealtime(), POKE_RETRY_GAP_MS)
                            // Only when that ask will happen: the window can close during the gap.
                            if (HandsFreeRefusalPolicy.keepsAsking(firstRefusalAt, SystemClock.elapsedRealtime() + gap)) {
                                AppLog.i("NativeAA: asking ${device.name ?: "unnamed"} again in ${gap / 1000}s, " +
                                    "until it has a free Bluetooth audio place for this unit.")
                            }
                            delay(gap)
                        }
                    }
                    explicitWake = explicitPick
                    heldHandsFree = outcome == BluetoothWakePolicy.WakeOutcome.HELD_LINK
                    // A refusal handover stands on the reading that chose it: a second read could end both wakes.
                    handsOverToWakePlan = (refusalHandsOver && selectionTargetSetAt == pickStamp && isActive) ||
                        (NativeDriverSelectionPolicy.handsOverToWakePlan(outcome, explicitPick, fromPlan) && planCanStart())
                } finally {
                    manualPokeInFlight = false
                    // Edge triggered: without this the loop waits for the next credential delivery.
                    if (handsOverToWakePlan) {
                        if (refusalHandsOver) {
                            AppLog.i("NativeAA: ${deviceLabel(device.address)} refuses the hands-free link, so the " +
                                "wake plan wakes the other phones between the asks to it.")
                        } else if (heldHandsFree) {
                            AppLog.i("NativeAA: ${deviceLabel(device.address)} " +
                                "held its hands-free link through the requested wake, so the wake plan takes over.")
                        } else {
                            AppLog.i("NativeAA: ${deviceLabel(device.address)} did not answer the " +
                                "${if (explicitWake) "requested" else "automatic pick's"} wake, so the wake plan takes over.")
                        }
                        triggerPoke()
                    }
                }
            }
        } catch (e: Exception) {
            manualPokeInFlight = false
            AppLog.e("NativeAA: Manual poke error", e)
        }
    }

    /**
     * Drop an incoming Android Auto connection instead of serving it, once too many handshakes in
     * a row have timed out waiting for the phone's Type 2. Returns true if the socket was refused.
     *
     * Each timed-out handshake strands a thread that cannot be reclaimed (see
     * [NativeHandoffPolicy.shouldServeHandshake]), so past the limit the only useful thing to do
     * is stop starting new ones. The phone will keep reconnecting; closing immediately costs it
     * nothing beyond the retry it was going to make anyway.
     */
    /**
     * Start the handshake over the head unit's external Bluetooth module.
     *
     * None of the Android Bluetooth setup applies here and all of it is skipped: no adapter, no
     * BLUETOOTH_CONNECT, no RFCOMM listeners, no secondary radios, no HFP responder. The phone is
     * bonded to a chip `android.bluetooth` does not expose, so a listener on the Android radio
     * would never be reached, which is the defect this route exists to route around.
     */
    /**
     * Fills the Bluetooth address in from the module when the user has not set one.
     *
     * Same rule as the boot-time seed: what the user typed is never overwritten, because a
     * hand-entered address is usually there because the detected one was wrong.
     */
    private fun seedBluetoothAddressFromModule(address: String) {
        val canonical = BluetoothHelper.normalizeMacAddress(address) ?: return
        val seeded = BluetoothAddressSeedPolicy.seed(settings.bluetoothAddress, canonical)
        if (seeded.isEmpty() || seeded == settings.bluetoothAddress) return
        settings.bluetoothAddress = seeded
        AppLog.i("NativeAA: the external module named this unit's Bluetooth address ($seeded), so the " +
            "Bluetooth service can be announced; phone calls need it")
    }

    private fun startOverExternalModule() {
        isRunning = true
        notStartedReason = null
        aaListenersClosedForSession = false
        localRadioName = "external Bluetooth module"
        AppLog.i(
            "NativeAA: external Bluetooth module transport is on (${ZbtDiscovery.snapshot().decision.evidence}) " +
                "— the handshake will go over the module through the vendor daemon, not this unit's " +
                "own Bluetooth radio."
        )
        val carrier = ZbtAaCarrier(
            // The module's arrival is this route's "phone answered", or the pill never moves past waking.
            serve = { link ->
                ConnectionStageTracker.report(ConnectionStage.PHONE_ANSWERED)
                handleHandshake(link)
            },
            isRunning = { isRunning },
            isSessionConnected = { commManager.isConnected },
            isSettling = { isHandoffSettling() },
            isHandshakeInFlight = { isHandshakeInFlight() },
            mayServeHandshake = { NativeHandoffPolicy.shouldServeHandshake(consecutiveHandshakeFailures) },
            onPhoneEvidence = { resetHandshakeBackoff() },
            // The module names its own address, and on these units nothing else could: the
            // adapter is masked and the vendor property is not always there. Without it no
            // Bluetooth service is announced and Android Auto keeps calls on the phone.
            onModuleAddress = { address -> seedBluetoothAddressFromModule(address) },
            retryDelayMs = {
                JoinRefusalPolicy.retryDelayMs(
                    consecutiveJoinRefusals,
                    ZbtAttemptPolicy.MIN_ATTEMPT_INTERVAL_MS
                )
            }
        )
        moduleCarrier = carrier
        if (wakeAwaitingModule) {
            wakeAwaitingModule = false
            ConnectionStageTracker.report(ConnectionStage.WAKING_PHONE)
            carrier.requestWake()
        }
        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-ZbtCarrier")) {
            try {
                carrier.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("NativeAA: [ZBT] carrier stopped unexpectedly: ${e.message}", e)
            }
        }
    }
    @SuppressLint("NewApi") // The route is gated by HctServiceObserver.available (API 21+).
    private fun startOverHctModule() {
        notStartedReason = null
        aaListenersClosedForSession = false
        localRadioName = "HCT external Bluetooth module"
        // A manufacturer status binding can end independently of Wi-Fi projection. Report
        // failure only while no GAL session or association attempt owns its own outcome.
        fun mayReportFailure(): Boolean = !context.isStopping && !context.wirelessPausedForSettings &&
            !commManager.isConnected && commManager.connectionState.value !is CommManager.ConnectionState.Connecting &&
            !isHandshakeInFlight() && !isHandoffSettling()
        val stageOwner = Any().also { hctStageOwner = it }
        fun finishStageIfIdle() {
            if (hctStageOwner === stageOwner && mayReportFailure())
                ConnectionStageTracker.reportWirelessHandoffEnded()
        }
        // Retained-channel reuse can start a lease before the cancelled lease's Main
        // cleanup runs. Arming identity alone cannot distinguish those two projections.
        val stageLease = HctProjectionStage(
            started = { ConnectionStageTracker.report(ConnectionStage.PHONE_ANSWERED) },
            ended = ::finishStageIfIdle
        )
        lateinit var carrier: HctWppOwner.Client
        carrier = context.hctWppOwner.attach(
            openingRequest = {
                HctOpening.versionRequest(
                    WppChannelTypePolicy.forHeadUnit(WifiBandCapability.supports5Ghz(context)),
                    WifiBandCapability.sessionFrequencyMhz()
                )
            },
            serve = { link -> stageLease.serve { handleHandshake(link) } },
            mayServe = {
                val now = SystemClock.elapsedRealtime()
                // Match the normal radio's bounded cancel/prompt hold. The peer gate below
                // clears expired flags and applies the existing chosen-driver policy.
                isRunning && !aaListenersClosedForSession &&
                    (!isSelectionCanceled || now - selectionCanceledAt >= NativeDriverSelectionPolicy.CANCEL_REFUSAL_MS) &&
                    (!isSelectionPromptActive || selectionPromptExpired(now)) && !commManager.isConnected &&
                    commManager.connectionState.value !is CommManager.ConnectionState.Connecting &&
                    !isHandshakeInFlight() && !isHandoffSettling() &&
                    NativeHandoffPolicy.shouldServeHandshake(consecutiveHandshakeFailures)
            },
            // A deliberate same-phone reuse is allowed to clear only selection holds.
            // Busy/session conditions stay independent of those holds and are checked before
            // committing the chosen driver, under the retained owner's admission lock.
            maySelect = {
                isRunning && !aaListenersClosedForSession && !commManager.isConnected &&
                    commManager.connectionState.value !is CommManager.ConnectionState.Connecting &&
                    !isHandshakeInFlight() && !isHandoffSettling()
            },
            acceptPeer = ::shouldAcceptHandshake,
            onPhoneEvidence = { resetHandshakeBackoff() },
            onUnavailable = { result ->
                val message = when (result) {
                    HctWakePolicy.Result.HFP_ALREADY_CONNECTED -> R.string.hct_aa_waiting_existing_bluetooth
                    HctWakePolicy.Result.HFP_BUSY -> R.string.hct_aa_bluetooth_busy
                    HctWakePolicy.Result.WAKE_UNCONFIRMED -> R.string.hct_aa_wake_unconfirmed
                    HctWakePolicy.Result.LOCAL_NOT_READY -> R.string.hct_aa_wake_not_sent
                    else -> R.string.hct_aa_handoff_unavailable
                }
                // Owner delivery is already on Main, fenced by carrier, client and source
                // event. Do not redispatch and open another stale-notification window.
                if (moduleCarrier === carrier && isRunning && mayReportFailure()) {
                    finishStageIfIdle()
                    ToastUtils.showToast(context, context.getString(message), Toast.LENGTH_LONG, force = true)
                }
            }
        )
        moduleCarrier = carrier
        isRunning = true
        wakeAwaitingModule = false
        reportHctNetworkReady()
        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-HctCarrier")) {
            try {
                carrier.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("NativeAA: [HCT] manufacturer carrier unavailable: ${e.message}")
            } finally {
                carrier.close()
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    if (moduleCarrier === carrier) {
                        moduleCarrier = null
                        isRunning = false
                        notStartedReason = "the manufacturer AA service is unavailable"
                        // Home treats network setup stages as an active attempt. Once this
                        // binding ends, leave the manual Wi-Fi retry reachable even if the
                        // network was still forming; keep real GAL/association stages intact.
                        ConnectionStageTracker.reportWirelessWaiting()
                        if (mayReportFailure()) {
                            finishStageIfIdle()
                            ToastUtils.showToast(context, context.getString(R.string.hct_aa_handoff_unavailable), Toast.LENGTH_LONG, force = true)
                        }
                    }
                }
            }
        }
    }

    private fun startOverEsp32RelayModule() {
        isRunning = true
        notStartedReason = null
        aaListenersClosedForSession = false
        localRadioName = "Bluetooth relay"
        AppLog.i(
            "NativeAA: Bluetooth relay transport is on — the handshake goes over Classic RFCOMM on the " +
                "original ESP32, relayed to this unit by BLE GATT write/indicate (BLINK-style)."
        )
        val carrier = Esp32RelayCarrier(
            serve = { link ->
                ConnectionStageTracker.report(ConnectionStage.PHONE_ANSWERED)
                handleHandshake(link)
            },
            isRunning = { isRunning },
            isFinishedForSession = { aaListenersClosedForSession },
            mayServeHandshake = { NativeHandoffPolicy.shouldServeHandshake(consecutiveHandshakeFailures) },
            onPhoneEvidence = { resetHandshakeBackoff() },
            ensureLink = {
                // Keep-alive only — must not re-arm HFP every poll tick.
                // offerLiveGroup is throttled; armRelay alone keeps BLE without P2P thrash.
                Esp32RelaySession.armRelay(context)
                Esp32RelaySession.offerLiveGroup(context, force = false)
            },
            sendToPhone = { bytes -> Esp32RelaySession.sendRfcomm(bytes) },
            grantCredit = { extra -> Esp32RelaySession.grantCredit(extra) },
        )
        Esp32RelaySession.setFrameSink { frame -> carrier.onFrame(frame) }
        Esp32RelaySession.setTransportErrorHandler { reason -> carrier.onTransportError(reason) }
        Esp32RelaySession.onGiveUp = { endAndroidAutoIfEsp32RelaySetting("link stayed down") }
        moduleCarrier = carrier
        // Always HFP_ON + AA_ENABLE for a Wi-Fi AA bring-up, even if BLE is already READY
        // after a cancel (armRelay is a no-op then and would leave HFP off).
        Esp32RelaySession.requestAaWake(context)
        Esp32RelaySession.offerLiveGroup(context, force = true)
        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-Esp32RelayCarrier")) {
            try {
                carrier.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("NativeAA: [ESP32] carrier stopped unexpectedly: ${e.message}", e)
            } finally {
                Esp32RelaySession.setFrameSink(null)
                Esp32RelaySession.setTransportErrorHandler(null)
                Esp32RelaySession.onGiveUp = null
            }
        }
    }

    /** Ends the Android Auto session when the ESP32 relay setting asks for it. */
    private fun endAndroidAutoIfEsp32RelaySetting(reason: String) {
        if (!Esp32RelayStore(context).endAaOnDisconnect) return
        if (!commManager.isConnected &&
            commManager.connectionState.value !is CommManager.ConnectionState.Connecting
        ) {
            return
        }
        AppLog.w("NativeAA: [ESP32] $reason — ending Android Auto (endAaOnDisconnect)")
        scope.launch(Dispatchers.Main.immediate) {
            commManager.disconnect(
                sendByeBye = true,
                isUserExit = false,
                honorKillOnDisconnect = false,
            )
        }
    }

    private fun startOverBlinkModule() {
        isRunning = true
        notStartedReason = null
        aaListenersClosedForSession = false
        localRadioName = "FYT external Bluetooth module"
        // The module's own address, which the BLINK daemon keeps in a property. The phone is
        // bonded to that address, and without it no Bluetooth service is announced and calls stay
        // on the phone. Other FYT modules may not publish it, so say so when it is missing.
        val moduleAddress = SystemProperties.get(BLINK_MODULE_ADDRESS_PROPERTY, "").trim()
        if (moduleAddress.isNotEmpty()) {
            seedBluetoothAddressFromModule(moduleAddress)
        } else {
            AppLog.i(
                "NativeAA: [BLINK] $BLINK_MODULE_ADDRESS_PROPERTY is not set, so the module's Bluetooth " +
                    "address is unknown here. Unless the Bluetooth address setting holds it, no Bluetooth " +
                    "service is announced and calls may stay on the phone."
            )
        }
        AppLog.i(
            "NativeAA: FYT external Bluetooth module transport is on — the handshake goes over the " +
                "module through ${BlinkAutoSerialChannel.PORT}, where the stock Car Link normally sits."
        )
        val carrier = BlinkAaCarrier(
            serve = { link ->
                ConnectionStageTracker.report(ConnectionStage.PHONE_ANSWERED)
                handleHandshake(link)
            },
            isRunning = { isRunning },
            isFinishedForSession = { aaListenersClosedForSession },
            mayServeHandshake = { NativeHandoffPolicy.shouldServeHandshake(consecutiveHandshakeFailures) },
            onPhoneEvidence = { resetHandshakeBackoff() },
            onRefusalChanged = { refusal -> onBlinkRefusalChanged(refusal) },
            stockClient = { StockCarLink.state(context.packageManager) }
        )
        moduleCarrier = carrier
        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-BlinkCarrier")) {
            try {
                carrier.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("NativeAA: [BLINK] carrier stopped unexpectedly: ${e.message}", e)
            }
        }
    }


    /**
     * Puts a module refusal on screen, not only in the log: without this the pill keeps saying
     * the phone is being woken while nothing can answer it.
     */
    private fun onBlinkRefusalChanged(refusal: BlinkRefusal?) {
        if (refusal == null) return
        ConnectionStageTracker.retreat(ConnectionStage.WAKING_PHONE, ConnectionStage.WAITING_FOR_PHONE)
        scope.launch(Dispatchers.Main) {
            ToastUtils.showToast(context, refusal.message, Toast.LENGTH_LONG, force = true)
        }
    }

    private fun startOverZjSocket() {
        isRunning = true
        notStartedReason = null
        aaListenersClosedForSession = false
        localRadioName = "ZJ socket (${ZjSocketProbe.path()})"
        // The module's own address, which the phone is bonded to. Without it no Bluetooth service
        // is announced and calls stay on the phone.
        val moduleAddress = SystemProperties.get(ExternalBtPolicy.ZJ_MODULE_ADDRESS_PROPERTY, "").trim()
        if (moduleAddress.isNotEmpty()) {
            seedBluetoothAddressFromModule(moduleAddress)
        } else {
            AppLog.i(
                "NativeAA: [ZJ] ${ExternalBtPolicy.ZJ_MODULE_ADDRESS_PROPERTY} is not set, so the module's " +
                    "Bluetooth address is unknown here. Unless the Bluetooth address setting holds it, " +
                    "calls may stay on the phone."
            )
        }
        AppLog.i(
            "NativeAA: [ZJ] socket transport is on (${BluetoothHelper.externalBtEvidence}); " +
                "the handshake will connect to ${ZjSocketProbe.path()} directly."
        )
        val carrier = ZjSocketCarrier(
            socketPath = ZjSocketProbe.path(),
            serve = { link ->
                ConnectionStageTracker.report(ConnectionStage.PHONE_ANSWERED)
                handleHandshake(link)
            },
            isRunning = { isRunning },
            isSessionConnected = { commManager.isConnected },
            isHandshakeInFlight = { isHandshakeInFlight() },
            isSettling = { isHandoffSettling() },
            mayServeHandshake = { NativeHandoffPolicy.shouldServeHandshake(consecutiveHandshakeFailures) },
            onPhoneEvidence = { resetHandshakeBackoff() },
            servedRefusals = { consecutiveJoinRefusals }
        )
        moduleCarrier = carrier
        // A wake queued during the measurement needs no send and no pill claim on this route.
        wakeAwaitingModule = false
        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-ZjSocketCarrier")) {
            try {
                carrier.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("NativeAA: [ZJ] carrier stopped unexpectedly: ${e.message}", e)
            }
        }
    }

    private fun startOverSudingModule() {
        isRunning = true
        notStartedReason = null
        aaListenersClosedForSession = false
        val socketPath = SudingProbe.path()
        localRadioName = "Suding module ($socketPath)"
        val moduleAddress = ExternalBtPolicy.SUDING_MODULE_ADDRESS_PROPERTIES
            .firstNotNullOfOrNull { key -> SystemProperties.get(key, "").trim().ifEmpty { null } }
        if (moduleAddress != null) {
            seedBluetoothAddressFromModule(moduleAddress)
        } else {
            AppLog.i(
                "NativeAA: [Suding] Neither ${ExternalBtPolicy.SUDING_MODULE_ADDRESS_PROPERTIES.joinToString(" nor ")} is set; " +
                    "will query local Bluetooth address via AT#VE on ${ExternalBtPolicy.SUDING_CONTROL_NODE}."
            )
        }
        AppLog.i(
            "NativeAA: [Suding] module transport is on (${BluetoothHelper.externalBtEvidence}); " +
                "watching ${ExternalBtPolicy.SUDING_CONTROL_NODE} and attaching $socketPath."
        )
        val carrier = SudingAaCarrier(
            controlNodePath = ExternalBtPolicy.SUDING_CONTROL_NODE,
            socketPath = socketPath,
            serve = { link ->
                ConnectionStageTracker.report(ConnectionStage.PHONE_ANSWERED)
                handleHandshake(link)
            },
            isRunning = { isRunning },
            isSessionConnected = { commManager.isConnected },
            isHandshakeInFlight = { isHandshakeInFlight() },
            isSettling = { isHandoffSettling() },
            mayServeHandshake = { NativeHandoffPolicy.shouldServeHandshake(consecutiveHandshakeFailures) },
            onPhoneEvidence = { resetHandshakeBackoff() },
            onLocalAddress = { addr -> seedBluetoothAddressFromModule(addr) },
            servedRefusals = { consecutiveJoinRefusals },
            stockSpeedPlayEnabled = {
                OemAppManager.isPackageEnabled(context, ExternalBtPolicy.SUDING_STOCK_PACKAGE)
            }
        )
        moduleCarrier = carrier
        wakeAwaitingModule = false
        scope.launch(Dispatchers.IO + CoroutineName("NativeAa-SudingCarrier")) {
            try {
                carrier.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("NativeAA: [Suding] carrier stopped unexpectedly: ${e.message}", e)
            }
        }
    }

    private fun refuseWhileBackedOff(link: HandshakeLink): Boolean {
        if (NativeHandoffPolicy.shouldServeHandshake(consecutiveHandshakeFailures)) return false
        if (!loggedHandshakeBackoff) {
            loggedHandshakeBackoff = true
            AppLog.w(
                "NativeAA: $consecutiveHandshakeFailures handshakes in a row ended with no answer from the phone, " +
                    "so this connection is being dropped instead of served. Each attempt costs a thread that " +
                    "cannot be recovered, and this head unit's Bluetooth is not delivering our messages. " +
                    "Use the manual poke button, or switch Android Auto mode off and on, to try again."
            )
        } else {
            AppLog.d("NativeAA: Dropping Android Auto connection — still backed off after $consecutiveHandshakeFailures failed handshakes.")
        }
        closePhoneLink(link)
        return true
    }

    /** Clears the handshake backoff. Called wherever the user or the system asks for a fresh try. */
    private fun resetHandshakeBackoff() {
        consecutiveHandshakeFailures = 0
        loggedHandshakeBackoff = false
    }

    /**
     * Clears the join-refusal backoff.
     *
     * Deliberately not part of [resetHandshakeBackoff]: that one runs on every message the phone
     * sends, and a refusing phone sends plenty. Only a landed session, a manual poke or a re-arm
     * counts as evidence the refusals have stopped.
     */
    private fun resetJoinRefusals() {
        consecutiveJoinRefusals = 0
        lastJoinRefusalAtMs = 0L
        joinsWithoutSession.clear()
    }

    /** Set by [WppTcpServer] on a dial it turned away, read by the landing that follows. */
    @Volatile
    private var dialRefusedSinceLastLanding = false

    /**
     * Retires the stale-endpoint record where this landing disproves it.
     *
     * Only a served dial used to, and a rejection that works means no dial ever arrives again, so
     * the banner stood forever on exactly the units the fix had repaired.
     */
    private fun addressMayHaveMoved(): Boolean =
        launcher.strategy == NativeStrategy.HOTSPOT || settings.wifiDirectAddressRecord?.spannedBoot != true

    private fun retireStaleEndpointRecord() {
        val refused = dialRefusedSinceLastLanding
        dialRefusedSinceLastLanding = false
        if (!StaleEndpointRecordPolicy.retiredByHandshake(refused, addressMayHaveMoved())) return
        ConnectionIssues.clear(context, ConnectionIssue.PHONE_HOLDS_STALE_ENDPOINT)
    }

    /**
     * Records a phone that answered everything and then said it could not join.
     *
     * Widening the gap is the whole remedy: the cause is outside the app, and retrying every few
     * seconds only flickers the phone between its two setup screens while it waits.
     */
    private fun countJoinRefusal() {
        consecutiveJoinRefusals++
        lastJoinRefusalAtMs = SystemClock.elapsedRealtime()
        if (JoinRefusalPolicy.isFirstWidening(consecutiveJoinRefusals)) {
            AppLog.w(
                "NativeAA: the phone has refused this network $consecutiveJoinRefusals times in a row, so " +
                    "retries are slowing down. It reaches us over Bluetooth and then cannot find the " +
                    "network we name. A hotspot switched on on the phone is the usual cause, because the " +
                    "phone's radio cannot host that and join us at the same time."
            )
        }
    }

    /**
     * Runs [block] only while [socket] is still the handshake this manager is serving.
     *
     * Every write a handshake makes to shared manager state goes through this. Losing ownership
     * does not stop a superseded handshake — where close() cannot interrupt a pending read it runs
     * on for minutes — and its late writes would clear the live session's settling stamp, cancel
     * its poke, close listeners it still needs, or wipe a backoff it had legitimately earned.
     */
    private inline fun ifOwner(link: HandshakeLink, block: () -> Unit) {
        if (activeHandshakeLink === link) block()
    }

    private suspend fun handleHandshake(link: HandshakeLink) = withContext(Dispatchers.IO) {
        // The phone reached us. Recorded here rather than at either accept site so both the
        // primary and the secondary-radio loops are covered by one statement.
        everAcceptedAaConnection = true
        acceptedAaConnectionThisArming = true
        // The verdict's re-measure clock is about armings that never connected; this one did.
        settings.nativeAaWakeArmingsWithoutSession = 0
        // The poke count is deliberately not cleared here. It answers the stale-group watchdog's
        // question, which is whether the network this group saved still reaches the phone, and an
        // RFCOMM accept says nothing about the network. onSessionEstablished() clears it.
        // The phone answered, so any stand-down clock is stale: the next one times its own wait.
        handsFreeStandDownSince.clear()

        // The wake poke is deliberately left running here. It used to be cancelled on entry, on
        // the reasoning that a real AA_UUID connection means the poke has done its job and is now
        // just competing for radio time — but cancelling it closes the HFP/HSP socket, and a
        // phone-side Gearhead log shows the phone reacting within milliseconds:
        //   GH.BtConnectionTracker: profile connection removed
        //   GH.CurrentCarTracker:   current car bluetooth connection is lost / is gone
        //   ...WIRELESS_SETUP_CAR_BLUETOOTH_DISAPPEAR
        // and then, when its own first-message timer expires 12 s later, refusing to retry:
        //   GH.WIRELESS.SETUP: WiFi Projection Protocol cannot start as HU is not present.
        // Real head units hold the profile link across the exchange, so hold it too, until the
        // credentials are actually delivered (see the Type 3 branch) or this handshake ends.

        // The listener stays open across the settling window, so the phone can reconnect over
        // Bluetooth while an earlier handoff is still settling. That reconnect means the earlier
        // one failed: retire it rather than serving both from the same manager state.
        val previousLink = activeHandshakeLink
        val previousJob = activeHandshakeJob
        // Ownership is claimed *before* the previous session is torn down, not after: cancelling
        // it makes its finally block run on another thread at a moment we do not control, and the
        // only thing keeping that block off this handshake's state is the ifOwner fence. Take
        // ownership first and the fence is already closed when the old one unwinds.
        activeHandshakeLink = link
        activeHandshakeJob = coroutineContext[Job]
        // Stamped after claiming ownership above, so a superseded handshake's cleanup — which
        // only fires when it still owns activeHandshakeLink — can't wipe this one's stamp.
        handshakeStartedAt = SystemClock.elapsedRealtime()
        if (previousLink != null && previousLink !== link) {
            AppLog.i("NativeAA: A new handshake arrived while one was still settling — closing the previous session.")
            handoffSettlingSince = 0L
            // Cancel *and* close, in that order: see activeHandshakeJob. Cancelling first means
            // the old coroutine cannot mistake the close for a phone-side drop and act on it.
            previousJob?.cancel()
            try { previousLink.close() } catch (_: Exception) {}
            // A re-dial ends the earlier handoff as failed.
            noteHandoffEnded()
        }
        // Whether this handshake put anything on the wire at all, and whether the phone answered
        // any of it. Together with abortedLocally they decide, once in the fenced finally below,
        // whether this attempt counts against consecutiveHandshakeFailures.
        var spokeToPhone = false
        // Whether this handshake has already retired the "nothing came back" record. The phone
        // sends several messages and the retraction only has to happen once; repeating it would
        // put a binder call on every inbound message, including through the settling window where
        // the phone is associating and there is nothing to gain by being busy.
        var retiredSilentRecord = false
        var abortedLocally = false
        // Whether this end is a fast re-wake of a phone already on our network, or our own withdrawal of
        // that network. Backing it off would wake another phone first; past the fast re-wakes it is backed off.
        var phoneOnOurNetwork = false
        // Whether the phone closed the held channel itself; closing our end after that is not a
        // close of ours. See BtAutoDisconnectPolicy.closeIsOurs.
        var phoneClosedChannel = false
        // The launcher's, not the setting's: what we tell the phone has to be the network we are
        // actually hosting, and a saved transport does not reach the running launcher until it is
        // re-armed.
        val transport = launcher.strategy
        // The bound in force for this exchange; null keeps the SETTLING rules on every other transport.
        val joinedBoundMs = if (transport == NativeStrategy.HOTSPOT) {
            NativeHandoffPolicy.joinedWaitMs(joinsFor(link.peerAddress), null)
        } else {
            null
        }
        val session = WppHandshakeSession(
            holdsChannel = true, versionNegotiated = link.versionNegotiated, joinedTimeoutMs = joinedBoundMs
        )
        // Everything the phone sends, in order. Replaces the single bounded read this used to do:
        // types 6 and 7 arrive *after* the credentials go out, so a one-shot read could never see
        // them, and the phone is free to interject a ping at any point in between.
        val input = DataInputStream(link.input)
        val messages = WppInboundMessages(link.versionNegotiated) { readProtobuf(input) }
        val inbound = messages.channel
        var readerJob: Job? = null
        var arbiterClaim: ConnectionArbiter.Claim? = null
        try {
            if (link.versionNegotiated) {
                // Version/Ping belong to the physical reader and are intentionally absent
                // from this lease's message count. No Start response is not radio silence.
                resetHandshakeBackoff()
                ConnectionIssues.clear(context, ConnectionIssue.BLUETOOTH_SENT_NO_DATA)
                retiredSilentRecord = true
            }
            val peerName = link.peerName
            val peerAddress = link.peerAddress
            com.andrerinas.openheadunit.connection.ConnectionStageTracker.reportPeerName(peerName)
            AppLog.i("NativeAA: Handling handshake for $peerName ($peerAddress) on local radio [${link.radioLabel ?: "?"}]")

            if (commManager.isConnected ||
                commManager.connectionState.value is CommManager.ConnectionState.Connecting) {
                AppLog.i("NativeAA: USB/other session already active. Aborting BT handshake so phone does not start a parallel wireless attempt.")
                abortedLocally = true
                closePhoneLink(link)
                return@withContext
            }
            arbiterClaim = ConnectionArbiter.claim(
                ConnectionPriorityPolicy.Tier.WIRELESS_HANDSHAKE,
                ConnectionPriorityPolicy.Owner.WIRELESS_STACK,
                "the Native AA handshake with $peerName"
            )
            if (arbiterClaim == null) {
                abortedLocally = true
                closePhoneLink(link)
                return@withContext
            }

            // Learned at SSL, not here: a handshake that dies earlier proves nothing. A phone behind
            // an external module is never learned, since nothing in android.bluetooth can dial it.
            if (link.persistPeerForAutoStart && peerAddress != null) phoneAwaitingSession = peerAddress
            if (peerAddress != null) WakeBackoffs.clear(peerAddress)
            if (peerAddress != null) clearRefusingPick(onlyMac = peerAddress)
            if (peerAddress != null) planRefusals.remove(peerAddress.uppercase())

            val output = link.output

            // [BUG_FIX] There is no BluetoothSocket.setSoTimeout(), and the old workaround —
            // close the socket to unblock readFully() — only works where close() interrupts a
            // pending read. Where it does not, the handshake never unwinds and takes the wake poke
            // and the P2P join watchdog down with it for the rest of the session. Time out the
            // *wait* instead: read on a coroutine of its own and take messages from a channel,
            // which resumes on schedule whether or not the read ever returns. The reader itself is
            // still unreclaimable on such a stack; consecutiveHandshakeFailures bounds that.
            readerJob = scope.launch(Dispatchers.IO + CoroutineName("NativeAa-Reader-$peerAddress")) {
                try {
                    messages.readUntilClosed()
                } catch (e: Exception) {
                    AppLog.d("NativeAA: Bluetooth reader ended: ${e.message}")
                } finally {
                    inbound.close()
                }
            }

            // --- everything below drives the WppHandshakeSession state machine ---

            var stageEnteredAt = SystemClock.elapsedRealtime()
            var readerClosed = false
            // How long into WppStage.JOINED the phone closed the channel, or null while it is open.
            var joinedClosedAfterMs: Long? = null
            // Filled in once the credentials resolve, before any action can need them.
            var credSsid = ""
            var credPsk = ""
            var credIp = ""
            var credBssid = ""
            // Whether the credentials went out with no BSSID at all. A join failure means something
            // different when they did — see the Fail action below.
            var bssidOmitted = false
            // What the credentials looked like when this exchange captured them, kept as resolved
            // so the re-read before Type 3 compares like with like.
            var capturedCreds = NativeNetworkCredentials("", "", "", "")
            // The network whose WPP endpoint (Type 4, TCP 5299) went out, or null while none has.
            // Not the projection address: that is credIp:5288 in Type 1. Kept as first advertised,
            // so a repeated Type 4 cannot move it; see CredentialFreshnessPolicy.keepsEndpoint.
            var advertisedNetwork: NativeNetworkCredentials? = null
            // Set when the network named above stopped existing before Type 3 could go out.
            var credentialsWentStale = false
            // The withdrawal count the credentials were sent under, or -1 before Type 3.
            var sentUnderWithdrawals = -1L
            // When the opening message last went out, for the transports that have to repeat it.
            var lastOpenerSentAt = 0L
            // The held channel's bookkeeping, for its periodic summary and its release line.
            var holdingSince = 0L
            var pingsWhileHolding = 0
            var lastHoldSummaryAt = 0L

            suspend fun runAction(action: WppAction, source: ProtobufMessage?) {
                when (action) {
                    WppAction.SendVersionRequest -> {
                        if (link.versionRequestAlreadySent) {
                            // The HCT carrier verified 1.7 before exposing its replay stream.
                            // A second 4.2 request would change the phone's pending handshake.
                            spokeToPhone = true
                            return
                        }
                        AppLog.i("NativeAA: [TX] Sending WifiVersionRequest (Type 4) v${WppHandshakeSession.WPP_VERSION_MAJOR}.${WppHandshakeSession.WPP_VERSION_MINOR}")
                        sendWifiVersionRequest(output, transport, advertisedNetwork)?.let { advertisedNetwork = it }
                        lastOpenerSentAt = SystemClock.elapsedRealtime()
                        spokeToPhone = true
                    }
                    WppAction.SendStartRequest -> {
                        AppLog.i("NativeAA: [TX] Sending WifiStartRequest (Type 1)")
                        sendWifiStartRequest(output, credIp, 5288)
                        lastOpenerSentAt = SystemClock.elapsedRealtime()
                        spokeToPhone = true
                    }
                    WppAction.SendInfoResponse -> {
                        AppLog.i("NativeAA: Phone ready for WiFi association. Delivering credentials...")
                        AppLog.i("NativeAA: [TX] Sending WifiInfoResponse (Type 3) with full credentials...")
                        // The one site that really is sending credentials to the phone.
                        ConnectionStageTracker.report(ConnectionStage.SENDING_CREDENTIALS)
                        // The one blind spot the tick loop's own check cannot cover. A phone that
                        // rejoined the kept network since the last tick is already projecting, and
                        // credentials now would only make it re-associate and drop that session.
                        // Not a failure, so the handshake backoff is not spent on it.
                        if (commManager.isConnected) {
                            AppLog.i("NativeAA: the phone's session landed while Type 3 was pending, so no credentials are sent.")
                            abortedLocally = true
                            return
                        }
                        // Read again here rather than trusting the snapshot this exchange started
                        // with. A group removed inside the pause above leaves the phone hunting an
                        // SSID that is gone, which it cannot recover from without a new handshake.
                        // Read the network and its withdrawal generation together. A replacement
                        // published between two reads must not inherit the old generation.
                        val publication = credentialStore.current
                        val withdrawalsAtSend = publication.withdrawals
                        val live = publication.credentials
                        when (CredentialFreshnessPolicy.decide(
                            captured = capturedCreds,
                            live = live?.copy(bssid = live.bssid.uppercase()),
                            endpointNetwork = advertisedNetwork,
                        )) {
                            CredentialFreshnessPolicy.Action.SEND_AS_CAPTURED ->
                                AppLog.d("NativeAA: the live credentials still match the ones this handshake captured.")

                            CredentialFreshnessPolicy.Action.SEND_LIVE -> {
                                val freshBssid = live!!.bssid.uppercase()
                                val usable = NativeCredentialsPolicy.isUsableBssid(freshBssid)
                                if (!usable && transport == NativeTransport.WIFI_DIRECT) {
                                    AppLog.e("NativeAA: the group changed while Type 3 was pending and the new one has no readable address yet, so nothing is sent; the phone retries once a group is up.")
                                    credentialsWentStale = true
                                } else {
                                    AppLog.w("NativeAA: the group changed while Type 3 was pending (was $credSsid/$credBssid, now ${live.ssid}/$freshBssid); sending the live credentials instead.")
                                    credSsid = live.ssid
                                    credPsk = live.psk
                                    credBssid = if (usable) freshBssid else ""
                                    bssidOmitted = credBssid.isEmpty()
                                }
                            }

                            CredentialFreshnessPolicy.Action.ABORT -> {
                                AppLog.e("NativeAA: WiFi credentials were withdrawn, incomplete, moved to another endpoint, or no longer the network whose WPP endpoint went out before Type 3; ending this exchange so the next one describes the network that exists now.")
                                credentialsWentStale = true
                            }
                        }
                        if (credentialsWentStale) {
                            // Not fed to the session: an abort here is ours, and counting it as a
                            // phone that never answered would spend the handshake backoff on it.
                            abortedLocally = true
                            launcher.triggerWifiDirectRefresh()
                            return
                        }
                        // Before the credentials, so the screen is lit by the time the phone's DHCP
                        // goes out: dark, this unit's WiFi can drop it, and the join then fails.
                        joinScreenWake.begin(link, consecutiveJoinRefusals)
                        if (launcher.hasWifiDirect()) FrameworkRestartWatch.phoneOnGroup(context)
                        sendWifiSecurityResponse(
                            output, credSsid, credPsk, credBssid,
                            live!!.identity
                        )
                        // Set after the write returns, not before the delay above: this marks that
                        // we put bytes on the channel, and a phone that opened the exchange itself
                        // can reach this having had nothing from us before it.
                        spokeToPhone = true
                        sentUnderWithdrawals = withdrawalsAtSend
                        AppLog.i("NativeAA: Handshake completed successfully on Bluetooth side.")
                        val remoteMac = link.peerAddress.orEmpty()
                        if (remoteMac.isNotEmpty()) {
                            if (moduleCarrier != null) settings.lastExternalModulePhoneMac = remoteMac
                            else settings.lastConnectedNativeMac = remoteMac
                            ifOwner(link) { handoffPeerListener?.invoke(remoteMac) }
                        }
                        ifOwner(link) {
                            // The exchange is done; the phone's work is not — it still has to
                            // associate, run WPS and get a DHCP lease. See isHandoffSettling().
                            handshakeStartedAt = 0L
                            handoffSettlingSince = SystemClock.elapsedRealtime()
                            // Nothing left for the poke to wake, and it holds an RFCOMM channel on
                            // the radio the phone is about to associate over — Bluetooth work
                            // across the join strands it on "Obtaining IP".
                            pokeJob?.cancel()
                        }
                    }
                    WppAction.SendPingResponse -> {
                        // Echo the request's own bytes: whatever the phone put in a keepalive,
                        // handing it straight back cannot fail on a schema guess.
                        if (session.stage == WppStage.HOLDING) pingsWhileHolding++
                        else AppLog.d("NativeAA: [TX] Echoing WifiPingResponse (Type 9)")
                        sendProtobuf(output, source?.payload ?: ByteArray(0), WppMessageType.PING_RESPONSE)
                        spokeToPhone = true
                    }
                    WppAction.ExtendSettle -> {
                        AppLog.i("NativeAA: Phone reports it is still joining — extending the settling window.")
                        // Re-stamp rather than only extending our own deadline: isHandoffSettling()
                        // is what keeps the poke off the radio during the join, and it measures
                        // from this stamp. The session caps the total.
                        ifOwner(link) { handoffSettlingSince = SystemClock.elapsedRealtime() }
                    }
                    WppAction.AwaitSession -> {
                        AppLog.i("NativeAA: the phone is on our network; waiting up to ${(joinedBoundMs ?: 0L) / 1000}s for its session.")
                        // Re-stamped so the poke stays off the radio for the whole bound, as ExtendSettle does.
                        ifOwner(link) { handoffSettlingSince = SystemClock.elapsedRealtime() }
                    }
                    WppAction.CompleteSuccess -> {
                        AppLog.i("NativeAA: WiFi session landed. Holding the Bluetooth channel for the session and answering the phone's pings, as a head unit does.")
                        joinScreenWake.end(link, "the session landed")
                        // A phone that projects had a place for this unit, whatever it said before.
                        handsFreeRefuserMac = null
                        ConnectionIssues.clear(context, ConnectionIssue.PHONE_REFUSED_HANDS_FREE)
                        holdingSince = SystemClock.elapsedRealtime()
                        lastHoldSummaryAt = holdingSince
                        // apply_hfp: tell the ESP32 relay projection is up so it releases HFP and stops
                        // re-arming wake on the next AA_ENABLE retry.
                        if (Esp32RelaySession.shouldNotifyProjection(context)) {
                            Esp32RelaySession.notifyProjection(true)
                        }
                        // The attempt is over even though the channel is not: nothing may read a
                        // held channel as a handshake in flight, and the claim goes back now.
                        ConnectionArbiter.release(arbiterClaim, sessionFormed = commManager.isConnected)
                        arbiterClaim = null
                        ifOwner(link) {
                            retireStaleEndpointRecord()
                            // A phone holding the endpoint never comes over Bluetooth, so one that did holds none.
                            retireAdvertisedEndpoint("a phone completed the Bluetooth handshake on it")
                            resetJoinRefusals()
                            handshakeStartedAt = 0L
                            handoffSettlingSince = 0L
                            // The held channel is the only one this session needs. See closeAaListeners().
                            closeAaListeners()
                        }
                    }
                    is WppAction.Release -> {
                        val heldS = (SystemClock.elapsedRealtime() - holdingSince) / 1000
                        phoneClosedChannel = action.peerClosed
                        if (action.peerClosed) {
                            AppLog.w("NativeAA: the phone closed the held Bluetooth channel after ${heldS}s and $pingsWhileHolding lease-handled pings; the Android Auto listeners reopen when this session ends.")
                        } else {
                            AppLog.i("NativeAA: the session ended; releasing the held Bluetooth channel after ${heldS}s and $pingsWhileHolding lease-handled pings.")
                        }
                        if (Esp32RelaySession.hasSavedEsp32Relay(context)) {
                            Esp32RelaySession.notifyProjection(false)
                        }
                    }
                    is WppAction.Fail -> {
                        AppLog.w("NativeAA: Handshake failed — ${action.reason}.")
                        joinScreenWake.end(link, "the handshake failed")
                        if (action.joinRefused) ifOwner(link) { countJoinRefusal() }
                        // Measured against a current Gearhead: it joins with a WifiNetworkSpecifier,
                        // which matches SSID *and* BSSID under a full ff:ff:ff:ff:ff:ff mask, and
                        // refuses credentials carrying no BSSID outright. So on this route a join
                        // failure right after we omitted the field is that omission, not the
                        // network — and the retry will fail the same way until an address exists.
                        if (bssidOmitted) {
                            AppLog.e(
                                "NativeAA: These credentials carried no BSSID, which this phone may " +
                                    "have refused for that reason alone. Read the access point's MAC " +
                                    "and set it as the static BSSID under Wireless connection in Settings."
                            )
                        }
                    }
                    // Only a gated (TCP) session emits it; the RFCOMM session is built ungated.
                    WppAction.AwaitPick -> {}
                    WppAction.ResumePoke -> ifOwner(link) {
                        // Clear the settling stamp first: triggerPoke() refuses to start while a
                        // handoff is settling, which is the whole point of that guard.
                        handoffSettlingSince = 0L
                        triggerPoke()
                    }
                }
            }

            suspend fun feed(event: WppEvent, source: ProtobufMessage? = null) {
                val before = session.stage
                val actions = session.on(event)
                for (action in actions) runAction(action, source)
                if (session.stage != before) {
                    // Stamped after the actions, so the 1 s pause before Type 3 is not charged to
                    // the settling window it opens.
                    stageEnteredAt = SystemClock.elapsedRealtime()
                    joinedClosedAfterMs = null
                    AppLog.d("NativeAA: Handshake stage $before -> ${session.stage}")
                }
            }

            /** Waits up to [budgetMs] for one message, then services timers. */
            suspend fun tick(budgetMs: Long) {
                if (readerClosed) {
                    delay(budgetMs)
                } else {
                    // tryReceive(), not receive() under a timeout: cancelling a suspended receive
                    // can consume the phone's Type 2 and stall the handshake to its deadline.
                    // The step comes from the session: 25 ms in the exchange, one tick when held.
                    val deadline = SystemClock.elapsedRealtime() + budgetMs
                    var msg: ProtobufMessage? = null
                    while (true) {
                        val result = inbound.tryReceive()
                        val received = result.getOrNull()
                        if (received != null) { msg = received; break }
                        if (result.isClosed) {
                            readerClosed = true
                            // Not a failure in itself: aa-proxy-rs treats a reset mid-bootstrap as
                            // retriable, and a phone that has our credentials may legitimately
                            // drop Bluetooth while it associates. Stage deadlines still bound us.
                            AppLog.d("NativeAA: Bluetooth read channel closed by the phone or the socket.")
                            break
                        }
                        if (SystemClock.elapsedRealtime() >= deadline) break
                        delay(session.pollStepMs())
                    }
                    if (msg != null) {
                        AppLog.i("NativeAA: [RX] Received Type ${msg.type} (Payload size: ${msg.payload.size})")
                        logReceivedDetail(msg)
                        if (link.versionRequestAlreadySent && msg.type == WppMessageType.VERSION_RESPONSE) {
                            // A native response can precede the response to our request. A later
                            // rejection must not be hidden by the first successful response.
                            HctOpening.validateResponse(msg.payload)
                        }
                        // The phone answered, so the channel carries data in at least one
                        // direction. Whatever the type turns out to be, this was not a silent unit.
                        ifOwner(link) {
                            resetHandshakeBackoff()
                            // The banner's claim is literally that nothing came back, so anything
                            // coming back retires it. Kept as loose as the claim on purpose: a
                            // narrower rule could leave a unit accused after it started working.
                            if (!retiredSilentRecord) {
                                retiredSilentRecord = true
                                ConnectionIssues.clear(context, ConnectionIssue.BLUETOOTH_SENT_NO_DATA)
                            }
                        }
                        val status = parseStatus(msg)
                        feed(WppEvent.MessageReceived(msg.type, status), msg)
                        if (session.isTerminal()) return
                    }
                }
                if (session.stage == WppStage.HOLDING) {
                    val now = SystemClock.elapsedRealtime()
                    val sessionAlive = commManager.isConnected ||
                        commManager.connectionState.value is CommManager.ConnectionState.Connecting
                    when {
                        readerClosed -> feed(WppEvent.PeerClosed)
                        !sessionAlive -> feed(WppEvent.SessionEnded)
                        now - lastHoldSummaryAt >= HOLD_SUMMARY_INTERVAL_MS -> {
                            lastHoldSummaryAt = now
                            AppLog.i("NativeAA: [HOLD] Bluetooth channel held ${(now - holdingSince) / 1000}s, $pingsWhileHolding lease-handled pings answered.")
                        }
                    }
                    return
                }
                // Asked at every stage, not only once the credentials are out: a phone that
                // rejoins the kept network on its own reaches 5288 mid-exchange, and Type 3 on
                // top of that makes it re-associate and drop the session it just made.
                // WppTcpServer asks the same per tick; Connecting is still the handoff only.
                if (session.stage == WppStage.JOINED && readerClosed && joinedClosedAfterMs == null &&
                    NativeHandoffPolicy.fastWakesLeft(joinsFor(link.peerAddress))
                ) {
                    joinedClosedAfterMs = SystemClock.elapsedRealtime() - stageEnteredAt
                    AppLog.i("NativeAA: the phone closed the Bluetooth channel after it reported the join; waiting ${NativeHandoffPolicy.CHANNEL_CLOSED_GRACE_MS / 1000}s for its session.")
                }
                val handoffLanding = session.awaitsSession &&
                    commManager.connectionState.value is CommManager.ConnectionState.Connecting
                if (commManager.isConnected || handoffLanding) {
                    feed(WppEvent.TcpSessionUp)
                    return
                }
                if (session.awaitsSession && sentUnderWithdrawals >= 0 &&
                    credentialStore.current.withdrawals != sentUnderWithdrawals
                ) {
                    AppLog.w("NativeAA: the network the phone was sent was taken down while it was joining, so this handshake ends now and the phone is woken for the new one.")
                    // On the hotspot a withdrawal is our access point going down, spared from the same
                    // per-phone budget as a join. A Wi-Fi Direct group recreated with nobody in it says nothing of the phone.
                    val withdrawnBefore = joinsFor(link.peerAddress)
                    if (transport == NativeStrategy.HOTSPOT && NativeHandoffPolicy.fastWakesLeft(withdrawnBefore)) {
                        phoneOnOurNetwork = true
                        ifOwner(link) { joinsWithoutSession[link.peerAddress.orEmpty().uppercase()] = withdrawnBefore + 1 }
                    }
                    feed(WppEvent.NetworkWithdrawn)
                    return
                }
                val limit = if (session.stage == WppStage.JOINED) {
                    NativeHandoffPolicy.joinedWaitMs(joinsFor(link.peerAddress), joinedClosedAfterMs)
                } else {
                    session.currentStageTimeoutMs() ?: return
                }
                if (SystemClock.elapsedRealtime() - stageEnteredAt < limit) return
                if (session.stage == WppStage.JOINED) {
                    // Wake the phone again at once: its own retry needs the hands-free link Type 3 closed.
                    val joinsBefore = joinsFor(link.peerAddress)
                    ifOwner(link) { joinsWithoutSession[link.peerAddress.orEmpty().uppercase()] = joinsBefore + 1 }
                    AppLog.w(NativeHandoffPolicy.joinedTimeoutLine(joinsBefore, joinsFor(link.peerAddress), joinedClosedAfterMs))
                    if (NativeHandoffPolicy.fastWakesLeft(joinsBefore)) phoneOnOurNetwork = true
                    feed(WppEvent.SettleTimeout)
                } else if (session.stage == WppStage.SETTLING) {
                    // The handoff never completed, so there is no session for a reconnect to
                    // collide with — the reconnect storm closeAaListeners() guards against can't
                    // happen here. Leave the listener up so the phone's own retry can be accepted
                    // (start() early-returns while isRunning, so a close here would strand us
                    // until AapService stopped and restarted the manager), and restart the poke,
                    // which was cancelled once the credentials went out.
                    AppLog.w("NativeAA: No WiFi session within ${limit / 1000}s of delivering credentials — keeping the AA listener open and resuming the wake poke.")
                    feed(WppEvent.SettleTimeout)
                } else {
                    feed(WppEvent.StageTimeout)
                }
            }

            // Some Bluetooth stacks report the RFCOMM socket "connected" slightly before the
            // underlying channel is actually ready to carry data - writing immediately can be
            // silently dropped on such hardware (a known real class of RFCOMM race: see the
            // kernel's "Move pending packets from RFCOMM socket to TTY" fix for the same
            // symptom on the HFP profile). A short delay costs nothing against either side's
            // timeout budget (phone's own first-message timeout is ~12s, ours is 15s) but gives
            // a flaky chip a moment to settle before the one message that matters most.
            delay(300)

            // The version exchange opens the conversation, *before* the wait for credentials
            // rather than after it. The phone starts its own ~12 s first-message timer when it
            // opens this channel, and on a cold P2P group the credential wait alone can outlast
            // that — a head unit that has said nothing by then is a head unit that "is not
            // present" as far as Gearhead is concerned. Saying something first costs nothing and
            // buys the whole bring-up window.
            feed(WppEvent.SocketReady)

            AppLog.i("NativeAA: Phone connected. Current credentials state: SSID=${credentials?.ssid ?: "<null>"}, IP=${credentials?.ip ?: "<null>"}")
            AppLog.i("NativeAA: Waiting for WiFi credentials to be ready (Max ${CREDENTIALS_WAIT_MS / 1000}s)...")

            // A message the daemon dropped before the phone's channel existed is invisible to
            // both sides, so on that route the opening message is repeated until anything answers.
            fun resendOpener(now: Long, send: () -> Unit, what: String) {
                if (!ZbtRetransmitPolicy.shouldResend(
                        enabled = link.retransmitsWhileSilent,
                        phoneHasAnswered = session.messagesReceived > 0,
                        lastSentAtMs = lastOpenerSentAt,
                        nowMs = now
                    )
                ) return
                AppLog.i("NativeAA: [TX] repeating $what - the phone has answered nothing yet.")
                lastOpenerSentAt = now
                // A dead socket must not throw out of a wait loop: the stage deadlines end this.
                runCatching { send() }
                    .onFailure { AppLog.w("NativeAA: [TX] the repeat of $what failed: ${it.message}") }
            }

            // Wait for credentials (P2P group / hotspot bring-up can be slow), servicing the
            // phone's messages while we do: an early Type 2 or Type 5 lands here, not in the loop
            // below.
            val credentialsDeadline = SystemClock.elapsedRealtime() + CREDENTIALS_WAIT_MS
            var lastRefreshAt = SystemClock.elapsedRealtime()
            var lastProgressLogAt = SystemClock.elapsedRealtime()
            while (credentials == null && isRunning && isActive && session.stage != WppStage.HOLDING &&
                !session.isTerminal() && SystemClock.elapsedRealtime() < credentialsDeadline) {
                val now = SystemClock.elapsedRealtime()
                val waitedS = (CREDENTIALS_WAIT_MS - (credentialsDeadline - now)) / 1000
                if (now - lastRefreshAt >= 10_000) {
                    lastRefreshAt = now
                    AppLog.w("NativeAA: Still waiting for credentials after ${waitedS}s. Requesting WiFi refresh...")
                    launcher.triggerWifiDirectRefresh()
                } else if (now - lastProgressLogAt >= 5_000) {
                    lastProgressLogAt = now
                    AppLog.d("NativeAA: Still waiting... credentials=${credentials != null} (${waitedS}s)")
                }
                resendOpener(
                    now,
                    { sendWifiVersionRequest(output, transport, advertisedNetwork)?.let { advertisedNetwork = it } },
                    "WifiVersionRequest (Type 4)"
                )
                tick(500)
            }

            // The session landed before the credentials were needed: nothing is left to send.
            if (session.stage == WppStage.HOLDING) {
                while (isRunning && isActive && !session.isTerminal()) tick(250)
                return@withContext
            }

            // Read once. The check and the use used to be separate reads of four separate fields,
            // so an invalidate between them threw on the `!!` and reported "Handshake error: null".
            val snapshot = credentials
            if (snapshot == null) {
                AppLog.e("NativeAA: Handshake failed - No WiFi credentials available after ${CREDENTIALS_WAIT_MS / 1000}s wait.")
                if (EarlyWakePolicy.stopAfterCredentialsFailure(pokeLoopStartedEmpty, credentialsPresent = false)) {
                    // Woken before the group existed and the group never came. Waking it again
                    // costs a 60 s wait and a hands-free hold each time for nothing; the
                    // credential delivery restarts the wake once there is a network to hand over.
                    AppLog.i("NativeAA: the early wake brought the phone back to no network; not waking it again until the WiFi group exists.")
                    earlyWakeSpent = true
                    pokeJob?.cancel()
                    pokeJob = null
                    pokeLoopStartedEmpty = false
                }
                abortedLocally = true
                feed(WppEvent.CredentialsUnavailable)
                return@withContext
            }

            // Before Type 1 names this network's projection address. A Type 4 that advertised another
            // network's endpoint (it was replaced, or re-judged as not to be kept, during the wait)
            // cannot be followed by this one's credentials, so the exchange ends here and the next
            // one opens with a Type 4 that matches. A cold start whose Type 4 carried no endpoint
            // has nothing to keep, and carries on.
            if (!CredentialFreshnessPolicy.keepsEndpoint(advertisedNetwork, snapshot)) {
                AppLog.w("NativeAA: the WPP endpoint went out for ${advertisedNetwork?.ssid}, and the network now is ${snapshot.ssid} (identity stable=${GroupIdentityStabilityPolicy.label(snapshot.identity)}); ending this exchange rather than send Type 1 and Type 3 for a network the endpoint does not describe.")
                abortedLocally = true
                return@withContext
            }

            credIp = snapshot.ip
            credSsid = snapshot.ssid
            credPsk = snapshot.psk
            credBssid = snapshot.bssid.uppercase()
            capturedCreds = snapshot.copy(bssid = credBssid)

            // Before the BSSID, because this one is certain rather than merely likely: an open
            // network is refused by every client, and sending it spends a wake poke, which takes
            // the phone's hands-free link and nothing gives it back.
            if (!NativeCredentialsPolicy.isUsablePassphrase(credPsk) &&
                NativeCredentialsPolicy.onEmptyPassphrase(transport) == UnusablePassphraseAction.ABORT
            ) {
                val localHotspot = launcher.hotspotSource == LocalHotspotPolicy.Source.LOCAL_ONLY
                AppLog.e(
                    "NativeAA: these credentials for '$credSsid' carry no passphrase, and the phone " +
                        "refuses an open network. Not sending them. " +
                        if (transport == NativeTransport.HOTSPOT && localHotspot)
                            "Turn on 'Use the system hotspot' under Wireless connection."
                        else if (transport == NativeTransport.HOTSPOT)
                            "Set 'Hotspot password (manual)' as well as the name under Wireless connection."
                        else
                            "The group came up without one, which is a fault in this unit's WiFi Direct stack."
                )
                NativeCredentialsPolicy.recordForEmptyPassphrase(transport, localHotspot)?.let {
                    ConnectionIssues.raise(context, it)
                }
                abortedLocally = true
                return@withContext
            }

            // [FIX] Ensure BSSID is uppercase and not zeroed if possible
            if (!NativeCredentialsPolicy.isUsableBssid(credBssid)) {
                when (NativeCredentialsPolicy.onUnusableBssid(transport)) {
                    UnusableBssidAction.ABORT -> {
                        AppLog.e("NativeAA: BSSID is still masked/empty ($credBssid) at Type 3 time — phone WILL reject these credentials. Aborting handshake. PLEASE CHECK IF LOCATION (GPS) IS ENABLED ON THIS DEVICE!")
                        // Location is the usual cause and the one worth naming first. What follows
                        // it has to be exact: every rung was tried, including the one that needs no
                        // permission at all, and the dump above says what each answered. Telling
                        // the reader the address cannot be read here would send them to type one
                        // in when the log has already shown which source refused.
                        AppLog.e("NativeAA: If location is already on, no source on this unit answered - not the interface's own address, not sysfs, and not the address derived from its IPv6 link-local. The dump above says what each one returned. A group that has not come up yet is the common reason; where it has, read the P2P device address from the system and set it as the static BSSID under Wireless connection in Settings.")
                        // The loudest failure on this route: two error lines in a log, and a phone
                        // that simply never arrives. Recorded so the main screen can say so later,
                        // because nobody is reading a log from the driver's seat.
                        ConnectionIssues.raise(context, ConnectionIssue.BSSID_UNAVAILABLE)
                        // Triggering a P2P refresh so the next attempt has a valid BSSID
                        launcher.triggerWifiDirectRefresh()
                        // Not fed to the session as CredentialsUnavailable: its failure reason
                        // would say the credentials never arrived, when in fact they arrived
                        // unusable, and the line above is the one the reporter needs to act on.
                        abortedLocally = true
                        return@withContext
                    }
                    UnusableBssidAction.SEND_WITH_EMPTY_BSSID -> {
                        // Sending is worth a try rather than expected to work — no implementation
                        // ships without a real BSSID, see NativeCredentialsPolicy. The point is that
                        // a refusal is a message we can explain; this line is the first to look at
                        // when one arrives.
                        AppLog.w("NativeAA: No usable BSSID for this access point — every source was tried, including the address derived from the interface's IPv6 link-local. Sending the credentials without one, which most phones refuse. Set a BSSID by hand under Wireless connection in Settings if the phone does not join.")
                        credBssid = ""
                        bssidOmitted = true
                    }
                }
            } else {
                // The record is the claim that this unit could not read its own address -
                // and neither a static override nor this route disproves it. SoftApBssidPolicy
                // .choose takes the override ahead of everything and WifiDirectManager skips its
                // whole fallback chain when one is set, so behind an override the question was
                // never asked; and only the WiFi Direct abort raises this condition at all, so an
                // access-point interface's MAC says nothing about the P2P one. remedyApplied()
                // already hides the banner while an override is set, so keeping the record costs
                // the user nothing and keeps it true if they ever clear it.
                if (transport != NativeTransport.WIFI_DIRECT) {
                    AppLog.i("NativeAA: this route cannot raise the missing-BSSID condition, so the record stays as it is.")
                } else if (SoftApBssidPolicy.disprovesBssidUnavailable(credBssid, settings.staticBSSID)) {
                    AppLog.i("NativeAA: this unit read its own WiFi address, so the missing-BSSID record is retired.")
                    ConnectionIssues.clear(context, ConnectionIssue.BSSID_UNAVAILABLE)
                } else {
                    AppLog.i(
                        "NativeAA: the BSSID being sent is the static override from Settings, which is a " +
                            "way round this unit not reading its own WiFi address rather than proof that " +
                            "it can, so the missing-BSSID record stays as it is."
                    )
                }
            }

            // The port the credentials point at must be bound before they go out. The phone's next
            // move after Type 3 is to join the network and dial it; if nothing is listening it
            // gets a refusal, and the log reads as a perfect handshake followed by nothing at all.
            // Short wait rather than none: start() binds the port at service start, so being here
            // with it unbound means a genuine failure, not a race — but a session torn down and
            // rebuilt a moment ago can still be releasing it.
            if (!awaitWirelessServerListening(PORT_WAIT_MS)) {
                // Ask for a repair before giving up. A server that failed to bind once used to stay
                // dead for the life of the mode, because the only thing that rebuilt it was a full
                // mode re-initialisation - so this abort repeated every few seconds, forever, with
                // the phone woken each time and told nothing.
                if (!ensureWirelessServerListening("the Bluetooth handshake", PORT_ENSURE_MS)) {
                    AppLog.e("NativeAA: Handshake aborted — nothing is listening on port 5288 after ${PORT_WAIT_MS / 1000}s, and starting it here did not work either, so the phone would join the network and find no head unit. Restart the app if this persists.")
                    abortedLocally = true
                    feed(WppEvent.CredentialsUnavailable)
                    return@withContext
                }
                AppLog.i("NativeAA: port 5288 was not bound, and is now. Carrying on with the handshake.")
            }

            AppLog.i("NativeAA: Starting Handshake Exchange:")
            AppLog.i("  > Target SSID: $credSsid")
            AppLog.i("  > Target IP:   $credIp:5288")
            AppLog.i("  > BSSID:       $credBssid")

            feed(WppEvent.CredentialsReady)

            // Runs until the session finishes: the projection session lands, the phone reports
            // the join failed (Type 6), or a stage deadline expires.
            //
            // [BUG_FIX] The settle was once a flat delay(3000) before closing Bluetooth — a race,
            // not a grace period, since the phone needs however long it needs. Association has
            // been measured at 21 s on hardware where the 3 s close killed it dead. Wait for the
            // session, and where the phone reports its own progress, let it.
            while (isRunning && isActive && !session.isTerminal() && !credentialsWentStale) {
                if (session.stage == WppStage.AWAIT_INFO_REQUEST) {
                    resendOpener(
                        SystemClock.elapsedRealtime(),
                        { sendWifiStartRequest(output, credIp, 5288) },
                        "WifiStartRequest (Type 1)"
                    )
                }
                tick(250)
            }

        } catch (e: Exception) {
            AppLog.e("NativeAA: Handshake error: ${e.message}", e)
        } finally {
            // Only clear the stamps if this handshake still owns them — a superseding handshake
            // has already taken over and set its own.
            if (activeHandshakeLink === link) {
                activeHandshakeLink = null
                activeHandshakeJob = null
                handshakeStartedAt = 0L
                handoffSettlingSince = 0L
                noteHandoffEnded()
                // Held through Connecting: SSL comes after the link closes on the held-channel path.
                val sessionUp = commManager.isConnected ||
                    commManager.connectionState.value is CommManager.ConnectionState.Connecting
                if (WakePlanPolicy.failedBeforeSession(phoneAwaitingSession, link.peerAddress, abortedLocally, sessionUp, phoneOnOurNetwork)) {
                    WakeBackoffs.noteUnanswered(link.peerAddress!!, SystemClock.elapsedRealtime())
                }
                if (!sessionUp) phoneAwaitingSession = null
                // [BUG_FIX] Every silent ending counts, not just the timeout that used to
                // increment inline: a socket error, a swallowed write and a cancellation are one
                // failure from the outside, and each strands an unreclaimable IO thread.
                // Excludes our own pre-exchange aborts (no credentials, masked BSSID, USB already
                // up) — those repeat for as long as location services are off, and backing off
                // would bury the log line saying how to fix it.
                if (spokeToPhone && !abortedLocally && session.messagesReceived == 0 && !link.versionNegotiated) {
                    consecutiveHandshakeFailures++
                    // The same fact, written down where the user can be told about it. Our bytes
                    // went out and the phone answered none of them, which is what a head unit
                    // whose Bluetooth accepts writes and airs nothing looks like from in here.
                    // Deliberately the same predicate as the backoff rather than a second one:
                    // it already excludes the aborts that are ours rather than the radio's.
                    //
                    // Except when nothing told us a phone was there: a blind attempt on the module
                    // route meets this predicate in an empty car, and the radio did nothing wrong.
                    // The backoff still counts it, because that is what bounds those attempts.
                    if (link.peerReportedPresent) {
                        AppLog.w("NativeAA: the phone connected over Bluetooth and answered nothing we sent. If this repeats, this unit's Bluetooth cannot carry Android Auto and USB or the Wireless Helper mode are the way round it.")
                        ConnectionIssues.raise(context, ConnectionIssue.BLUETOOTH_SENT_NO_DATA)
                    }
                }
            }
            // Best effort only, exactly as before: on a stack where close() does not interrupt a
            // pending read this cannot end the reader — a blocking JNI read has no suspension
            // point to cancel at — so its thread is stranded from here on.
            readerJob?.cancel()
            inbound.close()
            closePhoneLink(link, ours = BtAutoDisconnectPolicy.closeIsOurs(peerClosed = phoneClosedChannel))
            ConnectionArbiter.release(arbiterClaim, sessionFormed = commManager.isConnected)
            // Whatever ended this exchange, its join is over. A no-op if a successor holds it.
            joinScreenWake.end(link, "the Bluetooth handshake link closed")
            AppLog.i("NativeAA: BT Handshake link closed.")
        }
    }

    /**
     * Tries to get the AAP port bound, and reports whether it is.
     *
     * Called by the Bluetooth handshake when it finds the port unbound with credentials already in
     * hand. Until this existed the handshake could only give up, so a server that died once stayed
     * dead for the life of the mode: the phone was woken, told to join a network, and left dialling
     * a port nothing was listening on, every few seconds, indefinitely.
     *
     * The start is marshalled onto Main because every other caller of [startWirelessServer] runs
     * there. Without that, this one arrives from `Dispatchers.IO` and can pass the "nothing is
     * assigned" check at the same moment [initWifiMode] does, and both bind. `SO_REUSEADDR` does not
     * help there - it covers a port in TIME_WAIT, not one with a live listener on it - so the loser
     * throws and spends its retry budget losing to its own sibling.
     *
     * @param reason what asked, for the log.
     * @param timeoutMs how long to wait for the bind after asking.
     */
    suspend fun ensureWirelessServerListening(reason: String, timeoutMs: Long): Boolean {
        val sharedServices = launcher.manager.sharedServices

        if (sharedServices.wirelessServer?.isListening == true)
            return true

        AppLog.i("AapService: $reason found port 5288 unbound. Trying to start the wireless server.")
        withContext(Dispatchers.Main.immediate) { sharedServices.startWirelessServer(launcher) }

        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (sharedServices.wirelessServer?.isListening == true) {
                AppLog.i("AapService: port 5288 is bound now.")
                return true
            }
            delay(250)
        }
        AppLog.w("AapService: port 5288 is still not bound ${timeoutMs}ms after trying to start it.")
        return false
    }

    /**
     * The status field of a message that carries one, or null when it has none, when the message
     * cannot be parsed, or when the type does not have one.
     *
     * Null is deliberately not a failure: [WppHandshakeSession] only ever treats a non-null,
     * non-zero status as the phone reporting trouble, so a message we fail to decode can never
     * abort a handshake that was going fine.
     */
    private fun parseStatus(msg: ProtobufMessage): Int? = try {
        when (msg.type) {
            WppMessageType.VERSION_RESPONSE ->
                Wireless.WifiVersionResponse.parseFrom(msg.payload).let { if (it.hasStatus()) it.status else null }
            WppMessageType.CONNECT_STATUS ->
                Wireless.WifiConnectStatus.parseFrom(msg.payload).let { if (it.hasStatus()) it.status else null }
            WppMessageType.START_RESPONSE ->
                Wireless.WifiStartResponse.parseFrom(msg.payload).let { if (it.hasStatus()) it.status else null }
            else -> null
        }
    } catch (e: Exception) {
        AppLog.d("NativeAA: Could not parse Type ${msg.type} payload (${msg.payload.size} bytes): ${e.message}")
        null
    }

    /** Says what a received message actually contained, where that is worth having in a log. */
    private fun logReceivedDetail(msg: ProtobufMessage) {
        try {
            when (msg.type) {
                WppMessageType.VERSION_RESPONSE -> {
                    val v = Wireless.WifiVersionResponse.parseFrom(msg.payload)
                    val device = if (v.hasDeviceInfo()) {
                        // The phone's name and Bluetooth address, printed only when present.
                        val extra = listOfNotNull(
                            v.deviceInfo.deviceName.takeIf { v.deviceInfo.hasDeviceName() && it.isNotEmpty() },
                            v.deviceInfo.bluetoothAddress.takeIf { v.deviceInfo.hasBluetoothAddress() && it.isNotEmpty() },
                        ).joinToString(" ") { "unknown=$it" }
                        " device=${v.deviceInfo.deviceId} lifetime=${v.deviceInfo.connectivityLifetimeId}" +
                            if (extra.isNotEmpty()) " $extra" else ""
                    } else ""
                    // The phone's own answer to which band it wants (2.4-only / 5-only / dual). The
                    // one place it says so, and the only check on a channel we cannot read back.
                    val channelType =
                        if (v.hasSelectedWifiChannelType()) " channelType=${v.selectedWifiChannelType}" else ""
                    AppLog.i("NativeAA: [RX] WifiVersionResponse v${v.major}.${v.minor} status=${WppStatus.describe(if (v.hasStatus()) v.status else null)}$channelType$device")
                }
                WppMessageType.CONNECT_STATUS -> {
                    val s = Wireless.WifiConnectStatus.parseFrom(msg.payload)
                    // The hint is the phone's own words for a refusal, and the only one it sends.
                    val hint = if (s.hasErrorMessageHint()) " hint=\"${s.errorMessageHint}\"" else ""
                    AppLog.i("NativeAA: [RX] WifiConnectStatus status=${WppStatus.describe(if (s.hasStatus()) s.status else null)}$hint (SUCCESS = the phone got onto our network)")
                    ConnectionStageTracker.report(ConnectionStage.PHONE_JOINING)
                }
                // Ours to send and never to receive: the phone's own dispatcher answers one of
                // these with an exception rather than a reply. Named so a capture says so.
                WppMessageType.CONNECTION_REJECTION ->
                    AppLog.w("NativeAA: [RX] WifiConnectionRejection, which the phone should never send")
                WppMessageType.START_REQUEST ->
                    AppLog.i("NativeAA: [RX] WifiStartRequest from the phone, ignored on purpose")
                WppMessageType.START_RESPONSE -> {
                    val r = Wireless.WifiStartResponse.parseFrom(msg.payload)
                    val port = if (r.hasPort()) ":${r.port}" else ""
                    AppLog.i("NativeAA: [RX] WifiStartResponse ip=${r.ipAddress}$port status=${WppStatus.describe(if (r.hasStatus()) r.status else null)}")
                    ConnectionStageTracker.report(ConnectionStage.PHONE_JOINING)
                }
            }
        } catch (e: Exception) {
            AppLog.d("NativeAA: Type ${msg.type} payload did not parse for logging: ${e.message}")
        }
    }

    private fun sendWifiStartRequest(output: OutputStream, ip: String, port: Int) {
        val request = WppMessages.startRequest(ip, port)
        sendProtobuf(output, request.toByteArray(), WppMessageType.START_REQUEST)
    }

    /**
     * Declares our protocol version and who we are, and where the phone can reach us over TCP when
     * that is safe to say. Real head units open with this, and it is what carries the endpoint.
     *
     * [WppEndpointPolicy] holds the endpoint back on a network the phone would later fail to find,
     * which is worse than staying quiet: it stores what we advertise and dials it in preference to
     * running this handshake again. On WiFi Direct that is decided by whether this unit's group has
     * been seen to keep its name and address, which travels with the credentials.
     *
     * Returns the network whose endpoint went out, or null when none did. That is the WPP-over-TCP
     * endpoint (5299) the phone stores; the projection address (5288) is Type 1's, not this one's.
     */
    private fun sendWifiVersionRequest(
        output: OutputStream,
        transport: NativeStrategy,
        alreadyAdvertised: NativeNetworkCredentials?,
    ): NativeNetworkCredentials? {
        val snapshot = credentials
        // The channel only fills the channel list below. It never gates the endpoint.
        val sessionChannel = WppSessionChannelPolicy.resolve(
            groupFrequencyMhz = WifiBandCapability.sessionFrequencyMhz(),
            stationFrequencyMhz = WifiBandCapability.stationFrequencyMhz(context),
            associated = WifiBandCapability.stationAssociated(context),
        )
        val decision = WppEndpointPolicy.decide(
            transport,
            wppTcpServer?.listeningPort,
            snapshot?.identity ?: GroupIdentityStability.UNPROVEN,
        )
        // A repeat after the network changed: the phone may already hold the first endpoint, so
        // this one must not quietly become the exchange's new baseline. The check before Type 1
        // ends the exchange instead.
        val rebases = decision is WppEndpointDecision.Advertise && alreadyAdvertised != null &&
            snapshot != null && !alreadyAdvertised.sameNetworkAs(snapshot)
        val endpoint = when {
            decision is WppEndpointDecision.Withhold -> {
                AppLog.i("NativeAA: not advertising WPP over TCP: ${decision.reason}")
                null
            }
            rebases -> {
                AppLog.w("NativeAA: repeating Type 4 without an endpoint; the one already sent was for ${alreadyAdvertised?.ssid}, not ${snapshot?.ssid}.")
                null
            }
            snapshot != null && decision is WppEndpointDecision.Advertise ->
                WppMessages.endpoint(snapshot.ip, decision.port).also {
                    AppLog.i("NativeAA: advertising WPP over TCP at ${it.ip}:${it.port}")
                    recordAdvertisedEndpoint(transport, snapshot)
                }
            else -> null
        }
        val channelType = WppChannelTypePolicy.forHeadUnit(WifiBandCapability.supports5Ghz(context))
        // For the Bluetooth handoff, a 2.4-GHz-only unit advertises its supported capability list
        // even when the legacy API cannot report the group's channel. It is not a claim about the
        // group frequency.
        val channels = WppBluetoothCapabilityPolicy.channelsFor(
            sessionChannel,
            WifiBandCapability.supports5Ghz(context),
        )
        AppLog.i(
            "NativeAA: [TX] version request channel type=$channelType channels=$channels" +
                if (channelType == null || channels.isEmpty()) " ($sessionChannel)" else ""
        )
        val request = WppMessages.versionRequest(carInfo(), endpoint, channelType, channels)
        sendProtobuf(output, request.toByteArray(), WppMessageType.VERSION_REQUEST)
        return snapshot.takeIf { endpoint != null }
    }

    /** Remembers the network an endpoint went out under, which is the one the phone will insist on. */
    private fun recordAdvertisedEndpoint(transport: NativeStrategy, snapshot: NativeNetworkCredentials?) {
        val creds = snapshot ?: return
        if (transport == NativeStrategy.HOTSPOT) {
            val ap = SoftApEndpointStabilityPolicy.advertisement(creds.ssid, creds.psk, creds.bssid, creds.ip) ?: return
            if (settings.softApAdvertisedEndpoint != ap) settings.softApAdvertisedEndpoint = ap
            return
        }
        SoftApEndpointStabilityPolicy.advertisement(creds.ssid, creds.psk, creds.bssid, creds.ip)?.let {
            if (settings.wifiDirectAdvertisedEndpoint != it) settings.wifiDirectAdvertisedEndpoint = it
        }
        val pair = EndpointRetirementPolicy.recordsAdvertisement(transport, creds.ssid, creds.psk) ?: return
        if (settings.wifiDirectAdvertisedIdentity != pair) settings.wifiDirectAdvertisedIdentity = pair
    }

    /** The advertised pair when the group on the air is the one being retired, else null. */
    private fun retiringIdentity(): StoredP2pIdentity? {
        val creds = credentials ?: return null
        val advertised = settings.wifiDirectAdvertisedIdentity ?: return null
        return advertised.takeIf {
            EndpointRetirementPolicy.isRetiring(
                advertised, settings.wifiDirectStableIdentity, settings.wifiDirectGroupIdentity,
                Build.VERSION.SDK_INT >= P2pIdentityRotationPolicy.NAMED_CREATE_SDK,
                settings.wifiDirectRotationPending, creds.ssid, creds.psk,
            )
        }
    }

    /** Forgets the advertised pair once a phone has been rejected on it or came back over Bluetooth. */
    private fun retireAdvertisedEndpoint(how: String) {
        val retiring = retiringIdentity() ?: return
        settings.wifiDirectAdvertisedIdentity = null
        AppLog.i("NativeAA: the WPP endpoint advertised under ${retiring.networkName} is retired ($how); the next bring-up uses the current identity.")
    }

    /**
     * Opens the WPP-over-TCP listener.
     *
     * Everything it needs is read through callbacks rather than handed over once: the credentials
     * resolve after this runs and are redelivered several times per group, so a snapshot taken here
     * would be stale by the time a phone dialled in.
     */
    private fun startWppTcpServer() {
        if (wppTcpServer != null) return
        val server = WppTcpServer(context, scope, object : WppTcpServer.Callbacks {
            override fun credentials(): NativeNetworkCredentials? = this@NativeAaHandshakeManager.credentials

            // The hosted transport, not the saved one: see handleHandshake().
            override fun strategy(): NativeStrategy = launcher.strategy

            override fun carInfo(): Wireless.WppCarInfo = this@NativeAaHandshakeManager.carInfo()

            // isActive(), not isStarted(): the question is whether a phone sent back to Bluetooth
            // right now would find the listeners open, not whether they were ever brought up.
            override fun canRunRfcomm(): Boolean = isActive()

            override fun projectionSessionUp(): Boolean = commManager.isConnected

            override fun projectionEndpoint(network: NativeNetworkCredentials): Pair<String, Int>? =
                network.ip.takeIf { it.isNotBlank() }?.let { it to 5288 }

            override fun noteDialRefused() { dialRefusedSinceLastLanding = true }

            override fun retiringNetworkName(): String? = retiringIdentity()?.networkName

            override fun noteEndpointRetired() = retireAdvertisedEndpoint("the phone's dial was rejected")

            override fun noteEndpointAdvertised(credentials: NativeNetworkCredentials) =
                recordAdvertisedEndpoint(launcher.strategy, credentials)

            override fun gatesOnPick(): Boolean = NativeDriverSelectionPolicy.gatesEveryRoute(gateMode())

            // Asked on Type 5 and on each tick of a held exchange, so a pick made later gets in.
            override fun admitsPhone(btAddress: String?, peerIp: String?, firstAsk: Boolean): Boolean {
                val mode = settings.nativeDriverSelectionMode
                if (mode == NativeDriverSelectionPolicy.Mode.AUTO) return admitsAutoTcpPhone(btAddress, peerIp, firstAsk)
                // A held phone's IP is kept, so it cannot dial 5288 during another phone's RFCOMM handoff.
                val verdict = admitAtomically(
                    btAddress, SystemClock.elapsedRealtime(), onHold = { it.held(mode, btAddress, peerIp) }
                ) { state ->
                    btAddress?.let { state.tcpAdmitted(mode, peerIp).admitted(mode, it) } ?: state
                }
                return verdict != NativeDriverSelectionPolicy.Admission.HOLD
            }
        })
        wppTcpServer = server
        server.start()
    }

    /** The AUTO gate for a phone known by MAC or as [NativeDriverSelectionPolicy.UNNAMED_PHONE]; the unnamed left phone is refused first. */
    private fun autoGateAdmitsKnown(known: String?, ip: String?, now: Long, countsAsDial: Boolean): Boolean {
        val switchAge = if (switchedAwayFromMac != null) now - driverSwitchStartedAt else null
        // The IP's listing counts too: the unnamed left phone may send its address on the re-dial.
        val listed = alwaysAdmission.get().phoneAt(ip)
        if (NativeDriverSelectionPolicy.unnamedLeftRefused(known, switchAge) || NativeDriverSelectionPolicy.unnamedLeftRefused(listed, switchAge)) {
            if (countsAsDial) refuseAtGate(ip.orEmpty(), "NativeAA: $ip is the phone this switch moved away from, so it is not let back in yet.")
            return false
        }
        // Asked as UNNAMED, not empty: an empty address skips the pick's lock and the Phones list hold.
        return autoGateAdmits(known?.takeIf { it.isNotEmpty() } ?: NativeDriverSelectionPolicy.UNNAMED_PHONE, now, countsAsDial)
    }

    /** AUTO's 5299 verdict: the timed gate RFCOMM asks. A phone with no address is known by its IP, if listed. */
    private fun admitsAutoTcpPhone(btAddress: String?, peerIp: String?, firstAsk: Boolean): Boolean {
        val mode = NativeDriverSelectionPolicy.Mode.AUTO
        val now = SystemClock.elapsedRealtime()
        val known = btAddress?.takeIf { it.isNotEmpty() } ?: alwaysAdmission.get().phoneAt(peerIp)
        if (firstAsk && known != null) noteDial(known, now)
        val mac = known?.takeUnless { it == NativeDriverSelectionPolicy.UNNAMED_PHONE }
        val pick = pendingSelectionTargetMac
        val gate = autoGateAdmitsKnown(known, peerIp, now, countsAsDial = firstAsk)
        var admit = false
        updateAdmission {
            // A pick since the verdict reset this state: hold now, and the next tick asks under the new pick.
            admit = gate && pendingSelectionTargetMac == pick
            if (admit) it.tcpAdmitted(mode, peerIp).admitted(mode, mac) else it.held(mode, mac, peerIp)
        }
        return admit
    }

    /** Our identity, from the same settings ServiceDiscoveryResponse announces. */
    private fun carInfo(): Wireless.WppCarInfo = WppMessages.carInfo(
        vehicleMake = settings.vehicleMake,
        vehicleModel = settings.vehicleModel,
        vehicleYear = settings.vehicleYear,
        vehicleId = settings.vehicleId,
        headUnitMake = settings.headUnitMake,
        headUnitModel = settings.headUnitModel
    )

    /**
     * Sends the credentials.
     *
     * All five fields go out every time, including an empty [bssid] where we have no real address:
     * the schema the other implementations use marks bssid, security_mode and access_point_type
     * `required`, and aa-proxy-rs sets an empty string on the one path where it has no MAC rather
     * than dropping the field. Omitting it risks a strict parser rejecting the whole message, which
     * would surface as silence rather than as the specific refusal an empty one produces.
     *
     * [identity] decides the access-point type: a network the phone should not keep is announced
     * DYNAMIC so it never stores one whose address has moved.
     */
    private fun sendWifiSecurityResponse(
        output: OutputStream,
        ssid: String,
        key: String,
        bssid: String?,
        identity: GroupIdentityStability
    ) {
        val response = WppMessages.infoResponse(ssid, key, bssid, identity)
        sendProtobuf(output, response.toByteArray(), WppMessageType.INFO_RESPONSE)
    }

    private fun sendProtobuf(output: OutputStream, data: ByteArray, type: Int) {
        output.write(WppFraming.encodeFrame(data, type))
        output.flush()
        // Not "successfully delivered": write() and flush() returned, nothing more. A stack that
        // accepts the write and puts nothing on the air logs every send exactly like this, so the
        // old wording made a dead radio read as a textbook handshake. Proof is the phone's reply.
        AppLog.i("NativeAA: [TX] Wrote TYPE $type (size ${data.size}) to Bluetooth (write() returned; delivery unconfirmed)")
    }

    private fun readProtobuf(input: DataInputStream): ProtobufMessage {
        val header = ByteArray(WppFraming.HEADER_SIZE)
        input.readFully(header)
        val size = WppFraming.decodePayloadSize(header)
        val type = WppFraming.decodeType(header)
        val payload = if (size > 0) {
            val p = ByteArray(size)
            input.readFully(p)
            p
        } else ByteArray(0)
        return ProtobufMessage(type, payload)
    }

    data class ProtobufMessage(val type: Int, val payload: ByteArray)

    /**
     * SSL is done: the phone that held the handshake now has a wireless session, so it is learned.
     * Called from both the HandshakeComplete and TransportStarted branches; the second finds nothing.
     */
    fun onSessionSecured() {
        val mac = WakePlanPolicy.phoneToLearn(phoneAwaitingSession, commManager.isWirelessSession) ?: return
        phoneAwaitingSession = null
        WakeBackoffs.clear(mac)
        settings.nativeLearnedPhones = WakePlanPolicy.movedToFront(settings.nativeLearnedPhones, mac)
        AppLog.i("NativeAA: learned ${deviceLabel(mac)}: it formed a session.")
    }

    /**
     * A session is up, so the wake-up loop has nothing left to do.
     *
     * The loop already refuses to poke once a session exists, but it only asks at the top of each
     * iteration and an iteration is a 15 s hold plus a 15 s gap. A reporter's capture has it
     * exiting 4.1 s after the SSL handshake and 30 s is the worst case, all of it spent opening
     * RFCOMM connections into a link that is already carrying Android Auto. Each one raises an
     * OS-level ACL_CONNECTED that AutoStartReceiver reads as the user's phone arriving.
     *
     * Cheap and idempotent: safe to call on every connect, whatever the transport.
     */
    fun onSessionEstablished() {
        // A phone is projecting, so the switch is over and the choice has been honoured. Left
        // standing, the stamps would refuse the next session's phone on the way in.
        updateAdmission {
            it.sessionUp(NativeDriverSelectionPolicy.sessionPhone(settings.nativeDriverSelectionMode, pendingSelectionTargetMac, it.admittedMac))
        }
        clearChosenDriver()
        clearDriverSwitch()
        clearGateRefusals(logSummary = true)
        clearListHold()
        planRefusals.clear()
        // The phone is on the network, which is the only thing that retires the stale-group count.
        pokesSinceLastAccept = 0
        escalationSpentLoggedFor = null
        if (pokeJob?.isActive == true) {
            AppLog.i("NativeAA: session is up — cancelling the poke retry loop")
        }
        pokeJob?.cancel()
        pokeJob = null
        lastPokeTriggerCredentials = null
    }

    fun stop() {
        // Cancel the wake first, then close its socket, so the aborted connect() reads as a cancel.
        pokeJob?.cancel()
        pokeJob = null
        closePokeSocket()
        closeHeldLinks()
        hctStageOwner = null
        isRunning = false
        notStartedReason = "the wireless mode was stopped"
        measuringDaemon = false
        measureGeneration++
        enablingAndroidBluetooth = false
        bluetoothStartupJob?.cancel()
        bluetoothStartupJob = null
        wakeAwaitingModule = false
        standingInForHfp = false
        aaReopenJob?.cancel()
        aaReopenJob = null
        aaListenerLost = false
        aaReopenAttempts = 0
        unregisterBtStateReceiver()
        resetSelectionState()
        manualPokeInFlight = false
        phoneAwaitingSession = null
        ownSocketCloseAt.clear()
        // Closing the carrier's channel is what unblocks a pump or a reader parked in a socket read;
        // cancelling the scope alone cannot, since that read has no suspension point. Nulled as well
        // as closed: start() builds a fresh one, and a stale reference would take the next session's
        // wake requests to a dead channel.
        moduleCarrier?.close()
        moduleCarrier = null
        // Cancel / mode stop: HFP may still be up from HFP_ON before projection ever landed.
        if (Esp32RelaySession.hasSavedEsp32Relay(context)) {
            Esp32RelaySession.releaseHfp("native AA stop")
        }
        Esp32RelaySession.setFrameSink(null)
        Esp32RelaySession.setTransportErrorHandler(null)
        Esp32RelaySession.onGiveUp = null
        wppTcpServer?.stop()
        wppTcpServer = null
        try { aaServerSocket?.close() } catch (e: Exception) {}
        try { hfpServerSocket?.close() } catch (e: Exception) {}
        synchronized(extraAaServerSockets) {
            extraAaServerSockets.forEach { try { it.close() } catch (e: Exception) {} }
            extraAaServerSockets.clear()
        }
        synchronized(extraHfpServerSockets) {
            extraHfpServerSockets.forEach { try { it.close() } catch (e: Exception) {} }
            extraHfpServerSockets.clear()
        }
        aaServerSocket = null
        hfpServerSocket = null
        credentialStore.withdraw()
        lastPokeTriggerCredentials = null
        // Neither a handshake nor a settle can outlive the manager: leaving these set would keep
        // isAttemptInFlight() true across a restart, blocking the very poke the next start()
        // needs.
        handshakeStartedAt = 0L
        handoffSettlingSince = 0L
        // Same reason, worse consequence: a poke stranded in the blocking socket.connect() outlives
        // this manager, and isAttemptInFlight() answers both arms of the Bluetooth arrival path, so
        // leaving it set makes the phone coming back do nothing at all.
        pokeAttemptInFlight = false
        pokeConnectingTo = null
        // The dead-link streak is evidence about one arming's pokes, and this stop ends it. Left
        // set, the next arming would spend its one cycle on a streak it never earned.
        deadLinkFailures.clear()
        deadLinkSince.clear()
        deadLinkBlockedLoggedFor = null
        // Cancel before dropping the reference, for the same reason a supersede does: the socket
        // this manager just closed does not necessarily end the coroutine reading from it.
        activeHandshakeJob?.cancel()
        activeHandshakeJob = null
        activeHandshakeLink = null
        joinScreenWake.end(null, "the handshake servers stopped")
        // Only the per-attempt count resets: everAcceptedAaConnection is deliberately kept, so a
        // unit that has connected before is not warned just because the manager was re-armed.
        pokesSinceLastAccept = 0
        // An arming that stood a poke down over a hands-free link and never got a session is what
        // earns a DESTRUCTIVE verdict its re-measurement. One the phone never reached says nothing.
        if (standDownReachedThisArming && !acceptedAaConnectionThisArming) {
            settings.nativeAaWakeArmingsWithoutSession =
                settings.nativeAaWakeArmingsWithoutSession + 1
        }
        acceptedAaConnectionThisArming = false
        standDownReachedThisArming = false
        // The escalated-wake budget is per arming, so it comes back with the next start(). The
        // damage verdict is not: it is a measurement of this unit and outlives every arming.
        handsFreeStandDownSince.clear()
        escalatedWakes = 0
        lastEscalatedWakeAt = 0L
        escalationSpentLoggedFor = null
        wakeProbeJob?.cancel()
        wakeProbeJob = null
        escalationProbeUntil.clear()
        radioCycles = 0
        lastRadioCycleAt = 0L
        radioCycleJob?.cancel()
        radioCycleJob = null
        radioCycleQuietUntil.clear()
        // A mode change or a user exit is a fresh start, so the next start() serves handshakes
        // again rather than inheriting a backoff the user cannot see.
        resetHandshakeBackoff()
        resetJoinRefusals()
    }
}
