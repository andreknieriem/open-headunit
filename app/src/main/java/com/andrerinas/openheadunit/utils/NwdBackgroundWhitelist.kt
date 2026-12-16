package com.andrerinas.openheadunit.utils

import android.content.Context
import android.provider.Settings as AndroidSettings

/**
 * Puts this app on an NWD unit's own background whitelist, so its firmware stops force-stopping
 * the app soon after another screen opens. The unit's lists are the only state; nothing is copied.
 */
object NwdBackgroundWhitelist {

    private const val PROPERTY = "persist.nwd.bms.enable"
    private const val KEY_PACKAGES = "whitelist_packagename"
    private const val KEY_NAMES = "whitelist_appname"

    enum class Outcome { DONE, FULL, UNREADABLE, FAILED, NEEDS_GRANT }

    /** The unit's two stored lists. Tests replace it to model a refused or ignored write. */
    internal interface Store {
        fun get(key: String): String?
        fun put(key: String, value: String)
        /** Whether this app may write system settings at all. */
        fun canWrite(): Boolean
    }

    internal class SystemStore(private val context: Context) : Store {
        override fun get(key: String): String? = AndroidSettings.System.getString(context.contentResolver, key)
        override fun put(key: String, value: String) {
            AndroidSettings.System.putString(context.contentResolver, key, value)
        }
        override fun canWrite(): Boolean = AppPermissions.isWriteSettingsGranted(context)
    }

    /** Whether this unit runs the NWD background manager. An unreadable property is no. */
    fun isAvailable(readProperty: (String) -> String? = { SystemProperties.get(it) }): Boolean =
        try { readProperty(PROPERTY)?.trim().equals("true", ignoreCase = true) } catch (e: Exception) { false }

    /** The real state of the unit's list. */
    internal fun isListed(context: Context, store: Store = SystemStore(context)): Boolean = try {
        NwdWhitelistPolicy.isListed(store.get(KEY_PACKAGES), context.packageName)
    } catch (e: Exception) {
        false
    }

    /** Adds or removes this app. Every write is read back; a refused or ignored one is [Outcome.FAILED]. */
    internal fun set(context: Context, on: Boolean, store: Store = SystemStore(context)): Outcome {
        val pkg = context.packageName
        if (!store.canWrite()) return Outcome.NEEDS_GRANT
        val (packages, names) = try {
            store.get(KEY_PACKAGES) to store.get(KEY_NAMES)
        } catch (e: Exception) {
            AppLog.w("NwdBackgroundWhitelist: could not read the unit's whitelist: ${e.message}")
            return Outcome.FAILED
        }
        val change = if (on) {
            NwdWhitelistPolicy.add(packages, names, pkg, labelOf(context))
        } else {
            NwdWhitelistPolicy.remove(packages, names, pkg, labelOf(context))
        }
        return when (change) {
            NwdWhitelistPolicy.Change.Unchanged -> Outcome.DONE
            NwdWhitelistPolicy.Change.Full -> Outcome.FULL
            NwdWhitelistPolicy.Change.UnequalLengths, NwdWhitelistPolicy.Change.BadFormat -> Outcome.UNREADABLE
            is NwdWhitelistPolicy.Change.Write -> write(context, store, change, packages, names, on)
        }
    }

    /** Names first: the unit reloads on the package list, so the names are ready when it does. */
    private fun write(context: Context, store: Store, change: NwdWhitelistPolicy.Change.Write, oldPackages: String?, oldNames: String?, on: Boolean): Outcome {
        val ok = try {
            store.put(KEY_NAMES, change.names)
            store.put(KEY_PACKAGES, change.packages)
            store.get(KEY_PACKAGES) == change.packages &&
                store.get(KEY_NAMES) == change.names &&
                NwdWhitelistPolicy.isListed(store.get(KEY_PACKAGES), context.packageName) == on
        } catch (e: Exception) {
            AppLog.w("NwdBackgroundWhitelist: the unit refused the whitelist write: ${e.javaClass.simpleName} ${e.message}")
            false
        }
        if (ok) {
            AppLog.i("NwdBackgroundWhitelist: ${if (on) "added to" else "removed from"} the unit's whitelist.")
            return Outcome.DONE
        }
        AppLog.w("NwdBackgroundWhitelist: the whitelist did not read back as written; restoring what was there.")
        try {
            // An unset list comes back as empty: skipping it would leave the new value in place.
            store.put(KEY_NAMES, oldNames ?: "[]")
            store.put(KEY_PACKAGES, oldPackages ?: "[]")
        } catch (e: Exception) {
            AppLog.w("NwdBackgroundWhitelist: could not restore the whitelist: ${e.message}")
        }
        return Outcome.FAILED
    }

    private fun labelOf(context: Context): String =
        try { context.applicationInfo.loadLabel(context.packageManager).toString() } catch (e: Exception) { context.packageName }
}
