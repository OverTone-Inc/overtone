package inc.overtone.mobile

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject

enum class Glass { Ultra, Balanced, Lite, Solid }
enum class Mode { Dark, OLED, Light }

data class Style(
    val mode: Mode = Mode.Dark,
    val accent: Int = 0,
    val dynamic: Boolean = true,
    val glass: Glass = Glass.Balanced,
    val systemFont: Boolean = false
) {
    fun json() = JSONObject().put("schema", 1).put("mode", mode.name)
        .put("accent", accent).put("dynamic", dynamic).put("glass", glass.name)
        .put("systemFont", systemFont)

    companion object {
        fun parse(json: JSONObject): Style {
            require(json.getInt("schema") == 1)
            return Style(Mode.valueOf(json.getString("mode")),
                json.getInt("accent").also { require(it in 0..4) },
                json.getBoolean("dynamic"), Glass.valueOf(json.getString("glass")),
                json.getBoolean("systemFont"))
        }
    }
}

data class Prefs(
    val en: Boolean = false,
    val name: String = "",
    val stats: Boolean = true,
    val audio: Boolean = true,
    val lyrics: Boolean = true,
    val themes: Boolean = true,
    val fade: Boolean = false,
    val lyricSize: Int = 28,
    val centered: Boolean = false,
    val style: Style = Style()
) {
    fun t(ru: String, english: String) = if (en) english else ru
    fun json() = JSONObject().put("en", en).put("name", name).put("stats", stats)
        .put("audio", audio).put("lyrics", lyrics).put("themes", themes).put("fade", fade)
        .put("lyricSize", lyricSize).put("centered", centered).put("style", style.json()).toString()
    companion object {
        fun read(value: String?): Prefs = runCatching {
            val obj = JSONObject(value ?: return Prefs())
            with(obj) {
                Prefs(optBoolean("en"), optString("name"), optBoolean("stats", true),
                    optBoolean("audio", true), optBoolean("lyrics", true), optBoolean("themes", true),
                    optBoolean("fade"), optInt("lyricSize", 28).coerceIn(18, 42),
                    optBoolean("centered"), Style.parse(getJSONObject("style")))
            }
        }.getOrDefault(Prefs())
    }
}

private val Context.store by preferencesDataStore("overtone")
private val key = stringPreferencesKey("settings")
val Context.settings: Flow<Prefs> get() = store.data.catch {
    if (it is IOException) emit(emptyPreferences()) else throw it
}.map { Prefs.read(it[key]) }.distinctUntilChanged()

data class Catalog(val all: List<Track> = emptyList()) {
    val index = all.associateBy { it.uri }
    val likes = all.filter { it.favorite }
    val albums = all.filter { it.album.isNotBlank() }.groupBy { it.album }
    val artists = all.filter { it.artist.isNotBlank() }.groupBy { it.artist }

    fun search(query: String): List<Track> {
        val parts = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return all
        return all.filter { song ->
            parts.all { song.title.contains(it, true) || song.artist.contains(it, true) ||
                song.album.contains(it, true) }
        }
    }
}

class Studio(private val app: Application) : AndroidViewModel(app) {
    val db = Library.get(app)
    val audio = Audio(app)
    val prefs = app.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Prefs())
    val catalog = db.tracks.map { Catalog(it) }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Catalog())
    val busy = MutableStateFlow(false)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val songRevision = MutableStateFlow(0)

    fun note(ru: String, en: String) { messages.tryEmit(prefs.value.t(ru, en)) }
    fun work(action: suspend () -> Unit) = viewModelScope.launch {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            note("Нет доступа к файлу. Выберите его заново.", "Access denied. Select the file again.")
        } catch (_: Exception) {
            note("Не удалось выполнить действие. Проверьте файл.", "Action failed. Check the file.")
        }
    }

    fun update(block: Prefs.() -> Prefs) {
        work { app.store.edit { it[key] = Prefs.read(it[key]).block().json() } }
    }

    fun ingest(uris: List<Uri>? = null) {
        if (!busy.compareAndSet(false, true)) return
        work {
            try {
                val n = if (uris == null) db.scan() else db.importFiles(uris)
                when {
                    uris == null && n == 0 -> note("Музыка не найдена. Выберите файлы вручную.", "No music found. Try choosing files.")
                    uris == null -> note("Найдено треков · $n", "Tracks found · $n")
                    n == 0 -> note("Не удалось прочитать аудиофайлы", "Could not read audio files")
                    else -> note("Добавлено · $n из ${uris.size}", "Added · $n of ${uris.size}")
                }
            } finally { busy.value = false }
        }
    }

    private fun wordsFile(uri: String) =
        AtomicFile(File(app.filesDir, "lyrics/${UUID.nameUUIDFromBytes(uri.toByteArray())}.txt"))

    suspend fun words(uri: String): List<Line> = withContext(Dispatchers.IO) {
        runCatching { parseLyrics(wordsFile(uri).readFully().decodeToString()) }.getOrDefault(emptyList())
    }

    fun load(uri: Uri, song: String? = null) = work {
        withContext(Dispatchers.IO) {
            val max = if (song == null) 16384 else 512 * 1024
            val bytes = requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                val buffer = ByteArray(max + 1)
                var n = 0
                while (n <= max) {
                    val read = input.read(buffer, n, buffer.size - n)
                    if (read < 0) break
                    n += read
                }
                require(n in 1..max)
                buffer.copyOf(n)
            }
            val text = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
            if (song == null) {
                val style = Style.parse(JSONObject(text))
                update { copy(style = style, themes = true) }
            } else {
                require('\u0000' !in text && parseLyrics(text).isNotEmpty())
                val target = wordsFile(song)
                val out = target.startWrite()
                try {
                    out.write(text.toByteArray())
                    target.finishWrite(out)
                } catch (e: IOException) {
                    target.failWrite(out)
                    throw e
                }
                songRevision.update { it + 1 }
            }
        }
        note("Импорт завершён", "Import complete")
    }

    fun export(uri: Uri) = work {
        withContext(Dispatchers.IO) {
            requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use {
                it.write(prefs.value.style.json().toString(2).toByteArray())
            }
        }
        note("Тема сохранена", "Theme saved")
    }

    override fun onCleared() = audio.close()
}

// A small sample is enough for the accent, even when the source image is large.
suspend fun coverHue(path: String?): Float? = withContext(Dispatchers.Default) {
    if (path == null) return@withContext null
    val image = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 32 })
        ?: return@withContext null
    val weights = FloatArray(36)
    val hsv = FloatArray(3)
    for (x in 0 until image.width) for (y in 0 until image.height) {
        android.graphics.Color.colorToHSV(image.getPixel(x, y), hsv)
        weights[hsv[0].toInt() / 10 % 36] += hsv[1] * hsv[2]
    }
    image.recycle()
    weights.indices.maxBy { weights[it] }.takeIf { weights[it] > 0.1f }?.let { it * 10f + 5f }
}
