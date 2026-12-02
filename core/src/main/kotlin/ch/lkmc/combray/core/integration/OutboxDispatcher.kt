package ch.lkmc.combray.core.integration

import android.util.Log
import ch.lkmc.combray.core.data.JobKind
import ch.lkmc.combray.core.data.OutboxJobEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Sends one job. Rechecks policy and destination first; never retargets the payload. */
fun interface JobHandler {
    suspend fun dispatch(job: OutboxJobEntity): DispatchResult
}

/** Asks the platform to run [OutboxDispatcher.drain] at [atMillis] (null: nothing scheduled). */
fun interface WakeupScheduler {
    fun schedule(atMillis: Long?)
}

/**
 * Drains due jobs. Foreground triggers and the background worker share this and the claim
 * mechanism; the mutex only avoids two loops in one process, the fenced claims make concurrent
 * dispatchers safe.
 */
class OutboxDispatcher(
    private val outbox: Outbox,
    private val handlers: Map<JobKind, JobHandler>,
    private val onDone: suspend (OutboxJobEntity, DispatchResult.Done) -> Unit,
    private val scheduler: WakeupScheduler,
    private val leaseMs: Long = LEASE_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Runs after each prune, at the start and end of every drain (removes unused report files). */
    private val housekeeping: suspend () -> Unit = {},
) {
    private val running = Mutex()

    /**
     * Sends due jobs until none is left (or [maxJobs] cycles), then schedules the next
     * wakeup. Returns how many results landed (sent, failed or cancelled alike).
     */
    suspend fun drain(maxJobs: Int = MAX_JOBS_PER_DRAIN): Int = running.withLock {
        val owner = UUID.randomUUID().toString()
        var processed = 0
        var sent = 0
        var claimFailed = false
        try {
            // Claiming expires captures past their age limit first (Outbox.claim), so a prune
            // failure only delays housekeeping: it must not stall every job kind.
            step { outbox.prune() }
            step { housekeeping() }
            while (processed < maxJobs) {
                claimFailed = true
                val claim = step { outbox.claim(owner, leaseMs).also { claimFailed = false } } ?: break
                processed++
                // No wakeup is booked here. The background drain runs inside the outbox's unique
                // WorkManager job, and a booking replaces that job, cancelling this handler
                // mid-request. WorkManager reruns a worker the process lost, and the finally
                // below books the next due time once the drain is done.
                // dispatch() already turns a throwing handler into a Rejected; the step guard
                // covers anything that escapes it, mapped to the honest ambiguous result.
                val result = step { dispatch(claim) } ?: DispatchResult.Retry("dispatch_failed")
                val finished = step { outbox.finish(claim, result, onDone) }
                // A cycle that broke after the claim (a storage error, a recorder bug) must
                // not leave the job RUNNING under a live lease: it waits for its backoff
                // instead, and the attempt limit hands it to the user. finish applies the
                // state and the recorded result in one transaction, so a rollback retries
                // the delivery; the service APIs dedupe (Karakeep answers 200 with the
                // existing bookmark, Hister updates the document, the report service answers
                // 200 for a report id it has).
                if (finished == null) step { outbox.finish(claim, DispatchResult.Retry("cycle_failed")) }
                if (finished == true) sent++
            }
            step { outbox.prune() }
            step { housekeeping() }
        } finally {
            // Booked even when this coroutine is cancelled or storage is down: a broken step
            // or a cancelled drain must not strand the jobs behind it until the next kick.
            withContext(NonCancellable) {
                // A returned null means "nothing pending": schedule(null) cancels any stale
                // wakeup. Only a query that throws falls back, or an emptied queue would book
                // a fallback wakeup at every drain and wake the app forever.
                val next = try {
                    outbox.nextWakeup()
                } catch (failure: Exception) {
                    Log.e(LOG_TAG, "outbox wakeup failed: ${failure.javaClass.name}")
                    clock() + WAKEUP_FALLBACK_MS
                }
                step { scheduler.schedule(nextWakeup(next, claimFailed, clock())) }
            }
        }
        sent
    }

    /**
     * Runs one queue step. A non-cancellation failure is logged and swallowed (the class name
     * only: an exception message can quote a request header or page content), so a broken step
     * never stops the queue or the wakeup behind it. Only this coroutine's own cancellation
     * stops the queue: a dependency's dead job throws the same exception type.
     */
    private suspend fun <T> step(action: suspend () -> T): T? = try {
        action()
    } catch (cancelled: CancellationException) {
        if (!currentCoroutineContext().isActive) throw cancelled
        Log.e(LOG_TAG, "outbox step failed: ${cancelled.javaClass.name}")
        null
    } catch (failure: Throwable) {
        // An Error from a handler or storage must not strand the queue behind the drain mutex.
        Log.e(LOG_TAG, "outbox step failed: ${failure.javaClass.name}")
        null
    }

    /** A handler bug stops the job (FAILED, visible in Settings), never the app. */
    private suspend fun dispatch(claim: Claim): DispatchResult {
        val handler = handlers[claim.job.kind] ?: return DispatchResult.Rejected("no_handler")
        return try {
            withContext(Dispatchers.IO) { handler.dispatch(claim.job) }
        } catch (cancelled: CancellationException) {
            // A cancellation from the handler's own internals is a handler bug, not this drain
            // being cancelled: fail the job honestly instead of retrying it to the attempt limit.
            if (currentCoroutineContext().isActive) {
                Log.e(LOG_TAG, "dispatching job ${claim.job.id} cancelled itself")
                return DispatchResult.Rejected("handler_cancelled")
            }
            throw cancelled
        } catch (failure: Throwable) {
            // The class only: an exception message can quote a request header or page content.
            Log.e(LOG_TAG, "dispatching job ${claim.job.id} failed: ${failure.javaClass.name}")
            DispatchResult.Rejected("internal_error")
        }
    }

    companion object {
        private const val LOG_TAG = "CombrayOutbox"

        /** When the queue cannot say when work is due, come back anyway. */
        const val WAKEUP_FALLBACK_MS = 60_000L

        /**
         * One dispatcher per process drains under its lock, so a live claim is never taken over
         * in-process; the lease only bounds how long a claim orphaned by process death or a
         * cancelled drain blocks its key. Connect and read timeouts are per operation, not a
         * deadline, so finish()'s fence, not this value, protects job state; a reclaimed
         * request may arrive twice, which the services absorb (Karakeep answers 200 for an
         * existing link, Hister updates the document, the report service answers 200 for a
         * known report id).
         */
        const val LEASE_MS = 60_000L
        const val MAX_JOBS_PER_DRAIN = 50

        /**
         * When to come back. After a claim failed, the due job's time is usually already past:
         * booking it would run the worker again at once, and a claim that keeps failing would
         * loop forever.
         */
        internal fun nextWakeup(next: Long?, claimFailed: Boolean, now: Long): Long? =
            if (claimFailed && next != null) maxOf(next, now + WAKEUP_FALLBACK_MS) else next
    }
}
