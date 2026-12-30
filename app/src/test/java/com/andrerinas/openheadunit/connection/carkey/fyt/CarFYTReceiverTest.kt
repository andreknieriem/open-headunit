package com.andrerinas.openheadunit.connection.carkey.fyt

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.os.DeadObjectException
import android.os.Looper
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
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
import java.util.concurrent.CopyOnWriteArrayList

/** The real receiver against a fake com.syu.ms toolkit, on its real connection thread. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class CarFYTReceiverTest {

    private class FakeModule : RemoteModule.Stub() {
        val registered = CopyOnWriteArrayList<Int>()
        val unregistered = CopyOnWriteArrayList<Int>()
        @Volatile var deadOnUnregister = false
        override fun cmd(cmdCode: Int, ints: IntArray?, floats: FloatArray?, strings: Array<String>?) {}
        override fun get(getCode: Int, ints: IntArray?, floats: FloatArray?, strings: Array<String>?): ModuleObject? = null
        override fun register(callback: ModuleCallback, updateCode: Int, update: Int) {
            registered.add(updateCode)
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

    @After fun tearDown() = receiver.unregister()

    @Test fun `a session end unregisters every code it registered`() {
        connect()
        pump { main.registered.contains(133) }
        receiver.unregister()
        assertEquals(main.registered.sorted(), main.unregistered.sorted())
    }

    @Test fun `a dead binder does not stop the teardown`() {
        main.deadOnUnregister = true
        connect()
        pump { main.registered.contains(133) }
        receiver.unregister()
        assertEquals(1, shadowOf(application).unboundServiceConnections.size)
    }
}
