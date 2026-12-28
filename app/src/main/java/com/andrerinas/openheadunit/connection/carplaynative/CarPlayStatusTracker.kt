package com.andrerinas.openheadunit.connection.carplaynative

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide CarPlay connection status for Home and status-pill coordination.
 * Mirrors [com.andrerinas.openheadunit.connection.ConnectionStageTracker] without forcing
 * lazy initialization of the native/wireless CarPlay managers.
 */
object CarPlayStatusTracker {

    data class State(
        val connecting: Boolean = false,
        val live: Boolean = false,
        val listening: Boolean = false,
        val deviceName: String? = null,
    ) {
        val activeOrConnecting: Boolean get() = live || connecting
    }

    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    fun setListening(listening: Boolean) {
        _state.update { it.copy(listening = listening) }
    }

    fun beginConnecting(deviceName: String?) {
        val clean = deviceName?.trim()?.takeIf { it.isNotEmpty() }
        _state.update { current ->
            if (current.live) current
            else current.copy(connecting = true, deviceName = clean ?: current.deviceName)
        }
    }

    fun setLive(live: Boolean, deviceName: String? = null) {
        val clean = deviceName?.trim()?.takeIf { it.isNotEmpty() }
        _state.update { current ->
            if (live) {
                current.copy(connecting = false, live = true, deviceName = clean ?: current.deviceName)
            } else {
                current.copy(connecting = false, live = false, deviceName = null)
            }
        }
    }

    fun clearConnecting() {
        _state.update { current ->
            if (current.live) current.copy(connecting = false)
            else current.copy(connecting = false, deviceName = null)
        }
    }

    fun clear() {
        _state.value = State()
    }
}
