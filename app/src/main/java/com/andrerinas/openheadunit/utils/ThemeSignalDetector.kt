package com.andrerinas.openheadunit.utils

import android.content.ContentResolver
import android.net.Uri
import android.provider.Settings as SystemSettings
import com.andrerinas.openheadunit.utils.ThemeSignalProfile.Namespace

/**
 * Finds the setting a head unit uses for its theme: take a snapshot of every integer setting
 * before and after the theme is switched on the unit, and look at what changed.
 */
object ThemeSignalDetector {

    data class Entry(val namespace: Namespace, val key: String)

    data class Change(val entry: Entry, val before: Int, val after: Int)

    /**
     * A detection waiting for the user to switch the theme. It lives here, not in the screen: the
     * switch recreates the activity, and the screen has to pick the detection up again.
     */
    class Pending(val wasDark: Boolean, val before: Map<Entry, Int>) {
        /** Set once the user pressed "done" and several settings changed: the list to pick from. */
        @Volatile
        var changes: List<Change>? = null
    }

    @Volatile
    var pending: Pending? = null

    /** Settings that change on their own or with the screen, never with the theme. */
    private val noisePrefixes = listOf(
        "screen_brightness", "time", "auto_time", "last_", "boot_count", "uptime", "elapsed",
        "wifi_", "bluetooth_", "volume_", "ringer", "adb_", "fg_pkg", "hk_battery", "persist.",
    )

    fun isNoise(key: String): Boolean {
        val k = key.lowercase()
        return noisePrefixes.any { k.startsWith(it) } || k.contains("brightness") || k.contains("timestamp")
    }

    /** What changed between two snapshots, noise left out, sorted by key. */
    fun diff(before: Map<Entry, Int>, after: Map<Entry, Int>): List<Change> =
        after.mapNotNull { (entry, newValue) ->
            val old = before[entry] ?: return@mapNotNull null
            if (old != newValue && !isNoise(entry.key)) Change(entry, old, newValue) else null
        }.sortedBy { it.entry.key }

    private fun contentUri(namespace: Namespace): Uri? = when (namespace) {
        Namespace.SYSTEM -> SystemSettings.System.CONTENT_URI
        Namespace.GLOBAL ->
            if (android.os.Build.VERSION.SDK_INT >= 17) SystemSettings.Global.CONTENT_URI else null
        Namespace.SECURE -> SystemSettings.Secure.CONTENT_URI
    }

    /** Every integer setting of the three tables; a table that cannot be read is skipped. */
    fun snapshot(resolver: ContentResolver): Map<Entry, Int> {
        val result = LinkedHashMap<Entry, Int>()
        for (namespace in Namespace.values()) {
            val uri = contentUri(namespace) ?: continue
            try {
                resolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(0) ?: continue
                        val value = c.getString(1)?.trim()?.toIntOrNull() ?: continue
                        result[Entry(namespace, name)] = value
                    }
                }
            } catch (_: Exception) {
                // Some ROMs refuse the query; the manual entry stays available.
            }
        }
        return result
    }
}
