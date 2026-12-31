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
import android.content.Context
import android.content.Intent
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun systemPanel(context: Context, action: String, vm: Studio) {
    val intent = Intent(action).apply {
        if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    runCatching { context.startActivity(intent) }
        .onFailure { vm.note("Системная панель недоступна", "System panel is unavailable") }
}

private enum class Plugin(val title: String, val icon: G) {
    Lyrics("Overtone Lyrics", G.Lyrics), Stats("Overtone Stats", G.Stats),
    Themes("Overtone Themes", G.Theme), Audio("Overtone Audio", G.Equalizer);

    fun active(p: Prefs) = when (this) {
        Lyrics -> p.lyrics
        Stats -> p.stats
        Themes -> p.themes
        Audio -> p.audio
    }

    fun applyTo(p: Prefs, on: Boolean) = when (this) {
        Lyrics -> p.copy(lyrics = on)
        Stats -> p.copy(stats = on)
        Themes -> p.copy(themes = on)
        Audio -> p.copy(audio = on)
    }
}

@Composable
private fun Grouped(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 7.dp)
        .clip(RoundedCornerShape(20.dp)).background(ink.surface), content = content)
}

@Composable
private fun Item(icon: G, name: String, description: String? = null,
                 value: Boolean? = null, change: (Boolean) -> Unit = {}, chosen: Boolean? = null, onClick: (() -> Unit)? = null) {
    val actionable = when {
        onClick != null -> Modifier.clickable { onClick() }
        value != null -> Modifier.clickable { change(!value) }
        else -> Modifier
    }
    Row(Modifier.fillMaxWidth().then(actionable).padding(start = 16.dp, end = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 22, ink.accent)
        Gap(15)
        Row(Modifier.weight(1f).drawBehindRule().heightIn(min = 55.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 13.dp)) {
                Label(name, 16, 500, lines = 3)
                if (description != null) {
                    Gap(4)
                    Label(description, 14, color = ink.sub, lines = 5)
                }
            }
            Gap(6)
            if (value != null) OTGlassSwitch(value, name, change)
            else if (chosen != null) {
                if (chosen) Glyph(G.Check, 23, ink.accent)
            } else if (onClick != null) Glyph(G.Right, 16, ink.sub)
        }
    }
}

@Composable
private fun Link(icon: G, page: Page) {
    val d = desk
    Item(icon, page.title()) { d.nav.go(page) }
}

@Composable
private fun Info(text: String) {
    Label(text, 14, color = ink.sub, modifier = Modifier.padding(horizontal = 25.dp, vertical = 7.dp), lines = Int.MAX_VALUE)
}

@Composable
fun Preferences(page: Page) {
    val d = desk
    val p = pref
    val vm = d.vm
    val nav = d.nav
    val context = LocalContext.current
    val language = t("Язык", "Language")
    val profile = p.name.ifBlank { t("Слушатель", "Listener") }
    val sleep = t("Таймер сна", "Sleep timer")
    val style = p.style
    val colors = ink
    val updateStyle: (Style.() -> Style) -> Unit = { edit -> vm.update { copy(style = style.edit()) } }
    Column(Modifier.fillMaxWidth()) {
        when (page) {
            Page.Profile, Page.Account -> {
                Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 23.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(82)
                    Gap(13)
                    Label(profile, 24, 700, modifier = Modifier.padding(horizontal = 20.dp), align = TextAlign.Center, lines = 2)
                    Gap(4)
                    Label(t("Локальный профиль", "Local profile"), 15, color = ink.sub)
                }
                Grouped {
                    Item(G.Person, t("Изменить имя", "Edit name")) { nav.panel = Panel.Rename }
                    if (page == Page.Profile) {
                        if (p.stats) Link(G.Stats, Page.Stats)
                        Link(G.Plugins, Page.Plugins)
                        Link(G.Gear, Page.Settings)
                    }
                }
                Section(t("Яндекс Музыка", "Yandex Music"))
                Grouped {
                    Item(G.Songs, t("Открыть коллекцию", "Open collection"),
                        t("В приложении Яндекс Музыки или браузере", "In Yandex Music or your browser")) {
                        openOfficial(context, musicUri(), vm)
                    }
                }
                if (page == Page.Account) {
                    if (BuildConfig.IDENTITY_ORIGIN.isNotEmpty()) IdentitySettings(vm)
                    Info(t("Для воспроизведения используется аккаунт в Яндекс Музыке. Локальная библиотека хранится отдельно.",
                        "Playback uses your account in Yandex Music. Your local library stays separate."))
                } else {
                    Section(t("Моя музыка", "My music"))
                    Grouped {
                        Item(G.Songs, Page.Songs.title(), d.catalog.all.size.toString()) { nav.go(Page.Songs) }
                        Item(G.Liked, Page.Favorites.title(), d.catalog.likes.size.toString()) { nav.go(Page.Favorites) }
                    }
                }
            }
            Page.Settings -> {
                Grouped {
                    Link(G.Person, Page.Account)
                    if (p.themes) Link(G.Theme, Page.Theme)
                    Link(G.Headphones, Page.Sound)
                    Link(G.Plugins, Page.Plugins)
                    if (p.lyrics) Link(G.Lyrics, Page.Lyrics)
                }
                Grouped {
                    Link(G.Bell, Page.Notifications)
                    Link(G.Storage, Page.Storage)
                    Link(G.Lock, Page.Privacy)
                    Link(G.Info, Page.About)
                }
                Section(language)
                Box(Modifier.padding(horizontal = 18.dp)) {
                    OTGlassSegmentedControl(listOf("Русский", "English"), if (p.en) 1 else 0) { vm.update { copy(en = it == 1) } }
                }
            }
            Page.Plugins -> {
                Grouped {
                    Plugin.entries.forEach { plugin ->
                        val desc = when (plugin) {
                            Plugin.Lyrics -> t("Тексты и караоке", "Lyrics and karaoke")
                            Plugin.Stats -> t("История и статистика", "History and stats")
                            Plugin.Themes -> t("Цвета, шрифты и стекло", "Colors, fonts and glass")
                            Plugin.Audio -> t("Таймер, переходы и эквалайзер", "Timer, fades and equalizer")
                        }
                        Item(plugin.icon, plugin.title, desc, plugin.active(p), { vm.update { plugin.applyTo(this, it) } })
                    }
                }
                Info(t("Все модули встроены в приложение. Отключение модуля сохраняет его настройки.",
                    "All modules are built in. Disabling a module keeps its settings."))
            }
            Page.Theme -> {
                Box(Modifier.padding(18.dp, 12.dp)) {
                    OTGlassSegmentedControl(listOf(t("Тёмная", "Dark"), "OLED", t("Светлая", "Light")), style.mode.ordinal) {
                        updateStyle { copy(mode = Mode.entries[it]) }
                    }
                }
                Section(t("Цвет акцента", "Accent color"))
                Row(Modifier.fillMaxWidth().padding(horizontal = 21.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    val names = if (p.en) listOf("Lilac", "Coral", "Mint", "Sky", "Honey") else listOf("Сирень", "Коралл", "Мята", "Небо", "Мёд")
                    tones.forEachIndexed { index, color ->
                        Box(Modifier.size(46.dp).pressable(names[index]) {
                            updateStyle { copy(accent = index, dynamic = false) }
                        }.background(color, CircleShape), contentAlignment = Alignment.Center) {
                            if (!style.dynamic && style.accent == index) Glyph(G.Check, 23, Color(0xFF151518))
                        }
                    }
                }
                Gap(14)
                Grouped {
                    Item(G.Albums, t("Цвет обложки", "Match artwork"), value = style.dynamic,
                        change = { updateStyle { copy(dynamic = it) } })
                    Item(G.Text, t("Системный шрифт", "System font"), if (!style.systemFont) "Inter" else null,
                        style.systemFont, { updateStyle { copy(systemFont = it) } })
                    Item(G.Theme, Page.Effects.title(), style.glass.name) { nav.go(Page.Effects) }
                }
                Grouped {
                    Item(G.Import, t("Импорт темы", "Import theme"), "JSON", onClick = d.importTheme)
                    Item(G.Export, t("Экспорт темы", "Export theme"), "JSON", onClick = d.exportTheme)
                }
            }
            Page.Effects -> {
                Grouped {
                    Glass.entries.forEach { effect ->
                        val desc = when (effect) {
                            Glass.Ultra -> t("Размытие и преломление краёв на Android 13+", "Blur and rim refraction on Android 13+")
                            Glass.Balanced -> t("Размытие на Android 12+", "Backdrop blur on Android 12+")
                            Glass.Lite -> t("Полупрозрачная панель без размытия", "Translucent surface without blur")
                            Glass.Solid -> t("Непрозрачные панели", "Opaque surfaces")
                        }
                        Item(G.Theme,
                            if (effect == Glass.Solid) "Solid" else "Liquid Glass ${effect.name}", desc, chosen = style.glass == effect) {
                            updateStyle { copy(glass = effect) }
                        }
                    }
                }
                Info(t("На устройствах с малым объёмом памяти и Android 10–11 размытие отключается автоматически.",
                    "On low-memory devices and Android 10–11, blur is disabled automatically."))
            }
            Page.Sound -> {
                val state by remember(d) { derivedStateOf { d.player.value.copy(position = 0) } }
                Grouped {
                    Item(G.Volume, t("Системная громкость", "System volume")) { systemPanel(context, Settings.Panel.ACTION_VOLUME, vm) }
                    Item(G.Bluetooth, t("Устройства Bluetooth", "Bluetooth devices")) { systemPanel(context, Settings.ACTION_BLUETOOTH_SETTINGS, vm) }
                    if (p.audio) {
                        Item(G.Wave, t("Плавные переходы", "Fade in and out"),
                            t("В начале и в конце трека · 0,8 с", "At the start and end of each song · 0.8 s"),
                            p.fade, { vm.update { copy(fade = it) } })
                        Item(G.Timer, sleep, state.sleepUntil.takeIf { it > 0 }?.let {
                            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
                        } ?: t("Выключен", "Off")) { nav.panel = Panel.Sleep }
                    }
                }
                if (p.audio) {
                    Section(t("Эквалайзер", "Equalizer"))
                    if (state.bands.isEmpty()) Info(t("Полосы появятся во время воспроизведения, если устройство поддерживает эквалайзер.",
                        "Bands appear during playback on devices with equalizer support."))
                    else Grouped {
                        state.bands.forEachIndexed { index, hz ->
                            val db = state.gains.getOrNull(index) ?: 0
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Label("$hz " + t("Гц", "Hz"), 13, modifier = Modifier.width(80.dp))
                                OTGlassSlider((db + 12) / 24f, "$hz Hz", Modifier.weight(1f), colors.accent) {
                                    d.audio.equalize(index, (it * 24).roundToInt() - 12)
                                }
                                Label("$db dB", 13, modifier = Modifier.width(60.dp), align = TextAlign.End)
                            }
                        }
                        Item(G.Repeat, t("Сбросить", "Reset")) { state.bands.indices.forEach { d.audio.equalize(it, 0) } }
                    }
                }
            }
            Page.Lyrics -> {
                Section(t("Размер шрифта", "Text size"))
                Column(Modifier.padding(horizontal = 24.dp)) {
                    Label(t("Текст песни", "Song lyrics"), p.lyricSize, 700, colors.accent, Modifier.fillMaxWidth(),
                        2, if (p.centered) TextAlign.Center else TextAlign.Start)
                    OTGlassSlider((p.lyricSize - 18) / 24f, t("Размер", "Size"), Modifier.fillMaxWidth()) {
                        vm.update { copy(lyricSize = 18 + (24 * it).roundToInt()) }
                    }
                }
                Grouped {
                    Item(G.Text, t("По центру", "Center lyrics"), value = p.centered, change = { vm.update { copy(centered = it) } })
                }
                Info(t("Чтобы добавить текст, откройте трек в плеере и нажмите на значок текста. Поддерживаются файлы LRC и TXT в UTF-8.",
                    "Open a song and tap the lyrics icon to import an LRC or TXT file in UTF-8."))
            }
            Page.Notifications -> {
                Grouped {
                    Item(G.Bell, t("Настройки Android", "Android settings")) {
                        systemPanel(context, Settings.ACTION_APP_NOTIFICATION_SETTINGS, vm)
                    }
                }
                Info(t("Во время воспроизведения Android показывает системную панель управления музыкой. Её вид зависит от прошивки.",
                    "Android displays media controls during playback. Their appearance depends on the device."))
            }
            Page.Privacy -> {
                Grouped {
                    Item(G.History, t("Сохранять историю", "Save history"), "Overtone Stats", p.stats,
                        { vm.update { copy(stats = it) } })
                    Item(G.Trash, t("Очистить историю", "Clear history")) { nav.panel = Panel.Erase }
                }
                Info(t("История и настройки хранятся на телефоне. Запрос передаётся Яндекс Музыке только при выборе внешнего поиска.",
                    "History and settings stay on this device. Search text is shared only when you choose Yandex Music."))
            }
            Page.Storage -> {
                Grouped {
                    Item(G.Scan, t("Обновить медиатеку", "Rescan library"), onClick = { d.scan(false) })
                    Item(G.Trash, t("Очистить кеш обложек", "Clear artwork cache")) {
                        vm.work { vm.db.clearArt(); vm.note("Обложки удалены", "Artwork cleared") }
                    }
                }
                Info(t("Музыкальные файлы останутся на месте. Для восстановления обложек обновите медиатеку.",
                    "Audio files stay intact. To restore artwork, rescan."))
            }
            Page.About -> {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.background(Color.Black, RoundedCornerShape(20.dp))) { Glyph(G.Brand, 85, Color.White) }
                    Gap(14)
                    Label("Overtone", 28, 700)
                    Gap(4)
                    Label(BuildConfig.VERSION_NAME, 15, color = colors.sub)
                }
                Grouped { Link(G.Info, Page.Notices) }
                Info("© Overtone contributors · MIT")
            }
            Page.Notices -> {
                var open by rememberSaveable { mutableStateOf("") }
                Grouped {
                    listOf("Overtone-MIT.txt", "Inter-OFL.txt", "Apache-2.0.txt").forEach { file ->
                        Item(G.Info, file.removeSuffix(".txt")) { open = if (open == file) "" else file }
                    }
                }
                val license by produceState("", open) {
                    value = if (open.isEmpty()) "" else withContext(Dispatchers.IO) {
                        context.assets.open("licenses/$open").bufferedReader().use { it.readText() }
                    }
                }
                Info(license)
            }
            else -> Unit
        }
    }
}


@Composable
internal fun IdentitySettings(vm: Studio) {
    val login = vm.identity
    val current by login.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Section(t("Яндекс ID", "Yandex ID"))
    Info(t("Вход по коду даёт доступ только к имени на время сеанса. Подтвердите вход в Overtone на странице Яндекса.",
        "Code sign-in shares your display name for this session only. Confirm Overtone on Yandex’s page."))
    Grouped {
        when (val state = current) {
            DeviceState.Idle -> Item(G.Person, t("Войти по коду", "Sign in with a code"), onClick = login::begin)
            DeviceState.Starting -> Item(G.Person, t("Получаем код…", "Requesting code…"))
            is DeviceState.Waiting -> {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Label(state.code, 28, 700, modifier = Modifier.padding(18.dp))
                }
                Item(G.Arrow, t("Открыть ya.ru/device", "Open ya.ru/device"),
                    t("Введите код и вернитесь в Overtone", "Enter the code and return to Overtone")) {
                    openOfficial(context, android.net.Uri.parse("https://ya.ru/device"), vm)
                }
            }
            is DeviceState.Profile -> Item(G.Person, state.name)
            is DeviceState.Failed -> Item(G.Person, if (state.expired) t("Код истёк", "Code expired")
                else t("Вход не выполнен", "Sign-in failed"), t("Запросить новый код", "Get another code"), onClick = login::begin)
        }
        if (current !is DeviceState.Idle) {
            Item(G.Arrow, if (current is DeviceState.Profile) t("Выйти", "Sign out")
                else t("Отменить", "Cancel"), onClick = login::clear)
        }
    }
}
