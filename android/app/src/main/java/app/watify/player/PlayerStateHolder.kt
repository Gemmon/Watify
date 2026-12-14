package app.watify.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** SV2: stan silnika z serwisu, do odczytu przez UI (ten sam proces). */
class PlayerStateHolder {
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    fun publish(state: PlayerUiState) {
        _state.value = state
    }
}
