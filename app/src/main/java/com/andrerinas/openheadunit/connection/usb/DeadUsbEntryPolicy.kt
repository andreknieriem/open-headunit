package com.andrerinas.openheadunit.connection.usb

/** Some units keep listing a USB entry after its device has left; every open of it returns null. */
object DeadUsbEntryPolicy {
    data class Entry(val path: String, val isAccessory: Boolean, val identity: String)

    /** Dead entries count only when nothing live is listed. */
    fun liveOrAll(entries: List<Entry>, dead: Set<String>): List<Entry> =
        entries.filter { it.path !in dead }.ifEmpty { entries }

    /** Null sends the scan on to the normal-mode switch. */
    fun pickAccessory(entries: List<Entry>, dead: Set<String>): Entry? =
        liveOrAll(entries, dead).firstOrNull { it.isAccessory }

    /** True when a retry has only dead [matches] and the same device is listed in normal mode. */
    fun standsDown(matches: List<Entry>, entries: List<Entry>, dead: Set<String>): Boolean =
        matches.isNotEmpty() && matches.all { it.path in dead } && entries.any { live ->
            !live.isAccessory && live.path !in dead && matches.any { it.identity == live.identity }
        }
}

/** Process-wide; an attach, a detach or a successful open of a path clears it. */
object DeadUsbEntries {
    private val paths = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** True when [path] was not marked yet. */
    fun mark(path: String): Boolean = paths.add(path)

    fun clear(path: String) {
        paths.remove(path)
    }

    fun snapshot(): Set<String> = HashSet(paths)

    fun reset() = paths.clear()
}
