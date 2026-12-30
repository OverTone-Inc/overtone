package inc.overtone.mobile

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val warning: Color @Composable get() = if (ink.light) Color(0xFFBB3238) else Color(0xFFFF807C)

@Composable
private fun Choice(icon: G, title: String, color: Color = ink.text, action: (() -> Unit)?) {
    val added = t("Уже в плейлисте", "Already in playlist")
    val modifier = if (action == null) Modifier.semantics { disabled(); stateDescription = added }
        else Modifier.pressable(onClick = action)
    Row(modifier.fillMaxWidth().heightIn(min = 54.dp)
        .padding(horizontal = 22.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 22, color)
        Gap(15)
        Label(title, 17, 500, color, lines = 3)
    }
}

@Composable
private fun SheetTitle(text: String, dismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Label(text, 22, 700, modifier = Modifier.weight(1f), lines = 2)
        Action(G.X, t("Закрыть", "Close"), 18, ink.sub, onClick = dismiss)
    }
}

@Composable
fun OTGlassContextMenu(track: Track, dismiss: () -> Unit) {
    val d = desk
    val n = d.nav
    val song = d.catalog.index[track.uri]
    fun open(page: Page, id: String) {
        dismiss()
        n.full = false
        n.karaoke = false
        if (n.route != Destination(page, id)) n.go(page, id)
    }
    OTGlassSheet(dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Row(Modifier.padding(start = 20.dp, end = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Cover(song ?: track, Modifier.size(58.dp))
                Gap(14)
                Column(Modifier.weight(1f)) {
                    Label(track.title, 17, 600, lines = 2)
                    if (track.artist.isNotBlank()) Label(track.artist, 15, color = ink.sub)
                }
                Action(G.X, t("Закрыть", "Close"), 18, ink.sub, onClick = dismiss)
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(ink.rule))
            Gap(6)
            if (song != null) {
                Choice(if (song.favorite) G.Liked else G.Heart,
                    if (song.favorite) t("Убрать из любимых", "Remove from favorites")
                    else t("Добавить в любимые", "Add to favorites"),
                    if (song.favorite) ink.accent else ink.text) { d.like(song); dismiss() }
                Choice(G.Playlist, t("В плейлист", "Add to playlist")) { n.panel = Panel.Add }
                val mix = d.mixes.find { it.id.toString() == n.route.id && n.route.page == Page.Mix }
                if (mix != null && mix.tracks.any { it.uri == song.uri }) {
                    Choice(G.X, t("Убрать из плейлиста", "Remove from playlist")) {
                        d.vm.work { d.vm.db.remove(mix.id, song.uri) }
                        dismiss()
                    }
                }
            }
            Choice(G.Queue, t("В конец очереди", "Add to queue")) {
                d.audio.enqueue(track)
                d.vm.note("Трек добавлен в очередь", "Song added to queue")
                dismiss()
            }
            if (track.album in d.catalog.albums)
                Choice(G.Albums, t("К альбому", "Go to album")) { open(Page.Album, track.album) }
            if (track.artist in d.catalog.artists)
                Choice(G.Artist, t("К исполнителю", "Go to artist")) { open(Page.Artist, track.artist) }
            if (pref.lyrics) Choice(G.Lyrics, t("Импорт текста", "Import lyrics")) {
                dismiss()
                d.loadLyrics(track.uri)
            }
            if (pref.audio && n.full)
                Choice(G.Timer, t("Таймер сна", "Sleep timer")) { n.panel = Panel.Sleep }
            if (song != null) Choice(G.Trash, t("Убрать из коллекции", "Remove from library"), warning) {
                n.panel = Panel.Forget
            }
        }
    }
}

@Composable
private fun Decision(title: String, body: String, confirm: String, dismiss: () -> Unit, accept: () -> Unit) {
    OTGlassDialog(dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Label(title, 22, 700, lines = 3)
            Gap(10)
            Label(body, 16, color = ink.sub, lines = 8)
            Gap(12)
            DialogActions(confirm, warning, dismiss) { dismiss(); accept() }
        }
    }
}

@Composable
private fun DialogActions(title: String, color: Color, dismiss: () -> Unit, accept: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val button = Modifier.weight(1f).padding(vertical = 14.dp)
        Label(t("Отмена", "Cancel"), 16, 500, ink.text,
            Modifier.pressable(onClick = dismiss).then(button), 2, TextAlign.Center)
        Label(title, 16, 600, if (accept == null) ink.sub else color,
            (if (accept != null) Modifier.pressable(onClick = accept) else Modifier).then(button), 2, TextAlign.Center)
    }
}

@Composable
private fun EditName(profile: Boolean, dismiss: () -> Unit, save: (String) -> Unit) {
    val title = if (profile) t("Имя профиля", "Profile name") else t("Новый плейлист", "New playlist")
    val hint = if (profile) t("Ваше имя", "Your name") else t("Название", "Name")
    val initial = if (profile) pref.name else ""
    var value by rememberSaveable { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    val submit: (() -> Unit)? = if (!profile && value.isBlank()) null else {
        { dismiss(); save(value.trim()) }
    }
    OTGlassDialog(dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Label(title, 22, 700, lines = 2)
            Gap(16)
            BasicTextField(value, { value = it.take(if (profile) 40 else 100) },
                Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint }
                    .background(ink.rule, RoundedCornerShape(14.dp)).padding(14.dp),
                singleLine = true, cursorBrush = SolidColor(ink.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit?.invoke() }),
                textStyle = TextStyle(color = ink.text, fontSize = 17.sp, fontFamily = ink.font),
                decorationBox = { if (value.isEmpty()) Label(hint, color = ink.sub); it() })
            Gap(10)
            DialogActions(if (profile) t("Сохранить", "Save") else t("Создать", "Create"),
                ink.accent, dismiss, submit)
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
fun Panels() {
    val d = desk
    val n = d.nav
    val panel = n.panel ?: return
    val track = n.selected
    val vm = d.vm
    val db = vm.db
    val dismiss: () -> Unit = { n.panel = null; n.selected = null }
    when (panel) {
        Panel.Options -> if (track != null) OTGlassContextMenu(track, dismiss)
        Panel.Add -> if (track != null) OTGlassSheet(dismiss) {
            SheetTitle(t("В плейлист", "Add to playlist"), dismiss)
            LazyColumn(contentPadding = PaddingValues(bottom = 18.dp)) {
                item {
                    Choice(G.Plus, t("Новый плейлист", "New playlist"), ink.accent) { n.panel = Panel.Create }
                }
                items(d.mixes, key = { it.id }) { mix ->
                    val present = mix.tracks.any { it.uri == track.uri }
                    if (present) Choice(G.Check, mix.name, ink.sub, null)
                    else Choice(G.Playlist, mix.name) {
                        dismiss()
                        vm.work {
                            db.add(mix.id, track.uri)
                            vm.note("Трек добавлен", "Song added")
                        }
                    }
                }
            }
        }
        Panel.Create -> EditName(false, dismiss) { name ->
            vm.work {
                val id = db.create(name)
                if (track != null) {
                    db.add(id, track.uri)
                    vm.note("Трек добавлен в «$name»", "Song added to “$name”")
                } else n.go(Page.Mix, id.toString())
            }
        }
        Panel.Rename -> EditName(true, dismiss) { vm.update { copy(name = it) } }
        Panel.Queue -> OTGlassSheet(dismiss) {
            val queue by remember(d) { derivedStateOf { d.player.value.queue } }
            val scroll = rememberLazyListState(remember { d.player.value.index.coerceAtLeast(0) })
            SheetTitle(t("Очередь", "Queue"), dismiss)
            LaunchedEffect(queue.isEmpty()) {
                if (queue.isEmpty()) { n.full = false; n.karaoke = false; dismiss() }
            }
            LazyColumn(state = scroll, contentPadding = PaddingValues(bottom = 14.dp)) {
                itemsIndexed(queue) { i, song -> TrackRow(song, { d.audio.jump(i) }, i) }
            }
        }
        Panel.Import -> OTGlassSheet(dismiss) {
            SheetTitle(t("Добавить музыку", "Add music"), dismiss)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                Choice(G.Scan, t("Найти на устройстве", "Scan device")) { dismiss(); d.scan() }
                Choice(G.Folder, t("Выбрать файлы", "Choose files")) { dismiss(); d.files() }
            }
        }
        Panel.Sleep -> OTGlassSheet(dismiss) {
            val until by remember(d) { derivedStateOf { d.player.value.sleepUntil } }
            SheetTitle(t("Таймер сна", "Sleep timer"), dismiss)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                if (until > 0) {
                    val time = Instant.ofEpochMilli(until).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("HH:mm"))
                    Choice(G.X, t("Отменить таймер на $time", "Cancel timer for $time"), warning) {
                        d.audio.sleep(0); dismiss()
                    }
                }
                listOf(5, 10, 15, 30, 45, 60, 90).forEach { m ->
                    Choice(G.Moon, t("$m мин", "$m min")) { d.audio.sleep(m); dismiss() }
                }
            }
        }
        Panel.Erase -> Decision(t("Очистить историю?", "Clear history?"),
            t("Статистика и недавние прослушивания будут удалены.", "Listening stats and recent plays will be erased."),
            t("Очистить", "Clear"), dismiss) {
            d.audio.resetHistory()
            vm.work { db.clearHistory(); vm.note("История очищена", "History cleared") }
        }
        Panel.Delete -> {
            val id = n.route.id.toLongOrNull() ?: return
            Decision(t("Удалить плейлист?", "Delete playlist?"),
                t("Все треки останутся в коллекции.", "Your songs will stay in the library."),
                t("Удалить", "Delete"), dismiss) {
                vm.work { db.deleteMix(id); if (n.route == Destination(Page.Mix, id.toString())) n.back() }
            }
        }
        Panel.Forget -> if (track != null) Decision(t("Убрать трек?", "Remove song?"),
            t("Трек исчезнет из коллекции, очереди и плейлистов. Файл останется на устройстве.",
                "This removes the song from your library, queue and playlists. The file stays on your device."),
            t("Убрать", "Remove"), dismiss) {
            val queue = d.player.value.queue
            val indices = queue.indices.filter { queue[it].uri == track.uri }
            if (indices.size == queue.size) { n.karaoke = false; n.full = false }
            indices.asReversed().forEach(d.audio::remove)
            vm.work { db.forget(track.uri) }
        }
        Panel.Denied -> OTGlassDialog(dismiss) {
            val context = LocalContext.current
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Label(t("Доступ к музыке", "Music access"), 22, 700, lines = 2)
                Gap(10)
                Label(t("Для поиска на телефоне разрешите доступ к аудио. Отдельные файлы можно выбрать без разрешения.",
                    "Allow audio access to scan your device. You can also pick files without granting access."),
                    16, color = ink.sub, lines = 10)
                Gap(16)
                OTGlassFloatingButton(t("Выбрать файлы", "Choose files"), G.Folder, Modifier.fillMaxWidth()) {
                    dismiss(); d.files()
                }
                Gap(8)
                OTGlassFloatingButton(t("Настройки", "Settings"), G.Gear, Modifier.fillMaxWidth(), false) {
                    dismiss()
                    vm.work {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    }
                }
            }
        }
    }
}
