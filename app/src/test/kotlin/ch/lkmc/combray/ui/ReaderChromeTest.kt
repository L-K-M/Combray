package ch.lkmc.combray.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

/** Reader chrome is app UI: it keeps the window density and can copy the article's address. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w600dp-h900dp")
class ReaderChromeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun theReaderBarCopiesTheArticleAddressAtAnyReadingZoom() {
        val url = "https://a.test/article"
        compose.setContent {
            CombrayTheme {
                Box(Modifier.width(600.dp).height(900.dp)) {
                    ReaderView(
                        state = ReaderState.Ready("tab", url, ARTICLE),
                        textSize = TextSize.PERCENT_150,
                        onOpenLink = {},
                        onClose = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Show the page").assertExists()
        compose.onNodeWithText("Copy link").performClick()

        val clipboard = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(url, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    private companion object {
        val ARTICLE = Article(
            title = "A title",
            byline = null,
            site = null,
            rightToLeft = false,
            blocks = listOf(ArticleBlock(BlockKind.PARAGRAPH, 0, listOf(ArticleSpan("Some text.")))),
            truncated = false,
        )
    }
}
