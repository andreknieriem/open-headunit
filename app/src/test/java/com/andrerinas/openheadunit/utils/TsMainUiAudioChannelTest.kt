package com.andrerinas.openheadunit.utils

import android.app.Application
import android.content.ComponentName
import android.os.Binder
import android.os.Looper
import android.os.Parcel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TsMainUiAudioChannelTest {

    /** MainUI's `ITsCommon`: transaction 1 sets the work mode, transaction 10 reads it. */
    private class FakeMainUi(@Volatile var mode: Int, private val refuse: Boolean = false) : Binder() {
        val entered: MutableList<Int> = Collections.synchronizedList(mutableListOf())
        @Volatile var reads = 0

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.ts.main.common.ITsCommon")
            if (refuse) return false
            when (code) {
                1 -> { mode = data.readInt(); entered.add(mode); reply!!.writeNoException() }
                10 -> { reply!!.writeNoException(); reply.writeInt(mode); reads++ }
                else -> return false
            }
            return true
        }
    }

    private val app: Application = RuntimeEnvironment.getApplication()

    private fun ask(mainUi: FakeMainUi) {
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName("com.ts.MainUI", "com.ts.main.common.MainUI"), mainUi
        )
        TsMainUiAudioChannel.request(app, "test")
    }

    private fun pump(ms: Long, until: () -> Boolean = { false }) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !until()) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    @After
    fun tearDown() = TsMainUiAudioChannel.cancel()

    @Test
    fun `restores Android audio only when MainUI is present and Audio Sink is enabled`() {
        assertTrue(TsMainUiAudioChannel.shouldRestore(mainUiPresent = true, audioSinkEnabled = true, handbackEnabled = true))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = true, audioSinkEnabled = false, handbackEnabled = true))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = false, audioSinkEnabled = true, handbackEnabled = true))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = false, audioSinkEnabled = false, handbackEnabled = true))
    }

    // #1379: the request moves some units off car Bluetooth, so a plain resume must send nothing by default.
    @Test
    fun `sends nothing unless the user turned the handback on`() {
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = true, audioSinkEnabled = true, handbackEnabled = false))
        assertFalse(TsMainUiAudioChannel.handbackEnabled)
    }

    // #1455: CLOSEMEDIA opens HOME on some MainUI builds, whatever its mode extra says.
    @Test
    fun `asks for work mode 0 through the service and never by broadcast`() {
        val mainUi = FakeMainUi(mode = 1)
        ask(mainUi)
        pump(3000) { mainUi.entered.isNotEmpty() }
        assertEquals(listOf(0), mainUi.entered.toList())
        assertTrue(shadowOf(app).broadcastIntents.isEmpty())
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `leaves MainUI alone when Android already has the speakers`() {
        val mainUi = FakeMainUi(mode = 0)
        ask(mainUi)
        pump(3000) { mainUi.reads >= 2 }
        assertEquals(2, mainUi.reads)
        assertTrue(mainUi.entered.isEmpty())
    }

    @Test
    fun `asks again when MainUI takes the speakers back while its screen closes, then unbinds`() {
        val mainUi = FakeMainUi(mode = 1)
        ask(mainUi)
        pump(3000) { mainUi.entered.size == 1 }
        mainUi.mode = 5
        pump(3000) { shadowOf(app).boundServiceConnections.isEmpty() }
        assertEquals(listOf(0, 0), mainUi.entered.toList())
        assertTrue(shadowOf(app).boundServiceConnections.isEmpty())
    }

    @Test
    fun `cancel drops the second check and unbinds`() {
        val mainUi = FakeMainUi(mode = 1)
        ask(mainUi)
        pump(3000) { mainUi.entered.size == 1 }
        TsMainUiAudioChannel.cancel()
        assertTrue(shadowOf(app).boundServiceConnections.isEmpty())
        mainUi.mode = 1
        pump(1300)
        assertEquals(listOf(0), mainUi.entered.toList())
    }

    @Test
    fun `a MainUI without these calls is logged and left alone`() {
        val mainUi = FakeMainUi(mode = 1, refuse = true)
        ask(mainUi)
        val logged = { AppLog.recentLogSnapshot().contains("MainUI refused the work mode call") }
        pump(3000, logged)
        assertTrue(logged())
        assertTrue(mainUi.entered.isEmpty())
    }
}
