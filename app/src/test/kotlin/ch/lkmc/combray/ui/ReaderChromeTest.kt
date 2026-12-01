package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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

/** Reader's own controls keep the system scale when the article zooms, and can copy the address. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w600dp-h900dp")
class ReaderChromeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun readerChromeKeepsTheSystemScaleWhenTheArticleZooms() {
        var size by mutableStateOf(TextSize.PERCENT_100)
        compose.setContent { reader(size) }
        compose.waitForIdle()
        val normal = compose.onNodeWithText("Show the page").getUnclippedBoundsInRoot().let { it.bottom - it.top }

        compose.runOnIdle { size = TextSize.PERCENT_150 }
        compose.waitForIdle()
        val zoomed = compose.onNodeWithText("Show the page").getUnclippedBoundsInRoot().let { it.bottom - it.top }

        assertEquals("the article zoom must not inflate Combray's own controls", normal.value, zoomed.value, 0.5f)
    }

    @Test
    fun readerCanCopyTheArticleAddress() {
        var copied: String? = null
        compose.setContent {
            CombrayTheme {
                Box(Modifier.width(600.dp).height(900.dp)) {
                    ReaderView(
                        state = ReaderState.Ready("tab", "https://a.test/article", ARTICLE),
                        textSize = TextSize.DEFAULT,
                        onOpenLink = {},
                        onClose = {},
                        onCopyLink = { copied = it },
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("Copy link").performClick()
        compose.runOnIdle { assertEquals("https://a.test/article", copied) }
    }

    @Composable
    private fun reader(textSize: TextSize) {
        CombrayTheme {
            Box(Modifier.width(600.dp).height(900.dp)) {
                ReaderView(
                    state = ReaderState.Ready("tab", "https://a.test/", ARTICLE),
                    textSize = textSize,
                    onOpenLink = {},
                    onClose = {},
                    onCopyLink = {},
                )
            }
        }
    }

    private companion object {
        val ARTICLE = Article(
            title = "A title",
            byline = null,
            site = null,
            rightToLeft = false,
            blocks = listOf(
                ArticleBlock(BlockKind.HEADING, 1, listOf(ArticleSpan("A title"))),
                ArticleBlock(BlockKind.PARAGRAPH, 0, listOf(ArticleSpan("Some text."))),
            ),
            truncated = false,
        )
    }
}
