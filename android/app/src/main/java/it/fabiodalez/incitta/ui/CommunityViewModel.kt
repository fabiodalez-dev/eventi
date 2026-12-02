package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.community.WhatsappHandshake
import it.fabiodalez.incitta.data.*
import it.fabiodalez.incitta.ui.management.common.FormErrors
import it.fabiodalez.incitta.ui.management.common.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/*
 * La community (bacheca, persone, profilo, verifica WhatsApp, chi seguo,
 * avvisi) è una schermata sola con le sue sezioni: una pila di indirizzi
 * interni («feed», «profile/marta», «post/12»…), e intorno cose che valgono
 * per tutte le sezioni — i filtri, l'esito dell'ultima azione, le finestre
 * di segnalazione e di blocco, il promemoria dell'email da confermare. Per
 * questo ha UN ViewModel, e non uno per sezione: un messaggio nasce in una
 * sezione e si legge in quella dopo («Persona bloccata» in «Chi mi segue»).
 *
 * Tutto quello che la persona ha scritto o scelto e l'esito mostrato stanno
 * in `CommunitySaved`, che vive nel `SavedStateHandle` come JSON: dopo una
 * rotazione o la morte del processo la schermata torna sulla stessa
 * sezione, con il modulo com'era. Quello che arriva dal server (la sezione
 * letta, il profilo di chi guarda) si rilegge.
 *
 * Il server non ha una chiave di idempotenza per la community: che un
 * doppio tocco non parta due volte lo garantisce `busy`, che si alza prima
 * di lanciare la coroutine.
 */

@Serializable
internal data class CommunityFilters(
    val search: String = "",
    /** Il testo con cui si è cercato l'ultima volta: scrivere nel campo non cerca da solo. */
    val submittedSearch: String = "",
    val featured: Boolean = false,
    val discover: Boolean = false,
    val eventOrder: Boolean = false,
    val past: Boolean = false,
)

/** Che cosa si sta segnalando (`community_profile`, `community_post`, `community_comment`), con la nota. */
@Serializable
internal data class CommunityReportDraft(val type: String, val id: Long, val note: String = "")

/** Chi si sta per bloccare; dal profilo, dopo il blocco si va a «Chi mi segue». */
@Serializable
internal data class CommunityBlockDraft(val userId: Long, val thenFollowers: Boolean)

@Serializable
internal data class CommunityPostForm(val replyTo: Long? = null, val body: String = "")

@Serializable
internal data class CommunityWhatsappForm(
    val phone: String = "",
    /**
     * Il codice vale per l'invio a cui risponde: con un invio nuovo il campo
     * si svuota. L'id della sfida resta nello stato salvato, perché dopo la
     * morte del processo la verifica riprende dallo stesso invio.
     */
    val challenge: String = "",
    /**
     * Il codice no: è una credenziale monouso, e lo stato salvato finisce
     * sul disco del telefono (e nei dati che Android conserva per l'attività).
     * Dopo una rotazione resta, perché il ViewModel vive; dopo la morte del
     * processo lo si riscrive, o torna da WhatsApp. Con lui va
     * `autofilled`, che senza il codice non direbbe niente.
     */
    @Transient val code: String = "",
    @Transient val autofilled: Boolean = false,
    val revokeAsk: Boolean = false,
)

@Serializable
internal data class CommunityProfileForm(
    /** Da quale profilo letto sono stati riempiti i campi, e da quale risposta i locali; `null` se non ancora. */
    val seed: Int? = null,
    val venueSeed: Int? = null,
    val name: String = "",
    val handle: String = "",
    val bio: String = "",
    val visibility: String = "members",
    val indexable: Boolean = false,
    val venues: List<Long> = emptyList(),
    /** 0 = nessuna città. */
    val city: Long = 0,
    val removeAvatar: Boolean = false,
    /** «Altre informazioni» aperto. */
    val optional: Boolean = false,
    val venueQuery: String = "",
    /** L'indirizzo della foto scelta sul telefono. */
    val avatar: String? = null,
)

@Serializable
internal data class CommunityPublicationForm(val seed: Int? = null, val public: Boolean = false, val body: String = "")

/** L'esito riuscito di un'azione, detto in verde. La schermata lo traduce nel testo di `res/values`. */
internal enum class CommunityStatus { SAVED, BLOCKED, UNBLOCKED, COMMENT_DELETED, REPORTED, READ_ALL }

/** Un esito da ricontrollare: non è un successo e non ne ha il colore. */
internal enum class CommunityAdvice { WHATSAPP_UNCERTAIN }

/** Quello che resta dopo una rotazione o la morte del processo. */
@Serializable
internal data class CommunitySaved(
    /** L'indirizzo con cui il guscio ha aperto la schermata l'ultima volta. */
    val opened: String,
    val stack: List<String>,
    val page: Int = 1,
    val cursors: List<String?> = listOf(null),
    val filters: CommunityFilters = CommunityFilters(),
    /** L'errore in cima; vuoto vuol dire «operazione non riuscita» senza altro da dire. */
    val error: String? = null,
    /** Gli errori del server sotto i campi, con il modulo davanti (`profile.handle`). */
    val fieldErrors: Map<String, String> = emptyMap(),
    val status: CommunityStatus? = null,
    val notice: CommunityAdvice? = null,
    val report: CommunityReportDraft? = null,
    val deleteComment: Long? = null,
    val block: CommunityBlockDraft? = null,
    val post: CommunityPostForm = CommunityPostForm(),
    val whatsapp: CommunityWhatsappForm = CommunityWhatsappForm(),
    val profile: CommunityProfileForm = CommunityProfileForm(),
    val publication: CommunityPublicationForm = CommunityPublicationForm(),
)

/** Quello che il server ha dato per la sezione aperta. */
internal sealed interface CommunitySection {
    data class Feed(val posts: List<CommunityPost>, val more: Boolean) : CommunitySection
    data class People(val people: List<CommunityProfile>, val more: Boolean) : CommunitySection
    data class Profile(val page: CommunityProfilePage) : CommunitySection
    data class Post(val page: CommunityPostPage) : CommunitySection
    data class Whatsapp(val state: WhatsappState) : CommunitySection
    data class Settings(val settings: CommunitySettings) : CommunitySection
    data class Composer(val composer: CommunityComposer) : CommunitySection
    data class Relations(val relations: CommunityRelations) : CommunitySection
    data class Inbox(val notices: CommunityNotices) : CommunitySection
}

internal data class CommunityUi(
    val saved: CommunitySaved,
    val signedIn: Boolean,
    /** Chi guarda, riletto dal server all'apertura e dopo ogni azione. */
    val user: User? = null,
    val loading: Boolean = false,
    val busy: Boolean = false,
    /** `null` finché la sezione non è arrivata, o se non si legge (email da confermare). */
    val section: CommunitySection? = null,
    /** Accanto al nome utente mentre lo si scrive: «controllo…», «libero», o il motivo del no. */
    val handleStatus: UiText? = null,
) {
    val route: String get() = saved.stack.last()
    val errors: FormErrors get() = FormErrors(saved.error, saved.fieldErrors)

    /** Se c'è un'altra pagina dopo questa. */
    val hasMore: Boolean get() = when (val current = section) {
        is CommunitySection.Feed -> current.more
        is CommunitySection.People -> current.more
        is CommunitySection.Profile -> current.page.hasMore || current.page.participationsHasMore
        is CommunitySection.Post -> current.page.hasMore
        is CommunitySection.Relations -> when (route) { "following" -> current.relations.followingHasMore; "blocks" -> false; else -> current.relations.hasMore }
        is CommunitySection.Inbox -> current.notices.meta.hasMore
        else -> false
    }
}

/** Quello che la schermata deve dire al guscio. */
internal sealed interface CommunityEvent {
    /** Il profilo o la verifica sono cambiati: il guscio rilegge l'account e, se serve, torna da dove si era partiti. */
    data object ProfileSaved : CommunityEvent
}

internal class CommunityViewModel(
    private val api: CommunityApi,
    private val handshake: WhatsappHandshake,
    private val handle: SavedStateHandle,
    initial: String,
    user: User?,
) : ViewModel() {
    private val signedIn = api.token != null

    private val _state = MutableStateFlow(
        CommunityUi(
            saved = handle.get<String>(SAVED)?.let { runCatching { ScreenStateJson.decodeFromString(CommunitySaved.serializer(), it) }.getOrNull() }
                ?: CommunitySaved(opened = initial, stack = listOf(if (signedIn) initial else "people")),
            signedIn = signedIn,
            user = user,
        ),
    )
    val state: StateFlow<CommunityUi> = _state.asStateFlow()

    private val outbox = Channel<CommunityEvent>(Channel.BUFFERED)
    val events: Flow<CommunityEvent> = outbox.receiveAsFlow()

    private var reading: Job? = null
    private var checking: Job? = null

    init {
        refreshUser()
        load(keepError = true)
        /* Dopo la morte del processo il nome utente scritto si ricontrolla. */
        if (_state.value.route == "settings") checkHandle(_state.value.saved.profile.handle)
    }

    private fun set(change: (CommunityUi) -> CommunityUi) {
        val before = _state.value
        val after = change(before)
        _state.value = after
        if (after.saved != before.saved) handle[SAVED] = ScreenStateJson.encodeToString(CommunitySaved.serializer(), after.saved)
    }

    private fun save(change: (CommunitySaved) -> CommunitySaved) = set { it.copy(saved = change(it.saved)) }

    // ------------------------------------------------------- navigazione

    /** Apre una sezione sopra quella che c'è; i messaggi dell'azione di prima si tolgono. */
    fun navigate(next: String) {
        val before = _state.value.saved.stack
        val stack = pushRoute(before, next)
        save { it.copy(error = null, fieldErrors = emptyMap(), status = null, notice = null, stack = stack) }
        if (stack != before) entered()
    }

    /** Torna alla sezione di prima; falso se era la prima, e allora si esce dalla community. */
    fun back(): Boolean {
        val stack = _state.value.saved.stack
        if (stack.size <= 1) return false
        save { it.copy(stack = stack.dropLast(1)) }
        entered()
        return true
    }

    /**
     * Il guscio dice con quale indirizzo ha aperto la schermata. Conta solo
     * quando cambia (un avviso o un collegamento con la community già
     * aperta): alla prima apertura è già la sezione di partenza, e dopo una
     * rotazione è lo stesso di prima e la pila ritrovata resta com'è.
     */
    fun open(initial: String) {
        if (_state.value.saved.opened == initial) return
        save { it.copy(opened = initial) }
        if (signedIn && _state.value.route != initial) navigate(initial)
    }

    /** È arrivato il codice da WhatsApp: si va alla verifica, se non ci si è già. */
    fun openWhatsapp() { if (_state.value.route != "whatsapp") navigate("whatsapp") }

    /* Una sezione nuova davanti: riparte da pagina uno e senza i moduli di quella di prima. */
    private fun entered() {
        checking?.cancel()
        set {
            it.copy(section = null, handleStatus = null, saved = it.saved.copy(page = 1, cursors = listOf(null), post = CommunityPostForm(),
                whatsapp = CommunityWhatsappForm(), profile = CommunityProfileForm(), publication = CommunityPublicationForm()))
        }
        load()
    }

    // ------------------------------------------------------------ letture

    private fun refreshUser() {
        if (!signedIn) return
        viewModelScope.launch {
            try {
                val user = api.refreshUser()
                set { it.copy(user = user) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                /* Resta il profilo che c'era: la prossima azione lo rilegge. */
            }
        }
    }

    /* `keepError` solo alla nascita: l'esito ritrovato nello stato salvato resta finché la persona non fa altro. */
    private fun load(keepError: Boolean = false) {
        reading?.cancel()
        set { it.copy(loading = true, saved = if (keepError) it.saved else it.saved.copy(error = null)) }
        reading = viewModelScope.launch {
            try {
                val current = _state.value
                val route = current.route
                /* Con l'email da confermare il server risponde solo alle pagine pubbliche: le altre non si chiedono nemmeno. */
                val closed = current.user?.emailVerified == false && route != "people" && !route.startsWith("profile/") && !route.startsWith("post/")
                receive(if (closed) null else read(route, current.saved))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                save { it.copy(error = communityFailureMessage(e)) }
            } finally {
                if (isActive) set { it.copy(loading = false) }
            }
        }
    }

    private suspend fun read(route: String, saved: CommunitySaved): CommunitySection {
        val page = saved.page
        val filters = saved.filters
        return when {
            route == "feed" -> api.feed(page, filters.discover, filters.eventOrder, filters.past).let { CommunitySection.Feed(it.data, it.meta?.hasMore == true) }
            route == "people" -> api.people(page, filters.submittedSearch, filters.featured).let { CommunitySection.People(it.data, it.meta?.hasMore == true) }
            route.startsWith("profile/") -> CommunitySection.Profile(api.profile(route.substringAfter('/'), page, filters.past))
            route.startsWith("post/") -> CommunitySection.Post(api.post(route.substringAfter('/'), page))
            route.startsWith("save/") -> CommunitySection.Composer(api.composer(route.substringAfter('/')))
            route == "settings" -> CommunitySection.Settings(api.settings())
            route == "whatsapp" -> CommunitySection.Whatsapp(api.whatsapp())
            route in RELATIONS -> CommunitySection.Relations(api.relations(route, page))
            route == "inbox" -> CommunitySection.Inbox(api.notifications(saved.cursors.last()))
            /* Un indirizzo che l'app non conosce: come prima, il server risponde che non c'è. */
            else -> throw ApiException(404, null)
        }
    }

    /* La sezione arrivata riempie i moduli che nascono dai dati del server, quando serve. */
    private fun receive(section: CommunitySection?) {
        var handleChanged: String? = null
        set { before ->
            var saved = before.saved
            when (section) {
                is CommunitySection.Whatsapp -> {
                    val challenge = section.state.challengeId.orEmpty()
                    if (saved.whatsapp.challenge != challenge) saved = saved.copy(whatsapp = saved.whatsapp.copy(challenge = challenge, code = "", autofilled = false))
                }
                is CommunitySection.Settings -> {
                    val settings = section.settings
                    val profile = settings.profile
                    val seed = (profile?.let { ScreenStateJson.encodeToString(CommunityProfile.serializer(), it) } ?: "").hashCode()
                    val venueSeed = ScreenStateJson.encodeToString(CommunitySettings.serializer(), settings).hashCode()
                    var form = saved.profile
                    if (form.seed != seed) {
                        form = form.copy(seed = seed, name = profile?.displayName.orEmpty().ifBlank { settings.suggestedName }, handle = profile?.handle.orEmpty(),
                            bio = profile?.bio.orEmpty(), visibility = profile?.visibility ?: "members", indexable = profile?.indexable == true,
                            city = profile?.cityId ?: 0, removeAvatar = false)
                        handleChanged = form.handle
                    }
                    if (form.venueSeed != venueSeed) form = form.copy(venueSeed = venueSeed, venues = settings.venueIds)
                    saved = saved.copy(profile = form)
                }
                is CommunitySection.Composer -> {
                    val composer = section.composer
                    val seed = ScreenStateJson.encodeToString(CommunityComposer.serializer(), composer).hashCode()
                    if (saved.publication.seed != seed) saved = saved.copy(publication = CommunityPublicationForm(seed, composer.visibility == "public", composer.body.orEmpty()))
                }
                else -> Unit
            }
            before.copy(section = section, saved = saved)
        }
        handleChanged?.let(::checkHandle)
    }

    /* Dopo un'azione, o «Aggiorna»: si rileggono chi guarda e la sezione. */
    private fun reloadAll() {
        refreshUser()
        load()
    }

    fun refresh() {
        save { it.copy(cursors = listOf(null)) }
        reloadAll()
    }

    private fun filter(change: (CommunityFilters) -> CommunityFilters) {
        save { it.copy(filters = change(it.filters), page = 1) }
        load()
    }

    fun discover(value: Boolean) = filter { it.copy(discover = value) }
    fun eventOrder(value: Boolean) = filter { it.copy(eventOrder = value) }
    fun past(value: Boolean) = filter { it.copy(past = value) }
    fun featured(value: Boolean) = filter { it.copy(featured = value) }

    fun search(text: String) = save { it.copy(filters = it.filters.copy(search = text.take(80))) }

    fun submitSearch() {
        save { it.copy(filters = it.filters.copy(submittedSearch = it.filters.search), page = 1) }
        reloadAll()
    }

    fun nextPage() {
        val current = _state.value
        if (current.route == "inbox") {
            val cursor = (current.section as? CommunitySection.Inbox)?.notices?.meta?.nextCursor?.takeIf { it.isNotBlank() } ?: return
            save { it.copy(cursors = it.cursors + cursor) }
        } else save { it.copy(page = it.page + 1) }
        load()
    }

    fun previousPage() {
        val current = _state.value
        if (current.route == "inbox") {
            if (current.saved.cursors.size <= 1) return
            save { it.copy(cursors = it.cursors.dropLast(1)) }
        } else {
            if (current.saved.page <= 1) return
            save { it.copy(page = it.page - 1) }
        }
        load()
    }

    // -------------------------------------------------------------- azioni

    /** Quello che un'azione riuscita vuole dire: un esito suo al posto di «Modifiche salvate», o un avviso da ricontrollare. */
    private class Outcome(var status: CommunityStatus? = null, var advice: CommunityAdvice? = null)

    /**
     * Un'azione verso il server. `form` è il modulo da cui parte e `fields`
     * i suoi campi con i nomi del server: un 422 su uno di quelli finisce
     * sotto il campo (`form.campo`), il resto in cima.
     */
    private fun mutate(form: String = "", fields: Set<String> = emptySet(), action: suspend Outcome.() -> Unit) {
        if (_state.value.busy) return
        set { it.copy(busy = true, saved = it.saved.copy(error = null, fieldErrors = emptyMap(), status = null, notice = null)) }
        viewModelScope.launch {
            val outcome = Outcome()
            try {
                outcome.action()
                save { it.copy(notice = outcome.advice, status = if (outcome.advice != null) null else outcome.status ?: CommunityStatus.SAVED) }
                reloadAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                /* La foto la sistema la persona nel modulo: il suo messaggio sta sotto il pulsante della foto. */
                val found = if (e is CommunityInputException) FormErrors(fields = mapOf("avatar" to e.message.orEmpty())) else FormErrors.from(e, fields)
                save { it.copy(error = found.general, fieldErrors = found.fields.mapKeys { (key, _) -> "$form.$key" }) }
            } finally {
                set { it.copy(busy = false) }
            }
        }
    }

    fun resendEmail() = mutate { api.resendEmail() }

    fun follow(userId: Long, following: Boolean) = mutate { api.follow(userId, !following) }

    fun askBlock(userId: Long, thenFollowers: Boolean) = save { it.copy(block = CommunityBlockDraft(userId, thenFollowers)) }
    fun dismissBlock() = save { it.copy(block = null) }
    fun confirmBlock() {
        val target = _state.value.saved.block ?: return
        save { it.copy(block = null) }
        mutate {
            api.block(target.userId, true)
            status = CommunityStatus.BLOCKED
            if (target.thenFollowers) navigate("followers")
        }
    }

    fun unblock(userId: Long) = mutate {
        api.block(userId, false)
        status = CommunityStatus.UNBLOCKED
    }

    fun askReport(type: String, id: Long) = save { it.copy(report = CommunityReportDraft(type, id)) }
    fun reportNote(text: String) = save { it.copy(report = it.report?.copy(note = text.take(1000))) }
    fun closeReport() = save { it.copy(report = null, error = null, fieldErrors = emptyMap()) }
    fun sendReport(reason: String) {
        val target = _state.value.saved.report ?: return
        mutate("report", setOf("note", "reason")) {
            api.report(CommunityReportBody(target.type, target.id, reason, target.note))
            status = CommunityStatus.REPORTED
            save { it.copy(report = null) }
        }
    }

    fun askDeleteComment(id: Long) = save { it.copy(deleteComment = id) }
    fun dismissDeleteComment() = save { it.copy(deleteComment = null) }
    fun confirmDeleteComment() {
        val id = _state.value.saved.deleteComment ?: return
        save { it.copy(deleteComment = null) }
        mutate {
            api.deleteComment(id)
            status = CommunityStatus.COMMENT_DELETED
        }
    }

    fun replyTo(commentId: Long?) = save { it.copy(post = it.post.copy(replyTo = commentId)) }
    fun commentBody(text: String) = save { it.copy(post = it.post.copy(body = text.take(1000))) }
    fun sendComment() {
        val current = _state.value
        val post = (current.section as? CommunitySection.Post)?.page?.post ?: return
        val form = current.saved.post
        mutate("post", setOf("body", "parent_id")) {
            api.comment(post.id, CommunityCommentBody(form.body, form.replyTo))
            save { it.copy(post = CommunityPostForm()) }
        }
    }

    fun readAllNotices() {
        val watermark = (_state.value.section as? CommunitySection.Inbox)?.notices?.meta?.watermark ?: return
        mutate {
            api.readNotifications(watermark)
            CommunityUpdates.changed()
            save { it.copy(cursors = listOf(null)) }
            status = CommunityStatus.READ_ALL
        }
    }

    // ---- verifica WhatsApp

    fun whatsapp(change: (CommunityWhatsappForm) -> CommunityWhatsappForm) = save { it.copy(whatsapp = change(it.whatsapp)) }

    /** Il codice arrivato da WhatsApp entra nel campo; a confermarlo resta la persona. */
    fun autofill(code: String) = whatsapp { it.copy(code = code, autofilled = true) }

    /** Chiede il codice. Se questo telefono può riceverlo da WhatsApp con un tocco, apre prima il passaggio e lo lega al codice spedito. */
    fun sendCode() {
        val current = _state.value
        val phone = current.saved.whatsapp.phone
        val token = api.token
        val oneTap = (current.section as? CommunitySection.Whatsapp)?.state?.autofillAvailable == true && token != null
        mutate("whatsapp", setOf("phone")) {
            val passage = if (oneTap) handshake.begin(requireNotNull(token)) else null
            try {
                val sent = api.sendWhatsapp(WhatsappSendBody(phone, if (passage != null) "one_tap" else null))
                if (sent.uncertain) advice = CommunityAdvice.WHATSAPP_UNCERTAIN
                if (passage != null) handshake.bind(passage, requireNotNull(token), sent.challengeId)
            } catch (e: Exception) {
                if (passage != null) handshake.clear()
                throw e
            }
        }
    }

    fun confirmCode() {
        val form = _state.value.saved.whatsapp
        mutate("whatsapp", setOf("code", "challenge_id")) {
            api.confirmWhatsapp(WhatsappConfirmBody(form.challenge, form.code))
            handshake.clear()
            outbox.trySend(CommunityEvent.ProfileSaved)
            navigate("settings")
        }
    }

    fun revokeWhatsapp() {
        whatsapp { it.copy(revokeAsk = false) }
        mutate {
            api.revokeWhatsapp()
            handshake.clear()
        }
    }

    /** «Più tardi»: la verifica è facoltativa, e il server ricorda di non riproporla. */
    fun skipWhatsapp() = mutate {
        api.skipWhatsapp()
        handshake.clear()
        outbox.trySend(CommunityEvent.ProfileSaved)
        navigate("feed")
    }

    // ---- profilo pubblico

    fun profile(change: (CommunityProfileForm) -> CommunityProfileForm) = save { it.copy(profile = change(it.profile)) }

    /** Il nome utente: solo minuscole, cifre e trattino basso; mentre lo si scrive si chiede al server se è libero. */
    fun handle(text: String) {
        val clean = text.lowercase().filter { c -> c in 'a'..'z' || c.isDigit() || c == '_' }.take(40)
        if (clean == _state.value.saved.profile.handle) return
        profile { it.copy(handle = clean) }
        checkHandle(clean)
    }

    private fun checkHandle(value: String) {
        checking?.cancel()
        set { it.copy(handleStatus = null) }
        if (value.length < 3) return
        checking = viewModelScope.launch {
            delay(HANDLE_PAUSE_MILLIS)
            set { it.copy(handleStatus = UiText.Res(R.string.community_handle_checking)) }
            try {
                val answer = api.handle(value)
                set { it.copy(handleStatus = if (answer.available) UiText.Res(R.string.community_handle_free) else UiText.Raw(answer.reason.orEmpty())) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                set { it.copy(handleStatus = null) }
            }
        }
    }

    fun saveProfile() {
        val form = _state.value.saved.profile
        mutate("profile", PROFILE_FIELDS) {
            api.saveProfile(
                CommunityProfileBody(form.name, form.handle, form.bio, form.visibility, form.visibility == "public" && form.indexable,
                    form.venues, form.removeAvatar, form.city.takeIf { it != 0L }),
                form.avatar,
            )
            outbox.trySend(CommunityEvent.ProfileSaved)
        }
    }

    // ---- pubblicare un salvataggio

    fun publication(change: (CommunityPublicationForm) -> CommunityPublicationForm) = save { it.copy(publication = change(it.publication)) }

    fun savePublication() {
        val current = _state.value
        if (!current.route.startsWith("save/")) return
        val form = current.saved.publication
        mutate("publication", setOf("body", "visibility", "intent")) {
            api.publish(current.route.substringAfter('/'), CommunityPublicationBody(if (form.public) "public" else "private", form.body, "recommend"))
        }
    }

    companion object {
        const val HANDLE_PAUSE_MILLIS = 350L
        private const val SAVED = "community"
        private val RELATIONS = listOf("followers", "following", "blocks")
        val PROFILE_FIELDS = setOf("display_name", "handle", "bio", "city_id", "visibility", "indexable", "venue_ids", "avatar", "remove_avatar")
    }
}
