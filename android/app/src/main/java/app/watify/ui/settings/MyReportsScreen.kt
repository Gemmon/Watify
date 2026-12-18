package app.watify.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.Page
import app.watify.data.safety.ReportStatus
import app.watify.data.safety.ReportTarget
import app.watify.data.safety.SubmittedReport
import app.watify.ui.common.CenteredMessage
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.LoadingBox
import app.watify.ui.common.PagedState
import app.watify.ui.common.Pager
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.formatDate
import app.watify.ui.common.listPadding
import app.watify.ui.menu.BackButton
import app.watify.ui.tracks.ListFooter
import app.watify.ui.tracks.LoadMoreEffect
import kotlinx.coroutines.flow.StateFlow

/** The reports the signed-in user filed, page by page (C7, rules L1 to L3). */
class MyReportsViewModel(
    translator: ErrorTranslator,
    fetch: suspend (cursor: String?) -> ApiResult<Page<SubmittedReport>>,
) : ViewModel() {
    private val pager = Pager(viewModelScope, translator, key = SubmittedReport::id, fetch = fetch)
    val uiState: StateFlow<PagedState<SubmittedReport>> = pager.state

    init {
        pager.start()
    }

    fun refresh() = pager.refresh()
    fun retry() = pager.retry()
    fun loadMore() = pager.loadMore()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyReportsScreen(viewModel: MyReportsViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    LoadMoreEffect(listState, state, onLoadMore = viewModel::loadMore)
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.settings_my_reports)) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding.exceptBottom()),
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = listPadding(padding, top = 16.dp)) {
                when {
                    state.items.isEmpty() && state.error != null -> item {
                        ErrorScreen(state.error.orEmpty(), onRetry = viewModel::retry, modifier = Modifier.fillParentMaxSize())
                    }
                    state.items.isEmpty() && state.endReached -> item {
                        CenteredMessage(stringResource(R.string.settings_no_reports), Modifier.fillParentMaxSize())
                    }
                    state.items.isEmpty() -> item { LoadingBox(Modifier.fillParentMaxSize()) }
                    else -> {
                        items(state.items, key = { it.id }) { report -> ReportRow(report) }
                        item(key = "footer") { ListFooter(state, onRetry = viewModel::loadMore) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportRow(report: SubmittedReport) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(
                    R.string.settings_report_target,
                    stringResource(report.target.noun()),
                    report.targetLabel ?: stringResource(R.string.settings_report_content_unavailable),
                ),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                formatDate(report.submittedAtMillis),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(stringResource(report.status.labelRes()), style = MaterialTheme.typography.bodyMedium)
    }
}

private fun ReportTarget.noun(): Int = when (this) {
    ReportTarget.Track -> R.string.settings_report_target_track
    ReportTarget.Comment -> R.string.settings_report_target_comment
    ReportTarget.User -> R.string.settings_report_target_profile
    ReportTarget.Playlist -> R.string.settings_report_target_playlist
}

private fun ReportStatus.labelRes(): Int = when (this) {
    ReportStatus.Open -> R.string.settings_report_open
    ReportStatus.ActionTaken -> R.string.settings_report_action_taken
    ReportStatus.NoAction -> R.string.settings_report_no_action
}
