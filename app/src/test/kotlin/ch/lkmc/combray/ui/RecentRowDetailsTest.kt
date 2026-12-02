package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A Recent row's second line keeps its time, which is what tells two tabs on one page apart,
 * however long the host: the host gives way instead, losing its start.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
// Real text measurement: the legacy mode's stand-in metrics cannot tell a cut-off time.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecentRowDetailsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun aLongHostGivesWayToTheTime() {
        compose.setContent {
            CombrayTheme {
                Box(Modifier.width(240.dp)) { RowDetails(marker = "Open", host = LONG_HOST, time = "5 min. ago") }
            }
        }

        val time = layoutOf("5 min. ago")
        val shown = time.getLineEnd(0, visibleEnd = true)
        assertFalse("the time is cut short", time.isLineEllipsized(0) || shown < time.layoutInput.text.length)
        val host = layoutOf(LONG_HOST)
        // Narrower than its text: the host is the part that gave way.
        assertTrue("the long host is not the part that gives way", host.size.width < host.multiParagraph.intrinsics.maxIntrinsicWidth)
    }

    @Test
    fun aRowWithoutAHostStillShowsItsTime() {
        compose.setContent { CombrayTheme { RowDetails(marker = null, host = null, time = "Just now") } }
        compose.onNodeWithText("Just now", useUnmergedTree = true).assertExists()
    }

    /** The layout of the one text node containing [text]. */
    private fun layoutOf(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single()
    }

    private companion object {
        const val LONG_HOST = "a-rather-long-subdomain.of-a-long-site-name.example.org"
    }
}
