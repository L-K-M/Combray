package ch.lkmc.combray.core.browser

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import ch.lkmc.combray.core.data.CombrayDatabase
import ch.lkmc.combray.core.data.HomePinEntity
import ch.lkmc.combray.core.data.SessionEntity
import ch.lkmc.combray.core.data.TabEntity
import ch.lkmc.combray.core.data.TabState
import ch.lkmc.combray.core.data.VisitEntity
import ch.lkmc.combray.core.data.VisitKind
import ch.lkmc.combray.core.integration.SensitiveUrls
import ch.lkmc.combray.core.policy.HostNames
import ch.lkmc.combray.engine.Appearance
import ch.lkmc.combray.engine.Attribution
import ch.lkmc.combray.engine.ControlResponse
import ch.lkmc.combray.engine.EngineEvent
import ch.lkmc.combray.engine.LightPages
import ch.lkmc.combray.engine.EnginePort
import ch.lkmc.combray.engine.LoadPhase
import ch.lkmc.combray.engine.HistoryKind
import ch.lkmc.combray.engine.LeavePageChoice
import ch.lkmc.combray.engine.MediaKind
import ch.lkmc.combray.engine.PageControlContent
import ch.lkmc.combray.engine.PageRef
import ch.lkmc.combray.engine.ScrollEdge
import ch.lkmc.combray.engine.ReloadPullPhase
import ch.lkmc.combray.engine.ViewRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Logical-state invariants (docs/IMPLEMENTATION_PLAN.md section 4) against a fake engine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BrowserCoordinatorTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var database: CombrayDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var engine: FakeEngine
    private lateinit var browser: BrowserCoordinator
    private var now = START
    private var ids = 0
    private var unusedTabs = UnusedTabs.KEEP
    private var textSize = TextSize.DEFAULT
    private var lightPagesInDark = LightPagesInDark.DARKEN

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, CombrayDatabase::class.java).build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        browser = newCoordinator()
    }

    @After
    fun tearDown() {
        runBlocking { withTimeout(5_000) { scope.coroutineContext[Job]!!.cancelAndJoin() } }
        database.close()
    }

    private fun newCoordinator(
        navigationTimeoutMs: Long = LONG_TIMEOUT_MS,
        capture: CaptureSink? = null,
        captureTiming: CaptureTiming = CaptureTiming(),
        retentionNow: () -> Long = { now },
    ): BrowserCoordinator {
        engine = FakeEngine()
        return BrowserCoordinator(
            database, engine, scope, clock = { now }, newId = { "id${ids++}" }, unusedTabs = { unusedTabs },
            textSize = { textSize },
            lightPagesInDark = { lightPagesInDark },
            navigationTimeoutMs = navigationTimeoutMs,
            capture = capture, captureTiming = captureTiming,
            retentionNow = retentionNow,
        ).also { it.start() }
    }

    private fun idle() = runBlocking { browser.awaitIdle() }

    /** Records the pages a scheduled capture asks about. */
    private class RecordingSink : CaptureSink {
        val requests = mutableListOf<String>()
        val firstRequest = CompletableDeferred<String>()

        override suspend fun wantsCapture(url: String): Long? {
            requests += url
            firstRequest.complete(url)
            return 1L
        }

        override suspend fun captured(page: CapturedPage) = Unit

        override suspend fun forgetHost(host: String, includeSubdomains: Boolean) = Unit

        override suspend fun forgetUrl(url: String) = Unit
    }

    private fun ready() {
        engine.emit(EngineEvent.EngineReady(720, 1280, FakeEngine.USER_AGENT))
        idle()
    }

    private fun state() = browser.browserState.value

    private fun keyboardContent(): KeyboardRequest? = when (val request = state().keyboard) {
        is KeyboardRequest.Show -> request.copy(requestId = 0)
        is KeyboardRequest.Prepare -> request.copy(requestId = 0)
        else -> request
    }

    /** What RecentSheet shows for [query]: the depth it subscribes to, filtered and capped. */
    private fun recent(query: String? = null) = runBlocking {
        browser.recent(HistoryDepth.forQuery(query)).first().matching(query)
    }

    /** What the new-tab page shows: the sites visited most, sensitive addresses left out. */
    private fun topSites() = runBlocking { browser.topSites(SensitiveUrls::looksSensitive).first() }

    /** Simulates Servo committing [url] as [document] in the view the coordinator created for it. */
    private fun commit(native: Long, document: Long, url: String, kind: HistoryKind = HistoryKind.DOCUMENT_COMMITTED, index: Int = 0, length: Int = 1) {
        engine.emit(EngineEvent.HistoryChanged(engine.view(native), kind, document, url, index, length))
        idle()
    }

    private fun loaded(native: Long, document: Long) {
        engine.emit(EngineEvent.LoadStatus(engine.view(native), document, LoadPhase.COMPLETE, Attribution.CURRENT))
        idle()
    }

    private fun title(native: Long, document: Long, title: String?, attribution: Attribution = Attribution.CURRENT) {
        engine.emit(EngineEvent.TitleChanged(engine.view(native), document, title, attribution))
        idle()
    }

    /**
     * Heartbeats and echoes skip publish()'s Room reads on the serialized queue; an event that
     * can move published state still publishes. Counted as SELECTs, so the gate is pinned by
     * what it saves, not by a copy of its list.
     */
    @Test
    fun heartbeatsAndEchoesSkipThePublishReads() {
        val reads = countReads()
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        idle() // the view's creation events are queued from inside the work queue
        reads.set(0)

        engine.emit(EngineEvent.Painted(engine.view(1), frames = 3))
        engine.emit(EngineEvent.TabSelected(engine.view(1)))
        engine.emit(EngineEvent.SurfaceUnbound)
        idle()
        assertEquals(0, reads.get())

        engine.emit(EngineEvent.ImeHidden(engine.view(1)))
        idle()
        assertTrue(reads.get() > 0)
    }

    /**
     * Rebuilds the database counting the coordinator's data reads. Room's invalidation tracker
     * (`changes()` and `room_table_modification_log`) runs after writes and is not a read the
     * coordinator chooses, so it stays out of the count.
     */
    private fun countReads(): AtomicInteger {
        val reads = AtomicInteger()
        runBlocking { withTimeout(5_000) { scope.coroutineContext[Job]!!.cancelAndJoin() } }
        database.close()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        database = Room.inMemoryDatabaseBuilder(context, CombrayDatabase::class.java)
            .setQueryCallback({ sql, _ ->
                val query = sql.trimStart()
                if (query.startsWith("SELECT", ignoreCase = true) &&
                    !query.startsWith("SELECT changes()", ignoreCase = true) &&
                    !query.contains("room_table_modification_log")
                ) {
                    reads.incrementAndGet()
                }
            }, Runnable::run)
            .build()
        browser = newCoordinator()
        return reads
    }

    @Test
    fun aTitleEventPublishesWithTwoQueries() {
        val reads = countReads()
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        idle() // the view's creation events are queued from inside the work queue
        reads.set(0)

        // A title for a document that never committed changes nothing, so only publish() reads.
        engine.emit(EngineEvent.TitleChanged(engine.view(1), 10, "A title", Attribution.CURRENT))
        idle()
        // One joined active-tab query and one open-tab count.
        assertEquals(2, reads.get())
    }

    @Test
    fun aTitleEventForACommittedPagePublishesWithFourQueries() {
        val reads = countReads()
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        commit(1, 10, "https://a.test/")
        reads.set(0)

        engine.emit(EngineEvent.TitleChanged(engine.view(1), 10, "A title", Attribution.CURRENT))
        idle()
        // onTitle reads the visit and the tab; publish() adds the joined active-tab query and
        // the open-tab count. The live view's document answers the failure check without a read.
        assertEquals(4, reads.get())
    }

    @Test
    fun releasingHiddenViewsReadsTheOpenTabsOnce() {
        val reads = countReads()
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        now += 1_000
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        now += 1_000
        browser.openUrl("https://c.test/", Placement.NEW_TAB); idle()
        commit(3, 30, "https://c.test/")
        reads.set(0)

        browser.releaseHiddenViews()
        idle()
        // One open-tab snapshot serves the recency order and the URL check; the per-view
        // primary-key lookups are gone.
        assertEquals(1, reads.get())
        assertEquals(listOf(1L, 2L), engine.closed)
    }

    @Test
    fun forgettingASiteCancelsItsPendingCapture() {
        val engine = FakeEngine()
        val sink = RecordingSink()
        val timing = CaptureTiming(settleMs = 100, fallbackMs = 100, debounceMs = 100)
        val capturing = BrowserCoordinator(
            database, engine, scope, clock = { now }, newId = { "id${ids++}" },
            capture = sink, captureTiming = timing,
        ).also { it.start() }
        engine.emit(EngineEvent.EngineReady(720, 1280, FakeEngine.USER_AGENT))
        runBlocking { capturing.awaitIdle() }
        capturing.openUrl("https://a.test/", Placement.CURRENT_TAB)
        runBlocking { capturing.awaitIdle() }
        engine.emit(EngineEvent.HistoryChanged(engine.view(1), HistoryKind.DOCUMENT_COMMITTED, 10, "https://a.test/", 0, 1))
        runBlocking { capturing.awaitIdle() }
        engine.emit(EngineEvent.LoadStatus(engine.view(1), 10, LoadPhase.COMPLETE, Attribution.CURRENT))
        runBlocking { capturing.awaitIdle() }

        capturing.forgetSite("a.test", includeSubdomains = false)
        runBlocking { capturing.awaitIdle() }
        // A surviving timer would ask the sink after its delay.
        runBlocking { delay(400) }
        runBlocking { capturing.awaitIdle() }
        assertTrue(sink.requests.isEmpty())
    }

    @Test
    fun aPendingCaptureStillRunsWithoutAForget() {
        val engine = FakeEngine()
        val sink = RecordingSink()
        val timing = CaptureTiming(settleMs = 100, fallbackMs = 100, debounceMs = 100)
        val capturing = BrowserCoordinator(
            database, engine, scope, clock = { now }, newId = { "id${ids++}" },
            capture = sink, captureTiming = timing,
        ).also { it.start() }
        engine.emit(EngineEvent.EngineReady(720, 1280, FakeEngine.USER_AGENT))
        runBlocking { capturing.awaitIdle() }
        capturing.openUrl("https://a.test/", Placement.CURRENT_TAB)
        runBlocking { capturing.awaitIdle() }
        engine.emit(EngineEvent.HistoryChanged(engine.view(1), HistoryKind.DOCUMENT_COMMITTED, 10, "https://a.test/", 0, 1))
        runBlocking { capturing.awaitIdle() }

        engine.emit(EngineEvent.LoadStatus(engine.view(1), 10, LoadPhase.COMPLETE, Attribution.CURRENT))
        runBlocking { capturing.awaitIdle() }
        runBlocking { delay(400) }
        runBlocking { capturing.awaitIdle() }
        assertEquals(listOf("https://a.test/"), sink.requests)
    }

    @Test
    fun aFragmentAddressStillCapturesOnceWithoutAForget() {
        idle()
        val sink = RecordingSink()
        browser = newCoordinator(capture = sink, captureTiming = CaptureTiming(settleMs = 100, fallbackMs = 100, debounceMs = 100))
        ready()
        browser.openUrl("https://a.test/#section", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/#section")
        loaded(1, 10)
        assertEquals("https://a.test/#section", runBlocking { withTimeout(5_000) { sink.firstRequest.await() } })
        idle()
        assertEquals(listOf("https://a.test/#section"), sink.requests)
    }

    @Test
    fun forgettingASiteCancelsADueCaptureTimerForAPageWithoutAVisit() {
        val sink = RecordingSink()
        browser = newCoordinator(capture = sink, captureTiming = CaptureTiming(settleMs = 1_000, fallbackMs = 1_000, debounceMs = 1_000))
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)
        val tab = runBlocking { database.browser().openTabs() }.single()
        // Retention or a prior forget can remove the visit while its page is still live.
        runBlocking { database.browser().deleteVisit(tab.currentVisitId!!) }
        browser.forgetSite("a.test", includeSubdomains = false); idle()
        runBlocking { delay(1_400) }; idle()
        assertTrue(sink.requests.isEmpty())
    }

    @Test
    fun forgettingAVisitCancelsAnotherTabsFragmentOfThatPage() {
        val sink = RecordingSink()
        browser = newCoordinator(capture = sink, captureTiming = CaptureTiming(settleMs = 1_000, fallbackMs = 1_000, debounceMs = 1_000))
        ready()
        browser.openUrl("https://a.test/#old", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/#old")
        val oldVisit = runBlocking { database.browser().tab(state().activeTab!!.id) }!!.currentVisitId!!
        browser.openUrl("https://b.test/", Placement.CURRENT_TAB); idle()
        commit(1, 11, "https://b.test/")
        browser.openUrl("https://a.test/#new", Placement.NEW_TAB); idle()
        commit(2, 20, "https://a.test/#new")
        loaded(2, 20)
        browser.forgetVisit(oldVisit); idle()
        runBlocking { delay(1_400) }; idle()
        assertFalse(sink.requests.any { it.substringBefore('#') == "https://a.test/" })
        assertTrue("The unrelated page's timer must still run", "https://b.test/" in sink.requests)
    }

    @Test
    fun aLinkForAnotherAppFromTheShownPageIsHandedOnOnce() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        commit(1, 10, "https://a.test/")

        engine.emit(EngineEvent.ExternalLink(engine.view(1), "mailto:ada@example.org"))
        idle()
        val link = state().externalLink!!
        assertEquals("mailto:ada@example.org", link.url)
        assertEquals("https://a.test/", state().activeTab?.url)

        browser.externalLinkHandled(link)
        assertNull(state().externalLink)

        // The same address again is a new request, not the one already handled.
        engine.emit(EngineEvent.ExternalLink(engine.view(1), "mailto:ada@example.org"))
        idle()
        assertEquals(link.url, state().externalLink?.url)
        assertNotEquals(link, state().externalLink)
    }

    @Test
    fun aWindowOpenedForAnAppLinkClosesAndItsOpenerTakesTheLink() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        commit(1, 10, "https://a.test/")
        val opener = state().activeTab!!.id

        // What the engine sends for <a target=_blank href=mailto:...>: the window, its close,
        // then the link for the opener.
        engine.openWindow(opener = 1, tab = PAGE_TAB)
        idle()
        engine.emit(EngineEvent.TabClosed(engine.view(PAGE_TAB)))
        engine.emit(EngineEvent.ExternalLink(engine.view(1), "mailto:ada@example.org"))
        idle()

        assertEquals(1, state().openTabCount)
        assertEquals(opener, state().activeTab?.id)
        assertEquals(1L, engine.selected.last())
        assertEquals("mailto:ada@example.org", state().externalLink?.url)
        // The window never showed a page: nothing to announce or undo.
        assertNull(state().notice)
    }

    @Test
    fun aBlockedWindowIsReportedOncePerDocumentOfTheShownPage() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        commit(1, 10, "https://a.test/")

        engine.emit(EngineEvent.PopupBlocked(engine.view(1)))
        idle()
        assertEquals(Notice.PopupBlocked, state().notice)
        browser.noticeShown(Notice.PopupBlocked)

        // The same page trying again says nothing more; its next document may say it once.
        engine.emit(EngineEvent.PopupBlocked(engine.view(1)))
        idle()
        assertNull(state().notice)
        commit(1, 11, "https://a.test/next")
        engine.emit(EngineEvent.PopupBlocked(engine.view(1)))
        idle()
        assertEquals(Notice.PopupBlocked, state().notice)
    }

    @Test
    fun aHiddenTabCannotHandALinkToAnotherApp() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        browser.openUrl("https://b.test/", Placement.NEW_TAB)
        idle()

        engine.emit(EngineEvent.ExternalLink(engine.view(1), "tel:+41000000000"))
        idle()
        assertNull(state().externalLink)
    }

    @Test
    fun pagesGetTheAppearanceBeforeTheFirstViewAndOnEveryChange() {
        browser.setAppearance(Appearance.DARK)
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        assertTrue(engine.appearances.isEmpty())

        // Sent once the engine runs, before the restored tab gets its view.
        ready()
        assertEquals(listOf(Appearance.DARK to 0), engine.appearances)
        assertEquals(1, engine.created.size)

        browser.setAppearance(Appearance.DARK)
        browser.setAppearance(Appearance.LIGHT)
        idle()
        assertEquals(listOf(Appearance.DARK to 0, Appearance.LIGHT to 1), engine.appearances)
    }

    @Test
    fun viewsAreCreatedOnlyOnceTheEngineIsReady() {
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        assertTrue(engine.created.isEmpty())
        assertEquals("https://a.test/", state().activeTab?.url)

        ready()
        assertEquals(listOf(1L to "https://a.test/"), engine.created)
        assertEquals(1L, engine.selected.last())
    }

    @Test
    fun aViewCreatedBeforeForegroundArrivesStaysThrottled() {
        // The coordinator starts conservatively backgrounded until Android reports visibility.
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        ready()
        assertEquals(listOf(1L to "https://a.test/"), engine.created)
        assertEquals(1L, engine.selected.last())
        assertEquals(1L to true, engine.throttling.last())
        assertEquals("https://a.test/", state().activeTab!!.url)
    }

    @Test
    fun aForegroundSignalBeforeReadinessUnthrottlesTheCreatedView() {
        browser.setAppVisibility(AppVisibility.FOREGROUND)
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        assertTrue(engine.created.isEmpty())
        assertTrue(engine.throttling.isEmpty())
        ready()
        assertEquals(listOf(1L to false), engine.throttling)
        assertEquals(1L, engine.selected.last())
        assertEquals("https://a.test/", state().activeTab!!.url)
    }

    @Test
    fun foregroundTogglesOnlyTheShownRenderer() {
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        ready()
        val tabId = state().activeTab!!.id
        val native = engine.created.single().first
        assertEquals(native to true, engine.throttling.last())

        browser.setAppVisibility(AppVisibility.FOREGROUND)
        idle()
        assertEquals(native to false, engine.throttling.last())
        browser.setAppVisibility(AppVisibility.BACKGROUND)
        idle()
        assertEquals(native to true, engine.throttling.last())

        // Duplicate signals emit no extra commands.
        val size = engine.throttling.size
        browser.setAppVisibility(AppVisibility.BACKGROUND)
        browser.setAppVisibility(AppVisibility.BACKGROUND)
        idle()
        assertEquals(size, engine.throttling.size)
        browser.setAppVisibility(AppVisibility.FOREGROUND)
        browser.setAppVisibility(AppVisibility.FOREGROUND)
        idle()
        assertEquals(size + 1, engine.throttling.size)

        assertTrue(engine.closed.isEmpty())
        assertEquals(tabId, state().activeTab!!.id)
        assertEquals("https://a.test/", state().activeTab!!.url)
        assertEquals(tabId, runBlocking { database.browser().openTabs() }.single().id)
    }

    @Test
    fun backgroundedSwitchingNeverUnthrottlesUntilResume() {
        browser.setAppVisibility(AppVisibility.FOREGROUND)
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        ready()
        val aTab = state().activeTab!!.id
        val aNative = engine.created.single().first
        browser.openUrl("https://b.test/", Placement.NEW_TAB)
        idle()
        val bNative = engine.created.last().first

        browser.setAppVisibility(AppVisibility.BACKGROUND)
        idle()
        engine.throttling.clear()

        // Switch to the first tab and open a third while backgrounded.
        browser.selectTab(aTab)
        idle()
        browser.openUrl("https://c.test/", Placement.NEW_TAB)
        idle()
        val cNative = engine.created.last().first

        // Everything emitted while backgrounded is a throttle; nothing is released.
        assertTrue(engine.throttling.isNotEmpty())
        assertTrue(engine.throttling.all { it.second })
        assertTrue(engine.closed.isEmpty())

        browser.setAppVisibility(AppVisibility.FOREGROUND)
        idle()
        // Resuming unthrottles only the shown renderer; hidden views stay throttled.
        assertEquals(listOf(cNative to false), engine.throttling.filter { !it.second })
        assertTrue(engine.throttling.none { (it.first == aNative || it.first == bNative) && !it.second })
        assertEquals("https://c.test/", state().activeTab!!.url)
    }

    @Test
    fun visibilityChangesOnTheInternalHomeEmitNoEngineCommands() {
        browser.setAppVisibility(AppVisibility.FOREGROUND)
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        ready()
        browser.closeTab(state().activeTab!!.id)
        idle()
        assertNull(state().activeTab?.url)

        // The retired view must not receive throttle commands for visibility changes.
        engine.throttling.clear()
        val created = engine.created.toList()
        val closed = engine.closed.toList()
        val selected = engine.selected.toList()

        browser.setAppVisibility(AppVisibility.BACKGROUND)
        idle()
        browser.setAppVisibility(AppVisibility.FOREGROUND)
        idle()
        browser.setAppVisibility(AppVisibility.BACKGROUND)
        idle()

        assertTrue(engine.throttling.isEmpty())
        assertEquals(created, engine.created)
        assertEquals(closed, engine.closed)
        assertEquals(selected, engine.selected)
    }

    @Test
    fun aViewRestoredWhileBackgroundedStaysThrottledUntilForeground() {
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        val tabId = state().activeTab!!.id
        // Nothing reaches the engine before readiness, whatever the visibility.
        assertTrue(engine.created.isEmpty())
        assertTrue(engine.throttling.isEmpty())
        assertTrue(engine.selected.isEmpty())

        ready()
        assertEquals(listOf(1L to "https://a.test/"), engine.created)
        assertEquals(1L, engine.selected.last())
        assertEquals(1L to true, engine.throttling.last())
        assertEquals(tabId, state().activeTab!!.id)
        assertEquals("https://a.test/", state().activeTab!!.url)

        browser.setAppVisibility(AppVisibility.FOREGROUND)
        idle()
        assertEquals(listOf(1L to true, 1L to false), engine.throttling)
        assertEquals(tabId, state().activeTab!!.id)
        assertEquals("https://a.test/", state().activeTab!!.url)
    }

    @Test
    fun aPageClosingItselfInTheBackgroundLeavesItsSuccessorThrottled() {
        browser.setAppVisibility(AppVisibility.FOREGROUND)
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        browser.setAppVisibility(AppVisibility.BACKGROUND); idle()

        // The page closes its own window: its successor is shown, but nobody sees it yet (#88).
        engine.emit(EngineEvent.TabClosed(engine.view(2))); idle()
        assertEquals(1L, engine.selected.last())
        assertEquals(1L to true, engine.throttling.last { it.first == 1L })

        browser.setAppVisibility(AppVisibility.FOREGROUND); idle()
        assertEquals(1L to false, engine.throttling.last())
    }

    @Test
    fun aReleasedPullReloadsItsPageOnceAndShowsLoading() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)
        val page = state().activeTab!!.page!!
        engine.emit(EngineEvent.ReloadPull(page, ReloadPullPhase.PULLING, 0.5f)); idle()
        assertEquals(ReloadPullState(page, 0.5f), state().reloadPull)
        assertTrue(engine.reloaded.isEmpty())

        engine.emit(EngineEvent.ReloadPull(page, ReloadPullPhase.RELEASED, 1f)); idle()
        assertEquals(listOf(1L), engine.reloaded)
        assertEquals(listOf(page), engine.reloadedPages)
        assertTrue(state().activeTab!!.loading)
        assertNull(state().reloadPull)
        engine.emit(EngineEvent.ReloadPull(page, ReloadPullPhase.RELEASED, 1f)); idle()
        assertEquals(listOf(1L), engine.reloaded)
    }

    @Test
    fun cancelledPullsAndReplacedDocumentsCannotReload() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)
        val oldPage = state().activeTab!!.page!!
        engine.emit(EngineEvent.ReloadPull(oldPage, ReloadPullPhase.PULLING, 1f)); idle()
        engine.emit(EngineEvent.ReloadPull(oldPage, ReloadPullPhase.CANCELLED, 0f)); idle()
        assertNull(state().reloadPull)
        assertTrue(engine.reloaded.isEmpty())

        engine.emit(EngineEvent.ReloadPull(oldPage, ReloadPullPhase.PULLING, 1f)); idle()
        commit(1, 11, "https://a.test/")
        loaded(1, 11)
        assertNull(state().reloadPull)
        engine.emit(EngineEvent.ReloadPull(oldPage, ReloadPullPhase.RELEASED, 1f)); idle()
        val wrongGeneration = state().activeTab!!.page!!.let { it.copy(view = it.view.copy(generation = -1)) }
        engine.emit(EngineEvent.ReloadPull(wrongGeneration, ReloadPullPhase.RELEASED, 1f)); idle()
        assertTrue(engine.reloaded.isEmpty())
    }

    @Test
    fun pullsCannotReloadHiddenCrashedLoadingOrReaderPages() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)
        val firstTab = state().activeTab!!.id
        val firstPage = state().activeTab!!.page!!
        engine.emit(EngineEvent.ReloadPull(firstPage, ReloadPullPhase.PULLING, 1f)); idle()
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        assertNull(state().reloadPull)
        engine.emit(EngineEvent.ReloadPull(firstPage, ReloadPullPhase.RELEASED, 1f)); idle()
        commit(2, 20, "https://b.test/")
        val secondPage = state().activeTab!!.page!!
        engine.emit(EngineEvent.ReloadPull(secondPage, ReloadPullPhase.RELEASED, 1f)); idle()
        loaded(2, 20)
        engine.emit(EngineEvent.Crashed(engine.view(2), "fixture")); idle()
        engine.emit(EngineEvent.ReloadPull(secondPage, ReloadPullPhase.RELEASED, 1f)); idle()
        browser.selectTab(firstTab); idle()
        browser.openReader(); idle()
        engine.emit(EngineEvent.ReloadPull(firstPage, ReloadPullPhase.RELEASED, 1f)); idle()
        assertTrue(engine.reloaded.isEmpty())
    }

    @Test
    fun edgeJumpsKeepTheirOriginalDocumentAndView() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        assertNull(state().activeTab!!.page)
        commit(1, 10, "https://a.test/")
        val page = state().activeTab!!.page!!
        browser.scrollToEdge(page, ScrollEdge.BOTTOM)
        browser.scrollToEdge(page, ScrollEdge.TOP)
        idle()
        assertEquals(listOf(page to ScrollEdge.BOTTOM, page to ScrollEdge.TOP), engine.scrolled)

        // Same address, different document: a button from before the reload is stale.
        commit(1, 11, "https://a.test/")
        browser.scrollToEdge(page, ScrollEdge.BOTTOM)
        val replacement = state().activeTab!!.page!!
        browser.scrollToEdge(replacement.copy(view = replacement.view.copy(generation = -1)), ScrollEdge.BOTTOM)
        idle()
        assertEquals(2, engine.scrolled.size)
    }

    @Test
    fun edgeJumpsCannotReachHiddenClosedOrCrashedPages() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        commit(1, 10, "https://a.test/")
        val firstTab = state().activeTab!!.id
        val first = state().activeTab!!.page!!
        browser.openUrl("https://a.test/", Placement.NEW_TAB)
        idle()
        commit(2, 20, "https://a.test/")
        val secondTab = state().activeTab!!.id
        val second = state().activeTab!!.page!!
        browser.scrollToEdge(first, ScrollEdge.BOTTOM)
        browser.closeTab(firstTab)
        browser.scrollToEdge(first, ScrollEdge.TOP)
        engine.emit(EngineEvent.Crashed(engine.view(2), "fixture"))
        browser.scrollToEdge(second, ScrollEdge.BOTTOM)
        idle()
        assertTrue(engine.scrolled.isEmpty())
        assertEquals(secondTab, state().activeTab!!.id)
        assertNull(state().activeTab!!.page)
    }

    @Test
    fun readerViewPreventsJumpsOfThePageUnderIt() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        commit(1, 10, "https://a.test/")
        val page = state().activeTab!!.page!!
        browser.openReader()
        browser.scrollToEdge(page, ScrollEdge.BOTTOM)
        idle()
        assertTrue(engine.scrolled.isEmpty())
    }

    @Test
    fun navigatingKeepsTheOldPageAsHistoryAndTheTabAsOneRow() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        commit(1, 10, "https://a.test/")
        title(1, 10, "Page A")
        browser.openUrl("https://b.test/", Placement.CURRENT_TAB)
        idle()
        assertEquals(1L to "https://b.test/", engine.navigated.last().let { it.first to it.third })
        commit(1, 11, "https://b.test/", index = 1, length = 2)
        title(1, 11, "Page B")

        val items = recent()
        assertEquals(2, items.size)
        val tab = items.filterIsInstance<RecentItem.OpenTab>().single()
        assertEquals("Page B", tab.title)
        assertEquals("Page A", items.filterIsInstance<RecentItem.Visit>().single().title)
        assertTrue(state().activeTab!!.canGoBack)
    }

    @Test
    fun twoTabsAtTheSameAddressStayDistinct() {
        ready()
        browser.openUrl("https://same.test/", Placement.NEW_TAB)
        idle()
        commit(1, 10, "https://same.test/")
        browser.openUrl("https://same.test/", Placement.NEW_TAB)
        idle()
        commit(2, 20, "https://same.test/")

        val tabs = recent().filterIsInstance<RecentItem.OpenTab>()
        assertEquals(2, tabs.size)
        assertNotEquals(tabs[0].tabId, tabs[1].tabId)
        val second = state().activeTab!!.id

        // Selecting the first by identity shows its own view, not the newest with that URL.
        val first = tabs.single { it.tabId != second }.tabId
        browser.selectTab(first)
        idle()
        assertEquals(1L, engine.selected.last())

        browser.closeTab(second)
        idle()
        assertEquals(listOf(2L), engine.closed)
        assertEquals(first, state().activeTab?.id)
        assertEquals(1, state().openTabCount)
    }

    @Test
    fun aQuickSwitchFocusesTheTabUsedBeforeTheFocusedOneAndBack() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        now += 1_000
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        val tabB = state().activeTab!!.id

        browser.focusPreviousTab(); idle()
        val tabA = state().activeTab!!.id
        assertNotEquals(tabB, tabA)
        assertEquals(1L, engine.selected.last())

        // Back on the older tab, the same shortcut returns to the one just left.
        browser.focusPreviousTab(); idle()
        assertEquals(tabB, state().activeTab?.id)
        assertEquals(2L, engine.selected.last())
    }

    /** Opens a.test, b.test and c.test a second apart; c.test ends focused. Returns their tab ids. */
    private fun openThreeTabs(): List<String> = listOf("a", "b", "c").mapIndexed { index, name ->
        if (index > 0) now += 1_000
        browser.openUrl("https://$name.test/", Placement.NEW_TAB); idle()
        commit(index + 1L, (index + 1L) * 10, "https://$name.test/")
        state().activeTab!!.id
    }

    @Test
    fun aQuickSwitchFollowsFocusOrderNotCreationOrder() {
        ready()
        val (a, b, _) = openThreeTabs()
        now += 1_000
        browser.selectTab(b); idle()
        now += 1_000
        browser.selectTab(a); idle()

        browser.focusPreviousTab(); idle()
        assertEquals(b, state().activeTab?.id)
    }

    /** Correctness item 17: the window slides for a sheet that stays open. */
    @Test
    fun anOpenRecentDropsAVisitOnceItPassesTheRetentionPeriod() {
        ready()
        browser.openUrl("https://old.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://old.test/")
        commit(1, 11, "https://new.test/", index = 1, length = 2)
        val answers = Channel<List<RecentItem>>(Channel.UNLIMITED)
        val sheet = scope.launch { browser.recent().collect { answers.send(it) } }
        runBlocking {
            assertTrue(answers.receive().any { it.url == "https://old.test/" })

            now += 8 * DAY
            title(1, 11, "New")
            withTimeout(TEST_WAIT_MS) {
                do {
                    val listed = answers.receive()
                } while (listed.any { it.url == "https://old.test/" })
            }
        }
        sheet.cancel()
    }

    @Test
    fun aQuickSwitchSkipsATabOpenedInTheBackground() {
        ready()
        val (a, _, c) = openThreeTabs()
        now += 1_000
        browser.selectTab(a); idle()
        now += 1_000
        browser.selectTab(c); idle()
        // A link opened in the background ranks right behind the focused tab, unseen.
        now += 1_000
        browser.openUrl("https://later.test/", Placement.BACKGROUND_TAB); idle()

        browser.focusPreviousTab(); idle()
        assertEquals(a, state().activeTab?.id)
    }

    @Test
    fun aQuickSwitchWithOneTabIsANoOp() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        val only = state().activeTab!!.id

        browser.focusPreviousTab(); idle()
        assertEquals(only, state().activeTab?.id)
    }

    @Test
    fun aHiddenTabNavigatingDoesNotBecomeThePreviousTab() {
        ready()
        val (_, b, _) = openThreeTabs()
        // a.test loads another page while hidden: that is not using it (#71).
        now += 1_000
        commit(1, 11, "https://a.test/next")

        browser.focusPreviousTab(); idle()
        assertEquals(b, state().activeTab?.id)
    }

    @Test
    fun barSwipesWalkCreationOrderWithoutWrapping() {
        ready()
        val (a, b, c) = openThreeTabs()

        // Focusing changes recency, not the next tab's position.
        browser.stepTab(TabStep.OLDER); idle()
        assertEquals(b, state().activeTab?.id)
        browser.stepTab(TabStep.OLDER); idle()
        assertEquals(a, state().activeTab?.id)
        // Nothing older than the oldest tab.
        browser.stepTab(TabStep.OLDER); idle()
        assertEquals(a, state().activeTab?.id)
        browser.stepTab(TabStep.NEWER); idle()
        assertEquals(b, state().activeTab?.id)
        browser.stepTab(TabStep.NEWER); idle()
        assertEquals(c, state().activeTab?.id)
        browser.stepTab(TabStep.NEWER); idle()
        assertEquals(c, state().activeTab?.id)
    }

    @Test
    fun aPauseBetweenSwipesKeepsTheTabOrder() {
        ready()
        val (a, b, _) = openThreeTabs()
        browser.stepTab(TabStep.OLDER); idle()
        assertEquals(b, state().activeTab?.id)

        now += TAB_ORDER_PAUSE_MS // Beyond the former swipe-run timeout.
        browser.stepTab(TabStep.OLDER); idle()
        assertEquals(a, state().activeTab?.id)
    }

    @Test
    fun selectionAndNavigationKeepTabOrderWhileHistoryStaysRecentFirst() {
        ready()
        val (a, b, c) = openThreeTabs()
        val order = listOf(c, b, a)
        assertEquals(order, recent().openTabsInCreationOrder().map { it.tabId })

        now += DAY
        browser.selectTab(a); idle()
        commit(1, 11, "https://a.test/next")
        now += 1_000
        browser.selectTab(b); idle()
        commit(2, 21, "https://b.test/next")

        assertEquals(order, recent().openTabsInCreationOrder().map { it.tabId })
        assertEquals(b, recent().filterIsInstance<RecentItem.OpenTab>().first().tabId)
        assertEquals(listOf("https://b.test/", "https://a.test/"), recent().filterIsInstance<RecentItem.Visit>().map { it.url })
        browser.stepTab(TabStep.OLDER); idle()
        assertEquals(a, state().activeTab?.id)
    }

    @Test
    fun undoRestoresTheOriginalTabPositionWithEitherFocusMode() {
        ready()
        val (a, b, c) = openThreeTabs()
        browser.selectTab(a); idle()
        browser.closeTab(b); idle()
        assertEquals(listOf(c, a), recent().openTabsInCreationOrder().map { it.tabId })

        browser.reopenTab(b, ReopenFocus.KEEP_CURRENT); idle()
        assertEquals(a, state().activeTab?.id)
        assertEquals(listOf(c, b, a), recent().openTabsInCreationOrder().map { it.tabId })
        browser.closeTab(b); idle()
        browser.reopenTab(b, ReopenFocus.FOCUS); idle()
        assertEquals(b, state().activeTab?.id)
        assertEquals(listOf(c, b, a), recent().openTabsInCreationOrder().map { it.tabId })
    }

    @Test
    fun aNewBackgroundTabJoinsTheSwipeOrderImmediately() {
        ready()
        val (a, b, c) = openThreeTabs()
        browser.stepTab(TabStep.OLDER); idle()
        assertEquals(b, state().activeTab?.id)

        now += 1_000
        browser.openUrl("https://d.test/", Placement.BACKGROUND_TAB); idle()
        val d = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://d.test/" }.tabId
        assertEquals(b, state().activeTab?.id)
        assertEquals(3, engine.created.size)
        assertEquals(listOf(d, c, b, a), recent().openTabsInCreationOrder().map { it.tabId })
        browser.stepTab(TabStep.NEWER); idle()
        assertEquals(c, state().activeTab?.id)
        browser.stepTab(TabStep.NEWER); idle()
        assertEquals(d, state().activeTab?.id)
        assertEquals("https://d.test/", engine.created.last().second)
    }

    @Test
    fun equalCreationTimesKeepTheSameOrderAcrossRestartAndSwipes() {
        ready()
        runBlocking {
            val dao = database.browser()
            database.withTransaction {
                listOf("tab-z", "tab-a", "tab-m").forEachIndexed { index, id ->
                    dao.insertTab(TabEntity(id, TabState.OPEN, null, "https://$id.test/", null, now, now + index, null))
                }
                dao.setSession(SessionEntity(activeTabId = "tab-z"))
            }
        }
        browser = newCoordinator()
        ready()
        val order = listOf("tab-a", "tab-m", "tab-z")
        assertEquals(order, recent().openTabsInCreationOrder().map { it.tabId })
        browser.stepTab(TabStep.NEWER); idle()
        assertEquals("tab-m", state().activeTab?.id)

        browser = newCoordinator()
        ready()
        assertEquals(order, recent().openTabsInCreationOrder().map { it.tabId })
        browser.stepTab(TabStep.NEWER); idle()
        assertEquals("tab-a", state().activeTab?.id)
    }

    @Test
    fun closingTheActiveTabFocusesTheMostRecentlyUsedOneAndUndoReopensIt() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        now += 1_000
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        now += 1_000
        browser.openUrl("https://c.test/", Placement.NEW_TAB); idle()
        commit(3, 30, "https://c.test/")
        val tabA = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://a.test/" }.tabId
        now += 1_000
        browser.selectTab(tabA); idle()
        now += 1_000
        val tabC = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://c.test/" }.tabId
        browser.selectTab(tabC); idle()

        browser.closeTab(tabC); idle()
        // A was focused after B, so A is the successor.
        assertEquals(tabA, state().activeTab?.id)
        assertEquals(Notice.TabClosed(tabC, null, wasActive = true), state().notice)
        // Its page stays in Recent as history.
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://c.test/" })

        browser.reopenTab(tabC, ReopenFocus.FOCUS); idle()
        assertEquals(tabC, state().activeTab?.id)
        assertEquals(4L to "https://c.test/", engine.created.last())
    }

    @Test
    fun closingTheActiveTabSkipsHomeForTheNextOpenPage() {
        ready()
        val (a, b, c) = openThreeTabs()
        now += 1_000
        browser.newTab(); idle()
        val blank = state().activeTab!!.id
        now += 1_000
        browser.selectTab(c); idle()
        assertEquals(listOf(c, blank, b, a), recent().filterIsInstance<RecentItem.OpenTab>().map { it.tabId })

        browser.closeTab(c); idle()

        assertEquals(b, state().activeTab?.id)
        assertEquals(2L, engine.selected.last())
        assertEquals(listOf(3L), engine.closed)
        assertEquals(b, runBlocking { database.browser().session()?.activeTabId })
        assertTrue(recent().any { it is RecentItem.OpenTab && it.tabId == blank })
    }

    @Test
    fun closingTheOnlyPageReturnsToTheRemainingBlankTab() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val page = state().activeTab!!.id
        now += 1_000
        browser.newTab(); idle()
        val blank = state().activeTab!!.id
        now += 1_000
        browser.selectTab(page); idle()

        browser.closeTab(page); idle()

        assertEquals(blank, state().activeTab?.id)
        assertTrue(state().activeTab!!.isHome)
        assertEquals(1, state().openTabCount)
        assertEquals(listOf(1L), engine.closed)
    }

    @Test
    fun undoAfterClosingABackgroundTabKeepsTheCurrentOne() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        val tabA = state().activeTab!!.id
        now += 1_000
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        val tabB = state().activeTab!!.id
        now += 1_000
        browser.openUrl("https://c.test/", Placement.NEW_TAB); idle()
        commit(3, 30, "https://c.test/")
        val tabC = state().activeTab!!.id
        now += 1_000
        browser.selectTab(tabA); idle()

        // Recent's close on a row that is not the current tab.
        browser.closeTab(tabB); idle()
        assertEquals(tabA, state().activeTab?.id)
        assertEquals(Notice.TabClosed(tabB, null, wasActive = false), state().notice)
        now += 1_000
        browser.reopenTab(tabB, ReopenFocus.KEEP_CURRENT); idle()

        assertEquals(tabA, state().activeTab?.id)
        assertEquals(1L, engine.selected.last())
        // Back in its old place among the open tabs, loaded only once it is selected.
        assertEquals(listOf(tabA, tabC, tabB), recent().filterIsInstance<RecentItem.OpenTab>().map { it.tabId })
        assertEquals(3, engine.created.size)
        browser.selectTab(tabB); idle()
        assertEquals(4L to "https://b.test/", engine.created.last())
    }

    @Test
    fun aBackgroundTabKeepsFocusWhereItIsAndLoadsWhenSelected() {
        ready()
        browser.openUrl("https://older.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://older.test/")
        now += 1_000
        browser.openUrl("https://reading.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://reading.test/")
        val reading = state().activeTab!!.id
        now += 1_000

        browser.openUrl("https://later.test/", Placement.BACKGROUND_TAB); idle()
        assertEquals(reading, state().activeTab?.id)
        assertEquals(3, state().openTabCount)
        // No renderer until it is selected, and the page being read stays shown.
        assertEquals(2, engine.created.size)
        assertEquals(2L, engine.selected.last())
        val later = (state().notice as Notice.OpenedInBackground).tabId
        // Right after the focused tab in Recent, before the tabs used earlier.
        val order = recent().filterIsInstance<RecentItem.OpenTab>().map { it.url }
        assertEquals(listOf("https://reading.test/", "https://later.test/", "https://older.test/"), order)

        browser.selectTab(later); idle()
        assertEquals(later, state().activeTab?.id)
        assertEquals(3L to "https://later.test/", engine.created.last())
        assertEquals(3L, engine.selected.last())
    }

    @Test
    fun aBackgroundTabTakesFocusWhenNoTabHasIt() {
        ready()
        browser.openUrl("https://later.test/", Placement.BACKGROUND_TAB); idle()
        assertEquals("https://later.test/", state().activeTab?.url)
        assertEquals(listOf(1L to "https://later.test/"), engine.created)
        assertNull(state().notice)
    }

    @Test
    fun closingTheLastTabShowsHomeAndReleasesTheView() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.closeTab(state().activeTab!!.id); idle()
        assertNull(state().activeTab)
        assertEquals(listOf(1L), engine.closed)

        // Late events from the closed view change nothing.
        commit(1, 11, "https://late.test/")
        assertTrue(recent().none { it.url == "https://late.test/" })
    }

    @Test
    fun staleTitlesNeverRelabelTheCurrentPage() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        commit(1, 11, "https://b.test/")
        title(1, 10, "Old A title", Attribution.STALE)
        title(1, 11, "B")
        assertEquals("B", state().activeTab?.title)
        assertTrue(recent().none { it.title == "Old A title" })
    }

    @Test
    fun backToACachedDocumentReusesItsVisitAndReloadRefreshesIt() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        commit(1, 11, "https://b.test/", index = 1, length = 2)
        commit(1, 10, "https://a.test/", index = 0, length = 2)
        assertEquals(1, recent().count { it is RecentItem.Visit })

        // Same-URL reload: a new document, but the same visit.
        commit(1, 12, "https://a.test/", index = 0, length = 2)
        assertEquals(1, recent().count { it is RecentItem.Visit })
    }

    @Test
    fun fragmentChangesUpdateTheVisitAndPushStateToANewPathAddsOne() {
        ready()
        browser.openUrl("https://a.test/doc", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/doc")
        commit(1, 10, "https://a.test/doc#part", HistoryKind.SAME_DOCUMENT)
        assertEquals("https://a.test/doc#part", state().activeTab?.url)
        assertEquals(0, recent().count { it is RecentItem.Visit })

        commit(1, 10, "https://a.test/other", HistoryKind.SAME_DOCUMENT)
        assertEquals(listOf("https://a.test/doc#part"), recent().filterIsInstance<RecentItem.Visit>().map { it.url })
    }

    @Test
    fun servoErrorPagesAreKeptForTheTabButHiddenFromHistory() {
        ready()
        browser.openUrl("https://down.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://down.test/")
        title(1, 10, "Error loading page")
        commit(1, 11, "https://up.test/")
        assertTrue(recent().none { it is RecentItem.Visit })
    }

    @Test
    fun aViewlessTabsPreviousPageStaysInRecentWhileItNavigates() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        val tabA = recent().filterIsInstance<RecentItem.OpenTab>().single().tabId

        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        browser.releaseHiddenViews(); idle()
        assertTrue(1L in engine.closed)
        // Releasing the renderer alone must not detach the page: the tab can still be
        // restored to it, so it stays suppressed as the tab's current page.
        assertTrue(recent().none { it is RecentItem.Visit && it.url == "https://a.test/" })

        // Navigating the renderer-less tab must not hide its old page from Recent: the tab is
        // not showing it while the new address waits for a renderer.
        browser.openUrlInTab(tabA, "https://a2.test/"); idle()
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://a.test/" })
        // The requested address stays the tab's recovery URL until a renderer commits it.
        assertEquals("https://a2.test/", runBlocking { database.browser().tab(tabA) }?.url)

        // Once the new page commits, the tab owns it: suppressed, while the old page stays.
        commit(3, 30, "https://a2.test/")
        assertTrue(recent().none { it is RecentItem.Visit && it.url == "https://a2.test/" })
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://a.test/" })
    }

    @Test
    fun aTabThatReturnsHomeKeepsItsPreviousPageInRecent() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        val tabA = recent().filterIsInstance<RecentItem.OpenTab>().single().tabId

        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        browser.releaseHiddenViews(); idle()

        // An address the engine cannot open returns the tab to the internal home.
        engine.refusedUrls += "https://bad.test/"
        browser.openUrlInTab(tabA, "https://bad.test/"); idle()
        idle() // the refusal event is queued from inside the work queue
        assertNull(state().activeTab?.url)
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://a.test/" })
        // The refused address never committed, so it must not appear as history either.
        assertTrue(recent().none { it is RecentItem.Visit && it.url == "https://bad.test/" })
    }

    @Test
    fun aRestoredPageTheEngineRefusesStaysInRecent() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")

        // After a restart the tab is restored without a renderer; recreating it is refused.
        browser = newCoordinator()
        engine.refusedUrls += "https://a.test/"
        ready()
        idle() // the refusal event is queued from inside the work queue

        assertNull(state().activeTab?.url)
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://a.test/" })
    }

    @Test
    fun aFailedReloadKeepsTheEarlierVisitAndItsTitle() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        title(1, 10, "Article")

        // Reload offline: Servo reports a null, then an empty title for every new document
        // before its own, here the error page's.
        commit(1, 11, "https://a.test/")
        title(1, 11, null, Attribution.HELD_UNTIL_COMMIT)
        title(1, 11, "", Attribution.HELD_UNTIL_COMMIT)
        title(1, 11, "Error loading page", Attribution.HELD_UNTIL_COMMIT)
        assertTrue(state().activeTab!!.loadFailed)
        assertEquals("Error loading page", state().activeTab?.title)

        browser.closeTab(state().activeTab!!.id); idle()
        val visit = recent().filterIsInstance<RecentItem.Visit>().single()
        assertEquals("https://a.test/" to "Article", visit.url to visit.title)
    }

    @Test
    fun aFailedReloadKeepsAnUntitledPageInHistory() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        title(1, 10, null)

        commit(1, 11, "https://a.test/")
        title(1, 11, "Error loading page", Attribution.HELD_UNTIL_COMMIT)
        assertTrue(state().activeTab!!.loadFailed)

        browser.closeTab(state().activeTab!!.id); idle()
        val visit = recent().filterIsInstance<RecentItem.Visit>().single()
        assertEquals("https://a.test/" to null, visit.url to visit.title)
    }

    @Test
    fun aReloadKeepsThePageTitleUntilTheNewDocumentReportsItsOwn() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        title(1, 10, "Article")

        commit(1, 11, "https://a.test/")
        title(1, 11, null, Attribution.HELD_UNTIL_COMMIT)
        title(1, 11, "", Attribution.HELD_UNTIL_COMMIT)
        assertEquals("Article", state().activeTab?.title)
        title(1, 11, "Article, updated")
        assertEquals("Article, updated", state().activeTab?.title)
    }

    @Test
    fun aFailedReloadOfAFailedPageStaysOutOfHistory() {
        ready()
        browser.openUrl("https://down.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://down.test/")
        title(1, 10, null, Attribution.HELD_UNTIL_COMMIT)
        title(1, 10, "Error loading page", Attribution.HELD_UNTIL_COMMIT)
        commit(1, 11, "https://down.test/")
        title(1, 11, null, Attribution.HELD_UNTIL_COMMIT)
        title(1, 11, "Error loading page", Attribution.HELD_UNTIL_COMMIT)

        commit(1, 12, "https://up.test/")
        assertTrue(recent().none { it is RecentItem.Visit })
    }

    @Test
    fun aReloadThatLoadsAFailedPageRecordsItEvenWithoutATitle() {
        ready()
        browser.openUrl("https://down.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://down.test/")
        title(1, 10, "Error loading page")

        // Back online; the page has no <title>, so the error page's title must not stay.
        commit(1, 11, "https://down.test/")
        title(1, 11, null, Attribution.HELD_UNTIL_COMMIT)
        title(1, 11, "", Attribution.HELD_UNTIL_COMMIT)
        assertFalse(state().activeTab!!.loadFailed)
        assertNull(state().activeTab?.title)

        commit(1, 12, "https://up.test/")
        val visit = recent().filterIsInstance<RecentItem.Visit>().single()
        assertEquals("https://down.test/" to null, visit.url to visit.title)
    }

    @Test
    fun aRestoredTabStillKnowsItsLastLoadFailed() {
        ready()
        browser.openUrl("https://down.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://down.test/")
        title(1, 10, "Error loading page")
        assertTrue(state().activeTab!!.loadFailed)

        // Process death: no renderer yet, so the stored visit says the page was an error page.
        browser = newCoordinator()
        idle()
        assertEquals("https://down.test/", state().activeTab?.url)
        assertTrue(state().activeTab!!.loadFailed)
    }

    @Test
    fun topSitesRankTheSitesTheUserVisitsMost() {
        ready()
        browser.openUrl("https://a.test/one", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/one")
        now += 1_000
        browser.openUrl("https://www.a.test/two", Placement.CURRENT_TAB); idle()
        commit(1, 11, "https://www.a.test/two", index = 1, length = 2)
        now += 1_000
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")

        val sites = topSites()

        // More visits rank first, though b.test is newer. Pages open tabs show right now count
        // too, and "www." is the same site: a.test has two.
        assertEquals(listOf("a.test", "b.test"), sites.map { it.site })
        assertEquals(listOf(2, 1), sites.map { it.visits })
        // A tap opens the site's newest page.
        assertEquals("https://www.a.test/two", sites[0].url)
    }

    @Test
    fun aSiteLeavesAnOpenNewTabPageOnceItsVisitsExpire() {
        idle() // start-up maintenance must not remove the tab before its visits exist
        val dao = database.browser()
        runBlocking { dao.insertTab(TabEntity("closed", TabState.CLOSED, null, null, null, START, START, START)) }
        fun visit(id: String, url: String) =
            VisitEntity(id, "closed", url, HostNames.of(url), null, null, VisitKind.DOCUMENT, now, now, false)
        runBlocking { dao.insertVisit(visit("old", "https://old.test/")) }

        // One subscription, as the new-tab page holds: the next answer applies the cutoff as it is then.
        val shown = runBlocking {
            withTimeout(TEST_WAIT_MS) {
                browser.topSites(SensitiveUrls::looksSensitive).map { sites -> sites.map { it.site } }
                    .onEach { sites ->
                        if (sites == listOf("old.test")) {
                            now += 8 * DAY
                            dao.insertVisit(visit("new", "https://new.test/"))
                        }
                    }
                    .first { "new.test" in it }
            }
        }

        assertEquals(listOf("new.test"), shown)
    }

    @Test
    fun topSitesLeaveOutForgottenSensitiveFailedAndExpiredPages() {
        idle() // start-up maintenance must not remove the tab before its visits exist
        val dao = database.browser()
        runBlocking {
            dao.insertTab(TabEntity("closed", TabState.CLOSED, null, null, null, START, START, START))
            listOf(
                Triple("https://kept.test/", START, false),
                // Older than the retention window.
                Triple("https://old.test/", START - 8 * DAY, false),
                // Servo's error page for a load that failed.
                Triple("https://down.test/", START, true),
                // A tile names only the site; opening it must not replay a sign-in.
                Triple("https://login.test/callback?access_token=abc", START, false),
                Triple("https://forgotten.test/", START, false),
            ).forEachIndexed { index, (url, at, failed) ->
                dao.insertVisit(VisitEntity("visit$index", "closed", url, HostNames.of(url), null, null, VisitKind.DOCUMENT, at, at, failed))
            }
        }
        browser.forgetSite("forgotten.test", includeSubdomains = false); idle()

        assertEquals(listOf("kept.test"), topSites().map { it.site })
    }

    @Test
    fun topSitesBreakTiesByRecencyAndKeepToTheLimit() {
        idle() // start-up maintenance must not remove the tab before its visits exist
        val dao = database.browser()
        runBlocking {
            dao.insertTab(TabEntity("closed", TabState.CLOSED, null, null, null, START, START, START))
            (1..8).forEach { index ->
                val url = "https://site$index.test/"
                dao.insertVisit(VisitEntity("visit$index", "closed", url, HostNames.of(url), null, null, VisitKind.DOCUMENT, START + index, START + index, false))
            }
        }

        // One visit each: the six most recent sites, newest first.
        assertEquals((8 downTo 3).map { "site$it.test" }, topSites().map { it.site })
    }

    /** What the new-tab page's Continue card shows: the other open tab used most recently. */
    private fun continueTab() = runBlocking { browser.continueTab(SensitiveUrls::looksSensitive).first() }

    @Test
    fun theContinueCardOffersTheOtherTabMostRecentlyUsed() {
        ready()
        val (a, b, c) = openThreeTabs()

        // c.test has focus; the card offers what the user left for it.
        val card = continueTab()
        assertEquals(b, card?.tabId)
        assertEquals("https://b.test/", card?.url)
        assertFalse(card!!.active)

        // Focus order, not creation order: back on a.test, c.test is what to continue.
        now += 1_000
        browser.selectTab(a); idle()
        assertEquals(c, continueTab()?.tabId)
    }

    @Test
    fun theContinueCardIsEmptyWithOnlyTheFocusedTab() {
        ready()
        browser.openUrl("https://only.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://only.test/")

        assertNull(continueTab())
    }

    @Test
    fun theContinueCardLeavesOutBlankFailedForgottenAndSensitiveTabs() {
        ready()
        browser.openUrl("https://kept.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://kept.test/")
        browser.openUrl("https://login.test/callback?access_token=abc", Placement.NEW_TAB); idle()
        commit(2, 20, "https://login.test/callback?access_token=abc")
        browser.openUrl("https://down.test/", Placement.NEW_TAB); idle()
        commit(3, 30, "https://down.test/")
        runBlocking {
            // Servo committed its error page for down.test: the visit is a failure.
            val dao = database.browser()
            val visit = dao.visit(dao.tab(state().activeTab!!.id)!!.currentVisitId!!)!!
            dao.updateVisit(visit.copy(failed = true))
        }
        // Focus moves to an unused new tab: it has no address to continue.
        browser.newTab(); idle()

        assertEquals("https://kept.test/", continueTab()?.url)

        // Forgetting the last eligible site leaves nothing to continue.
        browser.forgetSite("kept.test", includeSubdomains = false); idle()
        assertNull(continueTab())
    }

    /**
     * A background tab ranks right behind the focused one in Recent without being used
     * ([createBackgroundTab]); the card still prefers a tab the user actually read.
     */
    @Test
    fun theContinueCardPrefersAUsedTabOverANewerBackgroundOne() {
        ready()
        browser.openUrl("https://reading.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://reading.test/")
        val reading = state().activeTab!!.id
        now += 1_000
        browser.openUrl("https://current.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://current.test/")
        now += 1_000
        // Ranks right behind the focused tab in Recent without having been used.
        browser.openUrl("https://later.test/", Placement.BACKGROUND_TAB); idle()

        assertEquals("https://reading.test/", continueTab()?.url)

        // With the used tab gone, the unseen background tab is still the card's fallback.
        browser.closeTab(reading); idle()
        assertEquals("https://later.test/", continueTab()?.url)
    }

    /** A stale id selects nothing: the card's tap does not resurrect a closed tab. */
    @Test
    fun selectingAStaleTabIdIsANoOp() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        val gone = state().activeTab!!.id
        browser.closeTab(gone); idle()
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        val shown = state().activeTab!!.id

        browser.selectTab(gone); idle()

        assertEquals(shown, state().activeTab?.id)
        assertEquals(1, state().openTabCount)
    }

    @Test
    fun closedHistoryExpiresButOpenTabsDoNot() {
        ready()
        browser.openUrl("https://old-open.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://old-open.test/")
        browser.openUrl("https://old-closed.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://old-closed.test/")
        browser.closeTab(state().activeTab!!.id); idle()

        now += 8 * DAY
        browser.runMaintenance(); idle()

        val items = recent()
        assertTrue(items.any { it is RecentItem.OpenTab && it.url == "https://old-open.test/" })
        assertTrue(items.none { it.url == "https://old-closed.test/" })
        assertEquals(1, runBlocking { database.browser().openTabs() }.size)
    }

    /**
     * A device clock set a year ahead (a manual date, a bad network time) is a jump, not elapsed
     * time: maintenance under it keeps closed history, the background tab and that tab's page,
     * also over repeated passes. Elapsed time barely moves while the wall clock jumps.
     */
    @Test
    fun aForwardJumpedClockKeepsHistoryAndUnusedTabs() {
        unusedTabs = UnusedTabs.CLOSE
        var elapsed = 1_000L
        browser = newCoordinator(
            retentionNow = RetentionClock({ now }, { elapsed }, { 1 }, RetentionClockTest.MemoryAnchors())::now,
        )
        ready()
        browser.openUrl("https://background.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://background.test/")
        browser.openUrl("https://closed.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://closed.test/")
        browser.closeTab(state().activeTab!!.id); idle()
        browser.openUrl("https://active.test/", Placement.NEW_TAB); idle()
        commit(3, 30, "https://active.test/")
        val background = runBlocking { database.browser().openTabs() }.single { it.url == "https://background.test/" }

        now += 365 * DAY
        elapsed += 60_000
        browser.runMaintenance(); idle()
        elapsed += 60_000
        browser.runMaintenance(); idle()

        val open = runBlocking { database.browser().openTabs() }
        assertTrue("the jumped clock must not close an unused tab", open.any { it.id == background.id })
        assertNotNull(runBlocking { database.browser().visit(background.currentVisitId!!) })
        assertTrue("the jumped clock must not expire history", storedHistory().any { it.url == "https://closed.test/" })
    }

    /** Wall and elapsed time advancing together is real time: history and unused tabs expire. */
    @Test
    fun honestElapsedTimeStillExpiresHistoryAndUnusedTabs() {
        unusedTabs = UnusedTabs.CLOSE
        browser = newCoordinator(
            retentionNow = RetentionClock({ now }, { now - START }, { 1 }, RetentionClockTest.MemoryAnchors())::now,
        )
        ready()
        browser.openUrl("https://background.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://background.test/")
        browser.openUrl("https://closed.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://closed.test/")
        browser.closeTab(state().activeTab!!.id); idle()
        browser.openUrl("https://active.test/", Placement.NEW_TAB); idle()
        commit(3, 30, "https://active.test/")

        now += 8 * DAY
        browser.runMaintenance(); idle()

        assertTrue(storedHistory().none { it.url == "https://closed.test/" })
        assertTrue(runBlocking { database.browser().openTabs() }.none { it.url == "https://background.test/" })
    }

    /** The trusted reading persists: a new process on the same boot still sees the jump. */
    @Test
    fun theGuardHoldsWhenTheProcessRestartsOnTheSameBoot() {
        val anchors = RetentionClockTest.MemoryAnchors()
        var elapsed = 1_000L
        browser = newCoordinator(retentionNow = RetentionClock({ now }, { elapsed }, { 5 }, anchors)::now)
        ready()
        browser.openUrl("https://closed.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://closed.test/")
        browser.closeTab(state().activeTab!!.id); idle()

        now += 365 * DAY
        elapsed += 60_000
        // The next process: a fresh coordinator whose start-up maintenance reads the stored anchor.
        browser = newCoordinator(retentionNow = RetentionClock({ now }, { elapsed }, { 5 }, anchors)::now)
        idle()

        assertTrue(storedHistory().any { it.url == "https://closed.test/" })
    }

    private fun storedHistory() = runBlocking { database.browser().observeHistory(Long.MIN_VALUE, 5000).first() }

    @Test
    fun searchingRecentLooksAtEveryRetainedVisitNotOnlyTheNewest() {
        idle() // start-up maintenance must not remove the tab before its visits exist
        val dao = database.browser()
        runBlocking {
            dao.insertTab(TabEntity("closed", TabState.CLOSED, null, null, null, START, START, START))
            (0 until 600).forEach { index ->
                val (host, title) = if (index == 0) "recipe.test" to "Lentil soup" else "other.test" to "Page $index"
                dao.insertVisit(VisitEntity("visit$index", "closed", "https://$host/$index", host, title, null, VisitKind.DOCUMENT, START + index, START + index, false))
            }
        }

        assertEquals(500, recent().size)
        assertTrue(recent().none { it.title == "Lentil soup" })
        // The oldest visit is still within retention, so a search finds it.
        assertEquals(listOf("Lentil soup"), recent("lentil").map { it.title })
        assertEquals(500, recent("page").size)
    }

    /** A page can add a visit per pushState: searching still reads a bounded number of rows. */
    @Test
    fun searchingRecentReadsAtMostFiveThousandVisits() {
        idle()
        val dao = database.browser()
        runBlocking {
            dao.insertTab(TabEntity("closed", TabState.CLOSED, null, null, null, START, START, START))
            database.withTransaction {
                (0..5_000).forEach { index ->
                    dao.insertVisit(VisitEntity("visit$index", "closed", "https://flood.test/$index", "flood.test", null, null, VisitKind.SAME_DOCUMENT, START + index, START + index, false))
                }
            }
        }

        val visits = runBlocking { browser.recent(HistoryDepth.ALL_RETAINED).first() }.filterIsInstance<RecentItem.Visit>()
        assertEquals(5_000, visits.size)
        // The newest are kept.
        assertEquals("https://flood.test/5000", visits.first().url)
        assertTrue(visits.none { it.url == "https://flood.test/0" })
    }

    @Test
    fun aClosedTabTakesItsPlaceInHistoryByLastUseNotByClosing() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        val tabA = state().activeTab!!.id
        now += DAY
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        now += DAY

        browser.closeTab(tabA); idle()
        val visit = recent().filterIsInstance<RecentItem.Visit>().single { it.url == "https://a.test/" }
        // A was in use until B took focus, not until it closed.
        assertEquals(START + DAY - 1, visit.time)
        assertTrue(recent().first() is RecentItem.OpenTab)
    }

    @Test
    fun closingTheTabInUseForDaysKeepsItsPageInHistory() {
        ready()
        browser.openUrl("https://other.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://other.test/")
        browser.openUrl("https://long-read.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://long-read.test/")
        now += 8 * DAY

        browser.closeTab(state().activeTab!!.id); idle()
        browser.runMaintenance(); idle()
        // It was in use until it closed; the tab focused next is in use from now.
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://long-read.test/" })
        unusedTabs = UnusedTabs.CLOSE
        browser.runMaintenance(); idle()
        assertEquals("https://other.test/", state().activeTab?.url)
        browser.newTab(); idle()
        browser.runMaintenance(); idle()
        assertEquals(2, state().openTabCount)
    }

    @Test
    fun theFocusedTabStaysAboveThePagesItNavigatedAwayFrom() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        now += DAY
        commit(1, 11, "https://b.test/", index = 1, length = 2)
        now += 1_000
        commit(1, 12, "https://c.test/", index = 2, length = 3)

        val items = recent()
        // Browsing in the focused tab is using it: its row leads, on the day of its last navigation.
        assertEquals(listOf("https://c.test/", "https://b.test/", "https://a.test/"), items.map { it.url })
        assertTrue(items.first() is RecentItem.OpenTab)
        assertEquals(now, items.first().time)
    }

    @Test
    fun aHiddenTabLoadingAPageIsNotInUse() {
        unusedTabs = UnusedTabs.CLOSE
        ready()
        browser.openUrl("https://hidden.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://hidden.test/")
        browser.openUrl("https://focused.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://focused.test/")
        now += 8 * DAY

        // A script navigates the hidden tab: that is not the user using it.
        commit(1, 11, "https://hidden.test/next", index = 1, length = 2)
        browser.runMaintenance(); idle()
        assertEquals(1, state().openTabCount)
        assertEquals("https://focused.test/", state().activeTab?.url)
    }

    @Test
    fun aPageLeftAfterDaysOfUseCountsItsRetentionFromThen() {
        ready()
        browser.openUrl("https://long-read.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://long-read.test/")
        now += 6 * DAY
        commit(1, 11, "https://next.test/", index = 1, length = 2)
        now += 2 * DAY

        browser.runMaintenance(); idle()
        // It was in use until the tab left it six days in: retention counts from then, not from loading.
        val visit = recent().filterIsInstance<RecentItem.Visit>().single()
        assertEquals("https://long-read.test/", visit.url)
        assertEquals(START + 6 * DAY - 1, visit.time)
    }

    @Test
    fun aPageLeftForANonWebDocumentCountsItsRetentionFromThen() {
        ready()
        browser.openUrl("https://long-read.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://long-read.test/")
        now += 6 * DAY
        commit(1, 11, "about:blank", index = 1, length = 2)
        now += 2 * DAY

        browser.runMaintenance(); idle()
        assertEquals(listOf("https://long-read.test/"), recent().filterIsInstance<RecentItem.Visit>().map { it.url })
    }

    @Test
    fun theTextSizeReachesTheEngineBeforeTheFirstViewAndOnEveryChange() {
        textSize = TextSize.PERCENT_125
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        browser.applyTextSize(); idle()
        // Nothing to zoom before the engine runs; readiness applies the setting.
        assertTrue(engine.pageZooms.isEmpty())

        ready()
        // Before the first view, so its first page lays out at the chosen size.
        assertEquals(listOf(1.25f to 0), engine.pageZooms)
        assertEquals(1, engine.created.size)

        textSize = TextSize.PERCENT_80
        browser.applyTextSize(); idle()
        assertEquals(listOf(1.25f to 0, 0.8f to 1), engine.pageZooms)
    }

    @Test
    fun lightPagesAreDarkenedOnlyWhilePagesAreDarkAndBeforeTheFirstView() {
        browser.setAppearance(Appearance.DARK)
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        // Nothing to tell an engine that is not running yet.
        assertTrue(engine.lightPages.isEmpty())

        ready()
        // Before the restored tab gets its view, so its first page is painted dark.
        assertEquals(listOf(LightPages.DARKENED to 0), engine.lightPages)
        assertEquals(1, engine.created.size)

        // A light theme shows pages as designed, and dark darkens them again.
        browser.setAppearance(Appearance.LIGHT); idle()
        browser.setAppearance(Appearance.DARK); idle()
        assertEquals(
            listOf(LightPages.DARKENED to 0, LightPages.AS_AUTHORED to 1, LightPages.DARKENED to 1),
            engine.lightPages,
        )

        // Turning the setting off shows them as designed while dark; repeats send nothing.
        lightPagesInDark = LightPagesInDark.KEEP
        browser.applyLightPagesInDark(); idle()
        browser.applyLightPagesInDark(); idle()
        browser.setAppearance(Appearance.LIGHT); idle()
        assertEquals(LightPages.AS_AUTHORED to 1, engine.lightPages.last())
        assertEquals(4, engine.lightPages.size)
    }

    @Test
    fun theLightPageChoiceIsSentAgainToARestartedEngine() {
        browser.setAppearance(Appearance.DARK)
        ready()
        ready()
        assertEquals(listOf(LightPages.DARKENED to 0, LightPages.DARKENED to 0), engine.lightPages)
    }

    @Test
    fun aLightThemeKeepsPagesAsDesignedWhateverTheSetting() {
        ready()
        browser.applyLightPagesInDark(); idle()
        assertEquals(listOf(LightPages.AS_AUTHORED to 0), engine.lightPages)
    }

    @Test
    fun unusedTabsCloseOnlyWhenChosenAndNeverTheFocusedOne() {
        ready()
        browser.openUrl("https://old.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://old.test/")
        browser.openUrl("https://focused.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://focused.test/")
        now += 8 * DAY

        browser.runMaintenance(); idle()
        assertEquals(2, state().openTabCount)

        unusedTabs = UnusedTabs.CLOSE
        browser.runMaintenance(); idle()
        assertEquals(1, state().openTabCount)
        assertEquals("https://focused.test/", state().activeTab?.url)
        assertTrue(1L in engine.closed)
        // Its page was last used as long ago: it leaves history too.
        assertTrue(recent().none { it.url == "https://old.test/" })
        assertNull(state().notice)
    }

    @Test
    fun aTabInUseForDaysIsNotUnusedWhenTheUserSwitchesAway() {
        unusedTabs = UnusedTabs.CLOSE
        ready()
        browser.openUrl("https://long-read.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://long-read.test/")
        now += 8 * DAY
        browser.openUrl("https://next.test/", Placement.NEW_TAB); idle()

        browser.runMaintenance(); idle()
        assertEquals(2, state().openTabCount)
    }

    @Test
    fun backFromAnotherAppsLinkLeavesItsPageInHistoryOnly() {
        ready()
        browser.openUrl("https://mine.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://mine.test/")
        val mine = state().activeTab!!.id

        browser.openFromOtherApp("https://link.test/"); idle()
        commit(2, 20, "https://link.test/")
        val linked = state().activeTab!!
        assertTrue(linked.openedByOtherApp)

        browser.returnToOtherApp(linked.id); idle()
        assertEquals(mine, state().activeTab?.id)
        assertEquals(1, state().openTabCount)
        // No Undo: the user left for the other app.
        assertNull(state().notice)
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://link.test/" })
    }

    @Test
    fun anotherAppsLinkBecomesAnOrdinaryTabOnceTheUserSwitchesTabs() {
        ready()
        browser.openUrl("https://mine.test/", Placement.NEW_TAB); idle()
        val mine = state().activeTab!!.id
        browser.openFromOtherApp("https://link.test/"); idle()
        val linked = state().activeTab!!.id

        browser.selectTab(mine); idle()
        browser.selectTab(linked); idle()
        assertFalse(state().activeTab!!.openedByOtherApp)
        browser.returnToOtherApp(linked); idle()
        assertEquals(2, state().openTabCount)
    }

    @Test
    fun forgettingASiteMatchesHostsByLabelAndKeepsOpenTabs() {
        ready()
        browser.openUrl("https://example.com/1", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.com/1")
        commit(1, 11, "https://www.example.com/2")
        commit(1, 12, "https://badexample.com/3")
        commit(1, 13, "https://example.com/4")

        browser.forgetSite("example.com", includeSubdomains = true); idle()
        val urls = recent().map { it.url }
        assertTrue("https://badexample.com/3" in urls)
        assertTrue("https://www.example.com/2" !in urls && "https://example.com/1" !in urls)
        // The open tab still shows its page.
        assertEquals("https://example.com/4", state().activeTab?.url)
    }

    /**
     * Forget site and the new-tab page share one site meaning: "www." is only a spelling of its
     * bare site (the recorded #42 gap), never another site. Other subdomains stay unless asked.
     */
    @Test
    fun forgettingASiteCoversBothWwwSpellingsButNotOtherSubdomains() {
        ready()
        browser.openUrl("https://example.com/1", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.com/1")
        commit(1, 11, "https://www.example.com/2")
        commit(1, 12, "https://sub.example.com/3")
        commit(1, 13, "https://www.sub.example.com/4")
        commit(1, 14, "https://other.test/5")

        browser.forgetSite("example.com", includeSubdomains = false); idle()

        val urls = recent().map { it.url }
        assertTrue("https://example.com/1" !in urls && "https://www.example.com/2" !in urls)
        assertTrue("https://sub.example.com/3" in urls)
        assertTrue("https://www.sub.example.com/4" in urls)
        assertTrue("https://other.test/5" in urls)
    }

    /** Asked by the "www." spelling, the same site is forgotten: the bare spelling goes too. */
    @Test
    fun forgettingAWwwSpellingCoversTheBareSiteToo() {
        ready()
        browser.openUrl("https://example.com/1", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.com/1")
        commit(1, 11, "https://www.example.com/2")
        commit(1, 12, "https://sub.example.com/3")

        browser.forgetSite("www.example.com", includeSubdomains = false); idle()

        val urls = recent().map { it.url }
        assertTrue("https://example.com/1" !in urls && "https://www.example.com/2" !in urls)
        assertTrue("https://sub.example.com/3" in urls)
    }

    /** A forgotten site loses its new-tab pins of either spelling; other subdomains keep theirs. */
    @Test
    fun forgettingASiteRemovesItsHomePins() {
        ready()
        runBlocking {
            val dao = database.homeLinks()
            dao.insertPin(HomePinEntity("p1", "https://example.com/a", "example.com", "A", 0))
            dao.insertPin(HomePinEntity("p2", "https://www.example.com/b", "example.com", "B", 1))
            dao.insertPin(HomePinEntity("p3", "https://sub.example.com/c", "sub.example.com", "C", 2))
            dao.insertPin(HomePinEntity("p4", "https://other.test/d", "other.test", "D", 3))
        }

        browser.forgetSite("www.example.com", includeSubdomains = false); idle()

        var pins = runBlocking { database.homeLinks().observePins().first() }
        assertEquals(listOf("p3", "p4"), pins.map { it.id })
        assertEquals(listOf(0, 1), pins.map { it.position })

        browser.forgetSite("sub.example.com", includeSubdomains = false); idle()
        pins = runBlocking { database.homeLinks().observePins().first() }
        assertEquals(listOf("p4"), pins.map { it.id })
    }

    @Test
    fun aForgottenSitesCurrentPageDoesNotReturnAfterNavigation() {
        ready()
        browser.openUrl("https://example.com/4", Placement.NEW_TAB)
        idle()
        commit(1, 10, "https://example.com/4")
        browser.forgetSite("example.com", includeSubdomains = false)
        idle()
        assertEquals("https://example.com/4", state().activeTab?.url)

        browser.openUrl("https://other.test/", Placement.CURRENT_TAB)
        idle()
        commit(1, 11, "https://other.test/")

        val items = recent()
        assertEquals("https://other.test/", items.filterIsInstance<RecentItem.OpenTab>().single().url)
        assertFalse(items.map { it.url }.contains("https://example.com/4"))
    }

    @Test
    fun aForgottenSitesCurrentPageDoesNotReturnWhenItsTabCloses() {
        ready()
        browser.openUrl("https://sub.example.com/4", Placement.NEW_TAB)
        idle()
        commit(1, 10, "https://sub.example.com/4")
        val tabId = state().activeTab!!.id
        browser.forgetSite("example.com", includeSubdomains = true)
        idle()

        browser.closeTab(tabId)
        idle()

        assertFalse(recent().map { it.url }.contains("https://sub.example.com/4"))
    }

    @Test
    fun aForgottenPageKeepsItsTitleWhileItStaysOpen() {
        ready()
        browser.openUrl("https://example.com/4", Placement.NEW_TAB)
        idle()
        commit(1, 10, "https://example.com/4")
        title(1, 10, "Four")
        browser.forgetSite("example.com", includeSubdomains = false)
        idle()

        commit(1, 10, "https://example.com/4", HistoryKind.LIST_UPDATED)
        assertEquals("Four", state().activeTab?.title)

        commit(1, 10, "https://example.com/4#notes", HistoryKind.SAME_DOCUMENT)
        assertEquals("Four", state().activeTab?.title)

        // Moving within the forgotten page recorded nothing that leaving it could bring back.
        browser.openUrl("https://other.test/", Placement.CURRENT_TAB); idle()
        commit(1, 11, "https://other.test/")
        assertTrue(recent().none { it is RecentItem.Visit && it.url.orEmpty().startsWith("https://example.com/") })
    }

    /** The triage's condition for #41: a new renderer loading the forgotten page records nothing. */
    @Test
    fun aForgottenPageStaysForgottenWhenItsRendererIsRecreated() {
        ready()
        browser.openUrl("https://example.com/4", Placement.NEW_TAB); idle()
        commit(1, 10, "https://example.com/4")
        val forgottenTab = state().activeTab!!.id
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        browser.forgetSite("example.com", includeSubdomains = false); idle()

        // Android trims memory: the hidden tab loses its renderer, and returning recreates it.
        browser.releaseHiddenViews(); idle()
        assertTrue(1L in engine.closed)
        browser.selectTab(forgottenTab); idle()
        val recreated = engine.created.last().first
        commit(recreated, 30, "https://example.com/4")
        // Reloading it is loading it again too.
        commit(recreated, 31, "https://example.com/4")

        // Leaving it finds no visit to put back in Recent.
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        commit(recreated, 32, "https://c.test/")
        assertTrue(recent().none { it.url == "https://example.com/4" })
        assertTrue(recent().any { it is RecentItem.OpenTab && it.url == "https://c.test/" })
    }

    @Test
    fun aRestartDoesNotBringAForgottenPageBack() {
        ready()
        browser.openUrl("https://example.com/4", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.com/4")
        title(1, 10, "Four")
        browser.forgetSite("example.com", includeSubdomains = false); idle()

        // Process death: the restored tab loads its page in a new renderer.
        browser = newCoordinator()
        ready()
        commit(engine.created.single().first, 10, "https://example.com/4")
        assertEquals("Four", state().activeTab?.title)

        // A link to another page of the site is a new page: that one is recorded.
        commit(engine.created.single().first, 11, "https://example.com/5")
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        commit(engine.created.single().first, 12, "https://c.test/")
        val urls = recent().map { it.url }
        assertFalse("https://example.com/4" in urls)
        assertTrue("https://example.com/5" in urls)
    }

    /** The forgotten flag waits for another page to commit, not for that page to be the first. */
    @Test
    fun anAddressTypedBeforeARestoredForgottenPageCommitsIsRecorded() {
        ready()
        browser.openUrl("https://example.com/4", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.com/4")
        browser.forgetSite("example.com", includeSubdomains = false); idle()

        // After a restart the restored page is slow; the user types another address first.
        browser = newCoordinator()
        ready()
        val view = engine.created.single().first
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        commit(view, 11, "https://c.test/")
        browser.openUrl("https://d.test/", Placement.CURRENT_TAB); idle()
        commit(view, 12, "https://d.test/")

        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://c.test/" })
    }

    @Test
    fun aRestoredForgottenPageCommittingBeforeTheTypedOneStaysForgotten() {
        ready()
        browser.openUrl("https://example.com/4", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.com/4")
        browser.forgetSite("example.com", includeSubdomains = false); idle()

        browser = newCoordinator()
        ready()
        val view = engine.created.single().first
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        // The restored page was faster after all; then the typed one replaces it.
        commit(view, 11, "https://example.com/4")
        commit(view, 12, "https://c.test/")
        browser.openUrl("https://d.test/", Placement.CURRENT_TAB); idle()
        commit(view, 13, "https://d.test/")

        val urls = recent().filterIsInstance<RecentItem.Visit>().map { it.url }
        assertFalse("https://example.com/4" in urls)
        assertTrue("https://c.test/" in urls)
    }

    @Test
    fun aRefusedTypedAddressDoesNotUnforgetARestoredPage() {
        ready()
        browser.openUrl("https://example.com/4", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.com/4")
        browser.forgetSite("example.com", includeSubdomains = false); idle()

        browser = newCoordinator()
        ready()
        val view = engine.created.single().first
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        engine.emit(EngineEvent.EngineError("not a URL Servo loads", view, engine.navigated.last().second)); idle()
        // The restored forgotten page lands on its sign-in page.
        commit(view, 11, "https://example.com/login")
        browser.openUrl("https://d.test/", Placement.CURRENT_TAB); idle()
        commit(view, 12, "https://d.test/")

        assertTrue(recent().none { it is RecentItem.Visit && it.url == "https://example.com/login" })
    }

    /**
     * A tab can hold a page of the site without a visit: one opened in the background that has not
     * loaded yet. Forgetting the site covers it like the page an open tab shows.
     */
    @Test
    fun forgettingASiteCoversATabThatHasNotLoadedItsPageYet() {
        val sink = RecordingSink()
        browser = newCoordinator(capture = sink, captureTiming = CaptureTiming(settleMs = 100, fallbackMs = 100, debounceMs = 100))
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.openUrl("https://www.example.com/pending", Placement.BACKGROUND_TAB); idle()
        val pending = runBlocking { database.browser().openTabs() }.single { it.url == "https://www.example.com/pending" }

        browser.forgetSite("example.com", includeSubdomains = false); idle()

        // The tab stays open on its address and loads it when the user returns to it.
        browser.selectTab(pending.id); idle()
        val view = engine.created.last().first
        assertEquals("https://www.example.com/pending", engine.created.last().second)
        commit(view, 20, "https://www.example.com/pending")
        loaded(view, 20)
        runBlocking { delay(400) }; idle()

        // Leaving it finds no visit to put back in Recent, and its text was not sent.
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        commit(view, 21, "https://c.test/")
        loaded(view, 21)
        // The next page is captured, so capture was running meanwhile.
        runBlocking {
            withTimeout(TEST_WAIT_MS) {
                while (true) {
                    browser.awaitIdle()
                    if ("https://c.test/" in sink.requests) break
                    delay(20)
                }
            }
        }
        assertFalse("https://www.example.com/pending" in sink.requests)
        assertTrue(recent().none { it.url == "https://www.example.com/pending" })
    }

    /** Retention or an earlier forget can remove the visit of a page a tab still shows. */
    @Test
    fun forgettingASiteCoversAnOpenPageWhoseVisitIsAlreadyGone() {
        ready()
        browser.openUrl("https://example.com/4", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.com/4")
        val shown = runBlocking { database.browser().openTabs() }.single()
        runBlocking { database.browser().deleteVisit(shown.currentVisitId!!) }

        browser.forgetSite("example.com", includeSubdomains = false); idle()
        val tab = runBlocking { database.browser().openTabs() }.single()
        assertTrue(tab.pageForgotten)
        assertNull(tab.currentVisitId)

        // Reloading it is loading it again; leaving it finds no visit to put back in Recent.
        commit(1, 11, "https://example.com/4")
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        commit(1, 12, "https://c.test/")
        assertTrue(recent().none { it.url == "https://example.com/4" })
    }

    /** The unloaded tab is matched like history: by site, its www spelling and, when asked, subdomains. */
    @Test
    fun forgettingASiteMarksOnlyThatSitesUnloadedTabs() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        listOf("https://www.example.com/1", "https://sub.example.com/2", "https://badexample.com/3", "data:text/html,example.com")
            .forEach { browser.openUrl(it, Placement.BACKGROUND_TAB); idle() }
        fun forgotten() = runBlocking { database.browser().openTabs() }.filter { it.pageForgotten }.map { it.url }.toSet()

        browser.forgetSite("example.com", includeSubdomains = false); idle()
        assertEquals(setOf("https://www.example.com/1"), forgotten())

        browser.forgetSite("example.com", includeSubdomains = true); idle()
        assertEquals(setOf("https://www.example.com/1", "https://sub.example.com/2"), forgotten())
    }

    @Test
    fun aRestartRestoresOpenTabsAndRecreatesOnlyTheFocusedView() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        val active = state().activeTab!!.id

        // Process death: a new coordinator and engine over the same database.
        browser = newCoordinator()
        idle()
        assertEquals(active, state().activeTab?.id)
        assertEquals(2, state().openTabCount)
        ready()
        assertEquals(listOf(1L to "https://b.test/"), engine.created)
    }

    @Test
    fun theSessionIsRestoringUntilStartPublishesTheStoredTabs() {
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        val active = state().activeTab!!.id

        // Process death: the new coordinator's restore (maintenance, then publish) waits at the gate.
        val gate = CountDownLatch(1)
        engine = FakeEngine()
        browser = BrowserCoordinator(database, engine, scope, clock = { now }, newId = { "id${ids++}" }, unusedTabs = {
            gate.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            UnusedTabs.KEEP
        })
        assertEquals(SessionState.RESTORING, state().session)
        browser.start()
        assertEquals(SessionState.RESTORING, state().session)
        assertNull(state().activeTab)

        gate.countDown()
        idle()
        assertEquals(SessionState.RESTORED, state().session)
        assertEquals(active, state().activeTab?.id)
    }

    @Test
    fun aFailedRestoreStillEndsRestoring() {
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB)
        idle()
        browser = BrowserCoordinator(database, FakeEngine(), scope, unusedTabs = { error("settings unreadable") })
        browser.start()
        idle()

        // The screen must not stay blank: the state shows what there is, with the problem.
        assertEquals(SessionState.RESTORED, state().session)
        assertEquals("https://a.test/", state().activeTab?.url)
        // The user did nothing yet: the notice is about the tabs, not "the last action".
        assertEquals(Notice.Problem("Your open tabs could not be fully restored."), state().notice)
    }

    @Test
    fun startingTwiceStartsTheEngineAndConsumerOnce() {
        val counting = FakeEngine()
        val twice = BrowserCoordinator(database, counting, scope, clock = { now }, newId = { "id${ids++}" })
        twice.start()
        twice.start()
        assertEquals(1, counting.startCount)

        // The ignored second start leaves a working browser.
        counting.emit(EngineEvent.EngineReady(720, 1280, FakeEngine.USER_AGENT))
        runBlocking { twice.awaitIdle() }
        twice.openUrl("https://a.test/", Placement.CURRENT_TAB)
        runBlocking { twice.awaitIdle() }
        assertEquals("https://a.test/", twice.browserState.value.activeTab?.url)
    }

    @Test
    fun concurrentStartsStartTheEngineOnce() {
        val counting = FakeEngine()
        val coordinator = BrowserCoordinator(database, counting, scope, clock = { now }, newId = { "id${ids++}" })
        val gate = CountDownLatch(1)
        val callers = (1..4).map {
            Thread {
                gate.await()
                coordinator.start()
            }
        }
        callers.forEach(Thread::start)
        gate.countDown()
        callers.forEach { it.join(TEST_WAIT_MS) }
        assertEquals(1, counting.startCount)
    }

    @Test
    fun anErrorInMaintenanceStillPublishesTheStoredTabs() {
        runBlocking {
            database.browser().insertTab(TabEntity("tab1", TabState.OPEN, null, "https://a.test/", "A", START, START, null))
            database.browser().setSession(SessionEntity(activeTabId = "tab1"))
        }
        val failing = BrowserCoordinator(
            database, FakeEngine(), scope, clock = { now }, newId = { "id${ids++}" },
            unusedTabs = { throw AssertionError("boom") },
        ).also { it.start() }
        // Bounded: an Error that kills the consumer leaves awaitIdle unanswered.
        val answered = runBlocking { withTimeoutOrNull(TEST_WAIT_MS) { failing.awaitIdle() } }
        assertNotNull("the stored tabs must be published even when maintenance fails with an Error", answered)

        assertEquals("tab1", failing.browserState.value.activeTab?.id)
        assertTrue(failing.browserState.value.notice is Notice.Problem)
    }

    @Test
    fun aThrowingJobDoesNotKillTheConsumer() {
        val base = FakeEngine()
        val failing = object : EnginePort by base {
            var fail = true
            override fun createView(tab: Long, url: String) {
                if (fail) {
                    fail = false
                    throw AssertionError("boom")
                }
                base.createView(tab, url)
            }
        }
        val resilient = BrowserCoordinator(database, failing, scope, clock = { now }, newId = { "id${ids++}" })
            .also { it.start() }
        base.emit(EngineEvent.EngineReady(720, 1280, FakeEngine.USER_AGENT))
        runBlocking { resilient.awaitIdle() }

        resilient.openUrl("https://a.test/", Placement.CURRENT_TAB)
        val first = runBlocking { withTimeoutOrNull(TEST_WAIT_MS) { resilient.awaitIdle() } }
        assertNotNull("the consumer must survive an Error in one job", first)
        // The failed command is reported; the consumer goes on.
        assertTrue(resilient.browserState.value.notice is Notice.Problem)

        resilient.newTab()
        runBlocking { withTimeoutOrNull(TEST_WAIT_MS) { resilient.awaitIdle() } }
        assertEquals(2, resilient.browserState.value.openTabCount)
    }

    @Test
    fun aCommandFailingWithAnErrorDoesNotStopTheWorkQueue() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")

        engine.forwardFailure = OutOfMemoryError("simulated")
        browser.goForward()
        // Bounded: a consumer killed by the Error would never answer again.
        val answered = runBlocking { withTimeoutOrNull(TEST_WAIT_MS) { browser.awaitIdle() } }
        assertNotNull("the work queue must survive an Error in one job", answered)

        // The failing step is reported, and the queue keeps moving.
        assertTrue(state().notice is Notice.Problem)
        browser.openUrl("https://after.test/", Placement.CURRENT_TAB); idle()
        commit(1, 20, "https://after.test/")
        assertEquals("https://after.test/", state().activeTab?.url)
    }

    @Test
    fun aCancelledDependencyDoesNotStopTheWorkQueue() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        engine.forwardFailure = CancellationException("synthetic cancelled dependency")
        browser.goForward()
        val answered = runBlocking { withTimeoutOrNull(TEST_WAIT_MS) { browser.awaitIdle() } }
        assertNotNull("Cancelling a dependency must not cancel the consumer", answered)
        assertTrue(state().notice is Notice.Problem)

        browser.openUrl("https://after.test/", Placement.CURRENT_TAB); idle()
        commit(1, 20, "https://after.test/")
        assertEquals("https://after.test/", state().activeTab?.url)
    }

    @Test
    fun aCancelledDependencyDuringMaintenanceStillPublishesStoredTabs() {
        runBlocking {
            database.browser().insertTab(TabEntity("tab1", TabState.OPEN, null, "https://a.test/", "A", START, START, null))
            database.browser().setSession(SessionEntity(activeTabId = "tab1"))
        }
        val failing = BrowserCoordinator(
            database, FakeEngine(), scope, clock = { now },
            unusedTabs = { throw CancellationException("synthetic cancelled dependency") },
        ).also { it.start() }
        val answered = runBlocking { withTimeoutOrNull(TEST_WAIT_MS) { failing.awaitIdle() } }
        assertNotNull("A cancelled dependency must not strand restoration", answered)
        assertEquals("tab1", failing.browserState.value.activeTab?.id)
        assertTrue(failing.browserState.value.notice is Notice.Problem)
    }

    @Test
    fun workQueueFailuresDoNotLogTheirMessageOrCause() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        ShadowLog.clear()
        engine.forwardFailure = AssertionError("synthetic page text", IllegalArgumentException("synthetic credential"))
        browser.goForward(); idle()

        val record = ShadowLog.getLogs().single { it.msg.startsWith("browser state update failed") }
        assertNull("A throwable can carry private messages and causes", record.throwable)
        assertTrue(record.msg.contains(AssertionError::class.java.name))
        assertFalse(record.msg.contains("synthetic"))
    }

    @Test
    fun restoreFailuresDoNotLogTheirMessageOrCause() {
        ShadowLog.clear()
        val failing = BrowserCoordinator(
            database, FakeEngine(), scope, clock = { now },
            unusedTabs = { throw AssertionError("synthetic page text", IllegalArgumentException("synthetic credential")) },
        ).also { it.start() }
        runBlocking { failing.awaitIdle() }

        val record = ShadowLog.getLogs().single { it.msg.startsWith("restoring the session failed") }
        assertNull("A throwable can carry private messages and causes", record.throwable)
        assertTrue(record.msg.contains(AssertionError::class.java.name))
        assertFalse(record.msg.contains("synthetic"))
    }

    @Test
    fun rendererCrashesDoNotLogTheNativeReason() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        ShadowLog.clear()
        engine.emit(EngineEvent.Crashed(engine.view(1), "synthetic page text")); idle()

        val record = ShadowLog.getLogs().single { it.msg.startsWith("renderer crashed") }
        assertFalse(record.msg.contains("synthetic"))
        assertNull(record.throwable)
    }

    @Test
    fun aCrashedViewIsReplacedOnReloadAndItsLateEventsAreIgnored() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        engine.emit(EngineEvent.Crashed(engine.view(1), "test"))
        idle()
        assertTrue(state().activeTab!!.crashed)

        browser.reload(); idle()
        assertEquals(listOf(1L), engine.closed)
        assertEquals(2L to "https://a.test/", engine.created.last())
        commit(1, 11, "https://ghost.test/")
        assertEquals("https://a.test/", state().activeTab?.url)
    }

    @Test
    fun aCrashHidesTheCrashedViewsKeyboard() {
        keyboardOnFirstPage()
        engine.emit(EngineEvent.Crashed(engine.view(1), "test")); idle()
        assertEquals(KeyboardRequest.Hide, state().keyboard)
    }

    @Test
    fun aCrashLeavesAnotherTabsFindAlone() {
        ready()
        // Two tabs at the same address: a crash in one must not touch the other's pending work.
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://a.test/")
        val firstTab = recent().filterIsInstance<RecentItem.OpenTab>().first { it.url == "https://a.test/" && it.tabId != state().activeTab!!.id }.tabId
        browser.selectTab(firstTab); idle()
        browser.openFind(); idle()
        browser.find("needle", FindStep.NEXT); idle()
        val finds = engine.finds.size

        engine.emit(EngineEvent.Crashed(engine.view(2), "test")); idle()
        assertNotNull(state().find)
        browser.find("other", FindStep.NEXT); idle()
        assertEquals(finds + 1, engine.finds.size)
    }

    @Test
    fun aStaleCrashForAReplacedGenerationDropsNothing() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.openFind(); idle()
        browser.find("needle", FindStep.NEXT); idle()
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "search", showKeyboard = true)); idle()
        browser.keyboardHandled(state().keyboard!!)
        val finds = engine.finds.size

        // A crash carrying a generation this view never had is stale: nothing is dropped.
        engine.emit(EngineEvent.Crashed(ViewRef(1, -1), "stale")); idle()
        assertNotNull(state().find)
        assertNull(state().keyboard)
        browser.find("other", FindStep.NEXT); idle()
        assertEquals(finds + 1, engine.finds.size)
    }

    @Test
    fun theHomeScreenShowsNoPageUnderIt() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.newTab(); idle()
        assertTrue(state().activeTab!!.isHome)
        assertEquals(NONE, engine.selected.last())

        // Back to the page: its view is selected again, not recreated.
        val pageTab = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://a.test/" }.tabId
        browser.selectTab(pageTab); idle()
        assertEquals(1L, engine.selected.last())
        assertEquals(1, engine.created.size)
    }

    @Test
    fun windowsOpenedByAPageBecomeFocusedTabsAndClosedOpenersAreRefused() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val opener = state().activeTab!!.id

        engine.openWindow(opener = 1, tab = PAGE_TAB); idle()
        val popup = state().activeTab!!
        assertNotEquals(opener, popup.id)
        assertTrue(!popup.isHome)
        assertEquals(PAGE_TAB, engine.selected.last())
        commit(PAGE_TAB, 50, "https://popup.test/")
        assertEquals("https://popup.test/", state().activeTab?.url)
        assertEquals(2, state().openTabCount)

        browser.closeTab(opener); idle()
        engine.openWindow(opener = 1, tab = PAGE_TAB + 1); idle()
        assertTrue(PAGE_TAB + 1 in engine.closed)
        assertEquals(1, state().openTabCount)
    }

    @Test
    fun backOnAPageOpenedWindowClosesItAndReturnsToItsOpener() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val opener = state().activeTab!!.id
        engine.openWindow(opener = 1, tab = PAGE_TAB); idle()
        commit(PAGE_TAB, 50, "https://popup.test/")
        val popup = state().activeTab!!
        assertTrue(popup.returnsToOpener)

        browser.returnToOpener(popup.id); idle()
        assertEquals(opener, state().activeTab?.id)
        assertFalse(state().activeTab!!.returnsToOpener)
        assertEquals(1, state().openTabCount)
        assertEquals(1L, engine.selected.last())
        // No Undo: Back is not a close the user might regret; the page stays in history.
        assertNull(state().notice)
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://popup.test/" })
    }

    @Test
    fun aLinkOpenedInANewTabFromThePageReturnsToItsOpenerEvenAfterNavigating() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val opener = state().activeTab!!.id

        browser.openUrlFromTab("https://b.test/", opener); idle()
        commit(2, 20, "https://b.test/")
        assertTrue(state().activeTab!!.returnsToOpener)
        // Its own history goes first (the UI checks canGoBack); the way back to the opener stays.
        commit(2, 21, "https://b.test/next", index = 1, length = 2)
        assertTrue(state().activeTab!!.canGoBack)
        assertTrue(state().activeTab!!.returnsToOpener)

        browser.returnToOpener(state().activeTab!!.id); idle()
        assertEquals(opener, state().activeTab?.id)
        assertEquals(1, state().openTabCount)
    }

    @Test
    fun lookingAtAnEarlierTabOfAChainKeepsTheWholeWayBack() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val first = state().activeTab!!.id
        engine.openWindow(opener = 1, tab = PAGE_TAB); idle()
        commit(PAGE_TAB, 50, "https://b.test/")
        val second = state().activeTab!!.id
        engine.openWindow(opener = PAGE_TAB, tab = PAGE_TAB + 1); idle()
        commit(PAGE_TAB + 1, 60, "https://c.test/")
        val third = state().activeTab!!.id

        // A, which opened B, which opened C: looking at A is inside that chain.
        browser.selectTab(first); idle()
        browser.selectTab(third); idle()
        assertTrue(state().activeTab!!.returnsToOpener)
        browser.returnToOpener(third); idle()
        assertEquals(second, state().activeTab?.id)
        assertTrue(state().activeTab!!.returnsToOpener)
    }

    @Test
    fun focusingAThirdTabEndsTheWayBackToTheOpener() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val opener = state().activeTab!!.id
        browser.openUrl("https://other.test/", Placement.NEW_TAB); idle()
        val other = state().activeTab!!.id
        browser.selectTab(opener); idle()
        engine.openWindow(opener = 1, tab = PAGE_TAB); idle()
        val popup = state().activeTab!!.id

        // Looking at the opener and coming back keeps the pair.
        browser.selectTab(opener); idle()
        browser.selectTab(popup); idle()
        assertTrue(state().activeTab!!.returnsToOpener)

        browser.selectTab(other); idle()
        browser.selectTab(popup); idle()
        assertFalse(state().activeTab!!.returnsToOpener)
        browser.returnToOpener(popup); idle()
        assertEquals(popup, state().activeTab?.id)
        assertEquals(3, state().openTabCount)
    }

    @Test
    fun aPageOpenedWindowWhoseOpenerClosedStaysOpenOnBack() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val opener = state().activeTab!!.id
        engine.openWindow(opener = 1, tab = PAGE_TAB); idle()
        val popup = state().activeTab!!.id

        browser.closeTab(opener); idle()
        assertFalse(state().activeTab!!.returnsToOpener)
        browser.returnToOpener(popup); idle()
        assertEquals(popup, state().activeTab?.id)
        assertEquals(1, state().openTabCount)
    }

    @Test
    fun aChainOfPageOpenedWindowsUnwindsOneBackAtATime() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val first = state().activeTab!!.id
        engine.openWindow(opener = 1, tab = PAGE_TAB); idle()
        commit(PAGE_TAB, 50, "https://b.test/")
        val second = state().activeTab!!.id
        engine.openWindow(opener = PAGE_TAB, tab = PAGE_TAB + 1); idle()
        commit(PAGE_TAB + 1, 60, "https://c.test/")

        browser.returnToOpener(state().activeTab!!.id); idle()
        assertEquals(second, state().activeTab?.id)
        assertTrue(state().activeTab!!.returnsToOpener)
        browser.returnToOpener(second); idle()
        assertEquals(first, state().activeTab?.id)
        assertEquals(1, state().openTabCount)
    }

    @Test
    fun profileIsPersistedOnlyOnceTheEngineRuns() {
        browser.persistProfile(); idle()
        assertEquals(0, engine.persisted)
        ready()
        browser.persistProfile(); idle()
        assertEquals(1, engine.persisted)
    }

    @Test
    fun hiddenRenderersBeyondTheLimitAreReleasedAndRecreatedOnSelection() {
        ready()
        val urls = (1..8).map { "https://t$it.test/" }
        urls.forEachIndexed { index, url ->
            now += 1_000
            browser.openUrl(url, if (index == 0) Placement.CURRENT_TAB else Placement.NEW_TAB); idle()
            commit((index + 1).toLong(), 10L + index, url)
        }
        // Six renderers stay: the two least recently focused tabs released theirs.
        assertEquals(listOf(1L, 2L), engine.closed)
        assertEquals(8, state().openTabCount)

        val first = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == urls.first() }.tabId
        browser.selectTab(first); idle()
        assertEquals(9L to urls.first(), engine.created.last())
        assertEquals(9L, engine.selected.last())
    }

    @Test
    fun memoryPressureKeepsOnlyTheFocusedRenderer() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        browser.releaseHiddenViews(); idle()
        assertEquals(listOf(1L), engine.closed)
        assertEquals("https://b.test/", state().activeTab?.url)
    }

    @Test
    fun aLogicallyClosedViewCanBeReleasedAfterItsFirstCloseFails() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val firstTab = state().activeTab!!.id
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")

        engine.closeFailure = IllegalStateException("synthetic close failure")
        browser.closeTab(firstTab); idle()
        assertEquals(TabState.CLOSED, runBlocking { database.browser().tab(firstTab) }!!.state)
        assertTrue(engine.closed.isEmpty())

        browser.releaseHiddenViews(); idle()
        assertEquals(listOf(1L), engine.closed)
        assertEquals("https://b.test/", state().activeTab?.url)
    }

    @Test
    fun aPageOpenedWindowWithoutAnAddressKeepsItsRenderer() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")

        // A window a page opened has a renderer before its first commit, so its tab has no
        // recovery address yet: releasing it would leave nothing to restore.
        engine.openWindow(opener = 1, tab = PAGE_TAB); idle()
        browser.releaseHiddenViews(); idle()
        assertEquals(listOf(1L), engine.closed)
        assertTrue(PAGE_TAB !in engine.closed)
    }

    @Test
    fun newTabReusesAnUnusedBlankTab() {
        ready()
        browser.newTab(); idle()
        browser.newTab(); idle()
        assertEquals(1, state().openTabCount)
        assertTrue(state().activeTab!!.isHome)
        assertEquals(TabState.OPEN, runBlocking { database.browser().openTabs() }.single().state)
    }

    @Test
    fun aRefusedAddressReturnsTheTabToHomeWithANotice() {
        ready()
        engine.refusedUrls += "not an address"
        browser.openUrl("not an address", Placement.CURRENT_TAB); idle()
        idle() // the refusal event is queued from inside the work queue
        assertTrue(state().activeTab!!.isHome)
        assertEquals(Notice.AddressNotOpened, state().notice)
        assertEquals(NONE, engine.selected.last())
    }

    /** The engine cancelled a load on [document]: [url] null is media without a reportable address. */
    private fun media(native: Long, document: Long, url: String?, kind: MediaKind = MediaKind.VIDEO, referrer: String? = null) {
        engine.emit(EngineEvent.MediaBlocked(engine.view(native), document, kind, url, referrer))
        idle()
    }

    /** Clears the notice as the UI does once it showed it. */
    private fun shown(notice: Notice?) {
        notice?.let(browser::noticeShown)
    }

    private fun mediaNames() = state().activeTab!!.media.map { it.name }

    /** The engine says the user tapped a media element of [document]. */
    private fun tapped(native: Long, document: Long) {
        engine.emit(EngineEvent.MediaTapped(engine.view(native), document))
        idle()
    }

    /** The page shown offers its media: the offer names that page's media. */
    private fun offer(): MediaPageRef {
        val offer = checkNotNull(state().mediaOffer) { "no media offer" }
        assertEquals(state().activeTab!!.mediaPage, offer)
        return offer
    }

    @Test
    fun theFirstMediaAddressOfThePageShownOffersItAtOnce() {
        ready()
        browser.openUrl("https://example.org/watch", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/watch")

        // While the page still loads.
        media(1, 10, "https://cdn.example.org/videos/Caf%C3%A9+clip.mp4?sig=1", referrer = "https://example.org")
        assertEquals(state().activeTab!!.id, offer().tabId)
        val entry = state().activeTab!!.media.single()
        assertEquals(MediaKind.VIDEO, entry.kind)
        assertEquals("Café+clip.mp4", entry.name)
        assertEquals("cdn.example.org", entry.site)
        // The address stays in the coordinator.
        assertFalse(entry.toString().contains("sig="))
    }

    @Test
    fun aPageGetsOneOfferHoweverMuchMediaItHas() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")

        media(1, 10, "https://example.org/a.mp4")
        val first = offer()
        // Later media joins the offer shown.
        media(1, 10, "https://example.org/b.mp3", MediaKind.AUDIO)
        assertEquals(first, offer())
        // Closed, it does not come back with more media.
        browser.dismissMediaOffer(first)
        media(1, 10, "https://example.org/c.mp4")
        media(1, 10, null, MediaKind.TRACK)
        loaded(1, 10)
        assertNull(state().notice)
        assertNull(state().mediaOffer)
        assertEquals(listOf("c.mp4", "b.mp3", "a.mp4"), mediaNames())
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.AUDIO, MediaKind.VIDEO), state().activeTab!!.media.map { it.kind })
    }

    @Test
    fun mediaWithoutAnAddressIsToldOnceThePageHasLoaded() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")

        media(1, 10, null)
        assertNull(state().notice)
        loaded(1, 10)
        assertEquals(Notice.MediaUnplayable, state().notice)
        shown(state().notice)
        assertTrue(state().activeTab!!.media.isEmpty())

        // Once per page, also after loading.
        media(1, 10, null)
        loaded(1, 10)
        assertNull(state().notice)
    }

    @Test
    fun mediaWithoutAnAddressOnALoadedPageIsToldAtOnce() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")
        loaded(1, 10)

        media(1, 10, null)
        assertEquals(Notice.MediaUnplayable, state().notice)
    }

    @Test
    fun captionsCancelledBeforeTheirVideoGiveOnlyThePlayableNotice() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")

        media(1, 10, null, MediaKind.TRACK)
        assertNull(state().notice)
        media(1, 10, "https://example.org/a.mp4")
        offer()
        loaded(1, 10)
        assertNull(state().notice)
    }

    @Test
    fun mediaWithoutAnAddressIsToldWhenThePageMovedWhileLoading() {
        ready()
        browser.openUrl("https://example.org/watch?ref=feed", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/watch?ref=feed")

        media(1, 10, null)
        assertNull(state().notice)
        // The page drops its tracking parameter before it has loaded.
        commit(1, 10, "https://example.org/watch", HistoryKind.SAME_DOCUMENT, index = 1, length = 2)
        loaded(1, 10)
        assertEquals(Notice.MediaUnplayable, state().notice)
    }

    @Test
    fun mediaThatOvertakesThePendingPagesCommitIsOfferedOnThatPage() {
        ready()
        browser.openUrl("https://a.example/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.example/")
        browser.openUrl("https://b.example/watch", Placement.CURRENT_TAB); idle()

        // The engine credits the load to the page still committed; its referrer names the pending one.
        media(1, 10, "https://cdn.b.example/clip.mp4", referrer = "https://b.example")
        assertNull(state().mediaOffer)
        commit(1, 11, "https://b.example/watch")
        offer()
        assertEquals(listOf("clip.mp4"), state().activeTab!!.media.map { it.name })
    }

    @Test
    fun aSameOriginPagesMediaThatOvertakesItsCommitGetsItsOwnNotice() {
        ready()
        browser.openUrl("https://example.org/one", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/one")
        media(1, 10, "https://example.org/one.mp4", referrer = "https://example.org")
        val first = offer()
        browser.openUrl("https://example.org/two", Placement.CURRENT_TAB); idle()

        // Credited to the page still committed, which already has its offer, and held for the next.
        media(1, 10, "https://example.org/two.mp4", referrer = "https://example.org")
        assertEquals(first, state().mediaOffer)
        commit(1, 11, "https://example.org/two", index = 1, length = 2)
        assertNotEquals(first, offer())
        assertEquals(listOf("two.mp4"), mediaNames())
    }

    @Test
    fun mediaHeldForAPageThatNeverCommitsGoesToThePageShown() {
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        browser = newCoordinator(navigationTimeoutMs = SHORT_TIMEOUT_MS)
        ready()
        browser.openUrl("https://example.org/one", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/one")
        browser.openUrl("https://example.org/two", Placement.CURRENT_TAB); idle()

        media(1, 10, "https://example.org/one.mp4", referrer = "https://example.org")
        assertNull(state().mediaOffer)
        // A 204 answer commits nothing: once the app stops waiting, the report is the shown page's.
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TEST_WAIT_MS)
        while (state().activeTab!!.loading && System.nanoTime() < deadline) {
            Thread.sleep(50)
            idle()
        }
        offer()
        assertEquals(listOf("one.mp4"), mediaNames())
    }

    @Test
    fun aHeldReportFromAnotherOriginIsDroppedWhenThePendingPageCommits() {
        ready()
        browser.openUrl("https://a.example/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.example/")
        browser.openUrl("https://b.example/", Placement.CURRENT_TAB); idle()

        media(1, 10, "https://cdn.c.example/clip.mp4", referrer = "https://c.example")
        commit(1, 11, "https://b.example/")
        assertNull(state().notice)
        assertNull(state().mediaOffer)
        assertTrue(state().activeTab!!.media.isEmpty())
    }

    @Test
    fun aCrossOriginFramesMediaIsOfferedWhenNoPageIsPending() {
        ready()
        browser.openUrl("https://a.example/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.example/")

        // An embedded player's frame is another origin; nothing is pending, so it is this page's.
        media(1, 10, "https://video.embed.example/clip.mp4", referrer = "https://embed.example")
        offer()
        assertEquals(listOf("clip.mp4"), state().activeTab!!.media.map { it.name })
    }

    @Test
    fun aLatePlayableAddressFollowsThePlainNotice() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")
        loaded(1, 10)

        media(1, 10, null)
        assertEquals(Notice.MediaUnplayable, state().notice)
        // The offer replaces the plain notice the UI has not taken yet (the UI drops a shown one).
        media(1, 10, "https://example.org/a.mp4")
        val offer = offer()
        assertNull(state().notice)
        browser.dismissMediaOffer(offer)

        // Two notices at most for the page.
        media(1, 10, "https://example.org/b.mp4")
        media(1, 10, null)
        assertNull(state().notice)
        assertNull(state().mediaOffer)
    }

    @Test
    fun aHiddenTabRecordsMediaWithoutANotice() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")

        // The first tab is hidden behind the second.
        media(1, 10, "https://a.test/a.mp4")
        media(1, 10, null)
        assertNull(state().notice)
        assertNull(state().mediaOffer)
        assertTrue(state().activeTab!!.media.isEmpty())

        val tabA = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://a.test/" }.tabId
        browser.selectTab(tabA); idle()
        assertEquals(listOf("a.mp4"), mediaNames())
        assertNull(state().notice)
        assertNull(state().mediaOffer)
    }

    @Test
    fun aReportForAReplacedDocumentIsIgnored() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        commit(1, 11, "https://c.test/", index = 1, length = 2)

        media(1, 10, "https://a.test/a.mp4")
        assertNull(state().notice)
        assertNull(state().mediaOffer)
        assertTrue(state().activeTab!!.media.isEmpty())
    }

    @Test
    fun eachDocumentHasItsOwnMediaAndBackFindsItAgain() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        media(1, 10, "https://a.test/a.mp4")
        val first = offer()

        // The offer ends with its page.
        commit(1, 11, "https://b.test/", index = 1, length = 2)
        assertNull(state().mediaOffer)
        assertTrue(state().activeTab!!.media.isEmpty())
        media(1, 11, "https://a.test/a.mp4")
        assertNotEquals(first, offer())

        // Back to the cached first document: its elements failed already and will not report again.
        // Its media is found again, without an offer: the address field and More still play it.
        commit(1, 10, "https://a.test/", index = 0, length = 2)
        assertEquals(listOf("a.mp4"), mediaNames())
        assertNull(state().notice)
        assertNull(state().mediaOffer)

        // The same address in a new document (a reload) is a new page.
        commit(1, 12, "https://a.test/", index = 0, length = 2)
        assertTrue(state().activeTab!!.media.isEmpty())
    }

    @Test
    fun anotherFragmentKeepsThePageAndAnotherPathStartsOne() {
        ready()
        browser.openUrl("https://app.test/feed", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://app.test/feed")
        media(1, 10, "https://cdn.test/1.mp4")
        val first = offer()

        // Another fragment is the same page, and keeps its offer.
        commit(1, 10, "https://app.test/feed#top", HistoryKind.SAME_DOCUMENT, index = 1, length = 2)
        assertEquals(listOf("1.mp4"), mediaNames())
        assertEquals(first, offer())

        // A route change in a single-page app is a new page, with its own offer.
        commit(1, 10, "https://app.test/post/2", HistoryKind.SAME_DOCUMENT, index = 2, length = 3)
        assertTrue(state().activeTab!!.media.isEmpty())
        assertNull(state().mediaOffer)
        media(1, 10, "https://cdn.test/2.mp4")
        assertNotEquals(first, offer())

        commit(1, 10, "https://app.test/feed", HistoryKind.SAME_DOCUMENT, index = 0, length = 3)
        assertEquals(listOf("1.mp4"), mediaNames())
        assertNull(state().notice)
        assertNull(state().mediaOffer)
    }

    @Test
    fun aPageKeepsItsNewestEightAddressesOnceEach() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")

        for (n in 1..9) media(1, 10, "https://example.org/$n.mp4")
        assertEquals((9 downTo 2).map { "$it.mp4" }, mediaNames())

        // Another fragment is the same media: it moves to the front, once.
        media(1, 10, "https://example.org/5.mp4#t=10")
        assertEquals(listOf("5.mp4", "9.mp4", "8.mp4", "7.mp4", "6.mp4", "4.mp4", "3.mp4", "2.mp4"), mediaNames())
    }

    @Test
    fun aViewKeepsTheMediaOfItsSixteenMostRecentPages() {
        ready()
        browser.openUrl("https://app.test/0", Placement.CURRENT_TAB); idle()
        for (n in 0..16) {
            commit(1, 10, "https://app.test/$n", if (n == 0) HistoryKind.DOCUMENT_COMMITTED else HistoryKind.SAME_DOCUMENT, index = n, length = n + 1)
            media(1, 10, "https://cdn.test/$n.mp4")
        }

        // The seventeenth page evicted the first; the second is kept.
        commit(1, 10, "https://app.test/1", HistoryKind.SAME_DOCUMENT, index = 1, length = 17)
        assertEquals(listOf("1.mp4"), mediaNames())
        commit(1, 10, "https://app.test/0", HistoryKind.SAME_DOCUMENT, index = 0, length = 17)
        assertTrue(state().activeTab!!.media.isEmpty())
    }

    @Test
    fun revisitingAPageKeepsItsMediaAmongTheSixteenMostRecent() {
        ready()
        browser.openUrl("https://app.test/0", Placement.CURRENT_TAB); idle()
        for (n in 0..15) {
            commit(1, 10, "https://app.test/$n", if (n == 0) HistoryKind.DOCUMENT_COMMITTED else HistoryKind.SAME_DOCUMENT, index = n, length = n + 1)
            media(1, 10, "https://cdn.test/$n.mp4")
        }
        commit(1, 10, "https://app.test/0", HistoryKind.SAME_DOCUMENT, index = 0, length = 16)
        assertEquals(listOf("0.mp4"), mediaNames())
        commit(1, 10, "https://app.test/16", HistoryKind.SAME_DOCUMENT, index = 1, length = 2)
        media(1, 10, "https://cdn.test/16.mp4")

        // The seventeenth page evicted the least recently shown one, not the first.
        commit(1, 10, "https://app.test/0", HistoryKind.SAME_DOCUMENT, index = 0, length = 2)
        assertEquals(listOf("0.mp4"), mediaNames())
        commit(1, 10, "https://app.test/1", HistoryKind.SAME_DOCUMENT, index = 0, length = 2)
        assertTrue(state().activeTab!!.media.isEmpty())
    }

    @Test
    fun aMediaNameIsTheLastPathSegmentOfAnyEngineAddress() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")

        // Characters a WHATWG URL leaves unescaped and java.net.URI rejects.
        media(1, 10, "https://cdn.example.org/clip.mp4?sig=a|b")
        media(1, 10, "https://cdn.example.org/v/clip.mp4?range={0}")
        media(1, 10, "https://cdn.example.org/a|b/clip.mp4?x=^1")
        media(1, 10, "https://cdn.example.org/v/a|b.mp4")
        assertEquals(listOf("a|b.mp4", "clip.mp4", "clip.mp4", "clip.mp4"), mediaNames())
    }

    @Test
    fun aMediaNameStaysOnOneLineInReadingOrder() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")

        media(1, 10, "https://cdn.example.org/clip.mp4%0Abank.example.com")
        media(1, 10, "https://cdn.example.org/%E2%80%AEclip.mp4")
        media(1, 10, "https://cdn.example.org/v/%E2%80%AE%0A")
        val (bare, reversed, split) = state().activeTab!!.media
        assertEquals("clip.mp4 bank.example.com", split.name)
        assertEquals("clip.mp4", reversed.name)
        assertEquals("cdn.example.org", bare.name)

        // A carriage return and an embedding control fare the same.
        media(1, 10, "https://cdn.example.org/clip%0D.mp4")
        media(1, 10, "https://cdn.example.org/%E2%80%AAembedded.mp4")
        val (embedded, carriage) = state().activeTab!!.media
        assertEquals("embedded.mp4", embedded.name)
        assertEquals("clip .mp4", carriage.name)
    }

    @Test
    fun aMediaAddressWithoutAFileNameIsNamedByItsHost() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")

        media(1, 10, "https://media.example.org/?id=7")
        media(1, 10, "https://example.org/${"x".repeat(80)}.mp4")
        val (long, bare) = state().activeTab!!.media
        assertEquals("media.example.org", bare.name)
        assertEquals("x".repeat(64), long.name)
    }

    @Test
    fun mediaThePlayerMayNotFetchIsNotOfferedAndCountsAsUnplayable() {
        ready()
        browser.openUrl("https://example.org/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/")

        // Mixed content, a local name from a public page, a host InetAddress reads as an address.
        media(1, 10, "http://cdn.example.org/a.mp4", referrer = "https://example.org")
        media(1, 10, "https://localhost/b.mp4", referrer = "https://example.org")
        media(1, 10, "https://2130706433/c.mp4", referrer = "https://example.org")
        assertTrue(state().activeTab!!.media.isEmpty())
        assertNull(state().activeTab!!.mediaPage)
        assertNull(state().notice)
        assertNull(state().mediaOffer)
        loaded(1, 10)
        assertEquals(Notice.MediaUnplayable, state().notice)
    }

    @Test
    fun aLocalPageOffersItsLocalMedia() {
        ready()
        browser.openUrl("http://192.168.1.10:8096/web/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "http://192.168.1.10:8096/web/")

        media(1, 10, "http://192.168.1.10:8096/videos/1/stream.mp4", referrer = "http://192.168.1.10:8096")
        offer()
        assertEquals(listOf("stream.mp4"), mediaNames())
    }

    @Test
    fun aPlaybackRequestCarriesTheAddressServosUserAgentAndThePage() {
        ready()
        browser.openUrl("https://example.org/watch", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/watch")
        media(1, 10, "https://cdn.example.org/v/clip.mp4?sig=1", referrer = "https://example.org")
        val page = offer()
        val entry = state().activeTab!!.media.single()

        val request = runBlocking { browser.playbackRequest(page, entry.id) }!!
        assertEquals("https://cdn.example.org/v/clip.mp4?sig=1", request.url.toString())
        assertEquals(MediaKind.VIDEO, request.kind)
        assertEquals(FakeEngine.USER_AGENT, request.userAgent)
        assertEquals("https://example.org", request.origin.referrer)
        assertTrue(request.origin.secure)
        assertFalse(request.origin.onDevice)
        assertEquals("clip.mp4", request.name)
        assertEquals("cdn.example.org", request.site)
        // An entry the page does not have.
        assertNull(runBlocking { browser.playbackRequest(page, entry.id + 1_000) })
    }

    @Test
    fun aPlaybackRequestEndsWithItsPage() {
        ready()
        browser.openUrl("https://example.org/a", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/a")
        media(1, 10, "https://cdn.example.org/a.mp4")
        val page = state().activeTab!!.mediaPage!!
        val entry = state().activeTab!!.media.single().id

        // Another path of the same document is another page.
        commit(1, 10, "https://example.org/b", kind = HistoryKind.SAME_DOCUMENT)
        assertNull(runBlocking { browser.playbackRequest(page, entry) })

        // Back on the first path, the entry is offered again.
        commit(1, 10, "https://example.org/a", kind = HistoryKind.SAME_DOCUMENT)
        assertEquals(page, state().activeTab!!.mediaPage)
        assertTrue(runBlocking { browser.playbackRequest(page, entry) } != null)

        // A new document replaces the page for good.
        commit(1, 11, "https://example.org/a", index = 0, length = 1)
        assertNull(runBlocking { browser.playbackRequest(page, entry) })
        // So does another tab's reference.
        assertNull(runBlocking { browser.playbackRequest(page.copy(tabId = "another tab"), entry) })
    }

    @Test
    fun theOfferStaysUntilClosedAndATapOnThePagesMediaOffersItAgain() {
        ready()
        browser.openUrl("https://example.org/watch", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://example.org/watch")
        media(1, 10, "https://cdn.example.org/a.mp4")
        val offer = offer()

        // Loading ends and other notices come and go: the offer stays.
        loaded(1, 10)
        engine.emit(EngineEvent.PopupBlocked(engine.view(1))); idle()
        assertEquals(Notice.PopupBlocked, state().notice)
        assertEquals(offer, state().mediaOffer)
        // Closing another page's offer leaves this one.
        browser.dismissMediaOffer(offer.copy(pageId = offer.pageId + 1_000))
        assertEquals(offer, state().mediaOffer)

        browser.dismissMediaOffer(offer)
        assertNull(state().mediaOffer)
        // The player's own error is where the user taps: that offers the page's media again.
        tapped(1, 10)
        assertEquals(offer, offer())
        // A tap while it shows changes nothing.
        tapped(1, 10)
        assertEquals(offer, offer())
    }

    @Test
    fun aTapOffersOnlyThePageShownWithMediaToPlay() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        media(1, 10, "https://a.test/a.mp4")
        browser.dismissMediaOffer(offer())

        // A tap reported for a document the tab no longer shows.
        commit(1, 11, "https://a.test/next", index = 1, length = 2)
        tapped(1, 10)
        assertNull(state().mediaOffer)
        // A page whose media has no address the player may fetch.
        media(1, 11, "data:video/mp4;base64,AAAA")
        tapped(1, 11)
        assertNull(state().mediaOffer)

        // A tab behind another one.
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        commit(1, 10, "https://a.test/", index = 0, length = 2)
        tapped(1, 10)
        assertNull(state().mediaOffer)

        // A crashed page.
        val tabA = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://a.test/" }.tabId
        browser.selectTab(tabA); idle()
        assertEquals(listOf("a.mp4"), mediaNames())
        engine.emit(EngineEvent.Crashed(engine.view(1), "test")); idle()
        tapped(1, 10)
        assertNull(state().mediaOffer)
    }

    @Test
    fun aCrashedPagesLateMediaIsNeitherOfferedNorTold() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)
        engine.emit(EngineEvent.Crashed(engine.view(1), "test")); idle()

        // Loads the engine held for the page come after its crash.
        media(1, 10, "https://a.test/a.mp4")
        media(1, 10, null)
        assertNull(state().mediaOffer)
        assertNull(state().notice)
        assertNull(state().activeTab!!.mediaPage)
    }

    @Test
    fun aTapAfterARouteReturnOffersThatRoutesMedia() {
        ready()
        browser.openUrl("https://app.test/feed", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://app.test/feed")
        media(1, 10, "https://cdn.test/1.mp4")
        val feed = offer()
        browser.dismissMediaOffer(feed)

        // Away and back within the document: the feed's player loads nothing again.
        commit(1, 10, "https://app.test/post/2", HistoryKind.SAME_DOCUMENT, index = 1, length = 2)
        tapped(1, 10)
        assertNull("a route without media offers nothing", state().mediaOffer)
        commit(1, 10, "https://app.test/feed", HistoryKind.SAME_DOCUMENT, index = 0, length = 2)
        tapped(1, 10)
        assertEquals(feed, offer())
    }

    @Test
    fun theOfferEndsWhenItsPageLeavesTheScreen() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        media(1, 10, "https://a.test/a.mp4")
        val offer = offer()

        browser.newTab(); idle()
        assertTrue(state().activeTab!!.isHome)
        assertNull(state().mediaOffer)

        // Back on the page, its media is a tap away in the address field; the offer is not repeated.
        val tabA = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://a.test/" }.tabId
        browser.selectTab(tabA); idle()
        assertEquals(offer, state().activeTab!!.mediaPage)
        assertNull(state().mediaOffer)

        tapped(1, 10)
        assertEquals(offer, offer())
        engine.emit(EngineEvent.Crashed(engine.view(1), "test")); idle()
        assertNull(state().mediaOffer)
    }

    @Test
    fun aPageClosingItsOwnTabClosesItLikeAUserClose() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        val tabA = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://a.test/" }.tabId
        val tabB = state().activeTab!!.id

        engine.emit(EngineEvent.TabClosed(engine.view(2))); idle()
        assertEquals(1, state().openTabCount)
        assertEquals(tabA, state().activeTab?.id)
        assertEquals(Notice.TabClosed(tabB, null, wasActive = true), state().notice)
        // The page destroyed the view itself; the coordinator must not close it again.
        assertTrue(engine.closed.isEmpty())
        assertEquals(1L, engine.selected.last())
        // Its page stays in Recent as history, as after a user close.
        assertTrue(recent().any { it is RecentItem.Visit && it.url == "https://b.test/" })
    }

    @Test
    fun anAddressShowsLoadingFromItsRequestNotOnlyFromItsCommit() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        assertTrue("a new tab's first load", state().activeTab!!.loading)
        commit(1, 10, "https://a.test/")
        loaded(1, 10)
        assertFalse(state().activeTab!!.loading)

        browser.openUrl("https://b.test/", Placement.CURRENT_TAB); idle()
        assertTrue("a typed address on a loaded page", state().activeTab!!.loading)
        commit(1, 11, "https://b.test/", index = 1, length = 2)
        loaded(1, 11)
        assertFalse(state().activeTab!!.loading)

        browser.reload(); idle()
        assertTrue("a reload", state().activeTab!!.loading)
        commit(1, 12, "https://b.test/", index = 1, length = 2)
        loaded(1, 12)
        assertFalse(state().activeTab!!.loading)
    }

    @Test
    fun onlyTheAwaitedAddressEndsTheWaitWithinAPage() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)

        browser.openUrl("https://b.test/", Placement.CURRENT_TAB); idle()
        // The old page rewrites its own address while b.test is on its way.
        commit(1, 10, "https://a.test/#progress", HistoryKind.SAME_DOCUMENT)
        assertTrue(state().activeTab!!.loading)
        commit(1, 11, "https://b.test/", index = 1, length = 2)
        loaded(1, 11)

        // A typed part of the page shown arrives within it.
        browser.openUrl("https://b.test/#part", Placement.CURRENT_TAB); idle()
        assertTrue(state().activeTab!!.loading)
        commit(1, 11, "https://b.test/#part", HistoryKind.SAME_DOCUMENT, index = 2, length = 3)
        assertFalse(state().activeTab!!.loading)
    }

    @Test
    fun aRequestThatNeverCommitsStopsShowingLoading() {
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        browser = newCoordinator(navigationTimeoutMs = SHORT_TIMEOUT_MS)
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)

        // A 204 answer, for one, leaves the page as it was and commits nothing.
        browser.openUrl("https://b.test/", Placement.CURRENT_TAB); idle()
        assertTrue(state().activeTab!!.loading)
        // Real time: the timeout runs on the coordinator's own scope. Waits only as long as needed.
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TEST_WAIT_MS)
        while (state().activeTab!!.loading && System.nanoTime() < deadline) {
            Thread.sleep(50)
            idle()
        }
        assertFalse(state().activeTab!!.loading)
    }

    @Test
    fun aRefusedAddressStopsShowingLoading() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)

        browser.openUrl("https://b.test/", Placement.CURRENT_TAB); idle()
        val request = engine.navigated.last().second
        engine.emit(EngineEvent.EngineError("not a URL Servo loads", 1, request))
        idle()
        assertFalse(state().activeTab!!.loading)
    }

    @Test
    fun aLateRefusalOfAnEarlierAddressKeepsTheNewerOneLoading() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)

        browser.openUrl("https://b.test/", Placement.CURRENT_TAB); idle()
        val earlier = engine.navigated.last().second
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        engine.emit(EngineEvent.EngineError("not a URL Servo loads", 1, earlier))
        idle()
        assertTrue(state().activeTab!!.loading)
    }

    @Test
    fun aLateRefusalOfAnEarlierAddressDoesNotClaimTheNewPageFailed() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)

        browser.openUrl("https://b.test/", Placement.CURRENT_TAB); idle()
        val earlier = engine.navigated.last().second
        browser.openUrl("https://c.test/", Placement.CURRENT_TAB); idle()
        engine.emit(EngineEvent.EngineError("not a URL Servo loads", 1, earlier))
        idle()

        // The user is waiting on c.test; a refusal of a.test is stale and says nothing.
        assertNull(state().notice)
        assertTrue(state().activeTab!!.loading)
    }

    @Test
    fun goingBackToACachedDocumentDoesNotMarkTheTabAsLoading() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        assertTrue(state().activeTab!!.loading)
        commit(1, 11, "https://b.test/", index = 1, length = 2)
        assertTrue(state().activeTab!!.loading)

        // A bfcache return reports no load progress: the document is already loaded.
        commit(1, 10, "https://a.test/", index = 0, length = 2)
        assertFalse(state().activeTab!!.loading)
    }

    @Test
    fun theKeyboardRequestFollowsImeEventsUntilHandled() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")

        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "password", showKeyboard = true)); idle()
        assertEquals(KeyboardRequest.Show("password"), keyboardContent())
        browser.keyboardHandled(state().keyboard!!)
        assertNull(state().keyboard)
        engine.emit(EngineEvent.ImeHidden(engine.view(1))); idle()
        assertEquals(KeyboardRequest.Hide, state().keyboard)
    }

    @Test
    fun aKeyboardRequestArrivingWhileTheUiHandlesTheLastOneIsKept() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")

        // Focus moves between fields: hide, then show for the next one, before the UI is done.
        engine.emit(EngineEvent.ImeHidden(engine.view(1))); idle()
        val handling = state().keyboard!!
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "password", showKeyboard = true)); idle()
        browser.keyboardHandled(handling)
        assertEquals(KeyboardRequest.Show("password"), keyboardContent())
    }

    @Test
    fun handlingAPrecommitKeyboardRequestCannotClearItsReplayForTheSameField() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        engine.emit(EngineEvent.ImeShown(engine.view(1), 20, multiline = true, kind = "text", showKeyboard = true, context = 7)); idle()
        val beforeCommit = state().keyboard!!
        browser.keyboardHandled(beforeCommit)
        commit(1, 20, "https://b.test/", index = 1, length = 2)
        engine.emit(EngineEvent.ImeShown(engine.view(1), 20, multiline = true, kind = "text", showKeyboard = true, context = 7)); idle()
        val replay = state().keyboard!!
        browser.keyboardHandled(beforeCommit)
        assertEquals("A late UI acknowledgement must not consume the post-commit delivery", replay, state().keyboard)
    }

    @Test
    fun multilineAndEditingContextIdentityReachTheKeyboardWithoutRetargetingAnOldRequest() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = true, kind = "text", showKeyboard = false, context = 7)); idle()
        assertEquals(KeyboardRequest.Prepare("text", multiline = true, context = 7), keyboardContent())
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = true, kind = "text", showKeyboard = true, context = 7)); idle()
        val oldRequest = state().keyboard!!
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = true, kind = "text", showKeyboard = true, context = 8)); idle()
        browser.keyboardHandled(oldRequest)
        assertEquals(KeyboardRequest.Show("text", multiline = true, context = 8), keyboardContent())
    }

    /** Opens a page in tab 1 and gives one of its fields the keyboard; the UI has shown it. */
    private fun keyboardOnFirstPage() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "search", showKeyboard = true)); idle()
        browser.keyboardHandled(state().keyboard!!)
    }

    @Test
    fun aFieldFocusedBeforeThePageIsUsedGetsTheKeyboardSetUpButNotOpened() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")

        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "search", showKeyboard = false)); idle()
        assertEquals(KeyboardRequest.Prepare("search"), keyboardContent())
    }

    @Test
    fun aHiddenTabsFieldDoesNotTakeTheKeyboard() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")

        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "search", showKeyboard = true)); idle()
        assertNull(state().keyboard)
    }

    @Test
    fun aFieldOfTheNextDocumentKeepsTheKeyboardItAskedForBeforeItsCommit() {
        keyboardOnFirstPage()
        // Servo can report the new document's focused field before the document's commit.
        engine.emit(EngineEvent.ImeShown(engine.view(1), 11, multiline = false, kind = "text", showKeyboard = true)); idle()
        commit(1, 11, "https://a.test/next", index = 1, length = 2)
        assertEquals(KeyboardRequest.Show("text"), keyboardContent())
    }

    @Test
    fun aFieldTheNextDocumentFocusesOnLoadDoesNotKeepTheOldKeyboard() {
        keyboardOnFirstPage()
        // A results page refocuses its search field on load, before its commit and without a tap.
        engine.emit(EngineEvent.ImeShown(engine.view(1), 11, multiline = false, kind = "search", showKeyboard = false)); idle()
        commit(1, 11, "https://a.test/results", index = 1, length = 2)
        assertEquals(KeyboardRequest.Hide, state().keyboard)
    }

    @Test
    fun theKeyboardClosesWhenANavigationReplacesTheFieldsDocument() {
        keyboardOnFirstPage()
        // A form sent with Enter: Servo reports no hidden field, only the next document.
        commit(1, 11, "https://a.test/results", index = 1, length = 2)
        assertEquals(KeyboardRequest.Hide, state().keyboard)
    }

    @Test
    fun theKeyboardClosesWhenAnotherTabIsShown() {
        keyboardOnFirstPage()
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        assertEquals(KeyboardRequest.Hide, state().keyboard)
    }

    @Test
    fun theKeyboardClosesWhenTheInternalHomeIsShown() {
        keyboardOnFirstPage()
        browser.newTab(); idle()
        assertEquals(KeyboardRequest.Hide, state().keyboard)
    }

    @Test
    fun theKeyboardClosesWithItsTab() {
        keyboardOnFirstPage()
        browser.closeTab(state().activeTab!!.id); idle()
        assertEquals(KeyboardRequest.Hide, state().keyboard)
    }

    @Test
    fun imeShownBindsTheCaretToItsFieldAndAReplacementFieldResetsIt() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")

        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "text", showKeyboard = true, context = 7, caret = 4)); idle()
        assertEquals(EditorCaret(PageRef(engine.view(1), 10), 7, 4), state().editorCaret)

        // Focus moved to another field of the page: its caret starts from its own event, not the old one's.
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "text", showKeyboard = true, context = 8)); idle()
        assertEquals(EditorCaret(PageRef(engine.view(1), 10), 8, null), state().editorCaret)
    }

    @Test
    fun preparedCaretLeavesWithItsDocumentButAPrecommitFieldSurvives() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = true, kind = "text", showKeyboard = false, context = 7, caret = 4)); idle()
        commit(1, 11, "https://a.test/next", index = 1, length = 2)
        assertNull(state().editorCaret)
        engine.emit(EngineEvent.ImeShown(engine.view(1), 12, multiline = true, kind = "text", showKeyboard = false, context = 8, caret = 3)); idle()
        commit(1, 12, "https://a.test/again", index = 2, length = 3)
        assertEquals(EditorCaret(PageRef(engine.view(1), 12), 8, 3), state().editorCaret)
    }

    @Test
    fun caretMovesUpdateOnlyThePositionAndKeepThePendingKeyboardRequest() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")

        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "text", showKeyboard = true, context = 7, caret = 4)); idle()
        val pendingShow = state().keyboard
        engine.emit(EngineEvent.ImeCaretChanged(engine.view(1), 10, 7, 12)); idle()
        assertEquals(EditorCaret(PageRef(engine.view(1), 10), 7, 12), state().editorCaret)
        assertEquals("A caret move must not consume the field's pending keyboard request", pendingShow, state().keyboard)

        // A field focused before the page is used only prepares the keyboard; the same must hold for it.
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "search", showKeyboard = false, context = 9, caret = 1)); idle()
        val pendingPrepare = state().keyboard
        engine.emit(EngineEvent.ImeCaretChanged(engine.view(1), 10, 9, null)); idle()
        assertEquals(EditorCaret(PageRef(engine.view(1), 10), 9, null), state().editorCaret)
        assertEquals("A caret move must not consume a pending preparation either", pendingPrepare, state().keyboard)
    }

    @Test
    fun caretMovesForAnotherContextFrameGenerationOrHiddenTabAreIgnored() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "text", showKeyboard = true, context = 7, caret = 4)); idle()
        val bound = state().editorCaret

        engine.emit(EngineEvent.ImeCaretChanged(engine.view(1), 10, 8, 15)); idle() // another field's context
        assertEquals(bound, state().editorCaret)
        engine.emit(EngineEvent.ImeCaretChanged(engine.view(1), 11, 7, 15)); idle() // another frame's document
        assertEquals(bound, state().editorCaret)
        engine.emit(EngineEvent.ImeCaretChanged(ViewRef(1, 999), 10, 7, 15)); idle() // a replaced view's generation
        assertEquals(bound, state().editorCaret)

        // Another page shown: the field's metadata leaves with its page, and the now-hidden tab's
        // field can neither move the old caret nor establish a new one.
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        assertNull(state().editorCaret)
        engine.emit(EngineEvent.ImeCaretChanged(engine.view(1), 10, 7, 15)); idle()
        assertNull(state().editorCaret)
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "text", showKeyboard = true, context = 7, caret = 15)); idle()
        assertNull(state().editorCaret)
    }

    @Test
    fun theCaretLeavesWhenClearedHiddenOrSwitchedAwayEvenForAFieldThatOnlyPrepared() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        val first = state().activeTab!!.id

        // A field focused on load never owns the visible keyboard; clearing it must still drop its metadata.
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "search", showKeyboard = false, context = 7, caret = 4)); idle()
        assertEquals(EditorCaret(PageRef(engine.view(1), 10), 7, 4), state().editorCaret)
        engine.emit(EngineEvent.ImeHidden(engine.view(1))); idle()
        assertNull(state().editorCaret)

        // The internal home over the page: no page's field may keep its metadata.
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "search", showKeyboard = false, context = 7, caret = 4)); idle()
        browser.newTab(); idle()
        assertNull(state().editorCaret)

        browser.selectTab(first); idle()
        // A form sent with Enter: the next document replaces the field's document.
        engine.emit(EngineEvent.ImeShown(engine.view(1), 10, multiline = false, kind = "text", showKeyboard = true, context = 7, caret = 4)); idle()
        assertEquals(EditorCaret(PageRef(engine.view(1), 10), 7, 4), state().editorCaret)
        commit(1, 11, "https://a.test/results", index = 1, length = 2)
        assertNull(state().editorCaret)

        // Closing the tab takes whatever field it still has.
        engine.emit(EngineEvent.ImeShown(engine.view(1), 11, multiline = false, kind = "text", showKeyboard = true, context = 7, caret = 4)); idle()
        browser.closeTab(state().activeTab!!.id); idle()
        assertNull(state().editorCaret)
    }

    @Test
    fun openUrlInTabNavigatesThatTabNotTheActiveOne() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")
        val tabA = recent().filterIsInstance<RecentItem.OpenTab>().single { it.url == "https://a.test/" }.tabId
        assertNotEquals(tabA, state().activeTab!!.id)

        browser.openUrlInTab(tabA, "https://a-next.test/"); idle()
        assertEquals(tabA, state().activeTab?.id)
        assertEquals(1L to "https://a-next.test/", engine.navigated.single().let { it.first to it.third })
        assertEquals(1L, engine.selected.last())
    }

    private fun showControl(native: Long, control: Long, content: PageControlContent) {
        engine.emit(EngineEvent.ControlShown(engine.view(native), control, content))
        idle()
    }

    @Test
    fun aPageControlIsShownForTheFocusedTabOnlyAndAnswered() {
        ready()
        browser.openUrl("https://a.test/x", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/x")
        val tabA = state().activeTab!!.id
        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        commit(2, 20, "https://b.test/")

        // A hidden tab's dialog waits until that tab is focused.
        showControl(1, 5, PageControlContent.Confirm("Leave?"))
        assertNull(state().pageControl)

        browser.selectTab(tabA); idle()
        val shown = state().pageControl!!
        assertEquals(5L, shown.id)
        assertEquals("a.test", shown.site)
        assertFalse(shown.offerBlocking)

        browser.answerPageControl(5, ControlResponse.Accept); idle()
        assertEquals(listOf(5L to ControlResponse.Accept), engine.responses)
        assertNull(state().pageControl)
    }

    @Test
    fun aDialogFromAPageWithoutAHostNamesNoSite() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        // The page moved itself to a data: address that mentions another site.
        commit(1, 10, "data:text/html,<!--://accounts.example.com/-->")

        showControl(1, 5, PageControlContent.Alert("Sign in again"))
        assertNull(state().pageControl!!.site)
    }

    @Test
    fun aWithdrawnControlDisappearsAndClosingTheTabDropsItsControls() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        showControl(1, 5, PageControlContent.Select(emptyList(), emptyList(), false))
        engine.emit(EngineEvent.ControlHidden(engine.view(1), 5)); idle()
        assertNull(state().pageControl)

        showControl(1, 6, PageControlContent.Alert("hi"))
        browser.closeTab(state().activeTab!!.id); idle()
        browser.answerPageControl(6, ControlResponse.Accept); idle()
        assertTrue(engine.responses.isEmpty())
    }

    @Test
    fun repeatedDialogsCanBeBlockedUntilThePageNavigates() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")

        showControl(1, 1, PageControlContent.Alert("one"))
        assertFalse(state().pageControl!!.offerBlocking)
        browser.answerPageControl(1, ControlResponse.Accept); idle()

        showControl(1, 2, PageControlContent.Alert("two"))
        assertTrue(state().pageControl!!.offerBlocking)
        browser.answerPageControl(2, ControlResponse.Dismiss, DialogBlocking.BLOCK_FOR_PAGE); idle()

        // Blocked: answered without being shown. Select pickers and link menus are not dialogs.
        showControl(1, 3, PageControlContent.Confirm("three"))
        assertNull(state().pageControl)
        assertEquals(3L to ControlResponse.Dismiss, engine.responses.last())
        showControl(1, 4, PageControlContent.Select(emptyList(), emptyList(), false))
        assertEquals(4L, state().pageControl?.id)
        browser.answerPageControl(4, ControlResponse.Dismiss); idle()
        showControl(1, 6, PageControlContent.LinkMenu("https://a.test/l", null))
        assertEquals(6L, state().pageControl?.id)
        browser.answerPageControl(6, ControlResponse.Dismiss); idle()

        // A new document may ask again.
        commit(1, 11, "https://a.test/next", index = 1, length = 2)
        showControl(1, 5, PageControlContent.Alert("five"))
        assertEquals(5L, state().pageControl?.id)
        assertFalse(state().pageControl!!.offerBlocking)
    }

    @Test
    fun blockingIsOnlyHonouredWhereItWasOffered() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")

        // Neither a first dialog nor a select picker offers blocking.
        showControl(1, 1, PageControlContent.Alert("one"))
        browser.answerPageControl(1, ControlResponse.Accept, DialogBlocking.BLOCK_FOR_PAGE); idle()
        showControl(1, 2, PageControlContent.Select(emptyList(), emptyList(), false))
        browser.answerPageControl(2, ControlResponse.Dismiss, DialogBlocking.BLOCK_FOR_PAGE); idle()

        showControl(1, 3, PageControlContent.Alert("three"))
        assertEquals(3L, state().pageControl?.id)
    }

    @Test
    fun aCrashDropsPendingControlsAndTheDialogBlock() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        showControl(1, 1, PageControlContent.Alert("one"))
        browser.answerPageControl(1, ControlResponse.Accept); idle()
        showControl(1, 2, PageControlContent.Alert("two"))
        browser.answerPageControl(2, ControlResponse.Dismiss, DialogBlocking.BLOCK_FOR_PAGE); idle()
        showControl(1, 3, PageControlContent.Alert("pending"))

        engine.emit(EngineEvent.Crashed(engine.view(1), "test")); idle()
        assertNull(state().pageControl)
        val answered = engine.responses.size
        browser.answerPageControl(3, ControlResponse.Accept); idle()
        assertEquals(answered, engine.responses.size)

        showControl(1, 4, PageControlContent.Alert("after"))
        assertEquals(4L, state().pageControl?.id)
    }

    @Test
    fun repeatedSignInsAreNotCountedAsDialogs() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        showControl(1, 1, PageControlContent.SignIn("https://a.test", proxy = false))
        browser.answerPageControl(1, ControlResponse.Credentials("ada", "wrong")); idle()

        // A rejected password asks again; it must not be offered for blocking or be suppressed.
        showControl(1, 2, PageControlContent.SignIn("https://a.test", proxy = false))
        assertEquals(2L, state().pageControl?.id)
        assertFalse(state().pageControl!!.offerBlocking)
        assertEquals(1L to ControlResponse.Credentials("ada", "wrong"), engine.responses.last())
    }

    /**
     * A blocked page's dialogs are answered Cancel unseen; for a leave-page question that would
     * keep the user on the page with no way to follow its links, so it is always asked.
     */
    @Test
    fun aLeavePageQuestionIsAskedEvenAfterThePageWasBlocked() {
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        showControl(1, 1, PageControlContent.Alert("one"))
        browser.answerPageControl(1, ControlResponse.Accept); idle()
        showControl(1, 2, PageControlContent.Alert("two"))
        browser.answerPageControl(2, ControlResponse.Dismiss, DialogBlocking.BLOCK_FOR_PAGE); idle()

        showControl(1, 3, PageControlContent.LeavePage)
        val shown = state().pageControl!!
        assertEquals(3L, shown.id)
        assertEquals("a.test", shown.site)
        assertFalse(shown.offerBlocking)
        browser.answerPageControl(3, LeavePageChoice.STAY.response); idle()
        assertEquals(3L to ControlResponse.Dismiss, engine.responses.last())
        assertNull(state().pageControl)

        showControl(1, 4, PageControlContent.LeavePage)
        assertEquals(4L, state().pageControl?.id)
        browser.answerPageControl(4, LeavePageChoice.LEAVE.response); idle()
        assertEquals(4L to ControlResponse.Accept, engine.responses.last())
    }

    @Test
    fun stayingOnAPageEndsTheReloadsLoadingLine() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)

        browser.reload(); idle()
        assertTrue(state().activeTab!!.loading)
        showControl(1, 1, PageControlContent.LeavePage)
        browser.answerPageControl(1, LeavePageChoice.STAY.response); idle()
        // Nothing will commit: the line must not wait for #92's timeout.
        assertFalse(state().activeTab!!.loading)

        browser.reload(); idle()
        showControl(1, 2, PageControlContent.LeavePage)
        browser.answerPageControl(2, LeavePageChoice.LEAVE.response); idle()
        assertTrue(state().activeTab!!.loading)
    }

    @Test
    fun aLeavePageQuestionTheEngineAnswersEndsTheLoadingLine() {
        ready()
        browser.openUrl("https://a.test/", Placement.CURRENT_TAB); idle()
        commit(1, 10, "https://a.test/")
        loaded(1, 10)

        browser.reload(); idle()
        showControl(1, 1, PageControlContent.LeavePage)
        // Unanswered past its deadline: the engine answers Stay and withdraws the question.
        engine.emit(EngineEvent.ControlHidden(engine.view(1), 1)); idle()
        assertNull(state().pageControl)
        assertFalse(state().activeTab!!.loading)
    }

    /** Servo 0.6.0 commits a page signed in to over HTTP with the credentials in its URL. */
    @Test
    fun signInCredentialsInACommittedAddressAreNeverStored() {
        ready()
        browser.openUrl("http://localhost:8766/auth.html", Placement.CURRENT_TAB); idle()
        commit(1, 10, "http://ada:lovelace@localhost:8766/auth.html")
        commit(1, 11, "http://ada:lovelace@localhost:8766/next.html#a@b", index = 1, length = 2)
        commit(1, 11, "http://ada@localhost:8766/next.html?to=ada@example.org", HistoryKind.SAME_DOCUMENT, index = 2, length = 3)

        assertEquals("http://localhost:8766/next.html?to=ada@example.org", state().activeTab?.url)
        assertEquals(
            setOf("http://localhost:8766/next.html?to=ada@example.org", "http://localhost:8766/next.html#a@b", "http://localhost:8766/auth.html"),
            recent().map { it.url }.toSet(),
        )
        val stored = database.openHelper.readableDatabase.query("SELECT url FROM tabs UNION ALL SELECT url FROM visits").use { rows ->
            generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toList()
        }
        assertEquals(4, stored.size)
        assertTrue(stored.toString(), stored.none { "ada:" in it || "lovelace" in it || "ada@localhost" in it })
    }

    @Test
    fun aHiddenTabWaitingForAnAnswerKeepsItsRenderer() {
        engine = FakeEngine()
        browser = BrowserCoordinator(database, engine, scope, clock = { now }, newId = { "id${ids++}" }, maxLiveViews = 1).also { it.start() }
        ready()
        browser.openUrl("https://a.test/", Placement.NEW_TAB); idle()
        commit(1, 10, "https://a.test/")
        showControl(1, 5, PageControlContent.Alert("wait"))

        browser.openUrl("https://b.test/", Placement.NEW_TAB); idle()
        assertTrue(1L !in engine.closed)
    }

    @Test
    fun engineLevelErrorBeforeReadyFailsInsteadOfStartingForever() {
        assertEquals(EngineStatus.STARTING, state().engine)

        engine.emit(EngineEvent.EngineError("EGL init failed", tab = null, request = null))
        idle()

        assertEquals(EngineStatus.FAILED, state().engine)
    }

    @Test
    fun engineLevelErrorCarryingARequestStillFailsStartup() {
        assertEquals(EngineStatus.STARTING, state().engine)

        // The contract is "no tab means engine-level"; a request id must not soften it.
        engine.emit(EngineEvent.EngineError("bind failed during load", tab = null, request = 5))
        idle()

        assertEquals(EngineStatus.FAILED, state().engine)
    }

    @Test
    fun engineLevelErrorAfterReadyLeavesTheEngineRunning() {
        ready()

        engine.emit(EngineEvent.EngineError("transient", tab = null, request = null))
        idle()

        assertEquals(EngineStatus.READY, state().engine)
    }

    @Test
    fun anErrorForAnUnknownViewDoesNotFailTheEngine() {
        ready()

        engine.emit(EngineEvent.EngineError("stale view", tab = 99, request = null))
        idle()

        assertEquals(EngineStatus.READY, state().engine)
    }

    private companion object {
        const val NONE = FakeEngine.NONE
        const val PAGE_TAB = 1L shl 52
        const val START = 1_760_000_000_000L
        const val DAY = 24L * 60 * 60 * 1000
        const val GATE_TIMEOUT_SECONDS = 10L
        const val TEST_WAIT_MS = 5_000L
        const val SHORT_TIMEOUT_MS = 1_000L
        const val TAB_ORDER_PAUSE_MS = 4_000L
        /** Longer than any test: a request does not time out unless the test means it to. */
        const val LONG_TIMEOUT_MS = 10L * 60 * 1000
    }
}
