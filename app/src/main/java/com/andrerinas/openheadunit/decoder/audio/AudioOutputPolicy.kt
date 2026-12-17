package com.andrerinas.openheadunit.decoder.audio

internal object AudioOutputPolicy {
    // AAudio defaults to USAGE_MEDIA. Leave every other stream (including vendor ids) with
    // AudioTrack, which can preserve the user's legacy stream routing and attached effects.
    // API 26/27 also need AAudio state-machine workarounds this backend does not implement.
    // With car usages only the media usage qualifies: guidance's legacy stream is STREAM_MUSIC as
    // well, and AAudio would play it as media.
    fun useAAudio(
        sdk: Int,
        stream: Int,
        attachHwDsp: Boolean,
        enabled: Boolean,
        carUsage: AudioRoutingPolicy.CarUsage? = null
    ): Boolean =
        enabled && sdk >= 28 && stream == 3 && !attachHwDsp && carUsage?.isMedia != false
}
