package com.andrerinas.openheadunit.aap

import android.app.Application
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class EmbeddedProjectionHostServiceTest {
    private val controller = Robolectric.buildService(EmbeddedProjectionHostService::class.java).create()
    private val service = controller.get()

    @After fun tearDown() {
        controller.destroy()
        assertFalse(EmbeddedProjectionHostService.isBound)
    }

    @Test fun independentBindingsReleaseOnlyAfterTheLastClientLeaves() {
        val first = Intent("first")
        val second = Intent("second")
        service.onBind(first)
        service.onBind(second)
        service.onUnbind(Intent(first))
        assertTrue(EmbeddedProjectionHostService.isBound)
        service.onUnbind(Intent(second))
        assertFalse(EmbeddedProjectionHostService.isBound)
    }

    @Test fun rebindRestoresOwnershipAndDestructionClearsIt() {
        val intent = Intent()
        service.onBind(intent)
        assertTrue(service.onUnbind(intent))
        assertFalse(EmbeddedProjectionHostService.isBound)
        service.onRebind(intent)
        assertTrue(EmbeddedProjectionHostService.isBound)
    }
}
