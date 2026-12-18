package app.watify.ui.history

import app.watify.R
import app.watify.core.error.TextResource
import app.watify.data.history.HistoryEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Entries of one local day; [key] is the date as YYYY-MM-DD. */
data class HistoryDay(val key: String, val label: TextResource?, val dateLabel: String, val entries: List<HistoryEntry>)

fun dayLabel(day: LocalDate, today: LocalDate): TextResource? = when (day) {
    today -> TextResource(R.string.history_today)
    today.minusDays(1) -> TextResource(R.string.history_yesterday)
    else -> null
}

private fun historyDate(day: LocalDate, today: LocalDate): String {
    val pattern = if (day.year == today.year) "EEEE, d MMMM" else "EEEE, d MMMM yyyy"
    return day.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
}

/** Groups entries, already newest first, by local day; the order within a day is kept. */
fun groupByDay(
    entries: List<HistoryEntry>,
    nowMillis: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<HistoryDay> {
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    val days = mutableListOf<HistoryDay>()
    for (entry in entries) {
        val day = Instant.ofEpochMilli(entry.playedAtMillis).atZone(zone).toLocalDate()
        val key = day.toString()
        val last = days.lastOrNull()
        if (last?.key == key) {
            days[days.lastIndex] = last.copy(entries = last.entries + entry)
        } else {
            days += HistoryDay(key, dayLabel(day, today), historyDate(day, today), listOf(entry))
        }
    }
    return days
}

/** The local time of day of a listen, like 14:05. */
fun timeOfDay(playedAtMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()).withZone(zone).format(Instant.ofEpochMilli(playedAtMillis))
