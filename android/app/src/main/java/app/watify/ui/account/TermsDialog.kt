package app.watify.ui.account

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.legal.LegalDoc
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class TermsUiState(val isSending: Boolean = false, val error: String? = null, val isAccepted: Boolean = false)

/** Accepting the current terms with an account that has not done so yet (U7). */
class TermsViewModel(
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(TermsUiState())
    val uiState: StateFlow<TermsUiState> = _uiState.asStateFlow()

    fun start() {
        _uiState.value = TermsUiState()
    }

    fun accept() {
        if (_uiState.value.isSending) return
        _uiState.value = TermsUiState(isSending = true)
        viewModelScope.launch {
            val result = when (val version = account.currentTermsVersion()) {
                is ApiResult.Failure -> version
                is ApiResult.Success -> account.acceptTerms(version.value)
            }
            _uiState.value = when (result) {
                is ApiResult.Success -> TermsUiState(isAccepted = true)
                is ApiResult.Failure -> TermsUiState(error = translator.translate(result.failure))
            }
        }
    }
}

@Composable
fun TermsDialog(
    viewModel: TermsViewModel,
    onAccepted: () -> Unit,
    onOpenLegal: (LegalDoc) -> Unit,
    onDismiss: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val accepted by rememberUpdatedState(onAccepted)
    LaunchedEffect(viewModel) { viewModel.start() }
    LaunchedEffect(state.isAccepted) { if (state.isAccepted) accepted() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Terms of use") },
        text = {
            Column {
                Text("To upload and create playlists you have to accept the current terms of use and the copyright policy.")
                LinkButton(onClick = { onOpenLegal(LegalDoc.Terms) }) { Text("Read the terms of use") }
                LinkButton(onClick = { onOpenLegal(LegalDoc.Copyright) }) { Text("Read the copyright policy") }
                state.error?.let { ErrorMessage(it) }
            }
        },
        confirmButton = {
            LinkButton(onClick = viewModel::accept, enabled = !state.isSending) {
                Text(if (state.isSending) "Sending…" else "I accept")
            }
        },
        dismissButton = { LinkButton(onClick = onDismiss) { Text("Not now") } },
    )
}
