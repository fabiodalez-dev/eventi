package it.fabiodalez.incitta.data

import it.fabiodalez.incitta.data.management.DraftScopes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/*
 * `AppRepository` con il server finto e la memoria in una mappa: che cosa
 * succede alla sessione e a ciò che è della persona (salvati, biglietti per
 * quando manca la rete, bozze dei moduli) con un accesso, un'uscita e un 401;
 * come si chiedono le pagine di una ricerca; che cosa torna da un salvataggio
 * e da una prenotazione, riusciti o rifiutati.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppRepositoryTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val marta = Session("gettone-di-marta", user(7, "marta@esempio.it"), null)

    private fun phone(signedIn: Session? = null, guestSaved: Set<Long> = emptySet()) = FakePhone(dispatcher, signedIn, guestSaved)

    private suspend fun failure(call: suspend () -> Unit): Throwable? = runCatching { call() }.exceptionOrNull()

    // ---- Sessione ----

    @Test fun signingInMovesTheGuestWishlistToTheAccountAndForgetsItOnThePhone() = runTest(dispatcher) {
        val phone = phone(guestSaved = setOf(11, 12))
        phone.server.on("POST", "auth/login") { ok(authJson("gettone-di-marta", 7, "marta@esempio.it")) }
        phone.server.on("POST", "me/saved/merge") { ok("""{"merged":2}""") }
        phone.server.on("GET", "me/saved") { ok(occurrencesJson(11, 12, 13)) }
        val repository = phone.repository
        assertEquals("da ospite i salvati sono quelli del telefono", setOf(11L, 12L), repository.savedIds.value)

        val user = repository.login(" marta@esempio.it ", "segreta")

        assertEquals(7L, user.id)
        assertEquals("gettone-di-marta", repository.session.value?.token)
        assertEquals("la sessione è scritta sul telefono", "gettone-di-marta", phone.storage.stored?.token)
        val login = phone.server.seen("POST", "auth/login").single()
        assertNull("l'accesso parte senza token", login.token)
        assertTrue(login.body, login.body.contains("\"email\":\"marta@esempio.it\"") && login.body.contains("\"device_name\":\"Telefono di prova\""))
        val merge = phone.server.seen("POST", "me/saved/merge").single()
        assertEquals("gettone-di-marta", merge.token)
        assertTrue(merge.body, merge.body.contains("11") && merge.body.contains("12"))
        assertNotNull("l'unione è una scrittura ripetibile", merge.request.header("Idempotency-Key"))
        assertEquals("gli id dell'ospite spariscono solo dopo l'unione", emptySet<Long>(), phone.storage.guestWishlist)
        assertEquals("poi valgono i salvati del server", setOf(11L, 12L, 13L), repository.savedIds.value)
        assertNull("il verificatore del collegamento non serve più", phone.storage.verifier)
    }

    @Test fun aRefusedSignInLeavesThePhoneAsAGuest() = runTest(dispatcher) {
        val phone = phone(guestSaved = setOf(11))
        phone.server.on("POST", "auth/login") { refused(401, "Email o password non corretti.", "INVALID_CREDENTIALS") }

        val error = failure { phone.repository.login("marta@esempio.it", "sbagliata") }

        assertEquals(401, (error as ApiException).status)
        assertNull(phone.repository.session.value)
        assertEquals(setOf(11L), phone.repository.savedIds.value)
        assertEquals(setOf(11L), phone.storage.guestWishlist)
        assertTrue("nessuna unione senza sessione", phone.server.seen("POST", "me/saved/merge").isEmpty())
    }

    @Test fun signingOutLeavesNothingOfThePerson() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.on("GET", "me/saved") { ok(occurrencesJson(21, 22)) }
        phone.server.on("GET", "me/bookings") { ok("[" + bookingJson(5, 41, "Concerto") + "]") }
        phone.server.on("POST", "auth/logout") { ok("{}") }
        val repository = phone.repository
        repository.savedOccurrences()
        repository.bookingList()
        phone.drafts.save(DraftScopes.VENUE, "{\"venueName\":\"Circolo\"}", "marta@esempio.it")
        assertEquals(setOf(21L, 22L), repository.savedIds.value)
        assertEquals(1, repository.cachedBookings()?.bookings?.size)
        assertNotNull(phone.drafts.load(DraftScopes.VENUE))

        repository.logout()

        assertEquals("gettone-di-marta", phone.server.seen("POST", "auth/logout").single().token)
        assertNull(repository.session.value)
        assertNull(phone.storage.stored)
        assertEquals(emptySet<Long>(), repository.savedIds.value)
        assertNull(repository.cachedBookings())
        assertNull("i biglietti per quando manca la rete", phone.storage.bookings)
        assertNull("la bozza scritta da collegata", phone.drafts.load(DraftScopes.VENUE))
    }

    @Test fun signingOutWorksEvenWhenTheServerCannotBeReached() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.on("POST", "auth/logout") { refused(503, "Manutenzione") }
        phone.repository.logout()
        assertNull(phone.repository.session.value)
        assertNull(phone.storage.stored)
    }

    @Test fun aRejectedTokenEndsTheSessionAndGivesBackTheGuestWishlist() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.on("GET", "me/saved") { ok(occurrencesJson(21, 22)) }
        val repository = phone.repository
        assertEquals("con una sessione i salvati non sono quelli dell'ospite", emptySet<Long>(), repository.savedIds.value)
        repository.savedOccurrences()
        assertEquals(setOf(21L, 22L), repository.savedIds.value)
        /* Sul telefono è rimasto un salvato da ospite (l'unione all'accesso non era riuscita) e la copia dei biglietti. */
        phone.storage.guestWishlist = setOf(31)
        phone.storage.bookings = StoredBookings(7, "2026-12-02T10:00:00Z", emptyList())

        /* Una chiamata qualunque scopre che il token non vale più: non i salvati, non il profilo. */
        phone.server.on("GET", "me/attended") { refused(401, "Non autenticato.", "UNAUTHENTICATED") }
        val error = failure { repository.attended(1) }

        assertEquals(401, (error as ApiException).status)
        assertNull(repository.session.value)
        assertNull(phone.storage.stored)
        assertEquals("tornano i salvati del telefono, non quelli dell'account", setOf(31L), repository.savedIds.value)
        assertNull(repository.cachedBookings())
        assertNull(phone.storage.bookings)
    }

    @Test fun theNextPersonFindsNothingOfThePreviousOne() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.on("GET", "me/saved") { call -> if (call.token == "gettone-di-marta") ok(occurrencesJson(21, 22)) else ok(occurrencesJson(51)) }
        phone.server.on("GET", "me/bookings") { ok("[" + bookingJson(5, 41, "Concerto di Marta") + "]") }
        phone.server.on("POST", "auth/login") { ok(authJson("gettone-di-luca", 8, "luca@esempio.it")) }
        val repository = phone.repository
        repository.savedOccurrences()
        repository.bookingList()
        phone.drafts.save(DraftScopes.VENUE, "{\"venueName\":\"Circolo di Marta\"}", "marta@esempio.it")

        repository.login("luca@esempio.it", "segreta")

        assertEquals(8L, repository.session.value?.user?.id)
        assertEquals(setOf(51L), repository.savedIds.value)
        assertNull("i biglietti di Marta non si leggono con l'account di Luca", repository.cachedBookings())
        assertNull("né la sua bozza", phone.drafts.load(DraftScopes.VENUE))
        assertTrue("nessuna richiesta di Luca porta il token di Marta",
            phone.server.arrived.dropWhile { it.path != "auth/login" }.none { it.token == "gettone-di-marta" })
    }

    @Test fun theProfileReadAgainIsWrittenOnlyWhenItChanged() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.on("GET", "me") { ok(userJson(7, "marta@esempio.it")) }
        repeat(3) { phone.repository.refreshProfile() }
        assertEquals(0, phone.storage.sessionWrites)

        phone.server.on("GET", "me") { ok(userJson(7, "marta@esempio.it", appearance = "light")) }
        phone.repository.refreshProfile()
        assertEquals(1, phone.storage.sessionWrites)
        assertEquals("light", phone.repository.appearance())
    }

    // ---- Ricerca e pagine ----

    @Test fun aSearchPageCarriesCityFiltersQueryAndCursor() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.on("GET", "events") { ok(occurrencesJson(1, 2), """{"next_cursor":"pagina-2"}""") }

        val first = phone.repository.filteredOccurrencesPage(mapOf("price" to "max10", "preset" to "weekend"), "jazz club")
        val second = phone.repository.filteredOccurrencesPage(mapOf("price" to "max10", "preset" to "weekend"), "jazz club", cursor = first.meta?.nextCursor)

        assertEquals(listOf(1L, 2L), first.data.map(Occurrence::occurrenceId))
        assertEquals("pagina-2", first.meta?.nextCursor)
        val (one, two) = phone.server.seen("GET", "events")
        assertEquals("events?city=padova&price=max%3A10&preset=weekend&limit=50&q=jazz+club", one.target)
        assertEquals(one.target + "&cursor=pagina-2", two.target)
        assertEquals("gettone-di-marta", one.token)
        assertEquals(second.data, first.data)
    }

    @Test fun aPageThatArrivesAfterTheSessionChangedIsThrownAway() = runTest(dispatcher) {
        val phone = phone(marta)
        /* Mentre la pagina è in viaggio la persona esce: quella risposta era per lei. */
        phone.server.on("GET", "events") { phone.sessions.close(); ok(occurrencesJson(1, 2)) }
        val error = failure { phone.repository.filteredOccurrencesPage(emptyMap(), "") }
        assertTrue(error.toString(), error is CancellationException)
    }

    @Test fun theSavedListFollowsEveryPageAndStopsOnARepeatedCursor() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.onTarget("GET", { it.startsWith("me/saved?") }) { call ->
            when {
                call.target.endsWith("&cursor=b") -> ok(occurrencesJson(3, 1), """{"next_cursor":"b"}""")
                call.target.endsWith("&cursor=a") -> ok(occurrencesJson(2), """{"next_cursor":"b"}""")
                else -> ok(occurrencesJson(1), """{"next_cursor":"a"}""")
            }
        }

        val saved = phone.repository.savedOccurrences()

        assertEquals("tre pagine, poi il cursore ripetuto ferma il giro", 3, phone.server.arrived.count { it.target.startsWith("me/saved?") })
        assertEquals("senza doppioni", listOf(1L, 2L, 3L), saved.map(Occurrence::occurrenceId).sorted())
        assertEquals(setOf(1L, 2L, 3L), phone.repository.savedIds.value)
    }

    // ---- Salvare e prenotare ----

    @Test fun aGuestSavesOnThePhoneWithoutCallingTheServer() = runTest(dispatcher) {
        val phone = phone()
        assertEquals(emptyList<SavedConflict>(), phone.repository.toggleSaved(11))
        assertEquals(setOf(11L), phone.repository.savedIds.value)
        assertEquals(setOf(11L), phone.storage.guestWishlist)
        phone.repository.toggleSaved(11)
        assertEquals(emptySet<Long>(), phone.storage.guestWishlist)
        assertTrue(phone.server.arrived.toString(), phone.server.arrived.isEmpty())
    }

    @Test fun savingReturnsTheOverlapsAndRemovingAsksTheServerToo() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.on("POST", "me/saved") {
            ok("""{"message":"Salvato","conflicts":[{"occurrence_id":11,"title":"Questa","starts_at":"2026-12-10T21:00:00+01:00"},{"occurrence_id":12,"title":"Cena sociale","starts_at":"2026-12-10T20:30:00+01:00"}]}""")
        }
        phone.server.on("DELETE", "me/saved/11") { ok("{}") }

        val conflicts = phone.repository.toggleSaved(11)

        assertEquals("la data appena salvata non è una sovrapposizione con se stessa", listOf(12L), conflicts.map(SavedConflict::occurrenceId))
        assertEquals(setOf(11L), phone.repository.savedIds.value)
        val save = phone.server.seen("POST", "me/saved").single()
        assertEquals("""{"occurrence_id":11}""", save.body)
        assertNotNull(save.request.header("Idempotency-Key"))
        assertEquals("da collegati il telefono non tiene salvati suoi", emptySet<Long>(), phone.storage.guestWishlist)

        assertEquals(emptyList<SavedConflict>(), phone.repository.toggleSaved(11))
        assertEquals(1, phone.server.seen("DELETE", "me/saved/11").size)
        assertEquals(emptySet<Long>(), phone.repository.savedIds.value)
    }

    @Test fun aSaveTheServerRefusesChangesNothing() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.on("POST", "me/saved") { refused(422, "Questa data non è più disponibile.") }
        val error = failure { phone.repository.toggleSaved(11) }
        assertEquals("Questa data non è più disponibile.", requestFailureMessage(requireNotNull(error)))
        assertEquals(emptySet<Long>(), phone.repository.savedIds.value)
        assertNotNull("la sessione resta: non era un 401", phone.repository.session.value)
    }

    @Test fun aReservationReturnsTheBookingOrTheReasonOfTheServer() = runTest(dispatcher) {
        val phone = phone(marta)
        val body = ReserveBody(listOf(AttendeeName("Marta", "Rossi")), "chiave-della-richiesta", waitlist = false, acceptTerms = true, booker = mapOf("first_name" to "Marta"))
        phone.server.on("POST", "occurrences/41/bookings") { ok(bookingJson(5, 41, "Concerto")) }

        val booking = phone.repository.reserve(41, body)

        assertEquals(5L, booking.id)
        assertEquals("confirmed", booking.status)
        assertEquals("codice-5", booking.tickets.single().qrPayload)
        val sent = phone.server.seen("POST", "occurrences/41/bookings").single()
        assertEquals("gettone-di-marta", sent.token)
        assertTrue(sent.body, sent.body.contains("\"request_key\":\"chiave-della-richiesta\"") && sent.body.contains("\"accept_terms\":true"))

        phone.server.on("POST", "occurrences/41/bookings") { refused(409, "I posti sono finiti mentre prenotavi.", "SOLD_OUT") }
        val error = failure { phone.repository.reserve(41, body) }
        assertEquals(409, (error as ApiException).status)
        assertEquals("I posti sono finiti mentre prenotavi.", requestFailureMessage(error))

        phone.server.on("POST", "occurrences/41/bookings") { refused(403, "Conferma il tuo indirizzo email per prenotare.", EMAIL_VERIFICATION_REQUIRED) }
        assertTrue(requiresEmailVerification(requireNotNull(failure { phone.repository.reserve(41, body) })))
    }

    @Test fun theTicketsAreKeptForWhenThereIsNoNetworkWithTheAbsencesOfTheFirstPage() = runTest(dispatcher) {
        val phone = phone(marta)
        phone.server.onTarget("GET", { it.startsWith("me/bookings?") }) { call ->
            if (call.target.endsWith("page=2")) ok("[" + bookingJson(6, 42, "Teatro") + "]")
            else ok("[" + bookingJson(5, 41, "Concerto") + "]", """{"next_page":2,"no_shows":1}""")
        }

        val list = phone.repository.bookingList()

        assertEquals(listOf(5L, 6L), list.bookings.map(Booking::id))
        assertEquals(1, list.noShows)
        assertEquals(7L, phone.storage.bookings?.userId)
        assertEquals(listOf(5L, 6L), phone.repository.cachedBookings()?.bookings?.map(Booking::id))
    }
}
