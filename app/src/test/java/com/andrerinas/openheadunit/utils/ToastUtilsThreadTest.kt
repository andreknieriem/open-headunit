package com.andrerinas.openheadunit.utils

import android.app.Application
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 33])
class ToastUtilsThreadTest {

    @Test fun `a toast from a worker thread shows and does not crash`() {
        val context = RuntimeEnvironment.getApplication()
        var thrown: Throwable? = null
        val worker = Thread {
            try {
                ToastUtils.showToast(context, "text", force = true)
                ToastUtils.showToast(context, android.R.string.ok, force = true)
            } catch (t: Throwable) {
                thrown = t
            }
        }
        worker.start()
        worker.join()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(thrown)
        assertEquals(2, ShadowToast.shownToastCount())
        assertEquals(context.getString(android.R.string.ok), ShadowToast.getTextOfLatestToast())
    }
}
