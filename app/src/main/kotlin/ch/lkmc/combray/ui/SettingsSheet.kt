package ch.lkmc.combray.ui

import android.content.res.Resources
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.lkmc.combray.BuildConfig
import ch.lkmc.combray.R
import ch.lkmc.combray.ThirdPartyNotices
import ch.lkmc.combray.core.browser.BrowserSettings
import ch.lkmc.combray.core.browser.LightPagesInDark
import ch.lkmc.combray.core.browser.Retention
import ch.lkmc.combray.core.browser.TabCounter
import ch.lkmc.combray.core.browser.ThemeMode
import ch.lkmc.combray.core.browser.UnusedTabs
import ch.lkmc.combray.core.data.JobState
import ch.lkmc.combray.core.data.OutboxJobEntity
import ch.lkmc.combray.core.data.ServiceEntity
import ch.lkmc.combray.core.data.ServiceKind
import ch.lkmc.combray.core.integration.AddressField
import ch.lkmc.combray.core.integration.Configured
import ch.lkmc.combray.core.integration.ConnectionCheck
import ch.lkmc.combray.core.integration.Integrations
import ch.lkmc.combray.core.integration.KarakeepList
import ch.lkmc.combray.core.integration.KarakeepLists
import ch.lkmc.combray.core.integration.KarakeepRead
import ch.lkmc.combray.core.integration.SecretName
import ch.lkmc.combray.core.integration.ServiceRootProblem
import ch.lkmc.combray.core.integration.ServiceUrls
import ch.lkmc.combray.core.policy.HostNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Runs [block] in [this] scope and reports a failure through [onFailure] instead of letting
 * it escape. A cancelled scope rethrows, so the composition's own cancellation is not
 * swallowed; a storage or Room failure is a message, not a crash. `ServiceFormActions.perform`
 * still rethrows, so its admission is released before this catches. Internal for its test.
 */
internal fun CoroutineScope.launchReporting(onFailure: () -> Unit, block: suspend () -> Unit): Job =
    launch {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            onFailure()
        }
    }

/**
 * Where the source of this build is published (MPL-2.0 §3.2). The engine's exact source is
 * BuildConfig.SERVO_SOURCE_URL.
 */
private const val SOURCE_URL = "https://github.com/L-K-M/Combray"

/** Queue states the user can retry or discard one by one. */
private val ACTIONABLE_STATES = setOf(JobState.FAILED, JobState.RETRY_WAIT, JobState.AUTH_REQUIRED)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    integrations: Integrations,
    settings: BrowserSettings,
    /** The retention policy maintenance runs with; the label states what it actually does. */
    retention: Retention,
    /** Applies a changed tab choice now rather than at the next maintenance. */
    onUnusedTabsChanged: () -> Unit,
    notices: ThirdPartyNotices,
    onDismiss: () -> Unit,
) {
    var showNotices by rememberSaveable { mutableStateOf(false) }
    if (showNotices) NoticesDialog(notices) { showNotices = false }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
        ) {
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            ServiceSettings(
                integrations = integrations,
                labels = ServiceLabels(
                    title = R.string.karakeep_title,
                    explanation = R.string.karakeep_explanation,
                    urlHint = R.string.karakeep_url_hint,
                    secret = R.string.karakeep_key,
                    secretSaved = R.string.karakeep_key_saved,
                    secretMissing = R.string.settings_key_missing,
                    secretInvalid = R.string.settings_key_invalid,
                    secretNotStored = R.string.check_key_not_stored,
                    rootInvalid = R.string.settings_root_invalid,
                    cleartextWarning = R.string.settings_root_cleartext,
                    unauthorized = R.string.check_unauthorized,
                    wrongAddress = R.string.check_wrong_address,
                    removeBody = R.plurals.karakeep_remove_body,
                    queue = R.string.queue_title,
                    queuePaused = R.string.queue_paused,
                    resume = R.string.action_resume_all,
                    parked = R.plurals.queue_parked,
                    discardParked = R.string.action_discard_parked,
                    discardParkedTitle = R.string.discard_parked_title,
                ),
                kind = ServiceKind.KARAKEEP,
                secret = SecretName.KARAKEEP_API_KEY,
                service = integrations.karakeepService,
                configure = integrations::configureKarakeep,
                check = integrations::checkKarakeep,
                remove = integrations::removeKarakeep,
            ) { service -> KarakeepListSetting(integrations, service) }
            ServiceSettings(
                integrations = integrations,
                labels = ServiceLabels(
                    title = R.string.hister_title,
                    explanation = R.string.hister_explanation,
                    urlHint = R.string.hister_url_hint,
                    secret = R.string.hister_token,
                    secretSaved = R.string.hister_token_saved,
                    secretMissing = R.string.settings_token_missing,
                    secretInvalid = R.string.settings_token_invalid,
                    secretNotStored = R.string.check_token_not_stored,
                    rootInvalid = R.string.settings_root_invalid_hister,
                    cleartextWarning = R.string.settings_root_cleartext_hister,
                    unauthorized = R.string.check_token_unauthorized,
                    wrongAddress = R.string.check_wrong_address_hister,
                    removeBody = R.plurals.hister_remove_body,
                    queue = R.string.hister_queue_title,
                    queuePaused = R.string.queue_paused_hister,
                    resume = R.string.action_resume_captures,
                    // Never shown: captures are cancelled, not parked, by a main address change.
                    parked = R.plurals.queue_parked,
                    discardParked = R.string.action_discard_parked,
                    discardParkedTitle = R.string.discard_parked_title,
                ),
                kind = ServiceKind.HISTER,
                secret = SecretName.HISTER_TOKEN,
                service = integrations.hister.service,
                configure = integrations.hister::configure,
                check = integrations.hister::check,
                remove = integrations.hister::remove,
            ) { service -> HisterCaptureSettings(integrations, service) }
            ServiceSettings(
                integrations = integrations,
                labels = ServiceLabels(
                    title = R.string.reports_title,
                    explanation = R.string.reports_explanation,
                    urlHint = R.string.reports_url_hint,
                    secret = R.string.reports_token,
                    secretSaved = R.string.reports_token_saved,
                    secretMissing = R.string.reports_token_missing,
                    secretInvalid = R.string.reports_token_invalid,
                    secretNotStored = R.string.check_reports_token_not_stored,
                    rootInvalid = R.string.settings_root_invalid_reports,
                    cleartextWarning = R.string.settings_root_cleartext_reports,
                    unauthorized = R.string.check_token_unauthorized_reports,
                    wrongAddress = R.string.check_wrong_address_reports,
                    removeBody = R.plurals.reports_remove_body,
                    queue = R.string.reports_queue_title,
                    queuePaused = R.string.queue_paused_reports,
                    resume = R.string.action_resume_reports,
                    parked = R.plurals.queue_parked_reports,
                    discardParked = R.string.action_discard_parked_reports,
                    discardParkedTitle = R.string.discard_parked_reports_title,
                    name = R.string.reports_name,
                ),
                kind = ServiceKind.SITE_REPORTS,
                secret = SecretName.SITE_REPORTS_TOKEN,
                service = integrations.reports.service,
                configure = integrations.reports::configure,
                check = integrations.reports::check,
                remove = integrations.reports::remove,
            )
            SectionTitle(R.string.settings_history_title)
            val days = retention.closedHistoryDays
            Text(pluralStringResource(R.plurals.settings_history_body, days, days))
            UnusedTabsSetting(settings, days, onUnusedTabsChanged)
            SectionTitle(R.string.settings_display_title)
            ThemeSetting(settings)
            LightPagesSetting(settings)
            TabCounterSetting(settings)
            SectionTitle(R.string.settings_about_title)
            Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME))
            Text(stringResource(R.string.settings_engine, BuildConfig.SERVO_VERSION))
            SelectionContainer { Text(stringResource(R.string.settings_source, SOURCE_URL)) }
            SelectionContainer { Text(stringResource(R.string.settings_engine_source, BuildConfig.SERVO_SOURCE_URL)) }
            OutlinedButton(onClick = { showNotices = true }, modifier = Modifier.padding(top = 8.dp)) {
                Text(stringResource(R.string.notices_title))
            }
        }
    }
}

/** Opt-in: open tabs unused for the retention period close like history expires. */
@Composable
private fun UnusedTabsSetting(settings: BrowserSettings, days: Int, onChanged: () -> Unit) {
    val choice by settings.unusedTabs.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val scope = rememberCoroutineScope()
    val feedback = remember { PreferenceFeedback(scope) }
    val closing = choice == UnusedTabs.CLOSE
    // One accessibility node per row: TalkBack reads the label with the switch state.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)
            .toggleable(value = closing, role = Role.Switch) { enabled ->
                // Maintenance runs only after disk acknowledged the choice.
                feedback.choose({ settings.setUnusedTabs(if (enabled) UnusedTabs.CLOSE else UnusedTabs.KEEP) }) { onChanged() }
            },
    ) {
        Text(pluralStringResource(R.plurals.settings_close_unused_tabs, days, days), modifier = Modifier.weight(1f))
        Switch(checked = closing, onCheckedChange = null)
    }
    Text(stringResource(R.string.settings_close_unused_tabs_body), style = MaterialTheme.typography.bodySmall)
    if (feedback.failure) ChangeFailure()
}

/**
 * The app's colors: follow the system, or one theme whatever the system says. One choice
 * among three, so radio rows in a group, like the Karakeep list choice.
 */
@Composable
private fun ThemeSetting(settings: BrowserSettings) {
    val choice by settings.themeMode.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val scope = rememberCoroutineScope()
    val feedback = remember { PreferenceFeedback(scope) }
    Text(stringResource(R.string.settings_appearance), modifier = Modifier.semantics { heading() }.padding(top = 8.dp))
    Column(Modifier.selectableGroup()) {
        ThemeMode.entries.forEach { mode ->
            ListOption(themeModeLabel(mode), selected = mode == choice) {
                feedback.choose(write = { settings.setThemeMode(mode) })
            }
        }
    }
    if (feedback.failure) ChangeFailure()
}

/**
 * One switch, explained underneath: the choice only matters while pages are dark, and it leaves
 * pictures and pages with their own dark design alone.
 */
@Composable
private fun LightPagesSetting(settings: BrowserSettings) {
    val choice by settings.lightPagesInDark.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val scope = rememberCoroutineScope()
    val feedback = remember { PreferenceFeedback(scope) }
    val darken = choice == LightPagesInDark.DARKEN
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)
            .toggleable(value = darken, role = Role.Switch) { checked ->
                feedback.choose(
                    write = {
                        settings.setLightPagesInDark(if (checked) LightPagesInDark.DARKEN else LightPagesInDark.KEEP)
                    },
                )
            },
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_darken_pages))
            Text(
                stringResource(R.string.settings_darken_pages_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = darken, onCheckedChange = null)
    }
    if (feedback.failure) ChangeFailure()
}

/** One labeled switch controls the badge; the button still opens Recent either way. */
@Composable
private fun TabCounterSetting(settings: BrowserSettings) {
    val choice by settings.tabCounter.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val scope = rememberCoroutineScope()
    val feedback = remember { PreferenceFeedback(scope) }
    val shown = choice == TabCounter.SHOWN
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)
            .toggleable(value = shown, role = Role.Switch) { enabled ->
                feedback.choose(write = { settings.setTabCounter(if (enabled) TabCounter.SHOWN else TabCounter.HIDDEN) })
            },
    ) {
        Text(stringResource(R.string.settings_tab_counter), modifier = Modifier.weight(1f))
        Switch(checked = shown, onCheckedChange = null)
    }
    if (feedback.failure) ChangeFailure()
}

/** A failed preference write: the control snaps back and the user can try again. */
@Composable
private fun ChangeFailure() {
    Text(
        stringResource(R.string.home_change_failed),
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun themeModeLabel(mode: ThemeMode): String = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.appearance_system
        ThemeMode.LIGHT -> R.string.appearance_light
        ThemeMode.DARK -> R.string.appearance_dark
    },
)

/** Each service's own wording: an API key for Karakeep, an access token for Hister, a reporter token for site reports. */
private data class ServiceLabels(
    val title: Int,
    val explanation: Int,
    val urlHint: Int,
    val secret: Int,
    val secretSaved: Int,
    val secretMissing: Int,
    val secretInvalid: Int,
    val secretNotStored: Int,
    val rootInvalid: Int,
    val cleartextWarning: Int,
    val unauthorized: Int,
    val wrongAddress: Int,
    val removeBody: Int,
    val queue: Int,
    val queuePaused: Int,
    val resume: Int,
    /** Plurals: how many items wait for the previous main address. */
    val parked: Int,
    val discardParked: Int,
    val discardParkedTitle: Int,
    /** The service as a sentence names it; a product name is its [title]. */
    val name: Int = title,
)

/**
 * Save and Check connection for one service; each keeps a 48dp target. The row wraps instead of
 * overflowing: at large font scales two wide labels must not push a button off the screen.
 */
@Composable
internal fun ServiceActions(saveEnabled: Boolean, checkEnabled: Boolean, onSave: () -> Unit, onCheck: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        Button(onClick = onSave, enabled = saveEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.action_save_settings))
        }
        OutlinedButton(onClick = onCheck, enabled = checkEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.action_check_connection))
        }
    }
}

/**
 * One service form's configuration actions. A tap admits exactly one operation synchronously and
 * captures the edit generation at that moment; the caller captures the payload. A second tap
 * while it runs is ignored. A completion applies only while both generations are unchanged, so a
 * delayed result cannot clear or describe a newer form.
 */
internal class ServiceFormActions {
    private val lock = Any()
    private var admitted = false
    private var editGeneration = 0
    private var operationGeneration = 0

    /** Whether an operation is in flight; the form's action buttons wait for it. */
    var isBusy by mutableStateOf(false)
        private set

    /** A field was edited: a completion that started before this no longer owns the form. */
    fun edited() {
        synchronized(lock) { editGeneration++ }
    }

    /**
     * Admits the next operation at the click boundary, capturing the generations its completion
     * must still match. Returns null when another operation is already in flight.
     */
    fun admit(): Admission? = synchronized(lock) {
        if (admitted) return null
        admitted = true
        operationGeneration++
        isBusy = true
        Admission(operationGeneration, editGeneration)
    }

    /** Releases the admitted operation; a stale completion cannot release a newer one. */
    fun release(admission: Admission) = synchronized(lock) {
        if (operationGeneration == admission.operation) {
            admitted = false
            isBusy = false
        }
    }

    /**
     * Runs [action] and applies its result only while the form still has the edit generation and
     * the operation still has the generation captured at admission. Releases the admission in a
     * finally block, so a failure or cancellation leaves the form usable.
     */
    suspend fun <T> perform(admission: Admission, action: suspend () -> T, apply: (T) -> Unit) {
        try {
            complete(admission, action(), apply)
        } finally {
            release(admission)
        }
    }

    /** Applies [result] only while [admission]'s operation and edit generations are current. */
    fun <T> complete(admission: Admission, result: T, apply: (T) -> Unit) = synchronized(lock) {
        if (operationGeneration == admission.operation && editGeneration == admission.edit) {
            apply(result)
        }
    }

    /** The generations an admitted operation must still match when it finishes. */
    data class Admission(val operation: Int, val edit: Int)
}

/**
 * Server address and credential for one service. The credential is write-only: a saved one is
 * never shown again, only replaced. Checking the connection is read-only.
 */
@Composable
private fun ServiceSettings(
    integrations: Integrations,
    labels: ServiceLabels,
    kind: ServiceKind,
    secret: SecretName,
    service: Flow<ServiceEntity?>,
    /** Address, credential (null keeps the stored one), alternate address. */
    configure: suspend (String, String?, String?) -> Configured,
    check: suspend () -> ConnectionCheck?,
    remove: suspend () -> Unit,
    extra: @Composable (ServiceEntity) -> Unit = {},
) {
    val current by service.collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate)
    val jobs by remember(kind) {
        integrations.openJobs(kind)
            .map { open -> open.map { job -> QueueEntry(job, integrations.jobUrl(job)?.let(::displayHost)) } }
            // A capture payload can hold hundreds of kilobytes of page text: decode a pre-schema-6
            // row's address off the UI thread, once per job, never during composition.
            .flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(emptyList(), context = Dispatchers.Main.immediate)
    val parked by remember(kind) { integrations.parkedJobs(kind) }.collectAsStateWithLifecycle(emptyList(), context = Dispatchers.Main.immediate)
    // Null until edited: the field shows the stored address, and an edit survives rotation.
    var editedAddress by rememberSaveable { mutableStateOf<String?>(null) }
    val address = editedAddress ?: current?.baseUrl.orEmpty()
    var editedAlternate by rememberSaveable { mutableStateOf<String?>(null) }
    val alternate = editedAlternate ?: current?.alternateUrl.orEmpty()
    var credential by remember { mutableStateOf("") }
    var credentialSaved by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    // One configuration action at a time; a completion describes only the form it started from.
    val actions = remember { ServiceFormActions() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    LaunchedEffect(current) { credentialSaved = current?.let { integrations.hasCredential(secret, it) } == true }

    SectionTitle(labels.title)
    Text(stringResource(labels.explanation))
    OutlinedTextField(
        value = address,
        onValueChange = { editedAddress = it; actions.edited(); message = null },
        label = { Text(stringResource(R.string.karakeep_url)) },
        placeholder = { Text(stringResource(labels.urlHint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    OutlinedTextField(
        value = alternate,
        onValueChange = { editedAlternate = it; actions.edited(); message = null },
        label = { Text(stringResource(R.string.settings_alternate_url)) },
        placeholder = { Text(stringResource(R.string.settings_alternate_url_hint)) },
        supportingText = { Text(stringResource(R.string.settings_alternate_url_help)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = credential,
        onValueChange = { credential = it; actions.edited(); message = null },
        label = { Text(stringResource(labels.secret)) },
        supportingText = if (credentialSaved) ({ Text(stringResource(labels.secretSaved)) }) else null,
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    ServiceActions(
        saveEnabled = !actions.isBusy,
        checkEnabled = current != null && !actions.isBusy,
        onSave = {
            // A field edit can precede this tap without a recomposition in between.
            // Read the live drafts, then keep this payload even if the user edits again.
            val addressAtTap = editedAddress ?: address
            val alternateAtTap = editedAlternate ?: alternate
            val credentialAtTap = credential
            val admission = actions.admit() ?: return@ServiceActions
            scope.launchReporting(onFailure = { message = resources.getString(R.string.home_change_failed) }) {
                actions.perform(
                    admission,
                    action = { configure(addressAtTap, credentialAtTap.ifBlank { null }, alternateAtTap) },
                    apply = { result ->
                        message = describe(resources, labels, result)
                        if (result == Configured.Saved) {
                            editedAddress = null
                            editedAlternate = null
                            credential = ""
                        }
                    },
                )
            }.invokeOnCompletion { actions.release(admission) }
        },
        onCheck = {
            val admission = actions.admit() ?: return@ServiceActions
            message = resources.getString(R.string.check_running)
            scope.launchReporting(onFailure = { message = resources.getString(R.string.home_change_failed) }) {
                actions.perform(
                    admission,
                    action = { check() },
                    apply = { result -> message = result?.let { describe(resources, labels, it) } },
                )
            }.invokeOnCompletion { actions.release(admission) }
        },
    )
    if (current != null) {
        TextButton(onClick = { confirmRemove = true }, enabled = !actions.isBusy) {
            Text(stringResource(R.string.action_remove))
        }
    }
    // Removing cancels every unsent item for the service: say how many before doing it.
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.remove_service_title, stringResource(labels.name))) },
            text = { Text(pluralStringResource(labels.removeBody, jobs.size + parked.size, jobs.size + parked.size)) },
            confirmButton = {
                TextButton(onClick = {
                    val admission = actions.admit() ?: return@TextButton
                    confirmRemove = false
                    editedAddress = null
                    editedAlternate = null
                    scope.launchReporting(onFailure = { message = resources.getString(R.string.home_change_failed) }) {
                        actions.perform(
                            admission,
                            action = { remove() },
                            apply = { message = null },
                        )
                    }.invokeOnCompletion { actions.release(admission) }
                }) { Text(stringResource(R.string.action_remove)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    message?.let { Text(it, modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
    if (current?.roots?.any(ServiceUrls::isCleartext) == true) {
        Text(stringResource(labels.cleartextWarning), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
    }
    current?.let { extra(it) }

    Text(stringResource(labels.queue), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
    if (jobs.isEmpty() && parked.isEmpty()) Text(stringResource(R.string.queue_empty))
    jobs.forEach { entry -> QueueRow(integrations, labels, entry) }
    if (jobs.any { it.job.state == JobState.AUTH_REQUIRED }) {
        OutlinedButton(onClick = { integrations.resume(kind) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(labels.resume))
        }
    }
    // Saves and reports are parked by a main address change (captures are cancelled), each in its
    // own wording. They are never sent to the new address without this explicit choice.
    if (parked.isNotEmpty()) {
        val discardLabel = stringResource(labels.discardParked)
        Text(pluralStringResource(labels.parked, parked.size, parked.size), modifier = Modifier.padding(top = 8.dp))
        OutlinedButton(onClick = { integrations.sendParkedToCurrent(kind) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.action_send_to_current_address))
        }
        TextButton(
            onClick = { confirmDiscard = true },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = discardLabel },
        ) { Text(stringResource(R.string.action_discard)) }
    }
    // Discarding cannot be undone, and the saves or reports were the user's own: confirm first.
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(labels.discardParkedTitle)) },
            text = { Text(pluralStringResource(labels.parked, parked.size, parked.size)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    integrations.discardParked(kind)
                }) { Text(stringResource(R.string.action_discard)) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** The Karakeep list saves are added to. Its lists are read from the server when choosing. */
@Composable
private fun KarakeepListSetting(integrations: Integrations, service: ServiceEntity) {
    var choosing by remember { mutableStateOf<KarakeepLists?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<KarakeepRead<*>?>(null) }
    var serverChanged by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Text(stringResource(R.string.karakeep_list_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
    Text(stringResource(R.string.karakeep_list_explanation), style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(service.listName ?: stringResource(R.string.karakeep_list_none), modifier = Modifier.weight(1f))
        OutlinedButton(
            onClick = {
                loading = true
                failure = null
                serverChanged = false
                loadFailed = false
                scope.launchReporting(onFailure = { loading = false; loadFailed = true }) {
                    val lists = integrations.karakeepLists()
                    loading = false
                    if (lists?.read is KarakeepRead.Ok) choosing = lists else failure = lists?.read
                }
            },
            enabled = !loading,
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.karakeep_list_choose)) }
    }
    val problem = when {
        loadFailed -> stringResource(R.string.home_change_failed)
        serverChanged -> stringResource(R.string.karakeep_list_server_changed)
        else -> failure?.let { karakeepProblem(it) }
    }
    problem?.let { Text(it, modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) }

    choosing?.let { lists ->
        KarakeepListDialog(
            lists = (lists.read as KarakeepRead.Ok).value,
            selected = service.listId,
            onChoose = { list ->
                choosing = null
                scope.launchReporting(onFailure = { loadFailed = true }) {
                    serverChanged = !integrations.setKarakeepList(lists.fingerprint, list)
                }
            },
            onDismiss = { choosing = null },
        )
    }
}

/** One tap chooses: "No list" or one of the manual lists the user may add to. */
@Composable
private fun KarakeepListDialog(lists: List<KarakeepList>, selected: String?, onChoose: (KarakeepList?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.karakeep_list_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ListOption(stringResource(R.string.karakeep_list_none), selected == null) { onChoose(null) }
                lists.forEach { list -> ListOption(list.name, selected == list.id) { onChoose(list) } }
                if (lists.isEmpty()) Text(stringResource(R.string.karakeep_list_empty), modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ListOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Opt-in capture, its budget, and the sites that are never sent. */
@Composable
private fun HisterCaptureSettings(integrations: Integrations, service: ServiceEntity) {
    val hister = integrations.hister
    val exclusions by hister.exclusions.collectAsStateWithLifecycle(emptyList(), context = Dispatchers.Main.immediate)
    val queued by hister.queuedBytes.collectAsStateWithLifecycle(0L, context = Dispatchers.Main.immediate)
    val budgetReached by hister.captureBudgetReached.collectAsStateWithLifecycle(false, context = Dispatchers.Main.immediate)
    var site by rememberSaveable { mutableStateOf("") }
    var includeSubdomains by rememberSaveable { mutableStateOf(true) }
    var problem by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val subdomains = stringResource(R.string.hister_exclusion_subdomains)

    // One accessibility node per row: TalkBack reads the label with the switch state.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp)
            .toggleable(value = service.captureEnabled, role = Role.Switch) { enabled ->
                failure = false
                scope.launchReporting(onFailure = { failure = true }) { hister.setCaptureEnabled(enabled) }
            },
    ) {
        Text(stringResource(R.string.hister_capture), modifier = Modifier.weight(1f))
        Switch(checked = service.captureEnabled, onCheckedChange = null)
    }
    Text(stringResource(R.string.hister_capture_explanation), style = MaterialTheme.typography.bodySmall)
    if (failure) ChangeFailure()
    val size = Formatter.formatShortFileSize(context, queued)
    Text(
        if (budgetReached) stringResource(R.string.hister_capture_paused_budget, size) else stringResource(R.string.hister_queue_size, size),
        modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )

    Text(stringResource(R.string.hister_exclusions), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
    exclusions.forEach { exclusion ->
        val site = HostNames.forDisplay(exclusion.host)
        val label = if (exclusion.includeSubdomains) "$site ($subdomains)" else site
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            IconButton(onClick = {
                failure = false
                scope.launchReporting(onFailure = { failure = true }) { hister.removeExclusion(exclusion.host) }
            }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.hister_exclusion_remove, site))
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = site,
            onValueChange = { site = it; problem = false },
            placeholder = { Text(stringResource(R.string.hister_exclusion_hint)) },
            singleLine = true,
            isError = problem,
            supportingText = if (problem) ({ Text(stringResource(R.string.hister_exclusion_invalid)) }) else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = {
            failure = false
            scope.launchReporting(onFailure = { failure = true }) {
                if (hister.addExclusion(site, includeSubdomains)) site = "" else problem = true
            }
        }) { Text(stringResource(R.string.hister_exclusion_add)) }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.heightIn(min = 48.dp).toggleable(value = includeSubdomains, role = Role.Checkbox) { includeSubdomains = it },
    ) {
        Checkbox(checked = includeSubdomains, onCheckedChange = null)
        Text(stringResource(R.string.hister_exclusion_subdomains))
    }
}

/** One queued job and the address shown for it; a legacy row's payload is decoded with the flow, off the UI thread. */
private data class QueueEntry(val job: OutboxJobEntity, val address: String?)

@Composable
private fun QueueRow(integrations: Integrations, labels: ServiceLabels, entry: QueueEntry) {
    val job = entry.job
    val error = job.error.orEmpty()
    val state = when (job.state) {
        JobState.PENDING, JobState.RUNNING -> stringResource(R.string.queue_pending)
        JobState.RETRY_WAIT -> stringResource(R.string.queue_retry, error)
        JobState.AUTH_REQUIRED -> stringResource(labels.queuePaused, error)
        else -> stringResource(R.string.queue_failed, error)
    }
    Column(Modifier.padding(vertical = 4.dp)) {
        // The row's url column, never a payload decode in composition; a row with no usable
        // address is named explicitly rather than by its raw dedupe key or report id.
        Text(entry.address ?: stringResource(R.string.queue_unknown_page), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(state, style = MaterialTheme.typography.bodySmall)
        // A paused item can be dropped on its own: "Resume all" is not the only way out.
        if (job.state in ACTIONABLE_STATES) {
            Row {
                TextButton(onClick = { integrations.retry(job.id) }) { Text(stringResource(R.string.action_retry)) }
                TextButton(onClick = { integrations.discard(job.id) }) { Text(stringResource(R.string.action_discard)) }
            }
        }
    }
}

private fun describe(resources: Resources, labels: ServiceLabels, result: Configured): String = when (result) {
    Configured.Saved -> resources.getString(R.string.settings_saved)
    Configured.MissingCredential -> resources.getString(labels.secretMissing)
    Configured.InvalidCredential -> resources.getString(labels.secretInvalid)
    Configured.CredentialNotStored -> resources.getString(R.string.settings_credential_not_stored)
    is Configured.InvalidRoot -> resources.getString(
        when {
            result.problem == ServiceRootProblem.HAS_CREDENTIALS_OR_QUERY -> R.string.settings_root_query
            result.field == AddressField.ALTERNATE -> R.string.settings_alternate_invalid
            else -> labels.rootInvalid
        },
    )
}

private fun describe(resources: Resources, labels: ServiceLabels, check: ConnectionCheck): String = when (check) {
    is ConnectionCheck.Connected -> resources.getString(R.string.check_connected)
    ConnectionCheck.Unauthorized -> resources.getString(labels.unauthorized)
    ConnectionCheck.CredentialMissing -> resources.getString(labels.secretNotStored)
    is ConnectionCheck.WrongAddress -> resources.getString(labels.wrongAddress, check.status)
    is ConnectionCheck.ServerError -> resources.getString(R.string.check_server_error, check.status)
    is ConnectionCheck.Unreachable -> resources.getString(R.string.check_unreachable, check.category)
}

@Composable
fun SectionTitle(label: Int) {
    Text(
        stringResource(label),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 24.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** The page's address and what the engine can say about its connection. */
@Composable
fun PageInfoDialog(url: String, onDismiss: () -> Unit) {
    val connection = when (PageConnection.of(url)) {
        PageConnection.HTTPS -> R.string.page_info_https
        PageConnection.CLEARTEXT -> R.string.page_info_http
        PageConnection.NONE -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
        title = { Text(displayHost(url)) },
        text = {
            // Scrolls: Page info is where a long address is read in full, and the dialog bounds
            // its text to the screen, so at a large font the address and the connection below it
            // would otherwise be cut off.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.page_info_address), style = MaterialTheme.typography.labelLarge)
                SelectionContainer { Text(url) }
                connection?.let {
                    Text(
                        stringResource(R.string.page_info_connection),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Text(stringResource(it))
                }
            }
        },
    )
}
