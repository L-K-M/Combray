package ch.lkmc.combray.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Reader progress line's fraction: stable per item, clamped to the article. */
class ReaderProgressTest {
    @Test
    fun aOneItemArticleHasNoProgress() {
        assertEquals(0f, readerProgress(0, 1), 0f)
        assertEquals(0f, readerProgress(0, 0), 0f)
    }

    @Test
    fun theFirstItemIsTheStart() {
        assertEquals(0f, readerProgress(0, 10), 0f)
    }

    @Test
    fun theLastItemIsTheEnd() {
        assertEquals(1f, readerProgress(9, 10), 0f)
    }

    @Test
    fun aMiddleItemIsProportional() {
        assertEquals(0.5f, readerProgress(4, 9), 0.0001f)
    }

    @Test
    fun anOutOfRangeIndexIsClamped() {
        assertEquals(1f, readerProgress(11, 10), 0f)
        assertEquals(0f, readerProgress(-2, 10), 0f)
    }
}
