package com.andrerinas.openheadunit.connection.carplaybox

import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.connection.ConnectionArbiter
import com.andrerinas.openheadunit.connection.projection.ProjectionConnection
import com.andrerinas.openheadunit.utils.AppLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CarPlayBoxManagerTest {

    /** Plays the box side: queued chunks are read in order; a marker closes or fails the link. */
    private class FakeBox : ProjectionConnection {
        private val closeMarker = ByteArray(0)
        private val errorMarker = ByteArray(1)
        private val incoming = LinkedBlockingQueue<ByteArray>()
        val written = CopyOnWriteArrayList<ByteArray>()
        @Volatile var connected = false
        @Volatile var disconnects = 0

        override val type = ProjectionConnection.Type.USB
        override val isConnected get() = connected
        override val isSingleMessage = false
        override suspend fun connect(): Boolean { connected = true; return true }
        override fun disconnect() { disconnects++; connected = false; incoming.offer(closeMarker) }
        override fun sendBlocking(buf: ByteArray, length: Int, timeout: Int): Int {
            written.add(buf.copyOf(length))
            return length
        }
        override fun recvBlocking(buf: ByteArray, length: Int, timeout: Int, readFully: Boolean): Int {
            while (true) {
                val next = incoming.poll(20, TimeUnit.MILLISECONDS)
                if (next == null) { if (!connected) return -1 else continue }
                if (next === closeMarker) { connected = false; return -1 }
                if (next === errorMarker) return -1
                System.arraycopy(next, 0, buf, 0, next.size)
                return next.size
            }
        }
        fun push(bytes: ByteArray) { incoming.offer(bytes) }
        fun pushError() { incoming.offer(errorMarker) }
        fun types() = written.map { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).getInt(8) }
        fun commands() = written.filter { types0(it) == CarPlayBoxMessages.TYPE_COMMAND }
            .map { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).getInt(16) }
        private fun types0(f: ByteArray) = ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
    }

    private class FakeVideo : BoxVideoSink {
        val chunks = CopyOnWriteArrayList<ByteArray>()
        var request: ((String) -> Unit)? = null
        var hooked = false
        var stops = 0
        override fun decode(buf: ByteArray, off: Int, len: Int, sourceTimeUs: Long?) { chunks.add(buf.copyOfRange(off, off + len)) }
        override fun hookKeyframeRequests(request: (String) -> Unit) { this.request = request; hooked = true }
        override fun unhookKeyframeRequests() { hooked = false }
        override fun stop(reason: String) { stops++ }
    }

    private class FakeAudio : BoxAudioSink {
        val configured = CopyOnWriteArrayList<Pair<Int, CarPlayBoxAudioFormat.Format>>()
        val writes = CopyOnWriteArrayList<Pair<Int, Int>>()
        var closed = 0
        override fun open() = Unit
        override fun configure(channel: Int, format: CarPlayBoxAudioFormat.Format) { configured.add(channel to format) }
        override fun write(channel: Int, buf: ByteArray, off: Int, len: Int) { writes.add(channel to len) }
        override fun close() { closed++ }
    }

    private class FakeMic : BoxMic {
        var onData: ((ByteArray, Int) -> Unit)? = null
        @Volatile var running = false
        @Volatile var starts = 0
        var duringStart: () -> Unit = {}
        override fun start(onData: (ByteArray, Int) -> Unit) {
            this.onData = onData
            duringStart()
            running = true
            starts++
            speak()
        }
        override fun stop() { running = false }
        /** A block of sound, which only a running mic delivers. */
        fun speak() { if (running) onData?.invoke(ByteArray(640) { 1 }, 640) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val givenBack = CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
    private val logs = CopyOnWriteArrayList<String>()
    private var savedLogger: AppLog.Logger? = null
    @Volatile private var now = 1_000L
    private var aaLive = false
    private lateinit var video: FakeVideo
    private lateinit var audio: FakeAudio
    private lateinit var mic: FakeMic
    private lateinit var manager: CarPlayBoxManager

    @Before
    fun setUp() {
        savedLogger = AppLog.LOGGER
        AppLog.LOGGER = object : AppLog.Logger {
            override fun println(priority: Int, tag: String, msg: String) { logs.add(msg) }
        }
        ConnectionArbiter.reset()
        ConnectionArbiter.clock = { now }
        ConnectionArbiter.actions = object : ConnectionArbiter.Actions {
            override fun preempt(loser: ConnectionArbiter.Claim) = Unit
            override fun standDownWireless(by: ConnectionArbiter.Claim) = true
            override fun giveBack(wireless: Boolean, usb: Boolean) { givenBack.add(wireless to usb) }
            override fun schedule(delayMs: Long, block: () -> Unit) = Unit
        }
        video = FakeVideo()
        audio = FakeAudio()
        mic = FakeMic()
        manager = CarPlayBoxManager(
            scope, video, audio, mic,
            aaSessionLive = { aaLive }, displaySize = { 1025 to 601 }, densityDpi = { 240 },
            clock = { now }, tickMs = 3_600_000L,
            rightHandDrive = { true }, wallClockMs = { 1_700_000_000_123L },
        )
    }

    @After
    fun tearDown() {
        manager.stop("test over")
        scope.cancel()
        ConnectionArbiter.actions = null
        ConnectionArbiter.reset()
        savedLogger?.let { AppLog.LOGGER = it }
    }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for $what")
    }

    private fun begin(box: FakeBox = FakeBox()): FakeBox {
        assertTrue(manager.start("1314:1520", box))
        waitFor("open") { box.types().size >= 5 }
        return box
    }

    private fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    private fun videoFrame(stream: ByteArray) =
        CarPlayBoxFrameCodec.encode(0x06, le(20).putInt(1280).putInt(720).array() + stream)

    private fun audioFrame(decodeType: Int, audioType: Int, pcm: ByteArray) = CarPlayBoxFrameCodec.encode(
        0x07, le(12).putInt(decodeType).putFloat(0f).putInt(audioType).array() + pcm,
    )

    private fun boxCommand(n: Int) = CarPlayBoxFrameCodec.encode(0x08, le(4).putInt(n).array())

    @Test
    fun `heartbeat first then the init frames then open`() {
        val box = begin()
        assertEquals(listOf(0xAA, 0x99, 0x19, 0x08, 0x08, 0x01), box.types().take(6))
        assertEquals(listOf(7, 23), box.commands().take(2))
        assertEquals(
            """{"screenPhysicalW":108,"screenPhysicalH":64}""",
            String(box.written[2], 16, box.written[2].size - 16, Charsets.UTF_8),
        )
        assertTrue(logs.any { it.contains("CarPlayBox: screen size 1024x600 at 240 dpi, sending 108x64 mm") })
        val open = ByteBuffer.wrap(box.written[5]).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1024, open.getInt(16))
        assertEquals(600, open.getInt(20))
    }

    @Test
    fun `the open echo sends the set-up in AutoKit's order`() {
        val box = begin()
        waitFor("open frame") { box.written.size == 6 }
        box.push(CarPlayBoxFrameCodec.encode(CarPlayBoxMessages.TYPE_OPEN, ByteArray(28)))
        waitFor("set-up") { logs.any { it.contains("CarPlayBox: set-up sent") } }
        val expected = listOf(
            CarPlayBoxMessages.sendFileInt("/tmp/night_mode", 2),
            CarPlayBoxMessages.sendFileInt("/tmp/hand_drive_mode", 1),
            CarPlayBoxMessages.sendFileInt("/tmp/charge_mode", 0),
            boxCommand(7),
            boxCommand(25),
            boxCommand(23),
            CarPlayBoxFrameCodec.encode(0x19, """{"syncTime":1700000000,"mediaDelay":300}""".toByteArray()),
        )
        assertEquals(expected.map { it.toList() }, box.written.drop(6).map { it.toList() })
    }

    @Test
    fun `a video frame split over three reads reaches the sink once`() {
        val box = begin()
        val frame = videoFrame(byteArrayOf(0, 0, 0, 1, 0x67, 1, 2, 3, 4, 5, 6, 7, 8))
        box.push(frame.copyOfRange(0, 10))
        box.push(frame.copyOfRange(10, 25))
        box.push(frame.copyOfRange(25, frame.size))
        waitFor("video") { video.chunks.size == 1 }
        assertEquals(listOf<Byte>(0, 0, 0, 1, 0x67), video.chunks[0].toList().take(5))
        assertTrue(logs.any { it.contains("CarPlayBox: video 1280x720") })
    }

    @Test
    fun `call audio by decode type 5 reaches the call channel`() {
        val box = begin()
        box.push(audioFrame(5, 0, ByteArray(960)))
        waitFor("audio") { audio.writes.size == 1 }
        assertEquals(Channel.ID_AU2 to 960, audio.writes[0])
        assertEquals(16000, audio.configured[0].second.sampleRate)
        box.push(audioFrame(5, 0, ByteArray(960)))
        waitFor("second write") { audio.writes.size == 2 }
        assertEquals(1, audio.configured.size)
    }

    private fun FakeBox.micFrames() = written.filter {
        ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).getInt(8) == CarPlayBoxMessages.TYPE_AUDIO
    }

    @Test
    fun `a session that ends while the microphone starts leaves no capture running`() {
        val box = begin()
        mic.duringStart = { manager.stop("user exit") }
        box.push(plugged() + boxCommand(1))
        waitFor("capture stopped") { mic.starts == 1 && !mic.running }
    }

    @Test
    fun `microphone audio goes to the box only between commands 1 and 2`() {
        val box = begin()
        box.push(plugged() + boxCommand(7) + boxCommand(12))
        waitFor("both read") { logs.any { it.contains("box command 12 (#1)") } }
        mic.speak()
        assertEquals(0, box.micFrames().size)

        box.push(boxCommand(1))
        waitFor("first frame") { box.micFrames().size == 1 }
        val frame = box.micFrames().single()
        assertEquals(3, ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).getInt(24))
        assertEquals(16 + 12 + 640, frame.size)
        mic.speak()
        assertEquals(2, box.micFrames().size)

        box.push(boxCommand(2))
        waitFor("mic off") { !mic.running }
        mic.speak()
        assertEquals(2, box.micFrames().size)
    }

    @Test
    fun `a decoder keyframe callback writes one command 12 and two within a second write one`() {
        val box = begin()
        val before = box.commands().count { it == 12 }
        video.request!!.invoke("decoder error")
        video.request!!.invoke("frame dropped")
        assertEquals(before + 1, box.commands().count { it == 12 })
        now += 1500
        video.request!!.invoke("frame dropped")
        assertEquals(before + 2, box.commands().count { it == 12 })
    }

    @Test
    fun `a closed link ends the session once and gives wireless back`() {
        val box = begin()
        assertTrue(video.hooked)
        box.connected = false
        box.push(ByteArray(1))
        waitFor("end") { logs.any { it.contains("CarPlayBox: link lost") } }
        assertFalse(manager.isLive)
        assertEquals(1, logs.count { it.contains("CarPlayBox: link lost") })
        assertFalse(video.hooked)
        assertEquals(1, video.stops)
        assertEquals(listOf(true to false), givenBack.toList())
        manager.stop("again")
        assertEquals(1, logs.count { it.contains("CarPlayBox: link lost") })
    }

    @Test
    fun `a read error on a connected link is retried and silence ends nothing`() {
        val box = begin()
        box.pushError()
        box.pushError()
        now += 60_000
        Thread.sleep(150)
        assertTrue(manager.isLive)
        assertEquals(0, logs.count { it.contains("CarPlayBox: link lost") })
    }

    @Test
    fun `start during a live session returns false and writes nothing`() {
        begin()
        val second = FakeBox()
        assertFalse(manager.start("again", second))
        assertTrue(second.written.isEmpty())
        assertEquals(0, second.disconnects)
    }

    @Test
    fun `a user exit sets the latch and only a detach clears it`() {
        begin()
        manager.stop("user exit")
        assertTrue(manager.boxUserExited)
        assertEquals(
            CarPlayBoxPolicy.Attach.UserExited,
            CarPlayBoxPolicy.attach(true, true, manager.isLive, manager.boxUserExited, false, true),
        )
        manager.onBoxDetached()
        assertFalse(manager.boxUserExited)
    }

    @Test
    fun `box commands the app does not know are logged with a count`() {
        val box = begin()
        box.push(boxCommand(12))
        waitFor("first") { logs.any { it.contains("box command 12 (#1)") } }
        box.push(boxCommand(12))
        waitFor("second") { logs.any { it.contains("box command 12 (#2)") } }
    }

    @Test
    fun `the microphone commands are logged like the others`() {
        val box = begin()
        listOf(1, 2, 7, 8).forEach { box.push(boxCommand(it)) }
        waitFor("all four") { listOf(1, 2, 7, 8).all { n -> logs.any { it.contains("box command $n (#1)") } } }
    }

    @Test
    fun `an unknown message type is logged once per session with its length and no payload`() {
        fun unknown(type: Int, size: Int) = CarPlayBoxFrameCodec.encode(type, ByteArray(size) { 0x41 })
        fun lines() = logs.filter { "box message type" in it }
        val box = begin()
        box.push(unknown(0x0E, 6) + unknown(0x0E, 9) + unknown(0xBB, 0) + boxCommand(12))
        waitFor("read") { logs.any { it.contains("box command 12 (#1)") } }
        assertEquals(
            listOf("CarPlayBox: box message type 0x0e (6 bytes)", "CarPlayBox: box message type 0xbb (0 bytes)"),
            lines().map { it.substring(it.indexOf("CarPlayBox:")) },
        )
        manager.stop("unplugged")
        begin().push(unknown(0x0E, 6))
        waitFor("again in a new session") { lines().size == 3 }
    }

    @Test
    fun `the phone type and the phase the box reports are logged`() {
        val box = begin()
        box.push(CarPlayBoxFrameCodec.encode(CarPlayBoxMessages.TYPE_PLUGGED, le(8).putInt(3).putInt(1).array()))
        box.push(CarPlayBoxFrameCodec.encode(CarPlayBoxMessages.TYPE_PHASE, le(4).putInt(7).array()))
        waitFor("the plug line") { logs.any { "CarPlayBox: box plug 0300000001000000" in it } }
        waitFor("the phase line") { logs.any { "CarPlayBox: box phase 07000000" in it } }
    }

    @Test
    fun `start returns false and writes nothing when the arbiter refuses`() {
        aaLive = true
        val box = FakeBox()
        assertFalse(manager.start("1314:1520", box))
        assertTrue(box.written.isEmpty())
        assertFalse(manager.isLive)
    }

    @Test
    fun `a second session after a stop starts from a clean state`() {
        val first = begin()
        manager.stop("unplugged")
        assertFalse(manager.isLive)
        val second = begin()
        assertEquals(0xAA, second.types().first())
        assertTrue(manager.isLive)
        assertTrue(first.disconnects >= 1)
    }

    @Test
    fun `the box Bluetooth name reaches the screen and a new session clears it`() {
        val box = begin()
        box.push(CarPlayBoxFrameCodec.encode(0x0D, "AutoBox-1a2b\u0000".toByteArray()))
        waitFor("name") { manager.boxBtName.value == "AutoBox-1a2b" }
        assertTrue(logs.any { it.contains("CarPlayBox: box Bluetooth name AutoBox-1a2b") })
        manager.stop("unplugged")
        begin()
        assertEquals(null, manager.boxBtName.value)
    }

    @Test
    fun `a surface ready asks for a keyframe`() {
        val box = begin()
        manager.onSurfaceReady(1024, 600)
        assertTrue(logs.any { it.contains("CarPlayBox: surface ready 1024x600") })
        assertTrue(logs.any { it.contains("CarPlayBox: keyframe requested (surface ready)") })
        assertTrue(box.commands().contains(12))
    }

    private fun plugged() = CarPlayBoxFrameCodec.encode(CarPlayBoxMessages.TYPE_PLUGGED, le(8).array())
    private fun unplugged() = CarPlayBoxFrameCodec.encode(CarPlayBoxMessages.TYPE_UNPLUGGED, ByteArray(0))

    @Test
    fun `a phone back on a live box raises the screen again and the old picture size is gone`() {
        val box = begin()
        box.push(plugged())
        waitFor("phone") { manager.state.value == CarPlayBoxLinkSession.Phase.Linked(true) }
        assertEquals(0, manager.screenRaises.value)
        box.push(videoFrame(byteArrayOf(0, 0, 0, 1, 0x67, 1)))
        waitFor("size") { manager.videoSize.value == 1280 to 720 }

        box.push(unplugged())
        waitFor("size cleared") { manager.videoSize.value == null }
        assertEquals(0, manager.screenRaises.value)

        box.push(plugged())
        waitFor("raise") { manager.screenRaises.value == 1 }
        box.push(le(20).putInt(1920).putInt(640).array().let {
            CarPlayBoxFrameCodec.encode(0x06, it + byteArrayOf(0, 0, 0, 1, 0x67, 1))
        })
        waitFor("new size") { manager.videoSize.value == 1920 to 640 }
        // The reader thread logs the size just after it publishes it.
        waitFor("size log") { logs.any { it.contains("CarPlayBox: video 1920x640") } }
    }

    @Test
    fun `a quick gone and back pair still moves the raise counter`() {
        val box = begin()
        box.push(plugged())
        box.push(unplugged() + plugged())
        waitFor("raise") { manager.screenRaises.value == 1 }
    }

    @Test
    fun `no raise after a user exit`() {
        val box = begin()
        box.push(plugged())
        box.push(unplugged())
        manager.stop("user exit")
        box.push(plugged())
        Thread.sleep(100)
        assertEquals(0, manager.screenRaises.value)
    }

    @Test
    fun `a background start raises the screen when the phone connects and leaves the microphone off`() {
        val box = FakeBox()
        assertTrue(manager.start("1314:1520", box, raiseOnPhone = true))
        waitFor("open") { box.types().size >= 5 }
        box.push(boxCommand(7) + boxCommand(12))
        waitFor("both read") { logs.any { it.contains("box command 12 (#1)") } }
        assertFalse(mic.running)
        assertEquals(0, manager.screenRaises.value)
        box.push(plugged())
        waitFor("raise") { manager.screenRaises.value == 1 }
        box.push(boxCommand(12))
        waitFor("read on") { logs.any { it.contains("box command 12 (#2)") } }
        assertFalse(mic.running)
    }

    @Test
    fun `a normal start after a background one raises nothing at the first connect`() {
        assertTrue(manager.start("1314:1520", FakeBox(), raiseOnPhone = true))
        manager.stop("unplugged")
        val box = begin()
        box.push(plugged())
        waitFor("phone") { manager.state.value == CarPlayBoxLinkSession.Phase.Linked(true) }
        assertEquals(0, manager.screenRaises.value)
    }

    private fun quietReattach() = CarPlayBoxPolicy.startsInBackground(
        null, "/dev/bus/usb/001/008", userRequested = false, userExitAgeMs = manager.userExitAgeMs(),
    )

    @Test
    fun `a box back after a Back with no phone starts quietly and raises once at the phone`() {
        begin()
        manager.stop("user exit")
        manager.onBoxDetached()
        now += 18_000
        assertEquals(18_000L, manager.userExitAgeMs())
        val box = FakeBox()
        assertTrue(manager.start("1314:1520", box, raiseOnPhone = quietReattach()))
        waitFor("open") { box.types().size >= 5 }
        box.push(boxCommand(12))
        waitFor("read") { logs.any { it.contains("box command 12 (#1)") } }
        assertEquals(0, manager.screenRaises.value)
        box.push(plugged())
        waitFor("raise") { manager.screenRaises.value == 1 }
        box.push(plugged() + boxCommand(12))
        waitFor("second read") { logs.any { it.contains("box command 12 (#2)") } }
        assertEquals(1, manager.screenRaises.value)
    }

    @Test
    fun `a Back with a phone connected leaves no quiet start`() {
        val box = begin()
        box.push(plugged())
        waitFor("phone") { manager.state.value == CarPlayBoxLinkSession.Phase.Linked(true) }
        manager.stop("user exit")
        manager.onBoxDetached()
        assertEquals(null, manager.userExitAgeMs())
        assertFalse(quietReattach())
    }

    @Test
    fun `a Back after the phone left the box marks the exit`() {
        val box = begin()
        box.push(plugged() + unplugged() + boxCommand(12))
        waitFor("read") { logs.any { it.contains("box command 12 (#1)") } }
        manager.stop("user exit")
        assertTrue(quietReattach())
    }

    @Test
    fun `only a successful start clears the exit mark`() {
        begin()
        manager.stop("unplugged")
        assertEquals(null, manager.userExitAgeMs())
        begin()
        manager.stop("user exit")
        aaLive = true
        assertFalse(manager.start("1314:1520", FakeBox()))
        assertEquals(0L, manager.userExitAgeMs())
        aaLive = false
        begin()
        assertEquals(null, manager.userExitAgeMs())
    }

    private fun exitWithPhone(reason: String) {
        val box = begin()
        box.push(plugged())
        waitFor("phone") { manager.state.value == CarPlayBoxLinkSession.Phase.Linked(true) }
        manager.stop(reason)
    }

    private fun resetBus(absentMs: Long) {
        manager.onBoxDetached()
        now += absentMs
        manager.onBoxPresent()
    }

    private fun attachVerdict() =
        CarPlayBoxPolicy.attach(true, true, manager.isLive, manager.boxUserExited, false, true)

    @Test
    fun `an oem exit with a phone holds through every reset of the box`() {
        exitWithPhone("oem exit")
        for (absentMs in listOf(2_400L, 3_300L, 2_400L)) {
            resetBus(absentMs)
            assertEquals(CarPlayBoxPolicy.Attach.UserExited, attachVerdict())
        }
        now += 60_000
        manager.onBoxPresent()
        assertEquals(CarPlayBoxPolicy.Attach.UserExited, attachVerdict())
    }

    @Test
    fun `a user exit with a phone holds through a reset of the box`() {
        exitWithPhone("user exit")
        resetBus(2_400)
        assertEquals(CarPlayBoxPolicy.Attach.UserExited, attachVerdict())
    }

    @Test
    fun `an absence longer than a reset opens the box again`() {
        exitWithPhone("oem exit")
        assertEquals(CarPlayBoxPolicy.Attach.UserExited, attachVerdict())
        resetBus(CarPlayBoxPolicy.RESET_ABSENT_MS + 1)
        assertEquals(CarPlayBoxPolicy.Attach.Open, attachVerdict())
    }

    @Test
    fun `a forgotten exit opens the box again`() {
        exitWithPhone("oem exit")
        assertEquals(CarPlayBoxPolicy.Attach.UserExited, attachVerdict())
        manager.forgetUserExit()
        assertEquals(CarPlayBoxPolicy.Attach.Open, attachVerdict())
    }

    @Test
    fun `a successful start clears the hold`() {
        exitWithPhone("oem exit")
        assertTrue(manager.boxUserExited)
        begin()
        assertFalse(manager.boxUserExited)
    }

    @Test
    fun `an oem exit with no phone leaves a quiet start after the reset`() {
        begin()
        manager.stop("oem exit")
        assertTrue(manager.boxUserExited)
        resetBus(2_400)
        assertEquals(CarPlayBoxPolicy.Attach.Open, attachVerdict())
        assertTrue(quietReattach())
    }

    @Test
    fun `the phone is read as plugged before the stop and not after it`() {
        val box = begin()
        box.push(plugged())
        waitFor("phone") { manager.state.value == CarPlayBoxLinkSession.Phase.Linked(true) }
        assertTrue(CarPlayBoxPolicy.phoneLeftPlugged(true, manager.state.value))
        manager.stop("service ending")
        assertFalse(CarPlayBoxPolicy.phoneLeftPlugged(true, manager.state.value))
    }
}
