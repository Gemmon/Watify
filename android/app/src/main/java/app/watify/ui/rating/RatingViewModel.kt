package app.watify.ui.rating

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.watify.core.ApiResult
import app.watify.core.error.ErrorTranslator
import app.watify.data.account.AccountRepository
import app.watify.data.account.SessionState
import app.watify.data.ratings.RatingsRepository
import app.watify.data.recordings.Recording
import app.watify.ui.common.RATING_VALUES
import app.watify.ui.common.SocialEffect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RatingUiState(
    /** null ⇔ count == 0. */
    val average: Double? = null,
    val count: Int = 0,
    /** Zawsze null, gdy sesja ≠ LoggedIn. */
    val myRating: Double? = null,
    val isSaving: Boolean = false,
    val error: String? = null,
    /** Sesja == Guest. */
    val isGuest: Boolean = false,
)

/** Ocena nagrania — RT w docs/mobile-spec.md. */
class RatingViewModel(
    private val recordingId: String,
    private val ratings: RatingsRepository,
    private val account: AccountRepository,
    private val translator: ErrorTranslator,
) : ViewModel() {
    private val _uiState = MutableStateFlow(RatingUiState())
    val uiState: StateFlow<RatingUiState> = _uiState.asStateFlow()

    private val _effects = Channel<SocialEffect>(Channel.BUFFERED)
    val effects: Flow<SocialEffect> = _effects.receiveAsFlow()

    /**
     * Ostatnia znana własna ocena (z nagrania albo z zapisu). Pokazywana tylko przy sesji LoggedIn;
     * czyszczona po wyjściu z LoggedIn (inny użytkownik nie może zobaczyć cudzej oceny).
     */
    private var knownMyRating: Double? = null

    init {
        viewModelScope.launch {
            var previous: SessionState? = null
            account.session.collect { session ->
                if (previous is SessionState.LoggedIn && session !is SessionState.LoggedIn) knownMyRating = null
                previous = session
                // RT3, RT12: ocena tylko dla zalogowanego; średnia i liczba bez zmian.
                _uiState.update { it.copy(myRating = visibleMyRating(session), isGuest = session == SessionState.Guest) }
            }
        }
    }

    /** Dane nagrania z RecordingViewModel (ekran woła przy każdej zmianie obiektu). */
    fun onRecording(recording: Recording) {
        knownMyRating = recording.myRating
        // RT2, RT3, RT11. Trwający zapis (isSaving) i tak ustawi stan po odpowiedzi.
        _uiState.update {
            it.copy(
                average = recording.ratingAverage.takeIf { recording.ratingCount > 0 },
                count = recording.ratingCount,
                myRating = visibleMyRating(account.session.value),
                error = null,
            )
        }
    }

    fun rate(value: Double) {
        if (value !in RATING_VALUES) return // RT9
        when (account.session.value) {
            SessionState.Loading -> return // RT5
            SessionState.Guest -> {
                _effects.trySend(SocialEffect.RequireLogin) // RT4
                return
            }
            is SessionState.LoggedIn -> Unit
        }
        if (_uiState.value.isSaving) return // RT8
        _uiState.update { it.copy(isSaving = true, error = null) } // RT6, RT10
        viewModelScope.launch {
            when (val result = ratings.rate(recordingId, value)) {
                is ApiResult.Success -> {
                    val stats = result.value
                    knownMyRating = stats.myRating
                    _uiState.update {
                        it.copy(
                            average = stats.ratingAverage.takeIf { stats.ratingCount > 0 },
                            count = stats.ratingCount,
                            myRating = visibleMyRating(account.session.value),
                            isSaving = false,
                        )
                    }
                }
                // RT7: dane bez zmian.
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isSaving = false, error = translator.translate(result.failure))
                }
            }
        }
    }

    private fun visibleMyRating(session: SessionState): Double? =
        if (session is SessionState.LoggedIn) knownMyRating else null
}
