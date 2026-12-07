package it.fabiodalez.incitta

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.fabiodalez.incitta.data.ApiException
import it.fabiodalez.incitta.data.PendingEmailConfirmation
import it.fabiodalez.incitta.data.awaitsEmailConfirmation
import it.fabiodalez.incitta.data.loginFailureMessage
import it.fabiodalez.incitta.data.requestFailureMessage
import it.fabiodalez.incitta.data.requiresEmailVerification
import it.fabiodalez.incitta.data.isEmailConfirmationLink
import it.fabiodalez.incitta.data.shouldShowOffline
import it.fabiodalez.incitta.data.selectOccurrence
import it.fabiodalez.incitta.data.AppRepository
import it.fabiodalez.incitta.data.EventDetail
import it.fabiodalez.incitta.data.EventFilter
import it.fabiodalez.incitta.data.MapMarker
import it.fabiodalez.incitta.data.Occurrence
import it.fabiodalez.incitta.data.Tag
import it.fabiodalez.incitta.data.Venue
import it.fabiodalez.incitta.data.Session
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

enum class AppTab { HOME, EVENTS, MAP, SEARCH, SAVED, ACCOUNT, CALENDAR, VENUES, TICKETS, ATTENDED }

internal fun navigationTarget(tab: AppTab, authenticated: Boolean): AppTab =
    if (tab == AppTab.SAVED && !authenticated) AppTab.ACCOUNT else tab

data class AppUiState(
    val communityDestination: String? = null,
    /* «Proponi un evento» (Q1), aperto sopra la scheda corrente; cambiando scheda si chiude. */
    val submissionOpen: Boolean = false,
    /* Q2: il modulo di registrazione da riaprire nella gestione dopo l'accesso (con la bozza del telefono), come nome della bozza (`DraftScopes`). */
    val applicationScope: String? = null,
    val appearance: String = "dark",
    val defaultAppearance: String = "dark",
    val appearanceSaving: Boolean = false,
    /* La vista degli elenchi: `full`, `grid` o `list` (vedi `CARD_LAYOUTS`). */
    val cardLayout: String = "full",
    /* Il giorno scelto nel Calendario (`yyyy-MM-dd`); null vuol dire oggi. */
    val calendarDay: String? = null,
    /* Il banner «Crea un calendario personalizzato» apre il Calendario con le opzioni già aperte. */
    val calendarSetup: Boolean = false,
    val bookings: List<it.fabiodalez.incitta.data.Booking> = emptyList(),
    /* Prenotazioni recenti a cui la persona non si è presentata (`meta.no_shows`). */
    val noShows: Int = 0,
    val bookingDate: Occurrence? = null,
    val bookingAvailability: it.fabiodalez.incitta.data.BookingAvailability? = null,
    val bookingBusy: Boolean = false,
    val bookingError: String? = null,
    /**
     * L'ultimo errore dei biglietti è il 403 `EMAIL_VERIFICATION_REQUIRED`:
     * sotto il messaggio del server compare l'invito a confermare l'email.
     */
    val bookingVerificationRequired: Boolean = false,
    val bookingRequestKey: String = "",
    /*
     * Il biglietto nel portafoglio: `walletEnabled` arriva dal server e vale
     * come permesso di disegnare il pulsante — finché l'emittente Google non
     * è configurato resta falso e il pulsante non esiste. `walletLink` è il
     * link firmato da aprire una volta sola, poi la schermata lo consuma.
     */
    val walletEnabled: Boolean = false,
    val walletLink: String? = null,
    /** 11. Valorizzato solo quando i biglietti mostrati vengono dalla copia locale. */
    val bookingsSavedAt: String? = null,
    /** 8 e 9. Dalle preferenze di contenuto della persona. */
    val hiddenVenueIds: Set<Long> = emptySet(),
    val accessNeeds: List<String> = emptyList(),
    val profileAccessDismissed: Boolean = false,
    /** 5. Il filtro «Aperti adesso» dell'elenco dei locali, con il suo elenco a parte. */
    val venuesOpenNow: Boolean = false,
    val openNowVenues: List<Venue>? = null,
    val openNowLoading: Boolean = false,
    val openNowError: String? = null,
    /** 15. I link «sono qui» creati in questa sessione dell'app, per data. */
    val presenceLinks: Map<Long, it.fabiodalez.incitta.data.PresenceLink> = emptyMap(),
    val presenceBusy: Boolean = false,
    val tab: AppTab = AppTab.HOME,
    val sponsoredBanner: it.fabiodalez.incitta.data.SponsoredBanner? = null,
    val occurrences: List<Occurrence> = emptyList(),
    val eventFilter: EventFilter = EventFilter.ALL,
    val searchResults: List<Occurrence> = emptyList(),
    val searchNextCursor: String? = null,
    val searchError: String? = null,
    val isLoadingMoreEvents: Boolean = false,
    val searchVenues: List<Venue> = emptyList(),
    val searchOrganizers: List<it.fabiodalez.incitta.data.Organizer> = emptyList(),
    val searchTags: List<Tag> = emptyList(),
    val activeTag: Tag? = null,
    val discoveryFilters: Map<String, String> = emptyMap(),
    val discoverySummary: String? = null,
    val venues: List<Venue> = emptyList(),
    val mapFilter: EventFilter = EventFilter.TODAY,
    val mapSearchFilters: Map<String, String>? = null,
    val mapMarkers: List<MapMarker> = emptyList(),
    val mapPreviewEvents: List<Occurrence> = emptyList(),
    val mapPreviewTotal: Int = 0,
    val isMapLoading: Boolean = false,
    val savedOccurrences: List<Occurrence> = emptyList(),
    val savedIds: Set<Long> = emptySet(),
    val session: Session? = null,
    val selected: EventDetail? = null,
    val relatedOccurrences: List<Occurrence> = emptyList(),
    val selectedVenue: Venue? = null,
    val venueOccurrences: List<Occurrence> = emptyList(),
    val venuePastOccurrences: List<Occurrence> = emptyList(),
    val privacyConsent: Boolean? = null,
    val isLoading: Boolean = true,
    val isSearching: Boolean = false,
    val isAuthenticating: Boolean = false,
    val authError: String? = null,
    /* «Controlla la posta»: la registrazione (o l'accesso a un account mai confermato) ha spedito il collegamento che conferma ed entra (D64). */
    val pendingEmailConfirmation: PendingEmailConfirmation? = null,
    val isOffline: Boolean = false,
    val message: String? = null,
    /* Il gettone di una raccolta condivisa aperta da un link `/raccolte/{token}`. */
    val sharedCollectionToken: String? = null,
    /* Il sondaggio fra amici aperto da un link `/sondaggi/{token}` o appena creato. */
    val poll: it.fabiodalez.incitta.data.OpenPoll? = null,
    /* Il link del sito arrivato da fuori con l'app già aperta: vedi `LinkVisit`. */
    val linkVisit: LinkVisit = LinkVisit(),
) {
    /** Il sondaggio da mostrare: si nasconde mentre sopra c'è la scheda di un altro evento o di un locale, e torna con «indietro». */
    val visiblePoll: String? get() = poll?.takeIf { open -> open.under == it.fabiodalez.incitta.data.detailUnder(selected, selectedVenue) }?.token
}

/**
 * Quando la schermata del biglietto disegna «Aggiungi a Google Wallet».
 *
 * Tre condizioni, e nessuna è superflua: il server deve dichiarare di saper
 * emettere il pass, il biglietto deve essere valido (un annullato o un già
 * usato non ha pass, e il server risponderebbe 404) e deve esserci il codice
 * di ingresso, perché è quello che finisce nel codice a barre del pass.
 */
internal fun AppUiState.offersWalletPass(ticket: it.fabiodalez.incitta.data.AdmissionTicket): Boolean =
    walletEnabled && ticket.status == "valid" && ticket.qrPayload != null

internal fun AppUiState.supportsSponsoredBanner(): Boolean = bookingDate == null &&
    (selected != null || selectedVenue != null || tab in listOf(AppTab.HOME, AppTab.SEARCH, AppTab.VENUES) ||
        (tab == AppTab.ACCOUNT && session != null))

/*
 * Le dipendenze arrivano dal costruttore: nell'app le prende `Factory` da
 * `AppContainer`, nei test sono un `AppRepository` con il server finto, un
 * quaderno delle bozze in memoria e una funzione per i testi. Niente
 * `Application`: i testi di `res/values` passano da `AppTexts`.
 */
class MainViewModel internal constructor(
    private val repository: AppRepository,
    /* Q2: le bozze dei moduli di registrazione scritte anche da ospite; si cancellano all'uscita dall'account. */
    private val applicationDrafts: it.fabiodalez.incitta.data.management.ApplicationDrafts,
    private val texts: AppTexts,
) : ViewModel() {
    companion object {
        internal fun create(container: AppContainer) = MainViewModel(container.repository, container.applicationDrafts, container.texts)

        /** Per `viewModels { MainViewModel.Factory }`: le dipendenze sono quelle del contenitore dell'applicazione. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { create(checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]).appContainer) }
        }
    }

    private sealed interface DetailSnapshot {
        data class Event(val detail: EventDetail, val related: List<Occurrence>) : DetailSnapshot
        data class Place(val venue: Venue, val upcoming: List<Occurrence>, val past: List<Occurrence>) : DetailSnapshot
    }

    private val _state = MutableStateFlow(
        AppUiState(
            appearance = repository.appearance(),
            defaultAppearance = repository.appearance(),
            cardLayout = repository.cardLayout(),
            occurrences = repository.cachedOccurrences(),
            session = repository.session.value,
            privacyConsent = repository.privacyConsent(),
        ),
    )
    val state: StateFlow<AppUiState> = _state.asStateFlow()
    fun openCommunityDestination(url: String) {
        /* La prenotazione sta sopra la community: lasciata aperta coprirebbe quello che il link ha chiesto. */
        _state.value = _state.value.copy(communityDestination = url, bookingDate = null, bookingAvailability = null)
    }
    fun openSharedCollection(token: String, fromLink: Boolean = false) {
        if (!it.fabiodalez.incitta.data.CollectionsRoutes.validToken(token)) return
        if (!fromLink) { _state.value = _state.value.copy(sharedCollectionToken = token); return }
        /* La raccolta si disegna sotto le schede: da un link le schede si chiudono, o resterebbe nascosta. */
        detailJob?.cancel()
        detailHistory.clear()
        _state.value = _state.value.copy(
            sharedCollectionToken = token, selected = null, selectedVenue = null, poll = null,
            bookingDate = null, bookingAvailability = null, submissionOpen = false, isLoading = false,
            linkVisit = _state.value.linkVisit.over(LinkScreen.COLLECTION, 0),
        )
    }
    fun closeSharedCollection() {
        _state.value = _state.value.let { it.copy(sharedCollectionToken = null, linkVisit = it.linkVisit.closed(LinkScreen.COLLECTION)) }
    }
    fun openPoll(token: String, fromLink: Boolean = false) {
        if (!it.fabiodalez.incitta.data.PollsRoutes.validToken(token)) return
        // Una scheda che stava ancora arrivando si metterebbe sopra il sondaggio appena chiesto.
        detailJob?.cancel()
        val current = _state.value
        _state.value = current.copy(
            poll = it.fabiodalez.incitta.data.OpenPoll(token, it.fabiodalez.incitta.data.detailUnder(current.selected, current.selectedVenue), (current.poll?.opening ?: 0) + 1),
            bookingDate = null, bookingAvailability = null, submissionOpen = false, isLoading = false,
            linkVisit = if (fromLink) current.linkVisit.joined(LinkScreen.POLL, detailHistory.size) else current.linkVisit,
        )
    }
    fun closePoll() {
        _state.value = _state.value.let { it.copy(poll = null, linkVisit = it.linkVisit.closed(LinkScreen.POLL)) }
    }
    /** Un link del sito che porta a una scheda dell'app (mappa, biglietti, una categoria…): quello che c'era sopra si chiude, come toccando la barra in basso. */
    fun openTabLink(open: () -> Unit) {
        detailJob?.cancel()
        _state.value = _state.value.copy(
            poll = null, sharedCollectionToken = null, bookingDate = null, bookingAvailability = null, submissionOpen = false, isLoading = false,
        )
        open()
        _state.value = _state.value.let { it.copy(linkVisit = it.linkVisit.tab()) }
    }
    /** Da un sondaggio alla scheda del suo evento: se è quella da cui si è arrivati basta chiudere il sondaggio. */
    fun openPollEvent(slug: String) {
        if (_state.value.selected?.slug == slug) closePoll() else openSlug(slug)
    }
    /** Chi apre il link senza un account accede e poi ritrova il sondaggio. */
    fun loginForPoll(token: String) {
        selectTab(AppTab.ACCOUNT)
        pollLoginToken = token
    }
    fun openSubmission() {
        _state.value = _state.value.copy(submissionOpen = true)
    }
    fun closeSubmission() {
        _state.value = _state.value.copy(submissionOpen = false)
    }
    fun consumeCommunityDestination(url: String) {
        if(_state.value.communityDestination == url) _state.value = _state.value.copy(communityDestination = null)
    }
    /* Le visualizzazioni già mandate: una per gettone (vedi `impressionKey`). */
    private val bannerImpressions = mutableSetOf<String>()
    private var discoveryGeneration = 0

    suspend fun refreshSponsoredBanner(excludeEvent: String?) {
        val generation = discoveryGeneration
        try {
            val current = _state.value
            val filters = current.discoveryFilters.toMutableMap()
            filters["categories"]?.let { filters["category"] = it }
            filters["preset"]?.let { filters["date"] = it }
            if (current.tab == AppTab.HOME) {
                when (current.eventFilter) {
                    EventFilter.TODAY -> filters["date"] = "today"
                    EventFilter.TOMORROW -> filters["date"] = "tomorrow"
                    EventFilter.WEEKEND -> filters["date"] = "weekend"
                    else -> Unit
                }
            }
            val banner = repository.sponsoredBanner(excludeEvent, current.selectedVenue?.slug, current.activeTag?.slug, filters)?.takeIf { it.validAt() && it.eventSlug != excludeEvent }
            if (generation == discoveryGeneration) _state.value = _state.value.copy(sponsoredBanner = banner)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            clearSponsoredBanner()
        }
    }

    fun clearSponsoredBanner() { _state.value = _state.value.copy(sponsoredBanner = null) }

    fun bannerMetric(banner: it.fabiodalez.incitta.data.SponsoredBanner, click: Boolean) {
        if (!banner.validAt() || (!click && !bannerImpressions.add(banner.impressionKey))) return
        val current = _state.value
        val page = when {
            current.selected != null -> "event"
            current.selectedVenue != null || current.tab == AppTab.VENUES -> "venues"
            current.tab == AppTab.ACCOUNT -> "profile"
            current.tab == AppTab.SEARCH -> "search"
            current.tab == AppTab.HOME -> "home"
            else -> "other"
        }
        viewModelScope.launch {
            try { repository.sponsorshipMetric(banner, click, page) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Measurement failure must never interrupt navigation. */ }
        }
    }
    private var searchJob: Job? = null
    private var moreEventsJob: Job? = null
    private var currentSearchQuery = ""
    private var refreshJob: Job? = null
    private var mapJob: Job? = null
    private var detailJob: Job? = null
    private var bookingJob: Job? = null
    private var contentProfileJob: Job? = null
    private var openNowJob: Job? = null
    private val detailHistory = mutableListOf<DetailSnapshot>()

    /* Una scheda evento appena aperta da un elenco: chi tiene gli avvisi (`AlertsViewModel`) li rilegge. */
    private val openedEvents = Channel<Unit>(Channel.CONFLATED)
    val eventOpened: Flow<Unit> = openedEvents.receiveAsFlow()

    init {
        viewModelScope.launch {
            combine(repository.session, repository.savedIds) { session, saved -> session to saved }
                .collect { (session, saved) ->
                    val sessionChanged = _state.value.session?.token != session?.token
                    if (sessionChanged) {
                        bookingJob?.cancel()
                        /* Anche l'elenco dei salvati è della persona di prima: con un 401 arrivato mentre la scheda Salvati era aperta restava sullo schermo, e dopo un altro accesso c'era ancora finché qualcuno non lo ricaricava. */
                        _state.value = _state.value.copy(bookings = emptyList(), noShows = 0, bookingDate = null, bookingAvailability = null, bookingBusy = false, bookingError = null, bookingVerificationRequired = false,
                            savedOccurrences = emptyList(),
                            bookingsSavedAt = null, hiddenVenueIds = emptySet(), accessNeeds = emptyList(), profileAccessDismissed = false,
                            presenceLinks = emptyMap(), presenceBusy = false)
                    }
                    _state.value = _state.value.copy(session = session, savedIds = saved, defaultAppearance = repository.appearance(), appearance = repository.appearance(), cardLayout = repository.cardLayout())
                    if (sessionChanged && session != null) {
                        viewModelScope.launch {
                            runCatching { repository.reconcileCardLayout() }.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                            _state.value = _state.value.copy(cardLayout = repository.cardLayout())
                        }
                    }
                    if (sessionChanged) interestsChanged()
                }
        }
        refresh(EventFilter.ALL)
        loadVenues()
        loadMap()
        loadContentProfile()
    }

    /**
     * The header switch saves the choice like the website does. A session-only override used to
     * mask the profile: after one tap, changing the theme in the profile no longer showed, and the
     * tap itself was forgotten at the next launch.
     */
    fun toggleQuickAppearance() = setAppearance(if (_state.value.appearance == "light") "dark" else "light", announce = false)

    fun setAppearance(value: String, announce: Boolean = true) {
        if (_state.value.appearanceSaving || value !in listOf("dark", "light")) return
        val previous = _state.value.defaultAppearance
        val token = repository.session.value?.token
        _state.value = _state.value.copy(defaultAppearance = value, appearance = value, appearanceSaving = true)
        viewModelScope.launch {
            try {
                repository.setAppearance(value)
                _state.value = _state.value.copy(defaultAppearance = repository.appearance(), appearance = repository.appearance(), message = if (announce) "Tema predefinito salvato." else _state.value.message)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (repository.session.value?.token == token) _state.value = _state.value.copy(defaultAppearance = previous, appearance = previous, message = "Salvataggio non riuscito. Riprova quando sei online.")
            } finally { _state.value = _state.value.copy(appearanceSaving = false) }
        }
    }

    fun refreshProfile() { viewModelScope.launch { synchronizeAppearance() } }

    /** I ritagli della home (Oggi, Domani, Weekend, Gratis) aprono Eventi già filtrato, come sul sito. */
    fun openEventsPreset(filter: EventFilter) {
        val (filters, summary) = when (filter) {
            EventFilter.TODAY -> mapOf("preset" to "today") to "Oggi"
            EventFilter.TOMORROW -> mapOf("preset" to "tomorrow") to "Domani"
            EventFilter.WEEKEND -> mapOf("preset" to "weekend") to "Weekend"
            EventFilter.FREE -> mapOf("price" to "free") to "Gratis"
            else -> emptyMap<String, String>() to ""
        }
        selectTab(AppTab.EVENTS)
        if (filters.isNotEmpty()) updateSearchFilters(filters, summary, "")
    }

    /** Un giorno toccato nel calendario della home apre il Calendario su quel giorno. */
    fun openCalendarDay(day: java.time.LocalDate) {
        selectTab(AppTab.CALENDAR)
        _state.value = _state.value.copy(calendarDay = day.toString())
    }

    fun selectCalendarDay(day: java.time.LocalDate) { _state.value = _state.value.copy(calendarDay = day.toString()) }

    /**
     * La vista degli elenchi cambia subito; il salvataggio nel profilo segue.
     * Se non riesce resta su questo dispositivo, e lo si dice.
     */
    fun setCardLayout(value: String) {
        if (value !in it.fabiodalez.incitta.data.CARD_LAYOUTS || value == _state.value.cardLayout) return
        _state.value = _state.value.copy(cardLayout = value)
        viewModelScope.launch {
            try { repository.setCardLayout(value) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _state.value = _state.value.copy(message = text(R.string.card_layout_not_synced)) }
        }
    }

    suspend fun synchronizeAppearance() {
        if (_state.value.appearanceSaving) return
        try { repository.refreshProfile() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Cached profile remains available offline. */ }
    }

    fun openCalendarSetup() {
        selectTab(AppTab.CALENDAR)
        if (_state.value.tab == AppTab.CALENDAR) _state.value = _state.value.copy(calendarSetup = true)
    }

    fun calendarSetupShown() {
        _state.value = _state.value.copy(calendarSetup = false)
    }

    fun selectTab(tab: AppTab) {
        commentLoginSlug = null
        pollLoginToken = null
        if (navigationTarget(tab, _state.value.session != null) != tab) {
            selectTab(AppTab.ACCOUNT)
            _state.value = _state.value.copy(message = text(R.string.saved_login_required))
            return
        }
        _state.value = _state.value.copy(bookingDate = null, bookingAvailability = null, submissionOpen = false)
        detailHistory.clear()
        _state.value = _state.value.copy(tab = tab, selected = null, selectedVenue = null, mapPreviewEvents = emptyList(), mapPreviewTotal = 0, message = null, sharedCollectionToken = null, poll = null, linkVisit = _state.value.linkVisit.left())
        if (tab == AppTab.SAVED) loadSaved()
        if (tab == AppTab.MAP) loadMap()
        if (tab == AppTab.SEARCH || tab == AppTab.VENUES) loadVenues()
        if (tab == AppTab.CALENDAR) refresh(EventFilter.ALL)
        if (tab == AppTab.HOME) refresh()
        if (tab == AppTab.EVENTS) {
            _state.value = _state.value.copy(searchVenues = emptyList(), searchTags = emptyList(), searchOrganizers = emptyList())
            loadVenues()
            search("")
        }
        if (tab == AppTab.TICKETS) loadBookings()
        if (tab == AppTab.ACCOUNT && _state.value.session != null) viewModelScope.launch {
            val token = _state.value.session?.token
            try {
                repository.refreshProfile()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (_state.value.session?.token == token && _state.value.tab == AppTab.ACCOUNT) {
                    _state.value = _state.value.copy(message = userMessage(error))
                }
            }
        }
    }

    fun startReservation(date: Occurrence) {
        if (_state.value.session == null) {
            selectTab(AppTab.ACCOUNT)
            _state.value = _state.value.copy(message = text(R.string.ticket_login_reserve))
            return
        }
        bookingJob?.cancel()
        _state.value = _state.value.copy(bookingDate = date, bookingAvailability = null, bookingBusy = true, bookingError = null, bookingVerificationRequired = false, bookingRequestKey = java.util.UUID.randomUUID().toString())
        bookingJob = viewModelScope.launch {
            try {
                val availability = repository.bookingAvailability(date.occurrenceId)
                _state.value = _state.value.copy(bookingAvailability = availability, bookingBusy = false)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(bookingBusy = false, bookingError = userMessage(error), bookingVerificationRequired = requiresEmailVerification(error))
            }
        }
    }

    fun reserve(names: List<it.fabiodalez.incitta.data.AttendeeName>, waitlist: Boolean, booker: Map<String, String>, answers: Map<String, String> = emptyMap()) {
        val date = _state.value.bookingDate ?: return
        if (_state.value.bookingBusy) return
        val token = _state.value.session?.token ?: return
        val key = _state.value.bookingRequestKey
        _state.value = _state.value.copy(bookingBusy = true, bookingError = null, bookingVerificationRequired = false)
        bookingJob = viewModelScope.launch {
            try {
                val booking = repository.reserve(date.occurrenceId, it.fabiodalez.incitta.data.ReserveBody(names.map { it.copy(firstName = it.firstName.trim(), lastName = it.lastName.trim()) }, key, waitlist, true, booker.mapValues { it.value.trim() }, it.fabiodalez.incitta.data.answersPayload(_state.value.bookingAvailability?.questions.orEmpty(), answers)))
                if (repository.session.value?.token == token) {
                    _state.value = _state.value.copy(bookingBusy = false, bookingDate = null, selected = null, selectedVenue = null, tab = AppTab.TICKETS, bookings = listOf(booking), message = text(if (booking.status == "waitlisted") R.string.ticket_waitlisted_success else R.string.ticket_reserved_success))
                    loadBookings()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(bookingBusy = false, bookingError = userMessage(error), bookingVerificationRequired = requiresEmailVerification(error))
            }
        }
    }

    private var walletJob: Job? = null
    private var walletAsked = false

    /**
     * Si chiede una volta sola se il pass esiste: è una proprietà del server,
     * non dell'account, e non cambia mentre l'app è aperta.
     */
    private fun askWalletAvailability() {
        if (walletAsked) return
        walletAsked = true
        viewModelScope.launch {
            try {
                val enabled = repository.walletAvailable()
                _state.value = _state.value.copy(walletEnabled = enabled)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // Rete assente al primo giro: si riprova al prossimo ingresso nei biglietti.
                walletAsked = false
            }
        }
    }

    fun addToWallet(ticketId: Long) {
        val token = _state.value.session?.token ?: return
        walletJob?.cancel()
        _state.value = _state.value.copy(bookingBusy = true, bookingError = null, bookingVerificationRequired = false)
        walletJob = viewModelScope.launch {
            try {
                val link = repository.walletPass(ticketId)
                if (repository.session.value?.token == token) _state.value = _state.value.copy(bookingBusy = false, walletLink = link)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                /*
                 * 404 qui non è un guasto: è il server che dice che per QUESTO
                 * biglietto un pass non c'è — annullato, già usato, o funzione
                 * appena spenta. Un messaggio di rete sarebbe fuorviante.
                 */
                val message = if (error is ApiException && error.status == 404) {
                    text(R.string.ticket_wallet_unavailable)
                } else {
                    userMessage(error)
                }
                _state.value = _state.value.copy(bookingBusy = false, bookingError = message, bookingVerificationRequired = requiresEmailVerification(error))
            }
        }
    }

    /** La schermata ha aperto il link: non va riaperto a ogni ricomposizione. */
    fun consumeWalletLink() {
        if (_state.value.walletLink != null) _state.value = _state.value.copy(walletLink = null)
    }

    fun loadBookings() {
        if (_state.value.session == null) return
        askWalletAvailability()
        bookingJob?.cancel()
        val token = _state.value.session?.token
        _state.value = _state.value.copy(bookingBusy = true, bookingError = null, bookingVerificationRequired = false)
        bookingJob = viewModelScope.launch {
            try {
                val list = repository.bookingList()
                if (repository.session.value?.token == token) _state.value = _state.value.copy(bookings = list.bookings, noShows = list.noShows, bookingBusy = false, bookingsSavedAt = null)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                /*
                 * Senza rete si mostrano i biglietti dell'ultima lettura
                 * riuscita: all'ingresso il QR serve proprio quando la rete
                 * non c'è. Un errore del server (4xx, 5xx) non è «senza rete»
                 * e resta un errore.
                 */
                val cached = if (error is IOException && repository.session.value?.token == token) repository.cachedBookings() else null
                _state.value = if (cached != null) {
                    _state.value.copy(bookings = cached.bookings, bookingsSavedAt = cached.savedAt, bookingBusy = false, bookingError = null, bookingVerificationRequired = false)
                } else {
                    _state.value.copy(bookingBusy = false, bookingError = userMessage(error), bookingVerificationRequired = requiresEmailVerification(error))
                }
            }
        }
    }

    /** 12. Il biglietto mandato per email alla persona che lo userà. */
    fun sendTicket(ticketId: Long, email: String, onSent: () -> Unit) {
        if (_state.value.bookingBusy) return
        val token = _state.value.session?.token ?: return
        if (!it.fabiodalez.incitta.data.plausibleEmail(email)) {
            _state.value = _state.value.copy(bookingError = text(R.string.ticket_send_invalid), bookingVerificationRequired = false)
            return
        }
        _state.value = _state.value.copy(bookingBusy = true, bookingError = null, bookingVerificationRequired = false)
        viewModelScope.launch {
            try {
                val message = repository.sendTicket(ticketId, email)
                if (repository.session.value?.token == token) {
                    _state.value = _state.value.copy(bookingBusy = false, message = message ?: text(R.string.ticket_send_done))
                    onSent()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(bookingBusy = false, bookingError = userMessage(error), bookingVerificationRequired = requiresEmailVerification(error))
            }
        }
    }

    fun cancelBooking(id: Long, ticketId: Long?) {
        if (_state.value.bookingBusy) return
        val token = _state.value.session?.token ?: return
        _state.value = _state.value.copy(bookingBusy = true, bookingError = null, bookingVerificationRequired = false)
        bookingJob = viewModelScope.launch {
            try {
                val booking = repository.cancelBooking(id, ticketId)
                if (repository.session.value?.token == token) _state.value = _state.value.copy(bookings = _state.value.bookings.map { if (it.id == id) booking else it }, bookingBusy = false, message = text(R.string.ticket_cancelled_success))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(bookingBusy = false, bookingError = userMessage(error), bookingVerificationRequired = requiresEmailVerification(error))
            }
        }
    }

    fun resendBooking(id: Long) {
        if (_state.value.bookingBusy) return
        val token = _state.value.session?.token ?: return
        _state.value = _state.value.copy(bookingBusy = true, bookingError = null, bookingVerificationRequired = false)
        bookingJob = viewModelScope.launch {
            try {
                repository.resendBooking(id)
                if (repository.session.value?.token == token) _state.value = _state.value.copy(bookingBusy = false, message = text(R.string.ticket_email_queued))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(bookingBusy = false, bookingError = userMessage(error), bookingVerificationRequired = requiresEmailVerification(error))
            }
        }
    }

    /**
     * Il reinvio della conferma dall'invito dei biglietti: lo stesso
     * `auth/verification/resend` dei commenti e della community. L'errore
     * resta dov'è, così l'invito non sparisce prima che la persona confermi.
     */
    fun resendEmailVerification() {
        if (_state.value.bookingBusy) return
        val token = _state.value.session?.token ?: return
        _state.value = _state.value.copy(bookingBusy = true)
        viewModelScope.launch {
            val feedback = try {
                repository.resendConfirmation()
                text(R.string.email_verification_sent)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                userMessage(error)
            }
            _state.value = if (repository.session.value?.token == token) _state.value.copy(bookingBusy = false, message = feedback) else _state.value.copy(bookingBusy = false)
        }
    }

    /**
     * «Ho confermato»: si toglie l'invito e si rilegge il profilo. Il server
     * resta l'unico giudice: se l'indirizzo non è ancora confermato, il
     * prossimo tentativo riporta lo stesso 403 e l'invito ricompare.
     */
    fun emailConfirmed() {
        _state.value = _state.value.copy(bookingError = null, bookingVerificationRequired = false)
        refreshProfile()
    }

    /**
     * `incitta://auth/verify-email`: la pagina di conferma aperta nel browser
     * senza sessione riporta qui il collegamento firmato. Senza un account
     * collegato non si manda niente: confermare senza token verificherebbe
     * l'indirizzo e basta, che il browser ha già fatto.
     */
    fun confirmEmailLink(url: String) {
        val token = repository.session.value?.token
        if (token == null) {
            _state.value = _state.value.copy(message = text(R.string.email_link_login_first))
            return
        }
        if (!isEmailConfirmationLink(url, BuildConfig.API_BASE_URL)) {
            _state.value = _state.value.copy(message = text(R.string.email_link_invalid))
            return
        }
        viewModelScope.launch {
            val feedback = try {
                repository.confirmEmailLink(url)
                emailConfirmed()
                text(R.string.email_link_confirmed)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                userMessage(error)
            }
            if (repository.session.value?.token == token) _state.value = _state.value.copy(message = feedback)
        }
    }

    fun refresh(filter: EventFilter = _state.value.eventFilter) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.value = _state.value.copy(isLoading = true, eventFilter = filter, message = null)
            runCatching { repository.occurrences(filter) }
                .onSuccess {
                    if (_state.value.eventFilter == filter) {
                        _state.value = _state.value.copy(occurrences = it, isLoading = false, isOffline = false)
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    _state.value = _state.value.copy(
                        isLoading = false,
                        isOffline = shouldShowOffline(error, _state.value.occurrences.isNotEmpty()),
                        message = userMessage(error),
                    )
                }
        }
    }

    fun interestsChanged() {
        moreEventsJob?.cancel()
        discoveryGeneration++
        detailJob?.cancel()
        detailHistory.clear()
        searchJob?.cancel()
        repository.clearDiscoveryCache()
        _state.value = _state.value.copy(occurrences = emptyList(), searchResults = emptyList(), searchOrganizers = emptyList(), searchVenues = emptyList(), searchTags = emptyList(), activeTag = null, mapMarkers = emptyList(), mapPreviewEvents = emptyList(), sponsoredBanner = null, relatedOccurrences = emptyList(), venueOccurrences = emptyList(), venuePastOccurrences = emptyList())
        refresh()
        loadMap()
        loadContentProfile()
        if (_state.value.venuesOpenNow) loadOpenNowVenues()
        if (_state.value.tab == AppTab.EVENTS || _state.value.tab == AppTab.SEARCH) search(currentSearchQuery)
        viewModelScope.launch { refreshSponsoredBanner(null) }
    }

    fun search(query: String) {
        searchJob?.cancel()
        moreEventsJob?.cancel()
        currentSearchQuery = query.trim()
        _state.value = _state.value.copy(searchNextCursor = null, searchError = null, isLoadingMoreEvents = false, message = null)
        if (_state.value.tab == AppTab.EVENTS || _state.value.discoveryFilters.isNotEmpty() || _state.value.discoverySummary != null) {
            val filters = _state.value.discoveryFilters
            // Keep the previous results readable while the next filter loads.
            _state.value = _state.value.copy(isSearching = true)
            searchJob = viewModelScope.launch {
                delay(280)
                runCatching { repository.filteredOccurrencesPage(filters, query.trim()) }
                    .onSuccess { _state.value = _state.value.copy(searchResults = it.data.distinctBy(Occurrence::occurrenceId), searchNextCursor = it.meta?.nextCursor, isSearching = false) }
                    .onFailure { if (it !is CancellationException) _state.value = _state.value.copy(isSearching = false, searchError = userMessage(it)) }
            }
            return
        }
        _state.value = _state.value.copy(activeTag = null)
        if (query.trim().length < 3) {
            _state.value = _state.value.copy(searchResults = emptyList(), searchOrganizers = emptyList(), searchVenues = emptyList(), searchTags = emptyList(), isSearching = false)
            return
        }
        searchJob = viewModelScope.launch {
            delay(280)
            _state.value = _state.value.copy(isSearching = true, message = null)
            runCatching { repository.search(query.trim()) }
                .onSuccess {
                    _state.value = _state.value.copy(
                        searchResults = it.events,
                        searchVenues = it.venues,
                        searchOrganizers = it.organizers,
                        searchTags = it.tags,
                        isSearching = false,
                    )
                }
                .onFailure {
                    if (it !is CancellationException) {
                        _state.value = _state.value.copy(isSearching = false, message = userMessage(it))
                    }
                }
        }
    }

    fun loadMoreEvents() {
        val cursor = _state.value.searchNextCursor ?: return
        if (_state.value.isLoadingMoreEvents || _state.value.isSearching) return
        val filters = _state.value.discoveryFilters
        val query = currentSearchQuery
        _state.value = _state.value.copy(isLoadingMoreEvents = true, searchError = null)
        moreEventsJob = viewModelScope.launch {
            try {
                val page = repository.filteredOccurrencesPage(filters, query, cursor)
                _state.value = _state.value.copy(
                    searchResults = (_state.value.searchResults + page.data).distinctBy(Occurrence::occurrenceId),
                    searchNextCursor = page.meta?.nextCursor?.takeUnless { it == cursor },
                    isLoadingMoreEvents = false,
                )
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                // A later page must never discard events already displayed. Keep its cursor for retry.
                _state.value = _state.value.copy(isLoadingMoreEvents = false, searchError = userMessage(error))
            }
        }
    }

    fun applyDiscovery(filters: Map<String, String>, summary: String) {
        selectTab(AppTab.SEARCH)
        _state.value = _state.value.copy(discoveryFilters = filters, discoverySummary = summary, activeTag = null,
            searchVenues = emptyList(), searchOrganizers = emptyList(), searchTags = emptyList())
        search("")
    }

    fun clearDiscovery() {
        _state.value = _state.value.copy(discoveryFilters = emptyMap(), discoverySummary = null)
        search("")
    }

    /**
     * «Avvisami per nuovi eventi come questi»: salva i filtri attivi e la
     * parola cercata come ricerca salvata. Fuori sessione porta all'accesso.
     */
    fun saveSearch(query: String) {
        val filters = _state.value.discoveryFilters
        if (!it.fabiodalez.incitta.data.SavedSearchFilters.canSave(filters, query)) return
        if (_state.value.session == null) {
            selectTab(AppTab.ACCOUNT)
            _state.value = _state.value.copy(message = text(R.string.saved_search_login))
            return
        }
        viewModelScope.launch {
            runCatching { repository.saveSearch(filters, query) }
                .onSuccess { _state.value = _state.value.copy(message = text(R.string.saved_search_stored, it.name)) }
                .onFailure { if (it !is CancellationException) _state.value = _state.value.copy(message = userMessage(it)) }
        }
    }

    /** Apre una ricerca salvata nella pagina Eventi, con i suoi filtri. */
    fun openSavedSearch(search: it.fabiodalez.incitta.data.SavedSearch) {
        selectTab(AppTab.EVENTS)
        updateSearchFilters(it.fabiodalez.incitta.data.SavedSearchFilters.toApp(search.filters), search.name, search.filters["q"].orEmpty())
    }

    fun updateSearchFilters(filters: Map<String, String>, summary: String, query: String) {
        val tags = _state.value.activeTag?.slug
        val effective = if (tags != null) filters + ("tags" to tags) else filters
        _state.value = _state.value.copy(discoveryFilters = effective, discoverySummary = summary,
            searchVenues = emptyList(), searchOrganizers = emptyList(), searchTags = emptyList())
        search(query)
    }

    suspend fun synchronizeSaved() {
        val token = repository.session.value?.token ?: return
        try {
            val saved = repository.savedOccurrences()
            if (repository.session.value?.token == token) _state.value = _state.value.copy(savedOccurrences = saved)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // Keep the last successful snapshot when temporarily offline.
        }
    }

    fun open(occurrence: Occurrence) = open(occurrence, fromLink = false)

    private fun open(occurrence: Occurrence, fromLink: Boolean) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            val previous = currentSnapshot()
            _state.value = _state.value.copy(isLoading = true, message = null)
            runCatching {
                val (detail, related) = detailWithRelated(occurrence.eventSlug)
                val venueSlug = occurrence.venue?.slug
                val venue = if (venueSlug != null && venueSlug != detail.venue?.slug) repository.venue(venueSlug) else detail.venue
                detail.selectOccurrence(occurrence, venue) to related
            }
                .onSuccess { (detail, related) ->
                    remember(previous, it.fabiodalez.incitta.data.detailUnder(detail, null), fromLink)
                    openedEvents.trySend(Unit)
                    _state.value = _state.value.copy(
                        selected = detail,
                        selectedVenue = null,
                        relatedOccurrences = related,
                        mapPreviewEvents = emptyList(),
                        mapPreviewTotal = 0,
                        isLoading = false,
                    )
                }
                .onFailure { if (it !is CancellationException) _state.value = _state.value.copy(isLoading = false, message = userMessage(it)) }
        }
    }

    fun openDate(slug: String, number: Int, fromLink: Boolean = false) {
        viewModelScope.launch {
            runCatching { repository.occurrenceByNumber(slug, number) }
                .onSuccess { open(it, fromLink) }
                .onFailure { if (it !is CancellationException) _state.value = _state.value.copy(message = userMessage(it)) }
        }
    }

    fun openOccurrence(id: Long) {
        viewModelScope.launch {
            runCatching { repository.occurrence(id) }.onSuccess { open(it) }
                .onFailure { if (it !is CancellationException) _state.value = _state.value.copy(message = userMessage(it)) }
        }
    }

    fun openSlug(slug: String, fromLink: Boolean = false) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            val previous = currentSnapshot()
            _state.value = _state.value.copy(isLoading = true, message = null)
            runCatching { detailWithRelated(slug) }
                .onSuccess { (detail, related) ->
                    remember(previous, it.fabiodalez.incitta.data.detailUnder(detail, null), fromLink)
                    _state.value = _state.value.copy(selected = detail, selectedVenue = null, relatedOccurrences = related, mapPreviewEvents = emptyList(), mapPreviewTotal = 0, isLoading = false)
                }
                .onFailure { if (it !is CancellationException) _state.value = _state.value.copy(isLoading = false, message = userMessage(it)) }
        }
    }

    fun previewMarkers(markers: List<MapMarker>) {
        if (markers.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                coroutineScope {
                    markers.take(20).map { marker -> async { repository.occurrence(marker.id) } }.awaitAll()
                }.sortedBy(Occurrence::startsAt)
            }
                .onSuccess {
                    _state.value = _state.value.copy(
                        mapPreviewEvents = it,
                        mapPreviewTotal = markers.size,
                        message = null,
                    )
                }
                .onFailure { _state.value = _state.value.copy(message = userMessage(it)) }
        }
    }

    fun dismissMapPreview() {
        _state.value = _state.value.copy(mapPreviewEvents = emptyList(), mapPreviewTotal = 0)
    }

    fun applyMapFilter(filter: EventFilter) {
        _state.value = _state.value.copy(mapSearchFilters = null)
        loadMap(filter)
    }

    fun updateMapFilters(filters: Map<String, String>) {
        _state.value = _state.value.copy(mapSearchFilters = filters)
        loadMap()
    }

    suspend fun eventWeather(id: Long) = repository.eventWeather(id)

    private var commentLoginSlug: String? = null
    private var pollLoginToken: String? = null

    /* Rifà la registrazione o l'accesso che hanno spedito il collegamento: vero se nel frattempo si è entrati. Solo in memoria. */
    private var resendConfirmation: (suspend () -> Boolean)? = null

    fun loginForComments(slug: String) {
        selectTab(AppTab.ACCOUNT)
        commentLoginSlug = slug
    }

    /**
     * «Ho già un account» da un modulo di registrazione (Q2), o «Le mie
     * richieste» aperta da ospite: si accede e poi si torna al modulo, con la
     * bozza che resta sul telefono. Il ritorno è scritto con la bozza, così
     * vale anche per un accesso finito dal collegamento spedito per posta.
     */
    internal fun loginForApplication(destination: it.fabiodalez.incitta.data.management.ManagementDestination.Registration) {
        applicationDrafts.returnAfterSignIn(it.fabiodalez.incitta.data.management.DraftScopes.of(destination))
        selectTab(AppTab.ACCOUNT)
    }

    /**
     * «Crea l'account e invia» da ospite (Q2): la registrazione di sempre
     * (D64, la risposta è la stessa per un indirizzo nuovo o già usato), con
     * il verificatore PKCE in questo telefono. Il nome è quello del referente.
     */
    suspend fun signUpForApplication(name: String, email: String, password: String) {
        repository.register(name, "", email, password)
    }

    fun applicationScopeOpened() {
        _state.value = _state.value.copy(applicationScope = null)
    }
    suspend fun eventComments(slug: String, page: Int, thread: Long?, repliesPage: Int) = repository.eventComments(slug, page, thread, repliesPage)
    suspend fun postComment(slug: String, body: String, parentId: Long?) = repository.postComment(slug, body, parentId)
    suspend fun reactComment(slug: String, id: Long, type: String) = repository.reactComment(slug, id, type)
    suspend fun deleteComment(slug: String, id: Long) = repository.deleteComment(slug, id)
    suspend fun resendCommentConfirmation() = repository.resendConfirmation()

    suspend fun venueReviews(slug: String, page: Int) = repository.venueReviews(slug, page)
    suspend fun submitVenueReview(slug: String, rating: Int?, body: String, revision: Int) = repository.submitVenueReview(slug, rating, body, revision)
    suspend fun reportVenueReview(slug: String, id: Long, body: String) = repository.reportVenueReview(slug, id, body)
    suspend fun deleteVenueReview(slug: String) = repository.deleteVenueReview(slug)

    fun openVenue(venue: Venue) {
        val slug = venue.slug ?: return
        openVenueSlug(slug)
    }

    fun openVenueSlug(slug: String, fromLink: Boolean = false) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            val previous = currentSnapshot()
            _state.value = _state.value.copy(isLoading = true, message = null)
            runCatching { Triple(repository.venue(slug), repository.venueOccurrences(slug), repository.venuePastOccurrences(slug)) }
                .onSuccess { (detail, events, pastEvents) ->
                    remember(previous, it.fabiodalez.incitta.data.detailUnder(null, detail), fromLink)
                    _state.value = _state.value.copy(
                        selected = null,
                        selectedVenue = detail,
                        venueOccurrences = events,
                        venuePastOccurrences = pastEvents,
                        isLoading = false,
                    )
                }
                .onFailure { if (it !is CancellationException) _state.value = _state.value.copy(isLoading = false, message = userMessage(it)) }
        }
    }

    fun browseTag(tag: Tag) {
        searchJob?.cancel()
        resetEventPagination()
        _state.value = _state.value.copy(discoveryFilters = emptyMap(), discoverySummary = null)
        viewModelScope.launch {
            val previous = currentSnapshot()
            _state.value = _state.value.copy(tab = AppTab.SEARCH, isSearching = true, message = null)
            runCatching { repository.eventsByTag(tag.slug) }
                .onSuccess {
                    previous?.let(detailHistory::add)
                    _state.value = _state.value.copy(
                        selected = null,
                        selectedVenue = null,
                        searchResults = it,
                        searchOrganizers = emptyList(), searchVenues = emptyList(),
                        searchTags = emptyList(),
                        activeTag = tag,
                        isSearching = false,
                    )
                }
                .onFailure { _state.value = _state.value.copy(isSearching = false, message = userMessage(it)) }
        }
    }

    fun browseCategory(slug: String) {
        searchJob?.cancel()
        resetEventPagination()
        _state.value = _state.value.copy(discoveryFilters = emptyMap(), discoverySummary = null)
        viewModelScope.launch {
            val previous = currentSnapshot()
            _state.value = _state.value.copy(tab = AppTab.SEARCH, isSearching = true, message = null)
            runCatching { repository.eventsByCategory(slug) }
                .onSuccess {
                    previous?.let(detailHistory::add)
                    _state.value = _state.value.copy(
                        selected = null,
                        selectedVenue = null,
                        searchResults = it,
                        searchOrganizers = emptyList(), searchVenues = emptyList(),
                        searchTags = emptyList(),
                        activeTag = null,
                        isSearching = false,
                    )
                }
                .onFailure { _state.value = _state.value.copy(isSearching = false, message = userMessage(it)) }
        }
    }

    fun clearTagFilter() {
        searchJob?.cancel()
        resetEventPagination()
        _state.value = _state.value.copy(
            activeTag = null,
            searchResults = emptyList(),
            searchTags = emptyList(),
            searchOrganizers = emptyList(), searchVenues = emptyList(),
            message = null,
        )
    }

    private fun resetEventPagination() {
        moreEventsJob?.cancel()
        _state.value = _state.value.copy(searchNextCursor = null, searchError = null, isLoadingMoreEvents = false)
    }

    fun goBack() {
        if (_state.value.bookingDate != null) {
            bookingJob?.cancel()
            _state.value = _state.value.copy(bookingDate = null, bookingAvailability = null, bookingBusy = false)
            return
        }
        if (_state.value.tab == AppTab.TICKETS || _state.value.tab == AppTab.ATTENDED) {
            if (_state.value.selected == null && _state.value.selectedVenue == null) {
                selectTab(AppTab.ACCOUNT)
                return
            }
        }
        /* «Indietro» dalla scheda aperta da un link: sotto torna quello che c'era prima del link. */
        _state.value = _state.value.let { it.copy(linkVisit = it.linkVisit.closed(LinkScreen.DETAIL, detailHistory.size)) }
        val previous = detailHistory.removeLastOrNull()
        when (previous) {
            is DetailSnapshot.Event -> _state.value = _state.value.copy(
                selected = previous.detail,
                relatedOccurrences = previous.related,
                selectedVenue = null,
                mapPreviewEvents = emptyList(),
                mapPreviewTotal = 0,
            )
            is DetailSnapshot.Place -> _state.value = _state.value.copy(
                selected = null,
                selectedVenue = previous.venue,
                venueOccurrences = previous.upcoming,
                venuePastOccurrences = previous.past,
                mapPreviewEvents = emptyList(),
                mapPreviewTotal = 0,
            )
            null -> {
                val current = _state.value
                _state.value = if (current.selected != null || current.selectedVenue != null) {
                    current.copy(selected = null, selectedVenue = null, mapPreviewEvents = emptyList(), mapPreviewTotal = 0)
                } else {
                    current.copy(tab = AppTab.HOME, mapPreviewEvents = emptyList(), mapPreviewTotal = 0)
                }
            }
        }
    }

    /**
     * Prima di mostrare una scheda mette da parte quella di prima. Da un link
     * chiude anche quello che le starebbe davanti, e lo stesso link toccato
     * due volte non chiede due «indietro».
     */
    private fun remember(previous: DetailSnapshot?, next: String, fromLink: Boolean) {
        val current = _state.value
        val same = it.fabiodalez.incitta.data.detailUnder(current.selected, current.selectedVenue) == next
        if (previous != null && !(fromLink && same)) detailHistory.add(previous)
        if (!fromLink) return
        /* Il link porta alla scheda che stava sotto un sondaggio: il sondaggio si chiude, e la visita continua da lì. */
        val poll = current.poll?.takeIf { it.under != next }
        val pollClosed = poll == null && current.poll != null && current.linkVisit.screen == LinkScreen.POLL
        _state.value = current.copy(
            bookingDate = null, bookingAvailability = null, submissionOpen = false, poll = poll,
            linkVisit = if (pollClosed) current.linkVisit.over(LinkScreen.DETAIL, detailHistory.size)
            else current.linkVisit.joined(LinkScreen.DETAIL, detailHistory.size),
        )
    }

    private fun currentSnapshot(): DetailSnapshot? = _state.value.let { current ->
        current.selected?.let { DetailSnapshot.Event(it, current.relatedOccurrences) }
            ?: current.selectedVenue?.let { DetailSnapshot.Place(it, current.venueOccurrences, current.venuePastOccurrences) }
    }

    fun setPrivacyConsent(accepted: Boolean) {
        repository.setPrivacyConsent(accepted)
        _state.value = _state.value.copy(privacyConsent = accepted)
    }

    private val pendingSaves = mutableSetOf<Long>()

    fun toggleSaved(occurrenceId: Long) {
        if (!pendingSaves.add(occurrenceId)) return
        viewModelScope.launch {
            val wasSaved = occurrenceId in _state.value.savedIds
            runCatching { repository.toggleSaved(occurrenceId) }
                .onSuccess { conflicts ->
                    val overlap = if (wasSaved) null else it.fabiodalez.incitta.data.firstConflict(conflicts)
                    _state.value = _state.value.copy(
                        message = when {
                            wasSaved -> "Rimosso dai salvati"
                            overlap != null -> text(R.string.saved_conflict, overlap.first, overlap.second)
                            else -> "Salvato"
                        },
                    )
                    if (_state.value.tab == AppTab.SAVED) loadSaved()
                }
                .onFailure { _state.value = _state.value.copy(message = userMessage(it)) }
            pendingSaves.remove(occurrenceId)
        }
    }

    fun login(email: String, password: String) {
        /* Un account registrato e mai confermato non entra con la password (403
           EMAIL_CONFIRMATION_PENDING): il server rimanda il collegamento e qui si
           apre «controlla la posta»; il reinvio rifà l'accesso. */
        val retry: suspend () -> Boolean = { repository.login(email, password); true }
        authenticate(
            login = true,
            confirmation = PendingEmailConfirmation(email.trim(), fromLogin = true) to retry,
        ) { repository.login(email, password) }
    }

    fun clearAuthError() {
        _state.value = _state.value.copy(authError = null)
    }

    /**
     * La registrazione risponde sempre «Ti abbiamo scritto», che l'indirizzo sia
     * nuovo o già registrato (D64): niente sessione qui, ma la schermata
     * «controlla la posta». L'accesso si completa quando l'utente apre il
     * collegamento ([exchangeMagicToken]). Il reinvio rifà la registrazione con
     * gli stessi dati, che restano solo in memoria finché la schermata è aperta.
     */
    fun register(firstName: String, lastName: String, email: String, password: String) {
        if (_state.value.isAuthenticating) return
        val send: suspend () -> Boolean = { repository.register(firstName, lastName, email, password); false }
        viewModelScope.launch {
            _state.value = _state.value.copy(isAuthenticating = true, message = null, authError = null)
            runCatching { send() }
                .onSuccess {
                    resendConfirmation = send
                    _state.value = _state.value.copy(
                        isAuthenticating = false,
                        pendingEmailConfirmation = PendingEmailConfirmation(email.trim()),
                    )
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    _state.value = _state.value.copy(isAuthenticating = false, authError = userMessage(it))
                }
        }
    }

    /** Rimanda il collegamento: rifà la registrazione o l'accesso che l'hanno spedito. */
    fun resendEmailConfirmation() {
        val send = resendConfirmation ?: return
        if (_state.value.isAuthenticating) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isAuthenticating = true, message = null, authError = null)
            val outcome = runCatching { send() }
            val error = outcome.exceptionOrNull()
            if (error is CancellationException) throw error
            _state.value = when {
                /* Confermato nel frattempo da un altro dispositivo: l'accesso è riuscito. */
                outcome.getOrNull() == true -> {
                    resendConfirmation = null
                    _state.value.copy(isAuthenticating = false, pendingEmailConfirmation = null, message = text(R.string.auth_signed_in))
                }
                error == null || awaitsEmailConfirmation(error) ->
                    _state.value.copy(isAuthenticating = false, message = text(R.string.auth_confirmation_resent))
                else -> _state.value.copy(isAuthenticating = false, authError = userMessage(error))
            }
        }
    }

    /** Torna al modulo: la schermata «controlla la posta» si chiude, il collegamento già spedito resta valido. */
    fun dismissEmailConfirmation() {
        resendConfirmation = null
        _state.value = _state.value.copy(pendingEmailConfirmation = null, authError = null)
    }

    fun requestMagicLink(email: String) {
        if (_state.value.isAuthenticating) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isAuthenticating = true, message = null, authError = null)
            runCatching { repository.requestMagicLink(email) }
                .onSuccess {
                    _state.value = _state.value.copy(
                        isAuthenticating = false,
                        message = "Se l’indirizzo è registrato, riceverai il link di accesso.",
                    )
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    _state.value = _state.value.copy(isAuthenticating = false, authError = userMessage(it))
                }
        }
    }

    fun exchangeMagicToken(token: String) {
        authenticate { repository.exchangeMagicToken(token) }
    }

    fun logout() {
        viewModelScope.launch {
            applicationDrafts.clear()
            repository.logout()
            _state.value = _state.value.copy(savedOccurrences = emptyList(), communityDestination = null, message = "Sessione chiusa")
        }
    }

    fun deleteAccount(password: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(isAuthenticating = true, message = null)
            runCatching { repository.deleteAccount(password) }
                .onSuccess {
                    applicationDrafts.clear()
                    _state.value = _state.value.copy(
                        isAuthenticating = false,
                        savedOccurrences = emptyList(),
                        communityDestination = null,
                        message = "Account cancellato e dati personali rimossi.",
                    )
                }
                .onFailure { _state.value = _state.value.copy(isAuthenticating = false, message = userMessage(it)) }
        }
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }

    /** Un messaggio da un'altra parte dell'app (gli avvisi di `AlertsViewModel`) nella barra di tutti. */
    fun showMessage(message: String) {
        _state.value = _state.value.copy(message = message)
    }

    /** Un'azione che vuole un account, chiesta da ospite: si va al profilo e si dice perché. */
    fun requireSignIn(message: String) {
        selectTab(AppTab.ACCOUNT)
        _state.value = _state.value.copy(message = message)
    }

    private fun loadSaved() {
        viewModelScope.launch {
            val token = repository.session.value?.token
            _state.value = _state.value.copy(isLoading = true, message = null)
            runCatching { repository.savedOccurrences() }
                .onSuccess { if (repository.session.value?.token == token) _state.value = _state.value.copy(savedOccurrences = it, isLoading = false) }
                .onFailure { if (it !is CancellationException && repository.session.value?.token == token) _state.value = _state.value.copy(isLoading = false, message = userMessage(it)) }
        }
    }

    private fun loadVenues() {
        viewModelScope.launch {
            runCatching { repository.venues() }
                .onSuccess { _state.value = _state.value.copy(venues = it) }
                .onFailure { if (_state.value.venues.isEmpty()) _state.value = _state.value.copy(message = userMessage(it)) }
        }
    }

    private fun loadMap(filter: EventFilter = _state.value.mapFilter) {
        mapJob?.cancel()
        val filters = _state.value.mapSearchFilters
        mapJob = viewModelScope.launch {
            _state.value = _state.value.copy(
                mapFilter = filter,
                isMapLoading = true,
                mapPreviewEvents = emptyList(),
                mapPreviewTotal = 0,
                message = null,
            )
            runCatching { repository.mapMarkers(filter, filters) }
                .onSuccess {
                    if (_state.value.mapFilter == filter && _state.value.mapSearchFilters == filters) {
                        _state.value = _state.value.copy(mapMarkers = it, isMapLoading = false)
                    }
                }
                .onFailure {
                    if (it is CancellationException) return@onFailure
                    if (_state.value.mapFilter == filter && _state.value.mapSearchFilters == filters) {
                        _state.value = _state.value.copy(isMapLoading = false, message = userMessage(it))
                    }
                }
        }
    }

    private suspend fun detailWithRelated(slug: String): Pair<EventDetail, List<Occurrence>> {
        val detail = repository.detail(slug)
        val related = detail.category?.slug?.let { category ->
            runCatching { repository.eventsByCategory(category) }.getOrDefault(emptyList())
                .filterNot { it.eventId == detail.id }
                .take(4)
        }.orEmpty()
        return detail to related
    }

    private fun authenticate(
        login: Boolean = false,
        confirmation: Pair<PendingEmailConfirmation, suspend () -> Boolean>? = null,
        action: suspend () -> Any,
    ) {
        if (_state.value.isAuthenticating) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isAuthenticating = true, message = null, authError = null)
            runCatching { action() }
                .onSuccess { outcome ->
                    resendConfirmation = null
                    _state.value = _state.value.copy(
                        isAuthenticating = false,
                        authError = null,
                        pendingEmailConfirmation = null,
                        message = "Accesso eseguito. I salvati del dispositivo sono stati sincronizzati.",
                        applicationScope = applicationAfterSignIn(outcome),
                    )
                    commentLoginSlug?.let { slug ->
                        commentLoginSlug = null
                        openSlug(slug)
                    }
                    pollLoginToken?.let { token ->
                        pollLoginToken = null
                        openPoll(token)
                    }
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    if (confirmation != null && awaitsEmailConfirmation(it)) {
                        resendConfirmation = confirmation.second
                        _state.value = _state.value.copy(isAuthenticating = false, authError = null, pendingEmailConfirmation = confirmation.first)
                        return@onFailure
                    }
                    val feedback = if (login) text(loginFailureMessage(it)) else userMessage(it)
                    _state.value = _state.value.copy(
                        isAuthenticating = false,
                        authError = feedback,
                        // Magic-link exchange can fail while a different tab is open.
                        message = if (login) null else feedback,
                    )
                }
        }
    }

    /*
     * Q2: dopo un accesso, il modulo di registrazione da riaprire. Con la
     * sessione nata dalla registrazione chiesta dal modulo la bozza parte da
     * sola; con un account che c'era già il modulo torna precompilato.
     */
    private fun applicationAfterSignIn(outcome: Any?): String? {
        val user = repository.session.value?.user ?: return null
        val registration = (outcome as? it.fabiodalez.incitta.data.MagicSignIn)?.registration == true
        return applicationDrafts.afterSignIn(user.email, user.emailVerified, registration) ?: _state.value.applicationScope
    }

    private fun userMessage(error: Throwable): String = requestFailureMessage(error)

    private fun text(id: Int, vararg args: Any): String = texts.format(id, args)

    /* 8 e 9. Locali nascosti ed esigenze di accesso. */
    private fun loadContentProfile() {
        contentProfileJob?.cancel()
        val token = repository.session.value?.token ?: return
        contentProfileJob = viewModelScope.launch {
            try {
                val profile = repository.contentProfile()
                if (repository.session.value?.token == token) {
                    _state.value = _state.value.copy(hiddenVenueIds = profile.hiddenVenues.toSet(), accessNeeds = profile.accessNeeds)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // Senza preferenze si mostra tutto: nessun filtro imposto per errore.
            }
        }
    }

    fun setVenueHidden(venueId: Long, hidden: Boolean) {
        val token = repository.session.value?.token ?: return
        viewModelScope.launch {
            try {
                repository.setVenueHidden(venueId, hidden)
                if (repository.session.value?.token != token) return@launch
                val ids = if (hidden) _state.value.hiddenVenueIds + venueId else _state.value.hiddenVenueIds - venueId
                _state.value = _state.value.copy(hiddenVenueIds = ids, message = text(if (hidden) R.string.venue_hidden_done else R.string.venue_unhidden_done))
                interestsChanged()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(message = userMessage(error))
            }
        }
    }

    /** 9. «Mostra tutto»: il profilo non riempie più i filtri finché non si rientra. */
    fun dismissProfileAccess() {
        if (!_state.value.profileAccessDismissed) _state.value = _state.value.copy(profileAccessDismissed = true)
    }

    /* 5. Aperti adesso. */
    fun setVenuesOpenNow(active: Boolean) {
        _state.value = _state.value.copy(venuesOpenNow = active, openNowError = null)
        if (active) loadOpenNowVenues() else openNowJob?.cancel()
    }

    fun loadOpenNowVenues() {
        openNowJob?.cancel()
        _state.value = _state.value.copy(openNowLoading = true, openNowError = null)
        openNowJob = viewModelScope.launch {
            try {
                val venues = repository.venues(openNow = true)
                _state.value = _state.value.copy(openNowVenues = venues, openNowLoading = false)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(openNowLoading = false, openNowError = userMessage(error))
            }
        }
    }

    /* 14. Le mie serate. */
    suspend fun attended(page: Int) = repository.attended(page)

    /* 15. «Sono qui». */
    fun createPresence(occurrenceId: Long, displayName: String, note: String, onCreated: (it.fabiodalez.incitta.data.PresenceLink) -> Unit) {
        if (_state.value.presenceBusy) return
        if (_state.value.session == null) {
            selectTab(AppTab.ACCOUNT)
            _state.value = _state.value.copy(message = text(R.string.presence_login))
            return
        }
        val token = repository.session.value?.token ?: return
        _state.value = _state.value.copy(presenceBusy = true)
        viewModelScope.launch {
            try {
                val link = repository.createPresence(occurrenceId, displayName, note)
                if (repository.session.value?.token == token) {
                    _state.value = _state.value.copy(presenceLinks = _state.value.presenceLinks + (occurrenceId to link))
                    onCreated(link)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(message = userMessage(error))
            } finally {
                _state.value = _state.value.copy(presenceBusy = false)
            }
        }
    }

    fun stopPresence(occurrenceId: Long) {
        val link = _state.value.presenceLinks[occurrenceId] ?: return
        if (_state.value.presenceBusy) return
        val token = repository.session.value?.token ?: return
        _state.value = _state.value.copy(presenceBusy = true)
        viewModelScope.launch {
            try {
                repository.revokePresence(link.token)
                forgetPresence(occurrenceId, token)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // Un 404 vuol dire che il link è già scaduto o revocato: l'effetto voluto c'è già.
                if (error is ApiException && error.status == 404) forgetPresence(occurrenceId, token)
                else _state.value = _state.value.copy(message = userMessage(error))
            } finally {
                _state.value = _state.value.copy(presenceBusy = false)
            }
        }
    }

    private fun forgetPresence(occurrenceId: Long, token: String) {
        if (repository.session.value?.token != token) return
        _state.value = _state.value.copy(presenceLinks = _state.value.presenceLinks - occurrenceId, message = text(R.string.presence_stopped))
    }
}
