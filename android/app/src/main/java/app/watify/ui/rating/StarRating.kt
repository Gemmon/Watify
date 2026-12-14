package app.watify.ui.rating

import app.watify.ui.theme.isDark
import app.watify.ui.theme.Ink600
import app.watify.ui.theme.Ink300
import app.watify.ui.theme.Accent500
import app.watify.ui.theme.Accent400
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.watify.ui.common.starsText
import kotlin.math.roundToInt

private const val STARS = 5
private const val MIN = 0.5f
private const val MAX = 5f

/** Liczba kroków między końcami zakresu 0,5–5 co 0,5 (10 wartości → 8 kroków pośrednich). */
private const val STEPS = 8

/**
 * Ocena 0,5–5 w gwiazdkach z połówkami: dotknięcie lewej / prawej połowy gwiazdki od razu wybiera
 * ocenę (bez zmiany przy tej samej wartości).
 *
 * TalkBack: jeden węzeł semantyki — [label], stan [starsText] albo „Brak oceny”, zakres 0,5–5
 * z krokiem 0,5 i akcja setProgress (regulacja góra/dół), wynik zaokrąglany do 0,5.
 */
@Composable
fun StarRating(
    value: Double?,
    onRate: (Double) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    starSize: Dp = 40.dp,
) {
    val currentValue by rememberUpdatedState(value)
    val currentOnRate by rememberUpdatedState(onRate)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    fun commit(v: Double) {
        if (v != currentValue) currentOnRate(v)
    }

    Row(
        modifier
            .alpha(if (enabled) 1f else 0.5f)
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = value?.let(::starsText) ?: "Brak oceny"
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = (value?.toFloat() ?: MIN).coerceIn(MIN, MAX),
                    range = MIN..MAX,
                    steps = STEPS,
                )
                if (enabled) {
                    setProgress { target ->
                        if (target.isNaN()) return@setProgress false
                        commit(((target * 2).roundToInt() / 2.0).coerceIn(MIN.toDouble(), MAX.toDouble()))
                        true
                    }
                } else {
                    disabled()
                }
            }
            .pointerInput(enabled, rtl) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val width = size.width.toFloat()
                    if (width <= 0f) return@detectTapGestures
                    val x = if (rtl) width - offset.x else offset.x
                    val starWidth = width / STARS
                    val index = (x / starWidth).toInt().coerceIn(0, STARS - 1)
                    val leftHalf = x - index * starWidth < starWidth / 2
                    commit(index + if (leftHalf) 0.5 else 1.0)
                }
            },
    ) {
        val shown = value ?: 0.0
        repeat(STARS) { i ->
            Star(fill = (shown - i).coerceIn(0.0, 1.0).toFloat(), size = starSize)
        }
    }
}

/** Jedna gwiazdka: tło i wypełnienie przycięte do [fill] (0, ½ lub 1) szerokości. */
@Composable
private fun Star(fill: Float, size: Dp) {
    Box(Modifier.size(size)) {
        Icon(
            Icons.Filled.Star,
            contentDescription = null,
            // Web: puste text-ink-300 / dark:text-ink-600, wypełnione accent-500 / dark:accent-400.
            tint = if (MaterialTheme.colorScheme.isDark) Ink600 else Ink300,
            modifier = Modifier.size(size),
        )
        if (fill > 0f) {
            Icon(
                Icons.Filled.Star,
                contentDescription = null,
                tint = if (MaterialTheme.colorScheme.isDark) Accent400 else Accent500,
                modifier = Modifier.size(size).drawWithContent {
                    val right = if (layoutDirection == LayoutDirection.Rtl) this.size.width else this.size.width * fill
                    val left = if (layoutDirection == LayoutDirection.Rtl) this.size.width * (1 - fill) else 0f
                    clipRect(left = left, right = right) { this@drawWithContent.drawContent() }
                },
            )
        }
    }
}
