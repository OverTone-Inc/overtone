package inc.overtone.mobile

import android.os.Bundle
import android.os.Looper
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioTest {
    private val a = Track("content://media/external/audio/media/9", "Тестовый трек",
        "Исполнитель", "Альбом", 15_000L, "/data/local/обложка 1.jpg", true)
    private val b = Track("content://documents/document/music%3A4", "A", "B", "C", 100_000L)

    @Test fun sessionMetadataPreservesIdentityAndArtwork() {
        for (track in listOf(a, b)) {
            val item = track.asItem()
            assertEquals(track.uri, item.mediaId)
            assertEquals(track.title, item.mediaMetadata.title)
            assertEquals(track, item.asTrack())
        }
    }

    @Test fun checkpointPersistsOrderDuplicatesAndPositionIndependently() {
        val store = PlaybackStore(RuntimeEnvironment.getApplication())
        val point = Checkpoint(2, a.uri, 4000, true, Player.REPEAT_MODE_ONE, 0.6f)
        val items = listOf(a, b, a)
        store.save(items.map { it.asItem() }, point)
        store.save(null, point.copy(position = 5000))
        val (queue, saved) = store.load()
        assertEquals(items, queue.map { it.asTrack() })
        assertEquals(point.copy(position = 5000), saved)

        store.save(emptyList(), point.copy(uri = null, position = 0))
        assertTrue(store.load().first.isEmpty())
    }

    @Test fun coldStartRequiresAPersistedNonEmptyQueueToBind() {
        val store = PlaybackStore(RuntimeEnvironment.getApplication())
        val point = Checkpoint(0, a.uri, 0, false, Player.REPEAT_MODE_OFF, 1f)
        assertFalse(store.hasQueue())
        store.save(listOf(a.asItem()), point)
        assertTrue(store.hasQueue())
        store.save(emptyList(), point.copy(uri = null))
        assertFalse(store.hasQueue())
    }

    @Test fun waveSurvivesAQueueCheckpoint() {
        val store = PlaybackStore(RuntimeEnvironment.getApplication())
        store.save(listOf(a.asItem(wave = true), b.asItem()),
            Checkpoint(0, a.uri, 4000, false, Player.REPEAT_MODE_ALL, 1f))
        val (items, position) = store.load()
        assertTrue(items.first().mediaMetadata.extras!!.getBoolean("overtoneWave"))
        assertFalse(items.last().mediaMetadata.extras!!.getBoolean("overtoneWave"))
        assertEquals(Player.REPEAT_MODE_ALL, position.repeat)
    }

    @Test fun replayRejectsNetworkUrisAndDamagedQueue() {
        val app = RuntimeEnvironment.getApplication()
        val store = PlaybackStore(app)
        val remote = b.copy(uri = "https://example.invalid/track")
        store.save(listOf(remote.asItem(), a.asItem()), Checkpoint(0, remote.uri, 7654, false, 0, 1f))
        val (queue, saved) = store.load()
        assertEquals(listOf(a), queue.map { it.asTrack() })
        assertEquals(0L, saved.position)
        File(app.noBackupFilesDir, "queue.json").writeText("[{")
        assertTrue(store.load().first.isEmpty())
    }

    @Test fun listeningClockExcludesPausesAndTracksEachRepeat() {
        val clock = ListeningClock()
        assertNull(clock.update(a.uri, true, true, 0, 1000))
        assertEquals(ListeningClock.Sample(a.uri, 1000, 2000),
            clock.update(a.uri, false, false, 2000, 3000))
        clock.update(a.uri, true, false, 6000, 7000)
        assertEquals(ListeningClock.Sample(a.uri, 1000, 3000),
            clock.update(a.uri, true, true, 7000, 8000))
        assertEquals(ListeningClock.Sample(a.uri, 8000, 1400),
            clock.update(b.uri, true, true, 8400, 9400))
        clock.reset()
        assertNull(clock.update(b.uri, false, false, 9500, 10500))
    }

    @Test fun fadeIsSymmetricAndBypassedForShortOrUnknownDuration() {
        assertEquals(0f, fadeLevel(0, 5000), 0f)
        assertEquals(.5f, fadeLevel(400, 5000), 0f)
        assertEquals(1f, fadeLevel(2200, 5000), 0f)
        assertEquals(.5f, fadeLevel(4600, 5000), 0f)
        assertEquals(0f, fadeLevel(5500, 5000), 0f)
        assertEquals(1f, fadeLevel(0, 200), 0f)
        assertEquals(1f, fadeLevel(123, -1), 0f)
    }

    private fun awaitMain(condition: () -> Boolean) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("No Media3 callback within three seconds")
    }

    @OptIn(UnstableApi::class)
    @Test fun serviceRestoresIdleAndAcceptsQueueCommandsWithoutStartingPlayback() {
        val app = RuntimeEnvironment.getApplication()
        val point = Checkpoint(1, b.uri, 2000, false, Player.REPEAT_MODE_ALL, .8f)
        PlaybackStore(app).save(listOf(a.asItem(), b.asItem()), point)
        val handle = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val service = handle.get()
            val info = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                app.packageName, Process.myPid(), Process.myUid(), 1, 1, true, Bundle.EMPTY, true
            )
            val session = service.onGetSession(info)
            service.addSession(session)
            val player = session.player
            awaitMain { player.mediaItemCount == 2 }
            assertEquals(b.uri, player.currentMediaItem?.mediaId)
            assertEquals(2000L, player.currentPosition)
            assertEquals(.8f, player.volume, .001f)
            assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
            val future = MediaController.Builder(app, session.token).buildAsync()
            try {
                awaitMain { future.isDone }
                val remote = future.get(1, TimeUnit.SECONDS)
                assertFalse(remote.playWhenReady)
                assertEquals(Player.STATE_IDLE, remote.playbackState)
                remote.seekTo(0, 1000L)
                remote.removeMediaItem(1)
                remote.shuffleModeEnabled = true
                awaitMain { player.mediaItemCount == 1 && player.shuffleModeEnabled }
                assertEquals(a.uri, player.currentMediaItem?.mediaId)
                assertEquals(1000L, player.currentPosition)
                assertFalse(service.isPlaybackOngoing)
            } finally {
                MediaController.releaseFuture(future)
            }
        } finally {
            handle.destroy()
        }
    }
}
