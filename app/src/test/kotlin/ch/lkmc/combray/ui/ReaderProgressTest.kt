package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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

/** Reader shows a thin reading-progress bar that starts at the top of the article. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w600dp-h900dp")
class ReaderProgressTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun readerShowsReadingProgress() {
        compose.setContent {
            CombrayTheme {
                Box(Modifier.width(600.dp).height(900.dp)) {
                    ReaderView(
                        state = ReaderState.Ready("tab", "https://a.test/", ARTICLE),
                        textSize = TextSize.DEFAULT,
                        onOpenLink = {},
                        onClose = {},
                    )
                }
            }
        }

        val bar = compose.onNodeWithContentDescription("Reading progress").assertIsDisplayed()
        val range = bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(ProgressBarRangeInfo(0f, 0f..1f), range)
    }

    private companion object {
        val ARTICLE = Article(
            title = "A title",
            byline = null,
            site = null,
            rightToLeft = false,
            blocks = (1..40).map { ArticleBlock(BlockKind.PARAGRAPH, 0, listOf(ArticleSpan("Paragraph $it."))) },
            truncated = false,
        )
    }
}
