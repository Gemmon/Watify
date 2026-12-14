package app.watify.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The state of the engine in the service, for the screens in the same process. */
class PlayerStateHolder {
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    fun publish(state: PlayerUiState) {
        _state.value = state
    }
}
