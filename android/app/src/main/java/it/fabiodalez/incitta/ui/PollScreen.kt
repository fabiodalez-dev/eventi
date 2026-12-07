package it.fabiodalez.incitta.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.appContainer
import it.fabiodalez.incitta.data.ApiException
import it.fabiodalez.incitta.data.Occurrence
import it.fabiodalez.incitta.data.Poll
import it.fabiodalez.incitta.data.PollOption
import it.fabiodalez.incitta.data.PollRules
import it.fabiodalez.incitta.data.PollsApi
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.requestFailureMessage
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun rememberPollsApi(session: Session?): PollsApi {
    val container = appContainer()
    return remember(session?.token) { container.polls(session?.token) }
}

/**
 * Un sondaggio fra amici, aperto dal link o appena creato: le date in ordine
 * di preferenza con chi le ha scelte, il proprio voto, il link da passare.
 * Chi ha proposto può chiuderlo prima, chi ha votato può uscire.
 */
@Composable
internal fun PollScreen(
    token: String,
    session: Session?,
    padding: PaddingValues,
    onBack: () -> Unit,
    onOpenEvent: (String) -> Unit,
    onLogin: () -> Unit,
    onEmailConfirmed: () -> Unit = {},
) {
    val api = rememberPollsApi(session)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var poll by remember(token, session?.token) { mutableStateOf<Poll?>(null) }
    var missing by remember(token) { mutableStateOf(false) }
    var unverified by remember(session?.token, session?.user?.emailVerified) { mutableStateOf(session?.user?.emailVerified == false) }
    var busy by remember(token, session?.token) { mutableStateOf(false) }
    var error by remember(token, session?.token) { mutableStateOf<String?>(null) }
    var message by remember(token, session?.token) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirmClose by rememberSaveable(token) { mutableStateOf(false) }
    val closedText = stringResource(R.string.polls_closed_done)
    val leftText = stringResource(R.string.polls_left)
    val copiedText = stringResource(R.string.polls_copied)
    val sentText = stringResource(R.string.email_verification_sent)
    val chooser = stringResource(R.string.polls_share_chooser)

    /* Un sondaggio è la stessa risposta per tutti: 404 vuol dire che non c'è più, 403 in lettura che l'email non è confermata. */
    suspend fun load() {
        try { poll = api.show(token); missing = false; unverified = false }
        catch (e: ApiException) {
            when (e.status) {
                404 -> { poll = null; missing = true }
                403 -> { poll = null; unverified = true }
                else -> throw e
            }
        }
    }

    fun action(done: String? = null, block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; error = null; message = null
            try { block(); message = done }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = requestFailureMessage(e)
                /* Chiuso, pieno o con una data ritirata mentre si guardava: si mostra com'è adesso, e il perché resta scritto. */
                if (e is ApiException && e.status in setOf(404, 409, 422)) {
                    try { load() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                }
            }
            finally { busy = false }
        }
    }

    BackHandler(onBack = onBack)
    LaunchedEffect(token, session?.token, session?.user?.emailVerified, reload) {
        if (session == null || unverified) return@LaunchedEffect
        busy = true; error = null
        try { load() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = requestFailureMessage(e) }
        finally { busy = false }
    }

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.collections_back_app)) }
        val current = poll
        Text(stringResource(R.string.polls_label), color = Acid, style = MaterialTheme.typography.labelLarge)
        if (session == null) {
            Text(stringResource(R.string.polls_login_body))
            Button(onClick = onLogin, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.collections_login)) }
            return@Column
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        message?.let { Text(it, color = Acid) }
        when {
            unverified -> {
                Text(stringResource(R.string.polls_verify_body))
                EmailVerificationPrompt(busy, onResend = { action(sentText) { api.resendVerification() } },
                    onConfirmed = { unverified = false; message = null; onEmailConfirmed(); reload++ })
            }
            missing -> Text(stringResource(R.string.polls_missing), color = Muted)
            current == null -> if (error != null) OutlinedButton(onClick = { reload++ }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.collections_retry)) }
            else -> {
                val zone = personalZone(current.event.timezone)
                Text(stringResource(R.string.polls_title, current.event.title), style = MaterialTheme.typography.headlineLarge)
                current.event.venue?.let { Text(it, color = Muted) }
                Text(if (current.open) stringResource(R.string.polls_open_until, pollDay(current.closesAt, zone)) else stringResource(R.string.polls_closed), style = MaterialTheme.typography.titleMedium)
                current.note?.takeIf(String::isNotBlank)?.let { Text(stringResource(R.string.polls_note_quote, it)) }
                if (current.open) Text(stringResource(R.string.polls_lead), color = Muted)
                OutlinedButton(onClick = { onOpenEvent(current.event.slug) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.polls_open_event)) }
                HorizontalDivider(color = Rule)
                Text(pluralStringResource(R.plurals.polls_participants, current.participants, current.participants), color = Muted)
                current.options.forEach { option ->
                    PollOptionRow(option, pollDate(option.startsAt, zone), option.id == current.favourite?.id, current.open, !busy) {
                        action { poll = api.vote(token, option.id, !option.mine) }
                    }
                }
                TextButton(onClick = { message = null; reload++ }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.polls_refresh)) }

                Text(stringResource(R.string.polls_share), style = MaterialTheme.typography.titleMedium)
                Text(current.url, color = Muted)
                val title = stringResource(R.string.polls_title, current.event.title)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { copyLink(context, title, current.url); message = copiedText }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.collections_copy)) }
                    Button(onClick = { shareLink(context, chooser, title, "$title\n${current.url}") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.collections_share)) }
                }
                if (current.voted) TextButton(onClick = { action(leftText) { poll = api.leave(token) } }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.polls_leave)) }
                if (current.open && current.isOwner) TextButton(onClick = { confirmClose = true }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.polls_close), color = Danger) }
                if (confirmClose) AlertDialog(
                    onDismissRequest = { confirmClose = false },
                    title = { Text(stringResource(R.string.polls_close_title)) },
                    text = { Text(stringResource(R.string.polls_close_body)) },
                    confirmButton = { TextButton(onClick = { confirmClose = false; action(closedText) { poll = api.close(token) } }) { Text(stringResource(R.string.polls_close_confirm), color = Danger) } },
                    dismissButton = { TextButton(onClick = { confirmClose = false }) { Text(stringResource(R.string.collections_cancel)) } },
                )
            }
        }
    }
}

@Composable
private fun PollOptionRow(option: PollOption, date: String, favourite: Boolean, open: Boolean, enabled: Boolean, onVote: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("poll-option-${option.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(date, style = MaterialTheme.typography.titleMedium)
        if (favourite) Text(stringResource(R.string.polls_favourite), color = Acid, style = MaterialTheme.typography.labelMedium)
        Text(if (option.count == 0) stringResource(R.string.polls_nobody) else option.voters.joinToString(", "), color = Muted)
        if (open) {
            val label = stringResource(if (option.mine) R.string.polls_voted_label else R.string.polls_vote_label, date)
            val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("poll-vote-${option.id}").semantics { contentDescription = label; selected = option.mine }
            if (option.mine) OutlinedButton(onClick = onVote, enabled = enabled, modifier = modifier) { Text(stringResource(R.string.polls_voted)) }
            else Button(onClick = onVote, enabled = enabled, modifier = modifier) { Text(stringResource(R.string.polls_vote)) }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp), color = Rule)
    }
}

/**
 * «Proponi le date agli amici», dalla scheda di un evento con più date: quali
 * date, due parole per chi riceve il link, il giorno in cui si chiude. Le
 * prime tre date sono già scelte, come sul sito.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProposeDatesSheet(session: Session?, occurrences: List<Occurrence>, timezone: String?, onDismiss: () -> Unit, onLogin: () -> Unit, onEmailConfirmed: () -> Unit, onCreated: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ProposeDatesForm(session, occurrences, timezone, onDismiss, onLogin, onEmailConfirmed, onCreated)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProposeDatesForm(session: Session?, occurrences: List<Occurrence>, timezone: String?, onDismiss: () -> Unit, onLogin: () -> Unit, onEmailConfirmed: () -> Unit, onCreated: (String) -> Unit) {
    val api = rememberPollsApi(session)
    val scope = rememberCoroutineScope()
    val zone = personalZone(timezone)
    var chosen by rememberSaveable { mutableStateOf(occurrences.take(3).map(Occurrence::occurrenceId).toLongArray()) }
    var note by rememberSaveable { mutableStateOf("") }
    var closes by rememberSaveable { mutableStateOf(LocalDate.now(zone).plusWeeks(1).toString()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var unverified by remember(session?.token, session?.user?.emailVerified) { mutableStateOf(session?.user?.emailVerified == false) }
    var sent by remember { mutableStateOf(false) }

    fun action(block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                /* Creare un sondaggio chiede solo un account confermato: un 403 qui vuol dire quello. */
                if (e is ApiException && e.status == 403) unverified = true else error = requestFailureMessage(e)
            }
            finally { busy = false }
        }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.polls_create), style = MaterialTheme.typography.titleLarge)
        if (session == null) {
            Text(stringResource(R.string.polls_create_login), color = Muted)
            Button(onClick = { onDismiss(); onLogin() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.collections_login)) }
            return@Column
        }
        if (unverified) {
            Text(stringResource(R.string.polls_verify_body))
            if (sent) Text(stringResource(R.string.email_verification_sent), color = Acid)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            EmailVerificationPrompt(busy, onResend = { action { api.resendVerification(); sent = true } },
                onConfirmed = { unverified = false; sent = false; error = null; onEmailConfirmed() })
            return@Column
        }
        Text(stringResource(R.string.polls_create_hint, PollRules.MIN_DATES, PollRules.MAX_DATES), color = Muted)
        occurrences.forEach { occurrence ->
            val id = occurrence.occurrenceId
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("poll-date-$id").toggleable(id in chosen, enabled = !busy, role = Role.Checkbox) { on ->
                    chosen = if (on) chosen + id else chosen.filter { it != id }.toLongArray()
                },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(checked = id in chosen, onCheckedChange = null, enabled = !busy)
                Text(pollDate(occurrence.startsAt, zone))
            }
        }
        OutlinedTextField(note, { note = it.take(PollRules.NOTE_LENGTH) }, label = { Text(stringResource(R.string.polls_note)) }, enabled = !busy, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.polls_closes_at), style = MaterialTheme.typography.titleSmall)
        OutlinedButton(onClick = { picking = true }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(LocalDate.parse(closes).format(pollDayFormatter)) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            enabled = !busy && chosen.size in PollRules.MIN_DATES..PollRules.MAX_DATES,
            onClick = { action { onCreated(api.create(occurrences.map(Occurrence::occurrenceId).filter { it in chosen }, note, closes).token) } },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.polls_submit)) }
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text(stringResource(R.string.collections_cancel)) }
    }
    if (picking) {
        val today = LocalDate.now(zone)
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = LocalDate.parse(closes).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = PollRules.closingDayAllowed(Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate(), today)
            },
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = {
                picker.selectedDateMillis?.let { closes = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() }
                picking = false
            }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.collections_cancel)) } },
        ) { DatePicker(state = picker) }
    }
}

private val pollDateFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM, HH:mm", Locale.ITALIAN)
private val pollDayFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ITALIAN)

/** Le ore sono quelle della città dell'evento, anche su un telefono in un altro fuso. */
internal fun pollDate(value: String, zone: ZoneId): String = runCatching {
    OffsetDateTime.parse(value).atZoneSameInstant(zone).format(pollDateFormatter).replaceFirstChar { it.uppercase() }
}.getOrDefault(value.take(10))

internal fun pollDay(value: String, zone: ZoneId): String = runCatching {
    OffsetDateTime.parse(value).atZoneSameInstant(zone).format(pollDayFormatter)
}.getOrDefault(value.take(10))
