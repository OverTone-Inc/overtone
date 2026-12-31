package inc.overtone.mobile

import android.net.Uri
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.*
import kotlin.random.Random

// Weighted sampling without replacement. Keep the end of the last batch out
// of the next batch's opening, even for libraries with only two songs.
internal fun waveBatch(
    tracks: List<Track>, history: List<Listen>, recent: List<String> = emptyList(),
    random: Random = Random.Default
): List<Track> {
    val songs = tracks.distinctBy { it.uri }
    if (songs.size <= 1) return songs
    val heard = history.groupingBy { it.uri }.fold(0L) { total, row -> total + row.ms }
    val avoid = recent.takeLast(min(6, songs.size / 2)).toSet()
    val artists = songs.filter { it.favorite || (heard[it.uri] ?: 0L) >= 60000L }
        .map { it.artist }.filter { it.isNotBlank() }.toSet()
    fun priority(track: Track): Double {
        val plays = (heard[track.uri] ?: 0L).coerceAtLeast(0)
        val affinity = 1.0 + (if (track.favorite) 3.0 else 0.0) +
            (if (track.artist in artists) 1.0 else 0.0) +
            (if (plays == 0L) 1.0 else min(2.0, plays / 180000.0))
        return -ln(1.0 - random.nextDouble()) / affinity
    }
    val ranked = songs.map { it to priority(it) }.sortedBy { it.second }.map { it.first }.toMutableList()
    var previous = songs.find { it.uri == recent.lastOrNull() }
    return buildList {
        repeat(min(24, songs.size)) { i ->
            fun allowed(t: Track) = i >= avoid.size || t.uri !in avoid
            val different = ranked.indexOfFirst { allowed(it) && it.artist != previous?.artist }
            val index = if (different >= 0) different else ranked.indexOfFirst { allowed(it) }
            val next = ranked.removeAt(index.coerceAtLeast(0))
            add(next)
            previous = next
        }
    }
}

@Composable
internal fun WaveHeader() {
    val d = desk
    val local = d.catalog.all.isNotEmpty()
    val context = LocalContext.current
    val active by remember(d) { derivedStateOf { d.player.value.wave } }
    val playing by remember(d) { derivedStateOf { d.player.value.playing && active } }
    val compact = LocalDensity.current.fontScale > 1.15f
    val color = ink.text
    val accent = ink.accent
    val busy by d.vm.busy.collectAsStateWithLifecycle()
    val pulse = if (playing && ink.glass < Glass.Lite && !d.nav.full) {
        rememberInfiniteTransition(label = "wave motion").animateFloat(
            initialValue = .91f, targetValue = 1.04f,
            animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "wave height")
    } else null
    val phase by animateFloatAsState(if (playing) 1f else 0f, spring(.9f, 60f), label = "wave")
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(if (local || compact) 170.dp else 246.dp),
            contentAlignment = Alignment.Center) {
            Spacer(Modifier.matchParentSize().graphicsLayer { scaleY = pulse?.value ?: 1f }.drawWithCache {
                val paths = (0..39).map { line ->
                    val v = line / 39f
                    Path().apply {
                        for (i in 0..144) {
                            val x = i / 144f
                            val y = .49 + sin(x * 8.6 - v * 3.1 + .68) * (.15 + .13 * v) +
                                .12 * cos(x * 12.1 + 1.6 * v) + (v - .5) * .22
                            if (i == 0) moveTo(0f, size.height * y.toFloat())
                            else lineTo(size.width * x, size.height * y.toFloat())
                        }
                    }
                }
                val brush = Brush.horizontalGradient(listOf(color.copy(.16f), color, accent, color, color.copy(.16f)))
                val pen = Stroke(.78.dp.toPx())
                onDrawBehind {
                    paths.forEachIndexed { i, path ->
                        drawPath(path, brush, .24f + i / 62f, style = pen)
                    }
                }
            })
            val label = when {
                playing -> t("Пауза", "Pause")
                else -> t("Слушать волну", "Play wave")
            }
            Box(Modifier.size((76 + phase * 7).dp).background(color, CircleShape)
                .pressable(label) {
                    if (active) d.audio.toggle()
                    else if (!local) d.scan(true)
                    else d.audio.wave(d.catalog.all, if (prefStats(d)) d.history else emptyList())
                }, contentAlignment = Alignment.Center) {
                if (busy && !local) androidx.compose.material3.CircularProgressIndicator(color = ink.bg)
                else Glyph(if (playing) G.Pause else G.Play, 33, ink.bg)
            }
        }
        Label(t("Моя волна", "My wave"), if (compact) 26 else 32, 700)
        Gap(7)
        Label(if (local) t("По вашей коллекции и избранному", "Based on your collection and favorites")
            else t("Персональный микс из музыки на устройстве", "A personal mix of music on this device"),
            16, color = ink.sub, align = TextAlign.Center, lines = 4,
            modifier = Modifier.widthIn(max = 360.dp).padding(horizontal = 24.dp))
        Gap(14)
        if (!local) {
            Column(Modifier.widthIn(max = 390.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                OTGlassFloatingButton(t("Открыть Яндекс Музыку", "Open Yandex Music"), G.Arrow, Modifier.fillMaxWidth()) {
                    openOfficial(context, Uri.parse("https://music.yandex.ru/"), d.vm)
                }
                Gap(12)
                OTGlassFloatingButton(t("Коллекция в Яндекс Музыке", "Yandex Music collection"), G.Songs,
                    Modifier.fillMaxWidth(), primary = false) {
                    openOfficial(context, musicUri(), d.vm)
                }
            }
        } else if (active) {
            OTGlassFloatingButton(t("Обновить волну", "Refresh wave"), G.Wave, primary = false) {
                d.audio.wave(d.catalog.all, if (prefStats(d)) d.history else emptyList())
            }
        }
    }
}

private fun prefStats(d: Desk) = d.vm.prefs.value.stats
