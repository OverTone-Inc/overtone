package inc.overtone.mobile

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewModelScope
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.imageDecoderEnabled
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import java.util.UUID
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w412dp-h892dp-port-xhdpi"

// Robolectric does not launch a bound service automatically. Route Media3's exact bind
// intent to the real PlaybackService binder for the lifetime of the test activity.
private class PlaybackBinding : ExternalResource() {
    private val service by lazy { Robolectric.buildService(PlaybackService::class.java) }

    override fun before() {
        val app = RuntimeEnvironment.getApplication()
        val component = ComponentName(app, PlaybackService::class.java)
        val intent = Intent("androidx.media3.session.MediaSessionService").setComponent(component)
        val binder = requireNotNull(service.create().get().onBind(intent))
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(intent, component, binder)
    }

    override fun after() { service.destroy() }
}

/** Production Compose screens on Android's native graphics stack. The fixture never starts audio. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
@OptIn(DelicateCoilApi::class)
class VisualTest {
    private val ui = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(PlaybackBinding()).around(ui)
    private val app get() = RuntimeEnvironment.getApplication()
    private val vm by lazy { Studio(app) }
    private val nav = Nav()
    private val prefs = mutableStateOf(Prefs(name = "Лера"))
    private val playback = mutableStateOf(Playback())
    private val catalog = mutableStateOf(Catalog())
    private lateinit var root: View
    private val loading = ConcurrentHashMap.newKeySet<EventListener>()
    @Volatile private var imageError: Throwable? = null
    private val tracks by lazy {
        val amber = art("amber", 0xFF2A1015, 0xFFDA402F, 0xFFFFCF85)
        val sea = art("sea", 0xFF0C223A, 0xFF078B95, 0xFFDDFFA8)
        val songs = listOf(
            Triple("Тихий свет", "Контур", "Тёплый воздух"),
            Triple("Июль", "Северная дуга", "У воды"),
            Triple("Нулевая отметка", "Спектр", "Радиоволны"),
            Triple("Медленный город", "Контур", "Тёплый воздух"),
            Triple("Поезда", "Полюс", "Высота"),
            Triple("Дальний свет", "Северная дуга", "У воды"),
            Triple("Облака", "Точка наблюдения", "Течение"),
            Triple("Письмо из города, в котором очень долго не наступало утро",
                "Студия полевых записей большого северного города", "Панорама")
        )
        songs.mapIndexed { i, (title, artist, album) ->
            Track("content://test.music/track/$i", title, artist, album, 217_000L + i * 7000,
                when (i) { 0, 3 -> amber; 1, 5 -> sea; else -> null }, i in listOf(0, 2, 4, 6))
        }
    }

    private fun art(name: String, dark: Long, middle: Long, light: Long): String {
        val bitmap = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        fun color(low: Long, high: Long) {
            brush.shader = LinearGradient(0f, 90f, 760f, 710f, low.toInt(), high.toInt(), Shader.TileMode.CLAMP)
        }
        color(dark, middle)
        canvas.drawPaint(brush)
        color(light, middle)
        if (name == "amber") {
            canvas.drawCircle(375f, 364f, 272f, brush)
            color(middle, dark)
            canvas.rotate(-13f, 400f, 400f)
            for (i in 0..15) {
                val y = 340f + i * 18f
                canvas.drawRect(-120f, y, 920f, y + i * 1.1f, brush)
            }
            canvas.drawRect(-120f, 628f, 920f, 980f, brush)
        } else {
            brush.style = Paint.Style.STROKE
            brush.strokeWidth = 9f
            repeat(45) { i -> canvas.drawCircle(165f + 11 * i, 530f - 6 * i, 85f + 5.3f * i, brush) }
        }
        val file = File(app.cacheDir, "$name.jpg")
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 96, it)) }
        bitmap.recycle()
        return file.path
    }

    private fun select(index: Int) {
        val song = tracks[index]
        playback.value = Playback(current = song, playing = true, position = 68000, duration = song.duration, queue = tracks, index = index, volume = .7f)
    }

    private fun mount(empty: Boolean = false, scale: Float = 1f) {
        // The JVM capture surface is a software Canvas. Ask the same Coil pipeline to
        // use software bitmaps rather than producing GPU-only image buffers.
        val loader = ImageLoader.Builder(app).allowHardware(false).imageDecoderEnabled(false)
            .eventListenerFactory {
                object : EventListener() {
                    override fun onStart(request: ImageRequest) { loading.add(this) }
                    override fun onCancel(request: ImageRequest) { loading.remove(this) }
                    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                        loading.remove(this)
                    }
                    override fun onError(request: ImageRequest, result: ErrorResult) {
                        imageError = result.throwable
                        loading.remove(this)
                    }
                }
            }.build()
        SingletonImageLoader.setUnsafe(loader)
        val model = vm
        val now = System.currentTimeMillis()
        val mixes = listOf(Mix(1, "Вечерний маршрут", tracks.take(5)), Mix(2, "В наушниках", tracks.takeLast(4)))
        val history = List(87) { i ->
            Listen(tracks[i % tracks.size].uri, now - 7_200_000L * i, (1 + i % 4) * 55_000L)
        }
        if (!empty) {
            catalog.value = Catalog(tracks)
            select(0)
        }
        ui.setContent {
            val view = LocalView.current
            SideEffect { root = view }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                val loaded = catalog.value.all.isNotEmpty()
                Overtone(model, nav, prefs.value, catalog.value,
                    if (loaded) mixes else emptyList(), if (loaded) history else emptyList(), playback)
            }
        }
    }

    @After fun close() {
        vm.audio.close()
        vm.viewModelScope.cancel()
        SingletonImageLoader.get(app).shutdown()
        SingletonImageLoader.reset()
    }

    private fun shot(name: String) {
        ui.waitForIdle()
        ui.onRoot().assertIsDisplayed()
        ui.waitUntil(5000) { loading.isEmpty() }
        imageError?.let { throw AssertionError("JPEG decoding failed", it) }
        // Robolectric has no live display for PixelCopy frame-commit callbacks.
        // Capture the measured AndroidComposeView directly, without synthetic overlays.
        val bitmap = ui.runOnIdle {
            Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                .also { root.draw(Canvas(it)) }
        }
        assertTrue("Empty capture for $name", (0 until bitmap.width step 25).any { x ->
            (0 until bitmap.height step 25).any { y -> bitmap.getPixel(x, y) != bitmap.getPixel(0, 0) }
        })
        val folder = File("build/reports/screens").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun tab(page: Page) {
        ui.onNode(hasText(page.ru) and hasClickAction()).assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(page, nav.route.page) }
    }

    @Test fun mainScreens() {
        mount(empty = true)
        ui.onNodeWithText("Overtone").assertIsDisplayed()
        shot("welcome")
        ui.runOnIdle {
            catalog.value = Catalog(tracks)
            select(0)
        }
        shot("home")
        ui.runOnIdle { playback.value = playback.value.copy(wave = true) }
        ui.onNodeWithText("Обновить волну").assertIsDisplayed()
        shot("wave")
        ui.runOnIdle { playback.value = playback.value.copy(wave = false) }
        tab(Page.Search)
        ui.onNode(hasSetTextAction()).performTextInput("свет")
        ui.waitUntil(5000) { ui.onAllNodesWithText("Дальний свет").fetchSemanticsNodes().isNotEmpty() }
        shot("search")
        ui.runOnIdle { root.clearFocus() }
        tab(Page.Library)
        shot("library")
        tab(Page.Profile)
        shot("profile")
        tab(Page.Home)
        ui.runOnIdle { nav.full = true }
        shot("player")
        ui.runOnIdle {
            nav.full = false
            prefs.value = prefs.value.copy(style = Style(mode = Mode.Light))
        }
        shot("home-light")
        ui.runOnIdle { prefs.value = prefs.value.copy(en = true, style = Style(mode = Mode.OLED)) }
        shot("home-oled-en")
    }

    @Test fun playerGestures() {
        mount()
        val mini = SemanticsMatcher("Mini-player") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == "Открыть плеер"
        }
        ui.onNode(mini).performTouchInput { swipeUp() }
        ui.onNodeWithContentDescription("Свернуть").assertIsDisplayed()
        ui.onRoot().performTouchInput { swipeDown(startY = height * .07f, endY = height * .67f) }
        ui.onNode(mini).assertIsDisplayed()
    }

    @Test fun collectionAndSettings() {
        mount()
        for (page in Page.entries.drop(4)) {
            val id = when (page) {
                Page.Album -> tracks.first().album
                Page.Artist -> tracks.first().artist
                Page.Mix -> "1"
                else -> ""
            }
            ui.runOnIdle {
                nav.go(if (page.ordinal <= Page.Mix.ordinal) Page.Library else Page.Profile)
                nav.go(page, id)
            }
            shot(page.name.lowercase())
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h390dp-land-xhdpi")
    fun landscapePlayer() {
        nav.full = true
        mount()
        ui.onNodeWithContentDescription("Пауза").assertIsDisplayed()
        shot("player-landscape")
    }

    @Test fun menusAndQueue() {
        mount()
        ui.runOnIdle { nav.options(tracks.first()) }
        ui.onNodeWithText("В плейлист").performClick()
        ui.onNodeWithText("Новый плейлист").assertIsDisplayed()
        ui.runOnIdle { nav.back(); nav.full = true }
        ui.onNodeWithContentDescription("Очередь").performClick()
        ui.onNodeWithText("Очередь").assertIsDisplayed()
        ui.onNodeWithText("Июль").assertIsDisplayed()
    }

    @Test fun syncedLyrics() {
        val id = UUID.nameUUIDFromBytes(tracks[0].uri.toByteArray())
        val file = File(app.filesDir, "lyrics/$id.txt")
        file.parentFile?.mkdirs()
        file.writeText("""
            [00:40]Проверка канала
            [00:52]Отметка начала
            [01:01]Передача сигнала
            [01:07]<01:07>Левый <01:07.8>канал <01:08.6>включён
            [01:12]Правый канал включён
            [01:16]Проверка баланса
            [01:21]Сигнал получен
            [01:30]Завершение проверки
        """.trimIndent())
        nav.full = true
        nav.karaoke = true
        mount()
        ui.waitUntil(8000) {
            ui.onAllNodesWithText("Левый канал включён", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        shot("karaoke")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-port-xhdpi")
    fun smallPhoneLargeText() {
        mount(empty = true, scale = 1.3f)
        shot("welcome-small")
        ui.runOnIdle { catalog.value = Catalog(tracks) }
        ui.runOnIdle {
            select(tracks.lastIndex)
            nav.go(Page.Songs)
        }
        shot("songs-small")
        ui.runOnIdle { nav.full = true }
        shot("player-small")
    }
}

/** Real Activity lifecycle with empty Room and DataStore, separate from injected fixtures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class MainActivityLaunchTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun launchAndChangeTabs() {
        ui.onNodeWithText("Overtone").assertIsDisplayed()
        ui.onNode(hasText("Поиск") and hasClickAction()).performClick()
        ui.onNode(hasSetTextAction()).assertIsDisplayed()
        ui.onNode(hasText("Коллекция") and hasClickAction()).performClick()
        ui.onNode(hasText("Любимые треки") and hasClickAction()).assertIsDisplayed()
        ui.onNode(hasText("Профиль") and hasClickAction()).performClick()
        ui.onNode(hasText("Главная") and hasClickAction()).performClick()
        ui.onNodeWithText("Overtone").assertIsDisplayed()
    }
}
