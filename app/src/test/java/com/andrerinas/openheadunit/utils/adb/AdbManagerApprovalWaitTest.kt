package com.andrerinas.openheadunit.utils.adb

import android.app.Application
import android.content.Context
import com.andrerinas.openheadunit.utils.OemAppManager
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.WifiStackRecovery
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class AdbManagerApprovalWaitTest {

    /** A peer that never approves, so the call lasts as long as the wait it was given. */
    @Test fun `the approval wait reaches the connection`() {
        ServerSocket(0).use { listener ->
            val hold = CountDownLatch(1)
            thread(isDaemon = true) { listener.accept().use { hold.await(20, TimeUnit.SECONDS) } }
            val from = System.nanoTime()
            val (code, _) = runBlocking {
                AdbManager.exec(RuntimeEnvironment.getApplication(), "echo ok", listener.localPort, approvalMs = 300)
            }
            val tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from)
            hold.countDown()
            assertEquals(-1, code)
            assertTrue("took $tookMs ms", tookMs in 300 until 7_000)
        }
    }

    /** The unit as a setup check sees it: no root, a local ADB that answers when the test says so. */
    private class FakeUnit : WifiStackRecovery.Probe() {
        val store = Settings(RuntimeEnvironment.getApplication())
        val answer = CompletableDeferred<Pair<Int, String>>()
        val waits = mutableListOf<Long>()
        override fun settings(context: Context) = store
        override suspend fun root() = false
        override suspend fun backend() = OemAppManager.ExecutionBackend.ADB
        override val adb: suspend (Context, String, Int, Long) -> Pair<Int, String> = { _, _, _, waitMs ->
            waits += waitMs
            answer.await()
        }
    }

    private val unit = FakeUnit()
    private val dispatcher = StandardTestDispatcher()
    private val screen = TestScope(dispatcher)
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() = WifiStackRecovery.resetForTest(unit, dispatcher)

    @After fun tearDown() = WifiStackRecovery.resetForTest()

    @Test fun `the setup check gives the user 30 s to answer`() {
        unit.answer.complete(0 to "ok")
        val check = screen.async { WifiStackRecovery.proveRoute(context) }
        screen.testScheduler.advanceUntilIdle()
        assertEquals(listOf(30_000L), unit.waits)
        assertEquals(OemAppManager.ExecutionBackend.ADB, check.getCompleted())
    }

    @Test fun `a second check joins the one that waits`() {
        val first = screen.async { WifiStackRecovery.proveRoute(context) }
        val second = screen.async { WifiStackRecovery.proveRoute(context) }
        screen.testScheduler.runCurrent()
        assertEquals(1, unit.waits.size)
        unit.answer.complete(0 to "ok")
        screen.testScheduler.advanceUntilIdle()
        assertEquals(OemAppManager.ExecutionBackend.ADB, first.getCompleted())
        assertEquals(OemAppManager.ExecutionBackend.ADB, second.getCompleted())
        screen.launch { WifiStackRecovery.proveRoute(context) }
        screen.testScheduler.advanceUntilIdle()
        assertEquals("a later tap checks again", 2, unit.waits.size)
    }

    @Test fun `a late Allow is stored after the screen is gone`() {
        val view = screen.launch { WifiStackRecovery.proveRoute(context) }
        screen.testScheduler.runCurrent()
        view.cancel()
        unit.answer.complete(0 to "ok")
        screen.testScheduler.advanceUntilIdle()
        assertTrue(unit.store.wifiRestartAdbVerified)
    }
}
