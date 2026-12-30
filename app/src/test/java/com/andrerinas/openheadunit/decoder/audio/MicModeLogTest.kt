package com.andrerinas.openheadunit.decoder.audio

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import com.andrerinas.openheadunit.connection.carplaybox.MicRecorderBoxMic
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy
import com.andrerinas.openheadunit.phonecall.HandsFreeHoldPolicy
import com.andrerinas.openheadunit.utils.AppLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** The audio mode lines of a Bluetooth capture, alone and through the API 31+ branch of the recorder. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MicModeLogTest {
    private val lines = mutableListOf<String>()
    private val logger = AppLog.LOGGER

    @Before fun capture() {
        AppLog.LOGGER = object : AppLog.Logger {
            override fun println(priority: Int, tag: String, msg: String) {
                if ("MicRecorder: audio mode" in msg || "MicRecorder: communication device" in msg ||
                    "MicRecorder: call mode" in msg)
                    lines.add(msg.substring(msg.indexOf("MicRecorder: "))) // drops AppLog's caller prefix
            }
        }
    }

    @After fun restore() { AppLog.LOGGER = logger }

    @Test fun `lines follow the capture and nothing is said after close`() {
        var now = 100L
        var mode = 0
        var removed = 0
        val log = MicModeLog({ now }, { mode }, { 7 }, { lines.add(it) })
        log.onClose { removed++ }
        log.atOpen()
        log.started()
        now += 1270; mode = 3
        log.modeChanged(3)
        log.commChanged(-1)
        log.close()
        log.close(); log.modeChanged(0); log.commChanged(7); log.started()
        assertEquals(listOf(
            "MicRecorder: audio mode at open: mode=0 comm=7",
            "MicRecorder: audio mode at start: mode=0 comm=7",
            "MicRecorder: audio mode changed after 1270ms: mode=3",
            "MicRecorder: communication device changed after 1270ms: type=-1",
            "MicRecorder: audio mode at close: mode=3 comm=7",
        ), lines)
        assertEquals(1, removed)
    }

    @Test fun `a failed read logs minus one and a failed removal does not stop the next`() {
        var removed = 0
        val log = MicModeLog({ error("clock") }, { error("mode") }, { error("comm") }, { lines.add(it) })
        log.onClose { error("removal") }
        log.onClose { removed++ }
        log.atOpen()
        log.modeChanged(2)
        log.close()
        assertEquals(listOf(
            "MicRecorder: audio mode at open: mode=-1 comm=-1",
            "MicRecorder: audio mode changed after -1ms: mode=2",
            "MicRecorder: audio mode at close: mode=-1 comm=-1",
        ), lines)
        assertEquals(1, removed)
    }

    private class Bluetooth(
        initialized: Boolean,
        source: Int = MicRecorder.SOURCE_BLUETOOTH_SCO,
        proxyAtOnce: Boolean = true,
        callScreening: Boolean = true,
    ) : AutoCloseable {
        private val phone = mock<BluetoothDevice> { on { address } doReturn "00:11:22:33:44:55" }
        val voice = mock<BluetoothHeadset> {
            on { connectedDevices } doReturn listOf(phone)
            on { startVoiceRecognition(phone) } doReturn true
            on { stopVoiceRecognition(phone) } doReturn true
        }
        var proxyListener: BluetoothProfile.ServiceListener? = null
        val adapter = mock<BluetoothAdapter> {
            on { getProfileProxy(any(), any(), eq(BluetoothProfile.HEADSET)) } doAnswer {
                proxyListener = it.getArgument(1)
                if (proxyAtOnce) proxyListener!!.onServiceConnected(BluetoothProfile.HEADSET, voice)
                true
            }
        }
        private val manager = mock<BluetoothManager>()
        val audio = mock<AudioManager>()
        private val headset = mock<AudioDeviceInfo> {
            on { type } doReturn AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            on { productName } doReturn "Headset"
            on { address } doReturn ""
        }
        private val minimum = Mockito.mockStatic(AudioRecord::class.java).apply {
            `when`<Int> { AudioRecord.getMinBufferSize(any(), any(), any()) }.thenReturn(4096)
        }
        private val records = Mockito.mockConstruction(AudioRecord::class.java) { record, _ ->
            whenever(record.state).thenReturn(
                if (initialized) AudioRecord.STATE_INITIALIZED else AudioRecord.STATE_UNINITIALIZED)
            whenever(record.read(any<ByteArray>(), any(), any())).thenReturn(-6)
        }
        private val previousClaim = MicRecorder.foregroundClaim
        val recorder: MicRecorder

        init {
            val app: Application = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT)
            val context = object : ContextWrapper(app) {
                override fun getSystemService(name: String): Any? =
                    when (name) {
                        Context.AUDIO_SERVICE -> audio
                        Context.BLUETOOTH_SERVICE -> manager
                        else -> super.getSystemService(name)
                    }
            }
            whenever(manager.adapter).thenReturn(adapter)
            com.andrerinas.openheadunit.utils.Settings(context).micInputSource = source
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                whenever(audio.availableCommunicationDevices).thenReturn(listOf(headset))
                whenever(audio.setCommunicationDevice(headset)).thenReturn(true)
                whenever(audio.communicationDevice).thenReturn(headset)
            }
            whenever(audio.getDevices(any())).thenReturn(emptyArray())
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                whenever(audio.isCallScreeningModeSupported).thenReturn(callScreening)
            }
            MicRecorder.foregroundClaim = mock { on { claim() } doReturn true }
            recorder = MicRecorder(context)
        }

        fun modeListener() = argumentCaptor<AudioManager.OnModeChangedListener>().also {
            verify(audio).addOnModeChangedListener(any<Executor>(), it.capture())
        }.firstValue

        fun verifyRemovedOnce() {
            verify(audio, times(1)).removeOnModeChangedListener(any())
            verify(audio, times(1)).removeOnCommunicationDeviceChangedListener(any())
        }

        override fun close() {
            MicRecorder.foregroundClaim = previousClaim
            records.close()
            minimum.close()
        }
    }

    @Test fun `the recorder listens before it sets the device and closes before it clears it`() =
        Bluetooth(initialized = true).use { bt ->
            assertEquals(0, bt.recorder.start())
            val order = inOrder(bt.audio)
            order.verify(bt.audio).addOnModeChangedListener(any(), any())
            order.verify(bt.audio).addOnCommunicationDeviceChangedListener(any(), any())
            order.verify(bt.audio).setCommunicationDevice(any())
            val listener = bt.modeListener()
            listener.onModeChanged(AudioManager.MODE_IN_COMMUNICATION)
            doAnswer { assertEquals(1, lines.count { "at close" in it }); null }
                .whenever(bt.audio).clearCommunicationDevice()
            bt.recorder.stop()
            bt.recorder.stop()
            listener.onModeChanged(AudioManager.MODE_NORMAL)
            verify(bt.audio).clearCommunicationDevice()
            bt.verifyRemovedOnce()
            val type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            assertEquals(4, lines.size)
            assertEquals("MicRecorder: audio mode at open: mode=0 comm=$type", lines[0])
            assertEquals("MicRecorder: audio mode at start: mode=0 comm=$type", lines[1])
            assertEquals(true, lines[2].endsWith("ms: mode=3"))
            assertEquals("MicRecorder: audio mode at close: mode=0 comm=$type", lines[3])
        }

    @Test fun `a failed start removes both listeners without a stop`() = Bluetooth(initialized = false).use { bt ->
        assertEquals(MicRecorder.ERROR_RECORDER_FAILED, bt.recorder.start())
        bt.verifyRemovedOnce()
        bt.recorder.stop()
        bt.verifyRemovedOnce()
        assertEquals(0, lines.count { "at start" in it })
    }

    private val voiceChoice = MicRecorder.SOURCE_BLUETOOTH_VOICE

    @Test fun `the voice choice starts voice recognition and never sets a communication device`(): Unit =
        Bluetooth(initialized = true, source = voiceChoice).use { bt ->
            repeat(2) { round ->
                assertEquals(0, bt.recorder.start())
                bt.recorder.stop()
                bt.recorder.stop()
                verify(bt.voice, times(round + 1)).startVoiceRecognition(any())
                verify(bt.voice, times(round + 1)).stopVoiceRecognition(any())
                verify(bt.adapter, times(round + 1)).closeProfileProxy(BluetoothProfile.HEADSET, bt.voice)
            }
            verify(bt.audio, never()).setCommunicationDevice(any())
            verify(bt.audio, never()).clearCommunicationDevice()
            verify(bt.audio, never()).mode = any()
            assertEquals(listOf("open", "start", "close", "open", "start", "close"),
                lines.map { it.substringAfter("at ").substringBefore(':') })
        }

    @Test fun `the mode log opens before voice recognition starts`(): Unit =
        Bluetooth(initialized = true, source = voiceChoice).use { bt ->
            assertEquals(0, bt.recorder.start())
            val order = inOrder(bt.audio, bt.voice)
            order.verify(bt.audio).addOnModeChangedListener(any(), any())
            order.verify(bt.voice).startVoiceRecognition(any())
            bt.recorder.stop()
        }

    @Test fun `a refused voice link falls back to the communication device without a stop`(): Unit =
        Bluetooth(initialized = true, source = voiceChoice).use { bt ->
            whenever(bt.voice.startVoiceRecognition(any())).thenReturn(false)
            assertEquals(0, bt.recorder.start())
            verify(bt.audio).setCommunicationDevice(any())
            verify(bt.adapter).closeProfileProxy(BluetoothProfile.HEADSET, bt.voice)
            bt.recorder.stop()
            verify(bt.voice, never()).stopVoiceRecognition(any())
        }

    @Test fun `a throwing voice link falls back without a stop`(): Unit =
        Bluetooth(initialized = true, source = voiceChoice).use { bt ->
            whenever(bt.voice.startVoiceRecognition(any())).thenThrow(SecurityException("denied"))
            assertEquals(0, bt.recorder.start())
            verify(bt.audio).setCommunicationDevice(any())
            verify(bt.adapter).closeProfileProxy(BluetoothProfile.HEADSET, bt.voice)
            bt.recorder.stop()
            verify(bt.voice, never()).stopVoiceRecognition(any())
        }

    @Test fun `a failed AudioRecord releases the voice link once`(): Unit =
        Bluetooth(initialized = false, source = voiceChoice).use { bt ->
            assertEquals(MicRecorder.ERROR_RECORDER_FAILED, bt.recorder.start())
            verify(bt.voice).stopVoiceRecognition(any())
            verify(bt.adapter).closeProfileProxy(BluetoothProfile.HEADSET, bt.voice)
            bt.recorder.stop()
            verify(bt.voice, times(1)).stopVoiceRecognition(any())
            verify(bt.adapter, times(1)).closeProfileProxy(BluetoothProfile.HEADSET, bt.voice)
        }

    @Test fun `a proxy that arrives too late is closed and the capture falls back`(): Unit =
        Bluetooth(initialized = true, source = voiceChoice, proxyAtOnce = false).use { bt ->
            assertEquals(0, bt.recorder.start())
            verify(bt.audio).setCommunicationDevice(any())
            bt.proxyListener!!.onServiceConnected(BluetoothProfile.HEADSET, bt.voice)
            verify(bt.adapter).closeProfileProxy(BluetoothProfile.HEADSET, bt.voice)
            verify(bt.voice, never()).startVoiceRecognition(any())
            bt.recorder.stop()
        }

    @Test fun `the SCO choice never touches voice recognition`(): Unit = Bluetooth(initialized = true).use { bt ->
        assertEquals(0, bt.recorder.start())
        bt.recorder.stop()
        verify(bt.adapter, never()).getProfileProxy(any(), any(), any())
        verify(bt.voice, never()).startVoiceRecognition(any())
    }

    private val callChoice = MicRecorder.SOURCE_BLUETOOTH_CALL
    private val screening = AudioManager.MODE_CALL_SCREENING
    private val normal = AudioManager.MODE_NORMAL

    @Test fun `the call choice takes the mode before the device and restores it on stop`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            whenever(bt.audio.mode).thenReturn(screening)
            assertEquals(0, bt.recorder.start())
            assertEquals(true, MicRecorder.holdsAudioMode(screening))
            val order = inOrder(bt.audio)
            order.verify(bt.audio).addOnModeChangedListener(any(), any())
            order.verify(bt.audio).mode = screening
            order.verify(bt.audio).setCommunicationDevice(any())
            verify(bt.audio, never()).mode = normal
            bt.recorder.stop()
            bt.recorder.stop()
            order.verify(bt.audio).clearCommunicationDevice()
            order.verify(bt.audio).mode = normal
            verify(bt.audio, times(1)).mode = normal
            assertEquals(false, MicRecorder.holdsAudioMode(screening))
            assertEquals(1, lines.count { it == "MicRecorder: call mode: asked=4 supported=true mode=4" })
        }

    @Test fun `a refused device restores the call mode on stop`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            whenever(bt.audio.setCommunicationDevice(any())).thenReturn(false)
            assertEquals(0, bt.recorder.start())
            verify(bt.audio).mode = screening
            bt.recorder.stop()
            verify(bt.audio, times(1)).mode = normal
            verify(bt.audio, never()).clearCommunicationDevice()
            assertEquals(false, MicRecorder.holdsAudioMode(screening))
        }

    @Test fun `a failed start restores the call mode without a stop`(): Unit =
        Bluetooth(initialized = false, source = callChoice).use { bt ->
            assertEquals(MicRecorder.ERROR_RECORDER_FAILED, bt.recorder.start())
            verify(bt.audio).mode = screening
            verify(bt.audio, times(1)).mode = normal
            assertEquals(false, MicRecorder.holdsAudioMode(screening))
            bt.recorder.stop()
            verify(bt.audio, times(1)).mode = normal
        }

    @Test fun `a unit without call screening goes on as the SCO route`(): Unit =
        Bluetooth(initialized = true, source = callChoice, callScreening = false).use { bt ->
            assertEquals(0, bt.recorder.start())
            assertEquals(false, MicRecorder.holdsAudioMode(screening))
            verify(bt.audio).setCommunicationDevice(any())
            bt.recorder.stop()
            verify(bt.audio, never()).mode = any()
            assertEquals(1, lines.count { it == "MicRecorder: call mode: asked=4 supported=false mode=0" })
        }

    @Test fun `a throwing mode set goes on as the SCO route and is still restored`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            doThrow(SecurityException("denied")).whenever(bt.audio).mode = screening
            assertEquals(0, bt.recorder.start())
            assertEquals(false, MicRecorder.holdsAudioMode(screening))
            verify(bt.audio).setCommunicationDevice(any())
            bt.recorder.stop()
            verify(bt.audio).mode = normal
        }

    private fun heldModes() = (0..6).filter { MicRecorder.holdsAudioMode(it) }

    @Test fun `a held call screening mode leaves a mode 3 call a call`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            assertEquals(0, bt.recorder.start())
            assertEquals(listOf(screening), heldModes())
            val comm = AudioManager.MODE_IN_COMMUNICATION
            val holdsComm = MicRecorder.holdsAudioMode(comm)
            val holdsScreening = MicRecorder.holdsAudioMode(screening)
            assertEquals(true, CallState.isCallActive(comm, holdsComm))
            assertEquals(true, CallRaisePolicy.isCallMode(comm, holdsComm, selfMode = false))
            assertEquals(false, CallRaisePolicy.isCallMode(screening, holdsScreening, selfMode = false))
            assertEquals(false, HandsFreeHoldPolicy.mayDial(comm, holdsComm))
            assertEquals(true, HandsFreeHoldPolicy.mayDial(screening, holdsScreening))
            bt.recorder.stop()
            assertEquals(emptyList<Int>(), heldModes())
        }

    @Config(sdk = [30])
    @Test fun `a held communication mode covers 3 and its redirect`(): Unit =
        Bluetooth(initialized = true).use { bt ->
            assertEquals(0, bt.recorder.start())
            assertEquals(listOf(3, 6), heldModes())
            bt.recorder.stop()
            assertEquals(emptyList<Int>(), heldModes())
        }

    @Test fun `the SCO choice never sets a mode`(): Unit = Bluetooth(initialized = true).use { bt ->
        assertEquals(0, bt.recorder.start())
        bt.recorder.stop()
        verify(bt.audio, never()).mode = any()
    }

    @Test fun `the call choice with a picked built-in microphone never sets a mode`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            val builtin = mock<AudioDeviceInfo> {
                on { id } doReturn 9
                on { type } doReturn AudioDeviceInfo.TYPE_BUILTIN_MIC
                on { productName } doReturn "Built-in"
                on { address } doReturn ""
            }
            whenever(bt.audio.getDevices(any())).thenReturn(arrayOf(builtin))
            com.andrerinas.openheadunit.utils.Settings(RuntimeEnvironment.getApplication()).micPreferredDevice =
                MicInputDevicePolicy.Device(9, AudioDeviceInfo.TYPE_BUILTIN_MIC, "Built-in", "").storageKey
            assertEquals(0, bt.recorder.start())
            verify(bt.audio, never()).setCommunicationDevice(any())
            bt.recorder.stop()
            verify(bt.audio, never()).mode = any()
        }

    @Config(sdk = [30])
    @Test fun `below API 31 the call choice is the SCO route`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            assertEquals(0, bt.recorder.start())
            verify(bt.audio).startBluetoothSco()
            bt.recorder.stop()
            verify(bt.audio, never()).mode = screening
        }

    // The box posts to the real worker thread, where the construction mock does not reach.
    private fun boxReads(result: Int) = ShadowAudioRecord.setSourceProvider {
        object : ShadowAudioRecord.AudioRecordSource {
            override fun readInByteArray(data: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (result == 0) Thread.sleep(5)
                return result
            }
        }
    }

    private fun drainMicWorker() {
        val done = CountDownLatch(1)
        MicRecorder.postLifecycle { done.countDown() }
        assertEquals(true, done.await(3, TimeUnit.SECONDS))
    }

    @Test fun `a read error in a box capture returns the mode to normal`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            boxReads(-6)
            val box = MicRecorderBoxMic(bt.recorder)
            box.start { _, _ -> }
            verify(bt.audio, timeout(3000)).mode = normal
            drainMicWorker()
            verify(bt.audio).clearCommunicationDevice()
            assertEquals(false, MicRecorder.holdsAudioMode(screening))
            box.stop()
            drainMicWorker()
            verify(bt.audio, times(1)).mode = normal
        }

    @Test fun `a box start that fails at once gives back the device and the claim`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            val claim = MicRecorder.foregroundClaim!!
            // The microphone is switched off mid-start, so the recorder refuses after it has routed.
            whenever(bt.audio.setCommunicationDevice(any())).thenAnswer {
                com.andrerinas.openheadunit.utils.Settings(RuntimeEnvironment.getApplication())
                    .useHeadUnitMicrophone = false
                true
            }
            MicRecorderBoxMic(bt.recorder).start { _, _ -> }
            drainMicWorker()
            verify(bt.audio).clearCommunicationDevice()
            verify(claim).release()
            verify(bt.audio, times(1)).mode = normal
        }

    @Test fun `a late box failure does not stop the newer capture`(): Unit =
        Bluetooth(initialized = true, source = callChoice).use { bt ->
            boxReads(0)
            val box = MicRecorderBoxMic(bt.recorder)
            val hold = CountDownLatch(1)
            var first: MicRecorder.Listener? = null
            // The replacement is asked for while the first start is still queued.
            MicRecorder.postLifecycle { hold.await(3, TimeUnit.SECONDS) }
            box.start { _, _ -> }
            MicRecorder.postLifecycle { first = bt.recorder.listener }
            box.stop()
            box.start { _, _ -> }
            hold.countDown()
            drainMicWorker()
            first!!.onMicCaptureFailed(-6)
            drainMicWorker()
            verify(bt.audio, times(1)).mode = normal // From the box stop alone.
            assertEquals(true, MicRecorder.holdsAudioMode(screening))
            bt.recorder.listener!!.onMicCaptureFailed(-6)
            drainMicWorker()
            verify(bt.audio, times(2)).mode = normal
            assertEquals(false, MicRecorder.holdsAudioMode(screening))
        }
}
