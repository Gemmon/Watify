package app.watify.ui.common

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor
import app.watify.data.tracks.Track

/** `m:ss` or `h:mm:ss`, rounded to whole seconds. */
fun formatDuration(seconds: Double): String {
    val total = floor(seconds + 0.5).toLong().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = (total % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$s" else "$m:$s"
}

/** `512 B`, `2 KB`, `120.5 MB`. */
fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> "${BigDecimal(bytes).divide(BigDecimal(1024), 0, RoundingMode.HALF_UP)} KB"
    else -> BigDecimal(bytes).divide(BigDecimal(1024L * 1024), 1, RoundingMode.HALF_UP).localizedDecimal() + " MB"
}

/** `128 BPM`, `92.5 BPM`. */
fun formatBpm(bpm: Double): String =
    BigDecimal.valueOf(bpm).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().localizedDecimal() + " BPM"

/** "Electronic / House · 124 BPM", as `trackMeta` in web/src/lib/tracks.ts; null when neither is known. */
fun trackMeta(track: Track): String? {
    val genre = track.genre?.let { genre -> track.style?.let { "$genre / $it" } ?: genre }
    return listOfNotNull(genre, track.bpm?.let(::formatBpm)).joinToString(" · ").ifEmpty { null }
}

/**
 * A like or play count: `1,234` in full, or `1.2k` / `3.4M` when [compact], as `formatCompactCount` in
 * web/src/lib/track-counts.ts. The thousands mark is `k` in every language.
 */
fun formatCount(count: Int, compact: Boolean = false, locale: Locale = Locale.getDefault()): String {
    val value = count.coerceAtLeast(0)
    if (!compact || value < 1000) return NumberFormat.getIntegerInstance(locale).format(value)
    var scaled = BigDecimal(value).divide(BigDecimal(1000), 1, RoundingMode.HALF_UP)
    var suffix = "k"
    if (scaled >= BigDecimal(1000)) {
        scaled = BigDecimal(value).divide(BigDecimal(1_000_000), 1, RoundingMode.HALF_UP)
        suffix = "M"
    }
    val separator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    return scaled.stripTrailingZeros().toPlainString().replace('.', separator) + suffix
}

/** `14 Dec 2026` in [zone]. */
fun formatDate(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()).withZone(zone).format(Instant.ofEpochMilli(epochMillis))

private fun BigDecimal.localizedDecimal(): String =
    toPlainString().replace('.', DecimalFormatSymbols.getInstance().decimalSeparator)
