package ch.lkmc.combray.core.browser

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import ch.lkmc.combray.core.data.CombrayDatabase
import ch.lkmc.combray.engine.Attribution
import ch.lkmc.combray.engine.EngineEvent
import ch.lkmc.combray.engine.HistoryKind
import ch.lkmc.combray.engine.LoadPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The tab's loading state follows the engine's load phases. Servo also reports "head parsed"
 * for the shown page whenever a script binds a <body> into another document of the page's
 * window (Reader view's Readability clone, `document.implementation.createHTMLDocument`), long
 * after the page loaded: that report must not start a load that nothing will finish.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LoadStatusTest {
    private lateinit var database: CombrayDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var engine: FakeEngine
    private lateinit var browser: BrowserCoordinator
    private var ids = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CombrayDatabase::class.java).build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        engine = FakeEngine()
        browser = BrowserCoordinator(database, engine, scope, clock = { START }, newId = { "tab${ids++}" }).also { it.start() }
        engine.emit(EngineEvent.EngineReady(720, 1280, FakeEngine.USER_AGENT))
        idle()
    }

    @After
    fun tearDown() {
        scope.cancel()
        database.close()
    }

    private fun idle() = runBlocking { browser.awaitIdle() }
    private fun loading() = browser.browserState.value.activeTab!!.loading

    private fun commit(document: Long, url: String = URL) {
        engine.emit(EngineEvent.HistoryChanged(engine.view(1), HistoryKind.DOCUMENT_COMMITTED, document, url, 0, 1))
        idle()
    }

    private fun load(document: Long, phase: LoadPhase) {
        engine.emit(EngineEvent.LoadStatus(engine.view(1), document, phase, Attribution.CURRENT))
        idle()
    }

    @Test
    fun aPageLoadsFromItsCommitUntilItCompletes() {
        browser.openUrl(URL, Placement.NEW_TAB); idle()
        commit(DOCUMENT)
        assertTrue(loading())

        load(DOCUMENT, LoadPhase.STARTED)
        assertTrue(loading())
        load(DOCUMENT, LoadPhase.HEAD_PARSED)
        assertTrue(loading())
        load(DOCUMENT, LoadPhase.COMPLETE)
        assertFalse(loading())
    }

    @Test
    fun aBodyParsedAfterTheLoadDoesNotStartLoadingAgain() {
        browser.openUrl(URL, Placement.NEW_TAB); idle()
        commit(DOCUMENT)
        load(DOCUMENT, LoadPhase.STARTED)
        load(DOCUMENT, LoadPhase.COMPLETE)
        assertFalse(loading())

        // Reader view's clone of the document, or the page's own createHTMLDocument.
        load(DOCUMENT, LoadPhase.HEAD_PARSED)
        assertFalse(loading())
        load(DOCUMENT, LoadPhase.HEAD_PARSED)
        assertFalse(loading())
    }

    @Test
    fun theNextDocumentStillShowsItsLoad() {
        browser.openUrl(URL, Placement.NEW_TAB); idle()
        commit(DOCUMENT)
        load(DOCUMENT, LoadPhase.COMPLETE)
        load(DOCUMENT, LoadPhase.HEAD_PARSED)

        commit(NEXT_DOCUMENT, NEXT_URL)
        assertTrue(loading())
        load(NEXT_DOCUMENT, LoadPhase.HEAD_PARSED)
        assertTrue(loading())
        load(NEXT_DOCUMENT, LoadPhase.COMPLETE)
        assertFalse(loading())
    }

    private companion object {
        const val START = 1_760_000_000_000L
        const val URL = "https://page.test/article"
        const val NEXT_URL = "https://page.test/next"
        const val DOCUMENT = 10L
        const val NEXT_DOCUMENT = 11L
    }
}
