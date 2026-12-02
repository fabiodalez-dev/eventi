package it.fabiodalez.incitta

import androidx.lifecycle.viewModelScope
import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.authJson
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.data.refused
import it.fabiodalez.incitta.data.resource
import it.fabiodalez.incitta.data.user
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
 * «Avvisami» fuori da `MainViewModel`: gli avvisi seguono la sessione da sé,
 * ogni pulsante chiede al server e dice l'esito, e a chi è ospite si chiede
 * di accedere. Stesso telefono finto di `MainViewModelTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AlertsViewModelTest {
    private val main = StandardTestDispatcher()
    private val network = StandardTestDispatcher(main.scheduler)
    private val marta = Session("gettone-di-marta", user(7, "marta@esempio.it"), null)
    private val models = mutableListOf<AlertsViewModel>()
    private val events = mutableListOf<AlertsEvent>()

    @Before fun before() { Dispatchers.setMain(main) }
    @After fun after() {
        models.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    private fun FakePhone.martaHasAlerts() {
        server.on("GET", "me/availability-alerts") { call -> if (call.token == "gettone-di-marta") ok("[41]") else ok("[]") }
        server.on("GET", "me/opening-alerts") { call -> if (call.token == "gettone-di-marta") ok("[42]") else ok("[]") }
        server.on("GET", "me/edition-alerts") { call -> if (call.token == "gettone-di-marta") ok("[1043]") else ok("[51]") }
    }

    /** Il ViewModel con la prima lettura già arrivata e i suoi messaggi raccolti in `events`. */
    private fun TestScope.started(phone: FakePhone): AlertsViewModel {
        val model = AlertsViewModel(phone.repository, AppTexts { id, args -> resource(id, *args) }).also { models += it }
        backgroundScope.launch(main) { model.events.collect { events += it } }
        settle()
        return model
    }

    /* I messaggi li raccoglie una coroutine di sfondo, che `advanceUntilIdle` da solo non aspetta: dopo il lavoro si fa girare anche lei. */
    private fun TestScope.settle() { advanceUntilIdle(); runCurrent() }

    private fun FakePhone.alertCalls() = server.arrived.filter { it.method != "GET" && "alerts/" in it.path }.map { it.toString() }

    @Test fun theAlertsFollowTheSession() = runTest(main) {
        val phone = FakePhone(network, marta)
        phone.martaHasAlerts()
        phone.server.on("POST", "auth/login") { ok(authJson("gettone-di-luca", 8, "luca@esempio.it")) }
        val model = started(phone)
        assertEquals(AlertsUiState(availability = setOf(41), openings = setOf(42), editions = setOf(1043)), model.state.value)

        /* Un 401 da un'altra schermata chiude la sessione: gli avvisi di Marta spariscono. */
        phone.server.on("GET", "me/attended") { refused(401, "Non autenticato.", "UNAUTHENTICATED") }
        runCatching { phone.repository.attended(1) }
        settle()
        assertEquals(AlertsUiState(), model.state.value)

        /* Entra Luca: si leggono i suoi, con il suo token. */
        phone.repository.login("luca@esempio.it", "segreta")
        settle()
        assertEquals(AlertsUiState(editions = setOf(51)), model.state.value)
        assertEquals("gettone-di-luca", phone.server.seen("GET", "me/edition-alerts").last().token)
    }

    @Test fun aGuestHasNoAlertsAndIsAskedToSignIn() = runTest(main) {
        val phone = FakePhone(network)
        val model = started(phone)
        assertEquals(AlertsUiState(), model.state.value)
        assertTrue("da ospite non si chiede nulla al server", phone.server.arrived.none { "alerts" in it.path })

        model.toggleAvailability(41); model.toggleOpening(42); model.toggleEdition(1043)
        settle()

        assertEquals(
            listOf(R.string.alert_login, R.string.opening_alert_login, R.string.edition_alert_login).map { AlertsEvent(resource(it), signIn = true) },
            events,
        )
        assertEquals(emptyList<String>(), phone.alertCalls())
        assertEquals(AlertsUiState(), model.state.value)
    }

    @Test fun eachButtonAsksTheServerAndTellsThePerson() = runTest(main) {
        val phone = FakePhone(network, marta)
        phone.server.onTarget("POST", { it.startsWith("me/") && "-alerts/" in it }) { ok("{}") }
        phone.server.onTarget("DELETE", { it.startsWith("me/") && "-alerts/" in it }) { ok("{}") }
        val model = started(phone)

        model.toggleAvailability(41)
        assertEquals("il pulsante è occupato finché il server non risponde", setOf(41L), model.state.value.busy)
        model.toggleAvailability(41)
        settle()
        assertEquals("un secondo tocco nel frattempo non parte", listOf("POST me/availability-alerts/41"), phone.alertCalls())
        assertEquals(setOf(41L), model.state.value.availability)
        assertEquals(emptySet<Long>(), model.state.value.busy)

        model.toggleOpening(42); settle()
        model.toggleEdition(1043)
        assertTrue(model.state.value.editionBusy)
        settle()
        assertEquals(AlertsUiState(availability = setOf(41), openings = setOf(42), editions = setOf(1043)), model.state.value)

        /* Toccati di nuovo si tolgono. */
        model.toggleAvailability(41); settle()
        model.toggleOpening(42); settle()
        model.toggleEdition(1043); settle()
        assertEquals(AlertsUiState(), model.state.value)

        assertEquals(
            listOf(
                "POST me/availability-alerts/41", "POST me/opening-alerts/42", "POST me/edition-alerts/1043",
                "DELETE me/availability-alerts/41", "DELETE me/opening-alerts/42", "DELETE me/edition-alerts/1043",
            ),
            phone.alertCalls(),
        )
        assertEquals(
            listOf(R.string.alert_on_done, R.string.opening_alert_on_done, R.string.edition_alert_on_done, R.string.alert_off_done, R.string.alert_off_done, R.string.alert_off_done)
                .map { AlertsEvent(resource(it)) },
            events,
        )
    }

    @Test fun aServerErrorIsToldAndNothingChanges() = runTest(main) {
        val phone = FakePhone(network, marta)
        phone.martaHasAlerts()
        phone.server.on("POST", "me/availability-alerts/43") { refused(500, "Errore interno") }
        phone.server.on("DELETE", "me/edition-alerts/1043") { refused(422, "L'avviso non si può più togliere.") }
        val model = started(phone)
        val before = model.state.value

        model.toggleAvailability(43); settle()
        model.toggleEdition(1043); settle()

        assertEquals(before, model.state.value)
        assertEquals(
            listOf(AlertsEvent("Il server è temporaneamente non disponibile. Riprova tra poco."), AlertsEvent("L'avviso non si può più togliere.")),
            events,
        )
        /* Dopo l'errore il pulsante torna libero. */
        phone.server.on("POST", "me/availability-alerts/43") { ok("{}") }
        model.toggleAvailability(43); settle()
        assertEquals(setOf(41L, 43L), model.state.value.availability)
    }

    @Test fun anAnswerThatArrivesAfterSigningOutIsIgnored() = runTest(main) {
        val phone = FakePhone(network, marta)
        /* Mentre la richiesta è in viaggio la persona esce. */
        phone.server.on("POST", "me/availability-alerts/41") { phone.sessions.close(); ok("{}") }
        val model = started(phone)

        model.toggleAvailability(41); settle()

        assertEquals(AlertsUiState(), model.state.value)
        assertEquals("nessun «fatto» per chi non c'è più", emptyList<AlertsEvent>(), events)
    }

    @Test fun openingAnEventReadsThemAgain() = runTest(main) {
        val phone = FakePhone(network, marta)
        phone.martaHasAlerts()
        val model = started(phone)
        /* L'avviso è partito e il server l'ha tolto: alla prossima scheda evento non c'è più. */
        phone.server.on("GET", "me/availability-alerts") { ok("[]") }

        model.refresh(); settle()

        assertEquals(emptySet<Long>(), model.state.value.availability)
        assertEquals(setOf(42L), model.state.value.openings)
    }
}
