package inc.overtone.mobile

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlin.math.*
import android.provider.Settings
import androidx.compose.ui.graphics.lerp
import kotlinx.coroutines.delay

@Composable
fun OTGlassMiniPlayer(track: Track, art: Modifier) {
    val d = desk
    val playing by remember(d) { derivedStateOf { d.player.value.playing } }
    val compact = d.nav.compact
    val height by animateDpAsState(if (compact) 52.dp else 63.dp, spring(.8f, 550f), label = "mini-player")
    val title = t("Открыть плеер", "Open player")
    OTGlassSurface(Modifier.fillMaxWidth().height(height).pointerInput(d.nav) {
        var offset = 0f
        detectVerticalDragGestures(onDragStart = { offset = 0f }, onDragEnd = {
            if (offset < -24.dp.toPx()) d.nav.full = true
        }) { _, delta -> offset += delta }
    }, backdrop = true) {
        Row(Modifier.fillMaxSize().clickable(onClickLabel = title) { d.nav.full = true }
            .padding(start = 11.dp, end = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(track, art.size(height - 18.dp), 8)
            Gap(12)
            Column(Modifier.weight(1f)) {
                Label(track.title, 15, 600)
                if (!compact && track.artist.isNotBlank() && LocalDensity.current.fontScale < 1.3f) {
                    Label(track.artist, 13, 400, ink.text.copy(.68f))
                }
            }
            PlayButton(playing, 23)
            Action(G.Next, t("Далее", "Next"), 27, onClick = d.audio::next)
        }
    }
}

@Composable
private fun PlayButton(playing: Boolean, size: Int) {
    Action(if (playing) G.Pause else G.Play, if (playing) t("Пауза", "Pause") else t("Слушать", "Play"),
        size, onClick = desk.audio::toggle)
}

@Composable
private fun Atmosphere(track: Track) {
    val solid = ink.glass == Glass.Solid || (pref.themes && pref.style.mode == Mode.OLED)
    val color = ink.accent
    val background = if (solid) Color.Black else lerp(Color(0xFF08080B), color, .17f)
    BoxWithConstraints(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
        if (!solid) {
            val glass = ink.glass
            Crossfade(track.art, Modifier.fillMaxSize(), tween(550), label = "atmosphere") { art ->
                // Filter at thumbnail scale first. Software canvases cannot apply RenderEffect.
                val thumbnail by produceState<ImageBitmap?>(null, art, glass) {
                    if (art != null && glass < Glass.Lite) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val raw = android.graphics.BitmapFactory.decodeFile(art, android.graphics.BitmapFactory.Options().apply {
                            inSampleSize = 32
                        }) ?: return@withContext null
                        android.graphics.Bitmap.createScaledBitmap(raw, 6, 6, true).asImageBitmap()
                    }
                }
                val palette = if (art == null) sleeveColor(track) else color
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(
                    palette.copy(.72f), palette.copy(.32f), background))))
                thumbnail?.let {
                    Image(it, null, Modifier.fillMaxSize().blur(30.dp, BlurredEdgeTreatment.Unbounded),
                        contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
                }
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                listOf(Color.Black.copy(.43f), Color.Black.copy(.45f), Color.Black.copy(.76f)))))
        }
    }
}

@Composable
fun FullPlayer(track: Track, art: Modifier) {
    val d = desk
    val n = d.nav
    var dragging by remember { mutableStateOf(false) }
    var dragged by remember { mutableFloatStateOf(0f) }
    val shift by animateFloatAsState(dragged, if (dragging) snap() else spring(.78f, 480f), label = "dismiss")
    val scroll = rememberScrollState()
    val color = if (ink.light) tones[pref.style.accent] else ink.accent
    val c = ink.copy(text = Color.White, sub = Color.White.copy(.66f), light = false,
        accent = color, lift = Color.White.copy(.13f), surface = Color(0xFF1E1D21))
    CompositionLocalProvider(LocalInk provides c, LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            translationY = if (dragging) dragged else shift
            val radius = (translationY / 1.5f).coerceIn(0f, 34.dp.toPx())
            shape = RoundedCornerShape(radius)
            clip = radius > 0
        }.pointerInput(n, n.karaoke) {
            if (!n.karaoke) detectVerticalDragGestures(
                onDragStart = { dragging = true },
                onDragCancel = { dragging = false; dragged = 0f },
                onDragEnd = {
                    dragging = false
                    if (dragged > size.height * .115f) n.full = false
                    else dragged = 0f
                }
            ) { _, amount -> dragged = max(0f, dragged + amount) }
        }) {
            Atmosphere(track)
            if (n.karaoke && pref.lyrics) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(.35f)))
            }
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                if (n.karaoke && pref.lyrics) {
                    LyricsPage(track)
                } else {
                    val landscape = maxWidth > maxHeight * 1.22f && maxWidth > 570.dp
                    val side = (maxWidth * .076f).coerceIn(18.dp, 38.dp)
                    val available = maxWidth - side * 2
                    val extraText = max(0f, LocalDensity.current.fontScale - 1f)
                    val reserve = (401f + extraText * 83f).dp
                    val cover = minOf(available, maxHeight - reserve, 450.dp).coerceAtLeast(minOf(available, 135.dp))
                    val gap = ((maxHeight - cover - reserve + 16.dp) / 3).coerceIn(8.dp, 44.dp)
                    if (landscape) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            Jacket(track, art, minOf(this@BoxWithConstraints.maxHeight - 36.dp, this@BoxWithConstraints.maxWidth * .4f).coerceAtLeast(92.dp))
                            Gap(30)
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                PlayerHeader()
                                TrackInfo(track)
                                Controls()
                            }
                        }
                    } else {
                        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 530.dp).fillMaxHeight()
                            .verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(horizontal = side),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            PlayerHeader()
                            Spacer(Modifier.height(gap))
                            Jacket(track, art, cover)
                            Spacer(Modifier.height(gap + 12.dp))
                            TrackInfo(track)
                            Controls()
                            Gap(10)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsPage(track: Track) {
    val d = desk
    val revision by d.vm.songRevision.collectAsStateWithLifecycle()
    val lines by produceState<List<Line>>(emptyList(), track.uri, revision) { value = d.vm.words(track.uri) }
    val s = d.player.value
    Karaoke(track, s.position, s.playing, lines, d.audio, d.vm::update,
        { d.loadLyrics(track.uri) }, { d.nav.karaoke = false })
}

@Composable
private fun PlayerHeader() {
    val d = desk
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Action(G.Down, t("Свернуть", "Minimize")) { d.nav.full = false }
        Label(t("Сейчас играет", "Now playing"), 14, 600, ink.text.copy(.86f))
        OTGlassButton(G.More, t("Меню", "Menu")) { d.current?.let(d.nav::options) }
    }
}

@Composable
private fun Jacket(track: Track, art: Modifier, side: Dp) {
    val d = desk
    val playing by remember(d) { derivedStateOf { d.player.value.playing } }
    val index by remember(d) { derivedStateOf { d.player.value.index } }
    val scale by animateFloatAsState(if (playing) 1f else .91f, spring(.82f, 215f), label = "pause")
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(art.size(side).graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.value }
        .shadow(23.dp, RoundedCornerShape(19.dp), spotColor = Color.Black)
        .pointerInput(d.audio) {
            detectHorizontalDragGestures(onDragEnd = {
                if (abs(offset.value) > size.width * .15f) {
                    if (offset.value > 0) d.audio.previous() else d.audio.next()
                }
                scope.launch { offset.animateTo(0f, spring(.8f, 460f)) }
            }, onDragCancel = { scope.launch { offset.animateTo(0f) } }) { _, dx ->
                scope.launch { offset.snapTo(offset.value + dx * .65f) }
            }
        }) {
        AnimatedContent(track to index, transitionSpec = {
            val direction = if (targetState.second >= initialState.second) 1 else -1
            (slideInHorizontally(tween(265)) { direction * it } + fadeIn(tween(220)))
                .togetherWith(slideOutHorizontally(tween(265)) { -direction * it } + fadeOut(tween(220)))
        }, contentKey = { it.first.uri }, label = "change track") { (song, _) ->
            Cover(song, Modifier.fillMaxSize(), 19)
        }
    }
}

@Composable
private fun TrackInfo(track: Track) {
    val d = desk
    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(track.title, 23, 700, modifier = Modifier.basicMarquee(iterations = 2).padding(end = 4.dp))
            Gap(3)
            Label(track.artist.ifBlank { t("Неизвестный исполнитель", "Unknown artist") }, 17, 500,
                ink.text.copy(.73f))
        }
        Gap(10)
        if (d.catalog.index.containsKey(track.uri)) {
            Action(if (track.favorite) G.Liked else G.Heart,
                if (track.favorite) t("Из любимых", "Remove favorite") else t("В любимые", "Favorite"),
                28, if (track.favorite) ink.accent else ink.text) { d.like(track) }
        }
    }
}

fun clockText(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

@Composable
private fun Timeline() {
    val d = desk
    val s = d.player.value
    val duration = s.duration.takeIf { it > 0 } ?: s.current?.duration ?: 0L
    val elapsed = s.position.coerceIn(0L, duration)
    OTGlassSlider(elapsed.toFloat() / max(1L, duration), t("Позиция", "Position"),
        Modifier.fillMaxWidth(), ink.text.copy(.91f)) { if (duration > 0) d.audio.seek((duration * it).toLong()) }
    Row(Modifier.fillMaxWidth().offset(y = (-7).dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Label(clockText(elapsed), 12, 500, ink.sub)
        Label("−" + clockText(duration - elapsed), 12, 500, ink.sub)
    }
}

@Composable
private fun Controls() {
    val d = desk
    val a = d.audio
    val n = d.nav
    val now by remember(d) { derivedStateOf { d.player.value.copy(position = 0) } }
    val app = LocalContext.current
    Gap(6)
    Timeline()
    Row(Modifier.fillMaxWidth().height(83.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Action(G.Shuffle, t("Перемешать", "Shuffle"), 23, if (now.shuffle) ink.accent else ink.sub, onClick = a::shuffle)
        Action(G.Prev, t("Назад", "Previous"), 34, onClick = a::previous)
        PlayButton(now.playing, 50)
        Action(G.Next, t("Далее", "Next"), 34, onClick = a::next)
        Action(if (now.repeat == 1) G.One else G.Repeat, t("Повтор", "Repeat"),
            23, if (now.repeat != 0) ink.accent else ink.sub, onClick = a::repeat)
    }
    Gap(9)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Glyph(G.Quiet, 19, ink.sub)
        Gap(12)
        OTGlassSlider(now.volume, t("Громкость", "Volume"), Modifier.weight(1f), ink.text.copy(.72f), a::volume)
        Gap(12)
        Glyph(G.Volume, 20, ink.sub)
    }
    Gap(12)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        if (pref.lyrics) Action(G.Lyrics, Page.Lyrics.title(), 25) { n.karaoke = true }
        Action(G.Headphones, t("Звуковые устройства", "Sound output"), 25) { systemPanel(app, Settings.Panel.ACTION_VOLUME, d.vm) }
        if (pref.audio) Action(G.Timer, t("Таймер сна", "Sleep timer"), 25, if (now.sleepUntil != 0L) ink.accent else ink.text) {
            n.panel = Panel.Sleep
        }
        Action(G.Queue, t("Очередь", "Queue"), 26) { n.panel = Panel.Queue }
    }
}

