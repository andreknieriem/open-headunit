package com.andrerinas.openheadunit.decoder.audio

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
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
import java.util.concurrent.Executor

/** The audio mode lines of a Bluetooth capture, alone and through the API 31+ branch of the recorder. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MicModeLogTest {
    private val lines = mutableListOf<String>()
    private val logger = AppLog.LOGGER

    @Before fun capture() {
        AppLog.LOGGER = object : AppLog.Logger {
            override fun println(priority: Int, tag: String, msg: String) {
                if ("MicRecorder: audio mode" in msg || "MicRecorder: communication device" in msg)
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

    private class Bluetooth(initialized: Boolean) : AutoCloseable {
        val audio = mock<AudioManager>()
        private val headset = mock<AudioDeviceInfo> { on { type } doReturn AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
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
                    if (name == Context.AUDIO_SERVICE) audio else super.getSystemService(name)
            }
            com.andrerinas.openheadunit.utils.Settings(context).micInputSource = MicRecorder.SOURCE_BLUETOOTH_SCO
            whenever(audio.availableCommunicationDevices).thenReturn(listOf(headset))
            whenever(audio.setCommunicationDevice(headset)).thenReturn(true)
            whenever(audio.communicationDevice).thenReturn(headset)
            whenever(audio.getDevices(any())).thenReturn(emptyArray())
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
}
