package com.andrerinas.openheadunit.utils

/**
 * Edits of the NWD firmware's background whitelist, kept as text so no owner entry is lost.
 *
 * The unit stores two lists in Settings.System, `whitelist_packagename` and `whitelist_appname`,
 * as `[a,b]`. Its own screen shows no packages when their lengths differ, and holds 3 entries.
 */
object NwdWhitelistPolicy {

    const val MAX_ENTRIES = 3

    sealed class Change {
        /** Write these two values, names first. */
        data class Write(val packages: String, val names: String) : Change()
        /** The lists already say what was asked. */
        object Unchanged : Change()
        object Full : Change()
        object UnequalLengths : Change()
        object BadFormat : Change()
    }

    /** The entries of one stored list. Unset or blank is empty; null is a format this app does not know. */
    fun parse(raw: String?): List<String>? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        if (!text.startsWith("[") || !text.endsWith("]")) return null
        val inner = text.substring(1, text.length - 1)
        if (inner.isBlank()) return emptyList()
        val items = inner.split(",").map { it.trim() }
        return if (items.any { it.isEmpty() || it.contains('[') || it.contains(']') }) null else items
    }

    /** Whether [pkg] is on the unit's package list. Anything unreadable counts as not listed. */
    fun isListed(rawPackages: String?, pkg: String): Boolean = parse(rawPackages)?.contains(pkg) == true

    fun add(rawPackages: String?, rawNames: String?, pkg: String, label: String): Change {
        val packages = parse(rawPackages) ?: return Change.BadFormat
        val names = parse(rawNames) ?: return Change.BadFormat
        val ours = safeLabel(label, pkg)
        if (isHalfAdded(packages, names, pkg, ours)) return Change.Write(join(packages + pkg), join(names))
        if (isHalfRemoved(packages, names, pkg, ours)) {
            val at = packages.indexOf(pkg)
            return Change.Write(join(packages), join(names.take(at) + ours + names.drop(at)))
        }
        if (packages.size != names.size) return Change.UnequalLengths
        if (pkg in packages) return Change.Unchanged
        if (packages.size >= MAX_ENTRIES) return Change.Full
        return Change.Write(join(packages + pkg), join(names + ours))
    }

    /** Removes only [pkg], at the same index in both lists. */
    fun remove(rawPackages: String?, rawNames: String?, pkg: String, label: String): Change {
        val packages = parse(rawPackages) ?: return Change.BadFormat
        val names = parse(rawNames) ?: return Change.BadFormat
        val ours = safeLabel(label, pkg)
        if (isHalfAdded(packages, names, pkg, ours)) return Change.Write(join(packages), join(names.dropLast(1)))
        if (isHalfRemoved(packages, names, pkg, ours)) return Change.Write(join(packages - pkg), join(names))
        if (packages.size != names.size) return Change.UnequalLengths
        val index = packages.indexOf(pkg)
        if (index < 0) return Change.Unchanged
        return Change.Write(
            join(packages.filterIndexed { i, _ -> i != index }),
            join(names.filterIndexed { i, _ -> i != index })
        )
    }

    /** An add that stopped between its two writes: the names hold our label, the packages not yet our package. */
    private fun isHalfAdded(packages: List<String>, names: List<String>, pkg: String, ours: String): Boolean =
        names.size == packages.size + 1 && names.last() == ours && pkg !in packages

    /** A remove that stopped after its names write: the packages still hold our package, the names lost our label. */
    private fun isHalfRemoved(packages: List<String>, names: List<String>, pkg: String, ours: String): Boolean =
        packages.size == names.size + 1 && pkg in packages && ours !in names

    /** A comma or bracket in the label would split or break the stored list. */
    private fun safeLabel(label: String, pkg: String): String =
        label.replace(Regex("[,\\[\\]]"), " ").trim().ifEmpty { pkg }

    private fun join(items: List<String>) = items.joinToString(",", "[", "]")
}
