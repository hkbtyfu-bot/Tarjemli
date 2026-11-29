package com.tarjemli.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class UiState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val hasRegion: Boolean = false,
    val status: String = ""
)

/** Shared, process-wide state that the UI observes and the service updates. */
object AppState {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun update(block: (UiState) -> UiState) {
        _state.update(block)
    }
}
