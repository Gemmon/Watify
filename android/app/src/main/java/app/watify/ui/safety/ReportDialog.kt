package app.watify.ui.safety

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.safety.ReportReason
import app.watify.data.safety.ReportTarget
import app.watify.data.safety.SafetyRepository
import app.watify.data.safety.reasonsFor
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.LinkButton
import app.watify.ui.common.REPORT_DETAILS_MAX
import app.watify.ui.common.codePointLength
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the user is about to report. */
data class ReportSubject(val target: ReportTarget, val id: String)

data class ReportUiState(
    val reason: ReportReason = ReportReason.Abuse,
    val details: String = "",
    val isSending: Boolean = false,
    val isSent: Boolean = false,
    val error: String? = null,
)

/** Reporting one thing: C3 in docs/mobile/android-contract.md. */
class ReportViewModel(
    private val subject: ReportSubject,
    private val safety: SafetyRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ReportUiState())
    val uiState: StateFlow<ReportUiState> = _uiState.asStateFlow()

    fun onReasonChange(reason: ReportReason) = _uiState.update { it.copy(reason = reason, error = null) }
    fun onDetailsChange(text: String) = _uiState.update { it.copy(details = text, error = null) }

    fun send() {
        val s = _uiState.value
        if (s.isSending || s.isSent || s.details.codePointLength() > REPORT_DETAILS_MAX) return
        _uiState.update { it.copy(isSending = true, error = null) }
        viewModelScope.launch {
            val result = safety.report(subject.target, subject.id, s.reason, s.details.trim().ifEmpty { null })
            _uiState.update {
                when (result) {
                    is ApiResult.Success -> it.copy(isSending = false, isSent = true)
                    is ApiResult.Failure -> it.copy(isSending = false, error = translator.translate(result.failure))
                }
            }
        }
    }
}

@Composable
fun ReportDialog(subject: ReportSubject, viewModel: ReportViewModel, onClose: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    if (state.isSent) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(R.string.report_thank_you)) },
            text = { Text(stringResource(R.string.report_a_moderator_will_look_at)) },
            confirmButton = { LinkButton(onClick = onClose) { Text(stringResource(R.string.report_close)) } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(subject.target.labelRes)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Column(Modifier.selectableGroup()) {
                    reasonsFor(subject.target).forEach { reason ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = reason == state.reason,
                                    enabled = !state.isSending,
                                    role = Role.RadioButton,
                                    onClick = { viewModel.onReasonChange(reason) },
                                )
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = reason == state.reason, onClick = null)
                            Text(stringResource(reason.labelRes), Modifier.padding(start = 8.dp))
                        }
                    }
                }
                OutlinedTextField(
                    value = state.details,
                    onValueChange = viewModel::onDetailsChange,
                    label = { Text(stringResource(R.string.report_details_optional)) },
                    minLines = 2,
                    enabled = !state.isSending,
                    isError = state.details.codePointLength() > REPORT_DETAILS_MAX,
                    supportingText = { Text(stringResource(R.string.common_character_count, state.details.codePointLength(), REPORT_DETAILS_MAX)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                state.error?.let { ErrorMessage(it) }
            }
        },
        confirmButton = {
            LinkButton(onClick = viewModel::send, enabled = !state.isSending) {
                Text(if (state.isSending) stringResource(R.string.common_sending) else stringResource(R.string.navigation_report))
            }
        },
        dismissButton = { LinkButton(onClick = onClose) { Text(stringResource(R.string.common_cancel)) } },
    )
}
