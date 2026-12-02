package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import it.fabiodalez.incitta.data.CarpoolApi
import it.fabiodalez.incitta.data.Reply
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.data.refused
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.*
import org.junit.Test

/*
 * Il dettaglio di un passaggio: l'offerta vista da chi vuole un posto
 * («offers/12»), dal suo conducente, e la richiesta con recensione e
 * riscontro («requests/30»).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolRideViewModelTest : CarpoolPageContract() {
    override val route = "offers/12"
    override val reads = "carpool/offers/12"
    override fun page(): Reply = ok("""{"offer":${offerJson(12)},"requests":[],"has_more":false,"page":1,$ACCESS_OK}""")
    override fun create(api: CarpoolApi?, saved: SavedStateHandle) = CarpoolRideViewModel(api, saved)

    @Test fun askingForSeatsGoesOnceAndOpensTheRequest() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/actions/request") { changed("request", 30) }
        val model = opened(phone) as CarpoolRideViewModel
        model.edit { it.copy(seat = it.seat.copy(seats = 2, adult = true, note = "Siamo in due", stop = 0)) }

        model.requestSeats(); model.requestSeats(); advanceUntilIdle()
        val sent = phone.server.seen("POST", "carpool/actions/request")
        assertEquals("un doppio tocco chiede una volta sola", 1, sent.size)
        val body = sent.single().json()
        assertEquals("12", body.string("offer_id"))
        assertEquals("la versione dell'offerta letta: se nel frattempo è cambiata il server lo dice", "3", body.string("revision"))
        assertEquals("2", body.string("seats"))
        assertEquals("true", body.string("companions_adult"))
        assertEquals("0", body.string("stop_index"))
        assertEquals("requests/30", model.state.value.navigate)
        assertEquals(CarpoolSeatForm(), model.state.value.form.seat)
    }

    @Test fun withoutAStopTheFieldIsNotSentAndErrorsGoUnderTheSeats() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/actions/request") { invalid("seats" to "Restano due posti.", "companions_adult" to "Conferma che gli accompagnatori sono maggiorenni.") }
        val saved = entry(route)
        val model = opened(phone, saved) as CarpoolRideViewModel
        model.edit { it.copy(seat = it.seat.copy(seats = 3, note = "Siamo in tre")) }
        model.requestSeats(); advanceUntilIdle()

        assertFalse("partenza dall'origine: nessuna tappa", "stop_index" in phone.server.seen("POST", "carpool/actions/request").single().json())
        val state = model.state.value
        assertEquals("Restano due posti.", state.errors.field("seat.seats"))
        assertEquals("Conferma che gli accompagnatori sono maggiorenni.", state.errors.field("seat.companions_adult"))
        assertNull(state.navigate)

        /* Morte del processo: i posti scelti, la nota e l'esito tornano. */
        val again = CarpoolRideViewModel(phone.carpool(), saved).kept()
        assertEquals(3, again.state.value.form.seat.seats)
        assertEquals("Siamo in tre", again.state.value.form.seat.note)
        assertEquals("Restano due posti.", again.state.value.errors.field("seat.seats"))
    }

    @Test fun theDriverPublishesClosesCancelsAndSavesATemplate() = screen {
        val phone = phone()
        var status = "draft"
        phone.server.on("GET", reads) { ok("""{"offer":${offerJson(12, status = status, own = true)},"requests":[${rideJson(30, extra = ""","can_decide":true""")}],"has_more":false,"page":1,$ACCESS_OK}""") }
        phone.server.on("POST", "carpool/actions/publish") { status = "open"; changed("offer", 12) }
        phone.server.on("POST", "carpool/actions/close") { status = "closed"; changed("offer", 12) }
        phone.server.on("POST", "carpool/actions/cancel") { status = "cancelled"; changed("offer", 12) }
        phone.server.on("POST", "carpool/actions/accept") { changed("request", 30) }
        phone.server.on("POST", "carpool/discovery/template") { invalid("name" to "Hai già un modello con questo nome.") }
        val model = opened(phone, serve = false) as CarpoolRideViewModel

        assertEquals("publish", model.state.value.data!!.offer.nextStep())
        model.edit { it.copy(declaration = true) }
        model.changeStatus(); advanceUntilIdle()
        val published = phone.server.seen("POST", "carpool/actions/publish").single().json()
        assertEquals("12", published.string("offer_id"))
        assertEquals("true", published.string("driver_declaration"))
        assertNull("l'offerta resta questa: si rilegge, non si cambia schermata", model.state.value.navigate)
        assertEquals("open", model.state.value.data?.offer?.status)

        assertEquals("close", model.state.value.data!!.offer.nextStep())
        model.changeStatus(); advanceUntilIdle()
        assertEquals("reopen", model.state.value.data!!.offer.nextStep())

        /* Accettare una richiesta porta al server la richiesta, e si resta sull'offerta dove ci sono le altre. */
        model.decide(30, accept = true); advanceUntilIdle()
        assertEquals("30", phone.server.seen("POST", "carpool/actions/accept").single().json().string("request_id"))
        assertNull(model.state.value.navigate)

        model.edit { it.copy(templateName = "Da casa") }
        model.saveTemplate(); advanceUntilIdle()
        assertEquals("Hai già un modello con questo nome.", model.state.value.errors.field("template.name"))

        model.edit { it.copy(cancelAsk = true) }
        model.cancelOffer(); advanceUntilIdle()
        assertFalse("la conferma si chiude", model.state.value.form.cancelAsk)
        assertEquals(1, phone.server.seen("POST", "carpool/actions/cancel").size)
        assertEquals("cancelled", model.state.value.data?.offer?.status)
    }

    @Test fun aPassengerWithdrawsOrGivesBackSeats() = screen {
        val phone = phone()
        phone.server.on("GET", "carpool/requests/30") { ok("""{"ride":${rideJson(30, status = "accepted")},"offer":${offerJson(12)},$ACCESS_OK}""") }
        phone.server.on("POST", "carpool/actions/reduce") { changed("request", 30) }
        phone.server.on("POST", "carpool/actions/withdraw") { refused(409, "La partenza è già passata.", "CONFLICT") }
        val model = CarpoolRideViewModel(phone.carpool(), entry("requests/30")).kept().also { it.shown(); advanceUntilIdle() }
        assertEquals("accepted", model.state.value.data?.ride?.status)

        model.edit { it.copy(reduce = it.reduce + (30L to 1)) }
        model.reduce(30, 1); advanceUntilIdle()
        val reduced = phone.server.seen("POST", "carpool/actions/reduce").single().json()
        assertEquals("30", reduced.string("request_id"))
        assertEquals("1", reduced.string("seats"))
        assertTrue("fatto, la scelta dei posti si toglie", model.state.value.form.reduce.isEmpty())
        assertNull("la richiesta è questa: si resta qui", model.state.value.navigate)

        model.edit { it.copy(withdrawAsk = 30) }
        model.withdraw(30); advanceUntilIdle()
        assertNull(model.state.value.form.withdrawAsk)
        assertEquals("La partenza è già passata.", model.state.value.errors.general)
    }

    @Test fun theReviewFollowsItsRevisionAndIsSavedWithIt() = screen {
        val phone = phone()
        var revision = 0L
        var review = "null"
        phone.server.on("GET", "carpool/requests/30") {
            ok("""{"ride":${rideJson(30, status = "accepted", extra = ""","can_review":true,"can_feedback":true,"passenger_confirmed_at":"2026-12-11T09:00:00+00:00","review_revision":$revision,"review":$review""")},"offer":${offerJson(12)},$ACCESS_OK}""")
        }
        phone.server.on("POST", "carpool/requests/30/review/save") { revision = 1; review = """{"id":8,"rating":4,"body":"Puntuale.","revision":1,"name":"Marta"}"""; ok("""{"id":30,"entity":"request"}""") }
        phone.server.on("POST", "carpool/requests/30/review/remove") { revision = 2; review = "null"; ok("""{"id":30,"entity":"request"}""") }
        phone.server.on("POST", "carpool/discovery/feedback") { changed("feedback", 1) }
        phone.server.on("POST", "carpool/reports") { changed("case", 5) }
        val saved = entry("requests/30")
        val model = CarpoolRideViewModel(phone.carpool(), saved).kept().also { it.shown(); advanceUntilIdle() }
        assertEquals(0, model.state.value.form.review.rating)

        model.edit { it.copy(review = it.review.copy(rating = 4, body = "Puntuale.")) }
        assertEquals("il voto scelto resta nello stato salvato", 4, CarpoolRideViewModel(phone.carpool(), saved).kept().state.value.form.review.rating)
        model.review("save"); model.review("save"); advanceUntilIdle()
        val savedReview = phone.server.seen("POST", "carpool/requests/30/review/save")
        assertEquals(1, savedReview.size)
        assertEquals("4", savedReview.single().json().string("rating"))
        assertEquals("Puntuale.", savedReview.single().json().string("body"))
        assertEquals("0", savedReview.single().json().string("revision"))
        assertEquals("la recensione riletta ha un'altra versione: il modulo la segue", 1L, model.state.value.form.review.seeded)
        assertEquals(8L, model.state.value.data?.ride?.review?.id)

        model.edit { it.copy(review = it.review.copy(removeAsk = true)) }
        model.review("remove"); advanceUntilIdle()
        val removed = phone.server.seen("POST", "carpool/requests/30/review/remove").single().json()
        assertEquals("1", removed.string("revision"))
        assertFalse("togliere non manda voto né testo", "rating" in removed || "body" in removed)
        assertFalse(model.state.value.form.review.removeAsk)
        assertEquals(0, model.state.value.form.review.rating)

        model.edit { it.copy(feedback = it.feedback.copy(open = true, kind = "no_show", body = "Non è passato.")) }
        model.sendFeedback(); advanceUntilIdle()
        val feedback = phone.server.seen("POST", "carpool/discovery/feedback").single().json()
        assertEquals("30", feedback.string("request_id"))
        assertEquals("no_show", feedback.string("kind"))

        model.report("request") { it.copy(open = true, reason = "no_show", body = "Non si è presentato all'orario.") }
        model.sendReport("request", requestId = 30); advanceUntilIdle()
        assertEquals("30", phone.server.seen("POST", "carpool/reports").single().json().string("request_id"))
        assertEquals("cases/5", model.state.value.navigate)
    }

    @Test fun anAnswerThatArrivesAfterLeavingDoesNotMoveThePerson() = screen {
        val phone = phone()
        val model = opened(phone) as CarpoolRideViewModel
        /* Mentre la richiesta è in viaggio la persona apre un'altra schermata. */
        phone.server.on("POST", "carpool/actions/request") { model.left(); changed("request", 30) }
        model.requestSeats(); advanceUntilIdle()
        assertNull(model.state.value.navigate)
        assertFalse(model.state.value.busy)
    }
}
