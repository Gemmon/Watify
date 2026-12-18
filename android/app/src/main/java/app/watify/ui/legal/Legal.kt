package app.watify.ui.legal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.watify.R
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.core.settings.AppLanguage
import app.watify.core.settings.currentLanguage
import app.watify.data.legal.LegalDoc
import app.watify.data.legal.LegalRepository
import app.watify.ui.common.ErrorScreen
import app.watify.ui.common.exceptBottom
import app.watify.ui.common.listPadding
import app.watify.ui.common.LoadingBox
import app.watify.ui.menu.BackButton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LegalUiState(val blocks: List<TextBlock> = emptyList(), val error: String? = null)

class LegalViewModel(
    private val doc: LegalDoc,
    private val legal: LegalRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LegalUiState())
    val uiState: StateFlow<LegalUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        _uiState.value = LegalUiState()
        viewModelScope.launch {
            _uiState.value = when (val result = legal.text(doc)) {
                is ApiResult.Success -> LegalUiState(blocks = parseMarkdown(result.value))
                is ApiResult.Failure -> LegalUiState(error = translator.translate(result.failure))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegalScreen(title: String, viewModel: LegalViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val showLanguageNotice = currentLanguage(LocalContext.current) != AppLanguage.English
    Scaffold(
        topBar = { TopAppBar(title = { Text(title) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        val content = Modifier.fillMaxSize().padding(padding)
        val error = state.error
        when {
            error != null -> ErrorScreen(error, onRetry = viewModel::load, modifier = content)
            state.blocks.isEmpty() -> LoadingBox(content)
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding.exceptBottom()),
                contentPadding = listPadding(padding, top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showLanguageNotice) item { Text(stringResource(R.string.legal_english_only)) }
                items(state.blocks) { Block(it) }
            }
        }
    }
}

@Composable
private fun Block(block: TextBlock) {
    val text = styled(block.text)
    when (block.kind) {
        TextBlock.Kind.Title -> Text(
            text,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        TextBlock.Kind.Heading -> Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        TextBlock.Kind.Item -> Row {
            Text(block.marker, Modifier.width(28.dp))
            Text(text)
        }
        TextBlock.Kind.Paragraph -> Text(text)
    }
}
