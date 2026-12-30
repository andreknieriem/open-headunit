package com.andrerinas.openheadunit.connection.carkey.fyt

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.os.DeadObjectException
import android.os.Handler
import android.os.Looper
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.SUExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/** The real receiver against a fake com.syu.ms toolkit, on its real connection thread. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class CarFYTReceiverTest {

    private class FakeModule : RemoteModule.Stub() {
        val registered = CopyOnWriteArrayList<Int>()
        val unregistered = CopyOnWriteArrayList<Int>()
        @Volatile var deadOnUnregister = false
        val flags = ConcurrentHashMap<Int, Int>()
        @Volatile var onRegister: (Int) -> Unit = {}
        override fun cmd(cmdCode: Int, ints: IntArray?, floats: FloatArray?, strings: Array<String>?) {}
        override fun get(getCode: Int, ints: IntArray?, floats: FloatArray?, strings: Array<String>?): ModuleObject? = null
        override fun register(callback: ModuleCallback, updateCode: Int, update: Int) {
            registered.add(updateCode)
            flags[updateCode] = update
            onRegister(updateCode)
        }
        override fun unregister(callback: ModuleCallback, updateCode: Int) {
            unregistered.add(updateCode)
            if (deadOnUnregister) throw DeadObjectException("gone")
        }
    }

    private class FakeToolkit(val modules: Map<Int, FakeModule>) : RemoteToolkit.Stub() {
        override fun getRemoteModule(moduleCode: Int): RemoteModule? = modules[moduleCode]
        override fun isMapApplication(moduleCode: Int) = 0
        override fun notify(moduleCode: Int, notification: String?) {}
        override fun procName(moduleCode: Int) = ""
        override fun sendToSyuServiceAudioInfo(moduleCode: Int, ints: IntArray?, floats: FloatArray?, strings: Array<String>?) {}
    }

    private val application = RuntimeEnvironment.getApplication()
    private val main = FakeModule()
    private val receiver = CarFYTReceiver()

    private fun context(): Context {
        val app = mock(App::class.java)
        val component = mock(AppComponent::class.java)
        `when`(component.suExecutor).thenReturn(mock(SUExecutor::class.java))
        App::class.java.getDeclaredField("component\$delegate").apply { isAccessible = true }.set(app, lazyOf(component))
        return object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = app
        }
    }

    private fun connect(vararg modules: Pair<Int, FakeModule> = arrayOf(0 to main)) {
        shadowOf(application).setComponentNameAndServiceForBindService(
            ComponentName("com.syu.ms", "app.ToolkitService"), FakeToolkit(modules.toMap()))
        receiver.register(context())
    }

    private fun pump(ms: Long = 3000, until: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && !until()) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue("timed out", until())
    }

    private fun logged(text: String) = AppLog.recentLogSnapshot().contains(text)

    private fun logCount(text: String) = AppLog.recentLogSnapshot().split(text).size - 1

    @After fun tearDown() = receiver.unregister()

    @Test fun `a session end unregisters every code it registered`() {
        val bluetooth = FakeModule()
        val registrationDone = AtomicBoolean()
        // Code 9 is the last one. This post runs after the receiver has stored it.
        bluetooth.onRegister = { Handler(Looper.myLooper()!!).post { registrationDone.set(true) } }
        connect(0 to main, 2 to bluetooth)
        pump { registrationDone.get() }
        receiver.unregister()
        assertEquals(listOf(0, 1, 50, 133), main.registered.sorted())
        assertEquals(listOf(0, 1, 50, 133), main.unregistered.sorted())
        assertEquals(listOf(9), bluetooth.registered.toList())
        assertEquals(listOf(9), bluetooth.unregistered.toList())
    }

    @Test fun `a missing Bluetooth module keeps the key listener`() {
        // The log outlives each test, so an old line can end the wait too soon.
        val before = logCount("No FYT Bluetooth module")
        connect()
        pump { main.registered.contains(0) && logCount("No FYT Bluetooth module") == before + 1 }
        assertEquals(listOf(133, 1, 50, 0), main.registered.toList())
        assertEquals(mapOf(133 to 0, 1 to 0, 50 to 0, 0 to 1), main.flags.toMap())
        assertTrue(main.unregistered.isEmpty())
    }

    @Test fun `a session end during the registration leaves no listener`() {
        val bluetooth = FakeModule()
        main.onRegister = { code -> if (code == 1) receiver.unregister() }
        connect(0 to main, 2 to bluetooth)
        pump { main.unregistered.size == 2 }
        Thread.sleep(200)
        assertEquals(listOf(1, 133), main.registered.sorted())
        assertEquals(listOf(1, 133), main.unregistered.sorted())
        assertTrue(bluetooth.registered.isEmpty())
    }

    @Test fun `a service that dies during the registration does not crash`() {
        val bluetooth = FakeModule()
        main.onRegister = { code -> if (code != 133) throw DeadObjectException("gone") }
        connect(0 to main, 2 to bluetooth)
        pump { logged("FYT hold registration failed") }
        assertTrue(bluetooth.registered.isEmpty())
    }

    @Test fun `a dead binder does not stop the teardown`() {
        main.deadOnUnregister = true
        connect()
        pump { main.registered.contains(133) }
        receiver.unregister()
        assertEquals(1, shadowOf(application).unboundServiceConnections.size)
    }
}
