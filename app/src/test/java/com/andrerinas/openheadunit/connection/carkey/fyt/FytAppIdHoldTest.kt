package com.andrerinas.openheadunit.connection.carkey.fyt

import android.os.Handler
import android.os.Looper
import com.andrerinas.openheadunit.connection.carkey.ProjectionFront
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The runner on the Robolectric clock. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class FytAppIdHoldTest {

    private var appId = 2
    private var dead = false
    private val events = mutableListOf<String>()
    private lateinit var hold: FytAppIdHold
    private val front = ProjectionFront { callEnd ->
        events.add(if (callEnd) "reclaim" else "power-on reclaim")
        hold.onReclaimRan()
    }

    private fun newHold() = FytAppIdHold(Handler(Looper.getMainLooper()), { appId }) {
        events.add("send")
        if (dead) throw IllegalStateException("dead")
    }.also { hold = it }

    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun inFront() {
        newHold().onConnected()
        hold.onFront(front)
        idle()
    }

    private fun callAndEnd(endId: Int) {
        appId = 2
        hold.onCallState(5)
        idle()
        appId = endId
        hold.onCallState(2)
        idle()
    }

    @Test fun `a call end runs the reclaim, then sends one request a second later`() {
        inFront()
        callAndEnd(0)
        assertEquals(listOf("reclaim"), events)
        idle(999)
        assertEquals(listOf("reclaim"), events)
        idle(1)
        assertEquals(listOf("reclaim", "send"), events)
        appId = FytAppIdHoldPolicy.OUR_ID
        idle(2000)
        assertEquals(listOf("reclaim", "send"), events)
    }

    @Test fun `a power-on reclaim is not reported as a call end`() {
        appId = 0
        inFront()
        hold.onReclaimRan()
        hold.onPowerOn()
        idle()
        assertEquals(listOf("power-on reclaim"), events)
        callAndEnd(0)
        assertEquals(listOf("power-on reclaim", "reclaim"), events)
    }

    @Test fun `a request that throws does not stop the next call end reclaim`() {
        dead = true
        inFront()
        callAndEnd(0)
        idle(3000)
        assertTrue(events.contains("send"))
        events.clear()
        callAndEnd(0)
        assertEquals(listOf("reclaim"), events)
    }

    @Test fun `leaving the front cancels a waiting request`() {
        inFront()
        callAndEnd(0)
        idle(500)
        hold.onFront(null)
        idle(3000)
        assertEquals(listOf("reclaim"), events)
    }

    @Test fun `a new session keeps what the visit knows`() {
        inFront()
        appId = FytAppIdHoldPolicy.OUR_ID
        hold.onAppId(appId)
        idle()
        appId = 1
        newHold().onFront(front)
        hold.onConnected()
        idle()
        callAndEnd(1)
        idle(3000)
        assertEquals(emptyList<String>(), events)
    }
}
