package ch.lkmc.combray.ui

import android.content.Intent
import android.os.Build
import android.text.format.DateFormat as AndroidDateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.lkmc.combray.R
import ch.lkmc.combray.core.browser.BrowserCoordinator
import ch.lkmc.combray.core.browser.HistoryDepth
import ch.lkmc.combray.core.browser.RecentItem
import ch.lkmc.combray.core.browser.matching
import ch.lkmc.combray.core.browser.openTabsInCreationOrder
import ch.lkmc.combray.core.integration.Integrations
import ch.lkmc.combray.core.policy.HostNames
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What Recent shows. Only [HISTER] and [KARAKEEP] contact a server. */
enum class RecentScope(@StringRes val label: Int) {
    OPEN(R.string.recent_filter_open),
    ALL(R.string.recent_filter_all),
    HISTER(R.string.recent_scope_hister),
    KARAKEEP(R.string.recent_scope_karakeep),
}

/** What an empty local Recent list says, and whether All has rows to offer instead. */
internal enum class RecentEmpty(val message: Int, val offersAll: Boolean) {
    NOTHING(R.string.recent_empty, offersAll = false),
    NO_MATCHES(R.string.recent_no_matches, offersAll = false),
    NO_OPEN_TABS(R.string.recent_open_empty, offersAll = true),
    NO_OPEN_TAB_MATCHES(R.string.recent_open_no_matches, offersAll = true),
}

/**
 * Null while [shown] has rows. [matching] is every row [query] matches, in every scope (what
 * Recent's projection returned for it); [shown] is the part of it the scope shows.
 */
internal fun recentEmpty(query: String, matching: List<RecentItem>, shown: List<RecentItem>): RecentEmpty? = when {
    shown.isNotEmpty() -> null
    matching.isEmpty() -> if (query.isBlank()) RecentEmpty.NOTHING else RecentEmpty.NO_MATCHES
    // Rows exist but none is shown: only Open tabs hides rows, so they are pages under All.
    query.isBlank() -> RecentEmpty.NO_OPEN_TABS
    else -> RecentEmpty.NO_OPEN_TAB_MATCHES
}

/**
 * Open tabs keep creation order; All shows tabs and history by last use in the same UI (R5).
 * [initialScope] normally shows tabs; a new [restartKey] returns to it. Filtering stays on
 * the device; Hister and Karakeep are separate, labeled scopes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentSheet(
    browser: BrowserCoordinator,
    integrations: Integrations,
    initialScope: RecentScope,
    restartKey: Int,
    onOpenUrl: (String) -> Unit,
    onNewTab: () -> Unit,
    snackbar: SnackbarHostState,
    onSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable(restartKey) { mutableStateOf("") }
    var scope by rememberSaveable(restartKey) { mutableStateOf(initialScope) }
    val sheetScope = rememberCoroutineScope()
    // One subscription per depth: browsing reads the newest rows, a search the retained ones.
    // The filter runs in memory, so typing does not restart three Room observers per keystroke.
    val depth = HistoryDepth.forQuery(query)
    // Null until the first answer: an empty list before it would flash an empty-state message.
    // Tagged with its depth: the first keystroke filters the newest rows until the retained
    // ones arrive, and those must not report "no matches" for an older page.
    val answer by remember(browser, depth) { browser.recent(depth).map { depth to it } }.collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate)
    val items = answer?.second
    // The filter walks every retained row on each keystroke; keep that off the main thread. The
    // previous answer stays until the next one lands, so typing never blanks the list.
    val rows by produceState<LocalRows?>(null, items, query) {
        value = items?.let { found ->
            withContext(Dispatchers.Default) { LocalRows(query, found.matching(query)) }
        }
    }
    val complete = answer?.first == depth
    var forgetting by rememberSaveable(restartKey) { mutableStateOf<String?>(null) }
    val shown = remember(rows, scope) {
        val items = rows?.items.orEmpty()
        if (scope == RecentScope.OPEN) items.openTabsInCreationOrder() else items
    }
    // Relative times and day headers stay right while the sheet stays open.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = System.currentTimeMillis()
        }
    }

    // A new filter or scope shows its best matches first, once its rows are there.
    val listState = rememberLazyListState()
    LaunchedEffect(rows?.query, scope) { listState.scrollToItem(0) }
    // The Undo snackbar for a tab closed here overlays the list's bottom; reserve its height so
    // the last row can scroll clear of it instead of sitting under the action.
    var snackbarHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // The sheet is its own window: the Undo for a tab closed here must be shown inside it.
        // Tall enough that a snackbar sits below a search field, not over it.
        Box(Modifier.heightIn(min = 240.dp)) {
            Column {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.recent_title),
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(
                                stringResource(R.string.recent_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onNewTab, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Text(stringResource(R.string.action_new_tab), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    RecentScopeChips(
                        selected = scope,
                        onSelect = { scope = it },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                    if (scope == RecentScope.OPEN || scope == RecentScope.ALL) {
                        RecentFilterField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        )
                    }
                }

                // The server scopes start from the local filter's text; only their own field is sent.
                when (scope) {
                    RecentScope.HISTER -> HisterSearchPanel(integrations.hister, initialQuery = query, onOpen = onOpenUrl, onSettings = onSettings)
                    RecentScope.KARAKEEP -> KarakeepPanel(integrations, initialQuery = query, onOpen = onOpenUrl, onSettings = onSettings)
                    RecentScope.OPEN, RecentScope.ALL -> rows?.let { answered ->
                        LocalRecent(
                            browser = browser,
                            shown = shown,
                            scope = scope,
                            empty = if (complete) recentEmpty(answered.query, answered.items, shown) else null,
                            query = answered.query,
                            now = now,
                            listState = listState,
                            listContentPadding = PaddingValues(bottom = snackbarHeight),
                            onShowAll = { scope = RecentScope.ALL },
                            onDismiss = onDismiss,
                            onForgetSite = { forgetting = it },
                            onNotify = { message -> sheetScope.launch { snackbar.showSnackbar(message) } },
                        )
                    }
                }
            }
            NoticeHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .onGloballyPositioned { info -> snackbarHeight = with(density) { info.size.height.toDp() } },
            )
        }
    }

    forgetting?.let { host ->
        ForgetSiteDialog(
            host = host,
            onConfirm = { includeSubdomains ->
                browser.forgetSite(host, includeSubdomains)
                forgetting = null
            },
            onDismiss = { forgetting = null },
        )
    }
}

/**
 * The scope chips. Flow, not a horizontal scroller: on a narrow phone or at a large font the
 * last chips start off-screen with no cue that Hister and Karakeep exist.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecentScopeChips(
    selected: RecentScope,
    onSelect: (RecentScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.selectableGroup(),
    ) {
        RecentScope.entries.forEach { option ->
            FilterChip(
                selected = selected == option,
                onClick = { onSelect(option) },
                label = { Text(stringResource(option.label)) },
                // One scope at a time: announced as tabs, not as checkboxes.
                modifier = Modifier.semantics { role = Role.Tab },
            )
        }
    }
}

/** The local Recent filter. It applies as you type; Search just puts the keyboard away. */
@Composable
internal fun RecentFilterField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.recent_filter_hint)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); keyboard?.hide() }),
        modifier = modifier,
    )
}

/** Only All groups by last-use day; fixed tab order can cross the same day more than once. */
@Composable
private fun LocalRecent(
    browser: BrowserCoordinator,
    shown: List<RecentItem>,
    scope: RecentScope,
    empty: RecentEmpty?,
    query: String,
    now: Long,
    listState: LazyListState,
    listContentPadding: PaddingValues = PaddingValues(0.dp),
    onShowAll: () -> Unit,
    onDismiss: () -> Unit,
    onForgetSite: (String) -> Unit,
    onNotify: (String) -> Unit,
) {
    if (empty != null) {
        EmptyRecent(empty, onShowAll)
        return
    }

    val days = remember(shown) { shown.map { calendarDay(it.time) } }
    val today = calendarDay(now)
    LazyColumn(Modifier.fillMaxWidth(), state = listState, contentPadding = listContentPadding) {
        var lastDay: Long? = null
        shown.forEachIndexed { index, item ->
            val day = days[index]
            if (scope == RecentScope.ALL && day != lastDay) {
                lastDay = day
                item(key = "day:$day") { DayHeader(day, today) }
            }
            item(key = item.key) {
                val row: @Composable () -> Unit = {
                    RecentRow(
                        item = item,
                        query = query,
                        now = now,
                        onOpen = {
                            when (item) {
                                is RecentItem.OpenTab -> browser.selectTab(item.tabId)
                                is RecentItem.Visit -> browser.openVisit(item.visitId)
                            }
                            onDismiss()
                        },
                        onClose = { browser.closeTab((item as RecentItem.OpenTab).tabId) },
                        onRemove = { browser.forgetVisit((item as RecentItem.Visit).visitId) },
                        onForgetSite = { HostNames.of(item.url.orEmpty())?.let(onForgetSite) },
                        onNotify = onNotify,
                    )
                }
                if (item is RecentItem.OpenTab) {
                    // A swipe closes the tab exactly like its close button, with the Undo
                    // snackbar as the way back. History rows keep their explicit menu: removing
                    // a visit has no undo, so it must stay a deliberate tap.
                    SwipeToCloseTab(onClose = { browser.closeTab(item.tabId) }, row = row)
                } else {
                    row()
                }
            }
        }
    }
}

/** Why the list is empty and, when All has rows, a way there that keeps the filter. */
@Composable
private fun EmptyRecent(empty: RecentEmpty, onShowAll: () -> Unit) {
    Column(Modifier.padding(24.dp)) {
        Text(stringResource(empty.message))
        if (empty.offersAll) {
            TextButton(onClick = onShowAll, modifier = Modifier.heightIn(min = 48.dp)) {
                // With a filter, All shows the matching pages, not every page.
                Text(stringResource(if (empty == RecentEmpty.NO_OPEN_TAB_MATCHES) R.string.recent_show_matching else R.string.recent_show_all))
            }
        }
    }
}

/**
 * A tab row that a start-to-end swipe closes. The state is remembered, not saved: after Undo
 * the same row key comes back and must not restore as already dismissed. The row is drawn on
 * the sheet's colour so the close background shows only beside it while it moves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToCloseTab(onClose: () -> Unit, row: @Composable () -> Unit) {
    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
    val state = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
    val close by rememberUpdatedState(onClose)
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            if (state.dismissDirection == SwipeToDismissBoxValue.StartToEnd) CloseRowBackground()
        },
        enableDismissFromEndToStart = false,
        onDismiss = { close() },
    ) {
        Box(Modifier.fillMaxWidth().background(BottomSheetDefaults.ContainerColor)) { row() }
    }
}

/** Behind a swiped tab row: closing, with the row's own close icon in the error tint. */
@Composable
private fun CloseRowBackground() {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer),
        contentAlignment = Alignment.CenterStart,
    ) {
        Icon(
            Icons.Filled.Close,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(start = 20.dp),
        )
    }
}

@Composable
private fun RecentRow(
    item: RecentItem,
    query: String,
    now: Long,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onRemove: () -> Unit,
    onForgetSite: () -> Unit,
    onNotify: (String) -> Unit,
) {
    val title = item.title?.takeIf { it.isNotBlank() }
        ?: item.url?.let { displayHost(it) }
        ?: stringResource(R.string.recent_new_tab_row)
    val host = item.url?.let { displayHost(it) }
    // The site actions name the exact host they act on ("www.example.org", not "example.org").
    val site = item.url?.let(HostNames::of)?.let(HostNames::forDisplay)
    val colors = MaterialTheme.colorScheme
    val isCurrentTab = item is RecentItem.OpenTab && item.active
    val marker = when {
        item !is RecentItem.OpenTab -> null
        item.active -> stringResource(R.string.recent_active_marker)
        else -> stringResource(R.string.recent_open_marker)
    }
    // Open tabs show their time too, so two tabs on one page can be told apart.
    val ago = relativeTime(item.time, now)

    ListItem(
        leadingContent = { SiteTile(monogram(item.url)) },
        headlineContent = {
            val style = matchStyle()
            Text(
                remember(title, query, style) { highlightMatches(title, query, style) },
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = { RowDetails(marker, host, ago) },
        trailingContent = {
            when (item) {
                is RecentItem.OpenTab -> IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.recent_close_tab, title))
                }
                is RecentItem.Visit -> VisitMenu(title, site, item.url, onRemove, onForgetSite, onNotify)
            }
        },
        // Rows take the sheet's colour; only the current tab stands out.
        colors = ListItemDefaults.colors(
            containerColor = if (isCurrentTab) colors.secondaryContainer.copy(alpha = CURRENT_TAB_ALPHA) else Color.Transparent,
            headlineColor = colors.onSurface,
        ),
        modifier = Modifier.clickable(
            onClickLabel = stringResource(if (item is RecentItem.OpenTab) R.string.recent_switch_to_tab else R.string.recent_open_in_new_tab),
            onClick = onOpen,
        ),
    )
}

/**
 * A row's second line: "Open · example.org · 5 min. ago". One line, three parts: the marker and the
 * time never shrink (the time tells two tabs on one page apart), and a long host gives way,
 * losing its start like the address chip's, never the registrable domain that names the site.
 */
@Composable
internal fun RowDetails(marker: String?, host: String?, time: String) {
    Row {
        marker?.let {
            Text("$it$DETAIL_SEPARATOR", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        host?.let {
            Text(it, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f, fill = false))
        }
        Text(if (host != null) "$DETAIL_SEPARATOR$time" else time, maxLines = 1)
    }
}

/** The site's initial on a small tile, so a list of similar titles scans faster. Decorative. */
@Composable
private fun SiteTile(letter: String) {
    // Fixed like the tile around it: the title beside it grows with the font scale instead.
    val letterSize = with(LocalDensity.current) { TILE_LETTER_SIZE.toSp() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(TILE_SIZE)
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(TILE_CORNER))
            .clearAndSetSemantics {},
    ) {
        Text(
            letter,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = letterSize, lineHeight = letterSize),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
internal fun VisitMenu(
    title: String,
    host: String?,
    url: String?,
    onRemove: () -> Unit,
    onForgetSite: () -> Unit,
    onNotify: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val copied = stringResource(R.string.link_copied)
    val addressLabel = stringResource(R.string.page_info_address)
    val shareLabel = stringResource(R.string.share_chooser)
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.recent_row_actions, title))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (url != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.link_copy)) },
                    onClick = {
                        expanded = false
                        copyAddressToClipboard(context, addressLabel, url)
                        // Android 13+ confirms the copy itself; below it the app must.
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onNotify(copied)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_share)) },
                    onClick = {
                        expanded = false
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, url)
                        context.startActivity(Intent.createChooser(send, shareLabel))
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.recent_remove)) },
                onClick = {
                    expanded = false
                    onRemove()
                },
            )
            if (host != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.recent_forget_site, host)) },
                    onClick = {
                        expanded = false
                        onForgetSite()
                    },
                )
            }
        }
    }
}

@Composable
private fun ForgetSiteDialog(host: String, onConfirm: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var includeSubdomains by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recent_forget_site_title, HostNames.forDisplay(host))) },
        text = {
            Column {
                Text(stringResource(R.string.recent_forget_site_body))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.toggleable(value = includeSubdomains, role = Role.Checkbox) { includeSubdomains = it }.heightIn(min = 48.dp),
                ) {
                    Checkbox(checked = includeSubdomains, onCheckedChange = null)
                    Text(stringResource(R.string.recent_forget_subdomains))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(includeSubdomains) }) { Text(stringResource(R.string.recent_forget_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** [day] and [today] are [calendarDay]s. */
@Composable
private fun DayHeader(day: Long, today: Long) {
    val locale = LocalConfiguration.current.locales[0]
    val name = dayName(day, today)
    val label = when (name) {
        DayName.TODAY -> stringResource(R.string.recent_today)
        DayName.YESTERDAY -> stringResource(R.string.recent_yesterday)
        DayName.WEEKDAY, DayName.DATE -> remember(day, name, locale) {
            val start = Date(LocalDate.ofEpochDay(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
            val format = if (name == DayName.WEEKDAY) {
                SimpleDateFormat(AndroidDateFormat.getBestDateTimePattern(locale, WEEKDAY_SKELETON), locale)
            } else {
                DateFormat.getDateInstance(DateFormat.MEDIUM, locale)
            }
            format.format(start)
        }
    }
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** Local Recent rows and the filter text they answer. */
private data class LocalRows(val query: String, val items: List<RecentItem>)

private const val CLOCK_TICK_MS = 30_000L
private const val DETAIL_SEPARATOR = " · "
private const val CURRENT_TAB_ALPHA = 0.5f
private const val WEEKDAY_SKELETON = "EEEE"
private val TILE_SIZE = 32.dp
private val TILE_CORNER = 9.dp
private val TILE_LETTER_SIZE = 14.dp
