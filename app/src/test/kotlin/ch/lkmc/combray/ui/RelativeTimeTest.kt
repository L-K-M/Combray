package ch.lkmc.combray.ui

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Recent rows and Home's Continue card say when a page was last used. Within the first minute
 * that is "Just now", not DateUtils' "0 min. ago", and a clock a few seconds ahead of a recorded
 * time must not read "In 0 min." either.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class RelativeTimeTest {
    @get:Rule val compose = createComposeRule()

    private fun shown(time: Long) {
        compose.setContent { Text(relativeTime(time, NOW)) }
    }

    @Test
    fun aPageUsedSecondsAgoWasUsedJustNow() {
        shown(NOW - 30_000)
        compose.onNodeWithText("Just now").assertExists()
    }

    @Test
    fun aTimeSlightlyAheadOfTheClockIsJustNowToo() {
        shown(NOW + 20_000)
        compose.onNodeWithText("Just now").assertExists()
    }

    @Test
    fun fromAMinuteOnTheMinutesCount() {
        shown(NOW - 90_000)
        compose.onNodeWithText("1 min. ago").assertExists()
    }

    private companion object {
        const val NOW = 1_760_000_000_000L
    }
}
