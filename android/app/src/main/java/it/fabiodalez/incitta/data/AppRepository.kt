package it.fabiodalez.incitta.data

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * Le dipendenze arrivano dal costruttore (`AppContainer` nell'app, dei doppi
 * nei test): la memoria del telefono, il client, chi tiene la sessione, le
 * bozze dei moduli, il segnale del 401 e il nome del dispositivo.
 */
class AppRepository internal constructor(
    /* La memoria del telefono: `LocalStore` nell'app, una memoria finta nei test. */
    private val store: AppStorage,
    private val api: ApiClient,
    /* La sessione e le regole con cui cambia stanno in `SessionKeeper`; qui si legge soltanto. */
    private val sessions: SessionKeeper,
    /* Le bozze dei moduli di registrazione (Q2): seguono la sessione, vedi `clearAuthenticatedState` e `acceptSession`. */
    private val applicationDrafts: it.fabiodalez.incitta.data.management.ApplicationDrafts,
    expiry: SessionExpiry,
    private val deviceName: String,
) {

    suspend fun sponsoredBanner(excludeEvent: String?, venue: String? = null, tag: String? = null, filters: Map<String, String> = emptyMap()): SponsoredBanner? =
        api.get<ApiEnvelope<SponsoredBanner?>>("sponsorships/banner?platform=android" +
            filters.filterKeys { it in setOf("category", "date", "from", "to") }.entries.joinToString("") { "&${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" } +
            (excludeEvent?.let { "&exclude_event=" + URLEncoder.encode(it, "UTF-8") } ?: "") +
            (venue?.let { "&venue=" + URLEncoder.encode(it, "UTF-8") } ?: "") +
            (tag?.let { "&tag=" + URLEncoder.encode(it, "UTF-8") } ?: ""), _session.value?.token).data

    suspend fun sponsorshipMetric(banner: SponsoredBanner, click: Boolean, page: String) = api.sponsorshipMetric(banner, click, page)

    private val _session get() = sessions.session
    val session: StateFlow<Session?> = sessions.session

    private val savedMutex = Mutex()
    private val _savedIds = MutableStateFlow(if (_session.value == null) store.guestSavedIds() else emptySet())
    val savedIds: StateFlow<Set<Long>> = _savedIds.asStateFlow()

    fun cachedOccurrences(): List<Occurrence> = store.cachedOccurrences()
    fun clearDiscoveryCache() = store.cacheOccurrences(emptyList())

    suspend fun bookingAvailability(id: Long): BookingAvailability =
        api.get<ApiEnvelope<BookingAvailability>>("occurrences/$id/booking").data

    suspend fun bookings(): List<Booking> = bookingList().bookings

    /** Tutte le pagine delle prenotazioni; le assenze recenti si leggono dal `meta` della prima. */
    suspend fun bookingList(): BookingList {
        val token = requireNotNull(_session.value?.token)
        val result = mutableListOf<Booking>()
        var noShows = 0
        var page: Int? = 1
        while (page != null) {
            val response = api.get<ApiEnvelope<List<Booking>>>("me/bookings?page=$page", token)
            result.addAll(response.data)
            if (page == 1) noShows = response.meta?.noShows ?: 0
            page = response.meta?.nextPage
        }
        val user = _session.value
        if (user?.token == token) store.writeBookings(StoredBookings(user.user.id, java.time.Instant.now().toString(), result))
        return BookingList(result, noShows)
    }

    /** 11. L'ultima lettura riuscita dei biglietti di chi è dentro, se c'è. */
    fun cachedBookings(): StoredBookings? = _session.value?.user?.id?.let(store::readBookings)

    /** 12. Il biglietto inviato per email: il server non conserva l'indirizzo. */
    suspend fun sendTicket(ticketId: Long, email: String): String? =
        api.post<ApiEnvelope<ApiMessage>, TicketSendBody>("me/tickets/$ticketId/send", TicketSendBody(email.trim(), consent = true), requireNotNull(_session.value?.token)).data.message

    /** 8 e 9. Locali nascosti ed esigenze di accesso, letti dalle preferenze di contenuto. */
    suspend fun contentProfile(): ContentProfileSelection =
        api.get<ApiEnvelope<ContentProfile>>("me/content-preferences", requireNotNull(_session.value?.token)).data.selection

    suspend fun setVenueHidden(venueId: Long, hidden: Boolean) =
        api.send("me/hidden-venues/$venueId", if (hidden) "POST" else "DELETE", requireNotNull(_session.value?.token))

    /** 13. Le date per cui la persona ha chiesto un avviso. */
    suspend fun availabilityAlerts(): Set<Long> =
        api.get<ApiEnvelope<List<Long>>>("me/availability-alerts", requireNotNull(_session.value?.token)).data.toSet()

    suspend fun setAvailabilityAlert(occurrenceId: Long, active: Boolean) =
        api.send("me/availability-alerts/$occurrenceId", if (active) "POST" else "DELETE", requireNotNull(_session.value?.token))

    /** Le date per cui la persona aspetta l'apertura delle prenotazioni. */
    suspend fun openingAlerts(): Set<Long> =
        api.get<ApiEnvelope<List<Long>>>("me/opening-alerts", requireNotNull(_session.value?.token)).data.toSet()

    suspend fun setOpeningAlert(occurrenceId: Long, active: Boolean) =
        api.send("me/opening-alerts/$occurrenceId", if (active) "POST" else "DELETE", requireNotNull(_session.value?.token))

    /** Gli eventi passati di cui la persona aspetta la prossima edizione. */
    suspend fun editionAlerts(): Set<Long> =
        api.get<ApiEnvelope<List<Long>>>("me/edition-alerts", requireNotNull(_session.value?.token)).data.toSet()

    suspend fun setEditionAlert(eventId: Long, active: Boolean) =
        api.send("me/edition-alerts/$eventId", if (active) "POST" else "DELETE", requireNotNull(_session.value?.token))

    /** 14. Le mie serate, una pagina per volta. */
    suspend fun attended(page: Int): ApiEnvelope<List<AttendedEvening>> =
        api.get("me/attended?page=$page", requireNotNull(_session.value?.token))

    /** 15. «Sono qui». */
    suspend fun createPresence(occurrenceId: Long, displayName: String?, note: String?): PresenceLink =
        api.post<ApiEnvelope<PresenceLink>, PresenceBody>(
            "me/presence",
            PresenceBody(occurrenceId, displayName?.trim()?.ifBlank { null }, note?.trim()?.ifBlank { null }),
            requireNotNull(_session.value?.token),
        ).data

    suspend fun revokePresence(token: String) =
        api.send("me/presence/${token.urlEncoded()}", "DELETE", requireNotNull(_session.value?.token))

    suspend fun saveSearch(filters: Map<String, String>, query: String): SavedSearch =
        SavedSearchesApi(api, requireNotNull(_session.value?.token)).create(SavedSearchFilters.fromApp(filters, query))

    suspend fun reserve(id: Long, body: ReserveBody): Booking =
        api.post<ApiEnvelope<Booking>, ReserveBody>("occurrences/$id/bookings", body, requireNotNull(_session.value?.token)).data

    suspend fun cancelBooking(id: Long, ticketId: Long?): Booking =
        api.post<ApiEnvelope<Booking>, CancelBookingBody>("me/bookings/$id/cancel", CancelBookingBody(ticketId), requireNotNull(_session.value?.token)).data

    suspend fun resendBooking(id: Long) {
        api.post<ApiEnvelope<kotlinx.serialization.json.JsonObject>, CancelBookingBody>("me/bookings/$id/email", CancelBookingBody(), requireNotNull(_session.value?.token))
    }

    /**
     * Le date di stasera, dalla stessa porta da cui passa la schermata
     * «stasera»: `preset=tonight` sull'elenco eventi, filtri e città inclusi.
     *
     * Il widget della schermata iniziale legge di qui e non da una via propria.
     * Due vie divergono, e la seconda diverge in silenzio: nessuno apre un
     * widget per controllare se dice la stessa cosa dell'app.
     */
    suspend fun tonightOccurrences(limit: Int = 3): List<Occurrence> =
        filteredOccurrencesPage(mapOf("preset" to "tonight"), "").data.take(limit)

    /**
     * Se il server dichiara di saper emettere un pass per il portafoglio.
     *
     * Finché le credenziali dell'emittente non ci sono la risposta è falsa e
     * il pulsante non compare: un interruttore che il server ignora è peggio
     * di nessun interruttore, come già vale per le chiavi VAPID del push.
     */
    suspend fun walletAvailable(): Boolean =
        api.get<ApiEnvelope<WalletFeature>>("wallet").data.googleWallet

    /** L'indirizzo «salva nel portafoglio» per un singolo biglietto valido. */
    suspend fun walletPass(ticketId: Long): String =
        api.post<ApiEnvelope<WalletPass>, Map<String, String>>(
            "me/tickets/$ticketId/wallet",
            emptyMap(),
            requireNotNull(_session.value?.token),
        ).data.saveUrl

    suspend fun occurrences(filter: EventFilter = EventFilter.ALL): List<Occurrence> {
        val token = _session.value?.token
        val suffix = when (filter) {
            EventFilter.ALL -> ""
            EventFilter.TODAY -> "&preset=today"
            EventFilter.TOMORROW -> "&preset=tomorrow"
            EventFilter.WEEKEND -> "&preset=weekend"
            EventFilter.FREE -> "&price=free"
        }
        val items = api.get<ApiEnvelope<List<Occurrence>>>(
            "events?city=padova$suffix",
            token,
        ).data
        if (_session.value?.token != token) throw kotlinx.coroutines.CancellationException("Session changed")
        if (filter == EventFilter.ALL) store.cacheOccurrences(items)
        return items
    }

    suspend fun eventsByTag(slug: String): List<Occurrence> =
        api.get<ApiEnvelope<List<Occurrence>>>(
            "events?city=padova&tags=${slug.urlEncoded()}",
            _session.value?.token,
        ).data

    suspend fun eventsByCategory(slug: String): List<Occurrence> =
        api.get<ApiEnvelope<List<Occurrence>>>(
            "events?city=padova&categories=${slug.urlEncoded()}",
            _session.value?.token,
        ).data

    suspend fun search(query: String): SearchResults =
        api.get<ApiEnvelope<SearchResults>>(
            "search?city=padova&q=${query.urlEncoded()}",
            _session.value?.token,
        ).data

    suspend fun eventWeather(id: Long): EventWeather = api.get<ApiEnvelope<EventWeather>>("occurrences/$id/weather").data

    suspend fun eventComments(slug: String, page: Int, thread: Long?, repliesPage: Int): EventCommentPage {
        val token = _session.value?.token
        val target = thread?.let { "&commento=$it" }.orEmpty()
        val result = api.get<ApiEnvelope<EventCommentPage>>("events/${slug.urlEncoded()}/comments?commenti=$page&risposte=$repliesPage$target", token).data
        if (_session.value?.token != token) throw kotlinx.coroutines.CancellationException("Session changed")
        return result
    }

    suspend fun postComment(slug: String, body: String, parentId: Long?): Long {
        return api.post<ApiEnvelope<CommentPosted>, CommentBody>("events/${slug.urlEncoded()}/comments", CommentBody(body.trim(), parentId), requireNotNull(_session.value?.token)).data.id
    }

    suspend fun reactComment(slug: String, id: Long, type: String) {
        api.post<ApiEnvelope<kotlinx.serialization.json.JsonObject>, CommentReactionBody>("events/${slug.urlEncoded()}/comments/$id/reaction", CommentReactionBody(type), requireNotNull(_session.value?.token))
    }

    suspend fun deleteComment(slug: String, id: Long) {
        api.delete<ApiEnvelope<ApiMessage>>("events/${slug.urlEncoded()}/comments/$id", requireNotNull(_session.value?.token))
    }

    suspend fun resendConfirmation() {
        api.post<ApiEnvelope<ApiMessage>, Map<String, String>>("auth/verification/resend", emptyMap(), requireNotNull(_session.value?.token))
    }

    /**
     * Il collegamento di conferma riportato dal sito, rimandato **col token**:
     * così il server sa che chi conferma è chi si è registrato, e il primo
     * accesso col collegamento via email non azzera più password e sessioni.
     */
    suspend fun confirmEmailLink(url: String) {
        api.post<ApiEnvelope<ApiMessage>, Map<String, String>>("auth/verify-email", mapOf("url" to url), requireNotNull(_session.value?.token))
    }

    suspend fun venueReviews(slug: String, page: Int = 1): VenueReviewPage =
        api.get<ApiEnvelope<VenueReviewPage>>("venues/${slug.urlEncoded()}/reviews?page=$page", _session.value?.token).data

    suspend fun submitVenueReview(slug: String, rating: Int?, body: String, revision: Int) {
        api.post<ApiEnvelope<ApiMessage>, VenueReviewBody>("venues/${slug.urlEncoded()}/reviews", VenueReviewBody(rating, body.trim().ifBlank { null }, revision), requireNotNull(_session.value?.token))
    }

    suspend fun reportVenueReview(slug: String, id: Long, body: String) {
        api.post<ApiEnvelope<kotlinx.serialization.json.JsonObject>, kotlinx.serialization.json.JsonObject>("venues/${slug.urlEncoded()}/reviews/$id/report", kotlinx.serialization.json.buildJsonObject { put("body", kotlinx.serialization.json.JsonPrimitive(body)) }, requireNotNull(_session.value?.token))
    }
    suspend fun deleteVenueReview(slug: String) {
        api.delete<ApiEnvelope<ApiMessage>>("venues/${slug.urlEncoded()}/reviews", requireNotNull(_session.value?.token))
    }

    suspend fun venues(openNow: Boolean = false): List<Venue> =
        api.get<ApiEnvelope<List<Venue>>>("venues?city=padova" + if (openNow) "&open_now=1" else "", _session.value?.token).data

    suspend fun venue(slug: String): Venue =
        api.get<ApiEnvelope<Venue>>("venues/${slug.urlEncoded()}", _session.value?.token).data

    suspend fun venueOccurrences(slug: String): List<Occurrence> =
        api.get<ApiEnvelope<List<Occurrence>>>(
            "venues/${slug.urlEncoded()}/events?city=padova",
            _session.value?.token,
        ).data

    suspend fun venuePastOccurrences(slug: String): List<Occurrence> =
        api.get<ApiEnvelope<List<Occurrence>>>(
            "venues/${slug.urlEncoded()}/past?city=padova",
            _session.value?.token,
        ).data

    suspend fun mapMarkers(filter: EventFilter = EventFilter.TODAY, filters: Map<String, String>? = null): List<MapMarker> {
        val suffix = if (filters != null) "&" + filterQuery(filters, filters["q"].orEmpty()) else when (filter) {
            EventFilter.ALL -> ""
            EventFilter.TODAY -> "&preset=today"
            EventFilter.TOMORROW -> "&preset=tomorrow"
            EventFilter.WEEKEND -> "&preset=weekend"
            EventFilter.FREE -> "&price=free"
        }
        return api.get<ApiEnvelope<List<MapMarker>>>(
            "map/occurrences?city=padova$suffix",
            _session.value?.token,
        ).data
    }

    suspend fun detail(slug: String): EventDetail =
        api.get<ApiEnvelope<EventDetail>>("events/${slug.urlEncoded()}", _session.value?.token).data

    suspend fun occurrenceByNumber(slug: String, number: Int): Occurrence =
        api.get<ApiEnvelope<Occurrence>>("events/${slug.urlEncoded()}/dates/$number", _session.value?.token).data

    suspend fun occurrence(id: Long): Occurrence =
        api.get<ApiEnvelope<Occurrence>>("occurrences/$id", _session.value?.token).data

    fun privacyConsent(): Boolean? = store.privacyConsent()

    fun setPrivacyConsent(accepted: Boolean) = store.setPrivacyConsent(accepted)

    suspend fun login(email: String, password: String): User {
        // Prevent stale data from one account surviving an account switch.
        clearAuthenticatedState()
        /* Se l'account non è ancora confermato il server rimanda il collegamento
           (403 EMAIL_CONFIRMATION_PENDING): lo scambio vuole il verificatore di
           questa installazione, quindi la sfida parte con ogni accesso. */
        val previous = store.readMagicVerifier()
        val verifier = MagicLinkProof.createVerifier()
        store.writeMagicVerifier(verifier)
        val payload = try {
            api.post<ApiEnvelope<AuthPayload>, LoginBody>(
                "auth/login",
                LoginBody(email.trim(), password, deviceName, MagicLinkProof.challenge(verifier)),
            ).data
        } catch (error: Throwable) {
            /* Nessun collegamento nuovo è partito: resta valido quello chiesto prima
               (una registrazione o un link di accesso ancora da aprire). */
            if (!awaitsEmailConfirmation(error)) {
                if (previous != null) store.writeMagicVerifier(previous) else store.clearMagicVerifier()
            }
            throw error
        }
        store.clearMagicVerifier()
        acceptSession(payload)
        runCatching {
            mergeGuestWishlist()
            refreshServerWishlist()
        }
        return payload.user
    }

    /**
     * La registrazione non consegna più il token (D64): il server risponde 202
     * «Ti abbiamo scritto» sia per un indirizzo nuovo sia per uno già usato.
     * Il verificatore PKCE resta in questo telefono; l'accesso si completa in
     * [exchangeMagicToken] quando l'utente apre il collegamento, che conferma
     * l'indirizzo e lascia valida la password scelta qui. I salvati da ospite
     * restano dove sono e si uniscono all'account in quel momento.
     *
     * Rifare la registrazione con gli stessi dati è il reinvio: il server
     * riconosce la password giusta e riparte il collegamento, legato al nuovo
     * verificatore.
     */
    suspend fun register(firstName: String, lastName: String, email: String, password: String): String? {
        val verifier = MagicLinkProof.createVerifier()
        store.writeMagicVerifier(verifier)
        return api.post<ApiEnvelope<ApiMessage>, RegisterBody>(
            "auth/register",
            RegisterBody(listOf(firstName.trim(), lastName.trim()).filter(String::isNotBlank).joinToString(" ").ifBlank { null }, email.trim(), password, password, deviceName,
                firstName.trim().ifBlank { null }, lastName.trim().ifBlank { null }, MagicLinkProof.challenge(verifier)),
        ).data.message
    }

    suspend fun requestMagicLink(email: String) {
        val verifier = MagicLinkProof.createVerifier()
        store.writeMagicVerifier(verifier)
        api.post<ApiEnvelope<ApiMessage>, MagicLinkBody>("auth/magic-link", MagicLinkBody(email.trim(), MagicLinkProof.challenge(verifier)))
    }

    /**
     * `registration` è vero quando il collegamento chiude la registrazione
     * chiesta da questo telefono (Q2): un modulo compilato da ospite allora
     * parte da solo. Falso per l'accesso a un account che c'era già.
     */
    suspend fun exchangeMagicToken(rawToken: String): MagicSignIn {
        val verifier = store.readMagicVerifier() ?: error("Richiedi un nuovo link da questo dispositivo.")
        val payload = api.post<ApiEnvelope<AuthPayload>, MagicExchangeBody>(
            "auth/magic-link/exchange",
            MagicExchangeBody(rawToken, verifier, deviceName),
        ).data
        store.clearMagicVerifier()
        clearAuthenticatedState()
        acceptSession(payload)
        runCatching {
            mergeGuestWishlist()
            refreshServerWishlist()
        }
        return MagicSignIn(payload.user, payload.registration)
    }

    suspend fun filteredOccurrencesPage(filters: Map<String, String>, query: String, cursor: String? = null): ApiEnvelope<List<Occurrence>> {
        val token = _session.value?.token
        val parameters = filterQuery(mapOf("city" to "padova") + filters + ("limit" to "50"), query)
        val page = api.get<ApiEnvelope<List<Occurrence>>>("events?$parameters" + (cursor?.let { "&cursor=${it.urlEncoded()}" } ?: ""), token)
        if (_session.value?.token != token) throw kotlinx.coroutines.CancellationException("Session changed")
        return page
    }

    /** Restituisce le sovrapposizioni segnalate dal server quando la data viene salvata. */
    suspend fun toggleSaved(occurrenceId: Long): List<SavedConflict> = savedMutex.withLock {
        val token = _session.value?.token
        if (token == null) {
            val next = _savedIds.value.toMutableSet().apply {
                if (!add(occurrenceId)) remove(occurrenceId)
            }.toSet()
            _savedIds.value = next
            store.setGuestSaved(next)
            return@withLock emptyList()
        }

        /* Un 401 qui, come in ogni altra chiamata, chiude la sessione dentro `ApiClient` (`SessionExpiry`) prima di arrivare a chi ha chiamato. */
        if (occurrenceId in _savedIds.value) {
            api.delete<ApiEnvelope<ApiMessage>>("me/saved/$occurrenceId", token)
            if (_session.value?.token != token) throw kotlinx.coroutines.CancellationException("Session changed")
            _savedIds.value = _savedIds.value - occurrenceId
            emptyList()
        } else {
            val result = api.post<ApiEnvelope<SaveResult>, SaveBody>(
                "me/saved",
                SaveBody(occurrenceId),
                token,
                idempotent = true,
            ).data
            if (_session.value?.token != token) throw kotlinx.coroutines.CancellationException("Session changed")
            _savedIds.value = _savedIds.value + occurrenceId
            result.conflicts.filter { it.occurrenceId != occurrenceId }
        }
    }

    suspend fun savedOccurrences(): List<Occurrence> = savedMutex.withLock {
        val token = _session.value?.token
        if (token == null) {
            val cached = cachedOccurrences().associateBy(Occurrence::occurrenceId)
            return@withLock coroutineScope {
                _savedIds.value.map { id ->
                    async { cached[id] ?: runCatching { occurrence(id) }.getOrNull() }
                }.awaitAll().filterNotNull().sortedBy(Occurrence::startsAt)
            }
        }
        mergeGuestWishlist()
        val result = mutableListOf<Occurrence>()
        var cursor: String? = null
        val seen = mutableSetOf<String>()
        do {
            if (_session.value?.token != token) throw kotlinx.coroutines.CancellationException("Session changed")
            val page = api.get<ApiEnvelope<List<Occurrence>>>("me/saved?city=padova&upcoming=0&limit=50" + (cursor?.let { "&cursor=${it.urlEncoded()}" } ?: ""), token)
            result += page.data
            cursor = page.meta?.nextCursor?.takeIf { seen.add(it) }
        } while (cursor != null)
        result.distinctBy(Occurrence::occurrenceId).sortedBy(Occurrence::startsAt).also { items ->
            if (_session.value?.token != token) throw kotlinx.coroutines.CancellationException("Session changed")
            _savedIds.value = items.map(Occurrence::occurrenceId).toSet()
        }
    }

    fun appearance(): String = _session.value?.user?.appearance ?: store.guestAppearance()

    /**
     * La vista degli elenchi: quella del profilo, se c'è, altrimenti l'ultima
     * usata su questo dispositivo, altrimenti le card a tutta riga.
     */
    fun cardLayout(): String = _session.value?.user?.cardLayout?.takeIf { it in CARD_LAYOUTS } ?: store.cardLayout() ?: "full"

    /** La ricorda il dispositivo; con un accesso anche il profilo, che la porta sul sito. */
    suspend fun setCardLayout(value: String) {
        require(value in CARD_LAYOUTS)
        store.setCardLayout(value)
        val current = _session.value ?: return
        appearanceRevision++
        val user = api.execute<ApiEnvelope<User>>("me", "PATCH", "{\"card_layout\":\"$value\"}", current.token).data
        rememberUser(current.token, user)
    }

    /**
     * Appena entrati, un profilo senza vista prende quella usata qui da
     * ospite; un profilo che ne ha una la lascia anche al dispositivo, così
     * resta dopo l'uscita.
     */
    suspend fun reconcileCardLayout() {
        val user = _session.value?.user ?: return
        val profile = user.cardLayout?.takeIf { it in CARD_LAYOUTS }
        val local = store.cardLayout()
        when {
            profile != null -> if (profile != local) store.setCardLayout(profile)
            local != null && local != "full" -> setCardLayout(local)
        }
    }
    private var appearanceRevision = 0
    private var appearanceUpdating = false

    suspend fun setAppearance(value: String) {
        require(value in listOf("dark", "light"))
        appearanceRevision++
        val current = _session.value
        if (current == null) { store.setGuestAppearance(value); return }
        appearanceUpdating = true
        try {
            val user = api.execute<ApiEnvelope<User>>("me", "PATCH", "{\"appearance\":\"$value\"}", current.token).data
            if (_session.value?.token != current.token) throw kotlinx.coroutines.CancellationException("Session changed")
            rememberUser(current.token, user)
        } finally { appearanceUpdating = false }
    }

    suspend fun refreshProfile() {
        if (appearanceUpdating) return
        val revision = appearanceRevision
        val current = _session.value ?: return
        /* Con un 401 la sessione la chiude `ApiClient` (`SessionExpiry`), come per ogni altra chiamata. */
        val user = api.get<ApiEnvelope<User>>("me", current.token).data
        if (revision != appearanceRevision) return
        rememberUser(current.token, user)
    }

    /*
     * Il profilo appena letto entra nella sessione, se è ancora quella. La
     * sessione cifrata si riscrive solo quando l'utente è cambiato, e fuori
     * dal thread principale: la cifratura passa dal Keystore.
     */
    private suspend fun rememberUser(token: String, user: User): Boolean =
        kotlinx.coroutines.withContext(api.io) { sessions.updateUser(token, user) }

    suspend fun logout() {
        _session.value?.token?.let { token ->
            runCatching { api.post<ApiEnvelope<ApiMessage>, Map<String, String>>("auth/logout", emptyMap(), token) }
        }
        clearAuthenticatedState()
    }

    suspend fun deleteAccount(password: String) {
        val token = _session.value?.token ?: return
        api.delete<ApiEnvelope<ApiMessage>, DeleteAccountBody>(
            "me",
            DeleteAccountBody("CANCELLA", password),
            token,
        )
        clearAuthenticatedState()
    }

    private suspend fun acceptSession(payload: AuthPayload) {
        val session = Session(payload.token, payload.user, payload.expiresAt)
        /* Un altro account non trova le bozze di chi c'era prima; quelle dell'ospite restano per il primo accesso. */
        applicationDrafts.forgetOthers(session.user.id)
        /* La cifratura della sessione passa dal Keystore: fuori dal thread principale. */
        kotlinx.coroutines.withContext(api.io) { sessions.accept(session) }
        // Keep guest ids in storage until the merge transaction has succeeded.
        _savedIds.value = emptySet()
    }

    private suspend fun mergeGuestWishlist() {
        val guestIds = store.guestSavedIds()
        val token = _session.value?.token ?: return
        if (guestIds.isEmpty()) return

        api.post<ApiEnvelope<MergeResult>, MergeBody>(
            "me/saved/merge",
            MergeBody(guestIds.toList()),
            token,
            idempotent = true,
        )
        store.setGuestSaved(emptySet())
    }

    private suspend fun refreshServerWishlist() {
        savedOccurrences()
    }

    /*
     * Ogni chiusura della sessione passa da qui: l'uscita, l'eliminazione
     * dell'account, un nuovo accesso e il 401 di una sessione revocata o
     * scaduta (dal segnale qui sotto). Le bozze dei moduli scritte da collegati vanno via con lei;
     * quelle scritte da ospite restano, perché `login` e lo scambio del
     * collegamento passano da qui proprio prima del primo accesso.
     */
    private fun clearAuthenticatedState() {
        sessions.close()
        afterSessionClosed()
    }

    private fun afterSessionClosed() {
        applicationDrafts.forgetOthers(null)
        _savedIds.value = store.guestSavedIds()
    }

    /*
     * Il 401 di una richiesta qualunque (profilo, gestione, redazione, un
     * pannello con il suo client): `ApiClient` dice quale token il server ha
     * rifiutato, e la sessione si chiude come con l'uscita, una volta sola e
     * solo se è ancora quella. Arriva dal thread della rete: la pulizia gira
     * dentro `SessionKeeper.expire`, così un accesso fatto intanto non può
     * finire prima di lei e perdere le bozze appena scritte.
     */
    init {
        expiry.listen { token -> sessions.expire(token) { afterSessionClosed() } }
    }

    private fun String.urlEncoded(): String = URLEncoder.encode(this, StandardCharsets.UTF_8.toString())
}

/** L'accesso dal collegamento spedito per posta: l'utente e se chiude una registrazione di questo telefono. */
data class MagicSignIn(val user: User, val registration: Boolean)

enum class EventFilter { ALL, TODAY, TOMORROW, WEEKEND, FREE }
