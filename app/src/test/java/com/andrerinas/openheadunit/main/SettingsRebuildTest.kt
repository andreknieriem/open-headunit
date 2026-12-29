package com.andrerinas.openheadunit.main

import android.app.Application
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** A rotation or theme change rebuilds settings on the real activity; the open screens must survive. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SettingsRebuildTest {

    // App.onCreate needs a native library directory the JVM lacks, so attach one without it.
    @Before fun installApp() {
        val base = RuntimeEnvironment.getApplication().baseContext
        val app = Instrumentation.newApplication(App::class.java, base)
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(base, "mPackageInfo"), "mApplication", app)
        WifiScanControl.initialize(app)
    }

    private fun open(destination: Int = 0): ActivityController<SettingsActivity> {
        val intent = Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java)
        if (destination != 0) intent.putExtra(SettingsActivity.EXTRA_DESTINATION, destination)
        return Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().also { idle() }
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    private fun host(c: ActivityController<SettingsActivity>) =
        c.get().supportFragmentManager.findFragmentById(R.id.settings_nav_host) as NavHostFragment

    private fun nav(c: ActivityController<SettingsActivity>): NavController = host(c).navController

    private fun rebuild(c: ActivityController<SettingsActivity>) {
        c.recreate()
        idle()
    }

    private fun screen(c: ActivityController<SettingsActivity>) =
        host(c).childFragmentManager.fragments.single()

    private fun field(target: Any, name: String) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }

    @Test fun `a rebuild keeps the sub-screen, its arguments, its state and its parent`() {
        val c = open(R.id.performanceOverlaySettingsFragment)
        screen(c).let { field(it, "pendingShow").setBoolean(it, true) }
        nav(c).navigate(R.id.overlayPositionFragment, Bundle().apply {
            putString(OverlayPositionFragment.ARG_ORDER, "CPU,FPS")
        })
        idle()
        screen(c).let { field(it, "pendingX").setInt(it, 37) }

        rebuild(c)
        rebuild(c)

        assertEquals(R.id.overlayPositionFragment, nav(c).currentDestination?.id)
        val position = screen(c)
        assertEquals("CPU,FPS", position.arguments?.getString(OverlayPositionFragment.ARG_ORDER))
        assertEquals(37, field(position, "pendingX").getInt(position))

        assertTrue(nav(c).navigateUp())
        idle()
        assertEquals(R.id.performanceOverlaySettingsFragment, nav(c).currentDestination?.id)
        val parent = screen(c)
        assertTrue(field(parent, "pendingShow").getBoolean(parent))
    }

    @Test fun `after a rebuild the settings list is still the root`() {
        val c = open(R.id.darkModeFragment)
        rebuild(c)
        assertEquals(R.id.darkModeFragment, nav(c).currentDestination?.id)
        assertTrue(nav(c).navigateUp())
        idle()
        rebuild(c)

        // The requested screen was left, so the intent extra must not open it again.
        assertEquals(R.id.settingsFragment, nav(c).currentDestination?.id)
        assertEquals(R.id.settingsFragment, nav(c).graph.startDestination)
        assertFalse(nav(c).navigateUp())
        assertFalse(c.get().isFinishing)
        c.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertTrue(c.get().isFinishing)
    }
}
