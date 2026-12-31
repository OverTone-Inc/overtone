package inc.overtone.mobile

import org.junit.Assert.*
import org.junit.Test

class LyricsTest {
    @Test fun importsPlainUtf8AndKeepsStanzaBreaksWithoutFakeTimecodes() {
        val lines = parseLyrics("\uFEFFЗаголовок\r\n\r\n\r\nСтрока для проверки\r\n")
        assertEquals(listOf(Line("Заголовок"), Line(""), Line("Строка для проверки")), lines)
        assertEquals(-1, lines.lineAt(10_000))
        assertTrue(parseLyrics("[ar:Artist]\n[ti:Title]\n[00:02.30]").isEmpty())
    }

    @Test fun readsFractionsRepeatsAndOutOfOrderTags() {
        val lines = parseLyrics("[01:00][00:03.4] Тест А\n[00:04.25]Тест Б\n[00:03.456]Тест В")
        assertEquals(listOf(3400L, 3456L, 4250L, 60000L), lines.map { it.at })
        assertEquals(lines.first().text, lines.last().text)
        assertEquals(-1, lines.lineAt(3399L))
        assertEquals(0, lines.lineAt(3400L))
        assertEquals(1, lines.lineAt(3456L))
        assertEquals(3, lines.lineAt(60_000L))
        assertEquals(2, lines.lineAt(5000L))
    }

    @Test fun appliesGlobalOffsetEvenAtEndOfFileAndClampsToZero() {
        val lines = parseLyrics("[00:00.01]A\n[00:01.00]B\n[offset:+250]")
        assertEquals(listOf(0L, 750L), lines.map { it.at })
        assertEquals(1200L, parseLyrics("[OFFSET: -200]\n[00:01]A").single().at)
    }

    @Test fun enhancedLyricsKeepSpacesPunctuationAndEndOfVoice() {
        val lines = parseLyrics("[00:02.00]<00:02.10>Раз, <00:02.60>два!<00:03.00>\n[00:04]Три")
        val first = lines.first()
        assertEquals("Раз, два!", first.text)
        assertEquals(listOf(Word(2100L, "Раз, "), Word(2600L, "два!")), first.words)
        assertEquals(-1, first.wordAt(2099L))
        assertEquals(0, first.wordAt(2100L))
        assertEquals(1, first.wordAt(2600L))
        assertEquals(-1, first.wordAt(3000L))
        assertEquals(-1, lines.lineAt(3200L))
        assertEquals(1, lines.lineAt(4000L))
    }

    @Test fun repeatedEnhancedLineMovesAllWordCuesAndBreaks() {
        val lines = parseLyrics("[00:01][00:10]A <00:01.3>B\n[00:02]\n[offset:-50]")
        assertEquals(listOf(1050L, 1350L), lines[0].words.map { it.at })
        assertEquals(listOf(10050L, 10350L), lines[1].words.map { it.at })
        assertEquals(0, lines.lineAt(2049L))
        assertEquals(-1, lines.lineAt(2050L))
        assertEquals(1, lines.lineAt(10050L))
    }

    @Test fun invalidTimingAndHugeExpansionsCannotFloodTheList() {
        assertEquals("Тест", parseLyrics("[00:91.7]bad\n[00:01:90]Тест").single().text)
        assertThrows(IllegalArgumentException::class.java) {
            parseLyrics("[00:03.00]".repeat(2500) + "A".repeat(1000))
        }
    }
}
