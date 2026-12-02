package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import ch.lkmc.combray.core.browser.Article
import ch.lkmc.combray.core.browser.ArticleBlock
import ch.lkmc.combray.core.browser.ArticleSpan
import ch.lkmc.combray.core.browser.BlockKind
import ch.lkmc.combray.core.browser.ReaderState
import ch.lkmc.combray.core.browser.TextSize
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Reader view's contents sheet: heading offsets, and a jump that reaches the right section. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w600dp-h900dp")
class ReaderContentsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun onlyHeadingsWithTextEnterTheOutlineAtTheirListItem() {
        val outline = readerOutline(article())

        assertEquals(listOf("First section", "Nested section"), outline.map { it.text })
        // Show-page bar and header occupy items 0 and 1; the first heading is block 1.
        assertEquals(listOf(3, 5), outline.map { it.itemIndex })
        assertEquals(listOf(1, 2), outline.map { it.level })
    }

    @Test
    fun anArticleWithoutHeadingsOffersNoContents() {
        compose.setContent {
            CombrayTheme {
                Box(Modifier.width(600.dp).height(900.dp)) {
                    ReaderView(
                        state = ReaderState.Ready("tab", "https://a.test/", noHeadings()),
                        textSize = TextSize.DEFAULT,
                        onOpenLink = {},
                        onClose = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Contents").assertDoesNotExist()
    }

    @Test
    fun contentsListsTheSectionsAndAJumpReachesTheSectionAndClosesTheSheet() {
        val long = article().copy(
            blocks = listOf(article().blocks.first()) +
                (0 until 60).map { index ->
                    ArticleBlock(
                        BlockKind.PARAGRAPH,
                        0,
                        listOf(ArticleSpan("Body $index. " + "More body text. ".repeat(20))),
                    )
                } + article().blocks.drop(1),
        )
        compose.setContent {
            CombrayTheme {
                Box(Modifier.width(600.dp).height(900.dp)) {
                    ReaderView(
                        state = ReaderState.Ready("tab", "https://a.test/", long),
                        textSize = TextSize.DEFAULT,
                        onOpenLink = {},
                        onClose = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Contents").performClick()
        compose.waitForIdle()
        // The article heading and the sheet row share their text; the row is the clickable one.
        compose.onNode(hasText("Nested section") and hasClickAction()).assertExists()

        compose.onNode(hasText("Nested section") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Nested section").assertIsDisplayed()
        // The sheet's clickable row goes with it; the article heading stays, no longer clickable.
        compose.onNode(hasText("Nested section") and hasClickAction()).assertDoesNotExist()
    }

    private fun article() = Article(
        title = "A title",
        byline = null,
        site = null,
        rightToLeft = false,
        blocks = listOf(
            ArticleBlock(BlockKind.PARAGRAPH, 0, listOf(ArticleSpan("Intro."))),
            ArticleBlock(BlockKind.HEADING, 1, listOf(ArticleSpan("First section"))),
            ArticleBlock(BlockKind.PARAGRAPH, 0, listOf(ArticleSpan("Body."))),
            ArticleBlock(BlockKind.HEADING, 2, listOf(ArticleSpan("Nested section"))),
            ArticleBlock(BlockKind.PARAGRAPH, 0, listOf(ArticleSpan("More body."))),
        ),
        truncated = false,
    )

    private fun noHeadings() = article().copy(
        blocks = article().blocks.filter { it.kind != BlockKind.HEADING },
    )
}
