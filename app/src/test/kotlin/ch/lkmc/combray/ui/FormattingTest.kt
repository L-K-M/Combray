package ch.lkmc.combray.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormattingTest {
    private val style = SpanStyle(fontWeight = FontWeight.SemiBold)

    /** The highlighted parts of [text], in order. */
    private fun marked(text: String, query: String): List<String> {
        val highlighted: AnnotatedString = highlightMatches(text, query, style)
        assertEquals(text, highlighted.text)
        assertTrue(highlighted.spanStyles.all { it.item == style })
        return highlighted.spanStyles.map { text.substring(it.start, it.end) }
    }

    @Test
    fun matchesIgnoreCaseAndAccents() {
        assertEquals(listOf("Café", "CAFE"), marked("Café or CAFE", "cafe"))
        assertEquals(listOf("creme"), marked("creme brulee", "crème"))
        assertEquals(listOf("Zürich"), marked("Zürich", "zurich"))
    }

    @Test
    fun aDecomposedAccentIsMarkedWithItsLetter() {
        // "e" followed by U+0301 COMBINING ACUTE ACCENT, written out so no editor composes it.
        val decomposed = "Cafe\u0301 noir"
        assertEquals(listOf("Cafe\u0301"), marked(decomposed, "cafe"))
    }

    @Test
    fun oneHanOrKanaCharacterIsAWordButOneLatinLetterIsNot() {
        assertEquals(listOf("東"), marked("東京", "東"))
        assertEquals(listOf("カ"), marked("カフェ", "カ"))
        assertEquals(emptyList<String>(), marked("a cat", "a"))
    }

    @Test
    fun overlappingAndTouchingTermsMergeIntoOneRange() {
        assertEquals(listOf("Combray"), marked("Combray", "comb bray"))
        assertEquals(listOf("Combray"), marked("Combray", "com bray"))
        assertEquals(listOf("aaaa"), marked("aaaa b", "aa"))
    }

    @Test
    fun everyOccurrenceOfEveryTermIsMarked() {
        assertEquals(listOf("Lost", "Time", "lost"), marked("Lost Time, lost again", "  time\tLOST "))
    }

    @Test
    fun shortTermsBlankQueriesAndMissesMarkNothing() {
        assertEquals(emptyList<String>(), marked("a b c", "a b"))
        assertEquals(emptyList<String>(), marked("Madeleine", ""))
        assertEquals(emptyList<String>(), marked("Madeleine", "   "))
        assertEquals(emptyList<String>(), marked("Madeleine", "tea"))
        assertEquals(emptyList<String>(), marked("", "tea"))
    }

    @Test
    fun markupInTheTextStaysPlainText() {
        assertEquals(listOf("mark"), marked("<b>mark</b>", "mark"))
    }

    @Test
    fun aHugeTitleIsMarkedOnlyWhereARowCanShowIt() {
        // A page chooses its title. One span per occurrence in all of it made laying out the row
        // quadratic in the number of matches, enough to freeze typing in Recent's filter.
        val title = "news ".repeat(20_000)
        val highlighted = highlightMatches(title, "news", style)
        assertEquals(title, highlighted.text)
        assertEquals(0, highlighted.spanStyles.first().start)
        assertTrue(highlighted.spanStyles.size <= 60)
        assertTrue(highlighted.spanStyles.all { it.end <= 300 })
    }

    @Test
    fun aBlobPageHasTheConnectionOfThePageThatMadeIt() {
        assertEquals(PageConnection.CLEARTEXT, PageConnection.of("http://bank.example/"))
        assertEquals(PageConnection.CLEARTEXT, PageConnection.of("blob:http://bank.example/0b6a"))
        assertEquals(PageConnection.CLEARTEXT, PageConnection.of("BLOB:HTTP://bank.example/0b6a"))
        assertEquals(PageConnection.HTTPS, PageConnection.of("https://bank.example/"))
        assertEquals(PageConnection.HTTPS, PageConnection.of("blob:https://bank.example/0b6a"))
        assertEquals(PageConnection.NONE, PageConnection.of("data:text/html,x"))
        assertEquals(PageConnection.NONE, PageConnection.of("about:blank"))
        // A blob made by an opaque origin names no site and no connection.
        assertEquals(PageConnection.NONE, PageConnection.of("blob:null/0b6a"))
    }

    @Test
    fun monogramIsTheHostsFirstLetter() {
        assertEquals("E", monogram("https://www.example.org/page"))
        assertEquals("K", monogram("https://kagi.com/search?q=x"))
        assertEquals("9", monogram("https://9gag.com/"))
        assertEquals("+", monogram(null))
    }

    @Test
    fun hostlessPagesGetANeutralMonogram() {
        assertEquals("•", monogram("data:text/html,x"))
        assertEquals("•", monogram("about:blank"))
        assertEquals("•", monogram("file:///sdcard/a.html"))
        assertEquals("•", monogram("blob:null/0f1e"))
        // A blob made by a web page still names that page's site.
        assertEquals("E", monogram("blob:https://example.org/0f1e"))
    }

    @Test
    fun daysCountByCalendarNotByHours() {
        val zurich = ZoneId.of("Europe/Zurich")
        fun at(text: String) = LocalDateTime.parse(text).atZone(zurich).toInstant().toEpochMilli()

        val lateEvening = calendarDay(at("2026-10-20T23:59"), zurich)
        val justAfterMidnight = calendarDay(at("2026-10-21T00:01"), zurich)
        assertEquals(DayName.YESTERDAY, dayName(lateEvening, justAfterMidnight))
        assertEquals(DayName.TODAY, dayName(justAfterMidnight, calendarDay(at("2026-10-21T23:59"), zurich)))

        // Summer time ends on 25 October 2026: that day has 25 hours, and still counts as one.
        val beforeChange = calendarDay(at("2026-10-24T12:00"), zurich)
        val afterChange = calendarDay(at("2026-10-26T00:30"), zurich)
        assertEquals(2L, afterChange - beforeChange)
    }

    @Test
    fun thePastWeekIsNamedByWeekdayOlderDaysByDate() {
        val today = 20_000L
        assertEquals(DayName.TODAY, dayName(today, today))
        assertEquals(DayName.YESTERDAY, dayName(today - 1, today))
        assertEquals(DayName.WEEKDAY, dayName(today - 2, today))
        assertEquals(DayName.WEEKDAY, dayName(today - 6, today))
        assertEquals(DayName.DATE, dayName(today - 7, today))
        // A clock set back can leave a visit dated after today.
        assertEquals(DayName.DATE, dayName(today + 1, today))
    }

    @Test
    fun pagesWithoutAHostGetAFixedLabelByScheme() {
        assertEquals(HostlessPage.DATA, HostlessPage.of("data:text/html,<!--://accounts.example.com/-->"))
        assertEquals(HostlessPage.DATA, HostlessPage.of("DATA:text/plain,x"))
        assertEquals(HostlessPage.BLANK, HostlessPage.of("about:blank"))
        assertEquals(HostlessPage.BLANK, HostlessPage.of("about:blank#top"))
        assertEquals(HostlessPage.LOCAL_FILE, HostlessPage.of("file:///sdcard/a.html"))
    }

    @Test
    fun hostlessPagesShowOnlyTheirSchemeAndNeverTheirAddress() {
        assertEquals("data:", displayHost("data:text/html,<!--://accounts.example.com/-->"))
        assertEquals("about:blank", displayHost("about:blank#top"))
        assertEquals("file:", displayHost("file:///sdcard/a.html"))
        assertEquals("javascript:", displayHost("javascript:alert(1)"))
        // Surrounding space is ignored, as HostNames.of ignores it.
        assertEquals("data:", displayHost("  data:text/html,x"))
        assertEquals("…", displayHost("accounts.example.com:x"))
        assertEquals("example.org", displayHost("https://www.example.org/a"))
        // "www.com" is the site's own name, not a spelling of "com": it must not collapse.
        assertEquals("www.com", displayHost("https://www.com/"))
        assertEquals("www.dev", displayHost("https://www.dev/path"))
        // A blob: page shows the site that made it.
        assertEquals("a.test", displayHost("blob:https://www.a.test/0f1e"))
        assertEquals("…", displayHost("a.b://accounts.example.com/"))
    }

    @Test
    fun otherHostlessPagesNeverShowTheirOwnText() {
        // A page picks its scheme and path too: "accounts.example.com:" is a valid scheme.
        assertEquals(HostlessPage.OTHER, HostlessPage.of("accounts.example.com:x"))
        assertEquals(HostlessPage.OTHER, HostlessPage.of("about:accounts.example.com"))
        assertEquals(HostlessPage.OTHER, HostlessPage.of("blob:null/0f1e"))
        assertEquals(HostlessPage.OTHER, HostlessPage.of("https://"))
    }

    @Test
    fun aClosedTabsTitleIsOneBoundedLine() {
        assertEquals(null, closedTabTitle(null))
        assertEquals(null, closedTabTitle("  \n\t "))
        assertEquals("A tidy title", closedTabTitle("  A tidy\n title  "))
        // Bidi overrides cannot pose as the app's own confirmation.
        assertEquals("safe", closedTabTitle("sa\u202Efe"))
        // 120 characters plus the ellipsis.
        assertEquals(121, closedTabTitle("x".repeat(4_000))?.length)
        assertTrue(closedTabTitle("x".repeat(4_000))!!.endsWith("\u2026"))
    }
}
