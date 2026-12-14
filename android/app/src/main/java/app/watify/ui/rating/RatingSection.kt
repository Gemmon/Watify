package app.watify.ui.rating

import app.watify.ui.common.WatCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watify.ui.common.ErrorMessage
import app.watify.ui.common.formatAverage
import app.watify.ui.common.formatRatingValue
import app.watify.ui.common.ratingsLabel

/** Średnia z liczbą ocen + własna ocena gwiazdkami (StarRating) — sekcja „Ekrany i sloty” w spec. */
@Composable
fun RatingSection(viewModel: RatingViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    WatCard(modifier) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Ocena",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.semantics { heading() },
        )

        val average = state.average
        if (average != null && state.count > 0) {
            val avg = formatAverage(average)
            val count = ratingsLabel(state.count)
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.clearAndSetSemantics { contentDescription = "Średnia ocena $avg z 5, $count" },
            ) {
                Text(
                    avg,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                Text("z 5 · $count", style = MaterialTheme.typography.bodyMedium, color = muted)
            }
        } else {
            Text("Brak ocen — bądź pierwszy.", style = MaterialTheme.typography.bodyMedium, color = muted)
        }

        val myRating = state.myRating
        Text(
            when {
                state.isSaving -> "Zapisywanie…"
                myRating != null -> "Twoja ocena: ${formatRatingValue(myRating)}"
                else -> "Oceń nagranie"
            },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        StarRating(
            value = myRating,
            onRate = viewModel::rate,
            label = if (myRating != null) "Twoja ocena nagrania" else "Oceń nagranie",
            enabled = !state.isSaving,
        )
        if (state.isGuest) {
            Text("Wybór oceny przeniesie Cię do logowania.", style = MaterialTheme.typography.bodySmall, color = muted)
        }
        state.error?.let { ErrorMessage(it) }
    }
    }
}
