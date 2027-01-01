package com.andrerinas.openheadunit.decoder.audio

/** Audio mode and communication device lines of one Bluetooth capture. Nothing here can throw. */
internal class MicModeLog(
    private val clock: () -> Long,
    private val mode: () -> Int,
    private val comm: () -> Int,
    private val sink: (String) -> Unit,
) {
    private val openedAt = runCatching(clock).getOrNull()
    private var closed = false
    private val removals = mutableListOf<() -> Unit>()

    @Synchronized fun onClose(remove: () -> Unit) { removals.add(remove) }

    @Synchronized fun atOpen() = state("open")

    @Synchronized fun started() = state("start")

    @Synchronized fun modeChanged(value: Int) = line { "audio mode changed after ${elapsed()}ms: mode=$value" }

    @Synchronized fun commChanged(type: Int) = line { "communication device changed after ${elapsed()}ms: type=$type" }

    fun close() {
        val pending = synchronized(this) {
            state("close")
            closed = true
            removals.toList().also { removals.clear() }
        }
        // Outside the lock: a removal must not wait on a callback that waits on us.
        pending.forEach { runCatching(it) }
    }

    private fun state(at: String) = line {
        "audio mode at $at: mode=${runCatching(mode).getOrDefault(-1)} comm=${runCatching(comm).getOrDefault(-1)}"
    }

    private fun elapsed(): Long = runCatching { clock() - openedAt!! }.getOrDefault(-1L)

    private fun line(text: () -> String) {
        if (!closed) runCatching { sink("MicRecorder: ${text()}") }
    }
}
