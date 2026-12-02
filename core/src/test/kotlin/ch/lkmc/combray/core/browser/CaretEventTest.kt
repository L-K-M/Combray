package ch.lkmc.combray.core.browser

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import ch.lkmc.combray.core.data.CombrayDatabase
import ch.lkmc.combray.engine.EngineEvent
import ch.lkmc.combray.engine.HistoryKind
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The engine reports the caret on every keystroke in a page field. Moving it changes only the
 * keyboard's caret, so it must not rebuild the tab projection: publish()'s Room reads would queue
 * on the coordinator's serialized queue, ahead of the user's commands, once per keystroke.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CaretEventTest {
    private lateinit var database: CombrayDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var engine: FakeEngine
    private lateinit var browser: BrowserCoordinator
    private val queries = AtomicInteger()
    private var ids = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CombrayDatabase::class.java)
            .setQueryCallback({ sql, _ -> if (sql.trimStart().startsWith("SELECT", ignoreCase = true)) queries.incrementAndGet() }, Runnable::run)
            .build()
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

    @Test
    fun movingTheCaretUpdatesTheKeyboardWithoutReadingTheDatabase() {
        browser.openUrl(URL, Placement.NEW_TAB); idle()
        engine.emit(EngineEvent.HistoryChanged(engine.view(1), HistoryKind.DOCUMENT_COMMITTED, DOCUMENT, URL, 0, 1)); idle()
        engine.emit(EngineEvent.ImeShown(engine.view(1), DOCUMENT, multiline = false, kind = "text", showKeyboard = true, context = FIELD, caret = 0)); idle()

        queries.set(0)
        for (caret in 1..5) {
            engine.emit(EngineEvent.ImeCaretChanged(engine.view(1), DOCUMENT, FIELD, caret))
        }
        idle()

        assertEquals(5, browser.browserState.value.editorCaret?.position)
        assertEquals("Room reads for five caret moves", 0, queries.get())
    }

    private companion object {
        const val START = 1_760_000_000_000L
        const val URL = "https://page.test/form"
        const val DOCUMENT = 10L
        const val FIELD = 7L
    }
}
