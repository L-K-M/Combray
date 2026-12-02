package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import ch.lkmc.combray.core.data.ServiceEntity
import ch.lkmc.combray.core.data.ServiceKind
import ch.lkmc.combray.core.integration.HisterHit
import ch.lkmc.combray.core.integration.HisterSearch
import ch.lkmc.combray.core.integration.KarakeepBookmark
import ch.lkmc.combray.core.integration.KarakeepPage
import ch.lkmc.combray.core.integration.KarakeepRead
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An unexpected read failure must not leave a remote scope's progress line running forever. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w320dp-h640dp")
class SearchPanelReadFailureTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun aThrownHisterReadStopsLoadingAndTheNextQueryCanRecover() {
        val calls = AtomicInteger()
        compose.setContent {
            CombrayTheme {
                Column(Modifier.fillMaxSize()) {
                    HisterSearchPanelContent(
                        service = HISTER,
                        initialQuery = "",
                        search = { page ->
                            if (calls.getAndIncrement() == 0) error("private read detail")
                            HisterSearch.Results(listOf(HisterHit("https://example.org/result", "Result", null, false)), 1, null)
                        },
                        onOpen = {},
                        onSettings = {},
                    )
                }
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("one")
        awaitText("Could not reach Nogon (unexpected).")
        compose.onNodeWithText("Could not reach Nogon (unexpected).", substring = true).assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()

        compose.onNode(hasSetTextAction()).performTextInput(" two")
        awaitText("Result")
        compose.onNodeWithText("Result").assertIsDisplayed()
    }

    @Test
    fun aThrownKarakeepReadStopsLoadingAndTheNextQueryCanRecover() {
        val calls = AtomicInteger()
        compose.setContent {
            CombrayTheme {
                Column(Modifier.fillMaxSize()) {
                    KarakeepPanelContent(
                        service = KARAKEEP,
                        initialQuery = "",
                        readBookmarks = { page ->
                            if (calls.getAndIncrement() == 0) error("private read detail")
                            KarakeepRead.Ok(KarakeepPage(listOf(KarakeepBookmark("result", "https://example.org/", "Result")), null))
                        },
                        onOpen = {},
                        onSettings = {},
                    )
                }
            }
        }

        awaitText("Could not reach Karakeep (unexpected).")
        compose.onNodeWithText("Could not reach Karakeep (unexpected).").assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()

        compose.onNode(hasSetTextAction()).performTextInput("two")
        awaitText("Result")
        compose.onNodeWithText("Result").assertIsDisplayed()
    }

    private fun awaitText(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        val HISTER = ServiceEntity(ServiceKind.HISTER, "https://hister.example", "hister", 1, false, 0)
        val KARAKEEP = ServiceEntity(ServiceKind.KARAKEEP, "https://keep.example", "keep", 1, false, 0)
    }
}
