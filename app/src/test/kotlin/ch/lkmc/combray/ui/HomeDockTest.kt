package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import ch.lkmc.combray.core.browser.ActiveTab
import ch.lkmc.combray.core.browser.TabCounter
import ch.lkmc.combray.core.integration.SaveStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's dock is one row of labeled actions. Recent cannot be a TextButton (it has a long-press
 * shortcut), so it styles its label itself: it must still read like Nogon, Karakeep and Menu
 * beside it, not like body text in another colour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class HomeDockTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun recentLooksLikeTheOtherDockActions() {
        compose.setContent {
            CombrayTheme {
                Box(Modifier.width(360.dp)) {
                    BottomBar(
                        tab = HOME,
                        openTabs = 2,
                        tabCounter = TabCounter.HIDDEN,
                        saveStatus = PageSaveStatus(null, SaveStatus.Unsaved),
                        histerStored = false,
                        backEnabled = false,
                        onBack = {},
                        onAddress = {},
                        onSave = {},
                        onCloseTab = {},
                        readerDisplay = ReaderDisplay.PAGE,
                        onStop = {},
                        onReader = {},
                        onPlayMedia = null,
                        onHister = {},
                        onKarakeep = {},
                        onNewTab = {},
                        onRecent = {},
                        onRecentLongPress = {},
                        menuButton = { ToolbarMenuButton(remember { ToolbarMenuState() }, {}, MenuButtonDisplay.LABEL) },
                        onCopyAddress = {},
                        onSwipeTab = {},
                    )
                }
            }
        }

        val nogon = labelStyle("Nogon")
        for (label in listOf("Karakeep", "Recent", "Menu")) {
            val style = labelStyle(label)
            assertEquals("$label colour", nogon.color, style.color)
            assertEquals("$label size", nogon.fontSize, style.fontSize)
            assertEquals("$label weight", nogon.fontWeight, style.fontWeight)
        }
    }

    /** The text style [label] is laid out with, as drawn. */
    private fun labelStyle(label: String): TextStyle {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single().layoutInput.style
    }

    private companion object {
        val HOME = ActiveTab("tab", url = null, title = null, loading = false, canGoBack = false, canGoForward = false, crashed = false, hasView = false)
    }
}
