package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ch.lkmc.combray.core.browser.ActiveTab
import ch.lkmc.combray.core.browser.TabCounter
import ch.lkmc.combray.core.browser.TabStep
import ch.lkmc.combray.core.integration.SaveStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w600dp-h900dp")
class BottomBarSwipeTest {
    @get:Rule val compose = createComposeRule()

    private val steps = mutableListOf<TabStep>()
    private val clicks = mutableListOf<String>()
    private var shownTab by mutableStateOf(PAGE)

    @Test
    fun aHeldSwipeMovesTheBarAndShowsProgressUntilRelease() {
        showBar()
        val start = address().fetchSemanticsNode().boundsInRoot.left
        val halfSwipe = with(compose.density) { 28.dp.toPx() }
        address().performTouchInput {
            down(center)
            moveBy(Offset(halfSwipe, 0f))
        }

        assertProgress("Older tab", 0.5f)
        assertTrue(address().fetchSemanticsNode().boundsInRoot.left > start)
        compose.runOnIdle { assertTrue(steps.isEmpty()) }
        compose.onRoot().performTouchInput { moveBy(Offset(halfSwipe * 3, 0f)) }
        assertProgress("Older tab", 1f)
        compose.onRoot().performTouchInput { up() }

        assertNoFeedback()
        assertEquals(start, address().fetchSemanticsNode().boundsInRoot.left, 1f)
        compose.runOnIdle { assertEquals(listOf(TabStep.OLDER), steps) }
    }

    @Test
    fun reversingASwipeChangesTheFeedbackAndCancellationResetsIt() {
        showBar()
        val start = address().fetchSemanticsNode().boundsInRoot.left
        val halfSwipe = with(compose.density) { 28.dp.toPx() }
        address().performTouchInput {
            down(center)
            moveBy(Offset(halfSwipe, 0f))
        }
        assertProgress("Older tab", 0.5f)

        compose.onRoot().performTouchInput { moveBy(Offset(-halfSwipe * 2, 0f)) }
        assertProgress("Newer tab", 0.5f)
        assertTrue(address().fetchSemanticsNode().boundsInRoot.left < start)
        compose.onRoot().performTouchInput { cancel() }

        assertNoFeedback()
        assertEquals(start, address().fetchSemanticsNode().boundsInRoot.left, 1f)
        compose.runOnIdle { assertTrue(steps.isEmpty()) }
    }

    @Test
    fun changingTabsDuringASwipeClearsFeedbackWithoutSwitchingAgain() {
        showBar()
        address().performTouchInput {
            down(center)
            moveBy(Offset(swipeDistance(), 0f))
        }
        assertProgress("Older tab", 1f)

        compose.runOnIdle { shownTab = PAGE.copy(id = "another") }
        assertNoFeedback()
        compose.onRoot().performTouchInput { up() }
        compose.runOnIdle { assertTrue(steps.isEmpty()) }
    }

    @Test
    fun feedbackFollowsThePhysicalDirectionInRtl() {
        showBar(direction = LayoutDirection.Rtl)
        val start = address().fetchSemanticsNode().boundsInRoot.left
        val halfSwipe = with(compose.density) { 28.dp.toPx() }
        address().performTouchInput {
            down(center)
            moveBy(Offset(-halfSwipe, 0f))
        }

        assertProgress("Newer tab", 0.5f)
        assertTrue(address().fetchSemanticsNode().boundsInRoot.left < start)
        compose.onRoot().performTouchInput { cancel() }
        assertNoFeedback()
    }

    @Test
    fun swipesStartOnTheAddressAndEveryButtonInTheStackedBar() {
        showBar(360.dp)
        swipeEveryControl()
    }

    @Test
    fun aNarrowAddressSpansTheActionRow() {
        showBar(320.dp)
        val address = address().fetchSemanticsNode().boundsInRoot
        val reader = compose.onNodeWithContentDescription("Reader view").fetchSemanticsNode().boundsInRoot
        val back = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot
        val menu = compose.onNodeWithContentDescription("Menu").fetchSemanticsNode().boundsInRoot

        assertTrue("address=$address, back=$back", address.bottom <= back.top)
        assertTrue("address=$address, back=$back", address.left <= back.left)
        assertTrue("reader=$reader, menu=$menu", reader.right >= menu.right)
    }

    @Test
    fun theAddressHasNoPlayWithoutMedia() {
        showBar()
        compose.onNodeWithContentDescription(PLAY_MEDIA).assertDoesNotExist()
    }

    @Test
    fun playInTheAddressPlaysThePagesMedia() {
        showBar(media = true)
        compose.onNodeWithContentDescription(PLAY_MEDIA).performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf("play"), clicks) }
    }

    /** At the narrowest single row, Play and Reader leave the address the room Reader alone left it. */
    @Test
    fun playAndReaderLeaveTheSingleRowAddressItsRoom() {
        showBar(516.dp, media = true)
        val address = address().fetchSemanticsNode().boundsInRoot
        val back = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot

        assertTrue("address=$address, back=$back", address.top < back.bottom && address.bottom > back.top)
        assertTrue("address=$address", address.width >= with(compose.density) { 116.dp.toPx() } - 1f)
    }

    @Test
    fun belowItTheAddressTakesItsOwnRow() {
        showBar(515.dp, media = true)
        val address = address().fetchSemanticsNode().boundsInRoot
        val back = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot

        assertTrue("address=$address, back=$back", address.bottom <= back.top)
    }

    @Test
    fun swipesStartOnTheAddressAndEveryButtonInTheSingleRowBar() {
        showBar(600.dp)
        swipeEveryControl()
    }

    @Test
    fun physicalSwipeDirectionsStayTheSameInRtl() {
        showBar(direction = LayoutDirection.Rtl)
        swipeEveryControl()
    }

    @Test
    fun theIdleHomeDockAlsoAcceptsSwipes() {
        showBar(tab = PAGE.copy(url = null, hasView = false))
        address().performTouchInput { swipe(center, center + Offset(swipeDistance(), 0f)) }

        compose.runOnIdle { assertEquals(listOf(TabStep.OLDER), steps) }
    }

    /** A page-opened window has a renderer but no committed address: it is a page, not Home. */
    @Test
    fun aPageOpenedWindowWithAViewKeepsTheBrowsingBar() {
        showBar(tab = PAGE.copy(url = null, hasView = true))

        compose.onNodeWithContentDescription("Close tab").assertIsDisplayed()
        compose.onNodeWithText("Nogon").assertDoesNotExist()
        compose.onNodeWithText("Karakeep").assertDoesNotExist()
    }

    @Test
    fun editingHomeDoesNotSwitchTabs() {
        showBar(tab = PAGE.copy(url = null, hasView = false), mode = AddressEditorMode.EDITING)
        address().performTouchInput { swipe(center, center + Offset(swipeDistance(), 0f)) }

        compose.runOnIdle { assertTrue(steps.isEmpty()) }
        assertNoFeedback()
    }

    /** A page's address opens in the bar: the editor takes it whole, and a drag moves the cursor. */
    @Test
    fun editingAPagesAddressReplacesTheBarAndDoesNotSwitchTabs() {
        showBar(mode = AddressEditorMode.EDITING, editor = { Box(Modifier.fillMaxWidth().height(64.dp).testTag(EDITOR)) })
        compose.onNodeWithContentDescription("Edit address", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close tab").assertDoesNotExist()

        compose.onNodeWithTag(EDITOR).assertIsDisplayed().performTouchInput { swipe(center, center + Offset(swipeDistance(), 0f)) }
        compose.runOnIdle { assertTrue(steps.isEmpty()) }
        assertNoFeedback()
    }

    /** Not editing, a page keeps its address and actions even when the bar has an editor slot. */
    @Test
    fun anIdlePageKeepsItsAddressBesideTheEditorSlot() {
        showBar(editor = { Box(Modifier.testTag(EDITOR)) })
        address().assertIsDisplayed()
        compose.onNodeWithTag(EDITOR).assertDoesNotExist()
    }

    @Test
    fun aCancelledSwipeDoesNotSwitchTabs() {
        showBar()
        address().performTouchInput {
            down(center)
            moveBy(Offset(swipeDistance(), 0f))
            cancel()
        }

        compose.runOnIdle {
            assertTrue(steps.isEmpty())
            assertTrue(clicks.isEmpty())
        }
        assertNoFeedback()
    }

    @Test
    fun aSecondFingerCancelsTheTabSwipe() {
        showBar()
        address().performTouchInput {
            down(0, center)
            moveBy(0, Offset(swipeDistance(), 0f))
            down(1, center - Offset(20f, 0f))
            up(1)
            up(0)
        }

        compose.runOnIdle {
            assertTrue(steps.isEmpty())
            assertTrue(clicks.isEmpty())
        }
        assertNoFeedback()
    }

    @Test
    fun aVerticalDragCannotBecomeATabSwipe() {
        showBar()
        address().performTouchInput {
            down(center)
            moveBy(Offset(0f, swipeDistance() / 2))
            moveBy(Offset(swipeDistance(), 0f))
            up()
        }

        compose.runOnIdle { assertTrue(steps.isEmpty()) }
    }

    @Test
    fun aShortDragDoesNotSwitchAndTapsStillWork() {
        showBar()
        address().performTouchInput { swipe(center, center + Offset(swipeDistance() / 3, 0f)) }
        compose.runOnIdle { assertTrue(steps.isEmpty()) }

        address().performTouchInput { click() }
        compose.onNodeWithContentDescription("New tab").performTouchInput { click() }
        compose.onNodeWithContentDescription("Recent, 3 open tabs").performTouchInput { click() }

        compose.runOnIdle { assertEquals(listOf("address", "new", "recent"), clicks) }
    }

    @Test
    fun longPressShortcutsStillWork() {
        showBar()
        address().performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Recent, 3 open tabs").performTouchInput { longClick() }

        compose.runOnIdle {
            assertEquals(listOf("copy", "previous"), clicks)
            assertTrue(steps.isEmpty())
        }
    }

    private fun swipeEveryControl() {
        val bar = compose.onNodeWithTag("bar").fetchSemanticsNode().boundsInRoot
        val controls = listOf(address()) + listOf("Back", "Save", "Close tab", "New tab", "Recent, 3 open tabs", "Menu", "Reader view")
            .map { compose.onNodeWithContentDescription(it) }
        val expected = mutableListOf<TabStep>()
        controls.forEach { control ->
            val start = control.fetchSemanticsNode().boundsInRoot.center
            val right = start.x < bar.center.x
            val distance = if (right) swipeDistance() else -swipeDistance()
            compose.onRoot().performTouchInput { swipe(start, start + Offset(distance, 0f)) }
            expected += if (right) TabStep.OLDER else TabStep.NEWER
            compose.runOnIdle {
                assertEquals(expected, steps)
                assertTrue(clicks.isEmpty())
            }
        }
    }

    private fun address(): SemanticsNodeInteraction =
        compose.onNodeWithContentDescription("Edit address", substring = true)

    private fun assertProgress(label: String, progress: Float) {
        val indicator = compose.onNodeWithContentDescription(label).assertIsDisplayed()
        assertEquals(
            ProgressBarRangeInfo(progress, 0f..1f),
            indicator.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo],
        )
    }

    private fun assertNoFeedback() {
        compose.onNodeWithContentDescription("Older tab").assertDoesNotExist()
        compose.onNodeWithContentDescription("Newer tab").assertDoesNotExist()
    }

    private fun swipeDistance() = with(compose.density) { 96.dp.toPx() }

    private fun showBar(
        width: Dp = 360.dp,
        tab: ActiveTab = PAGE,
        mode: AddressEditorMode = AddressEditorMode.IDLE,
        direction: LayoutDirection = LayoutDirection.Ltr,
        media: Boolean = false,
        editor: (@Composable () -> Unit)? = null,
    ) {
        shownTab = tab
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CombrayTheme {
                    Box(Modifier.width(width).testTag("bar")) {
                        BottomBar(
                            tab = shownTab,
                            openTabs = 3,
                            tabCounter = TabCounter.HIDDEN,
                            saveStatus = PageSaveStatus(tab.url, SaveStatus.Unsaved),
                            histerStored = false,
                            backEnabled = true,
                            onBack = { clicks += "back" },
                            onAddress = { clicks += "address" },
                            onSave = { clicks += "save" },
                            onCloseTab = { clicks += "close" },
                            readerDisplay = ReaderDisplay.PAGE,
                            onStop = { clicks += "stop" },
                            onReader = { clicks += "reader" },
                            onPlayMedia = if (media) ({ clicks += "play" }) else null,
                            onHister = { clicks += "hister" },
                            onKarakeep = { clicks += "karakeep" },
                            onNewTab = { clicks += "new" },
                            onRecent = { clicks += "recent" },
                            onRecentLongPress = { clicks += "previous" },
                            menuButton = {
                                ToolbarMenuButton(
                                    remember { ToolbarMenuState() },
                                    { clicks += "menu" },
                                    if (tab.url == null) MenuButtonDisplay.LABEL else MenuButtonDisplay.ICON,
                                )
                            },
                            onCopyAddress = { clicks += "copy" },
                            onSwipeTab = { steps += it },
                            editorMode = mode,
                            editor = editor,
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val PLAY_MEDIA = "Play audio or video"
        const val EDITOR = "editor"
        val PAGE = ActiveTab("tab", "https://example.org/", "Example", false, true, false, false, true)
    }
}
