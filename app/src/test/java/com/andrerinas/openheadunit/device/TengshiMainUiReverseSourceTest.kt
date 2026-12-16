package com.andrerinas.openheadunit.device

import android.content.ComponentName
import android.os.Binder
import android.os.DeadObjectException
import android.os.Looper
import android.os.Parcel
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.TsMainUiAudioChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The real source against a fake MainUI binder, on real threads. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TengshiMainUiReverseSourceTest {

    private val mainUiName = ComponentName("com.ts.MainUI", "com.ts.main.common.MainUI")

    private class FakeMainUi(private val dead: Boolean = false, @Volatile var mode: Int = 12) : Binder() {
        val entered36 = CountDownLatch(1)
        val release36 = CountDownLatch(1)
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (dead && code == 8) throw DeadObjectException("gone")
            when (code) {
                1 -> { data.enforceInterface("com.ts.main.common.ITsCommon"); mode = data.readInt(); reply!!.writeNoException() }
                8 -> { reply!!.writeNoException(); reply.writeInt(1) }
                10 -> { reply!!.writeNoException(); reply.writeInt(mode) }
                36 -> {
                    entered36.countDown()
                    release36.await(3, TimeUnit.SECONDS)
                    reply!!.writeNoException()
                }
                else -> return false
            }
            return true
        }
    }

    private fun pump(ms: Long, until: () -> Boolean = { false }) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !until()) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test fun `a stock screen ask that hangs does not stop the reverse readings`() {
        val app = RuntimeEnvironment.getApplication()
        val mainUi = FakeMainUi()
        shadowOf(app).setComponentNameAndServiceForBindService(mainUiName, mainUi)
        val readings = Collections.synchronizedList(mutableListOf<Int?>())
        val source = TengshiMainUiReverseSource(app)
        try {
            source.start { value, _ -> readings.add(value) }
            pump(3000) { readings.contains(1) }
            assertTrue(readings.contains(1))
            source.askStockScreen()
            assertTrue(mainUi.entered36.await(2, TimeUnit.SECONDS))
            readings.clear()
            pump(1200)
            val during = readings.toList()
            assertTrue("readings while the ask hangs: $during", during.size >= 3 && during.all { it == 1 })
            mainUi.release36.countDown()
            val logged = { AppLog.recentLogSnapshot().contains("stock screen asked (work mode 12)") }
            pump(2000, logged)
            assertTrue(logged())
        } finally {
            mainUi.release36.countDown()
            source.stop()
        }
    }

    // The sound switch moves MainUI from 12 to 0 as the projection returns, before the ask reads the mode.
    @Test fun `the sound switch does not stop the stock screen ask`() {
        val app = RuntimeEnvironment.getApplication()
        val mainUi = FakeMainUi()
        mainUi.release36.countDown()
        shadowOf(app).setComponentNameAndServiceForBindService(mainUiName, mainUi)
        val readings = Collections.synchronizedList(mutableListOf<Int?>())
        val source = TengshiMainUiReverseSource(app)
        try {
            source.start { value, _ -> readings.add(value) }
            pump(3000) { readings.contains(1) }
            TsMainUiAudioChannel.request(app, "test")
            pump(3000) { mainUi.mode == 0 }
            assertEquals(0, mainUi.mode)
            source.askStockScreen()
            assertTrue(mainUi.entered36.await(2, TimeUnit.SECONDS))
        } finally {
            TsMainUiAudioChannel.cancel()
            source.stop()
        }
    }

    @Test fun `a dead MainUI fails the probe with its exception name`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).setComponentNameAndServiceForBindService(mainUiName, FakeMainUi(dead = true))
        var result: Boolean? = null
        val probe = Thread { result = TengshiMainUiReverseSource.canReach(app) }
        probe.start()
        pump(5000) { result != null }
        probe.join(1000)
        assertFalse(result ?: true)
        assertTrue(AppLog.recentLogSnapshot().contains("TengshiMainUi: probe failed (DeadObjectException: "))
    }
}
