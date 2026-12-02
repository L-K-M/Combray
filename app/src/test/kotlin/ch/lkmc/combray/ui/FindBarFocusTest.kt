package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import ch.lkmc.combray.core.browser.FindState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The find field owns focus as soon as the bar is placed, so typing and hardware keys land in it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class FindBarFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun theQueryFieldHasFocusWhenTheBarOpens() {
        compose.setContent {
            CombrayTheme { FindBar(FindState("", null), { _, _ -> }, {}, {}, Modifier) }
        }

        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    /**
     * The bar moves while the keyboard animates. Placing the field again must not pull focus back
     * from an action the user moved to.
     */
    @Test
    fun movingTheBarDoesNotTakeFocusBackFromAnAction() {
        var top by mutableStateOf(0.dp)
        compose.setContent {
            CombrayTheme { FindBar(FindState("", null), { _, _ -> }, {}, {}, Modifier.padding(top = top)) }
        }
        compose.waitForIdle()
        val newTab = compose.onNodeWithContentDescription("New tab")
        newTab.performSemanticsAction(SemanticsActions.RequestFocus)
        newTab.assertIsFocused()

        top = 40.dp
        compose.waitForIdle()

        newTab.assertIsFocused()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
    }
}
