package com.andrerinas.openheadunit.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameworkRestartPolicyTest {

    private val mark = PhoneOnGroupMark(bootId = "boot-a", pid = 24658, atElapsedMs = 3_167_000L)

    private fun restartedAfter(ms: Long, bootId: String? = "boot-a", pid: Int = 26391, sdk: Int = 28) =
        FrameworkRestartPolicy.restarted(mark, bootId, pid, mark.atElapsedMs + ms, sdk)

    @Test
    fun `every restart measured in a reporter log is seen`() {
        // Type 3 to boot broadcast, seconds: #774 (14), #655 (21, 25, 40), #1457 (24).
        for (seconds in listOf(14, 21, 24, 25, 40)) assertTrue("$seconds s", restartedAfter(seconds * 1_000L))
    }

    @Test
    fun `a power cut during a session is not a restart`() {
        assertFalse(restartedAfter(24_000, bootId = "boot-b"))
    }

    @Test
    fun `a phone that connects before a slow first boot finishes is not a restart`() {
        assertFalse(restartedAfter(24_000, pid = mark.pid))
    }

    @Test
    fun `a restart long after the phone joined is not blamed on it`() {
        assertTrue(restartedAfter(FrameworkRestartPolicy.WINDOW_MS))
        assertFalse(restartedAfter(FrameworkRestartPolicy.WINDOW_MS + 1))
        assertFalse(restartedAfter(-1))
    }

    @Test
    fun `a first start after a force stop is not a restart where Android sends the boot broadcast for it`() {
        assertTrue(restartedAfter(24_000, sdk = 34))
        assertFalse(restartedAfter(24_000, sdk = 35))
    }

    @Test
    fun `no mark and no boot id give no verdict`() {
        assertFalse(FrameworkRestartPolicy.restarted(null, "boot-a", 1, 5_000, 28))
        assertFalse(restartedAfter(24_000, bootId = null))
    }

    @Test
    fun `a new mark waits only for the verdict on an earlier process of this boot`() {
        fun awaits(ms: Long, bootId: String? = "boot-a", pid: Int = 26391) =
            FrameworkRestartPolicy.awaitsVerdict(mark, bootId, pid, mark.atElapsedMs + ms)
        assertTrue(awaits(20_000))
        assertFalse(awaits(20_000, pid = mark.pid))
        assertFalse(awaits(20_000, bootId = "boot-b"))
        assertFalse(awaits(FrameworkRestartPolicy.WINDOW_MS + 1))
    }

    @Test
    fun `a mark survives being stored and a damaged one reads as none`() {
        assertEquals(mark, PhoneOnGroupMark.decode(mark.encode()))
        for (text in listOf(null, "", "boot-a", "|1|2", "boot-a|x|2", "boot-a|1|x")) assertNull(text, PhoneOnGroupMark.decode(text))
    }
}
