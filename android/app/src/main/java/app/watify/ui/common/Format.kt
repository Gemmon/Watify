package app.watify.ui.common

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor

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

/** `14 Dec 2026` in [zone]. */
fun formatDate(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()).withZone(zone).format(Instant.ofEpochMilli(epochMillis))

private fun BigDecimal.localizedDecimal(): String =
    toPlainString().replace('.', DecimalFormatSymbols.getInstance().decimalSeparator)
