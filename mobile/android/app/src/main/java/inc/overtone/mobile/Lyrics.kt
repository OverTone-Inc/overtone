package inc.overtone.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

data class Word(val at: Long, val text: String)

data class Line(
    val text: String,
    val at: Long? = null,
    val words: List<Word> = emptyList(),
    val until: Long? = null
)

private const val TIME = "([0-9]{1,5}):([0-5][0-9])(?:[.:,]([0-9]{1,3}))?"
private val stamp = Regex("\\[$TIME]")
private val marker = Regex("<$TIME>")
private val offsetTag = Regex("""\[offset\s*:\s*([+-]?\d{1,9})\s*]""", RegexOption.IGNORE_CASE)
private val metadataTag = Regex(
    """\[(?:ti|al|ar|au|la|by|re|ve|id|encoding|length|language|tool|kana|offset)\s*:[^\]]*]""",
    RegexOption.IGNORE_CASE
)

private fun MatchResult.ms() = groupValues[1].toLong() * 60_000L +
    groupValues[2].toLong() * 1000L + groupValues[3].padEnd(3, '0').toLong()

/** Parse A2 word time tags once. Each token keeps its own spaces and punctuation. */
private fun enhancedLine(body: String, start: Long): Line {
    if (!marker.containsMatchIn(body)) return Line(body, start)
    var cursor = 0
    var time = start
    val words = mutableListOf<Word>()
    fun segment(end: Int) {
        if (end <= cursor) return
        val part = body.substring(cursor, end)
        if (part.isBlank() && words.isNotEmpty()) {
            words[words.lastIndex] = words.last().copy(text = words.last().text + part)
        } else if (part.isNotBlank()) {
            words += Word(time, part)
        }
    }
    for (tag in marker.findAll(body)) {
        segment(tag.range.first)
        cursor = tag.range.last + 1
        time = maxOf(time, tag.ms())
    }
    segment(body.length)
    val end = time.takeIf { cursor == body.length && it > (words.lastOrNull()?.at ?: start) }
    return Line(words.joinToString("") { it.text }, start, words, end)
}

/**
 * UTF-8 plain text, LRC and Enhanced LRC. A positive offset advances the displayed lyrics.
 * A repeated line tag reuses the *relative* word times of the first occurrence.
 */
fun parseLyrics(text: String): List<Line> {
    val timed = ArrayList<Line>()
    val plain = ArrayList<Line>()
    var offset = 0L
    var expandedSize = 0L
    for (source in text.removePrefix("\uFEFF").lineSequence()) {
        val raw = source.trim()
        if (raw.isEmpty()) {
            if (plain.lastOrNull()?.text?.isNotEmpty() == true) plain += Line("")
            continue
        }
        offsetTag.matchEntire(raw)?.let { offset = it.groupValues[1].toLong() }
        if (metadataTag.matches(raw)) continue
        val starts = mutableListOf<Long>()
        var cursor = 0
        while (true) {
            val tag = stamp.matchAt(raw, cursor) ?: break
            starts += tag.ms()
            cursor = tag.range.last + 1
            while (cursor < raw.length && raw[cursor].isWhitespace()) cursor++
        }
        if (starts.isEmpty()) marker.matchAt(raw, 0)?.let { starts += it.ms() }
        val body = raw.substring(cursor)
        // Bound both individual text layouts and expansion via many repeated time tags.
        require(body.length <= 4096 && timed.size + plain.size + starts.size < 20_000)
        if (starts.isEmpty()) {
            plain += Line(body)
            continue
        }
        expandedSize += body.length.toLong() * starts.size
        require(expandedSize <= 2_000_000L)
        val first = enhancedLine(body, starts.first())
        for (start in starts) {
            val delta = start - starts.first()
            timed += if (delta == 0L) first else first.shift(delta)
        }
    }
    if (timed.none { it.text.isNotBlank() }) return plain.dropLastWhile { it.text.isBlank() }
    // A blank time tag marks a break in the vocal, not an empty button in the list.
    val sorted = timed.sortedBy { it.at }
    var nextBlank: Long? = null
    val result = ArrayList<Line>(sorted.size)
    for (line in sorted.asReversed()) {
        if (line.text.isBlank()) {
            nextBlank = line.at
        } else {
            val end = nextBlank?.takeIf { it > requireNotNull(line.at) }
            val until = if (line.until == null || end != null && end < line.until) end else line.until
            result += line.copy(until = until).shift(-offset)
        }
    }
    result.reverse()
    return result
}

private fun Line.shift(delta: Long): Line {
    if (delta == 0L) return this
    fun move(ms: Long) = (ms + delta).coerceAtLeast(0)
    return copy(at = at?.let(::move), until = until?.let(::move),
        words = words.map { it.copy(at = move(it.at)) })
}

private inline fun <T> List<T>.latest(position: Long, time: (T) -> Long): Int {
    var low = 0
    var high = size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (time(get(mid)) <= position) low = mid + 1 else high = mid
    }
    return low - 1
}

internal fun List<Line>.lineAt(position: Long): Int {
    if (firstOrNull()?.at == null) return -1
    val i = latest(position) { requireNotNull(it.at) }
    val end = getOrNull(i)?.until
    return if (end != null && position >= end) -1 else i
}

internal fun Line.wordAt(position: Long): Int =
    if (until != null && position >= until) -1 else words.latest(position) { it.at }

@Composable
fun Karaoke(
    track: Track,
    position: Long,
    playing: Boolean,
    lines: List<Line>,
    audio: Audio,
    update: (Prefs.() -> Prefs) -> Unit,
    onImport: () -> Unit,
    close: () -> Unit
) {
    var edit by remember { mutableStateOf(false) }
    BackHandler(enabled = !edit, onBack = close)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OTGlassButton(G.Down, t("Закрыть текст", "Close lyrics"), close)
            Gap(12)
            Column(Modifier.weight(1f)) {
                Label(track.title, 17, 600)
                if (track.artist.isNotBlank()) Label(track.artist, 14, color = ink.text.copy(.68f))
            }
            if (lines.isNotEmpty()) {
                Action(G.Import, t("Заменить текст", "Replace lyrics"), onClick = onImport)
                Action(G.Text, t("Настройки текста", "Lyrics settings")) { edit = true }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (lines.isEmpty()) ImportLyrics(onImport)
            else key(track.uri, remember(lines) { Any() }) {
                LyricList(lines, position, playing, audio::seek)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            Action(G.Prev, t("Предыдущий трек", "Previous track"), 27, onClick = audio::previous)
            Action(if (playing) G.Pause else G.Play, if (playing) t("Пауза", "Pause") else t("Играть", "Play"),
                38, modifier = Modifier.size(60.dp), onClick = audio::toggle)
            Action(G.Next, t("Следующий трек", "Next track"), 27, onClick = audio::next)
        }
    }
    if (edit) OTGlassSheet({ edit = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 22.dp, bottom = 24.dp)) {
            Label(t("Текст песни", "Lyrics"), 22, 700)
            Gap(18)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(t("Размер шрифта", "Font size"), modifier = Modifier.weight(1f), lines = 2)
                Label(pref.lyricSize.toString(), 17, 600, ink.accent)
            }
            OTGlassSlider((pref.lyricSize - 18) / 24f, t("Размер шрифта", "Font size"),
                Modifier.fillMaxWidth(), ink.accent) {
                update { copy(lyricSize = 18 + (24 * it).roundToInt()) }
            }
            Gap(12)
            OTGlassSegmentedControl(listOf(t("Слева", "Left"), t("По центру", "Center")),
                if (pref.centered) 1 else 0) { i -> update { copy(centered = i == 1) } }
            Gap(18)
            Label(lines.firstOrNull()?.text.orEmpty(), pref.lyricSize, 700,
                modifier = Modifier.fillMaxWidth(), lines = 3,
                align = if (pref.centered) TextAlign.Center else TextAlign.Start)
        }
    }
}

@Composable
private fun ImportLyrics(onImport: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Glyph(G.Lyrics, 48, ink.text)
        Gap(16)
        Label(t("Текст песни", "Lyrics"), 28, 700, lines = 2, align = TextAlign.Center)
        Gap(8)
        Label(t("Выберите LRC с временными метками или обычный текстовый файл.",
            "Choose a timed LRC file or a plain text file."),
            16, color = ink.text.copy(.72f), lines = 5, align = TextAlign.Center)
        Gap(22)
        OTGlassFloatingButton(t("Выбрать файл", "Choose file"), G.Import, onClick = onImport)
    }
}

@Composable
private fun LyricList(lines: List<Line>, position: Long, playing: Boolean, seek: (Long) -> Unit) {
    val timed = lines.first().at != null
    val active = lines.lineAt(position)
    val activeWord = lines.getOrNull(active)?.wordAt(position) ?: -1
    val state = rememberLazyListState()
    val dragging by state.interactionSource.collectIsDraggedAsState()
    var manual by remember { mutableStateOf(false) }
    LaunchedEffect(dragging, playing) {
        if (dragging) manual = true
        else if (manual && playing) {
            delay(4500)
            manual = false
        }
    }
    val size = pref.lyricSize
    val center = pref.centered
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LaunchedEffect(active, manual, size, center, maxHeight) {
            if (active >= 0 && !manual) state.animateScrollToItem(active)
        }
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(
            start = 25.dp, end = 25.dp,
            top = if (timed) maxHeight * .24f else 18.dp,
            bottom = if (timed) maxHeight * .66f else 18.dp
        )) {
            itemsIndexed(lines) { i, line ->
                val enabled = active == i || !timed
                val word = if (enabled) activeWord else -1
                LyricRow(line, size, center, enabled, word) { at ->
                    manual = false
                    seek(at)
                }
            }
        }
        if (manual && active >= 0) OTGlassFloatingButton(
            t("К текущей строке", "Sync lyrics"), G.Wave,
            Modifier.align(Alignment.BottomCenter).padding(10.dp)
        ) { manual = false }
    }
}

@Composable
private fun LyricRow(line: Line, size: Int, center: Boolean, active: Boolean, word: Int, seek: (Long) -> Unit) {
    if (line.text.isEmpty()) {
        Gap(14)
        return
    }
    val c = ink
    val color by animateColorAsState(if (active) c.text else c.text.copy(.49f),
        tween(230), label = "lyric")
    val text = remember(line, active, word, c.text, c.accent) {
        if (!active || line.words.isEmpty()) AnnotatedString(line.text)
        else buildAnnotatedString {
            line.words.forEachIndexed { index, token ->
                val tint = when {
                    index == word -> c.accent
                    index < word -> c.text
                    else -> c.text.copy(.56f)
                }
                withStyle(SpanStyle(color = tint)) { append(token.text) }
            }
        }
    }
    val touch = if (line.at == null) Modifier else Modifier.pressable { seek(line.at) }
    Text(text, Modifier.fillMaxWidth().then(touch).padding(vertical = 12.dp),
        color = color, fontSize = size.sp, fontWeight = FontWeight.Bold,
        fontFamily = c.font, lineHeight = (size * 1.24f).sp, letterSpacing = (-size * .031f).sp,
        textAlign = if (center) TextAlign.Center else TextAlign.Start)
}
