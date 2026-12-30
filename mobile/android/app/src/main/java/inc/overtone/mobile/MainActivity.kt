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
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.activity.viewModels
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {
    private val vm: Studio by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs by vm.prefs.collectAsStateWithLifecycle()
            val catalog by vm.catalog.collectAsStateWithLifecycle()
            val mixes by vm.db.mixes.collectAsStateWithLifecycle(emptyList())
            val history by vm.db.history.collectAsStateWithLifecycle(emptyList())
            val player = vm.audio.state.collectAsStateWithLifecycle()
            val nav = rememberSaveable(saver = Nav.saver) { Nav() }
            val light = prefs.themes && prefs.style.mode == Mode.Light && !nav.full
            SideEffect {
                with(WindowCompat.getInsetsController(window, window.decorView)) {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            Overtone(vm, nav, prefs, catalog, mixes, history, player)
        }
    }
}

enum class Page(val ru: String, val en: String) {
    Home("Главная", "Home"), Search("Поиск", "Search"), Library("Коллекция", "Library"), Profile("Профиль", "Profile"),
    Favorites("Любимые треки", "Favorites"), Songs("Треки", "Songs"), Albums("Альбомы", "Albums"),
    Artists("Исполнители", "Artists"), Playlists("Плейлисты", "Playlists"), Recent("Недавно слушали", "Recently played"),
    Album("Альбом", "Album"), Artist("Исполнитель", "Artist"), Mix("Плейлист", "Playlist"),
    Settings("Настройки", "Settings"), Account("Аккаунт", "Account"), Theme("Внешний вид", "Appearance"),
    Effects("Визуальные эффекты", "Visual effects"), Sound("Воспроизведение", "Playback"),
    Plugins("Плагины", "Plugins"), Lyrics("Тексты песен", "Lyrics"), Notifications("Уведомления", "Notifications"),
    Storage("Хранилище и кеш", "Storage and cache"), Privacy("Конфиденциальность", "Privacy"),
    About("О приложении", "About"), Stats("Статистика", "Stats"), Notices("Лицензии", "Licenses");

    @Composable fun title() = t(ru, en)
}

enum class Panel { Options, Add, Create, Rename, Queue, Import, Sleep, Erase, Delete, Forget, Denied }
data class Destination(val page: Page, val id: String = "")

@Stable
class Nav {
    var tab by mutableIntStateOf(0)
    var stack by mutableStateOf(listOf<Destination>())
    var full by mutableStateOf(false)
    var karaoke by mutableStateOf(false)
    var compact by mutableStateOf(false)
    var selected by mutableStateOf<Track?>(null)
    var panel by mutableStateOf<Panel?>(null)
    var query by mutableStateOf("")
    var lyricsTarget by mutableStateOf("")
    val route get() = stack.lastOrNull() ?: Destination(Page.entries[tab])

    fun go(page: Page, id: String = "") {
        compact = false
        if (page.ordinal < 4) {
            tab = page.ordinal
            stack = emptyList()
        } else stack = stack + Destination(page, id)
    }
    fun back() {
        when {
            panel != null -> panel = null
            karaoke -> karaoke = false
            full -> full = false
            stack.isNotEmpty() -> stack = stack.dropLast(1)
            else -> go(Page.Home)
        }
    }
    fun options(track: Track) {
        selected = track
        panel = Panel.Options
    }
    companion object {
        val saver = listSaver<Nav, String>(
            save = { listOf(it.tab.toString(), it.query, it.full.toString(), it.karaoke.toString(), it.lyricsTarget) +
                it.stack.flatMap { d -> listOf(d.page.name, d.id) } },
            restore = { data -> Nav().apply {
                tab = data[0].toInt()
                query = data[1]
                full = data[2].toBoolean()
                karaoke = data[3].toBoolean()
                lyricsTarget = data[4]
                stack = data.drop(5).chunked(2).map { Destination(Page.valueOf(it[0]), it[1]) }
            } }
        )
    }
}

class Desk(val vm: Studio, val nav: Nav, val catalog: Catalog, val mixes: List<Mix>,
           val history: List<Listen>, val recent: List<Track>, val player: State<Playback>,
           val scan: () -> Unit, val files: () -> Unit, val loadLyrics: (String) -> Unit,
           val importTheme: () -> Unit, val exportTheme: () -> Unit) {
    val audio get() = vm.audio
    val current get() = player.value.current?.let { catalog.index[it.uri] ?: it }
    fun like(track: Track) { vm.work { vm.db.favorite(track.uri) } }
    fun play(songs: List<Track>, i: Int) = audio.play(songs, i)
}
val LocalDesk = compositionLocalOf<Desk> { error("No active library") }
val desk: Desk @Composable get() = LocalDesk.current

@Composable
fun Overtone(vm: Studio, nav: Nav, prefs: Prefs, catalog: Catalog, mixes: List<Mix>,
             history: List<Listen>, player: State<Playback>) {
    val app = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    val ask = rememberLauncherForActivityResult(RequestPermission()) {
        if (it) vm.ingest() else nav.panel = Panel.Denied
    }
    val picker = rememberLauncherForActivityResult(OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.ingest(it) }
    val words = rememberLauncherForActivityResult(OpenDocument()) { it?.let { vm.load(it, nav.lyricsTarget) } }
    val load = rememberLauncherForActivityResult(OpenDocument()) { it?.let { vm.load(it) } }
    val save = rememberLauncherForActivityResult(CreateDocument("application/json")) { it?.let(vm::export) }
    val recent = remember(catalog, history, prefs.stats) {
        if (prefs.stats) history.asSequence().mapNotNull { catalog.index[it.uri] }.distinctBy { it.uri }.take(100).toList()
        else emptyList()
    }
    val d = remember(vm, nav, catalog, mixes, history, recent, player) {
        Desk(vm, nav, catalog, mixes, history, recent, player, {
            if (app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) vm.ingest()
            else ask.launch(permission)
        }, { picker.launch(arrayOf("audio/*", "application/ogg")) },
            { nav.lyricsTarget = it; words.launch(arrayOf("*/*")) },
            { load.launch(arrayOf("*/*")) }, { save.launch("Overtone.json") })
    }
    val track by remember(d) { derivedStateOf { d.current } }
    val error by remember(player) { derivedStateOf { player.value.error } }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(vm) {
        vm.messages.collectLatest {
            message = it
            delay(3000)
            message = ""
        }
    }
    LaunchedEffect(error) {
        error?.let { vm.messages.emit(it); vm.audio.clearError() }
    }
    BackHandler(nav.full || nav.stack.isNotEmpty() || nav.tab != 0) { nav.back() }
    OvertoneTheme(prefs, track?.art) {
        CompositionLocalProvider(LocalDesk provides d) {
            Box(Modifier.fillMaxSize().background(ink.bg)) {
                val keep = rememberSaveableStateHolder()
                SharedTransitionLayout {
                    val shared = this
                    AnimatedContent(nav.full && track != null, transitionSpec = {
                        (fadeIn(tween(265)) + slideInVertically(spring(.87f, 450f)) {
                            if (targetState) it / 7 else 0
                        }) togetherWith fadeOut(tween(190))
                    }, label = "player") { expanded ->
                        val art = with(shared) {
                            Modifier.sharedElement(rememberSharedContentState("jacket"), this@AnimatedContent,
                                boundsTransform = { _, _ -> spring(.88f, 410f) })
                        }
                        if (expanded) track?.let { FullPlayer(it, art) } else Browse(art, keep)
                    }
                }
                Panels()
                OTGlassToast(message, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(20.dp))
            }
        }
    }
}

@Composable
private fun Browse(art: Modifier, keep: androidx.compose.runtime.saveable.SaveableStateHolder) {
    val d = desk
    val n = d.nav
    val layer = rememberGraphicsLayer()
    val useLayer = ink.glass < Glass.Lite && LocalView.current.isHardwareAccelerated
    val current by remember(d) { derivedStateOf { d.current } }
    val bottom = if (current == null) 100 else 166
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (useLayer) Modifier.drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        } else Modifier).background(ink.bg).safeDrawingPadding()) {
            AnimatedContent(n.route, transitionSpec = {
                (fadeIn(tween(170)) + slideInHorizontally { if (targetState.page.ordinal > 3) it / 9 else 0 })
                    .togetherWith(fadeOut(tween(120)))
            }, label = "page") { dest ->
                val key = "${dest.page.name}:${dest.id}"
                keep.SaveableStateProvider(key) {
                    val scroll = rememberLazyListState()
                    val atTop by remember { derivedStateOf { scroll.firstVisibleItemIndex == 0 && scroll.firstVisibleItemScrollOffset < 40 } }
                    LaunchedEffect(atTop, scroll.lastScrolledForward, scroll.isScrollInProgress, dest) {
                        if (atTop) n.compact = false
                        else if (scroll.isScrollInProgress) n.compact = scroll.lastScrolledForward
                    }
                    Column(Modifier.widthIn(max = 780.dp).fillMaxSize()) {
                        if (dest.page == Page.Search) {
                            OTGlassNavigationBar(dest.page.title())
                            OTGlassSearchBar(n.query, t("Треки, альбомы, исполнители", "Songs, albums, artists")) { n.query = it }
                        }
                        Content(dest, scroll, bottom)
                    }
                }
            }
        }
        val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        if (!keyboard) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((bottom + 25).dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, ink.bg.copy(.65f), ink.bg.copy(.92f)))))
        }
        if (!keyboard) CompositionLocalProvider(LocalBackdrop provides if (useLayer) layer else null) {
            Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().displayCutoutPadding()
                .widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 15.dp, vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                current?.let {
                    OTGlassMiniPlayer(it, art)
                    Gap(7)
                }
                OTGlassTabBar()
            }
        }
    }
}

@Composable
fun OTGlassTabBar() {
    val n = desk.nav
    val compact = n.compact
    val labels = !compact && LocalWindowInfo.current.containerSize.width /
        LocalDensity.current.density >= 300f * LocalDensity.current.fontScale
    val height by animateDpAsState(if (!labels) 53.dp else 68.dp, spring(.8f, 500f), label = "dock")
    val width by animateFloatAsState(if (compact) .84f else 1f, spring(.8f, 500f), label = "dock width")
    var drag by remember { mutableStateOf<Float?>(null) }
    val resting by animateFloatAsState(drag ?: n.tab.toFloat(), if (drag != null) snap() else spring(.69f, 470f), label = "lens")
    val haptic = LocalHapticFeedback.current
    val focus = drag?.roundToInt() ?: n.tab
    val scale by animateFloatAsState(if (drag == null) 1f else 1.09f, spring(.67f, 600f), label = "lens size")
    OTGlassSurface(Modifier.fillMaxWidth(width).height(height), backdrop = true) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(5.dp).pointerInput(n) {
            fun index(x: Float) = (x * 4f / size.width - .5f).coerceIn(0f, 3f)
            detectHorizontalDragGestures(
                onDragStart = { drag = index(it.x) },
                onDragEnd = { drag?.let { n.go(Page.entries[it.roundToInt()]) }; drag = null },
                onDragCancel = { drag = null }
            ) { change, _ ->
                val x = index(change.position.x)
                if (drag?.roundToInt() != x.roundToInt()) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                drag = x
            }
        }) {
            val cell = maxWidth / 4
            Box(Modifier.offset { IntOffset((cell * resting).roundToPx(), 0) }.width(cell).fillMaxHeight().scale(scale)
                .clip(CircleShape).background(if (ink.light) Color.Black.copy(.083f) else Color.White.copy(.128f))
                .border(.75.dp, Brush.linearGradient(listOf(ink.text.copy(.2f), Color.Transparent, ink.text.copy(.1f))), CircleShape))
            Row(Modifier.fillMaxSize()) {
                listOf(G.Home, G.Search, G.Library, G.Person).forEachIndexed { index, icon ->
                    val title = Page.entries[index].title()
                    val color by animateColorAsState(if (index == focus) ink.accent else ink.text, label = "selected")
                    Column(Modifier.weight(1f).fillMaxHeight().semantics { selected = index == focus }
                        .pressable(if (!labels) title else null) { n.go(Page.entries[index]) },
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Glyph(icon, 23, color)
                        if (labels) {
                            Gap(2)
                            Label(title, 12, 600, color)
                        }
                    }
                }
            }
        }
    }
}

