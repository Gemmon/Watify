package app.watify.ui.history

import app.watify.ui.testing.testString
import app.watify.data.history.HistoryEntry
import app.watify.data.tracks.Track
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryDaysTest {
    private val zone = ZoneId.of("Europe/Warsaw")
    private val now = millis(2026, 12, 16, 15, 0)

    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun entry(id: String, playedAt: Long) = HistoryEntry(playedAt, Track(id = id, title = id))

    @Test
    fun groupsByLocalDayAndKeepsTheOrder() {
        val entries = listOf(
            entry("a", millis(2026, 12, 16, 14, 5)),
            entry("b", millis(2026, 12, 16, 0, 10)),
            entry("a", millis(2026, 12, 15, 23, 50)),
            entry("c", millis(2026, 12, 1, 9, 0)),
            entry("d", millis(2025, 12, 31, 20, 0)),
        )

        val days = groupByDay(entries, now, zone)

        assertEquals(listOf("Today", "Yesterday", "Tuesday, 1 December", "Wednesday, 31 December 2025"), days.map { it.label?.let { label -> testString(label.id) } ?: it.dateLabel })
        assertEquals(listOf("a", "b"), days[0].entries.map { it.track.id })
        assertEquals(listOf("2026-12-16", "2026-12-15", "2026-12-01", "2025-12-31"), days.map { it.key })
    }

    @Test
    fun theSameTrackTwiceHasTwoKeys() {
        val first = entry("a", millis(2026, 12, 16, 14, 5))
        val second = entry("a", millis(2026, 12, 16, 10, 0))
        assertEquals(2, setOf(first.key, second.key).size)
    }

    @Test
    fun labelsTodayAndYesterday() {
        val today = LocalDate.of(2026, 1, 1)
        assertEquals("Today", testString(requireNotNull(dayLabel(today, today)).id))
        assertEquals("Yesterday", testString(requireNotNull(dayLabel(LocalDate.of(2025, 12, 31), today)).id))
    }

    @Test
    fun timeOfDayIsLocal() {
        assertEquals("14:05", timeOfDay(millis(2026, 12, 16, 14, 5), zone))
    }
}
