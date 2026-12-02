package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import it.fabiodalez.incitta.data.CommunityApi
import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.data.refused
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.*
import org.junit.Test

/* «Chi ci va» nella scheda di un evento: un ViewModel per l'attività, che segue la data mostrata. */
@OptIn(ExperimentalCoroutinesApi::class)
class CommunityAttendanceViewModelTest : ScreenViewModelTest() {
    private var changes = 0

    private fun attendance(going: Boolean, count: Int = 2, canAttend: Boolean = true) =
        ok("""{"access":{"eligible":true,"reason":null,"required_step":null,"can_attend":$canAttend},"going":$going,"count":$count,"attendees":[{"display_name":"Luca","handle":"luca"}]}""")

    private fun TestScope.model(phone: FakePhone, saved: SavedStateHandle = SavedStateHandle()): CommunityAttendanceViewModel {
        val model = CommunityAttendanceViewModel({ token -> CommunityApi(phone.api, token) }, saved).kept()
        backgroundScope.launch(main) { model.changes.collect { changes++ } }
        return model
    }

    private fun TestScope.settle() { advanceUntilIdle(); runCurrent() }
    private fun FakePhone.reads(id: Long = 41) = server.seen("GET", "community/occurrences/$id/attendance")

    @Test fun itReadsWhoIsGoingAndARotationDoesNotReadAgain() = screen {
        val phone = phone()
        phone.server.on("GET", "community/occurrences/41/attendance") { attendance(going = false) }
        val model = model(phone)
        assertNull("finché nessuna scheda lo mostra non segue nessuna data", model.state.value.occurrenceId)
        model.show(41, "gettone-di-marta"); settle()
        val data = model.state.value.data!!
        assertEquals(2, data.count)
        assertEquals("luca", data.attendees.single().handle)
        assertTrue(data.access.canAttend)
        assertEquals("gettone-di-marta", phone.reads().single().token)

        /* Dopo una rotazione la scheda si ripresenta con la stessa data. */
        model.show(41, "gettone-di-marta"); settle()
        assertEquals(1, phone.reads().size)
    }

    @Test fun aGuestSeesTheCountAndAnotherDateStartsClean() = screen {
        val phone = phone(signedIn = false)
        phone.server.on("GET", "community/occurrences/41/attendance") { attendance(going = false, canAttend = false) }
        phone.server.on("GET", "community/occurrences/42/attendance") { refused(404, "Non trovato.", "NOT_FOUND") }
        val model = model(phone)
        model.show(41, null); settle()
        assertNull("da ospiti la lettura parte senza token", phone.reads().single().token)
        assertEquals(2, model.state.value.data?.count)
        model.toggle(); settle()
        assertEquals("il riquadro di un ospite non manda niente: il pulsante porta ad accedere", 1, phone.server.arrived.size)

        /* Una data senza «Chi ci va»: il riquadro non si mostra, e non resta nascosto per le altre. */
        model.show(42, null); settle()
        assertTrue(model.state.value.unavailable)
        assertNull(model.state.value.data)
        model.show(41, null); settle()
        assertFalse(model.state.value.unavailable)
        assertEquals(2, model.state.value.data?.count)
    }

    @Test fun goingIsSentOnceAndTheShellIsTold() = screen {
        val phone = phone()
        var going = false
        phone.server.on("GET", "community/occurrences/41/attendance") { attendance(going, if (going) 3 else 2) }
        phone.server.on("POST", "community/saved/41/attendance") { going = true; ok("""{"going":true,"count":3}""") }
        val model = model(phone)
        model.show(41, "gettone-di-marta"); settle()

        model.toggle()
        assertTrue(model.state.value.busy)
        model.toggle(); settle()
        val sent = phone.server.seen("POST", "community/saved/41/attendance")
        assertEquals("un doppio tocco non fa andare e tornare", 1, sent.size)
        assertEquals("true", sent.single().json().string("going"))
        assertTrue(model.state.value.data!!.going)
        assertEquals(3, model.state.value.data!!.count)
        assertEquals("il guscio rilegge l'account", 1, changes)
        assertFalse(model.state.value.busy)
    }

    @Test fun theShellIsToldEvenWhenTheRereadFails() = screen {
        val phone = phone()
        phone.server.on("GET", "community/occurrences/41/attendance") { attendance(going = false) }
        phone.server.on("POST", "community/saved/41/attendance") {
            /* Il cambio passa, la rilettura che segue no. */
            phone.server.on("GET", "community/occurrences/41/attendance") { throw IOException("rete assente") }
            ok("""{"going":true,"count":3}""")
        }
        val model = model(phone)
        model.show(41, "gettone-di-marta"); settle()
        model.toggle(); settle()
        assertEquals("il cambio è fatto: il guscio rilegge account e salvati", 1, changes)
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.error)
        assertFalse(model.state.value.busy)
    }

    @Test fun errorsAreToldRetriedAndKeptAfterTheProcessDies() = screen {
        val phone = phone()
        phone.server.on("GET", "community/occurrences/41/attendance") { attendance(going = false) }
        phone.server.on("POST", "community/saved/41/attendance") { invalid("going" to "Completa il profilo per partecipare.") }
        val saved = SavedStateHandle()
        val model = model(phone, saved)
        model.show(41, "gettone-di-marta"); settle()
        model.toggle(); settle()
        assertEquals("Completa il profilo per partecipare.", model.state.value.error)
        assertEquals(0, changes)

        /* Morte del processo: l'esito torna con la scheda della stessa data, finché non si riprova. */
        val reborn = model(phone, saved)
        assertEquals(41L, reborn.state.value.occurrenceId)
        assertEquals("Completa il profilo per partecipare.", reborn.state.value.error)
        reborn.show(41, "gettone-di-marta"); settle()
        assertEquals("Completa il profilo per partecipare.", reborn.state.value.error)
        assertNotNull(reborn.state.value.data)
        reborn.retry(); settle()
        assertNull(reborn.state.value.error)

        phone.server.on("GET", "community/occurrences/41/attendance") { throw IOException("rete assente") }
        reborn.retry(); settle()
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", reborn.state.value.error)
    }

    @Test fun a401ClosesTheSessionAndClosingTheEventForgetsEverything() = screen {
        val phone = phone()
        phone.server.on("GET", "community/occurrences/41/attendance") { unauthenticated }
        val model = model(phone)
        model.show(41, "gettone-di-marta"); settle()
        assertNull(phone.sessions.session.value)
        assertEquals("La sessione è scaduta: accedi di nuovo.", model.state.value.error)

        model.hide()
        assertEquals(AttendanceUi(), model.state.value)
    }
}
