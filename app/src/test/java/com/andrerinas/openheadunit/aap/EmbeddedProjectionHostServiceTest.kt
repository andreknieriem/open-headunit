package com.andrerinas.openheadunit.aap

import android.app.Application
import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.view.Display
import android.view.WindowManager
import com.andrerinas.openheadunit.main.MainActivity
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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

    @Test fun claimFinishesOnlyTheExistingStandalonePhoneWindowsOnThePrimaryDisplay() {
        val main = window<MainActivity>(Display.DEFAULT_DISPLAY)
        val fullscreen = window<AapProjectionActivity>(Display.DEFAULT_DISPLAY)
        val secondary = window<AapProjectionActivity>(5)
        val embedded = window<EmbeddedProjectionActivity>(Display.DEFAULT_DISPLAY)
        val unrelated = window<Activity>(Display.DEFAULT_DISPLAY)
        val destroyed = window<MainActivity>(Display.DEFAULT_DISPLAY)
        val shortcutAfterClaim = window<MainActivity>(Display.DEFAULT_DISPLAY)
        val before = listOf(main, fullscreen, secondary, embedded, unrelated, destroyed)
        try {
            before.forEach(EmbeddedProjectionHostService::onWindowCreated)
            EmbeddedProjectionHostService.onWindowDestroyed(destroyed)
            service.onBind(Intent())
            before.forEach { verify(it, never()).finish() }
            val claim = Intent(EmbeddedProjectionHostService.ACTION_CLAIM_EMBEDDED_WINDOW)
            val host = Messenger(service.onBind(claim))
            val answers = mutableListOf<Int>()
            val reply = Messenger(Handler(Looper.getMainLooper()) {
                assertEquals(1, it.what)
                answers.add(it.arg1)
                true
            })
            fun request() {
                host.send(Message.obtain(null, 1).apply { replyTo = reply })
                shadowOf(Looper.getMainLooper()).idle()
            }
            before.forEach { verify(it, never()).finish() }
            request()
            verify(main).finish()
            verify(fullscreen).finish()
            for (window in listOf(secondary, embedded, unrelated, destroyed)) verify(window, never()).finish()
            assertTrue(answers.isEmpty())
            EmbeddedProjectionHostService.onWindowDestroyed(fullscreen)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(answers.isEmpty())
            EmbeddedProjectionHostService.onWindowCreated(shortcutAfterClaim)
            EmbeddedProjectionHostService.onWindowDestroyed(main)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(1), answers)
            verify(shortcutAfterClaim, never()).finish()
            request()
            verify(shortcutAfterClaim).finish()
            service.onUnbind(claim)
            EmbeddedProjectionHostService.onWindowDestroyed(shortcutAfterClaim)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(1), answers)
            request() // stale messenger after tab exit
            assertEquals(listOf(1), answers)
            service.onRebind(claim)
            request()
            assertEquals(listOf(1, 0), answers)
        } finally {
            (before + shortcutAfterClaim).forEach(EmbeddedProjectionHostService::onWindowDestroyed)
        }
    }

    @Suppress("DEPRECATION")
    private inline fun <reified T : Activity> window(displayId: Int): T {
        val activity = mock<T>()
        val manager = mock<WindowManager>()
        val display = mock<Display>()
        whenever(activity.windowManager).thenReturn(manager)
        whenever(manager.defaultDisplay).thenReturn(display)
        whenever(display.displayId).thenReturn(displayId)
        return activity
    }
}
