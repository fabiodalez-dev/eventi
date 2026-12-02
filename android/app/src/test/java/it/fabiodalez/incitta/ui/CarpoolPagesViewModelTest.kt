package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import it.fabiodalez.incitta.data.CarpoolApi
import it.fabiodalez.incitta.data.Reply
import it.fabiodalez.incitta.data.ok
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.*
import org.junit.Test

/*
 * Le schermate dei passaggi che elencano o mostrano qualcosa con poche
 * azioni: requisiti e regole, i passaggi di una data, i propri passaggi, le
 * conversazioni, l'assistenza, le recensioni di un conducente, gli avvisi.
 * Ognuna eredita le prove comuni di `CarpoolPageContract` (lettura, rete,
 * ospite, 401, ritorno) e aggiunge le sue.
 */

@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolRequirementsViewModelTest : CarpoolPageContract() {
    override val route = "requirements"
    override val reads = "carpool/requirements"
    override fun page(): Reply = ok("""{"terms":"Regole dei passaggi gratuiti.",$ACCESS_OK}""")
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolRequirementsViewModel(api, saved)

    @Test fun theRulesAreReadAsText() = screen {
        val phone = phone()
        phone.server.on("GET", "carpool/terms") { ok("""{"terms":"Regole dei passaggi gratuiti.","version":"2026-09",$ACCESS_OK}""") }
        val model = CarpoolRequirementsViewModel(phone.carpool(), entry("terms")).kept().also { it.shown(); advanceUntilIdle() }
        assertEquals("Regole dei passaggi gratuiti.", model.state.value.data?.terms)
    }

    @Test fun pushAlertsAndTheAgeDeclarationAreChangedOnTheServer() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/actions/preferences") { changed("profile", 7) }
        phone.server.on("POST", "carpool/actions/revoke-adult") { changed("profile", 7) }
        val saved = entry(route)
        val model = opened(phone, saved) as CarpoolRequirementsViewModel

        model.push(false); advanceUntilIdle()
        assertEquals("false", phone.server.seen("POST", "carpool/actions/preferences").single().json().string("push_enabled"))
        assertEquals("dopo l'azione la pagina si rilegge, senza cambiare schermata", 2, phone.server.seen("GET", reads).size)
        assertNull(model.state.value.navigate)

        model.edit { it.copy(revoke = true) }
        assertTrue("la spunta di conferma resta nello stato salvato", CarpoolRequirementsViewModel(phone.carpool(), saved).kept().state.value.form.revoke)
        model.revokeAdult(); model.revokeAdult(); advanceUntilIdle()
        assertEquals("un doppio tocco ritira una volta sola", 1, phone.server.seen("POST", "carpool/actions/revoke-adult").size)
        assertEquals("true", phone.server.seen("POST", "carpool/actions/revoke-adult").single().json().string("confirm"))
        assertFalse("fatta, la conferma si toglie", model.state.value.form.revoke)
    }

    @Test fun aRefusedDeclarationGoesUnderItsCheck() = screen {
        val phone = phone()
        phone.server.on("GET", reads) { ok("""{"terms":"Regole.",$ACCESS_ADULT}""") }
        phone.server.on("POST", "carpool/actions/declare") { invalid("terms" to "Devi accettare le regole.") }
        val model = opened(phone, serve = false) as CarpoolRequirementsViewModel
        model.gate { it.copy(adult = true) }
        model.enable("2026-09"); advanceUntilIdle()
        assertEquals("Devi accettare le regole.", model.state.value.errors.field("gate.terms"))
        assertEquals("le spunte restano come erano", CarpoolGateForm(adult = true), model.state.value.gate)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolDatesViewModelTest : CarpoolPageContract() {
    override val route = "occurrences/41"
    override val reads = "carpool/occurrences/41"
    override fun page(): Reply = ok(
        """{"occurrence_id":41,"event_title":"Concerto in piazza","timezone":"Europe/Rome","starts_at":"2026-12-10T20:00:00+00:00","ends_at":"2026-12-10T23:00:00+00:00",
            "event_date":"10/12/2026 21:00","offers":[${offerJson(12)}],"my_offers":[${offerJson(15, own = true)}],
            "wanted":[{"id":8,"name":"Giulia","zone":null,"seats":2,"leg_label":"Ritorno","latest_at":"2026-12-11T00:00:00+00:00"}],
            "wanted_has_more":true,"wanted_page":1,"has_more":false,"page":2,$ACCESS_OK}""",
    )
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolDatesViewModel(api, saved)

    @Test fun offersAndWhoIsLookingArriveTyped() = screen {
        val model = opened(phone()) as CarpoolDatesViewModel
        val data = model.state.value.data!!
        val offer = data.offers.single()
        assertEquals(12L, offer.id)
        assertEquals("Luca", offer.driver.name)
        assertTrue(offer.driver.verified)
        assertEquals("la media resta com'è scritta dal server", "4.5", offer.reviews?.average)
        assertEquals(2L, offer.reviews?.count)
        assertEquals(2, offer.available)
        assertEquals(listOf("Stazione"), offer.stops)
        val wanted = data.wanted.single()
        assertEquals("Giulia", wanted.name)
        assertNull("una zona non detta arriva vuota, non rompe la pagina", wanted.zone)
        assertTrue(data.wantedHasMore)
        assertEquals(2, data.page)
        assertEquals(listOf(15L), data.myOffers.map { it.id })
        /* La ricerca da salvare nasce dall'inizio e dalla fine dell'evento, nell'ora della città. */
        assertEquals("2026-12-10T21:00", model.state.value.form.search.earliest)
        assertEquals("2026-12-11T00:00", model.state.value.form.search.latest)
    }

    @Test fun theFiltersBecomeAnAddressAndThePageIsReadWithThem() = screen {
        val phone = phone()
        val model = opened(phone) as CarpoolDatesViewModel
        model.edit { it.copy(filterOpen = true, filter = it.filter.copy(zone = "Santa Rita", seats = 2, leg = "return", sort = "recent")) }
        assertEquals("occurrences/41?zone=Santa+Rita&seats=2&accessibility=not_specified&sort=recent&leg=return", model.filterRoute())
        model.edit { it.copy(filter = it.filter.copy(leg = "all")) }
        val address = model.filterRoute()!!
        assertEquals("occurrences/41?zone=Santa+Rita&seats=2&accessibility=not_specified&sort=recent", address)

        /* La voce nuova della pila legge la stessa data con i filtri nell'indirizzo, e parte con il pannello dei filtri chiuso. */
        val filtered = CarpoolDatesViewModel(phone.carpool(), entry(address)).kept().also { it.shown(); advanceUntilIdle() }
        assertEquals("carpool/occurrences/41?zone=Santa+Rita&seats=2&accessibility=not_specified&sort=recent", phone.server.seen("GET", reads).last().target)
        assertFalse(filtered.state.value.form.filterOpen)
        assertEquals("occurrences/41?zone=Santa+Rita&seats=2&accessibility=not_specified&sort=recent&wanted_page=2", filtered.route.withPage("wanted_page", 2))
    }

    @Test fun aSavedSearchIsSentOnceAndItsErrorsGoUnderTheFields() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/discovery/search") { invalid("latest_at" to "La fine deve essere dopo l'inizio.") }
        val saved = entry(route)
        val model = opened(phone, saved) as CarpoolDatesViewModel
        model.edit { it.copy(searchOpen = true, search = it.search.copy(zone = "Guizza", seats = 2, leg = "return", public = true, latest = "2026-12-10T20:00")) }
        model.saveSearch(); advanceUntilIdle()
        assertEquals("La fine deve essere dopo l'inizio.", model.state.value.errors.field("search.latest_at"))
        assertNull(model.state.value.errors.general)

        /* Morte del processo: la ricerca compilata e l'errore sotto il campo ci sono ancora. */
        val again = CarpoolDatesViewModel(phone.carpool(), saved).kept()
        assertEquals(model.state.value.form, again.state.value.form)
        assertEquals("La fine deve essere dopo l'inizio.", again.state.value.errors.field("search.latest_at"))

        phone.server.on("POST", "carpool/discovery/search") { changed("search", 3) }
        model.edit { it.copy(search = it.search.copy(latest = "2026-12-11T01:00")) }
        model.saveSearch(); model.saveSearch(); advanceUntilIdle()
        val sent = phone.server.seen("POST", "carpool/discovery/search")
        assertEquals("uno rifiutato e uno riuscito: il doppio tocco non ne aggiunge", 2, sent.size)
        val body = sent.last().json()
        assertEquals("41", body.string("occurrence_id"))
        assertEquals("return", body.string("leg"))
        assertEquals("Guizza", body.string("zone"))
        assertEquals("2026-12-10T21:00", body.string("earliest_at"))
        assertEquals("2026-12-11T01:00", body.string("latest_at"))
        assertEquals("true", body.string("is_public"))
        assertEquals("true", body.string("alerts_enabled"))
        assertTrue(model.state.value.errors.isEmpty)
        assertNull("una ricerca salvata non ha una schermata sua: si resta qui", model.state.value.navigate)
    }

    @Test fun proposingOneOfMyOffersToWhoIsLooking() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/discovery/suggest") { changed("search", 8) }
        val model = opened(phone) as CarpoolDatesViewModel
        model.suggest(8, 15); advanceUntilIdle()
        val body = phone.server.seen("POST", "carpool/discovery/suggest").single().json()
        assertEquals("8", body.string("search_id"))
        assertEquals("15", body.string("offer_id"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolMineViewModelTest : CarpoolPageContract() {
    override val route = "me"
    override val reads = "carpool/me"
    override fun page(): Reply = ok(
        """{"offers":[${offerJson(12, own = true)}],"requests":[${rideJson(30, extra = ""","offer":${offerJson(18)}""")}],
            "searches":[{"id":3,"zone":"Guizza","seats":1,"active":true,"is_public":false,"alerts_enabled":true,"occurrence_id":41,"event_title":"Concerto in piazza","leg_label":"Andata"}],
            "templates":[{"id":5,"name":"Da casa","settings":{"zone":"Guizza","capacity":4}}],
            "requests_has_more":true,"requests_page":1,"searches_has_more":false,"searches_page":1,"has_more":false,"page":1,$ACCESS_OK}""",
    )
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolMineViewModel(api, saved)

    @Test fun myRidesArriveTypedAndCanBeChanged() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/discovery/toggle-search") { changed("search", 3) }
        phone.server.on("POST", "carpool/discovery/delete-template") { changed("template", 5) }
        val model = opened(phone) as CarpoolMineViewModel
        val data = model.state.value.data!!
        assertEquals(listOf(12L), data.offers.map { it.id })
        assertEquals("una richiesta porta la sua offerta", 18L, data.requests.single().offer?.id)
        assertTrue(data.requestsHasMore)
        assertEquals("me?requests_page=2", model.route.withPage("requests_page", 2))

        model.toggleSearch(data.searches.single()); advanceUntilIdle()
        val toggled = phone.server.seen("POST", "carpool/discovery/toggle-search").single().json()
        assertEquals("3", toggled.string("search_id"))
        assertEquals("una ricerca attiva si ferma", "false", toggled.string("active"))

        model.deleteTemplate(5); model.deleteTemplate(5); advanceUntilIdle()
        assertEquals(1, phone.server.seen("POST", "carpool/discovery/delete-template").size)
        assertEquals("5", phone.server.seen("POST", "carpool/discovery/delete-template").single().json().string("template_id"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolChatsViewModelTest : CarpoolPageContract() {
    override val route = "chats"
    override val reads = "carpool/chats"
    override fun page(): Reply = ok(
        """{"chats":[{"id":7,"offer":${offerJson(12)},"ride":${rideJson(30)},"readable":true,"unread":2,"archived":false}],"has_more":false,"page":1,"archived":false,$ACCESS_OK}""",
    )
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolChatsViewModel(api, saved)

    @Test fun conversationsArriveTypedAndTheArchiveIsAnotherAddress() = screen {
        val phone = phone()
        val model = opened(phone) as CarpoolChatsViewModel
        val chat = model.state.value.data!!.chats.single()
        assertEquals(7L, chat.id)
        assertEquals(2, chat.unread)
        assertEquals("Marta", chat.ride.requester.name)
        assertEquals("Arcella", chat.offer.zone)

        CarpoolChatsViewModel(phone.carpool(), entry("chats?archived=1")).kept().also { it.shown(); advanceUntilIdle() }
        assertEquals("carpool/chats?archived=1", phone.server.seen("GET", reads).last().target)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolSupportViewModelTest : CarpoolPageContract() {
    override val route = "cases"
    override val reads = "carpool/cases"
    override fun page(): Reply = ok("""{"cases":[{"id":3,"reason":"safety","status":"open","created_at":"2026-12-01T10:00:00Z"}],"has_more":false,"page":1,$ACCESS_OK}""")
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolSupportViewModel(api, saved)

    private val case = """{"case_id":3,"case_status":"Aperta","body":"Il conducente non si è presentato.","messages":[{"id":11,"body":"Stiamo verificando.","mine":false,"created_at":"2026-12-01T12:00:00+00:00"}],$ACCESS_OK}"""

    @Test fun theListAndACaseArriveTyped() = screen {
        val phone = phone()
        phone.server.on("GET", "carpool/cases/3") { ok(case) }
        val list = opened(phone) as CarpoolSupportViewModel
        assertEquals("open", list.state.value.data!!.cases.single().status)
        val detail = CarpoolSupportViewModel(phone.carpool(), entry("cases/3")).kept().also { it.shown(); advanceUntilIdle() }
        val data = detail.state.value.data!!
        assertEquals(3L, data.caseId)
        assertEquals("Aperta", data.caseStatus)
        assertEquals("Stiamo verificando.", data.messages.single().body)
    }

    @Test fun aReplyIsSentOnceAndClearedOnlyWhenTheServerTookIt() = screen {
        val phone = phone()
        phone.server.on("GET", "carpool/cases/3") { ok(case) }
        phone.server.on("POST", "carpool/cases/3") { throw IOException("rete assente") }
        val saved = entry("cases/3")
        val model = CarpoolSupportViewModel(phone.carpool(), saved).kept().also { it.shown(); advanceUntilIdle() }
        model.edit { it.copy(reply = "Aggiungo che avevo scritto il giorno prima.") }

        /* Prima il testo si svuotava appena toccato «Invia», anche se l'invio falliva: andava riscritto. */
        model.reply(); advanceUntilIdle()
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.errors.general)
        assertEquals("il testo non inviato resta da rimandare", "Aggiungo che avevo scritto il giorno prima.", model.state.value.form.reply)
        assertEquals("e sopravvive alla morte del processo", "Aggiungo che avevo scritto il giorno prima.", CarpoolSupportViewModel(phone.carpool(), saved).kept().state.value.form.reply)

        phone.server.on("POST", "carpool/cases/3") { invalid("body" to "Scrivi almeno dieci caratteri.") }
        model.reply(); advanceUntilIdle()
        assertEquals("Scrivi almeno dieci caratteri.", model.state.value.errors.field("reply.body"))

        phone.server.on("POST", "carpool/cases/3") { changed("case", 3) }
        model.reply(); model.reply(); advanceUntilIdle()
        val sent = phone.server.seen("POST", "carpool/cases/3")
        assertEquals("tre invii in tutto: il doppio tocco non ne aggiunge un quarto", 3, sent.size)
        assertEquals("Aggiungo che avevo scritto il giorno prima.", sent.last().json().string("body"))
        assertEquals("", model.state.value.form.reply)
        assertNull("si resta nella segnalazione", model.state.value.navigate)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolReviewsViewModelTest : CarpoolPageContract() {
    override val route = "drivers/70/reviews"
    override val reads = "carpool/drivers/70/reviews"
    override fun page(): Reply = ok(
        """{"driver_id":70,"driver_name":"Luca","summary":{"count":1,"average":5.0},"reviews":[{"id":8,"rating":5,"body":"Puntuale.","revision":1,"name":"Marta","driver_id":70,"status":"published"}],"has_more":true,"page":1}""",
    )
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolReviewsViewModel(api, saved)

    @Test fun aReviewCanBeReportedAndTheReportOpensItsCase() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/reports") { invalid("body" to "Scrivi almeno dieci caratteri.") }
        val saved = entry(route)
        val model = opened(phone, saved) as CarpoolReviewsViewModel
        val data = model.state.value.data!!
        assertEquals("Luca", data.driverName)
        assertEquals("5.0", data.summary?.average)
        assertEquals(5, data.reviews.single().rating)

        model.report("review:8") { it.copy(open = true, reason = "harassment", body = " Offese. ") }
        assertEquals("la segnalazione aperta resta nello stato salvato", CarpoolReportForm(true, "harassment", " Offese. "), CarpoolReviewsViewModel(phone.carpool(), saved).kept().state.value.reports["review:8"])
        model.sendReport("review:8", reviewId = 8); advanceUntilIdle()
        assertEquals("Scrivi almeno dieci caratteri.", model.state.value.errors.field("report:review:8.body"))

        phone.server.on("POST", "carpool/reports") { changed("case", 5) }
        model.report("review:8") { it.copy(body = "Offese personali nel testo.") }
        model.sendReport("review:8", reviewId = 8); model.sendReport("review:8", reviewId = 8); advanceUntilIdle()
        val sent = phone.server.seen("POST", "carpool/reports")
        assertEquals(2, sent.size)
        val body = sent.last().json()
        assertEquals("8", body.string("review_id"))
        assertEquals("harassment", body.string("reason"))
        assertEquals("Offese personali nel testo.", body.string("body"))
        assertFalse("una recensione non è un'offerta né una richiesta", "offer_id" in body || "request_id" in body)
        assertEquals("cases/5", model.state.value.navigate)
        assertNull("inviata, la segnalazione si chiude", model.state.value.reports["review:8"])
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolInboxViewModelTest : CarpoolPageContract() {
    override val route = "inbox"
    override val reads = "me/notifications"
    override fun page(): Reply = ok(
        """[{"id":"a1","data":{"title":"Richiesta accettata","body":"Luca ha accettato.","url":"https://eventi.fabiodalez.it/passaggi/richieste/30"},"read":false,"created_at":"2026-12-01T10:00:00+01:00"}]""",
        """{"next_cursor":"abc=","has_more":true,"unread_count":1,"watermark":77}""",
    )
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolInboxViewModel(api, saved)

    @Test fun noticesAreReadMarkedAndOpened() = screen {
        val phone = phone()
        phone.server.on("POST", "me/notifications/read-all") { ok("""{"updated":1,"unread_count":0}""") }
        phone.server.on("PATCH", "me/notifications/a1/read") { ok("""{"id":"a1"}""") }
        val model = opened(phone) as CarpoolInboxViewModel
        val data = model.state.value.data!!
        assertEquals("Richiesta accettata", data.data.single().data.title)
        assertEquals(77L, data.meta.watermark)
        assertEquals("abc=", data.meta.nextCursor)

        model.readAll(); model.readAll(); advanceUntilIdle()
        val all = phone.server.seen("POST", "me/notifications/read-all")
        assertEquals(1, all.size)
        assertEquals("solo fino a quello che la persona ha visto", "77", all.single().json().string("through"))
        assertEquals("poi l'elenco si rilegge", 2, phone.server.seen("GET", reads).size)

        model.open(data.data.single()); advanceUntilIdle()
        assertEquals(1, phone.server.seen("PATCH", "me/notifications/a1/read").size)
        assertEquals("https://eventi.fabiodalez.it/passaggi/richieste/30", model.state.value.open)
        model.opened()
        assertNull(model.state.value.open)

        /* «Meno recenti» è un altro indirizzo, con il cursore del server. */
        CarpoolInboxViewModel(phone.carpool(), entry("inbox?cursor=abc=")).kept().also { it.shown(); advanceUntilIdle() }
        assertEquals("me/notifications?limit=30&cursor=abc%3D", phone.server.seen("GET", reads).last().target)
    }
}
