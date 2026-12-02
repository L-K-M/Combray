package ch.lkmc.combray.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings' failure reporting: a throw becomes a message, a cancellation stays a cancellation. */
class SettingsLaunchTest {
    @Test
    fun aFailureIsReportedAndDoesNotEscape() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var reported = false
        scope.launchReporting({ reported = true }) { throw IllegalStateException("disk full") }.join()

        assertTrue(reported)
        scope.cancel()
    }

    @Test
    fun aCancellationIsNotReported() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var reported = false
        val job = scope.launchReporting({ reported = true }) { throw CancellationException("cancelled") }
        job.join()

        assertFalse(reported)
        assertTrue(job.isCancelled)
        scope.cancel()
    }
}
