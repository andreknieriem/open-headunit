package com.andrerinas.openheadunit.aap

import android.app.Application
import android.content.Context
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SettingsBackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The saved choice, the device's automotive feature and the session snapshot, end to end. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class AudioRoutingSettingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun automotive(on: Boolean) =
        shadowOf(context.packageManager).setSystemFeature(AudioRoutingPolicy.FEATURE_AUTOMOTIVE, on)

    @Test fun `an existing install is automatic and keeps streams on an ordinary head unit`() {
        val settings = Settings(context)
        assertEquals(AudioRoutingPolicy.Mode.AUTO, settings.audioRouting)
        assertFalse(settings.isAutomotiveDevice)
        assertFalse(settings.usesCarAudioUsages)
        assertFalse(AudioSessionConfig.from(settings).carAudioUsages)
    }

    @Test fun `automatic picks car usages on an automotive device`() {
        automotive(true)
        val settings = Settings(context)
        assertTrue(settings.isAutomotiveDevice)
        assertTrue(settings.usesCarAudioUsages)
        assertTrue(AudioSessionConfig.from(settings).carAudioUsages)
    }

    @Test fun `android streams wins on an automotive device`() {
        automotive(true)
        val settings = Settings(context).apply { audioRouting = AudioRoutingPolicy.Mode.STREAMS }
        assertFalse(settings.usesCarAudioUsages)
    }

    @Test fun `car usages can be chosen on an ordinary head unit`() {
        val settings = Settings(context).apply { audioRouting = AudioRoutingPolicy.Mode.CAR_USAGES }
        assertTrue(settings.usesCarAudioUsages)
    }

    @Test fun `changing the routing needs a new audio session and survives a backup`() {
        val settings = Settings(context)
        val before = AudioSessionConfig.from(settings)
        settings.audioRouting = AudioRoutingPolicy.Mode.CAR_USAGES
        val after = AudioSessionConfig.from(settings)
        assertTrue(before != after)
        // Nothing else in the snapshot moves: the stream fields keep their saved values.
        assertEquals(before, after.copy(carAudioUsages = before.carAudioUsages))
        assertEquals(SettingsBackupManager.ValueType.INT, SettingsBackupManager.backupKeys["audio-routing"])
    }
}
