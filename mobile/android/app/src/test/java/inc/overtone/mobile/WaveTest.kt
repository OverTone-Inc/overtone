package inc.overtone.mobile

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class WaveTest {
    private val songs = List(60) { Track("content://tracks/$it", "Track $it", "A${it%4}", "", 100000) }

    @Test fun batchIsBoundedAndVaried() {
        val batch = waveBatch(songs + songs, emptyList(), random = Random(21))
        assertEquals(24, batch.distinctBy { it.uri }.size)
        assertTrue(batch.zipWithNext().none { it.first.artist == it.second.artist })
    }

    @Test fun recentSongsWaitAndNoDuplicatesInSmallCollection() {
        val two = songs.take(2)
        assertEquals(two.reversed(), waveBatch(two, emptyList(), listOf(two.first().uri)))
        assertEquals(two.take(1), waveBatch(two.take(1), emptyList()))
        assertTrue(waveBatch(emptyList(), emptyList()).isEmpty())
    }

    @Test fun favoritesAndListeningHistoryIncreaseSelection() {
        val tracks = songs.take(8).mapIndexed { index, t -> t.copy(favorite = index == 0) }
        val history = listOf(Listen(tracks[1].uri, 0, 400000))
        val firsts = (1..500).map { waveBatch(tracks, history, random = Random(it)).first() }
        assertTrue(firsts.count { it.favorite } > firsts.count { it == tracks[2] })
        assertTrue(firsts.count { it == tracks[1] } > firsts.count { it == tracks[3] })
    }
}
