package com.andrerinas.openheadunit.utils

import android.app.AppOpsManager
import android.app.Application
import android.content.Context
import android.os.Process
import android.provider.Settings as AndroidSettings
import com.andrerinas.openheadunit.utils.NwdBackgroundWhitelist.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [25])
class NwdBackgroundWhitelistTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val pkg get() = context.packageName

    private fun store(packages: String?, names: String?) {
        val r = context.contentResolver
        AndroidSettings.System.putString(r, "whitelist_packagename", packages)
        AndroidSettings.System.putString(r, "whitelist_appname", names)
    }

    private fun stored(key: String) = AndroidSettings.System.getString(context.contentResolver, key)

    /** The production store runs here: the write grant is the app-op that [AppPermissions] checks. */
    @Before fun clear() {
        store(null, null)
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        shadowOf(appOps).setMode(AppOpsManager.OPSTR_WRITE_SETTINGS, Process.myUid(), pkg, AppOpsManager.MODE_ALLOWED)
    }

    @Test fun `the switch shows only where the unit runs the background manager`() {
        assertTrue(NwdBackgroundWhitelist.isAvailable { "true" })
        assertTrue(NwdBackgroundWhitelist.isAvailable { " TRUE " })
        assertFalse(NwdBackgroundWhitelist.isAvailable { "false" })
        assertFalse(NwdBackgroundWhitelist.isAvailable { "" })
        assertFalse(NwdBackgroundWhitelist.isAvailable { null })
        assertFalse(NwdBackgroundWhitelist.isAvailable { throw IllegalStateException("no property service") })
    }

    @Test fun `on adds our package and label after the owner's entries, and the state reads the unit's list`() {
        store("[com.maps]", "[Maps]")
        assertFalse(NwdBackgroundWhitelist.isListed(context))

        assertEquals(Outcome.DONE, NwdBackgroundWhitelist.set(context, true))

        assertEquals("[com.maps,$pkg]", stored("whitelist_packagename"))
        assertEquals(2, NwdWhitelistPolicy.parse(stored("whitelist_appname"))!!.size)
        assertTrue(NwdBackgroundWhitelist.isListed(context))
    }

    @Test fun `a list changed on the unit's own screen shows at once, with no copy of ours`() {
        NwdBackgroundWhitelist.set(context, true)
        assertTrue(NwdBackgroundWhitelist.isListed(context))
        store("[com.maps]", "[Maps]")
        assertFalse(NwdBackgroundWhitelist.isListed(context))
    }

    @Test fun `off removes only our entry`() {
        store("[a,$pkg,c]", "[A,O,C]")
        assertEquals(Outcome.DONE, NwdBackgroundWhitelist.set(context, false))
        assertEquals("[a,c]", stored("whitelist_packagename"))
        assertEquals("[A,C]", stored("whitelist_appname"))
    }

    @Test fun `a full list changes nothing`() {
        store("[a,b,c]", "[A,B,C]")
        assertEquals(Outcome.FULL, NwdBackgroundWhitelist.set(context, true))
        assertEquals("[a,b,c]", stored("whitelist_packagename"))
        assertEquals("[A,B,C]", stored("whitelist_appname"))
    }

    @Test fun `lists that differ in length or do not parse change nothing`() {
        store("[a,b]", "[A]")
        assertEquals(Outcome.UNREADABLE, NwdBackgroundWhitelist.set(context, true))
        assertEquals("[a,b]", stored("whitelist_packagename"))
        assertEquals("[A]", stored("whitelist_appname"))
        store("nonsense", "[A]")
        assertEquals(Outcome.UNREADABLE, NwdBackgroundWhitelist.set(context, false))
        assertEquals("nonsense", stored("whitelist_packagename"))
    }

    @Test fun `off with us absent is done and writes nothing`() {
        store("[a]", "[A]")
        assertEquals(Outcome.DONE, NwdBackgroundWhitelist.set(context, false))
        assertEquals("[a]", stored("whitelist_packagename"))
    }

    /** A store over plain strings: [ignoreKey] models a unit that drops writes to one list, [throwOn] one that refuses. */
    private class FakeStore(
        var packages: String?, var names: String?,
        val ignoreKey: String? = null, val throwOn: String? = null,
        val granted: Boolean = true, var throwOnFirst: String? = null,
    ) : NwdBackgroundWhitelist.Store {
        override fun canWrite() = granted
        override fun get(key: String) = if (key == "whitelist_packagename") packages else names
        override fun put(key: String, value: String) {
            if (key == throwOn) throw SecurityException("not allowed")
            if (key == throwOnFirst) { throwOnFirst = null; throw SecurityException("not allowed once") }
            if (key == ignoreKey) return
            if (key == "whitelist_packagename") packages = value else names = value
        }
    }

    @Test fun `a package write the unit ignores is a failure and the names written first are put back`() {
        val store = FakeStore("[a]", "[A]", ignoreKey = "whitelist_packagename")
        assertEquals(Outcome.FAILED, NwdBackgroundWhitelist.set(context, true, store))
        assertEquals("[a]", store.packages)
        assertEquals("[A]", store.names)
    }

    @Test fun `a refused write is a failure, and the names written first are put back`() {
        val store = FakeStore("[a]", "[A]", throwOn = "whitelist_packagename")
        assertEquals(Outcome.FAILED, NwdBackgroundWhitelist.set(context, true, store))
        assertEquals("[a]", store.packages)
        assertEquals("[A]", store.names)
    }

    @Test fun `without the write grant nothing is read or written and the caller is told to ask for it`() {
        val store = FakeStore("[a]", "[A]", granted = false)
        assertEquals(Outcome.NEEDS_GRANT, NwdBackgroundWhitelist.set(context, true, store))
        assertEquals(Outcome.NEEDS_GRANT, NwdBackgroundWhitelist.set(context, false, store))
        assertEquals("[a]", store.packages)
        assertEquals("[A]", store.names)
    }

    @Test fun `a failed write on an unset list puts both lists back as empty, not as the new value`() {
        val store = FakeStore(null, null, throwOnFirst = "whitelist_packagename")
        assertEquals(Outcome.FAILED, NwdBackgroundWhitelist.set(context, true, store))
        assertEquals("[]", store.names)
        assertEquals("[]", store.packages)
    }

    private val label get() = context.applicationInfo.loadLabel(context.packageManager).toString()

    @Test fun `a write killed between names and packages is repaired, not reported as unreadable`() {
        val on = FakeStore("[a]", "[A,$label]")
        assertEquals(Outcome.DONE, NwdBackgroundWhitelist.set(context, true, on))
        assertEquals("[a,$pkg]", on.packages)
        assertEquals("[A,$label]", on.names)

        val off = FakeStore("[a]", "[A,$label]")
        assertEquals(Outcome.DONE, NwdBackgroundWhitelist.set(context, false, off))
        assertEquals("[a]", off.packages)
        assertEquals("[A]", off.names)
    }

    private fun settings() = com.andrerinas.openheadunit.device.DeviceSpecificHeadUnitSettings(context)
    private val nwd get() = com.andrerinas.openheadunit.device.DeviceProfiles.all.single { it.id == "nwd" }

    @Test fun `the nwd profile has one own-state switch that runs nothing in a session, even when its key is on`() {
        val hack = nwd.hacks.single()
        assertEquals(null, hack.create)
        assertTrue(hack.ownState != null)
        val settings = settings()
        settings.modelKey = "nwd"
        settings.setEnabled(hack, true)
        assertTrue(com.andrerinas.openheadunit.device.DeviceProfiles.enabledHacks(context, settings).isEmpty())
    }

    @Test fun `the switch state is the unit's list`() {
        val hack = nwd.hacks.single()
        val settings = settings()
        assertFalse(hack.isOn(context, settings))
        store("[$pkg]", "[O]")
        assertTrue(hack.isOn(context, settings))
        store("[a]", "[A]")
        assertFalse(hack.isOn(context, settings))
    }

    @Test fun `a change of the switch edits the unit's list, writes no preference and leaves the navigation list alone`() {
        val hack = nwd.hacks.single()
        val settings = settings()
        store("[a]", "[A]")
        AndroidSettings.System.putString(context.contentResolver, "navigation_packagename", "[nav]")

        assertEquals(com.andrerinas.openheadunit.device.ApplyResult.Done, hack.change(context, settings, true))
        assertEquals("[a,$pkg]", stored("whitelist_packagename"))
        assertTrue(hack.isOn(context, settings))
        assertEquals(com.andrerinas.openheadunit.device.ApplyResult.Done, hack.change(context, settings, false))
        assertEquals("[a]", stored("whitelist_packagename"))
        assertEquals("[A]", stored("whitelist_appname"))

        assertFalse(context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE).contains(hack.preferenceKey))
        assertEquals("[nav]", stored("navigation_packagename"))
    }

    @Test fun `each outcome maps to one result for the page`() {
        val done = com.andrerinas.openheadunit.device.nwdResult(Outcome.DONE)
        assertEquals(com.andrerinas.openheadunit.device.ApplyResult.Done, done)
        assertEquals(com.andrerinas.openheadunit.device.ApplyResult.NeedsGrant, com.andrerinas.openheadunit.device.nwdResult(Outcome.NEEDS_GRANT))
        val failed = Outcome.values().filter { it != Outcome.DONE && it != Outcome.NEEDS_GRANT }
            .map { com.andrerinas.openheadunit.device.nwdResult(it) }
        assertTrue(failed.all { it is com.andrerinas.openheadunit.device.ApplyResult.Failed })
        assertEquals(failed.size, failed.map { (it as com.andrerinas.openheadunit.device.ApplyResult.Failed).messageResId }.distinct().size)
    }
}
