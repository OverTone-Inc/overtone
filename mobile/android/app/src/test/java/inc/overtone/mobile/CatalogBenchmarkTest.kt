package inc.overtone.mobile

import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Host-side regression workload. Timings are diagnostic and carry no device pass threshold. */
class CatalogBenchmarkTest {
    @Test fun indexAndSearchLargeCollection() {
        val records = List(10_000) {
            Track("content://test/$it", "Запись $it", "Группа ${it % 100}", "Альбом ${it / 20}", 86_000)
        }
        fun run(): Pair<Long, Long> {
            lateinit var catalog: Catalog
            val index = measureNanoTime { catalog = Catalog(records) }
            val search = measureNanoTime {
                assertEquals(1, catalog.search("гРУПпа 9999").size)
                assertEquals(500, catalog.albums.size)
                assertEquals(100, catalog.artists.size)
            }
            return index to search
        }
        repeat(5) { run() }
        val samples = List(21) { run() }
        println("JVM 10k median in µs, index=${samples.map { it.first }.sorted()[10] / 1000}, " +
            "two-word search=${samples.map { it.second }.sorted()[10] / 1000}")
    }
}
