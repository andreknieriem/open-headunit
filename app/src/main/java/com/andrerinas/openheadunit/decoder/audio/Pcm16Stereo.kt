package com.andrerinas.openheadunit.decoder.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Copy a transport-owned PCM16 payload into reusable mixer-owned storage. */
internal object Pcm16Stereo {
    fun decode(source: ByteArray, offset: Int, frames: Int, destination: ShortArray) {
        require(offset in 0..source.size && frames >= 0 &&
            frames <= (source.size - offset) / 4 && frames <= destination.size / 2)
        // A loop per sample here ran on the read thread for every packet; one view read does the same copy.
        ByteBuffer.wrap(source, offset, frames * 4).order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer().get(destination, 0, frames * 2)
    }
}
