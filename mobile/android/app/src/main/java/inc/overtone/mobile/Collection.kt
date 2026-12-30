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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun Avatar(size: Int) {
    Box(Modifier.size(size.dp).background(ink.accent.copy(.22f), CircleShape), contentAlignment = Alignment.Center) {
        if (pref.name.isBlank()) Glyph(G.Person, size / 2, ink.accent)
        else Label(pref.name.take(1).uppercase(), size / 2, 700, ink.accent)
    }
}

@Composable
fun Content(dest: Destination, scroll: LazyListState, bottom: Int) {
    val d = desk
    val n = d.nav
    val c = d.catalog
    val page = dest.page
    val mix = d.mixes.find { it.id.toString() == dest.id }
    val query = if (page == Page.Search) n.query else ""
    val results by produceState(c.all, c, query) {
        value = withContext(Dispatchers.Default) { c.search(query) }
    }
    LaunchedEffect(query) { if (page == Page.Search) scroll.scrollToItem(0) }
    val songs = when (page) {
        Page.Album -> c.albums[dest.id].orEmpty()
        Page.Artist -> c.artists[dest.id].orEmpty()
        Page.Mix -> mix?.tracks.orEmpty()
        Page.Favorites -> c.likes
        Page.Recent -> d.recent
        Page.Search -> results
        else -> c.all
    }
    val busy by d.vm.busy.collectAsStateWithLifecycle()
    val albums = remember(c) { c.albums.keys.toList() }
    val artists = remember(c) { c.artists.keys.toList() }
    val caption = when (page) {
        Page.Home -> "Overtone"
        Page.Album, Page.Artist -> dest.id
        Page.Mix -> mix?.name ?: page.title()
        else -> page.title()
    }
    LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(bottom = bottom.dp)) {
        if (page != Page.Search) item {
            OTGlassNavigationBar(caption, if (page.ordinal > 3) n::back else null) {
                when (page) {
                    Page.Home -> {
                        Action(G.Gear, Page.Settings.title()) { n.go(Page.Settings) }
                        Box(Modifier.size(48.dp).pressable(Page.Profile.title()) { n.go(Page.Profile) }, contentAlignment = Alignment.Center) {
                            Avatar(39)
                        }
                    }
                    Page.Profile -> OTGlassButton(G.Gear, Page.Settings.title()) { n.go(Page.Settings) }
                    Page.Library, Page.Songs -> OTGlassButton(G.Plus, t("Добавить музыку", "Add music")) { n.panel = Panel.Import }
                    Page.Playlists -> OTGlassButton(G.Plus, t("Новый плейлист", "New playlist")) { n.selected = null; n.panel = Panel.Create }
                    Page.Mix -> OTGlassButton(G.Trash, t("Удалить плейлист", "Delete playlist")) { n.panel = Panel.Delete }
                    else -> Unit
                }
            }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = ink.accent, trackColor = ink.lift) }
        when (page) {
            Page.Home -> {
                if (c.all.isEmpty()) item { Welcome(busy) }
                else {
                    if (d.recent.isNotEmpty()) item { Shelf(Page.Recent, d.recent) }
                    if (c.likes.isNotEmpty()) item { Shelf(Page.Favorites, c.likes) }
                    if (albums.isNotEmpty()) item { Shelf(Page.Albums, albums.map { c.albums.getValue(it).first() }) }
                    item {
                        Section(Page.Songs.title()) { n.go(Page.Songs) }
                    }
                    items(min(5, c.all.size)) { i -> TrackRow(c.all[i], { d.play(c.all, i) }) }
                    if (d.mixes.isNotEmpty()) item { Shelf(Page.Playlists, emptyList()) }
                    if (artists.isNotEmpty()) item { Shelf(Page.Artists, artists.map { c.artists.getValue(it).first() }) }
                }
            }
            Page.Library -> {
                item {
                    LibraryLink(G.Liked, Page.Favorites, c.likes.size)
                    LibraryLink(G.Playlist, Page.Playlists, d.mixes.size)
                    LibraryLink(G.Artist, Page.Artists, artists.size)
                    LibraryLink(G.Albums, Page.Albums, albums.size)
                    LibraryLink(G.Songs, Page.Songs, c.all.size)
                    if (d.recent.isNotEmpty()) LibraryLink(G.History, Page.Recent, d.recent.size)
                    if (c.all.isEmpty()) PickButtons(busy)
                    else Section(t("Вся музыка", "All music")) { n.go(Page.Songs) }
                }
                items(min(10, c.all.size)) { i -> TrackRow(c.all[i], { d.play(c.all, i) }) }
            }
            Page.Playlists -> {
                if (d.mixes.isEmpty()) item {
                    Empty(G.Playlist, t("Свои подборки", "Your playlists"),
                        t("Создайте плейлист и добавляйте треки из меню песни.", "Create a playlist, then add tracks from a song’s menu."))
                    OTGlassFloatingButton(t("Новый плейлист", "New playlist"), G.Plus, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) {
                        n.selected = null
                        n.panel = Panel.Create
                    }
                }
                items(d.mixes, key = { it.id }) { row ->
                    Group(row.name, row.tracks) { n.go(Page.Mix, row.id.toString()) }
                }
            }
            Page.Albums, Page.Artists -> {
                val album = page == Page.Albums
                val names = if (album) albums else artists
                if (names.isEmpty()) item { Empty(G.Albums, page.title(),
                    t("Добавьте музыку с тегами альбома и исполнителя.", "Add songs with album and artist tags.")) }
                items(names) { title ->
                    Group(title, (if (album) c.albums else c.artists).getValue(title), !album) {
                        n.go(if (album) Page.Album else Page.Artist, title)
                    }
                }
            }
            Page.Songs, Page.Album, Page.Artist, Page.Mix, Page.Search, Page.Favorites, Page.Recent -> {
                if (songs.isEmpty()) item {
                    when {
                        page == Page.Search && query.isNotBlank() -> Empty(G.Search, t("Ничего не найдено", "No results"),
                            t("Попробуйте другое название или имя исполнителя.", "Try another title or artist."))
                        page == Page.Favorites -> Empty(G.Heart, page.title(),
                            t("Нажмите на сердце в плеере, чтобы сохранить трек здесь.", "Tap the heart in the player to save a song here."))
                        page == Page.Mix -> {
                            Empty(G.Playlist, t("Пока нет треков", "No songs yet"),
                                t("Откройте меню песни и выберите «В плейлист».", "Open a song’s menu and choose Add to playlist."))
                            OTGlassFloatingButton(Page.Songs.title(), G.Songs, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { n.go(Page.Songs) }
                        }
                        else -> {
                            Empty(G.Songs, t("Добавьте музыку", "Add music"),
                                t("Выберите аудиофайлы или найдите музыку на телефоне.", "Choose audio files or scan your device."))
                            PickButtons(busy)
                        }
                    }
                } else {
                    item {
                        if (page == Page.Search) {
                            Section(if (query.isBlank()) t("Все треки", "All songs") else t("Результаты", "Results"))
                        } else {
                            if (page == Page.Album || page == Page.Artist || page == Page.Mix) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Cover(songs.first(), Modifier.size(183.dp), if (page == Page.Artist) 120 else 16)
                                    Gap(13)
                                    val artist = songs.first().artist.takeIf { page == Page.Album && it.isNotBlank() }
                                    Label((artist?.let { "$it  ·  " } ?: "") + t("Треков · ", "Songs · ") +
                                        songs.size, 15, 500, ink.sub)
                                }
                            }
                            val narrow = LocalWindowInfo.current.containerSize.width / LocalDensity.current.density <
                                340f * LocalDensity.current.fontScale
                            if (narrow) Column(Modifier.padding(20.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OTGlassFloatingButton(t("Слушать", "Play"), G.Play, Modifier.fillMaxWidth()) { d.play(songs, 0) }
                                OTGlassFloatingButton(t("Микс", "Shuffle"), G.Shuffle, Modifier.fillMaxWidth(), false) { d.play(songs.shuffled(), 0) }
                            } else Row(Modifier.fillMaxWidth().padding(20.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OTGlassFloatingButton(t("Слушать", "Play"), G.Play, Modifier.weight(1f)) { d.play(songs, 0) }
                                OTGlassFloatingButton(t("Микс", "Shuffle"), G.Shuffle, Modifier.weight(1f), false) { d.play(songs.shuffled(), 0) }
                            }
                        }
                    }
                    itemsIndexed(songs, key = { _, song -> song.uri }) { i, song ->
                        TrackRow(song, { d.play(songs, i) })
                    }
                }
            }
            Page.Stats -> item { Stats(c, d.history, d::play) }
            else -> item { Preferences(page) }
        }
    }
}

@Composable
private fun Welcome(busy: Boolean) {
    val h = LocalWindowInfo.current.containerSize.height / LocalDensity.current.density
    val compact = h < 710 || LocalDensity.current.fontScale > 1.2f
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Gap(if (h > 810) 18 else 4)
        Resonance(Modifier.fillMaxWidth().height((if (compact) h * .22f else h * .355f).coerceIn(116f, 355f).dp))
        Gap(if (compact) 5 else 15)
        Label(t("Ваша музыка", "Your music"), if (compact) 26 else 34, 700, modifier = Modifier.padding(horizontal = 20.dp), align = TextAlign.Center, lines = 2)
        Gap(9)
        Label(t(if (compact) "Слушайте офлайн без регистрации." else "Слушайте треки с телефона без интернета и регистрации.",
            "Listen to music on your device, offline and without an account."), 17, color = ink.sub,
            modifier = Modifier.widthIn(max = 370.dp).padding(horizontal = 26.dp), lines = 4, align = TextAlign.Center)
        Gap(if (compact) 0 else 10)
        PickButtons(busy)
    }
}

@Composable
private fun PickButtons(busy: Boolean) {
    val d = desk
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (busy) Label(t("Ищем музыку…", "Looking for music…"), 17, 500)
        else {
            OTGlassFloatingButton(t(if (LocalDensity.current.fontScale > 1.15f) "Найти музыку" else "Найти на устройстве", "Scan device"), G.Scan,
                Modifier.widthIn(max = 370.dp).fillMaxWidth(), onClick = d.scan)
            Gap(12)
            OTGlassFloatingButton(t("Выбрать файлы", "Choose files"), G.Folder,
                Modifier.widthIn(max = 370.dp).fillMaxWidth(), false, d.files)
        }
    }
}

@Composable
fun Section(label: String, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(label, 22, 700, modifier = Modifier.weight(1f, fill = false), lines = 2)
        if (onClick != null) { Gap(6); Glyph(G.Right, 17, ink.sub) }
    }
}

@Composable
fun Empty(icon: G, title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(start = 30.dp, end = 30.dp, top = 60.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Glyph(icon, 44, ink.accent)
        Gap(17)
        Label(title, 22, 700, lines = 3, align = TextAlign.Center)
        Gap(8)
        Label(detail, 16, color = ink.sub, lines = 6, align = TextAlign.Center)
    }
}

@Composable
private fun Shelf(page: Page, list: List<Track>) {
    val d = desk
    val n = d.nav
    val mixes = page == Page.Playlists
    val artist = page == Page.Artists
    val big = page == Page.Recent || page == Page.Albums
    Section(page.title()) { n.go(page) }
    val width = (LocalWindowInfo.current.containerSize.width / LocalDensity.current.density * (if (big) .44f else .345f)).coerceIn(128f, 214f).dp
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(min(18, if (mixes) d.mixes.size else list.size)) { i ->
            val mix = if (mixes) d.mixes[i] else null
            val song = mix?.tracks?.firstOrNull() ?: list.getOrNull(i)
            val title = when (page) {
                Page.Artists -> song?.artist
                Page.Albums -> song?.album
                Page.Playlists -> mix?.name
                else -> song?.title
            }.orEmpty()
            Column(Modifier.width(width).pressable {
                when (page) {
                    Page.Albums -> n.go(Page.Album, title)
                    Page.Artists -> n.go(Page.Artist, title)
                    Page.Playlists -> n.go(Page.Mix, mix?.id.toString())
                    else -> d.play(list, i)
                }
            }) {
                Cover(song, Modifier.size(width), if (artist) 250 else 13)
                Gap(8)
                Label(title, 15, 600, modifier = Modifier.fillMaxWidth(), align = if (artist) TextAlign.Center else TextAlign.Start)
                if (!artist) Label(if (mix != null) t("Треков · ", "Songs · ") + mix.tracks.size else song?.artist.orEmpty(), 14, color = ink.sub)
                Gap(4)
            }
        }
    }
}

@Composable
private fun Group(name: String, tracks: List<Track>, circle: Boolean = false, go: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = go).padding(20.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(tracks.firstOrNull(), Modifier.size(66.dp), if (circle) 100 else 10)
        Gap(14)
        Column(Modifier.weight(1f)) {
            Label(name, 17, 600)
            Label(t("Треков · ", "Songs · ") + tracks.size, 15, color = ink.sub)
        }
        Glyph(G.Right, 17, ink.sub)
    }
}

@Composable
private fun LibraryLink(icon: G, page: Page, count: Int) {
    val d = desk
    Row(Modifier.fillMaxWidth().clickable { d.nav.go(page) }.padding(start = 22.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 25, ink.accent)
        Gap(17)
        Row(Modifier.weight(1f).drawBehindRule().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Label(page.title(), 18, 500, modifier = Modifier.weight(1f), lines = 2)
            Label(count.toString(), 15, color = ink.sub)
            Gap(7)
            Glyph(G.Right, 16, ink.sub)
        }
    }
}

@Composable
fun Modifier.drawBehindRule(): Modifier {
    val rule = ink.rule
    return drawBehind { drawLine(rule, Offset(0f, size.height), Offset(size.width, size.height), 1f) }
}

@Composable
fun TrackRow(track: Track, play: () -> Unit, queueIndex: Int? = null) {
    val d = desk
    val active by remember(d, track, queueIndex) { derivedStateOf {
        if (queueIndex != null) d.player.value.index == queueIndex else d.player.value.current?.uri == track.uri
    } }
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = play, onLongClick = { d.nav.options(track) })
        .padding(start = 20.dp, end = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(track, Modifier.size(51.dp), 8)
        Gap(13)
        Row(Modifier.weight(1f).drawBehindRule().heightIn(min = 67.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
                Label(track.title, 16, 500, if (active) ink.accent else ink.text)
                Label(track.artist.ifBlank { t("Неизвестный исполнитель", "Unknown artist") }, 14, color = ink.sub)
            }
            if (queueIndex == null) {
                if (track.favorite) { Gap(8); Glyph(G.Liked, 16, ink.accent) }
                Action(G.More, t("Меню", "Menu") + " · " + track.title, 22) { d.nav.options(track) }
            } else Action(G.X, t("Убрать из очереди", "Remove from queue"), 18, ink.sub) { d.audio.remove(queueIndex) }
        }
    }
}

