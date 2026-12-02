package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Page info is where the whole address is read. A long one at a large font must not push the
 * rest of the dialog out of reach: its text scrolls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w320dp-h640dp")
class PageInfoDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun aLongAddressScrollsToTheConnectionBelowIt() {
        val url = "https://example.org/" + "long-path-segment/".repeat(150)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                CombrayTheme { PageInfoDialog(url = url, onDismiss = {}) }
            }
        }

        compose.onNodeWithText("HTTPS", substring = true).performScrollTo().assertIsDisplayed()
    }
}
