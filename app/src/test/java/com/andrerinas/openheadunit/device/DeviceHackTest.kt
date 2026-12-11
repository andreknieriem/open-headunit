package com.andrerinas.openheadunit.device

import com.andrerinas.openheadunit.utils.AppLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class DeviceHackTest {
    @Test
    fun `suppression remains until all independent tokens are released`() {
        val changes = mutableListOf<Boolean>()
        val video = ProjectionVideoSuppression(changes::add)
        val camera = video.acquireSuppression("camera")
        val other = video.acquireSuppression("another workaround")
        camera.release()
        camera.release()
        assertTrue(video.suppressed.value)
        assertEquals(listOf(true), changes)
        other.release()
        assertFalse(video.suppressed.value)
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun `manager retains unchanged hacks and revokes only removed owner effects`() {
        val video = ProjectionVideoSuppression {}
        val manager = DeviceHackManager(video)
        val first = FakeHack("first")
        val second = FakeHack("second")
        val firstSpec = DeviceHackSpec(first.id) { first.video = it; first }
        val secondSpec = DeviceHackSpec(second.id) { second.video = it; second }
        manager.reconcile(listOf(firstSpec, secondSpec))
        first.video.acquireSuppression("first effect")
        second.video.acquireSuppression("second effect")
        manager.reconcile(listOf(secondSpec))
        assertEquals(1, first.stops)
        assertEquals(1, second.starts)
        assertTrue(video.suppressed.value)
        assertThrows(IllegalStateException::class.java) {
            first.video.acquireSuppression("late callback")
        }
        manager.stop()
        manager.stop()
        assertEquals(1, second.stops)
        assertFalse(video.suppressed.value)
    }

    @Test
    fun `configuration change replaces hack but unrelated refresh does not`() {
        val manager = DeviceHackManager(ProjectionVideoSuppression {})
        val old = FakeHack("workaround")
        val replacement = FakeHack("workaround")
        manager.reconcile(listOf(DeviceHackSpec(old.id, "one") { old }))
        manager.reconcile(listOf(DeviceHackSpec(old.id, "one") { error("Must not recreate") }))
        manager.reconcile(listOf(DeviceHackSpec(replacement.id, "two") { replacement }))
        assertEquals(1, old.starts)
        assertEquals(1, old.stops)
        assertEquals(1, replacement.starts)
        manager.stop()
    }

    @Test
    fun `non video hack needs no gear callback or video operations`() {
        val manager = DeviceHackManager(ProjectionVideoSuppression { error("Unexpected video effect") })
        val keys = FakeHack("hardware_keys")
        manager.reconcile(listOf(DeviceHackSpec(keys.id) { keys }))
        manager.stop()
        assertEquals(1, keys.starts)
        assertEquals(1, keys.stops)
    }

    @Test
    fun `failed startup releases owned effects and propagates failure`() {
        val video = ProjectionVideoSuppression {}
        val manager = DeviceHackManager(video)
        var stops = 0
        val spec = DeviceHackSpec("broken") { control ->
            object : DeviceHack {
                override val id = "broken"
                override fun start() {
                    control.acquireSuppression("partially started")
                    error("Startup failed")
                }
                override fun stop() { stops++ }
            }
        }
        assertThrows(IllegalStateException::class.java) { manager.reconcile(listOf(spec)) }
        assertFalse(video.suppressed.value)
        assertEquals(1, stops)
        manager.stop()
        assertEquals(1, stops)
    }

    @Test
    fun `projection hacks are created only in a live session and recreated on reconnect`() {
        val video = ProjectionVideoSuppression {}
        val events = mutableListOf<Pair<String, Boolean>>()
        val manager = DeviceHackManager(video) { id, started -> events.add(id to started) }
        val instances = mutableListOf<FakeHack>()
        val sessionSpec = DeviceHackSpec("camera", scope = DeviceHackScope.PROJECTION_SESSION) {
            FakeHack("camera").apply { this.video = it; instances.add(this) }
        }
        val serviceHack = FakeHack("service")
        val specs = listOf(sessionSpec, DeviceHackSpec(serviceHack.id) { serviceHack })

        manager.reconcile(specs, projectionActive = false)
        assertTrue(instances.isEmpty())
        assertEquals(1, serviceHack.starts)
        manager.reconcile(specs, projectionActive = true)
        val first = instances.single()
        first.video.acquireSuppression("reverse")
        manager.reconcile(specs, projectionActive = true)
        assertEquals(1, instances.size)
        assertEquals(1, first.starts)
        manager.reconcile(specs, projectionActive = false)
        assertEquals(1, first.stops)
        assertFalse(video.suppressed.value)
        assertEquals(0, serviceHack.stops)
        manager.reconcile(specs, projectionActive = true)
        assertEquals(2, instances.size)
        assertEquals(1, instances.last().starts)
        assertEquals(listOf(true, false, true), events.filter { it.first == "camera" }.map { it.second })
        manager.stop()
        assertEquals(1, instances.last().stops)
        assertEquals(1, serviceHack.stops)
    }

    @Test
    fun `enabling projection hack while idle waits for projection and disabling stops it`() {
        val manager = DeviceHackManager(ProjectionVideoSuppression {})
        val hack = FakeHack("camera")
        val spec = DeviceHackSpec(hack.id, scope = DeviceHackScope.PROJECTION_SESSION) { hack }
        manager.reconcile(emptyList(), projectionActive = false)
        manager.reconcile(listOf(spec), projectionActive = false)
        assertEquals(0, hack.starts)
        manager.reconcile(listOf(spec), projectionActive = true)
        assertEquals(1, hack.starts)
        manager.reconcile(emptyList(), projectionActive = true)
        assertEquals(1, hack.stops)
    }

    @Test
    fun `Adayo reverse off without preceding on does not change video state`() {
        val changes = mutableListOf<Boolean>()
        val video = ProjectionVideoSuppression(changes::add)
        val gears = FakeGears()
        val hack = AdayoReverseCameraHack(video, gears)
        hack.start()
        gears.emit(1)
        gears.emit(0)
        gears.emit(1)
        assertTrue(changes.isEmpty())
        assertFalse(video.suppressed.value)
        val other = video.acquireSuppression("another hack")
        gears.emit(1)
        assertEquals(listOf(true), changes)
        assertTrue(video.suppressed.value)
        other.release()
        hack.stop()
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun `Adayo handles repeated gear events stop and late callbacks`() {
        val changes = mutableListOf<Boolean>()
        val video = ProjectionVideoSuppression(changes::add)
        val gears = FakeGears()
        val hack = AdayoReverseCameraHack(video, gears)
        hack.start()
        hack.start()
        assertEquals(1, gears.starts)
        gears.emit(8)
        gears.emit(8)
        assertEquals(listOf(true), changes)
        gears.emit(1)
        assertFalse(video.suppressed.value)
        gears.emit(8)
        hack.stop()
        hack.stop()
        gears.emit(8)
        assertEquals(1, gears.stops)
        assertFalse(video.suppressed.value)
        assertEquals(listOf(true, false, true, false), changes)
    }

    private val t = 10_000L
    private var tengshiHold = ReverseCameraHold()
    private lateinit var reverse: FakeReverse
    private val replays = mutableListOf<Pair<ReverseCameraHold.Owed, String>>()
    private var inFront = false
    private val suppressChanges = mutableListOf<Boolean>()

    private fun tengshi(): TengshiReverseCameraHack {
        tengshiHold = ReverseCameraHold()
        reverse = FakeReverse()
        replays.clear()
        suppressChanges.clear()
        inFront = false
        tengshiHold.onRaiseOwed = { owed, cause -> replays.add(owed to cause) }
        tengshiHold.projectionInFront = { inFront }
        val video = ProjectionVideoSuppression(suppressChanges::add)
        return TengshiReverseCameraHack(video, reverse, tengshiHold) { t }.also { it.start() }
    }

    @Test
    fun `Tengshi holds while the first reading is pending`() {
        tengshi()
        assertTrue(tengshiHold.holds(t + 1999))
        reverse.emit(null, t + 500)
        assertTrue(tengshiHold.holds(t + 1000))
        tengshiHold.markOwed(false)
        reverse.emit(0, t + 800)
        assertFalse(tengshiHold.holds(t + 800))
        assertEquals(listOf(ReverseCameraHold.Owed.HOME to "reverse read 0"), replays)
    }

    @Test
    fun `Tengshi reads a silent MainUI as unknown after the pending limit`() {
        tengshi()
        tengshiHold.markOwed(true)
        reverse.emit(null, t + 1750)
        assertTrue(replays.isEmpty())
        reverse.emit(null, t + 2000)
        assertFalse(tengshiHold.holds(t + 2000))
        assertEquals(1, replays.size)
        assertEquals(ReverseCameraHold.Owed.PROJECTION, replays.single().first)
        reverse.emit(null, t + 2250)
        assertEquals(1, replays.size)
    }

    @Test
    fun `Tengshi reverse engages the hold and suppresses video while covered`() {
        tengshi()
        reverse.emit(1, t + 100)
        assertTrue(tengshiHold.holds(t + 100))
        assertEquals(listOf(true), suppressChanges)
    }

    @Test
    fun `Tengshi lets the projection show when it comes back in reverse`() {
        tengshi()
        reverse.emit(1, t + 100)
        inFront = true
        reverse.emit(1, t + 350)
        reverse.emit(1, t + 600)
        assertTrue(tengshiHold.holds(t + 600))
        assertEquals(listOf(true, false), suppressChanges)
    }

    private fun returnLines(block: (List<String>) -> Unit): List<String> {
        val lines = mutableListOf<String>()
        val previous = AppLog.LOGGER
        AppLog.LOGGER = object : AppLog.Logger {
            override fun println(priority: Int, tag: String, msg: String) {
                if ("came back while reverse" in msg) lines.add(msg)
            }
        }
        try { block(lines) } finally { AppLog.LOGGER = previous }
        return lines
    }

    @Test
    fun `Tengshi logs a return only after the projection left the front`() {
        tengshi()
        inFront = true
        val lines = returnLines { seen ->
            reverse.emit(1, t)
            assertTrue(seen.isEmpty())
            inFront = false
            reverse.emit(1, t + 250)
            inFront = true
            reverse.emit(1, t + 500)
            reverse.emit(1, t + 750)
        }
        assertEquals(1, lines.size)
    }

    @Test
    fun `Tengshi does not log a return when the projection never left the front`() {
        tengshi()
        inFront = true
        val lines = returnLines { _ ->
            for (at in 0L..750L step 250L) reverse.emit(1, t + at)
        }
        assertTrue(lines.isEmpty())
    }

    @Test
    fun `Tengshi logs each return within one reverse`() {
        tengshi()
        val lines = returnLines { _ ->
            reverse.emit(1, t)
            inFront = true
            reverse.emit(1, t + 250)
            inFront = false
            reverse.emit(1, t + 500)
            inFront = true
            reverse.emit(1, t + 750)
            reverse.emit(1, t + 900)
        }
        assertEquals(2, lines.size)
    }

    @Test
    fun `Tengshi asks for the stock screen once when the unit ends the camera in reverse`() {
        tengshi()
        reverse.emit(1, t)
        inFront = true
        reverse.emit(1, t + 250)
        assertEquals(1, reverse.stockAsks)
        inFront = false
        reverse.emit(1, t + 500)
        inFront = true
        reverse.emit(1, t + 750)
        assertEquals(1, reverse.stockAsks)
        reverse.emit(0, t + 1000)
        inFront = false
        reverse.emit(1, t + 2000)
        inFront = true
        reverse.emit(1, t + 2250)
        assertEquals(2, reverse.stockAsks)
    }

    @Test
    fun `Tengshi does not ask for the stock screen at the reverse edge`() {
        tengshi()
        inFront = true
        for (at in 0L..750L step 250L) reverse.emit(1, t + at)
        assertEquals(0, reverse.stockAsks)
    }

    @Test
    fun `Tengshi does not ask for the stock screen after a start of ours or the user's`() {
        tengshi()
        reverse.emit(1, t)
        tengshiHold.noteAutoRaise(t + 100)
        inFront = true
        reverse.emit(1, t + 250)
        assertEquals(0, reverse.stockAsks)
        reverse.emit(0, t + 500)
        inFront = false
        reverse.emit(1, t + 5000)
        tengshiHold.noteStart(t + 5100)
        inFront = true
        reverse.emit(1, t + 5250)
        assertEquals(0, reverse.stockAsks)
    }

    @Test
    fun `Tengshi owes the projection after it asks for the stock screen`() {
        tengshi()
        reverse.emit(1, t)
        inFront = true
        reverse.emit(1, t + 250)
        assertEquals(1, reverse.stockAsks)
        reverse.emit(0, t + 2000)
        reverse.emit(0, t + 3000)
        assertEquals(listOf(ReverseCameraHold.Owed.PROJECTION to "reverse read 0"), replays)
    }

    @Test
    fun `Tengshi asks for the stock screen only in work mode 12`() {
        assertTrue(TengshiReverseCameraHack.stockScreenAllowed(12, null))
        for (mode in listOf(0, 5, 6, null)) assertFalse(TengshiReverseCameraHack.stockScreenAllowed(mode, null))
        // 0 is allowed only when our sound switch put it in place of 12.
        assertTrue(TengshiReverseCameraHack.stockScreenAllowed(0, 12))
        assertFalse(TengshiReverseCameraHack.stockScreenAllowed(0, 1))
        for (mode in listOf(5, 6, null)) assertFalse(TengshiReverseCameraHack.stockScreenAllowed(mode, 12))
        assertTrue(TengshiReverseCameraHack.asksStockScreen(ReverseCameraHold.ReturnCause.UNIT, false))
        assertFalse(TengshiReverseCameraHack.asksStockScreen(ReverseCameraHold.ReturnCause.UNIT, true))
        assertFalse(TengshiReverseCameraHack.asksStockScreen(ReverseCameraHold.ReturnCause.OURS, false))
        assertFalse(TengshiReverseCameraHack.asksStockScreen(ReverseCameraHold.ReturnCause.USER, false))
    }

    @Test
    fun `Tengshi names who brought the projection back`() {
        val hold = ReverseCameraHold()
        assertEquals(ReverseCameraHold.ReturnCause.UNIT, hold.returnCause(t))
        hold.noteStart(t)
        assertEquals(ReverseCameraHold.ReturnCause.USER, hold.returnCause(t + 1000))
        hold.noteAutoRaise(t)
        assertEquals(ReverseCameraHold.ReturnCause.OURS, hold.returnCause(t + 1000))
        assertEquals(ReverseCameraHold.ReturnCause.UNIT, hold.returnCause(t + 2001))
    }

    @Test
    fun `Tengshi waits for reverse to settle before it lets go`() {
        tengshi()
        reverse.emit(1, t)
        reverse.emit(0, t + 250)
        assertTrue(tengshiHold.holds(t + 250 + 999))
        assertFalse(tengshiHold.holds(t + 250 + 1000))
    }

    @Test
    fun `Tengshi replays once, only what was held`() {
        tengshi()
        reverse.emit(1, t)
        reverse.emit(0, t + 250)
        reverse.emit(0, t + 1250)
        assertTrue(replays.isEmpty())
        reverse.emit(1, t + 2000)
        tengshiHold.markOwed(true)
        reverse.emit(0, t + 2250)
        reverse.emit(0, t + 3250)
        reverse.emit(0, t + 3500)
        assertEquals(listOf(ReverseCameraHold.Owed.PROJECTION to "reverse read 0"), replays)
    }

    @Test
    fun `Tengshi drops a stale reverse reading`() {
        tengshi()
        reverse.emit(1, t)
        assertTrue(tengshiHold.holds(t + 999))
        assertFalse(tengshiHold.holds(t + 1000))
    }

    @Test
    fun `Tengshi rides out a missed answer in reverse`() {
        tengshi()
        tengshiHold.markOwed(true)
        reverse.emit(1, t)
        reverse.emit(null, t + 250)
        assertTrue(tengshiHold.holds(t + 250))
        reverse.emit(1, t + 500)
        assertTrue(tengshiHold.holds(t + 500))
        assertEquals(listOf(true), suppressChanges)
        assertTrue(replays.isEmpty())
    }

    @Test
    fun `Tengshi reads a silent MainUI in reverse as unknown`() {
        tengshi()
        tengshiHold.markOwed(true)
        reverse.emit(1, t)
        for (at in 250L..750L step 250L) reverse.emit(null, t + at)
        assertTrue(tengshiHold.holds(t + 999))
        assertTrue(replays.isEmpty())
        reverse.emit(null, t + 1000)
        assertFalse(tengshiHold.holds(t + 1000))
        assertEquals(listOf(true, false), suppressChanges)
        assertEquals(listOf(ReverseCameraHold.Owed.PROJECTION to "MainUI silent for 1 s"), replays)
    }

    @Test
    fun `Tengshi picks what to bring back`() {
        val replay = ReverseCameraHold.Companion::replayFor
        assertEquals(ReverseCameraHold.Owed.PROJECTION, replay(ReverseCameraHold.Owed.HOME, true, false))
        assertEquals(ReverseCameraHold.Owed.PROJECTION, replay(ReverseCameraHold.Owed.PROJECTION, true, false))
        assertEquals(ReverseCameraHold.Owed.NONE, replay(ReverseCameraHold.Owed.PROJECTION, true, true))
        assertEquals(ReverseCameraHold.Owed.HOME, replay(ReverseCameraHold.Owed.HOME, false, false))
        assertEquals(ReverseCameraHold.Owed.NONE, replay(ReverseCameraHold.Owed.PROJECTION, false, false))
    }

    @Test
    fun `Tengshi brings back a held Bluetooth start as one`() {
        val hold = ReverseCameraHold()
        hold.markOwed(false, bluetooth = true)
        assertEquals(ReverseCameraHold.Owed.BLUETOOTH_HOME, hold.owed)
        hold.markOwed(false)
        assertEquals(ReverseCameraHold.Owed.BLUETOOTH_HOME, hold.owed)
        hold.markOwed(true)
        assertEquals(ReverseCameraHold.Owed.PROJECTION, hold.owed)
        val fresh = ReverseCameraHold()
        fresh.markOwed(false)
        fresh.markOwed(false, bluetooth = true)
        assertEquals(ReverseCameraHold.Owed.BLUETOOTH_HOME, fresh.owed)
        val replay = ReverseCameraHold.Companion::replayFor
        val home = ReverseCameraHold.Owed.BLUETOOTH_HOME
        assertEquals(home, replay(home, false, false))
        assertEquals(ReverseCameraHold.Owed.PROJECTION, replay(home, true, false))
        assertEquals(ReverseCameraHold.Owed.NONE, replay(home, true, true))
    }

    @Test
    fun `Tengshi keeps a raise held before it started`() {
        val hold = ReverseCameraHold()
        hold.markOwed(false)
        hold.arm(t)
        assertEquals(ReverseCameraHold.Owed.HOME, hold.owed)
    }

    @Test
    fun `Tengshi drops a raise held long before it started`() {
        val late = ReverseCameraHold()
        assertTrue(late.heldBeforeArm(true, t))
        late.markOwed(false)
        late.arm(t + 3_600_000)
        assertEquals(ReverseCameraHold.Owed.NONE, late.owed)
        val inTime = ReverseCameraHold()
        assertTrue(inTime.heldBeforeArm(true, t))
        inTime.markOwed(false)
        inTime.arm(t + 4_999)
        assertEquals(ReverseCameraHold.Owed.HOME, inTime.owed)
        val renewed = ReverseCameraHold()
        assertTrue(renewed.heldBeforeArm(true, t))
        assertTrue(renewed.heldBeforeArm(true, t + 4_000))
        renewed.markOwed(false)
        renewed.arm(t + 6_000)
        assertEquals(ReverseCameraHold.Owed.HOME, renewed.owed)
    }

    @Test
    fun `Tengshi holds before it arms only for a short while`() {
        val hold = ReverseCameraHold()
        assertTrue(hold.heldBeforeArm(true, t))
        assertTrue(hold.heldBeforeArm(true, t + 4999))
        assertFalse(hold.heldBeforeArm(true, t + 5000))
        assertFalse(hold.heldBeforeArm(true, t + 5001))
        assertFalse(hold.heldBeforeArm(false, t))
        hold.arm(t + 6000)
        hold.disarm()
        assertTrue(hold.heldBeforeArm(true, t + 7000))
        assertTrue(hold.heldBeforeArm(true, t + 11999))
        assertFalse(hold.heldBeforeArm(true, t + 12000))
    }

    @Test
    fun `Tengshi whose source fails to start does not hold raises for long`() {
        val hold = ReverseCameraHold()
        val manager = DeviceHackManager(ProjectionVideoSuppression {})
        val spec = DeviceHackSpec(TengshiReverseCameraHack.ID) { video ->
            TengshiReverseCameraHack(video, object : TengshiReverseSource {
                override fun start(onReading: (Int?, Long) -> Unit) = throw IllegalStateException("no bind")
                override fun stop() {}
                override fun askStockScreen() {}
            }, hold) { t }
        }
        assertThrows(IllegalStateException::class.java) { manager.reconcile(listOf(spec)) }
        assertFalse(hold.armed)
        assertTrue(hold.heldBeforeArm(true, t))
        assertFalse(hold.heldBeforeArm(true, t + 5000))
    }

    @Test
    fun `Tengshi stop clears the hold and ignores late readings`() {
        val hack = tengshi()
        tengshiHold.markOwed(true)
        reverse.emit(1, t)
        hack.stop()
        assertFalse(tengshiHold.armed)
        assertEquals(ReverseCameraHold.Owed.NONE, tengshiHold.owed)
        assertEquals(listOf(true, false), suppressChanges)
        reverse.emit(1, t + 100)
        reverse.emit(0, t + 200)
        hack.stop()
        assertFalse(tengshiHold.armed)
        assertTrue(replays.isEmpty())
        assertEquals(listOf(true, false), suppressChanges)
        assertThrows(IllegalStateException::class.java) { hack.start() }
        // A successor arms the shared hold while the old hack still gets readings: a full
        // departure and return must change nothing.
        tengshiHold.arm(t + 300)
        reverse.emit(1, t + 400)
        inFront = true
        reverse.emit(1, t + 500)
        assertEquals(0, reverse.stockAsks)
        assertNull(tengshiHold.lastValue)
        assertEquals(listOf(true, false), suppressChanges)
        assertTrue(replays.isEmpty())
    }

    private class FakeReverse : TengshiReverseSource {
        private var listener: ((Int?, Long) -> Unit)? = null
        override fun start(onReading: (Int?, Long) -> Unit) { listener = onReading }
        override fun stop() {}
        var stockAsks = 0
        override fun askStockScreen() { stockAsks++ }
        fun emit(value: Int?, at: Long) = listener!!(value, at)
    }

    private class FakeHack(override val id: String) : DeviceHack {
        var starts = 0
        var stops = 0
        lateinit var video: ProjectionVideoControl
        override fun start() { starts++ }
        override fun stop() { stops++ }
    }

    private class FakeGears : AdayoGearSource {
        var starts = 0
        var stops = 0
        private lateinit var listener: (Int) -> Unit
        override fun start(onGear: (Int) -> Unit) { starts++; listener = onGear }
        override fun stop() { stops++ }
        fun emit(gear: Int) = listener(gear)
    }
}
