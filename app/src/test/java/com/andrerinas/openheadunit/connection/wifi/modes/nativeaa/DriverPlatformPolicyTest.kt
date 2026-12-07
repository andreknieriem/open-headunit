package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriverPlatformPolicyTest {

    @Test
    fun `disabled CarPlay always resolves to Android Auto`() {
        assertEquals(
            DriverPlatformPolicy.Platform.ANDROID_AUTO,
            DriverPlatformPolicy.detectPlatform(
                mac = "AA:BB:CC:DD:EE:01",
                name = "Andre's iPhone",
                uuids = listOf("00000000-deca-fade-deca-deafdecacafe"),
                knownCarPlayMacs = listOf("AA:BB:CC:DD:EE:01"),
                provenAaMacs = emptyList(),
                carPlayEnabled = false,
                androidAutoEnabled = true,
            ),
        )
    }

    @Test
    fun `disabled Android Auto always resolves to CarPlay`() {
        assertEquals(
            DriverPlatformPolicy.Platform.CARPLAY,
            DriverPlatformPolicy.detectPlatform(
                mac = "AA:BB:CC:DD:EE:02",
                name = "Galaxy S24",
                uuids = emptyList(),
                knownCarPlayMacs = emptyList(),
                provenAaMacs = listOf("AA:BB:CC:DD:EE:02"),
                carPlayEnabled = true,
                androidAutoEnabled = false,
            ),
        )
    }

    @Test
    fun `known CarPlay MAC beats name and UUID heuristics`() {
        assertEquals(
            DriverPlatformPolicy.Platform.CARPLAY,
            DriverPlatformPolicy.detectPlatform(
                mac = "aa:bb:cc:dd:ee:03",
                name = "Work Phone",
                uuids = emptyList(),
                knownCarPlayMacs = listOf("AA:BB:CC:DD:EE:03"),
                provenAaMacs = emptyList(),
                carPlayEnabled = true,
                androidAutoEnabled = true,
            ),
        )
    }

    @Test
    fun `proven AA MAC stays Android Auto even if renamed`() {
        assertEquals(
            DriverPlatformPolicy.Platform.ANDROID_AUTO,
            DriverPlatformPolicy.detectPlatform(
                mac = "AA:BB:CC:DD:EE:04",
                name = "iPhone Killer",
                uuids = emptyList(),
                knownCarPlayMacs = emptyList(),
                provenAaMacs = listOf("aa:bb:cc:dd:ee:04"),
                carPlayEnabled = true,
                androidAutoEnabled = true,
            ),
        )
    }

    @Test
    fun `Apple iAP2 UUID detects iPhone regardless of custom device name`() {
        assertEquals(
            DriverPlatformPolicy.Platform.CARPLAY,
            DriverPlatformPolicy.detectPlatform(
                mac = "AA:BB:CC:DD:EE:05",
                name = "Andre",
                uuids = listOf("0000111F-0000-1000-8000-00805F9B34FB", "00000000-DECA-FADE-DECA-DEAFDECACAFE"),
                knownCarPlayMacs = emptyList(),
                provenAaMacs = emptyList(),
                carPlayEnabled = true,
                androidAutoEnabled = true,
            ),
        )
    }

    @Test
    fun `iPhone device name detects CarPlay when UUIDs are not cached yet`() {
        assertEquals(
            DriverPlatformPolicy.Platform.CARPLAY,
            DriverPlatformPolicy.detectPlatform(
                mac = "AA:BB:CC:DD:EE:06",
                name = "iPhone 15 Pro",
                uuids = null,
                knownCarPlayMacs = emptyList(),
                provenAaMacs = emptyList(),
                carPlayEnabled = true,
                androidAutoEnabled = true,
            ),
        )
    }

    @Test
    fun `generic phone without Apple signals defaults to Android Auto`() {
        assertEquals(
            DriverPlatformPolicy.Platform.ANDROID_AUTO,
            DriverPlatformPolicy.detectPlatform(
                mac = "AA:BB:CC:DD:EE:07",
                name = "Pixel 9",
                uuids = listOf("0000111f-0000-1000-8000-00805f9b34fb"),
                knownCarPlayMacs = emptyList(),
                provenAaMacs = emptyList(),
                carPlayEnabled = true,
                androidAutoEnabled = true,
            ),
        )
    }

    @Test
    fun `CarPlay deferral respects prompt hold and timed hold window`() {
        assertTrue(DriverPlatformPolicy.shouldDeferCarPlay(promptHeld = true, nowMs = 5000L, holdUntilMs = 0L))
        assertTrue(DriverPlatformPolicy.shouldDeferCarPlay(promptHeld = false, nowMs = 5000L, holdUntilMs = 10_000L))
        assertFalse(DriverPlatformPolicy.shouldDeferCarPlay(promptHeld = false, nowMs = 10_000L, holdUntilMs = 10_000L))
    }
}
