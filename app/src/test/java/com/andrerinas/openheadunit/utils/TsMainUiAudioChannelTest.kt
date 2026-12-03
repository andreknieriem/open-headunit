package com.andrerinas.openheadunit.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TsMainUiAudioChannelTest {

    @Test
    fun `restores Android audio only when MainUI is present and Audio Sink is enabled`() {
        assertTrue(TsMainUiAudioChannel.shouldRestore(mainUiPresent = true, audioSinkEnabled = true))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = true, audioSinkEnabled = false))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = false, audioSinkEnabled = true))
        assertFalse(TsMainUiAudioChannel.shouldRestore(mainUiPresent = false, audioSinkEnabled = false))
    }
}
