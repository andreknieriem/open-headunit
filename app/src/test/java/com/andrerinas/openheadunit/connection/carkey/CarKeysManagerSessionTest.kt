package com.andrerinas.openheadunit.connection.carkey

import android.app.Application
import com.andrerinas.openheadunit.connection.carkey.fyt.CarFYTReceiver
import com.andrerinas.openheadunit.connection.carkey.ola.OlaVolumeReceiver
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class CarKeysManagerSessionTest {

    @Test
    fun `a session wants every session-scoped receiver`() {
        assertTrue(CarKeysManager.wantsSessionReceiver(servesLearning = true, sessionActive = true, learning = false, servesCarPlay = true, carPlaySession = false))
        assertTrue(CarKeysManager.wantsSessionReceiver(servesLearning = false, sessionActive = true, learning = true, servesCarPlay = true, carPlaySession = false))
    }

    @Test
    fun `the keymap screen with no session wants only a receiver that serves learning`() {
        assertTrue(CarKeysManager.wantsSessionReceiver(servesLearning = true, sessionActive = false, learning = true, servesCarPlay = true, carPlaySession = false))
        assertFalse(CarKeysManager.wantsSessionReceiver(servesLearning = false, sessionActive = false, learning = true, servesCarPlay = true, carPlaySession = false))
    }

    @Test
    fun `nothing wants a session-scoped receiver with no session and no learning`() {
        assertFalse(CarKeysManager.wantsSessionReceiver(servesLearning = true, sessionActive = false, learning = false, servesCarPlay = true, carPlaySession = false))
        assertFalse(CarKeysManager.wantsSessionReceiver(servesLearning = false, sessionActive = false, learning = false, servesCarPlay = true, carPlaySession = false))
    }

    @Test
    fun `a CarPlay session skips a receiver that does not serve CarPlay`() {
        assertFalse(wants(servesCarPlay = false, carPlaySession = true, sessionActive = true))
        assertTrue(wants(servesCarPlay = true, carPlaySession = true, sessionActive = true))
    }

    @Test
    fun `an Android Auto session keeps every receiver, serving CarPlay or not`() {
        assertTrue(wants(servesCarPlay = false, carPlaySession = false, sessionActive = true))
        assertTrue(wants(servesCarPlay = true, carPlaySession = false, sessionActive = true))
    }

    @Test
    fun `learning still wants a receiver that serves learning, in any session kind`() {
        assertTrue(wants(servesCarPlay = false, carPlaySession = true, sessionActive = true, servesLearning = true, learning = true))
        assertFalse(wants(servesCarPlay = false, carPlaySession = true, sessionActive = true, servesLearning = false, learning = true))
    }

    @Test
    fun `the Ola volume receiver declares that it does not serve CarPlay`() {
        assertFalse(OlaVolumeReceiver().servesCarPlay)
        assertTrue(CarFYTReceiver().servesCarPlay)
    }

    private fun wants(
        servesCarPlay: Boolean, carPlaySession: Boolean, sessionActive: Boolean,
        servesLearning: Boolean = true, learning: Boolean = false,
    ) = CarKeysManager.wantsSessionReceiver(servesLearning, sessionActive, learning, servesCarPlay, carPlaySession)
}
