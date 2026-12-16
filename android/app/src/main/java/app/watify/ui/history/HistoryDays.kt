package app.watify.ui.history

import app.watify.data.history.HistoryEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Entries of one local day; [key] is the date as YYYY-MM-DD. */
data class HistoryDay(val key: String, val label: String, val entries: List<HistoryEntry>)

private val dayFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
private val dayWithYearFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)
private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** "Today", "Yesterday", or the date, with the year only when it is not this year (as on the web). */
fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> (if (day.year == today.year) dayFormatter else dayWithYearFormatter).format(day)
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
            days += HistoryDay(key, dayLabel(day, today), listOf(entry))
        }
    }
    return days
}

/** The local time of day of a listen, like 14:05. */
fun timeOfDay(playedAtMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    timeFormatter.withZone(zone).format(Instant.ofEpochMilli(playedAtMillis))
