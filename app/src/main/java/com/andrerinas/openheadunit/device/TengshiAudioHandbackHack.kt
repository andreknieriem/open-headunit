package com.andrerinas.openheadunit.device

import com.andrerinas.openheadunit.utils.TsMainUiAudioChannel

/** Lets the app ask Tengshi's MainUI for the speakers. Does nothing on a unit without MainUI. */
internal class TengshiAudioHandbackHack : DeviceHack {
    override val id = ID

    override fun start() {
        TsMainUiAudioChannel.handbackEnabled = true
    }

    override fun stop() {
        TsMainUiAudioChannel.handbackEnabled = false
        TsMainUiAudioChannel.cancel()
    }

    companion object {
        const val ID = "tengshi_mainui.audio_handback"
    }
}
