package com.andrerinas.openheadunit.view

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CpuIdleReaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun core(number: Int, online: String?, vararg states: Pair<Long, Long>) {
        val dir = File(folder.root, "cpu$number").apply { mkdirs() }
        online?.let { File(dir, "online").writeText("$it\n") }
        states.forEachIndexed { index, (time, usage) ->
            val state = File(dir, "cpuidle/state$index").apply { mkdirs() }
            File(state, "time").writeText("$time\n")
            File(state, "usage").writeText("$usage\n")
        }
    }

    private fun read() = CpuIdleReader(folder.root).read()

    @Test
    fun `each online core sums its idle states`() {
        core(1, "1", 300L to 3L)
        core(0, null, 100L to 1L, 200L to 2L)
        File(folder.root, "cpufreq").mkdirs()
        File(folder.root, "cpuidle").mkdirs()
        assertEquals(listOf(CoreIdle(0, 300L, 3L), CoreIdle(1, 300L, 3L)), read())
    }

    @Test
    fun `an offline core and a core without cpuidle are left out`() {
        core(0, null, 100L to 1L)
        core(1, "0", 200L to 2L)
        core(2, "1")
        assertEquals(listOf(CoreIdle(0, 100L, 1L)), read())
    }

    @Test
    fun `no readable core gives an empty list`() {
        assertEquals(emptyList<CoreIdle>(), read())
        assertEquals(emptyList<CoreIdle>(), CpuIdleReader(File(folder.root, "absent")).read())
    }

    @Test
    fun `a core that comes online later is read`() {
        core(0, null, 100L to 1L)
        core(1, "0")
        val reader = CpuIdleReader(folder.root)
        assertEquals(1, reader.read().size)
        core(1, "1", 50L to 1L)
        assertEquals(listOf(CoreIdle(0, 100L, 1L), CoreIdle(1, 50L, 1L)), reader.read())
    }
}
