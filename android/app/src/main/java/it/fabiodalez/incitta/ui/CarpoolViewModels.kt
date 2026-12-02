package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.fabiodalez.incitta.data.*
import it.fabiodalez.incitta.ui.management.common.FormErrors
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/*
 * I passaggi in auto, un ViewModel per schermata.
 *
 * Fino alla 1.32.0 `CarpoolScreen` faceva tutto da sé: una pila di indirizzi
 * («offers/12», «occurrences/5?zone=…»), la rete da `rememberCoroutineScope`
 * e lo stato in `remember`, con le risposte lette come `JsonObject`. Una
 * rotazione perdeva il modulo compilato e l'esito, e niente si poteva
 * provare sulla JVM.
 *
 * Gli indirizzi sono rimasti gli stessi (arrivano così dagli avvisi e dai
 * collegamenti del sito, `CommunityDestination`): ogni voce della pila è un
 * indirizzo, e ha il suo ViewModel del tipo giusto per quella schermata.
 * Quello che vale per tutte sta in [CarpoolPageViewModel]:
 *
 * - legge la pagina dal server nel suo modello tipizzato;
 * - tiene nel `SavedStateHandle` quello che la persona ha scritto o scelto
 *   (il modulo, come JSON) e l'esito mostrato (errore generale, errori sotto
 *   i campi, la schermata a cui andare): dopo una rotazione o la morte del
 *   processo la schermata torna com'era;
 * - un'azione parte una volta sola (`busy` si alza prima di lanciare la
 *   coroutine, e `CarpoolApi` rimanda la stessa `request_key` se la stessa
 *   azione riparte dopo un errore di rete);
 * - gli errori di convalida del server (422 con `fields`) vanno sotto il
 *   campo del modulo che li ha causati, il resto in cima;
 * - le chiamate vivono nel `viewModelScope`: uscendo dalla schermata si
 *   annullano, e con loro la richiesta HTTP.
 */

/** Il JSON con cui i moduli stanno nello stato salvato. */
internal val ScreenStateJson = Json { ignoreUnknownKeys = true }

/** Un indirizzo interno dei passaggi, come «offers/12?page=2». */
internal class CarpoolRoute(val raw: String) {
    val path: String = raw.substringBefore('?')
    val parts: List<String> = path.split('/')
    val kind: String = parts.first()
    val id: String = parts.getOrElse(1) { "" }
    /** La conversazione di una richiesta («chats/7»); «chats» da solo è l'elenco. */
    val isChat: Boolean = kind == "chats" && parts.size == 2
    /** L'indirizzo dell'API che dà i dati di questa schermata. */
    val endpoint: String = when (kind) {
        "create" -> "occurrences/$id/offer"
        "edit" -> "offers/$id"
        else -> raw
    }

    fun param(name: String): String? =
        raw.substringAfter('?', "").split('&').firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

    /** Lo stesso indirizzo su un'altra pagina di uno dei suoi elenchi (`page`, `requests_page`, …). */
    fun withPage(key: String, page: Int): String {
        val query = raw.substringAfter('?', "").split('&').filter { it.isNotBlank() && !it.startsWith("$key=") }
        return path + "?" + (query + "$key=$page").joinToString("&")
    }
}

/** Dove porta il risultato di un'azione: la schermata della cosa appena creata o cambiata. */
internal fun CarpoolChange.destination(): String? = when (entity) {
    "offer" -> "offers/$id"
    "request" -> "requests/$id"
    "case" -> "cases/$id"
    else -> null
}

/** Il passo che lo stato di un'offerta permette al suo conducente: pubblicare una bozza, chiudere un'offerta aperta, riaprirne una chiusa. */
internal fun RideOffer.nextStep(): String = when (status) {
    "draft" -> "publish"
    "open" -> "close"
    else -> "reopen"
}

/** Maggiore età e regole: quello che manca a chi non può ancora usare i passaggi. */
@Serializable
internal data class CarpoolGateForm(val adult: Boolean = false, val terms: Boolean = false)

/** Una segnalazione alla redazione, aperta sotto la cosa che riguarda. */
@Serializable
internal data class CarpoolReportForm(val open: Boolean = false, val reason: String = "other", val body: String = "")

/** Le schermate senza niente da compilare. */
@Serializable
internal data object CarpoolNoForm

internal data class CarpoolUi<D, F>(
    /** Senza una sessione non si chiede nulla al server: la schermata invita ad accedere. */
    val guest: Boolean,
    val form: F,
    val data: D? = null,
    /** Una lettura o un'azione in corso: i pulsanti aspettano. */
    val busy: Boolean = false,
    /** `general` in cima alla schermata; `fields` sotto i campi, con il nome del modulo davanti (`offer.zone`). */
    val errors: FormErrors = FormErrors.None,
    val gate: CarpoolGateForm = CarpoolGateForm(),
    val reports: Map<String, CarpoolReportForm> = emptyMap(),
    /** La schermata a cui andare dopo un'azione riuscita; chi la apre chiama `navigated()`. */
    val navigate: String? = null,
    /** Un indirizzo da aprire fuori da qui (il contenuto di un avviso); chi lo apre chiama `opened()`. */
    val open: String? = null,
)

internal abstract class CarpoolPageViewModel<D : Any, F : Any>(
    protected val api: CarpoolApi?,
    private val saved: SavedStateHandle,
    private val formType: KSerializer<F>,
    emptyForm: F,
) : ViewModel() {
    val route = CarpoolRoute(saved.get<String>(ROUTE).orEmpty())

    private val _state = MutableStateFlow(
        CarpoolUi<D, F>(
            guest = api == null,
            form = restored(FORM, formType) ?: emptyForm,
            errors = FormErrors(saved.get<String>(ERROR), restored(FIELD_ERRORS, StringMap) ?: emptyMap()),
            gate = restored(GATE, CarpoolGateForm.serializer()) ?: CarpoolGateForm(),
            reports = restored(REPORTS, ReportMap) ?: emptyMap(),
            navigate = saved[NAVIGATE],
        ),
    )
    val state: StateFlow<CarpoolUi<D, F>> = _state.asStateFlow()

    private var started = false
    /* Vero quando la persona è su un'altra schermata: la risposta di un'azione rimasta in viaggio non la sposta più. */
    private var away = false
    private var reading: Job? = null

    /** La pagina, letta dal server. */
    protected abstract suspend fun read(api: CarpoolApi): D

    /** Riempie il modulo con i dati appena letti, quando serve: la prima volta, o se sul server sono cambiati. */
    protected open fun seed(data: D, form: F): F = form

    private fun <T> restored(key: String, type: KSerializer<T>): T? =
        saved.get<String>(key)?.let { runCatching { ScreenStateJson.decodeFromString(type, it) }.getOrNull() }

    /* Lo stato nuovo, e nello stato salvato solo le parti cambiate. */
    protected fun set(change: (CarpoolUi<D, F>) -> CarpoolUi<D, F>) {
        val before = _state.value
        val after = change(before)
        _state.value = after
        if (after.form != before.form) saved[FORM] = ScreenStateJson.encodeToString(formType, after.form)
        if (after.gate != before.gate) saved[GATE] = ScreenStateJson.encodeToString(CarpoolGateForm.serializer(), after.gate)
        if (after.reports != before.reports) saved[REPORTS] = ScreenStateJson.encodeToString(ReportMap, after.reports)
        if (after.errors != before.errors) {
            saved[ERROR] = after.errors.general
            saved[FIELD_ERRORS] = ScreenStateJson.encodeToString(StringMap, after.errors.fields)
        }
        if (after.navigate != before.navigate) saved[NAVIGATE] = after.navigate
    }

    /**
     * La schermata è davanti alla persona. La prima volta legge la pagina
     * (tenendo l'esito ritrovato nello stato salvato); tornandoci da
     * un'altra schermata la rilegge da capo, come quando la si apre. Dopo
     * una rotazione non succede niente: era già qui.
     */
    fun shown() {
        if (started && !away) return
        val returning = started
        started = true
        away = false
        if (returning) set { it.copy(errors = FormErrors.None, navigate = null) }
        load()
    }

    /** La persona è andata su un'altra schermata (non una rotazione). */
    fun left() {
        away = true
        set { it.copy(navigate = null) }
    }

    /** «Riprova» dopo un errore. */
    fun retry() {
        set { it.copy(errors = FormErrors.None) }
        load()
    }

    private fun load() {
        val api = api ?: return
        reading?.cancel()
        set { it.copy(data = null, busy = true) }
        reading = viewModelScope.launch {
            try {
                receive(read(api))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                set { it.copy(errors = FormErrors(general = requestFailureMessage(e))) }
            } finally {
                /* Annullata da una lettura più nuova: `busy` è suo, non si tocca. */
                if (isActive) set { it.copy(busy = false) }
            }
        }
    }

    private fun receive(data: D) = set { it.copy(data = data, form = seed(data, it.form)) }

    /** Rilegge la pagina dentro un'azione, senza togliere quella che c'è. */
    protected suspend fun reload(api: CarpoolApi) = receive(read(api))

    fun edit(change: (F) -> F) = set { it.copy(form = change(it.form)) }

    fun gate(change: (CarpoolGateForm) -> CarpoolGateForm) = set { it.copy(gate = change(it.gate)) }

    fun report(key: String, change: (CarpoolReportForm) -> CarpoolReportForm) =
        set { it.copy(reports = it.reports + (key to change(it.reports[key] ?: CarpoolReportForm()))) }

    fun navigated() = set { it.copy(navigate = null) }

    fun opened() = set { it.copy(open = null) }

    protected fun open(url: String) = set { it.copy(open = url) }

    /**
     * Un lavoro che parla con il server. Non parte se ce n'è già uno (una
     * lettura, o lo stesso pulsante toccato due volte). `form` è il modulo
     * da cui parte e `fields` i suoi campi con i nomi del server: un 422 su
     * uno di quelli finisce sotto il campo, come `form.campo`.
     */
    protected fun work(form: String = "", fields: Set<String> = emptySet(), block: suspend (CarpoolApi) -> Unit) {
        val api = api ?: return
        if (_state.value.busy) return
        set { it.copy(busy = true, errors = FormErrors.None) }
        viewModelScope.launch {
            try {
                block(api)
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

    /**
     * Un'azione dei passaggi (`POST carpool/…`). Riuscita, avvisa chi tiene
     * i contatori e poi: se ha creato o cambiato qualcosa che ha una sua
     * schermata, e `stay` non lo vieta, ci si va; altrimenti si rilegge
     * questa.
     */
    protected fun act(
        form: String = "",
        fields: Set<String> = emptySet(),
        stay: Boolean = false,
        after: (CarpoolUi<D, F>) -> CarpoolUi<D, F> = { it },
        request: suspend (CarpoolApi) -> CarpoolChange,
    ) = work(form, fields) { api ->
        val result = request(api)
        CommunityUpdates.changed()
        set(after)
        if (away) return@work
        val destination = result.destination()
        /* Andando via la pagina si toglie, come quando se ne apre un'altra: al ritorno si rilegge. */
        if (!stay && destination != null && destination != route.raw) set { it.copy(data = null, navigate = destination) }
        else reload(api)
    }

    /** «Abilita i passaggi»: la dichiarazione di maggiore età e le regole accettate, nella versione letta. */
    fun enable(version: String) {
        val gate = _state.value.gate
        act("gate", setOf("adult", "terms", "version"), stay = true, after = { it.copy(gate = CarpoolGateForm()) }) {
            it.send("actions/declare", CarpoolDeclareBody(gate.adult, gate.terms, version))
        }
    }

    /** Manda la segnalazione aperta sotto `key`; riuscita, porta alla pratica appena aperta. */
    fun sendReport(key: String, offerId: Long? = null, requestId: Long? = null, reviewId: Long? = null) {
        val form = _state.value.reports[key] ?: return
        act("report:$key", setOf("reason", "body"), after = { it.copy(reports = it.reports - key) }) {
            it.send("reports", CarpoolReportBody(form.reason, form.body.trim(), offerId, requestId, reviewId))
        }
    }

    companion object {
        /** L'argomento della voce della pila: lo stesso nome del campo di `CarpoolEntry`. */
        const val ROUTE = "route"
        private const val FORM = "form"
        private const val GATE = "gate"
        private const val REPORTS = "reports"
        private const val ERROR = "error"
        private const val FIELD_ERRORS = "fieldErrors"
        private const val NAVIGATE = "navigate"
        private val StringMap = MapSerializer(String.serializer(), String.serializer())
        private val ReportMap = MapSerializer(String.serializer(), CarpoolReportForm.serializer())
    }
}

// ------------------------------------------------- requisiti e regole

@Serializable
internal data class CarpoolRequirementsForm(val revoke: Boolean = false)

/** «Requisiti» e «Regole»: il testo delle regole, gli avvisi push dei passaggi, il ritiro della dichiarazione di maggiore età. */
internal class CarpoolRequirementsViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CarpoolTermsPage, CarpoolRequirementsForm>(api, saved, CarpoolRequirementsForm.serializer(), CarpoolRequirementsForm()) {
    override suspend fun read(api: CarpoolApi): CarpoolTermsPage = api.page(route.endpoint)

    fun push(enabled: Boolean) = act("preferences", stay = true) { it.send("actions/preferences", CarpoolPushBody(enabled)) }

    fun revokeAdult() = act("revoke", setOf("confirm"), stay = true, after = { it.copy(form = CarpoolRequirementsForm()) }) {
        it.send("actions/revoke-adult", CarpoolConfirmBody(true))
    }
}

// ------------------------------------------- i passaggi di una data

@Serializable
internal data class CarpoolFilterForm(
    val zone: String = "",
    val leg: String = "all",
    val seats: Int = 1,
    val accessibility: String = "not_specified",
    val sort: String = "departure",
)

/** «Avvisami quando c'è un passaggio»: la ricerca che resta salvata. Le due date nascono dall'orario dell'evento. */
@Serializable
internal data class CarpoolSearchForm(
    val leg: String = "outbound",
    val zone: String = "",
    val seats: Int = 1,
    val accessibility: String = "not_specified",
    val earliest: String? = null,
    val latest: String? = null,
    val public: Boolean = false,
    val alerts: Boolean = true,
)

@Serializable
internal data class CarpoolDatesForm(
    val filterOpen: Boolean = false,
    val filter: CarpoolFilterForm = CarpoolFilterForm(),
    val searchOpen: Boolean = false,
    val search: CarpoolSearchForm = CarpoolSearchForm(),
)

/** I passaggi offerti per una data, con i filtri, chi ne cerca uno e la ricerca da salvare. */
internal class CarpoolDatesViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CarpoolDatesPage, CarpoolDatesForm>(api, saved, CarpoolDatesForm.serializer(), CarpoolDatesForm()) {
    override suspend fun read(api: CarpoolApi): CarpoolDatesPage = api.page(route.endpoint)

    override fun seed(data: CarpoolDatesPage, form: CarpoolDatesForm): CarpoolDatesForm =
        if (form.search.earliest != null) form
        else form.copy(search = form.search.copy(earliest = cpLocal(data.startsAt, data.timezone), latest = cpLocal(data.endsAt, data.timezone)))

    /** L'indirizzo della stessa data con i filtri scelti: una voce nuova della pila, così «indietro» torna all'elenco di prima. */
    fun filterRoute(): String? {
        val current = state.value
        val id = current.data?.occurrenceId ?: return null
        val filter = current.form.filter
        return "occurrences/$id?zone=${URLEncoder.encode(filter.zone, "UTF-8")}&seats=${filter.seats}&accessibility=${filter.accessibility}&sort=${filter.sort}" +
            if (filter.leg == "all") "" else "&leg=${filter.leg}"
    }

    /** Propone una propria offerta a chi cerca un passaggio. */
    fun suggest(searchId: Long, offerId: Long) = act("suggest", stay = true) { it.send("discovery/suggest", RideSuggestBody(searchId, offerId)) }

    fun saveSearch() {
        val current = state.value
        val data = current.data ?: return
        val search = current.form.search
        act("search", SEARCH_FIELDS) {
            it.send("discovery/search", RideSearchBody(data.occurrenceId, search.leg, search.zone, search.seats, search.accessibility,
                search.earliest.orEmpty(), search.latest.orEmpty(), search.public, search.alerts))
        }
    }

    companion object {
        val SEARCH_FIELDS = setOf("leg", "zone", "seats", "accessibility", "earliest_at", "latest_at", "is_public", "alerts_enabled")
    }
}

// --------------------------------------------- offrire un passaggio

@Serializable
internal data class CarpoolOfferForm(
    /** Da quale versione dell'offerta è stato riempito il modulo (0 per un'offerta nuova); `null` se non ancora. */
    val seeded: Long? = null,
    val zone: String = "",
    val departure: String = "",
    val seats: Int = 1,
    val leg: String = "outbound",
    val accessibility: String = "not_specified",
    val accessibilityNote: String = "",
    val note: String = "",
    val stops: List<String> = emptyList(),
    val declaration: Boolean = false,
)

/** Il modulo di un'offerta: nuova per una data («create/41») o da modificare («edit/12»). */
internal class CarpoolOfferFormViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CarpoolCreatePage, CarpoolOfferForm>(api, saved, CarpoolOfferForm.serializer(), CarpoolOfferForm()) {
    val editing: Boolean = route.kind == "edit"

    override suspend fun read(api: CarpoolApi): CarpoolCreatePage = api.page(route.endpoint)

    /*
     * Un'offerta nuova parte dall'orario dell'evento, una volta sola. Una da
     * modificare si riempie dall'offerta letta, e di nuovo solo se sul server
     * è cambiata (un'altra `revision`): così quello che la persona stava
     * scrivendo sopravvive a una rilettura, e una versione vecchia non
     * riparte verso il server.
     */
    override fun seed(data: CarpoolCreatePage, form: CarpoolOfferForm): CarpoolOfferForm {
        val offer = data.offer
        return when {
            editing && offer != null -> if (form.seeded == offer.revision) form else CarpoolOfferForm(
                seeded = offer.revision, zone = offer.zone.orEmpty(), departure = offer.departureLocal.orEmpty(), seats = offer.capacity,
                leg = offer.leg, accessibility = offer.accessibility, accessibilityNote = offer.accessibilityNote.orEmpty(),
                note = offer.note.orEmpty(), stops = offer.stops,
            )
            form.seeded == null -> form.copy(seeded = 0, departure = cpLocal(data.startsAt, data.timezone))
            else -> form
        }
    }

    /** Un modello salvato riempie zona, posti, accessibilità, note e tappe; tratta e orario restano quelli scelti. */
    fun useTemplate(template: RideTemplate) = edit {
        val settings = template.settings
        it.copy(zone = settings.zone.orEmpty(), seats = settings.capacity.coerceIn(1, 8), accessibility = settings.accessibility ?: "not_specified",
            note = settings.note.orEmpty(), accessibilityNote = settings.accessibilityNote.orEmpty(), stops = settings.stops.orEmpty())
    }

    fun stop(index: Int, value: String) = edit { form -> form.copy(stops = List(3) { if (it == index) value else form.stops.getOrNull(it).orEmpty() }) }

    /** Pubblica l'offerta (o salva le modifiche); `draft` la tiene come bozza. */
    fun submit(draft: Boolean) {
        val current = state.value
        val data = current.data ?: return
        val form = current.form
        val offer = data.offer.takeIf { editing }
        val body = RideOfferBody(
            occurrenceId = data.occurrenceId.takeIf { !editing }, leg = form.leg, zone = form.zone.trim(), departureAt = form.departure,
            capacity = form.seats, accessibility = form.accessibility, accessibilityNote = form.accessibilityNote, note = form.note,
            stops = form.stops.filter { it.isNotBlank() }, driverDeclaration = form.declaration, draft = draft,
            offerId = offer?.id, revision = offer?.revision,
        )
        /* Riuscita, il modulo si svuota: tornando indietro da qui non si rimanda la stessa offerta. */
        act("offer", OFFER_FIELDS, after = { it.copy(form = CarpoolOfferForm()) }) { it.send("actions/" + if (editing) "update" else "offer", body) }
    }

    companion object {
        val OFFER_FIELDS = setOf("leg", "zone", "departure_at", "capacity", "accessibility", "accessibility_note", "note", "stops", "driver_declaration")
    }
}

// --------------------------------- un'offerta, o una richiesta di posto

@Serializable
internal data class CarpoolSeatForm(val seats: Int = 1, val adult: Boolean = false, val note: String = "", val stop: Int = -1)

@Serializable
internal data class CarpoolReviewForm(
    /** Da quale versione della recensione è stato riempito; `null` se non ancora. */
    val seeded: Long? = null,
    val confirm: Boolean = false,
    val rating: Int = 0,
    val body: String = "",
    val removeAsk: Boolean = false,
)

@Serializable
internal data class CarpoolFeedbackForm(val open: Boolean = false, val kind: String = "travelled", val body: String = "")

@Serializable
internal data class CarpoolRideForm(
    /** La dichiarazione del conducente, per pubblicare una bozza. */
    val declaration: Boolean = false,
    val cancelAsk: Boolean = false,
    val templateName: String = "",
    val seat: CarpoolSeatForm = CarpoolSeatForm(),
    /** La richiesta che si sta per ritirare, in attesa di conferma. */
    val withdrawAsk: Long? = null,
    /** I posti a cui ridurre una richiesta accettata, per richiesta. */
    val reduce: Map<Long, Int> = emptyMap(),
    val review: CarpoolReviewForm = CarpoolReviewForm(),
    val feedback: CarpoolFeedbackForm = CarpoolFeedbackForm(),
)

/**
 * Il dettaglio di un passaggio: l'offerta con le sue richieste
 * («offers/12», vista dal conducente o da chi vuole un posto) oppure una
 * richiesta con la sua offerta («requests/30»), con recensione e riscontro
 * a viaggio fatto. La conversazione è una schermata sua (`CarpoolChatViewModel`).
 */
internal class CarpoolRideViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CarpoolRidePage, CarpoolRideForm>(api, saved, CarpoolRideForm.serializer(), CarpoolRideForm()) {
    override suspend fun read(api: CarpoolApi): CarpoolRidePage = api.page(route.endpoint)

    override fun seed(data: CarpoolRidePage, form: CarpoolRideForm): CarpoolRideForm {
        val ride = data.ride ?: return form
        if (form.review.seeded == ride.reviewRevision) return form
        return form.copy(review = CarpoolReviewForm(seeded = ride.reviewRevision, rating = ride.review?.rating ?: 0, body = ride.review?.body.orEmpty()))
    }

    /** Fa il passo che lo stato dell'offerta permette (vedi [nextStep]). */
    fun changeStatus() {
        val current = state.value
        val offer = current.data?.offer ?: return
        val step = offer.nextStep()
        act("status", setOf("driver_declaration"), stay = true) { it.send("actions/$step", RideOfferActionBody(offer.id, current.form.declaration)) }
    }

    fun cancelOffer() {
        val offer = state.value.data?.offer ?: return
        edit { it.copy(cancelAsk = false) }
        act("status", stay = true) { it.send("actions/cancel", RideOfferActionBody(offer.id)) }
    }

    fun saveTemplate() {
        val current = state.value
        val offer = current.data?.offer ?: return
        act("template", setOf("name"), stay = true) { it.send("discovery/template", RideTemplateBody(offer.id, current.form.templateName)) }
    }

    /** Chiede i posti: chi chiede più gli accompagnatori, che devono essere maggiorenni. */
    fun requestSeats() {
        val current = state.value
        val offer = current.data?.offer ?: return
        val seat = current.form.seat
        act("seat", setOf("seats", "companions_adult", "note", "stop_index"), after = { it.copy(form = it.form.copy(seat = CarpoolSeatForm())) }) {
            it.send("actions/request", RideSeatRequestBody(offer.id, offer.revision, seat.seats, seat.adult, seat.note, seat.stop.takeIf { index -> index >= 0 }))
        }
    }

    fun decide(rideId: Long, accept: Boolean) = act("ride", stay = true) { it.send("actions/" + if (accept) "accept" else "decline", RideRequestActionBody(rideId)) }

    fun withdraw(rideId: Long) {
        edit { it.copy(withdrawAsk = null) }
        act("ride", stay = true) { it.send("actions/withdraw", RideRequestActionBody(rideId)) }
    }

    fun reduce(rideId: Long, seats: Int) =
        act("ride", setOf("seats"), stay = true, after = { it.copy(form = it.form.copy(reduce = it.form.reduce - rideId)) }) {
            it.send("actions/reduce", RideRequestActionBody(rideId, seats))
        }

    /** `confirm` (ho viaggiato davvero), `save` (voto e testo) o `remove`. */
    fun review(action: String) {
        val current = state.value
        val ride = current.data?.ride ?: return
        val review = current.form.review
        if (action == "remove") edit { it.copy(review = it.review.copy(removeAsk = false)) }
        act("review", setOf("confirm", "rating", "body", "revision"), stay = true) { api ->
            val path = "requests/${ride.id}/review/$action"
            when (action) {
                "confirm" -> api.send(path, CarpoolConfirmBody(true))
                "save" -> api.send(path, RideReviewBody(ride.reviewRevision, review.rating, review.body))
                else -> api.send(path, RideReviewBody(ride.reviewRevision))
            }
        }
    }

    fun sendFeedback() {
        val current = state.value
        val ride = current.data?.ride ?: return
        val feedback = current.form.feedback
        act("feedback", setOf("kind", "body"), stay = true) { it.send("discovery/feedback", RideFeedbackBody(ride.id, feedback.kind, feedback.body)) }
    }
}

// ------------------------------------------------ gli elenchi propri

/** «I miei passaggi»: offerte, richieste, ricerche salvate e modelli. */
internal class CarpoolMineViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CarpoolMinePage, CarpoolNoForm>(api, saved, CarpoolNoForm.serializer(), CarpoolNoForm) {
    override suspend fun read(api: CarpoolApi): CarpoolMinePage = api.page(route.endpoint)

    fun toggleSearch(search: RideSearchItem) = act("search", stay = true) { it.send("discovery/toggle-search", RideSearchToggleBody(search.id, !search.active)) }

    fun deleteTemplate(id: Long) = act("template", stay = true) { it.send("discovery/delete-template", RideTemplateDeleteBody(id)) }
}

/** «Messaggi»: le conversazioni, attive o archiviate. */
internal class CarpoolChatsViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CarpoolChatsPage, CarpoolNoForm>(api, saved, CarpoolNoForm.serializer(), CarpoolNoForm) {
    override suspend fun read(api: CarpoolApi): CarpoolChatsPage = api.page(route.endpoint)
}

@Serializable
internal data class CarpoolCaseForm(val reply: String = "")

/** «Assistenza»: l'elenco delle segnalazioni («cases») e una segnalazione con la sua corrispondenza («cases/3»). */
internal class CarpoolSupportViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CarpoolCasesPage, CarpoolCaseForm>(api, saved, CarpoolCaseForm.serializer(), CarpoolCaseForm()) {
    override suspend fun read(api: CarpoolApi): CarpoolCasesPage = api.page(route.endpoint)

    /** Risponde alla redazione. Il testo si svuota solo quando il server l'ha preso: se l'invio fallisce resta da rimandare. */
    fun reply() {
        val current = state.value
        val data = current.data ?: return
        act("reply", setOf("body"), stay = true, after = { it.copy(form = CarpoolCaseForm()) }) {
            it.send("cases/${data.caseId}", CarpoolTextBody(current.form.reply))
        }
    }
}

/** Le recensioni pubblicate di un conducente, ognuna con la sua segnalazione. */
internal class CarpoolReviewsViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CarpoolReviewsPage, CarpoolNoForm>(api, saved, CarpoolNoForm.serializer(), CarpoolNoForm) {
    override suspend fun read(api: CarpoolApi): CarpoolReviewsPage = api.page(route.endpoint)
}

/** «Avvisi»: l'archivio degli avvisi di passaggi e community. */
internal class CarpoolInboxViewModel(api: CarpoolApi?, saved: SavedStateHandle) :
    CarpoolPageViewModel<CommunityNotices, CarpoolNoForm>(api, saved, CarpoolNoForm.serializer(), CarpoolNoForm) {
    override suspend fun read(api: CarpoolApi): CommunityNotices = api.notifications(route.param("cursor")?.takeIf { it.isNotBlank() })

    fun readAll() {
        val watermark = state.value.data?.meta?.watermark ?: return
        work {
            it.readNotifications(watermark)
            CommunityUpdates.changed()
            reload(it)
        }
    }

    /** Segna letto l'avviso e apre quello a cui porta. */
    fun open(notice: CommunityNotice) = work {
        it.readNotification(notice.id)
        CommunityUpdates.changed()
        open(notice.data.url)
    }
}

/** I ViewModel dei passaggi per la sessione `api` (`null` da ospiti): le dipendenze dal contenitore, lo stato salvato dalla voce della pila. */
internal fun carpoolViewModels(api: CarpoolApi?): ViewModelProvider.Factory = viewModelFactory {
    initializer { CarpoolRequirementsViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolDatesViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolOfferFormViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolRideViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolMineViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolChatsViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolSupportViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolReviewsViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolInboxViewModel(api, createSavedStateHandle()) }
    initializer { CarpoolChatViewModel(api, createSavedStateHandle()) }
}
