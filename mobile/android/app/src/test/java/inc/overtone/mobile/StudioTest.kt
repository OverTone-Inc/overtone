package inc.overtone.mobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StudioTest {
    @Test fun searchUsesAllWordsInAnyOrder() {
        val a = Track("content://a", "Морской берег", "Север", "Этюды", 1, favorite = true)
        val b = a.copy(uri = "content://b", title = "Тихий океан", favorite = false)
        val catalog = Catalog(listOf(a, b))
        assertEquals(listOf(a), catalog.search("  БЕРЕГ    север   этюд  "))
        assertEquals(listOf(a, b), catalog.search("ЭТЮДЫ"))
        assertTrue(catalog.search("берег океан").isEmpty())
        assertEquals(listOf(a), catalog.likes)
    }

    @Test fun themeExportExcludesPersonalSettingsAndRejectsFutureFormats() {
        val sample = Prefs(true, "Слушатель", stats = false, centered = true,
            style = Style(Mode.OLED, 3, false, Glass.Ultra, true))
        assertEquals(sample, Prefs.read(sample.json()))
        val json = sample.style.json()
        assertFalse(json.has("name"))
        assertEquals(sample.style, Style.parse(JSONObject(json.toString())))
        assertThrows(IllegalArgumentException::class.java) { Style.parse(json.put("schema", 3)) }
        assertThrows(IllegalArgumentException::class.java) { Style.parse(json.put("schema", 1).put("accent", -1)) }
        assertEquals(Prefs(), Prefs.read("{malformed"))
    }

    @Test fun previousScreenSurvivesSheetAndPlayer() {
        val nav = Nav()
        nav.go(Page.Library)
        nav.go(Page.Artist, "Пример")
        nav.full = true
        nav.panel = Panel.Queue
        nav.back()
        assertTrue(nav.full)
        nav.back()
        assertEquals(Destination(Page.Artist, "Пример"), nav.route)
        nav.back()
        assertEquals(Page.Library, nav.route.page)
        nav.back()
        assertEquals(Page.Home, nav.route.page)
    }

    @Test fun playbackTimeFormatting() {
        assertEquals("0:00", clockText(-5))
        assertEquals("1:01", clockText(61999))
        assertEquals("101:09", clockText(6069000))
    }
}
