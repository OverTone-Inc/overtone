package inc.overtone.mobile

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore.Audio.Media
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryTest {
    private lateinit var context: Context
    private lateinit var db: LibraryStore
    private lateinit var library: Library
    private val first = Uri.parse("content://test.documents/first.flac")
    private val second = Uri.parse("content://test.documents/second.ogg")

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, LibraryStore::class.java).build()
        library = Library(context, db)
        for (uri in listOf(first, second)) {
            val source = DataSource.toDataSource(context, uri)
            ShadowMediaMetadataRetriever.addMetadata(
                source, MediaMetadataRetriever.METADATA_KEY_DURATION, "203000",
            )
            ShadowMediaMetadataRetriever.addMetadata(
                source, MediaMetadataRetriever.METADATA_KEY_ARTIST, " Исполнитель ",
            )
        }
    }

    @After
    fun close() {
        db.close()
    }

    @Test
    fun importPersistsOnlySelectedAudioAndRespectsFavorites() = runBlocking {
        val invalid = Uri.parse("content://test.documents/invalid")
        ShadowMediaMetadataRetriever.addException(DataSource.toDataSource(context, invalid), SecurityException())
        assertEquals(1, library.importFiles(listOf(first, first, invalid, Uri.parse("https://example.org"))))
        val track = library.tracks.first().single()
        assertEquals(Track(first.toString(), "first", "Исполнитель", "", 203000), track)
        assertTrue(context.contentResolver.persistedUriPermissions.any { it.uri == first && it.isReadPermission })
        library.favorite(track.uri)
        library.importFiles(listOf(first))
        assertTrue(library.tracks.first().single().favorite)
        library.favorite(track.uri)
        assertFalse(library.tracks.first().single().favorite)
        library.forget(track.uri)
        assertTrue(library.tracks.first().isEmpty())
        assertTrue(context.contentResolver.persistedUriPermissions.none { it.uri == first })
    }

    @Test
    fun orderedPlaylistHasNoDuplicatesAndCascadesOnRemoval() = runBlocking {
        library.importFiles(listOf(first, second))
        val id = library.create("  Дорога  ")
        assertEquals(Mix(id, "Дорога", emptyList()), library.mixes.first().single())
        library.add(id, second.toString())
        library.add(id, first.toString())
        library.add(id, second.toString())
        assertEquals(listOf("second", "first"), library.mixes.first().single().tracks.map { it.title })
        library.remove(id, second.toString())
        assertEquals("first", library.mixes.first().single().tracks.single().title)
        library.forget(first.toString())
        assertTrue(library.mixes.first().single().tracks.isEmpty())
        library.deleteMix(id)
        library.add(id, second.toString())
        assertTrue(library.mixes.first().isEmpty())
    }

    @Test
    fun historyMatchesMonotonicCheckpointsWithoutInflatingListeningTime() = runBlocking {
        library.record("a", 100, 1100)
        library.record("a", 100, 3500)
        library.record("a", 100, 2500)
        library.record("b", 200, 0)
        library.record("a", 300, 10)
        assertEquals(listOf(Listen("a", 300, 10), Listen("a", 100, 3500)), library.history.first())
        library.clearHistory()
        library.record("a", 300, 91000)
        assertTrue(library.history.first().isEmpty())
        val next = System.currentTimeMillis() + 1
        library.record("a", next, 2000)
        assertEquals(listOf(Listen("a", next, 2000)), library.history.first())
    }

    @Test
    fun collectionSurvivesClosingAndReopeningRoom() = runBlocking {
        db.close()
        val name = "reopen-library.db"
        context.deleteDatabase(name)
        try {
            db = Room.databaseBuilder(context, LibraryStore::class.java, name).build()
            library = Library(context, db)
            library.importFiles(listOf(first))
            library.favorite(first.toString())
            library.add(library.create("Night"), first.toString())
            library.record(first.toString(), 500, 30000)
            db.close()
            db = Room.databaseBuilder(context, LibraryStore::class.java, name).build()
            library = Library(context, db)
            assertTrue(library.tracks.first().single().favorite)
            assertEquals(first.toString(), library.mixes.first().single().tracks.single().uri)
            assertEquals(30000L, library.history.first().single().ms)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun successfulRescanHidesMissingMediaAndPreservesDocumentsAndPlaylists() = runBlocking {
        val media = Robolectric.setupContentProvider(TestMediaProvider::class.java, "media")
        library.importFiles(listOf(first))
        assertEquals(1, library.scan())
        val track = library.tracks.first().single { it.uri.startsWith("content://media/") }
        assertEquals("Дождь", track.title)
        assertEquals("", track.artist)
        library.favorite(track.uri)
        val mix = library.create("Дома")
        library.add(mix, track.uri)
        media.mounted = false
        assertEquals(0, library.scan())
        assertEquals(first.toString(), library.tracks.first().single().uri)
        assertTrue(library.mixes.first().single().tracks.isEmpty())
        media.mounted = true
        assertEquals(1, library.scan())
        assertTrue(library.mixes.first().single().tracks.single().favorite)
    }

    class TestMediaProvider : ContentProvider() {
        var mounted = true
        override fun onCreate() = true
        override fun getType(uri: Uri) = "audio/flac"
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(
            uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?,
        ) = 0

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): Cursor {
            val columns = requireNotNull(projection)
            return MatrixCursor(columns).apply {
                if (mounted) addRow(columns.map {
                    when (it) {
                        Media._ID -> 79
                        Media.TITLE -> "Дождь"
                        Media.ARTIST -> "<unknown>"
                        Media.DURATION -> 36000
                        Media.DATE_MODIFIED -> 314
                        else -> null
                    }
                })
            }
        }
    }
}
