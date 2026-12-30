package com.andrerinas.openheadunit.view

import java.io.File

/** One core's cpuidle counters since boot: time spent idle in microseconds and entries into idle. */
data class CoreIdle(val core: Int, val timeUs: Long, val usage: Long)

/** Reads the idle counters of each online core, which stay readable where /proc/stat is closed. */
class CpuIdleReader(private val root: File = File("/sys/devices/system/cpu")) {

    private val stateFolders = HashMap<Int, List<File>>()

    fun read(): List<CoreIdle> = root.listFiles().orEmpty()
        .mapNotNull { dir -> CORE_NAME.matchEntire(dir.name)?.let { readCore(it.groupValues[1].toInt(), dir) } }
        .sortedBy { it.core }

    private fun readCore(core: Int, dir: File): CoreIdle? = try {
        val online = File(dir, "online")
        val states = if (online.exists() && online.readText().trim() == "0") emptyList() else states(core, dir)
        if (states.isEmpty()) null
        else CoreIdle(core, states.sumOf { number(it, "time") }, states.sumOf { number(it, "usage") })
    } catch (e: Exception) {
        null
    }

    // An empty list is not kept: a core that was offline at the first read can gain its folders later.
    private fun states(core: Int, dir: File): List<File> = stateFolders[core]
        ?: File(dir, "cpuidle").listFiles().orEmpty()
            .filter { it.name.startsWith("state") }
            .also { if (it.isNotEmpty()) stateFolders[core] = it }

    private fun number(state: File, name: String): Long = File(state, name).readText().trim().toLong()

    private companion object {
        val CORE_NAME = Regex("cpu(\\d+)")
    }
}
