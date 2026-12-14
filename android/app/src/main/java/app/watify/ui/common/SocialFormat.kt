package app.watify.ui.common

import java.math.BigDecimal
import java.math.RoundingMode

// Formatowanie ocen i liczników — SF w docs/mobile-spec.md.

/** Wszystkie dozwolone oceny: 0.5, 1.0, …, 5.0. */
val RATING_VALUES: List<Double> = (1..10).map { it / 2.0 }

/** Ocena (krok 0,5): `3`, `3,5`. */
fun formatRatingValue(value: Double): String =
    BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros()
        .toPlainString().replace('.', ',')

/**
 * Średnia z jednym miejscem po przecinku (połówki w górę wg zapisu dziesiętnego): `4,3`, `4,0`.
 * `BigDecimal.valueOf` bierze najkrótszy zapis dziesiętny liczby, więc 4.35 → `4,4` (nie 4,3 z
 * binarnego 4.34999…).
 */
fun formatAverage(average: Double): String =
    BigDecimal.valueOf(average).setScale(1, RoundingMode.HALF_UP).toPlainString().replace('.', ',')

/** `1 ocena`, `3 oceny`, `5 ocen`. */
fun ratingsLabel(count: Int): String = "$count ${plural(count, "ocena", "oceny", "ocen")}"

/** `1 polubienie`, `3 polubienia`, `5 polubień`. */
fun likesLabel(count: Int): String = "$count ${plural(count, "polubienie", "polubienia", "polubień")}"

/** `1 komentarz`, `3 komentarze`, `5 komentarzy`. */
fun commentsLabel(count: Int): String = "$count ${plural(count, "komentarz", "komentarze", "komentarzy")}"

/** Dla TalkBack: `3,5 z 5 gwiazdek`. */
fun starsText(value: Double): String = "${formatRatingValue(value)} z 5 gwiazdek"

/** Odmiana jak w webie (`plural.ts`): 1 → [one]; końcówka 2–4 poza 12–14 → [few]; reszta (także 0) → [many]. */
internal fun plural(count: Int, one: String, few: String, many: String): String {
    val mod10 = count % 10
    val mod100 = count % 100
    return when {
        count == 1 -> one
        mod10 in 2..4 && mod100 !in 12..14 -> few
        else -> many
    }
}
