package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.fabiodalez.incitta.data.*
import it.fabiodalez.incitta.ui.management.common.FormErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** Quello che la persona ha scritto o aperto nella conversazione: resta nello stato salvato. */
@Serializable
internal data class CarpoolChatForm(
    val text: String = "",
    val settingsOpen: Boolean = false,
    /** Il messaggio che si sta segnalando, con il testo della segnalazione. */
    val reporting: Long? = null,
    val reportBody: String = "",
)

internal data class CarpoolChatUi(
    val guest: Boolean,
    val form: CarpoolChatForm,
    val data: CarpoolChatPage? = null,
    val messages: List<RideMessage> = emptyList(),
    val busy: Boolean = false,
    val errors: FormErrors = FormErrors.None,
    /** Falso quando la pagina più vecchia letta non era piena: non ci sono altri messaggi prima. */
    val previousAvailable: Boolean = true,
    /** Cresce ogni volta che la conversazione deve scendere all'ultimo messaggio. */
    val toEnd: Int = 0,
    /** Dopo un proprio invio si scende con l'animazione, altrimenti di colpo. */
    val animateToEnd: Boolean = false,
)

/*
 * La conversazione di una richiesta di posto («chats/7»).
 *
 * Finché la schermata è in primo piano (`resumed`/`paused`, chiamati dalla
 * vista) rilegge i messaggi nuovi ogni cinque secondi, raddoppiando l'attesa
 * fino a un minuto quando il server non risponde. I messaggi letti si
 * segnano sul server quando l'ultimo è davvero visibile (`visible`), e se
 * non riesce ci riprova al giro dopo.
 *
 * La vista dice anche se l'elenco è in fondo (`atEnd`): un messaggio nuovo
 * porta in fondo solo chi c'era già, non chi sta rileggendo più su.
 */
internal class CarpoolChatViewModel(private val api: CarpoolApi?, private val saved: SavedStateHandle) : ViewModel() {
    val route = CarpoolRoute(saved.get<String>(CarpoolPageViewModel.ROUTE).orEmpty())
    private val id: String = route.id
    private val chatId: Long = route.id.toLongOrNull() ?: 0

    private val _state = MutableStateFlow(
        CarpoolChatUi(
            guest = api == null,
            form = saved.get<String>(FORM)?.let { runCatching { ScreenStateJson.decodeFromString(CarpoolChatForm.serializer(), it) }.getOrNull() } ?: CarpoolChatForm(),
            errors = FormErrors(saved.get<String>(ERROR), saved.get<String>(FIELD_ERRORS)?.let { runCatching { ScreenStateJson.decodeFromString(StringMap, it) }.getOrNull() } ?: emptyMap()),
        ),
    )
    val state: StateFlow<CarpoolChatUi> = _state.asStateFlow()

    private var initial = true
    private var atEnd = true
    private var readThrough = 0L
    private var visibleLast = 0L
    private var polling: Job? = null
    private var marking: Job? = null

    private fun set(change: (CarpoolChatUi) -> CarpoolChatUi) {
        val before = _state.value
        val after = change(before)
        _state.value = after
        if (after.form != before.form) saved[FORM] = ScreenStateJson.encodeToString(CarpoolChatForm.serializer(), after.form)
        if (after.errors != before.errors) {
            saved[ERROR] = after.errors.general
            saved[FIELD_ERRORS] = ScreenStateJson.encodeToString(StringMap, after.errors.fields)
        }
    }

    fun edit(change: (CarpoolChatForm) -> CarpoolChatForm) = set { it.copy(form = change(it.form)) }

    /** La schermata è in primo piano: parte (o riparte) la lettura periodica. */
    fun resumed() {
        if (api == null || polling?.isActive == true) return
        polling = viewModelScope.launch {
            var backoff = POLL_MILLIS
            while (isActive) {
                try {
                    receive()
                    /* Una lettura riuscita toglie l'errore in cima (era della rete), non quello sotto il campo del messaggio: resta finché non si rimanda. */
                    set { it.copy(errors = it.errors.copy(general = null)) }
                    backoff = POLL_MILLIS
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    backoff = (backoff * 2).coerceAtMost(MAX_POLL_MILLIS)
                    /* Conversazione chiusa, non più leggibile o sessione finita: quello che c'era a schermo non si mostra più. */
                    val gone = e is ApiException && e.status in listOf(401, 403, 404)
                    set { it.copy(errors = FormErrors(general = requestFailureMessage(e)), data = if (gone) null else it.data, messages = if (gone) emptyList() else it.messages) }
                }
                delay(backoff)
            }
        }
    }

    /** La schermata non è più in primo piano: niente letture a vuoto. */
    fun paused() {
        polling?.cancel()
        polling = null
    }

    /** Vero quando l'elenco è in fondo: lo dice la vista a ogni cambio. */
    fun atEnd(value: Boolean) { atEnd = value }

    /** L'ultimo messaggio, quando è in vista (0 se non lo è): da lì in su la conversazione è letta. */
    fun visible(lastId: Long) {
        visibleLast = lastId
        markRead()
    }

    private fun markRead() {
        val api = api ?: return
        val last = visibleLast
        if (last <= readThrough || marking?.isActive == true) return
        marking = viewModelScope.launch {
            try {
                api.preferences(chatId, RideChatPreferencesBody(readThroughId = last))
                readThrough = last
                CommunityUpdates.changed()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                /* A later visible poll retries. */
            }
        }
    }

    /** Legge i messaggi nuovi, oppure (con `before`) la pagina che precede quelli già letti. */
    private suspend fun receive(before: Long? = null) {
        val api = api ?: return
        val wasAtEnd = atEnd
        val known = _state.value.messages
        val page: CarpoolChatPage = api.page("chats/$id?" + if (before != null) "before=$before" else "after=${known.lastOrNull()?.id ?: 0}")
        val merged = (known + page.messages).distinctBy { it.id }.sortedBy { it.id }
        val full = page.messages.size == PAGE_SIZE
        val older = before != null || initial
        val down = before == null && (initial || wasAtEnd) && merged.isNotEmpty()
        if (down) initial = false
        set {
            it.copy(data = page, messages = merged, previousAvailable = if (older) full else it.previousAvailable,
                toEnd = if (down) it.toEnd + 1 else it.toEnd, animateToEnd = false)
        }
        markRead()
    }

    /* Un'azione alla volta; `form` e `fields` come in `CarpoolPageViewModel.work`. */
    private fun run(form: String = "", fields: Set<String> = emptySet(), action: suspend (CarpoolApi) -> Unit) {
        val api = api ?: return
        if (_state.value.busy) return
        set { it.copy(busy = true, errors = FormErrors.None) }
        viewModelScope.launch {
            try {
                action(api)
                CommunityUpdates.changed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val found = FormErrors.from(e, fields)
                set { it.copy(errors = found.copy(fields = found.fields.mapKeys { (key, _) -> "$form.$key" })) }
            } finally {
                set { it.copy(busy = false) }
            }
        }
    }

    fun retry() = run { receive() }

    fun older() {
        val first = _state.value.messages.firstOrNull()?.id ?: return
        run { receive(first) }
    }

    /** Manda il messaggio scritto. Il testo si svuota solo quando il server l'ha preso. */
    fun send() {
        val text = _state.value.form.text.trim()
        if (text.isEmpty()) return
        run("message", setOf("body")) { api ->
            api.send("chats/$id/send", CarpoolTextBody(text))
            edit { it.copy(text = "") }
            receive()
            if (_state.value.messages.isNotEmpty()) set { it.copy(toEnd = it.toEnd + 1, animateToEnd = true) }
        }
    }

    fun mute(muted: Boolean) = run { api ->
        api.preferences(chatId, RideChatPreferencesBody(muted = muted))
        receive()
    }

    fun archive(archived: Boolean) = run { api ->
        api.preferences(chatId, RideChatPreferencesBody(archived = archived))
        receive()
    }

    fun startReport(messageId: Long) = edit { it.copy(reporting = messageId, reportBody = "") }

    fun closeReport() { if (!_state.value.busy) edit { it.copy(reporting = null) } }

    /** Segnala alla redazione il messaggio scelto: da qui si resta nella conversazione. */
    fun sendReport() {
        val current = _state.value
        val messageId = current.form.reporting ?: return
        run("report", setOf("body", "reason")) { api ->
            api.send("reports", CarpoolReportBody("harassment", current.form.reportBody.trim(), requestId = current.data?.ride?.id, messageId = messageId))
            edit { it.copy(reporting = null) }
        }
    }

    companion object {
        const val POLL_MILLIS = 5_000L
        const val MAX_POLL_MILLIS = 60_000L
        private const val PAGE_SIZE = 50
        private const val FORM = "form"
        private const val ERROR = "error"
        private const val FIELD_ERRORS = "fieldErrors"
        private val StringMap = MapSerializer(String.serializer(), String.serializer())
    }
}
