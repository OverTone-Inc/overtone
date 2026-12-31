package inc.overtone.mobile

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private val today = LocalDate.of(2026, 1, 3)
    private val catalog = Catalog(listOf(
        Track("a", "One", "A", "", 0),
        Track("b", "Two", "A", "", 0),
        Track("c", "Three", "B", "", 0),
    ))
    private fun start(date: LocalDate) = date.atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun weekStartsAtLocalMidnightAcrossTheNewYear() {
        val midnight = start(today.minusDays(6))
        val history = listOf(
            Listen("a", midnight - 1, 5000),
            Listen("a", midnight, 2000),
            Listen("a", start(today), 3000),
            Listen("b", start(today), 1000),
            Listen("c", start(today), 5500),
        )
        val week = report(catalog, history, 0, today, zone)
        assertEquals(7, week.bars.size)
        assertEquals(2000L, week.bars.first().total)
        assertEquals(9500L, week.bars.last().total)
        assertEquals(4, week.overall.plays)
        assertEquals(3, week.overall.unique)
        assertEquals(11500L, week.overall.total)
        assertEquals("Three", week.overall.songs.first().songs.single().title)
        assertEquals(6000L, week.overall.artists.first().ms)
        assertEquals(listOf("One", "Two"), week.overall.artists.first().songs.map { it.title })
        val month = report(catalog, history, 1, today, zone)
        assertEquals(28, month.bars.size)
        assertEquals(16500L, month.overall.total)
    }

    @Test
    fun missingTracksAffectAggregatesButCannotBePlayed() {
        val data = report(catalog, listOf(Listen("gone", start(today), 7000)), 0, today, zone)
        assertEquals(7000L, data.overall.total)
        assertTrue(data.overall.songs.isEmpty())
        assertTrue(data.overall.artists.isEmpty())
    }

    @Test
    fun lifetimeChartIncludesEveryMonthOnceAndLimitsColumns() {
        val history = List(48) { Listen("a", start(today.minusMonths(it.toLong())), 1000) }
        val periods = report(catalog, history, 2, today, zone)
        assertEquals(12, periods.bars.size)
        assertTrue(periods.bars.all { it.total == 4000L })
        assertEquals(48000L, periods.overall.total)
        assertEquals(today, periods.bars.last().end)
    }

    @Test
    fun noHistoryAndShortPlaybackAreDistinct() {
        assertEquals(0L, report(catalog, emptyList(), 2, today, zone).overall.total)
        assertEquals("0 с", listeningTime(0, false))
        assertEquals("<1 с", listeningTime(73, false))
        assertEquals("1 ч 1 мин", listeningTime(3661000, false))
        assertEquals("1 h 1 min", listeningTime(3661000, true))
    }
}
