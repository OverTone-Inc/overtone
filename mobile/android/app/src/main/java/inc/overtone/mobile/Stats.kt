package inc.overtone.mobile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Rank(val songs: List<Track>, val ms: Long)
internal data class Summary(
    val start: LocalDate,
    val end: LocalDate,
    val total: Long,
    val plays: Int,
    val unique: Int,
    val songs: List<Rank>,
    val artists: List<Rank>,
)

internal data class Report(val overall: Summary, val bars: List<Summary>)

// A session belongs to its local start date. Elapsed listening excludes pauses and seeks.
// The lifetime view groups older libraries into at most twelve columns.
internal fun report(
    catalog: Catalog, history: List<Listen>, period: Int, today: LocalDate, zone: ZoneId,
): Report {
    fun Listen.day() = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val days = when (period) {
        0 -> 7
        1 -> 28
        else -> null
    }
    val start = if (days != null) today.minusDays(days - 1L) else {
        val earliest = history.minOfOrNull { it.at }
        (earliest?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: today)
            .coerceAtMost(today).withDayOfMonth(1)
    }
    val months = ChronoUnit.MONTHS.between(start, today).toInt() + 1
    val step = (months + 11) / 12
    val count = days ?: ((months + step - 1) / step)
    val groups = List(count) { mutableListOf<Listen>() }
    for (play in history) {
        val date = play.day()
        if (play.ms <= 0 || date !in start..today) continue
        val i = if (days != null) ChronoUnit.DAYS.between(start, date)
            else ChronoUnit.MONTHS.between(start, date) / step
        groups[i.toInt()] += play
    }

    fun summary(entries: List<Listen>, first: LocalDate, last: LocalDate): Summary {
        val times = mutableMapOf<String, Long>()
        for (play in entries) times[play.uri] = (times[play.uri] ?: 0L) + play.ms
        val tracks = times.keys.mapNotNull { catalog.index[it] }.sortedByDescending { times[it.uri] }
        val artists = tracks.filter { it.artist.isNotBlank() }.groupBy { it.artist }.values
            .map { songs -> Rank(songs, songs.sumOf { times.getValue(it.uri) }) }
            .sortedByDescending { it.ms }.take(5)
        return Summary(
            first, last, times.values.sum(), entries.size, times.size,
            tracks.take(5).map { Rank(listOf(it), times.getValue(it.uri)) }, artists,
        )
    }

    val bars = groups.mapIndexed { i, entries ->
        val from = if (days != null) start.plusDays(i.toLong()) else start.plusMonths(i.toLong() * step)
        val until = if (days != null) from else from.plusMonths(step.toLong()).minusDays(1).coerceAtMost(today)
        summary(entries, from, until)
    }
    return Report(summary(groups.flatten(), start, today), bars)
}

internal fun listeningTime(ms: Long, en: Boolean): String {
    val h = ms / 3_600_000
    val m = ms / 60_000 % 60
    val s = ms / 1000
    return when {
        h > 0 -> if (en) "$h h $m min" else "$h ч $m мин"
        m > 0 -> if (en) "$m min" else "$m мин"
        ms in 1..999 -> if (en) "<1 s" else "<1 с"
        else -> if (en) "$s s" else "$s с"
    }
}

private fun plural(n: Int, one: String, few: String, many: String) = when {
    n % 100 in 11..14 -> many
    n % 10 == 1 -> one
    n % 10 in 2..4 -> few
    else -> many
}

private fun Summary.range(en: Boolean): String {
    val locale = if (en) Locale.US else Locale.forLanguageTag("ru")
    val pattern = if (start.year != end.year) {
        if (en) "MMM d, yyyy" else "d MMM yyyy"
    } else if (en) "MMM d" else "d MMM"
    val formatter = DateTimeFormatter.ofPattern(pattern, locale)
    return if (start == end) start.format(DateTimeFormatter.ofPattern(
        if (en) "EEE, MMM d" else "EEE, d MMMM", locale,
    )) else listOf(start, end).joinToString(" – ") { it.format(formatter) }
}

@Composable
fun Stats(catalog: Catalog, history: List<Listen>, play: (List<Track>, Int) -> Unit) {
    var period by rememberSaveable { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableIntStateOf(-1) }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val data by produceState<Report?>(null, catalog, history, Triple(period, today, zone)) {
        value = withContext(Dispatchers.Default) { report(catalog, history, period, today, zone) }
    }
    val en = pref.en
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        if (history.isEmpty()) {
            Gap(12)
            Label(t("История пока пуста", "No listening history yet"), 22, 700)
            Gap(6)
            Label(t("Слушайте музыку, чтобы увидеть статистику по дням и любимых исполнителей.",
                "Play music to see daily listening time and your top artists."),
                17, color = ink.sub, lines = 5)
            return@Column
        }
        OTGlassSegmentedControl(listOf(t("7 дней", "7 days"), t("28 дней", "28 days"),
            t("Всё время", "All time")), period) {
            selected = -1
            period = it
        }
        val current = data ?: return@Column
        val shown = current.bars.getOrNull(selected) ?: current.overall
        Gap(10)
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(shown.range(en), 15, 500, ink.sub, Modifier.weight(1f), lines = 2)
            if (selected >= 0) {
                Label(t("Весь период", "Full range"), 15, 600, ink.accent,
                    Modifier.pressable { selected = -1 }.padding(start = 8.dp, top = 12.dp, bottom = 12.dp))
            }
        }
        Label(listeningTime(shown.total, en), 34, 700, lines = 2)
        Gap(5)
        val plays = if (en) (if (shown.plays == 1) "play" else "plays") else
            plural(shown.plays, "прослушивание", "прослушивания", "прослушиваний")
        val unique = if (en) (if (shown.unique == 1) "track" else "tracks") else
            plural(shown.unique, "трек", "трека", "треков")
        Label("${shown.plays} $plays   ·   ${shown.unique} $unique", 15, color = ink.sub, lines = 2)
        if (current.overall.plays == 0) {
            Gap(24)
            Label(t("В этот период вы не слушали музыку.", "No plays in this period."),
                17, color = ink.sub, lines = 3)
            return@Column
        }
        Gap(22)
        DailyChart(current.bars, selected) { selected = it }
        Gap(26)
        if (shown.songs.isEmpty()) {
            Label(if (shown.plays == 0) t("Нет прослушиваний", "No plays")
                else t("Этих треков больше нет в коллекции.", "These tracks are no longer in the library."),
                17, color = ink.sub, lines = 3)
            return@Column
        }

        Label(t("Топ треков", "Top tracks"), 22, 700)
        Gap(8)
        val queue = shown.songs.map { it.songs.first() }
        shown.songs.forEachIndexed { index, rank ->
            val song = queue[index]
            Row(Modifier.fillMaxWidth().pressable { play(queue, index) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Label((index + 1).toString(), 15, 600, ink.sub, Modifier.width(24.dp))
                Cover(song, Modifier.size(48.dp))
                Gap(12)
                Column(Modifier.weight(1f)) {
                    Label(song.title, 17, 600)
                    if (song.artist.isNotBlank()) Label(song.artist, 15, color = ink.sub)
                }
                Gap(8)
                Label(listeningTime(rank.ms, en), 15, 500, ink.sub)
            }
        }

        if (shown.artists.isNotEmpty()) {
            Gap(23)
            Label(t("Топ исполнителей", "Top artists"), 22, 700, lines = 2)
            Gap(9)
            shown.artists.forEach { rank ->
                val first = rank.songs.first()
                Row(Modifier.fillMaxWidth().pressable { play(rank.songs, 0) }.padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Cover(first, Modifier.size(48.dp), 24)
                    Gap(12)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Label(first.artist, 17, 600, modifier = Modifier.weight(1f))
                            Gap(8)
                            Label(listeningTime(rank.ms, en), 15, 500, ink.sub)
                        }
                        Gap(8)
                        Box(Modifier.fillMaxWidth().height(5.dp).background(ink.lift, CircleShape)) {
                            val share = rank.ms.toFloat() / shown.total
                            Box(Modifier.fillMaxHeight().fillMaxWidth(share).background(ink.accent, CircleShape))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyChart(bars: List<Summary>, selected: Int, select: (Int) -> Unit) {
    val palette = ink
    val en = pref.en
    val haptic = LocalHapticFeedback.current
    val current by rememberUpdatedState(selected)
    val update by rememberUpdatedState(select)
    val title = t("Время прослушивания", "Listening time")
    val state = bars.getOrNull(selected)?.let { "${it.range(en)}, ${listeningTime(it.total, en)}" }
        ?: t("Весь период", "Full range")
    val max = bars.maxOf { it.total }.coerceAtLeast(1L)
    val emphasis by animateFloatAsState(if (selected < 0) 0f else 1f, spring(.9f, 520f), label = "bar selection")
    fun choose(x: Float, width: Int, toggle: Boolean) {
        val hit = (bars.size * x / width.coerceAtLeast(1)).toInt().coerceIn(bars.indices)
        if (hit != current || toggle) {
            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
            update(if (hit == current) -1 else hit)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(140.dp).semantics {
        contentDescription = title
        stateDescription = state
        progressBarRangeInfo = ProgressBarRangeInfo(
            (selected + 1).toFloat(), 0f..bars.size.toFloat(), bars.size - 1,
        )
        setProgress { update(it.roundToInt().coerceIn(0, bars.size) - 1); true }
    }.pointerInput(bars.size) {
        detectTapGestures { choose(it.x, size.width, true) }
    }.pointerInput(bars.size) {
        detectHorizontalDragGestures(onDragStart = { choose(it.x, size.width, false) }) { change, _ ->
            choose(change.position.x, size.width, false)
        }
    }) {
        val step = size.width / bars.size
        val width = (step * if (bars.size > 12) .72f else .57f).coerceAtMost(32.dp.toPx())
        repeat(4) {
            val y = it * size.height / 3
            drawLine(palette.rule, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }
        bars.forEachIndexed { i, bar ->
            val h = (size.height * bar.total / max).coerceAtLeast(4.dp.toPx())
            val opacity = when {
                selected == i -> 1f
                bar.total == 0L -> .18f
                else -> 1f - .65f * emphasis
            }
            drawRoundRect(palette.accent.copy(alpha = opacity),
                Offset(step * (i + .5f) - width / 2, size.height - h), Size(width, h),
                CornerRadius(7.dp.toPx()))
        }
    }
    Gap(8)
    val locale = if (en) Locale.US else Locale.forLanguageTag("ru")
    val weekly = bars.size == 7 && bars.first().start == bars.first().end
    val format = when {
        weekly -> "EEE"
        bars.size == 28 -> if (en) "MMM d" else "d MMM"
        bars.first().start.year != bars.last().end.year -> "LLL yy"
        else -> "LLL"
    }
    val formatter = remember(format, locale) { DateTimeFormatter.ofPattern(format, locale) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (bars.size == 1) Arrangement.Center else Arrangement.SpaceBetween) {
        val ticks = if (weekly) bars.indices.toList() else listOf(0, bars.lastIndex / 2, bars.lastIndex).distinct()
        ticks.forEach { index ->
            Label(bars[index].start.format(formatter), 12, 500,
                if (selected == index) ink.accent else ink.sub,
                if (weekly) Modifier.weight(1f) else Modifier, align = TextAlign.Center)
        }
    }
}
