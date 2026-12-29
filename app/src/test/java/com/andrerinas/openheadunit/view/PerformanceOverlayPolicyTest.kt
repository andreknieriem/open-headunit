package com.andrerinas.openheadunit.view

import com.andrerinas.openheadunit.aap.InboundRateMonitor
import com.andrerinas.openheadunit.aap.protocol.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.andrerinas.openheadunit.utils.SettingsBackupManager
import org.junit.Test

class PerformanceOverlayPolicyTest {

    @Test
    fun `app cpu is a share of the whole device, not of one core`() {
        // Two threads busy for a 1000 ms window on a quad core is half the device.
        assertEquals(50, PerformanceOverlayPolicy.appCpuPercent(2000L, 1000L, 4))
        assertEquals(25, PerformanceOverlayPolicy.appCpuPercent(1000L, 1000L, 4))
        assertEquals(100, PerformanceOverlayPolicy.appCpuPercent(4000L, 1000L, 4))
    }

    @Test
    fun `app cpu is clamped when the core count is under-reported`() {
        // A unit that hotplugs cores offline answers fewer than were actually busy.
        assertEquals(100, PerformanceOverlayPolicy.appCpuPercent(2000L, 1000L, 1))
    }

    @Test
    fun `app cpu guards a zero or negative delta`() {
        assertEquals(0, PerformanceOverlayPolicy.appCpuPercent(0L, 0L, 4))
        assertEquals(0, PerformanceOverlayPolicy.appCpuPercent(-500L, 1000L, 4))
        assertEquals(100, PerformanceOverlayPolicy.appCpuPercent(1000L, -1L, 1))
    }

    @Test
    fun `total cpu is the busy share of the aggregate line`() {
        assertEquals(0, PerformanceOverlayPolicy.totalCpuPercent(1000L, 1000L))
        assertEquals(100, PerformanceOverlayPolicy.totalCpuPercent(1000L, 0L))
        assertEquals(40, PerformanceOverlayPolicy.totalCpuPercent(1000L, 600L))
    }

    @Test
    fun `temperature takes the hottest zone and scales milli-degrees`() {
        assertEquals(67, PerformanceOverlayPolicy.temperatureC(listOf(65940, 67210)))
        assertEquals(67, PerformanceOverlayPolicy.temperatureC(listOf(67)))
    }

    @Test
    fun `temperature drops a zone outside the sanity range`() {
        assertEquals(67, PerformanceOverlayPolicy.temperatureC(listOf(67210, 200000, 5)))
        assertNull(PerformanceOverlayPolicy.temperatureC(listOf(200000)))
    }

    @Test
    fun `temperature is null only when no zone answered`() {
        assertNull(PerformanceOverlayPolicy.temperatureC(emptyList()))
        assertNull(PerformanceOverlayPolicy.temperatureC(listOf(null, null)))
    }

    @Test
    fun `an unreadable zone does not discard the zones that answered`() {
        // D-HU's measured shape: 17 zones read, osctsen and outtsen answer EINVAL.
        val zones = List(17) { 60000 + it * 500 } + listOf(null, null)
        assertEquals(68, PerformanceOverlayPolicy.temperatureC(zones))
    }

    @Test
    fun `battery charge, current and voltage zones are not temperatures`() {
        val zones = listOf("pm6150-ibat-lvl0" to 500, "soc" to 100, "cpu-0-0-usr" to 45000)
        assertEquals(45, PerformanceOverlayPolicy.temperatureC(
            zones.filter { PerformanceOverlayPolicy.isTemperatureZone(it.first) }.map { it.second }
        ))
        listOf("soc", "pm6150-ibat-lvl1", "pm6150-vbat-lvl0", "PM6150L-BCL-lvl0").forEach {
            assertFalse(it, PerformanceOverlayPolicy.isTemperatureZone(it))
        }
        listOf("soc-thmzone", "soc_max", null).forEach {
            assertTrue("$it", PerformanceOverlayPolicy.isTemperatureZone(it))
        }
    }

    @Test
    fun `a throttle limit or a battery placeholder does not hide the hottest core`() {
        // Read on two units: the lmh zones hold 75 C at idle and at full load, the battery zone 65 C.
        val zones = listOf(
            "cpu-1-2-usr" to 47400, "lmh-dcvs-00" to 75000, "lmh-dcvs-01" to 75000, "battery" to 65000
        )
        assertEquals(47, PerformanceOverlayPolicy.temperatureC(
            zones.filter { PerformanceOverlayPolicy.isTemperatureZone(it.first) }.map { it.second }
        ))
    }

    @Test
    fun `temperature scales a zone in tenths of a degree`() {
        assertEquals(42, PerformanceOverlayPolicy.temperatureC(listOf(425)))
        assertEquals(12, PerformanceOverlayPolicy.temperatureC(listOf(126)))
        assertEquals(125, PerformanceOverlayPolicy.temperatureC(listOf(1250)))
        assertEquals(125, PerformanceOverlayPolicy.temperatureC(listOf(125)))
        assertNull(PerformanceOverlayPolicy.temperatureC(listOf(1251)))
    }

    @Test
    fun `one milli-degree zone near freezing is not read as tenths`() {
        assertEquals(14, PerformanceOverlayPolicy.temperatureC(listOf(1200, 14000, 11000)))
        assertEquals(14, PerformanceOverlayPolicy.temperatureC(listOf(900, 14000)))
        assertEquals(14, PerformanceOverlayPolicy.temperatureC(listOf(1200, -5000, 14000, null)))
        assertEquals(42, PerformanceOverlayPolicy.temperatureC(listOf(425, 380)))
        // An error value is no milli-degree reading, so it does not end the tenths.
        listOf(-2740, -32768, 200000).forEach { assertEquals(42, PerformanceOverlayPolicy.temperatureC(listOf(425, 380, it))) }
    }

    @Test
    fun `a source closes only after three refused reads in a row`() {
        val count = RefusalCount()
        fun read(refused: Boolean): Boolean {
            count.read(refused)
            return count.closed
        }
        assertFalse(count.closed)
        assertFalse(read(true))
        assertFalse(read(true))
        assertFalse(read(false))
        assertFalse(read(true))
        assertFalse(read(true))
        assertTrue(read(true))
    }

    private val all = PerformanceOverlayField.values().toSet()
    private val legacy = setOf(
        PerformanceOverlayField.FPS, PerformanceOverlayField.CPU,
        PerformanceOverlayField.TEMP, PerformanceOverlayField.FRAME
    )

    private fun text(fields: Set<PerformanceOverlayField>) =
        PerformanceOverlayPolicy.format(fields, 60, 12, 40, null, 45, 16L)

    @Test
    fun `all four lines print the text the overlay printed before`() {
        assertEquals("FPS: 60\nCPU: app 12% / sys 40%\nTemp: 45C\nFrame: 16ms", text(legacy))
    }

    @Test
    fun `fps alone is one line with no newline`() {
        assertEquals("FPS: 60", text(setOf(PerformanceOverlayField.FPS)))
    }

    @Test
    fun `each field alone prints only its own line`() {
        assertEquals("FPS: 60", text(setOf(PerformanceOverlayField.FPS)))
        assertEquals("CPU: app 12% / sys 40%", text(setOf(PerformanceOverlayField.CPU)))
        assertEquals("Temp: 45C", text(setOf(PerformanceOverlayField.TEMP)))
        assertEquals("Frame: 16ms", text(setOf(PerformanceOverlayField.FRAME)))
    }

    @Test
    fun `lines keep the order fps cpu temp frame`() {
        val set = setOf(PerformanceOverlayField.FRAME, PerformanceOverlayField.FPS)
        assertEquals("FPS: 60\nFrame: 16ms", text(set))
    }

    @Test
    fun `lines follow a stored order`() {
        val order = PerformanceOverlayPolicy.normalizeOrder("WIFI,FPS")
        val set = setOf(PerformanceOverlayField.FPS, PerformanceOverlayField.WIFI)
        assertEquals("RSSI: --\nFPS: 60",
            PerformanceOverlayPolicy.format(set, 60, null, null, null, null, null, order = order))
    }

    @Test
    fun `no field prints nothing`() {
        assertEquals("", text(emptySet()))
        assertTrue(PerformanceOverlayPolicy.isEmpty(emptySet()))
    }

    @Test
    fun `an unreadable value prints dashes`() {
        assertEquals(
            "FPS: --\nCPU: app -- / sys --\nTemp: --\nFrame: --\nBatt: --\nMem: --\nRSSI: --\nLink: --",
            PerformanceOverlayPolicy.format(all, null, null, null, null, null, null)
        )
    }

    @Test
    fun `system cpu falls back to the load average`() {
        assertEquals(
            "CPU: app 12% / sys 1.50 load",
            PerformanceOverlayPolicy.format(
                setOf(PerformanceOverlayField.CPU), null, 12, null, 1.5, null, null
            )
        )
    }

    @Test
    fun `temperature names the battery only when the sensors gave nothing`() {
        fun temp(sensor: Int?, battery: Int?) = PerformanceOverlayPolicy.format(
            setOf(PerformanceOverlayField.TEMP), null, null, null, null, sensor, null, batteryTempC = battery
        )
        assertEquals("Temp: 45C", temp(45, 34))
        assertEquals("Temp: 34C batt", temp(null, 34))
        assertEquals("Temp: --", temp(null, null))
    }

    @Test
    fun `battery temperature is read in tenths and rejects placeholders`() {
        assertEquals(34, PerformanceOverlayPolicy.batteryTemperatureC(345))
        assertEquals(-30, PerformanceOverlayPolicy.batteryTemperatureC(-300))
        assertEquals(100, PerformanceOverlayPolicy.batteryTemperatureC(1000))
        listOf(null, 0, -301, 1001, Int.MIN_VALUE).forEach {
            assertNull("$it", PerformanceOverlayPolicy.batteryTemperatureC(it))
        }
    }

    @Test
    fun `the zone scan stops only when nothing can be read`() {
        assertTrue(PerformanceOverlayPolicy.stopThermalScan(listed = false, reads = 0, refused = 0))
        assertTrue(PerformanceOverlayPolicy.stopThermalScan(listed = true, reads = 3, refused = 3))
        assertFalse(PerformanceOverlayPolicy.stopThermalScan(listed = true, reads = 19, refused = 18))
        // One zone that opens and then answers EINVAL is not a refusal.
        assertFalse(PerformanceOverlayPolicy.stopThermalScan(listed = true, reads = 1, refused = 0))
        assertFalse(PerformanceOverlayPolicy.stopThermalScan(listed = true, reads = 0, refused = 0))
    }

    @Test
    fun `the field set round-trips through its stored int`() {
        for (bits in 0..255) {
            val fields = PerformanceOverlayPolicy.fromBits(bits)
            assertEquals(bits, PerformanceOverlayPolicy.toBits(fields))
            assertEquals(fields, PerformanceOverlayPolicy.fromBits(PerformanceOverlayPolicy.toBits(fields)))
        }
    }

    @Test
    fun `the stored default is the original four lines`() {
        assertEquals(legacy, PerformanceOverlayPolicy.fromBits(PerformanceOverlayPolicy.DEFAULT_BITS))
        assertFalse(PerformanceOverlayField.BITRATE in PerformanceOverlayPolicy.fromBits(0b1111))
    }

    @Test
    fun `unknown bits are ignored`() {
        assertEquals(all, PerformanceOverlayPolicy.fromBits(0x1FF))
    }

    @Test
    fun `sampling names only the sources a line needs`() {
        assertEquals(emptySet<PerformanceOverlaySource>(),
            PerformanceOverlayPolicy.sampling(setOf(PerformanceOverlayField.FPS, PerformanceOverlayField.FRAME)))
        assertEquals(setOf(PerformanceOverlaySource.CPU),
            PerformanceOverlayPolicy.sampling(setOf(PerformanceOverlayField.CPU)))
        assertEquals(setOf(PerformanceOverlaySource.TEMP),
            PerformanceOverlayPolicy.sampling(setOf(PerformanceOverlayField.TEMP)))
        assertEquals(PerformanceOverlaySource.values().toSet(), PerformanceOverlayPolicy.sampling(all))
        assertEquals(emptySet<PerformanceOverlaySource>(),
            PerformanceOverlayPolicy.sampling(setOf(PerformanceOverlayField.BITRATE)))
    }

    @Test
    fun `describe names the fields and the sources`() {
        assertEquals("fields=FPS sources=none side=left",
            PerformanceOverlayPolicy.describe(setOf(PerformanceOverlayField.FPS)))
        assertEquals("fields=FPS,CPU,TEMP,FRAME,BATTERY,MEMORY,WIFI,BITRATE sources=cpu,temp,battery,memory,wifi side=left",
            PerformanceOverlayPolicy.describe(all))
        assertEquals("fields=none sources=none side=left", PerformanceOverlayPolicy.describe(emptySet()))
    }

    private fun device(readings: DeviceReadings, field: PerformanceOverlayField) =
        PerformanceOverlayPolicy.format(setOf(field), null, null, null, null, null, null, readings)

    @Test
    fun `battery prints the level and marks a unit that is plugged in`() {
        assertEquals("Batt: 64%", device(DeviceReadings(batteryPercent = 64), PerformanceOverlayField.BATTERY))
        assertEquals("Batt: 64% +",
            device(DeviceReadings(batteryPercent = 64, pluggedIn = true), PerformanceOverlayField.BATTERY))
        assertEquals("Batt: --", device(DeviceReadings(pluggedIn = true), PerformanceOverlayField.BATTERY))
    }

    @Test
    fun `memory and signal print their units or dashes`() {
        assertEquals("Mem: 412MB", device(DeviceReadings(freeMemoryMb = 412), PerformanceOverlayField.MEMORY))
        assertEquals("RSSI: -61dBm", device(DeviceReadings(stationRssiDbm = -61), PerformanceOverlayField.WIFI))
        assertEquals("RSSI: --", device(DeviceReadings(), PerformanceOverlayField.WIFI))
    }

    @Test
    fun `battery percent scales the level and rejects missing extras`() {
        assertEquals(64, PerformanceOverlayPolicy.batteryPercent(64, 100))
        assertEquals(50, PerformanceOverlayPolicy.batteryPercent(128, 256))
        assertEquals(100, PerformanceOverlayPolicy.batteryPercent(120, 100))
        assertNull(PerformanceOverlayPolicy.batteryPercent(-1, 100))
        assertNull(PerformanceOverlayPolicy.batteryPercent(50, 0))
    }

    @Test
    fun `megabytes floors and rejects a negative count`() {
        assertEquals(412L, PerformanceOverlayPolicy.megabytes(412L * 1024 * 1024 + 1000))
        assertNull(PerformanceOverlayPolicy.megabytes(-1L))
    }

    @Test
    fun `station rssi needs an associated station and a real reading`() {
        assertEquals(-61, PerformanceOverlayPolicy.stationRssi(-61, true))
        assertNull(PerformanceOverlayPolicy.stationRssi(-61, false))
        assertNull(PerformanceOverlayPolicy.stationRssi(-127, true))
        assertNull(PerformanceOverlayPolicy.stationRssi(-200, true))
        assertNull(PerformanceOverlayPolicy.stationRssi(0, true))
    }

    @Test
    fun `sampling reads each device source only for its own line`() {
        assertEquals(setOf(PerformanceOverlaySource.BATTERY),
            PerformanceOverlayPolicy.sampling(setOf(PerformanceOverlayField.BATTERY)))
        assertEquals(setOf(PerformanceOverlaySource.MEMORY),
            PerformanceOverlayPolicy.sampling(setOf(PerformanceOverlayField.MEMORY)))
        assertEquals(setOf(PerformanceOverlaySource.WIFI),
            PerformanceOverlayPolicy.sampling(setOf(PerformanceOverlayField.WIFI)))
    }

    @Test
    fun `overlay-fields is in the settings backup as an int`() {
        assertEquals(SettingsBackupManager.ValueType.INT, SettingsBackupManager.backupKeys["overlay-fields"])
    }

    @Test
    fun `overlay-order is in the settings backup as a string`() {
        assertEquals(SettingsBackupManager.ValueType.STRING, SettingsBackupManager.backupKeys["overlay-order"])
    }

    @Test
    fun `overlay-order is not a reset-only key`() {
        assertFalse("overlay-order" in SettingsBackupManager.resetOnlyKeys)
    }

    private val labels = mapOf(
        PerformanceOverlayField.FPS to "FPS",
        PerformanceOverlayField.CPU to "CPU",
        PerformanceOverlayField.TEMP to "Temperature",
        PerformanceOverlayField.FRAME to "Frame age"
    )

    private fun summary(show: Boolean, fields: Set<PerformanceOverlayField>, side: String) =
        PerformanceOverlayPolicy.entrySummary(show, fields, labels, "Off", "No lines", side)

    @Test
    fun `the entry row reads off while the overlay is off`() {
        assertEquals("Off", summary(false, all, "left"))
    }

    @Test
    fun `the entry row names the lines and the side`() {
        val set = setOf(PerformanceOverlayField.FPS, PerformanceOverlayField.CPU)
        assertEquals("FPS, CPU (left)", summary(true, set, "left"))
    }

    @Test
    fun `the entry row keeps the line order`() {
        val set = setOf(PerformanceOverlayField.FRAME, PerformanceOverlayField.FPS)
        assertEquals("FPS, Frame age (right)", summary(true, set, "right"))
    }

    @Test
    fun `the entry row follows a stored order`() {
        val set = setOf(PerformanceOverlayField.FRAME, PerformanceOverlayField.FPS)
        val order = PerformanceOverlayPolicy.normalizeOrder("FRAME,FPS")
        assertEquals("Frame age, FPS (left)",
            PerformanceOverlayPolicy.entrySummary(true, set, labels, "Off", "No lines", "left", order))
    }

    @Test
    fun `the entry row says when no line is chosen`() {
        assertEquals("No lines (left)", summary(true, emptySet(), "left"))
    }

    private fun totals(
        video: Long = 0L, audio: Long = 0L, other: Long = 0L, aux: Long = 0L,
        session: Int = 0, atMs: Long = 0L, windows: Int = 0
    ) = InboundRateMonitor.Totals(video, audio, other, aux, session, atMs, windows)

    private fun link(rate: LinkRate?) = PerformanceOverlayPolicy.format(
        setOf(PerformanceOverlayField.BITRATE), null, null, null, null, null, null, link = rate
    )

    @Test
    fun `link prints total, video and audio in decimal Mbps`() {
        // Test values: 525000 video and 37500 audio bytes in one second.
        val rate = PerformanceOverlayPolicy.linkRate(totals(), totals(video = 525000, audio = 37500), 1000L)
        assertEquals("Link: 4.5 Mbps (V 4.2 / A 0.3)", link(rate))
    }

    @Test
    fun `link prints dashes for a null input, a negative delta or no elapsed time`() {
        val a = totals(video = 100)
        assertEquals("Link: --", link(PerformanceOverlayPolicy.linkRate(null, a, 1000L)))
        assertEquals("Link: --", link(PerformanceOverlayPolicy.linkRate(a, null, 1000L)))
        assertEquals("Link: --", link(PerformanceOverlayPolicy.linkRate(a, totals(video = 50), 1000L)))
        assertEquals("Link: --", link(PerformanceOverlayPolicy.linkRate(a, totals(video = 200), 0L)))
        assertEquals("Link: --", link(PerformanceOverlayPolicy.linkRate(a, totals(video = 200), -5L)))
    }

    @Test
    fun `link prints dashes once across a session change, then a rate`() {
        val old = totals(video = 900000, session = 0)
        val fresh = totals(video = 125000, session = 1)
        assertNull(PerformanceOverlayPolicy.linkRate(old, fresh, 1000L))
        val next = PerformanceOverlayPolicy.linkRate(fresh, totals(video = 250000, session = 1), 1000L)
        assertEquals("Link: 1.0 Mbps (V 1.0 / A 0.0)", link(next))
    }

    @Test
    fun `a reconnect inside one tick prints dashes`() {
        val old = InboundRateMonitor().also { it.reset() }
        old.onMessage(Channel.ID_CTR, 2000, 0L)
        val fresh = InboundRateMonitor().also { it.reset() }
        fresh.onMessage(Channel.ID_CTR, 3000, 0L)
        assertNull(PerformanceOverlayPolicy.linkRate(old.totals, fresh.totals, 1000L))

        // The edge the overlay holds from the old transport, then a closed window on the new one.
        val oldEdge = InboundRateMonitor().also { it.reset() }.let {
            it.onMessage(Channel.ID_CTR, 1000, 0L)
            it.windowEdge!!
        }
        val next = InboundRateMonitor().also { it.reset() }
        next.onMessage(Channel.ID_CTR, 1000, 1000L)
        val newFirst = next.windowEdge!!
        next.onMessage(Channel.ID_CTR, 1000, 1000L + InboundRateMonitor.WINDOW_MS)
        val newClosed = next.windowEdge!!
        assertNotNull(PerformanceOverlayPolicy.windowRate(newFirst, newClosed))
        assertNull(PerformanceOverlayPolicy.windowRate(oldEdge, newClosed))
    }

    @Test
    fun `link counts aux video and other in the total only`() {
        val rate = PerformanceOverlayPolicy.linkRate(
            totals(), totals(video = 125000, audio = 125000, other = 125000, aux = 125000), 1000L
        )!!
        assertEquals("Link: 4.0 Mbps (V 1.0 / A 1.0)", link(rate))
    }

    @Test
    fun `the link log line reads the window mean`() {
        // 4125000 video and 5625000 audio bytes over 30 s.
        val rate = PerformanceOverlayPolicy.linkRate(totals(), totals(video = 4125000, audio = 5625000), 30000L)
        assertEquals("link over 30000ms total 2.6 V 1.1 A 1.5 Mbps", PerformanceOverlayPolicy.linkLogLine(rate, 30000L))
        assertEquals("link --", PerformanceOverlayPolicy.linkLogLine(null, 30000L))
    }

    @Test
    fun `a window rate needs two consecutive edges of one session`() {
        val three = totals(video = 1000, atMs = 90000, windows = 3)
        val four = totals(video = 3750001, atMs = 120000, windows = 4)
        val rate = PerformanceOverlayPolicy.windowRate(three, four)!!
        assertEquals(1.0, rate.videoMbps, 0.001)
        assertNull(PerformanceOverlayPolicy.windowRate(three, four.copy(windows = 5)))
        assertNull(PerformanceOverlayPolicy.windowRate(three, four.copy(session = 1)))
        assertNull(PerformanceOverlayPolicy.windowRate(null, four))
        assertNull(PerformanceOverlayPolicy.windowRate(three, null))
    }

    @Test
    fun `describe names the side`() {
        assertEquals("fields=FPS sources=none side=right",
            PerformanceOverlayPolicy.describe(setOf(PerformanceOverlayField.FPS), true))
    }

    @Test
    fun `a reload is needed only when the stored config differs`() {
        val fps = setOf(PerformanceOverlayField.FPS)
        val cached = OverlayConfig(fps, false)
        assertFalse(PerformanceOverlayPolicy.needsReload(cached, OverlayConfig(fps, false)))
        assertTrue(PerformanceOverlayPolicy.needsReload(cached, OverlayConfig(fps + PerformanceOverlayField.CPU, false)))
        assertTrue(PerformanceOverlayPolicy.needsReload(cached, OverlayConfig(emptySet(), false)))
        assertTrue(PerformanceOverlayPolicy.needsReload(cached, OverlayConfig(fps, true)))
    }

    @Test
    fun `the tick runs only for a visible, non-empty set`() {
        val fps = setOf(PerformanceOverlayField.FPS)
        assertTrue(PerformanceOverlayPolicy.tickWanted(fps, true))
        assertFalse(PerformanceOverlayPolicy.tickWanted(emptySet(), true))
        assertFalse(PerformanceOverlayPolicy.tickWanted(fps, false))
    }

    @Test
    fun `a stored order drops unknown names and appends missing ones`() {
        val f = PerformanceOverlayField.values().toList()
        val got = PerformanceOverlayPolicy.normalizeOrder("WIFI,NOPE,FPS")
        assertEquals(listOf(PerformanceOverlayField.WIFI, PerformanceOverlayField.FPS) +
            f.filter { it != PerformanceOverlayField.WIFI && it != PerformanceOverlayField.FPS }, got)
        assertEquals(f, PerformanceOverlayPolicy.normalizeOrder(null))
        assertEquals(f, PerformanceOverlayPolicy.normalizeOrder(""))
        assertEquals(1, PerformanceOverlayPolicy.normalizeOrder("FPS,FPS,CPU").count { it == PerformanceOverlayField.FPS })
    }

    @Test
    fun `a line keeps its place when it is turned off`() {
        val order = PerformanceOverlayPolicy.normalizeOrder("WIFI,FPS,CPU")
        fun fmt(set: Set<PerformanceOverlayField>) =
            PerformanceOverlayPolicy.format(set, 60, 1, 2, null, null, null, order = order)
        val noWifi = setOf(PerformanceOverlayField.FPS, PerformanceOverlayField.CPU)
        assertEquals("FPS: 60\nCPU: app 1% / sys 2%", fmt(noWifi))
        assertEquals("RSSI: --\nFPS: 60\nCPU: app 1% / sys 2%", fmt(noWifi + PerformanceOverlayField.WIFI))
    }

    @Test
    fun `an unchanged order is not saved`() {
        val order = PerformanceOverlayPolicy.DEFAULT_ORDER
        assertNull(PerformanceOverlayPolicy.orderToSave(order, order))
        val moved = PerformanceOverlayPolicy.moved(order, 0, 1)
        assertEquals(moved, PerformanceOverlayPolicy.orderToSave(moved, order))
    }

    @Test
    fun `moving a line up or down`() {
        val list = listOf("a", "b", "c", "d")
        assertEquals(listOf("a", "c", "b", "d"), PerformanceOverlayPolicy.moved(list, 2, 1))
        assertEquals(listOf("a", "c", "b", "d"), PerformanceOverlayPolicy.moved(list, 1, 2))
        assertEquals(listOf("b", "c", "d", "a"), PerformanceOverlayPolicy.moved(list, 0, 3))
        assertEquals(list, PerformanceOverlayPolicy.moved(list, 4, 0))
        assertEquals(list, PerformanceOverlayPolicy.moved(list, 0, -1))
    }

    @Test
    fun `a field with no line row is skipped and keeps its slot`() {
        val order = listOf("a", "x", "b", "c")
        val withLine = setOf("a", "b", "c")
        assertEquals(listOf("a", "b", "c"), PerformanceOverlayPolicy.rowsWithLine(order, withLine))
        assertEquals(listOf("b", "x", "a", "c"), PerformanceOverlayPolicy.movedAmong(order, withLine, 0, 1))
        assertEquals(listOf("c", "x", "a", "b"), PerformanceOverlayPolicy.movedAmong(order, withLine, 2, 0))
        assertEquals(order, PerformanceOverlayPolicy.movedAmong(order, withLine, 3, 0))

        val list = listOf("a", "b", "c", "d")
        val all = list.toSet()
        for ((from, to) in listOf(2 to 1, 1 to 2, 0 to 3, 4 to 0)) {
            assertEquals(PerformanceOverlayPolicy.moved(list, from, to), PerformanceOverlayPolicy.movedAmong(list, all, from, to))
        }
    }

    @Test
    fun `describe follows the order`() {
        val order = PerformanceOverlayPolicy.normalizeOrder("CPU,FPS")
        assertEquals("fields=CPU,FPS sources=cpu side=left",
            PerformanceOverlayPolicy.describe(setOf(PerformanceOverlayField.FPS, PerformanceOverlayField.CPU), false, order))
    }
}
