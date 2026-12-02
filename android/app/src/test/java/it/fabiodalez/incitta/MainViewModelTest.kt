package it.fabiodalez.incitta

import androidx.lifecycle.viewModelScope
import it.fabiodalez.incitta.data.AttendeeName
import it.fabiodalez.incitta.data.Booking
import it.fabiodalez.incitta.data.EMAIL_VERIFICATION_REQUIRED
import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.Occurrence
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.authJson
import it.fabiodalez.incitta.data.bookingJson
import it.fabiodalez.incitta.data.occurrencesJson
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.data.refused
import it.fabiodalez.incitta.data.resource
import it.fabiodalez.incitta.data.user
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/*
 * `MainViewModel` sulla JVM, con le dipendenze dal costruttore: il server è
 * finto, la memoria è una mappa, i testi di `res/values` tornano come
 * `risorsa:<id>`. Il thread principale e quello della rete sono due
 * dispatcher di prova con lo stesso orologio, come nell'app sono `Main` e
 * `IO`: una risposta torna allo stato passando dalla coda, e il ritardo di
 * 280 ms della ricerca scorre con `advanceUntilIdle()`, senza attese.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {
    private val main = StandardTestDispatcher()
    private val network = StandardTestDispatcher(main.scheduler)
    private val marta = Session("gettone-di-marta", user(7, "marta@esempio.it"), null)
    private val models = mutableListOf<MainViewModel>()

    @Before fun before() { Dispatchers.setMain(main) }
    @After fun after() {
        models.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    private fun phone(signedIn: Session? = null, guestSaved: Set<Long> = emptySet()) = FakePhone(network, signedIn, guestSaved)

    /** Il ViewModel appena creato, con le letture dell'avvio già arrivate. */
    private fun TestScope.started(phone: FakePhone): MainViewModel = phone.viewModel().also { models += it; advanceUntilIdle() }

    private fun occurrence(id: Long) = Occurrence(occurrenceId = id, eventId = id + 1000, eventSlug = "evento-$id", startsAt = "2026-12-10T21:00:00+01:00", title = "Evento $id")

    /** Quello che Marta ha sul server: due salvati, un biglietto, un locale nascosto, un'esigenza di accesso. Gli avvisi stanno in `AlertsViewModelTest`. */
    private fun FakePhone.martaHasThings() {
        server.on("GET", "me/saved") { call -> if (call.token == "gettone-di-marta") ok(occurrencesJson(21, 22)) else ok("[]") }
        server.on("GET", "me/bookings") { call -> if (call.token == "gettone-di-marta") ok("[" + bookingJson(5, 41, "Concerto di Marta") + "]", """{"no_shows":1}""") else ok("[]") }
        server.on("GET", "me/content-preferences") { call ->
            if (call.token == "gettone-di-marta") ok("""{"selection":{"hidden_venues":[3],"access_needs":["step_free"]}}""") else ok("""{"selection":{}}""")
        }
        server.on("POST", "me/presence") { ok("""{"token":"sono-qui","url":"https://eventi.fabiodalez.it/sono-qui/sono-qui","expires_at":"2026-12-11T02:00:00+01:00"}""") }
    }

    /** Marta apre Biglietti e Salvati e dice «sono qui»: lo stato si riempie di cose sue. */
    private fun TestScope.fillWithMartasThings(model: MainViewModel) {
        model.selectTab(AppTab.TICKETS); advanceUntilIdle()
        model.createPresence(41, "Marta", "") { }; advanceUntilIdle()
        model.selectTab(AppTab.SAVED); advanceUntilIdle()
        val state = model.state.value
        assertEquals(listOf(5L), state.bookings.map(Booking::id))
        assertEquals(1, state.noShows)
        assertEquals(listOf(21L, 22L), state.savedOccurrences.map(Occurrence::occurrenceId))
        assertEquals(setOf(21L, 22L), state.savedIds)
        assertEquals(setOf(3L), state.hiddenVenueIds)
        assertEquals(listOf("step_free"), state.accessNeeds)
        assertEquals(setOf(41L), state.presenceLinks.keys)
    }

    private fun assertNothingPersonal(state: AppUiState, guestSaved: Set<Long> = emptySet()) {
        assertEquals("biglietti", emptyList<Booking>(), state.bookings)
        assertEquals("assenze", 0, state.noShows)
        assertNull("copia locale dei biglietti", state.bookingsSavedAt)
        assertNull("prenotazione in corso", state.bookingDate)
        assertEquals("elenco dei salvati", emptyList<Occurrence>(), state.savedOccurrences)
        assertEquals("id dei salvati", guestSaved, state.savedIds)
        assertEquals("locali nascosti", emptySet<Long>(), state.hiddenVenueIds)
        assertEquals("esigenze di accesso", emptyList<String>(), state.accessNeeds)
        assertEquals("«sono qui»", emptySet<Long>(), state.presenceLinks.keys)
    }

    // ---- (a) Cambio di sessione ----

    @Test fun signingInLoadsWhatBelongsToThePerson() = runTest(main) {
        val phone = phone(guestSaved = setOf(21))
        phone.martaHasThings()
        phone.server.on("POST", "auth/login") { ok(authJson("gettone-di-marta", 7, "marta@esempio.it")) }
        phone.server.on("POST", "me/saved/merge") { ok("""{"merged":1}""") }
        val model = started(phone)
        assertNull(model.state.value.session)
        assertEquals("da ospite valgono i salvati del telefono", setOf(21L), model.state.value.savedIds)

        model.selectTab(AppTab.ACCOUNT)
        model.login("marta@esempio.it", "segreta")
        assertTrue(model.state.value.isAuthenticating || model.state.value.session == null)
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(7L, state.session?.user?.id)
        assertFalse(state.isAuthenticating)
        assertNull(state.authError)
        assertEquals("i salvati dell'account, con quello dell'ospite già unito", setOf(21L, 22L), state.savedIds)
        assertEquals(setOf(3L), state.hiddenVenueIds)
        assertEquals("il salvato dell'ospite è passato all'account", emptySet<Long>(), phone.storage.guestWishlist)
    }

    @Test fun aWrongPasswordShowsTheReasonAndChangesNothing() = runTest(main) {
        val phone = phone(guestSaved = setOf(21))
        phone.server.on("POST", "auth/login") { refused(401, "Email o password non corretti.", "INVALID_CREDENTIALS") }
        val model = started(phone)

        model.login("marta@esempio.it", "sbagliata"); advanceUntilIdle()

        val state = model.state.value
        assertNull(state.session)
        assertFalse(state.isAuthenticating)
        assertNotNull("il motivo sta sotto il modulo", state.authError)
        assertEquals(setOf(21L), state.savedIds)
    }

    @Test fun signingOutEmptiesWhatIsPersonal() = runTest(main) {
        val phone = phone(marta)
        phone.martaHasThings()
        phone.server.on("POST", "auth/logout") { ok("{}") }
        val model = started(phone)
        fillWithMartasThings(model)

        model.logout(); advanceUntilIdle()

        assertNull(model.state.value.session)
        assertNothingPersonal(model.state.value)
        assertNull(phone.storage.stored)
        assertNull(phone.storage.bookings)
    }

    @Test fun aRejectedTokenEmptiesWhatIsPersonalWhereverItHappens() = runTest(main) {
        val phone = phone(marta)
        phone.martaHasThings()
        val model = started(phone)
        fillWithMartasThings(model)
        /* Sul telefono è rimasto un salvato da ospite: è l'unico che deve restare. */
        phone.storage.guestWishlist = setOf(31)

        /* La sessione viene revocata dal sito; se ne accorge la rilettura del profilo, con la scheda Salvati aperta. */
        phone.server.on("GET", "me") { refused(401, "Non autenticato.", "UNAUTHENTICATED") }
        model.refreshProfile(); advanceUntilIdle()

        val state = model.state.value
        assertNull(state.session)
        assertNothingPersonal(state, guestSaved = setOf(31))
        assertNull(phone.storage.stored)
        assertNull(phone.storage.bookings)
        assertEquals("la scheda resta dov'era, ma vuota", AppTab.SAVED, state.tab)
    }

    @Test fun theNextPersonFindsNothingOfThePreviousOne() = runTest(main) {
        val phone = phone(marta)
        phone.martaHasThings()
        phone.server.on("POST", "auth/login") { ok(authJson("gettone-di-luca", 8, "luca@esempio.it")) }
        val model = started(phone)
        fillWithMartasThings(model)

        /* Luca accede dallo stesso telefono senza che Marta sia uscita. */
        model.selectTab(AppTab.ACCOUNT)
        model.login("luca@esempio.it", "segreta"); advanceUntilIdle()

        val state = model.state.value
        assertEquals(8L, state.session?.user?.id)
        assertNothingPersonal(state)
        val afterLogin = phone.server.arrived.dropWhile { it.path != "auth/login" }
        assertTrue("nessuna richiesta dopo l'accesso porta il token di Marta: $afterLogin", afterLogin.none { it.token == "gettone-di-marta" })
        assertTrue("le cose di Luca si rileggono con il suo token", afterLogin.any { it.path == "me/content-preferences" && it.token == "gettone-di-luca" })
    }

    // ---- (b) Ricerca con filtri e pagine ----

    @Test fun theEventsTabLoadsAPageAndAppendsTheNextOne() = runTest(main) {
        val phone = phone()
        phone.server.onTarget("GET", { it.startsWith("events?") && "limit=50" in it }) { call ->
            if ("cursor=pagina-2" in call.target) ok(occurrencesJson(2, 3)) else ok(occurrencesJson(1, 2), """{"next_cursor":"pagina-2"}""")
        }
        val model = started(phone)

        model.selectTab(AppTab.EVENTS)
        assertTrue(model.state.value.isSearching)
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L), model.state.value.searchResults.map(Occurrence::occurrenceId))
        assertEquals("pagina-2", model.state.value.searchNextCursor)
        assertFalse(model.state.value.isSearching)

        model.loadMoreEvents()
        assertTrue(model.state.value.isLoadingMoreEvents)
        advanceUntilIdle()
        assertEquals("la pagina dopo si accoda, senza doppioni", listOf(1L, 2L, 3L), model.state.value.searchResults.map(Occurrence::occurrenceId))
        assertNull(model.state.value.searchNextCursor)
        assertFalse(model.state.value.isLoadingMoreEvents)

        val pages = phone.server.arrived.count { "limit=50" in it.target }
        model.loadMoreEvents(); advanceUntilIdle()
        assertEquals("finite le pagine non si chiede altro", pages, phone.server.arrived.count { "limit=50" in it.target })
    }

    @Test fun aNextPageThatFailsKeepsTheEventsAndCanBeRetried() = runTest(main) {
        val phone = phone()
        var broken = true
        phone.server.onTarget("GET", { it.startsWith("events?") && "limit=50" in it }) { call ->
            when {
                "cursor=pagina-2" !in call.target -> ok(occurrencesJson(1, 2), """{"next_cursor":"pagina-2"}""")
                broken -> refused(500, "Errore interno")
                else -> ok(occurrencesJson(3))
            }
        }
        val model = started(phone)
        model.selectTab(AppTab.EVENTS); advanceUntilIdle()

        model.loadMoreEvents(); advanceUntilIdle()
        assertEquals(listOf(1L, 2L), model.state.value.searchResults.map(Occurrence::occurrenceId))
        assertEquals("Il server è temporaneamente non disponibile. Riprova tra poco.", model.state.value.searchError)
        assertEquals("il cursore resta per riprovare", "pagina-2", model.state.value.searchNextCursor)

        broken = false
        model.loadMoreEvents(); advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 3L), model.state.value.searchResults.map(Occurrence::occurrenceId))
        assertNull(model.state.value.searchError)
    }

    @Test fun onlyTheLastOfThreeQuickFiltersReachesTheServer() = runTest(main) {
        val phone = phone()
        phone.server.onTarget("GET", { it.startsWith("events?") && "limit=50" in it }) { call ->
            if ("q=rock" in call.target) ok(occurrencesJson(7, 8)) else ok(occurrencesJson(1, 2))
        }
        val model = started(phone)
        model.selectTab(AppTab.EVENTS); advanceUntilIdle()
        val before = phone.server.arrived.size

        /* Tre lettere di fila, più in fretta dei 280 ms di attesa. */
        model.search("ro"); model.search("roc"); model.search("rock")
        advanceUntilIdle()

        val searches = phone.server.arrived.drop(before).filter { "limit=50" in it.target }
        assertEquals(listOf("rock"), searches.map { it.target.substringAfter("q=").substringBefore('&') })
        assertEquals(listOf(7L, 8L), model.state.value.searchResults.map(Occurrence::occurrenceId))
    }

    @Test fun aNewSearchCancelsTheOneInFlightAndItsResultsNeverShow() = runTest(main) {
        val phone = phone()
        lateinit var model: MainViewModel
        var jazzArrived = 0
        phone.server.onTarget("GET", { it.startsWith("events?") && "limit=50" in it }) { call ->
            when {
                "q=jazz" in call.target -> {
                    /* La richiesta di «jazz» è dal server quando la persona scrive «rock»: la sua risposta arriva dopo, a ricerca già cambiata. */
                    jazzArrived++
                    model.search("rock")
                    ok(occurrencesJson(1, 2))
                }
                "q=rock" in call.target -> ok(occurrencesJson(7, 8))
                else -> ok("[]")
            }
        }
        model = started(phone)
        model.selectTab(AppTab.EVENTS); advanceUntilIdle()

        model.search("jazz"); advanceUntilIdle()

        assertEquals("la prima ricerca era partita davvero", 1, jazzArrived)
        assertEquals("si vedono solo i risultati dell'ultima", listOf(7L, 8L), model.state.value.searchResults.map(Occurrence::occurrenceId))
        assertFalse(model.state.value.isSearching)
        assertNull(model.state.value.searchError)
    }

    @Test fun aNewFilterThrowsAwayANextPageStillInFlight() = runTest(main) {
        val phone = phone()
        lateinit var model: MainViewModel
        phone.server.onTarget("GET", { it.startsWith("events?") && "limit=50" in it }) { call ->
            when {
                "price=free" in call.target -> ok(occurrencesJson(9), """{"next_cursor":"gratis-2"}""")
                "cursor=pagina-2" in call.target -> {
                    /* La seconda pagina della ricerca di prima è in viaggio quando la persona sceglie «Gratis». */
                    model.updateSearchFilters(mapOf("price" to "free"), "Gratis", "")
                    ok(occurrencesJson(3, 4))
                }
                else -> ok(occurrencesJson(1, 2), """{"next_cursor":"pagina-2"}""")
            }
        }
        model = started(phone)
        model.selectTab(AppTab.EVENTS); advanceUntilIdle()

        model.loadMoreEvents(); advanceUntilIdle()

        val state = model.state.value
        assertEquals("né la prima pagina né la seconda della ricerca di prima", listOf(9L), state.searchResults.map(Occurrence::occurrenceId))
        assertEquals("il cursore è quello della ricerca nuova", "gratis-2", state.searchNextCursor)
        assertFalse(state.isLoadingMoreEvents)
        assertEquals(mapOf("price" to "free"), state.discoveryFilters)
    }

    // ---- (c) Prenotare e salvare ----

    @Test fun aReservationOpensTheTicketsAndARefusalStaysOnTheFormWithTheReason() = runTest(main) {
        val phone = phone(marta)
        phone.server.on("GET", "occurrences/41/booking") { ok("""{"enabled":true,"open":true,"remaining":10}""") }
        var answer = refused(409, "I posti sono finiti mentre prenotavi.", "SOLD_OUT")
        phone.server.on("POST", "occurrences/41/bookings") { answer }
        phone.server.on("GET", "me/bookings") { ok("[" + bookingJson(5, 41, "Concerto") + "]") }
        val model = started(phone)

        model.startReservation(occurrence(41)); advanceUntilIdle()
        assertEquals(true, model.state.value.bookingAvailability?.open)
        assertFalse(model.state.value.bookingBusy)

        /* Il server rifiuta: il motivo resta sul modulo, che non si chiude. */
        model.reserve(listOf(AttendeeName(" Marta ", "Rossi")), waitlist = false, booker = mapOf("first_name" to " Marta "))
        assertTrue(model.state.value.bookingBusy)
        advanceUntilIdle()
        assertEquals("I posti sono finiti mentre prenotavi.", model.state.value.bookingError)
        assertFalse(model.state.value.bookingVerificationRequired)
        assertFalse(model.state.value.bookingBusy)
        assertEquals(41L, model.state.value.bookingDate?.occurrenceId)
        assertEquals(emptyList<Booking>(), model.state.value.bookings)

        /* L'indirizzo non confermato è un rifiuto a parte: sotto il messaggio compare l'invito a confermare. */
        answer = refused(403, "Conferma il tuo indirizzo email per prenotare.", EMAIL_VERIFICATION_REQUIRED)
        model.reserve(listOf(AttendeeName("Marta", "Rossi")), waitlist = false, booker = emptyMap()); advanceUntilIdle()
        assertEquals("Conferma il tuo indirizzo email per prenotare.", model.state.value.bookingError)
        assertTrue(model.state.value.bookingVerificationRequired)

        /* Ora riesce: si passa ai biglietti, con la conferma. */
        answer = ok(bookingJson(5, 41, "Concerto"))
        model.reserve(listOf(AttendeeName("Marta", "Rossi")), waitlist = false, booker = emptyMap()); advanceUntilIdle()
        val state = model.state.value
        assertEquals(AppTab.TICKETS, state.tab)
        assertNull(state.bookingDate)
        assertNull(state.bookingError)
        assertFalse(state.bookingBusy)
        assertEquals(listOf(5L), state.bookings.map(Booking::id))
        assertEquals(resource(R.string.ticket_reserved_success), state.message)

        val attempts = phone.server.seen("POST", "occurrences/41/bookings")
        assertEquals(3, attempts.size)
        val keys = attempts.map { it.body.substringAfter("\"request_key\":\"").substringBefore('"') }.toSet()
        assertEquals("i tre tentativi sono la stessa richiesta per il server", 1, keys.size)
        assertTrue("nomi senza spazi attorno: ${attempts.first().body}", attempts.first().body.contains("\"first_name\":\"Marta\""))
    }

    @Test fun aGuestWhoWantsToReserveIsSentToTheAccount() = runTest(main) {
        val phone = phone()
        val model = started(phone)
        model.startReservation(occurrence(41)); advanceUntilIdle()
        assertEquals(AppTab.ACCOUNT, model.state.value.tab)
        assertEquals(resource(R.string.ticket_login_reserve), model.state.value.message)
        assertTrue(phone.server.seen("GET", "occurrences/41/booking").isEmpty())
    }

    @Test fun savingAnEventTellsThePersonAndAServerErrorIsShown() = runTest(main) {
        val phone = phone(marta)
        var answer = ok("""{"message":"Salvato","conflicts":[]}""")
        phone.server.on("POST", "me/saved") { answer }
        phone.server.on("DELETE", "me/saved/11") { ok("{}") }
        val model = started(phone)

        model.toggleSaved(11); advanceUntilIdle()
        assertEquals("Salvato", model.state.value.message)
        assertEquals(setOf(11L), model.state.value.savedIds)

        model.toggleSaved(11); advanceUntilIdle()
        assertEquals("Rimosso dai salvati", model.state.value.message)
        assertEquals(emptySet<Long>(), model.state.value.savedIds)

        /* Una sovrapposizione con un'altra data salvata si dice, con titolo e ora. */
        answer = ok("""{"conflicts":[{"occurrence_id":12,"title":"Cena sociale","starts_at":"2026-12-10T20:30:00+01:00"}]}""")
        model.toggleSaved(11); advanceUntilIdle()
        assertEquals(resource(R.string.saved_conflict, "Cena sociale", "20:30"), model.state.value.message)
        assertEquals(setOf(11L), model.state.value.savedIds)

        /* Il server non ce la fa: lo si dice, e la data non risulta salvata. */
        answer = refused(500, "Errore interno")
        model.toggleSaved(13); advanceUntilIdle()
        assertEquals("Il server è temporaneamente non disponibile. Riprova tra poco.", model.state.value.message)
        assertEquals(setOf(11L), model.state.value.savedIds)

        /* E dopo l'errore la stessa data si può riprovare. */
        answer = ok("""{"conflicts":[]}""")
        model.toggleSaved(13); advanceUntilIdle()
        assertEquals(setOf(11L, 13L), model.state.value.savedIds)
    }

    @Test fun aMessageFromAnotherPartOfTheAppGoesInTheSameBarAndAGuestIsSentToTheAccount() = runTest(main) {
        val model = started(phone())
        model.selectTab(AppTab.EVENTS); advanceUntilIdle()

        model.showMessage("Ti avviso se torna un posto.")
        assertEquals("Ti avviso se torna un posto.", model.state.value.message)
        assertEquals(AppTab.EVENTS, model.state.value.tab)

        model.requireSignIn("Accedi per ricevere l'avviso.")
        assertEquals(AppTab.ACCOUNT, model.state.value.tab)
        assertEquals("Accedi per ricevere l'avviso.", model.state.value.message)
    }

    @Test fun openingAnEventFromAListSaysSoOnce() = runTest(main) {
        val phone = phone()
        phone.server.on("GET", "events/evento-41") { ok("""{"id":1041,"slug":"evento-41","title":"Evento 41"}""") }
        val model = started(phone)
        var opened = 0
        backgroundScope.launch(main) { model.eventOpened.collect { opened++ } }

        model.open(occurrence(41)); advanceUntilIdle(); runCurrent()
        assertEquals("evento-41", model.state.value.selected?.slug)
        assertEquals("chi tiene gli avvisi li rilegge", 1, opened)

        /* Una scheda che non si apre non dice nulla. */
        phone.server.on("GET", "events/evento-42") { refused(404, "Evento non trovato.") }
        model.open(occurrence(42)); advanceUntilIdle(); runCurrent()
        assertEquals(1, opened)
        assertEquals("Evento non trovato.", model.state.value.message)
    }

    @Test fun withoutNetworkTheTicketsComeFromTheLastGoodRead() = runTest(main) {
        val phone = phone(marta)
        var offline = false
        phone.server.on("GET", "me/bookings") { if (offline) throw IOException("rete assente") else ok("[" + bookingJson(5, 41, "Concerto") + "]") }
        val model = started(phone)
        model.selectTab(AppTab.TICKETS); advanceUntilIdle()
        assertNull(model.state.value.bookingsSavedAt)

        offline = true
        model.loadBookings(); advanceUntilIdle()

        val state = model.state.value
        assertEquals("il QR serve proprio quando la rete non c'è", listOf(5L), state.bookings.map(Booking::id))
        assertNotNull(state.bookingsSavedAt)
        assertNull(state.bookingError)
    }
}
