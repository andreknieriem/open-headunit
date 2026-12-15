package com.andrerinas.openheadunit.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TsMainUiAudioChannelTest {

    @Test
    fun `restores Android audio only when MainUI is present and Audio Sink is enabled`() {
        assertTrue(TsMainUiAudioChannel.shouldRestore(mainUiPresent = true, audioSinkEnabled = true, handbackEnabled = true))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = true, audioSinkEnabled = false, handbackEnabled = true))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = false, audioSinkEnabled = true, handbackEnabled = true))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = false, audioSinkEnabled = false, handbackEnabled = true))
    }

    // #1431: some MainUI builds start HOME on CLOSEMEDIA, so a plain resume must send nothing by default.
    @Test
    fun `sends nothing unless the user turned the handback on`() {
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = true, audioSinkEnabled = true, handbackEnabled = false))
        assertFalse(TsMainUiAudioChannel.handbackEnabled)
    }
}
