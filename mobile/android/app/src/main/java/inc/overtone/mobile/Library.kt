package inc.overtone.mobile

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import android.provider.OpenableColumns
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class Track(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val art: String? = null,
    val favorite: Boolean = false,
)

data class Mix(val id: Long, val name: String, val tracks: List<Track>)

@Entity(primaryKeys = ["uri", "at"], indices = [Index("at")])
data class Listen(val uri: String, val at: Long, val ms: Long)

// A null modification time denotes a document explicitly chosen by the user.
// Temporarily disconnected volumes must not erase favorites or mix memberships.
@Entity(tableName = "songs", primaryKeys = ["uri"])
internal data class Song(
    @Embedded val track: Track,
    val modified: Long? = null,
    val available: Boolean = true,
)

@Entity
internal data class Playlist(val name: String, @PrimaryKey(autoGenerate = true) val id: Long = 0)

@Entity(
    indices = [Index("mix", "uri", unique = true), Index("uri")],
    foreignKeys = [
        ForeignKey(Playlist::class, ["id"], ["mix"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Song::class, ["uri"], ["uri"], onDelete = ForeignKey.CASCADE),
    ],
)
internal data class Entry(
    val mix: Long,
    val uri: String,
    @PrimaryKey(autoGenerate = true) val position: Long = 0,
)

internal data class MixRow(val id: Long, val name: String, @Embedded val track: Track?)
internal data class Stamp(val uri: String, val modified: Long, val art: String?, val available: Boolean)

@Dao
internal abstract class LibraryDao {
    @Query("""
        SELECT uri,title,artist,album,duration,art,favorite
        FROM songs WHERE available ORDER BY title COLLATE NOCASE, uri
    """)
    abstract fun songs(): Flow<List<Track>>

    @Query("""
        SELECT p.id,p.name,s.uri,s.title,s.artist,s.album,s.duration,s.art,s.favorite
        FROM Playlist p LEFT JOIN Entry e ON e.mix=p.id
        LEFT JOIN songs s ON s.uri=e.uri AND s.available
        ORDER BY p.id DESC,e.position
    """)
    abstract fun mixes(): Flow<List<MixRow>>

    @Query("SELECT * FROM Listen ORDER BY `at` DESC")
    abstract fun history(): Flow<List<Listen>>

    @Query("SELECT uri, modified, art, available FROM songs WHERE modified IS NOT NULL")
    abstract suspend fun stamps(): List<Stamp>

    @Query("UPDATE songs SET available=0 WHERE uri IN (:uris) AND modified IS NOT NULL")
    abstract suspend fun hide(uris: List<String>)

    @Query("SELECT uri FROM songs WHERE favorite AND uri IN (:uris)")
    abstract suspend fun favorites(uris: List<String>): List<String>

    @Upsert
    abstract suspend fun save(songs: List<Song>)

    // Read favorites in the write transaction, after all slow metadata extraction.
    @Transaction
    open suspend fun merge(batch: List<Song>) {
        val favorites = favorites(batch.map { it.track.uri }).toSet()
        save(batch.map { it.copy(track = it.track.copy(favorite = it.track.uri in favorites)) })
    }

    @Query("UPDATE songs SET favorite = NOT favorite WHERE uri=:uri")
    abstract suspend fun favorite(uri: String)

    @Insert
    abstract suspend fun create(playlist: Playlist): Long

    @Query("""
        INSERT OR IGNORE INTO Entry (mix,uri)
        SELECT p.id,s.uri FROM Playlist p, songs s
        WHERE p.id=:id AND s.uri=:uri AND s.available
    """)
    abstract suspend fun add(id: Long, uri: String)

    @Query("DELETE FROM Entry WHERE mix=:id AND uri=:uri")
    abstract suspend fun remove(id: Long, uri: String)

    @Query("DELETE FROM Playlist WHERE id=:id")
    abstract suspend fun deleteMix(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun begin(listen: Listen): Long

    @Query("UPDATE Listen SET ms=:ms WHERE uri=:uri AND `at`=:at AND ms<:ms")
    abstract suspend fun extend(uri: String, at: Long, ms: Long)

    @Transaction
    open suspend fun record(listen: Listen) {
        if (begin(listen) == -1L) extend(listen.uri, listen.at, listen.ms)
    }

    @Query("DELETE FROM Listen")
    abstract suspend fun clearHistory()

    @Query("DELETE FROM songs WHERE uri=:uri")
    abstract suspend fun forget(uri: String)

    @Query("SELECT DISTINCT art FROM songs WHERE art IS NOT NULL")
    abstract suspend fun covers(): List<String>

    @Query("UPDATE songs SET art=NULL, modified=CASE WHEN modified IS NOT NULL THEN -1 END")
    abstract suspend fun clearCovers()
}

@Database(
    entities = [Song::class, Playlist::class, Entry::class, Listen::class],
    version = 1,
    exportSchema = true,
)
internal abstract class LibraryStore : RoomDatabase() {
    abstract fun library(): LibraryDao
}

class Library internal constructor(context: Context, storage: LibraryStore) {
    private val context = context.applicationContext as android.app.Application
    companion object {
        @Volatile private var instance: Library? = null

        fun get(context: Context): Library = instance ?: synchronized(this) {
            val app = context.applicationContext
            instance ?: Library(
                app,
                Room.databaseBuilder(app, LibraryStore::class.java, "library.db").build(),
            ).also { instance = it }
        }
    }

    private val dao = storage.library()
    private val resolver = this.context.contentResolver
    private val editing = Mutex()
    private val writingHistory = Mutex()
    private var clearedAt = Long.MIN_VALUE
    private val covers get() = File(context.filesDir, "art")

    val tracks: Flow<List<Track>> = dao.songs().distinctUntilChanged().flowOn(Dispatchers.Default)
    val mixes: Flow<List<Mix>> = dao.mixes().map { rows ->
        rows.groupBy { it.id }.map { (id, entries) ->
            Mix(id, entries.first().name, entries.mapNotNull { it.track })
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
    val history: Flow<List<Listen>> = dao.history()

    suspend fun favorite(uri: String) = dao.favorite(uri)
    suspend fun create(name: String): Long {
        require(name.isNotBlank())
        return dao.create(Playlist(name.trim()))
    }

    suspend fun add(id: Long, uri: String) = dao.add(id, uri)
    suspend fun remove(id: Long, uri: String) = dao.remove(id, uri)
    suspend fun deleteMix(id: Long) = dao.deleteMix(id)
    // Clearing during playback must not resurrect the active session at the next checkpoint.
    suspend fun clearHistory() {
        val requestedAt = System.currentTimeMillis()
        writingHistory.withLock {
            dao.clearHistory()
            clearedAt = requestedAt
        }
    }

    suspend fun record(uri: String, at: Long, ms: Long) = writingHistory.withLock {
        if (at >= clearedAt && ms > 0) dao.record(Listen(uri, at, ms))
    }

    suspend fun forget(uri: String) = withContext(Dispatchers.IO) {
        editing.withLock {
            dao.forget(uri)
            val item = Uri.parse(uri)
            if (resolver.persistedUriPermissions.any { it.uri == item && it.isReadPermission }) {
                runCatching { resolver.releasePersistableUriPermission(item, FLAG_GRANT_READ_URI_PERMISSION) }
            }
            pruneCovers()
        }
    }

    private suspend fun pruneCovers() {
        val used = dao.covers().toSet()
        covers.listFiles()?.forEach { if (it.path !in used) it.delete() }
    }

    suspend fun clearArt() = withContext(Dispatchers.IO) {
        editing.withLock {
            dao.clearCovers()
            pruneCovers()
        }
    }

    /** Returns the number of indexed files. A failed query never hides earlier results. */
    suspend fun scan(): Int = withContext(Dispatchers.IO) {
        editing.withLock {
            val collection = Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val columns = arrayOf(
                Media._ID, Media.TITLE, Media.ARTIST, Media.ALBUM, Media.DURATION,
                Media.DISPLAY_NAME, Media.DATE_MODIFIED,
            )
            val selection = "${Media.IS_PENDING}=0 AND ${Media.IS_MUSIC}!=0"
            val previous = dao.stamps().associateByTo(mutableMapOf()) { it.uri }
            val changed = ArrayList<Song>(64)
            val cursor = resolver.query(collection, columns, selection, null, null)
                ?: throw IOException("MediaStore unavailable")
            val count = cursor.use {
                while (it.moveToNext()) {
                    ensureActive()
                    val uri = ContentUris.withAppendedId(collection, it.getLong(0))
                    val modified = it.getLong(6)
                    val stamp = previous.remove(uri.toString())
                    if (stamp != null && stamp.available && modified > 0 && modified == stamp.modified &&
                        (stamp.art == null || File(stamp.art).isFile)
                    ) continue
                    val track = Track(
                        uri = uri.toString(),
                        title = tag(it.getString(1)).ifEmpty { fileTitle(it.getString(5), uri) },
                        artist = tag(it.getString(2)),
                        album = tag(it.getString(3)),
                        duration = it.getLong(4).coerceAtLeast(0),
                        art = runCatching { readTags(uri) { artwork() } }.getOrNull(),
                    )
                    changed += Song(track, modified)
                    if (changed.size == 64) {
                        dao.merge(changed)
                        changed.clear()
                    }
                }
                it.count
            }
            if (changed.isNotEmpty()) dao.merge(changed)
            previous.values.filter { it.available }.map { it.uri }.chunked(500).forEach { dao.hide(it) }
            pruneCovers()
            count
        }
    }

    /** Accept only grants that will survive a process restart. Never copy the audio itself. */
    suspend fun importFiles(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        editing.withLock {
            var imported = 0
            uris.distinct().chunked(64).forEach { batch ->
                val songs = batch.mapNotNull { uri ->
                    ensureActive()
                    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return@mapNotNull null
                    // A broken document must not discard the rest of the selection.
                    runCatching {
                        val track = readDocument(uri)
                        resolver.takePersistableUriPermission(uri, FLAG_GRANT_READ_URI_PERMISSION)
                        Song(track)
                    }.getOrNull()
                }
                if (songs.isNotEmpty()) dao.merge(songs)
                imported += songs.size
            }
            pruneCovers()
            imported
        }
    }

    private fun readDocument(uri: Uri): Track {
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return readTags(uri) {
            val duration = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0) ?: 0L
            val audio = extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
            require(audio == "yes" || (audio == null && duration > 0))
            Track(
                uri = uri.toString(),
                title = tag(extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
                    .ifEmpty { fileTitle(name, uri) },
                artist = tag(extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)),
                album = tag(extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)),
                duration = duration,
                art = runCatching { artwork() }.getOrNull(),
            )
        }
    }

    private fun tag(value: String?) = value.orEmpty().trim()
        .takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty().take(1024)

    private fun fileTitle(name: String?, uri: Uri): String =
        (name ?: uri.lastPathSegment).orEmpty().substringAfterLast('/').substringBeforeLast('.')
            .take(1024).ifBlank { uri.toString().takeLast(64) }

    private inline fun <T> readTags(uri: Uri, extract: MediaMetadataRetriever.() -> T): T {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(context, uri)
            reader.extract()
        } finally {
            reader.release()
        }
    }

    // Deduplicate repeated album art. Downsample before decoding to keep peak memory bounded.
    private fun MediaMetadataRetriever.artwork(): String? {
        val source = embeddedPicture ?: return null
        if (source.size > 16 * 1024 * 1024) return null
        val target = File(covers, "${UUID.nameUUIDFromBytes(source)}.jpg")
        if (target.isFile) return target.path
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, opts)
        if (opts.outWidth !in 1..32768 || opts.outHeight !in 1..32768) return null
        opts.inJustDecodeBounds = false
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 1400) {
            opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
        }
        val bitmap = BitmapFactory.decodeByteArray(source, 0, source.size, opts) ?: return null
        covers.mkdirs()
        val tmp = File(covers, "incoming.tmp")
        try {
            val saved = tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            return if (saved && tmp.renameTo(target)) target.path else null
        } finally {
            tmp.delete()
            bitmap.recycle()
        }
    }
}
