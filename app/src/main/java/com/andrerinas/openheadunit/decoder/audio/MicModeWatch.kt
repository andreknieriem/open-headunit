package com.andrerinas.openheadunit.decoder.audio

import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.andrerinas.openheadunit.utils.AppLog
import java.util.concurrent.Executor

/** Its own object, so a device below API 31 never loads these listener types. */
@RequiresApi(Build.VERSION_CODES.S)
internal object MicModeWatch {
    fun open(audio: AudioManager): MicModeLog {
        val log = MicModeLog(
            clock = { SystemClock.elapsedRealtime() },
            mode = { audio.mode },
            comm = { audio.communicationDevice?.type ?: -1 },
            sink = { AppLog.i(it) },
        )
        // The callbacks only log, so they run on the caller's thread.
        val direct = Executor { it.run() }
        runCatching {
            val listener = AudioManager.OnModeChangedListener { log.modeChanged(it) }
            audio.addOnModeChangedListener(direct, listener)
            log.onClose { audio.removeOnModeChangedListener(listener) }
        }
        runCatching {
            val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
                log.commChanged(runCatching { device?.type }.getOrNull() ?: -1)
            }
            audio.addOnCommunicationDeviceChangedListener(direct, listener)
            log.onClose { audio.removeOnCommunicationDeviceChangedListener(listener) }
        }
        log.atOpen()
        return log
    }
}
