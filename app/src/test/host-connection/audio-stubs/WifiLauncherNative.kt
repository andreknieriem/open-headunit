package com.andrerinas.openheadunit.connection.wifi.modes

import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy

/** Network creation is outside the observer test; retain the selected production strategy. */
class WifiLauncherNative(val strategy: NativeStrategy) {
    val handshakeManager: NativeHandshakeRecorder? = NativeHandshakeRecorder()
    fun onSessionSecured() {}
}

/** Counts the wake pokes the service asks of a started arm. */
class NativeHandshakeRecorder { var started = true; var pokes = 0; fun isStarted() = started; fun triggerPoke() { pokes++ } }
