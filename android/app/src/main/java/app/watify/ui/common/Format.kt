package app.watify.ui.common

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.floor

/** `m:ss` albo `h:mm:ss`; zaokrąglenie do pełnych sekund (połówki w górę). */
fun formatDuration(seconds: Double): String {
    val total = floor(seconds + 0.5).toLong().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = (total % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$s" else "$m:$s"
}

/** `512 B`, `2 KB`, `120,5 MB` (przecinek dziesiętny). */
fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> "${BigDecimal(bytes).divide(BigDecimal(1024), 0, RoundingMode.HALF_UP)} KB"
    else -> BigDecimal(bytes).divide(BigDecimal(1024L * 1024), 1, RoundingMode.HALF_UP)
        .toPlainString().replace('.', ',') + " MB"
}

private val dateFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm")

/** `dd.MM.yyyy, HH:mm` w strefie [zone]. */
fun formatDate(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    dateFormatter.withZone(zone).format(Instant.ofEpochMilli(epochMillis))
