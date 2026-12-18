package app.watify.ui.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.data.update.CheckOutcome
import app.watify.data.update.ReleaseInfo
import app.watify.data.update.UpdateChecker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the "Check for updates" row of Settings shows (V6). */
enum class CheckStatus { Idle, Checking, UpToDate, Failed }

data class UpdateUiState(
    /** The dialog of V3 is open for this release. */
    val offer: ReleaseInfo? = null,
    /** A newer release is known; Settings offers it even after the dialog was closed. */
    val available: ReleaseInfo? = null,
    val status: CheckStatus = CheckStatus.Idle,
)

/** The update check (V1 to V6 in docs/mobile/android-contract.md), in the scope of the activity. */
class UpdateViewModel(private val checker: UpdateChecker) : ViewModel() {
    private val _uiState = MutableStateFlow(UpdateUiState())
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    /** V1, V2: at start and when the app comes to the foreground; says nothing unless there is an update. */
    fun onForeground() {
        viewModelScope.launch {
            when (val outcome = checker.checkIfDue()) {
                is CheckOutcome.Available -> _uiState.update { it.copy(offer = outcome.release, available = outcome.release) }
                CheckOutcome.UpToDate -> _uiState.update { it.copy(available = null) }
                CheckOutcome.Skipped, CheckOutcome.Failed -> Unit
            }
        }
    }

    /** V6: "Check for updates". */
    fun checkNow() {
        if (_uiState.value.status == CheckStatus.Checking) return
        _uiState.update { it.copy(status = CheckStatus.Checking) }
        viewModelScope.launch {
            when (val outcome = checker.checkNow()) {
                is CheckOutcome.Available ->
                    _uiState.update { it.copy(status = CheckStatus.Idle, offer = outcome.release, available = outcome.release) }
                CheckOutcome.UpToDate, CheckOutcome.Skipped ->
                    _uiState.update { it.copy(status = CheckStatus.UpToDate, available = null) }
                CheckOutcome.Failed -> _uiState.update { it.copy(status = CheckStatus.Failed) }
            }
        }
    }

    /** V5: "Later" on the dialog. */
    fun later() {
        val release = _uiState.value.offer ?: return
        _uiState.update { it.copy(offer = null) }
        viewModelScope.launch { checker.later(release) }
    }

    /** Back on the dialog (V3): closes it and stores nothing. */
    fun dismiss() = _uiState.update { it.copy(offer = null) }
}
