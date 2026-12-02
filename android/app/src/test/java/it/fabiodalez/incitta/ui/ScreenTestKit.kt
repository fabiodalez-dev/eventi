package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.fabiodalez.incitta.data.Arrived
import it.fabiodalez.incitta.data.CarpoolApi
import it.fabiodalez.incitta.data.CarpoolPending
import it.fabiodalez.incitta.data.CarpoolPendings
import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.Reply
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.data.refused
import it.fabiodalez.incitta.data.user
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/*
 * Gli attrezzi comuni alle prove dei ViewModel di passaggi e community: lo
 * stesso telefono finto di `MainViewModelTest` (`FakePhone`: il server è un
 * interceptor di OkHttp, la rete gira sul dispatcher del test), il thread
 * principale di prova, e i ViewModel chiusi alla fine. Nessuna attesa vera:
 * i ritardi scorrono con l'orologio del test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class ScreenViewModelTest {
    protected val main = StandardTestDispatcher()
    protected val network = StandardTestDispatcher(main.scheduler)
    internal val marta = Session("gettone-di-marta", user(7, "marta@esempio.it"), null)
    private val models = mutableListOf<ViewModel>()

    @Before fun before() { Dispatchers.setMain(main) }
    @After fun after() {
        models.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    /** Il ViewModel verrà chiuso a fine prova, così niente resta in viaggio. */
    protected fun <M : ViewModel> M.kept(): M = also { models += it }

    internal fun phone(signedIn: Boolean = true) = FakePhone(network, if (signedIn) marta else null)

    protected fun screen(test: suspend TestScope.() -> Unit) = runTest(main) { test() }
}

/** Le chiavi delle azioni in sospeso in una lista, al posto di `LocalStore`. */
internal class MemoryPendings : CarpoolPendings {
    val items = mutableListOf<CarpoolPending>()
    override fun readCarpoolPendings(): List<CarpoolPending> = items.toList()
    override fun writeCarpoolPending(command: CarpoolPending) { items.removeAll { it.key == command.key }; items += command }
    override fun removeCarpoolPending(key: String) { items.removeAll { it.key == key } }
}

internal fun FakePhone.carpool(pendings: CarpoolPendings = MemoryPendings()): CarpoolApi? =
    sessions.session.value?.token?.let { CarpoolApi(api, it, pendings) }

/** Lo stato salvato di una voce della pila dei passaggi, con il suo indirizzo. */
internal fun entry(route: String) = SavedStateHandle(mapOf(CarpoolPageViewModel.ROUTE to route))

/** Il 422 del server con gli errori per campo, come li scrive `bootstrap/app.php`. */
internal fun invalid(vararg fields: Pair<String, String>, message: String = "I dati inviati non sono validi.") = Reply(
    422,
    """{"error":{"code":"VALIDATION_ERROR","message":"$message","fields":{""" + fields.joinToString(",") { (key, text) -> """"$key":["$text"]""" } + "}}}",
)

internal val unauthenticated = refused(401, "Non autenticato.", "UNAUTHENTICATED")

/** La risposta di un'azione dei passaggi. */
internal fun changed(entity: String = "", id: Long = 0) = ok("""{"entity":"$entity","id":$id}""")

internal fun Arrived.json(): JsonObject = Json.decodeFromString(JsonObject.serializer(), body)
internal fun JsonObject.string(key: String): String? = (get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content

internal const val ACCESS_OK = """"access":{"eligible":true,"reason":null,"terms_version":"2026-09","push_enabled":true}"""
internal const val ACCESS_ADULT = """"access":{"eligible":false,"reason":"adult","terms_version":"2026-09","push_enabled":true}"""

internal fun offerJson(id: Long, status: String = "open", own: Boolean = false, revision: Long = 3, extra: String = "") =
    """{"id":$id,"occurrence_id":41,"is_own":$own,"event_title":"Concerto in piazza","event_url":"https://eventi.fabiodalez.it/eventi/concerto/1",
       "reviews":{"count":2,"average":4.5},"driver":{"id":70,"name":"Luca","verified":true},"leg":"outbound","leg_label":"Andata","zone":"Arcella",
       "departure_label":"10/12/2026 20:00","departure_local":"2026-12-10T20:00","capacity":3,"available":2,"revision":$revision,"status":"$status",
       "status_label":"Aperto","note":"Parto puntuale","accessibility":"not_specified","accessibility_label":"Non specificata","accessibility_note":null,
       "stops":["Stazione"],"can_request":${!own},"map_url":"https://www.google.com/maps/search/?api=1&query=Arcella"$extra}"""

internal fun rideJson(id: Long, status: String = "pending", extra: String = "") =
    """{"id":$id,"offer_id":12,"seats":2,"note":null,"requester":{"id":7,"name":"Marta"},"status":"$status","status_label":"In attesa","chat_id":null,
       "can_decide":false,"can_withdraw":true,"can_feedback":false,"can_review":false,"passenger_confirmed_at":null,"review_revision":0,"review":null$extra}"""

/*
 * Quello che ogni schermata dei passaggi deve fare, provato una volta per
 * tutte: leggere la sua pagina, dire quando manca la rete e riprovare, non
 * chiedere nulla da ospiti, lasciare che un 401 chiuda la sessione, e
 * rileggere quando ci si torna ma non dopo una rotazione. Ogni schermata
 * eredita queste prove e aggiunge le sue.
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class CarpoolPageContract : ScreenViewModelTest() {
    /** L'indirizzo interno della schermata, e il percorso dell'API che legge (senza query). */
    abstract val route: String
    abstract val reads: String
    /** La risposta del server per quella lettura. */
    internal abstract fun page(): Reply
    internal abstract fun create(api: CarpoolApi?, saved: SavedStateHandle): CarpoolPageViewModel<*, *>

    /** Il ViewModel della schermata con la pagina già letta (`serve = false` se la prova ha già detto che cosa risponde il server). */
    internal fun TestScope.opened(phone: FakePhone, saved: SavedStateHandle = entry(route), pendings: CarpoolPendings = MemoryPendings(), serve: Boolean = true): CarpoolPageViewModel<*, *> {
        if (serve) phone.server.on("GET", reads) { page() }
        return create(phone.carpool(pendings), saved).kept().also { it.shown(); advanceUntilIdle() }
    }

    @Test fun theScreenReadsItsPage() = screen {
        val phone = phone()
        val model = opened(phone)
        val state = model.state.value
        assertNotNull("la pagina è arrivata", state.data)
        assertFalse(state.busy)
        assertFalse(state.guest)
        assertTrue(state.errors.isEmpty)
        assertEquals("gettone-di-marta", phone.server.seen("GET", reads).single().token)
    }

    @Test fun withoutNetworkItSaysSoAndRetryReadsAgain() = screen {
        val phone = phone()
        phone.server.on("GET", reads) { throw IOException("rete assente") }
        val model = opened(phone, serve = false)
        assertNull(model.state.value.data)
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.errors.general)
        assertFalse("il pulsante «Riprova» è di nuovo libero", model.state.value.busy)

        phone.server.on("GET", reads) { page() }
        model.retry(); advanceUntilIdle()
        assertNotNull(model.state.value.data)
        assertTrue(model.state.value.errors.isEmpty)
    }

    @Test fun aGuestAsksNothing() = screen {
        val phone = phone(signedIn = false)
        val model = opened(phone)
        assertTrue(model.state.value.guest)
        assertNull(model.state.value.data)
        assertEquals("da ospiti non parte nessuna richiesta", emptyList<String>(), phone.server.arrived.map { it.toString() })
    }

    @Test fun a401ClosesTheSession() = screen {
        val phone = phone()
        phone.server.on("GET", reads) { unauthenticated }
        val model = opened(phone, serve = false)
        assertNull("la sessione è chiusa per tutta l'app", phone.sessions.session.value)
        assertEquals("La sessione è scaduta: accedi di nuovo.", model.state.value.errors.general)
    }

    /*
     * Ogni schermata può mostrare la richiesta di maggiore età e regole e le
     * segnalazioni: qui le prove d'invio che valgono per tutte, anche per
     * quelle che non hanno un modulo loro.
     */
    @Test fun theAgeGateIsSentOnceAndItsOutcomeComesBackAfterTheProcessDies() = screen {
        val phone = phone()
        phone.server.on("POST", "carpool/actions/declare") { invalid("terms" to "Devi accettare le regole.") }
        val saved = entry(route)
        val model = opened(phone, saved)
        model.gate { it.copy(adult = true) }
        model.report("offer") { it.copy(open = true, reason = "safety", body = "Guida in modo pericoloso.") }

        model.enable("2026-09"); model.enable("2026-09"); advanceUntilIdle()
        assertEquals("un doppio tocco manda una dichiarazione sola", 1, phone.server.seen("POST", "carpool/actions/declare").size)
        assertEquals("Devi accettare le regole.", model.state.value.errors.field("gate.terms"))
        assertNull("l'errore va sotto la spunta, non in cima", model.state.value.errors.general)
        assertEquals("le spunte restano come erano", CarpoolGateForm(adult = true), model.state.value.gate)

        /* Morte del processo: spunte, segnalazione aperta ed errore sotto il campo tornano dallo stesso stato salvato. */
        val again = create(phone.carpool(), saved).kept()
        assertEquals(CarpoolGateForm(adult = true), again.state.value.gate)
        assertEquals(CarpoolReportForm(open = true, reason = "safety", body = "Guida in modo pericoloso."), again.state.value.reports["offer"])
        assertEquals("Devi accettare le regole.", again.state.value.errors.field("gate.terms"))

        phone.server.on("POST", "carpool/actions/declare") { changed("profile", 7) }
        model.gate { it.copy(terms = true) }
        model.enable("2026-09"); advanceUntilIdle()
        val body = phone.server.seen("POST", "carpool/actions/declare").last().json()
        assertEquals("true", body.string("adult"))
        assertEquals("true", body.string("terms"))
        assertEquals("2026-09", body.string("version"))
        assertEquals("riuscita, le spunte si svuotano", CarpoolGateForm(), model.state.value.gate)
        assertTrue(model.state.value.errors.isEmpty)
        assertNull("si resta su questa schermata, che si rilegge", model.state.value.navigate)
        assertEquals(2, phone.server.seen("GET", reads).size)
        assertFalse(model.state.value.busy)
    }

    @Test fun comingBackReadsAgainButARotationDoesNot() = screen {
        val phone = phone()
        val model = opened(phone)
        /* Dopo una rotazione la vista si ripresenta allo stesso ViewModel: era già lì. */
        model.shown(); advanceUntilIdle()
        assertEquals(1, phone.server.seen("GET", reads).size)
        /* Andati su un'altra schermata e tornati indietro: la pagina si rilegge da capo. */
        model.left(); model.shown()
        assertNull("intanto la pagina di prima non si mostra", model.state.value.data)
        advanceUntilIdle()
        assertEquals(2, phone.server.seen("GET", reads).size)
        assertNotNull(model.state.value.data)
    }
}
