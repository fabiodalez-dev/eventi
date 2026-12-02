package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import it.fabiodalez.incitta.data.CarpoolApi
import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.Reply
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.data.refused
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

/*
 * Offrire un passaggio: il modulo di «create/41». Quello che la persona
 * scrive resta nello stato salvato, l'invio parte una volta sola, gli errori
 * del server vanno sotto il campo, e dopo la morte del processo il modulo
 * torna com'era.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolOfferFormViewModelTest : CarpoolPageContract() {
    override val route = "create/41"
    override val reads = "carpool/occurrences/41/offer"
    override fun page(): Reply = ok(
        """{"occurrence_id":41,"event_title":"Concerto in piazza","timezone":"Europe/Rome","starts_at":"2026-12-10T20:00:00+00:00","ends_at":"2026-12-10T23:00:00+00:00",
            "event_date":"10/12/2026 21:00","templates":[{"id":5,"name":"Da casa","settings":{"leg":"outbound","zone":"Guizza","capacity":4,"accessibility":"folding_chair","accessibility_note":"Bagagliaio ampio","note":"Suono al citofono","stops":["Prato della Valle"]}}],$ACCESS_OK}""",
    )
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolOfferFormViewModel(api, saved)

    private fun TestScope.form(phone: FakePhone, saved: SavedStateHandle = entry(route), serve: Boolean = true): CarpoolOfferFormViewModel {
        if (serve) phone.server.on("GET", reads) { page() }
        return CarpoolOfferFormViewModel(phone.carpool(), saved).kept().also { it.shown(); advanceUntilIdle() }
    }

    private fun CarpoolOfferFormViewModel.fill() = edit { it.copy(zone = "  Arcella ", seats = 3, note = "Parto puntuale", declaration = true) }

    @Test fun aNewOfferStartsFromTheEventTime() = screen {
        val model = form(phone())
        val form = model.state.value.form
        assertEquals("l'orario dell'evento nell'ora della città", "2026-12-10T21:00", form.departure)
        assertEquals("outbound", form.leg)
        assertEquals(1, form.seats)
        assertEquals("Concerto in piazza", model.state.value.data?.eventTitle)
        assertEquals(listOf("Da casa"), model.state.value.data?.templates?.map { it.name })
    }

    @Test fun publishingSendsTheFormOnceAndGoesToTheOffer() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/actions/offer") { changed("offer", 9) }
        val model = form(phone)
        model.fill()
        model.stop(1, "Stazione")

        model.submit(draft = false)
        assertTrue("il pulsante aspetta", model.state.value.busy)
        /* Un secondo tocco, prima della risposta. */
        model.submit(draft = false)
        advanceUntilIdle()

        val sent = phone.server.seen("POST", "carpool/actions/offer")
        assertEquals("un doppio tocco manda un'offerta sola", 1, sent.size)
        val body = sent.single().json()
        assertEquals("41", body.string("occurrence_id"))
        assertEquals("Arcella", body.string("zone"))
        assertEquals("2026-12-10T21:00", body.string("departure_at"))
        assertEquals("3", body.string("capacity"))
        assertEquals("true", body.string("driver_declaration"))
        assertEquals("false", body.string("draft"))
        assertEquals(listOf("Stazione"), body["stops"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertNotNull("la chiave con cui il server riconosce un invio ripetuto", body.string("request_key"))
        assertFalse("un'offerta nuova non porta l'id di un'altra", "offer_id" in body)

        val state = model.state.value
        assertEquals("offers/9", state.navigate)
        assertFalse(state.busy)
        assertEquals("il modulo è vuoto: tornando indietro non si rimanda la stessa offerta", CarpoolOfferForm(), state.form)
        model.navigated()
        assertNull(model.state.value.navigate)
    }

    @Test fun theServerErrorsGoUnderTheirFields() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/actions/offer") { invalid("zone" to "Scrivi la zona di partenza.", "departure_at" to "La partenza deve essere prima dell'evento.") }
        val model = form(phone)
        model.fill()
        model.submit(draft = false); advanceUntilIdle()

        val state = model.state.value
        assertEquals("Scrivi la zona di partenza.", state.errors.field("offer.zone"))
        assertEquals("La partenza deve essere prima dell'evento.", state.errors.field("offer.departure_at"))
        assertNull("niente in cima: gli errori sono tutti sui campi", state.errors.general)
        assertNull(state.navigate)
        assertEquals("quello che era scritto resta", "  Arcella ", state.form.zone)
        assertFalse(state.busy)
    }

    @Test fun aRefusalWithoutFieldsStaysOnTop() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/actions/offer") { refused(409, "Hai già un passaggio aperto per questa data.", "CONFLICT") }
        val model = form(phone)
        model.fill()
        model.submit(draft = true); advanceUntilIdle()
        assertEquals("Hai già un passaggio aperto per questa data.", model.state.value.errors.general)
        assertEquals("true", phone.server.seen("POST", "carpool/actions/offer").single().json().string("draft"))
    }

    @Test fun afterANetworkFailureTheSameOfferKeepsItsKey() = screen {
        val phone = phone()
        val pendings = MemoryPendings()
        phone.server.on("GET", reads) { page() }
        phone.server.on("POST", "carpool/actions/offer") { throw IOException("rete assente") }
        val model = CarpoolOfferFormViewModel(phone.carpool(pendings), entry(route)).kept().also { it.shown(); advanceUntilIdle() }
        model.fill()
        model.submit(draft = false); advanceUntilIdle()
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.errors.general)
        assertEquals("  Arcella ", model.state.value.form.zone)
        assertEquals("la chiave resta da parte per il prossimo tentativo", 1, pendings.items.size)

        phone.server.on("POST", "carpool/actions/offer") { changed("offer", 9) }
        model.submit(draft = false); advanceUntilIdle()
        val keys = phone.server.seen("POST", "carpool/actions/offer").map { it.json().string("request_key") }
        assertEquals(2, keys.size)
        assertEquals("il server riconosce il secondo invio come lo stesso", keys[0], keys[1])
        assertEquals(0, pendings.items.size)
        assertEquals("offers/9", model.state.value.navigate)
    }

    @Test fun theFormComesBackAfterTheProcessDies() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/actions/offer") { invalid("zone" to "Scrivi una zona più precisa.") }
        val saved = entry(route)
        val first = form(phone, saved)
        first.fill()
        first.edit { it.copy(leg = "return", accessibility = "wheelchair_space", accessibilityNote = "Pedana", departure = "2026-12-10T23:30") }
        first.stop(0, "Stazione")
        first.submit(draft = false); advanceUntilIdle()
        val before = first.state.value

        /* Il sistema chiude l'app: resta solo lo stato salvato della voce. */
        val second = CarpoolOfferFormViewModel(phone.carpool(), saved).kept()
        assertEquals("il modulo com'era, prima ancora di rileggere la pagina", before.form, second.state.value.form)
        assertEquals("Scrivi una zona più precisa.", second.state.value.errors.field("offer.zone"))
        second.shown(); advanceUntilIdle()
        assertEquals("la rilettura non rimette l'orario dell'evento sopra quello scelto", "2026-12-10T23:30", second.state.value.form.departure)
        assertEquals(before.form, second.state.value.form)
        assertEquals("l'esito resta finché la persona non riprova", "Scrivi una zona più precisa.", second.state.value.errors.field("offer.zone"))
    }

    @Test fun aTemplateFillsTheFormButNotLegAndTime() = screen {
        val model = form(phone())
        model.edit { it.copy(leg = "return") }
        model.useTemplate(model.state.value.data!!.templates.single())
        val form = model.state.value.form
        assertEquals("Guizza", form.zone)
        assertEquals(4, form.seats)
        assertEquals("folding_chair", form.accessibility)
        assertEquals("Bagagliaio ampio", form.accessibilityNote)
        assertEquals("Suono al citofono", form.note)
        assertEquals(listOf("Prato della Valle"), form.stops)
        assertEquals("return", form.leg)
        assertEquals("2026-12-10T21:00", form.departure)
    }

    @Test fun editingStartsFromTheOfferAndSendsItsRevision() = screen {
        val phone = phone()
        var revision = 3L
        phone.server.on("GET", "carpool/offers/12") { ok("""{"offer":${offerJson(12, own = true, revision = revision)},"requests":[],"has_more":false,"page":1,$ACCESS_OK}""") }
        phone.server.on("POST", "carpool/actions/update") { changed("offer", 12) }
        val model = CarpoolOfferFormViewModel(phone.carpool(), entry("edit/12")).kept().also { it.shown(); advanceUntilIdle() }
        assertTrue(model.editing)
        val form = model.state.value.form
        assertEquals("Arcella", form.zone)
        assertEquals("2026-12-10T20:00", form.departure)
        assertEquals(3, form.seats)
        assertEquals(listOf("Stazione"), form.stops)

        /* La persona corregge la zona, poi torna qui da un'altra schermata senza che sul server sia cambiato nulla: resta quello che ha scritto. */
        model.edit { it.copy(zone = "Arcella, piazzale") }
        model.left(); model.shown(); advanceUntilIdle()
        assertEquals("Arcella, piazzale", model.state.value.form.zone)

        /* Intanto l'offerta è cambiata sul server: il modulo riparte dalla versione nuova, non manda quella vecchia. */
        revision = 4
        model.left(); model.shown(); advanceUntilIdle()
        assertEquals("Arcella", model.state.value.form.zone)

        model.submit(draft = false); advanceUntilIdle()
        val body = phone.server.seen("POST", "carpool/actions/update").single().json()
        assertEquals("12", body.string("offer_id"))
        assertEquals("4", body.string("revision"))
        assertFalse("la data non si cambia modificando", "occurrence_id" in body)
        assertEquals("offers/12", model.state.value.navigate)
    }

    @Test fun whoCannotOfferYetDeclaresAgeAndRules() = screen {
        val phone = phone()
        var eligible = false
        phone.server.on("GET", reads) { ok("""{"occurrence_id":41,"event_title":"Concerto in piazza","templates":[],${if (eligible) ACCESS_OK else ACCESS_ADULT}}""") }
        phone.server.on("POST", "carpool/actions/declare") { eligible = true; changed("profile", 7) }
        val saved = entry(route)
        val model = form(phone, saved, serve = false)
        assertEquals("adult", model.state.value.data?.access?.reason)
        model.gate { it.copy(adult = true) }
        assertEquals("la spunta sopravvive alla morte del processo", CarpoolGateForm(adult = true), CarpoolOfferFormViewModel(phone.carpool(), saved).kept().state.value.gate)
        model.gate { it.copy(terms = true) }
        model.enable("2026-09"); advanceUntilIdle()

        val body = phone.server.seen("POST", "carpool/actions/declare").single().json()
        assertEquals("true", body.string("adult"))
        assertEquals("true", body.string("terms"))
        assertEquals("2026-09", body.string("version"))
        assertTrue("la pagina riletta dice che ora si può", model.state.value.data?.access?.eligible == true)
        assertNull("si resta sul modulo", model.state.value.navigate)
        assertEquals(CarpoolGateForm(), model.state.value.gate)
    }
}
