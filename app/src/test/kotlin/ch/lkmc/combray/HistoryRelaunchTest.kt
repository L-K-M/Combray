package ch.lkmc.combray

import android.app.Application
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class HistoryRelaunchTest {
    /** A relaunch from Recents replays the task's original intent; it is not a new request. */
    @Test
    fun aRecentsRelaunchIsNotANewRequest() {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/"))
        assertFalse(IncomingIntents.isHistoryRelaunch(view))
        view.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertTrue(IncomingIntents.isHistoryRelaunch(view))
    }
}
