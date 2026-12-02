package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An empty Quick links section says what it is for instead of showing a lone button. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class HomeEmptyTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun emptyHomeExplainsQuickLinks() {
        compose.setContent {
            CombrayTheme { HomeContent(emptyList(), null, {}, {}, {}, {}, {}, Modifier.width(360.dp)) }
        }

        compose.onNodeWithText("Pin a page or add a link to keep it here.").assertIsDisplayed()
        compose.onNodeWithText("Add link").assertIsDisplayed()
    }
}
