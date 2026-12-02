package it.fabiodalez.incitta.ui

import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.data.refused
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.*
import org.junit.Test

/*
 * La conversazione di una richiesta («chats/7»). La lettura periodica gira
 * finché la schermata è in primo piano, quindi qui il tempo si fa scorrere a
 * mano (`advanceTimeBy`): `advanceUntilIdle` non finirebbe mai.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CarpoolChatViewModelTest : ScreenViewModelTest() {
    private val reads = "carpool/chats/7"

    private fun message(id: Long, body: String = "Messaggio $id", mine: Boolean = false) = """{"id":$id,"body":"$body","mine":$mine,"created_at":"2026-12-10T18:00:00+00:00"}"""
    private fun chat(vararg messages: String, writable: Boolean = true, muted: Boolean = false) =
        ok("""{"chat_id":7,"offer":${offerJson(12)},"ride":${rideJson(30)},"messages":[${messages.joinToString(",")}],"writable":$writable,"archived":false,"muted":$muted,$ACCESS_OK}""")

    private val chats = mutableListOf<CarpoolChatViewModel>()
    private fun FakePhone.model(saved: androidx.lifecycle.SavedStateHandle = entry("chats/7")) = CarpoolChatViewModel(carpool(), saved).kept().also { chats += it }

    /*
     * Alla fine di una prova `runTest` fa girare tutto quello che resta in
     * coda: con la lettura periodica ancora accesa non finirebbe mai. Ogni
     * prova quindi si chiude come si chiude la schermata, mettendola in pausa.
     */
    private fun conversation(test: suspend TestScope.() -> Unit) = screen {
        try { test() } finally { chats.forEach { it.paused() } }
    }
    private fun FakePhone.gets() = server.seen("GET", reads).map { it.target.substringAfter('?') }

    /** Lascia passare `millis` e fa girare quello che è diventato pronto. */
    private fun TestScope.pass(millis: Long) { advanceTimeBy(millis); runCurrent() }

    @Test fun itReadsNewMessagesWhileInFrontAndStopsWhenNot() = conversation {
        val phone = phone()
        var answer = chat(message(1), message(2))
        phone.server.on("GET", reads) { answer }
        val model = phone.model()
        model.resumed(); runCurrent()
        assertEquals(listOf(1L, 2L), model.state.value.messages.map { it.id })
        assertEquals("Concerto in piazza", model.state.value.data?.offer?.eventTitle)
        assertEquals("la prima lettura porta in fondo", 1, model.state.value.toEnd)
        assertFalse("due messaggi non riempiono una pagina: prima non ce ne sono altri", model.state.value.previousAvailable)

        answer = chat(message(3))
        pass(CarpoolChatViewModel.POLL_MILLIS - 1)
        assertEquals("non prima di cinque secondi", listOf("after=0"), phone.gets())
        pass(1)
        assertEquals("si chiedono solo quelli dopo l'ultimo letto", listOf("after=0", "after=2"), phone.gets())
        assertEquals(listOf(1L, 2L, 3L), model.state.value.messages.map { it.id })
        assertEquals("chi era in fondo ci resta", 2, model.state.value.toEnd)

        /* Chi sta rileggendo più su non viene portato in fondo da un messaggio nuovo. */
        model.atEnd(false)
        answer = chat(message(4))
        pass(CarpoolChatViewModel.POLL_MILLIS)
        assertEquals(4, model.state.value.messages.size)
        assertEquals(2, model.state.value.toEnd)

        model.paused()
        pass(60_000)
        assertEquals("in secondo piano non si legge", 3, phone.gets().size)
        model.resumed(); runCurrent()
        assertEquals(listOf("after=0", "after=2", "after=3", "after=4"), phone.gets())
    }

    @Test fun withoutNetworkTheWaitDoublesAndAClosedChatIsEmptied() = conversation {
        val phone = phone()
        phone.server.on("GET", reads) { chat(message(1)) }
        val model = phone.model()
        model.resumed(); runCurrent()

        phone.server.on("GET", reads) { throw IOException("rete assente") }
        pass(5_000)
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.errors.general)
        assertEquals("senza rete i messaggi letti restano", 1, model.state.value.messages.size)
        pass(9_999)
        assertEquals("dopo un errore si aspetta il doppio", 2, phone.gets().size)
        pass(1)
        assertEquals(3, phone.gets().size)

        /* Il server dice che la conversazione non è più leggibile: quello che c'era a schermo sparisce. */
        phone.server.on("GET", reads) { refused(403, "Conversazione non disponibile.", "FORBIDDEN") }
        pass(20_000)
        assertEquals("Conversazione non disponibile.", model.state.value.errors.general)
        assertNull(model.state.value.data)
        assertEquals(emptyList<Long>(), model.state.value.messages.map { it.id })

        /* Tornata la rete, l'errore si toglie e il ritmo torna a cinque secondi. */
        phone.server.on("GET", reads) { chat(message(1)) }
        pass(40_000)
        assertTrue(model.state.value.errors.isEmpty)
        val before = phone.gets().size
        pass(5_000)
        assertEquals(before + 1, phone.gets().size)
    }

    @Test fun a401ClosesTheSession() = conversation {
        val phone = phone()
        phone.server.on("GET", reads) { unauthenticated }
        val model = phone.model()
        model.resumed(); runCurrent()
        assertNull(phone.sessions.session.value)
        assertEquals("La sessione è scaduta: accedi di nuovo.", model.state.value.errors.general)
    }

    @Test fun aGuestAsksNothing() = conversation {
        val phone = phone(signedIn = false)
        val model = phone.model()
        model.resumed(); model.edit { it.copy(text = "Ciao") }; model.send(); model.visible(3); pass(60_000)
        assertTrue(model.state.value.guest)
        assertEquals(emptyList<String>(), phone.server.arrived.map { it.toString() })
    }

    @Test fun aMessageIsSentOnceAndTheTextIsClearedOnlyWhenTaken() = conversation {
        val phone = phone()
        var answer = chat(message(1))
        phone.server.on("GET", reads) { answer }
        phone.server.on("POST", "$reads/send") { invalid("body" to "Il messaggio contiene un contatto non ammesso.") }
        val saved = entry("chats/7")
        val model = phone.model(saved)
        model.resumed(); runCurrent()
        model.edit { it.copy(text = "  Ci vediamo alle 20  ") }

        model.send(); runCurrent()
        assertEquals("Il messaggio contiene un contatto non ammesso.", model.state.value.errors.field("message.body"))
        assertEquals("  Ci vediamo alle 20  ", model.state.value.form.text)
        /* Morte del processo: il testo scritto e l'esito tornano. */
        val again = CarpoolChatViewModel(phone.carpool(), saved).kept()
        assertEquals("  Ci vediamo alle 20  ", again.state.value.form.text)
        assertEquals("Il messaggio contiene un contatto non ammesso.", again.state.value.errors.field("message.body"))

        phone.server.on("POST", "$reads/send") { throw IOException("rete assente") }
        model.send(); runCurrent()
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.errors.general)
        assertEquals("  Ci vediamo alle 20  ", model.state.value.form.text)

        phone.server.on("POST", "$reads/send") { answer = chat(message(2, "Ci vediamo alle 20", mine = true)); ok("""{"id":2}""") }
        val scrolls = model.state.value.toEnd
        model.send(); model.send(); runCurrent()
        val sent = phone.server.seen("POST", "$reads/send")
        assertEquals("tre invii: il doppio tocco non ne aggiunge un quarto", 3, sent.size)
        assertEquals("Ci vediamo alle 20", sent.last().json().string("body"))
        assertEquals("lo stesso messaggio rimandato dopo l'errore di rete porta la stessa chiave", sent[1].json().string("request_key"), sent[2].json().string("request_key"))
        assertEquals("", model.state.value.form.text)
        assertEquals(listOf(1L, 2L), model.state.value.messages.map { it.id })
        assertTrue("dopo un proprio invio si scende in fondo, con l'animazione", model.state.value.toEnd > scrolls && model.state.value.animateToEnd)
        assertFalse(model.state.value.busy)
    }

    @Test fun theErrorUnderTheMessageStaysWhileTheChatIsReadAgain() = conversation {
        val phone = phone()
        phone.server.on("GET", reads) { chat(message(1)) }
        phone.server.on("POST", "$reads/send") { invalid("body" to "Il messaggio contiene un contatto non ammesso.") }
        val model = phone.model()
        model.resumed(); runCurrent()
        model.edit { it.copy(text = "Chiamami al 333") }
        model.send(); runCurrent()
        assertEquals("Il messaggio contiene un contatto non ammesso.", model.state.value.errors.field("message.body"))

        /* La lettura periodica riesce: l'errore sotto il campo resta, finché la persona non rimanda. */
        pass(CarpoolChatViewModel.POLL_MILLIS)
        assertEquals(2, phone.gets().size)
        assertEquals("Il messaggio contiene un contatto non ammesso.", model.state.value.errors.field("message.body"))

        /* Un errore di rete in cima, invece, sparisce alla prima lettura riuscita, come prima. */
        phone.server.on("GET", reads) { throw IOException("rete assente") }
        pass(CarpoolChatViewModel.POLL_MILLIS)
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.errors.general)
        phone.server.on("GET", reads) { chat(message(1)) }
        pass(CarpoolChatViewModel.POLL_MILLIS * 2)
        assertNull(model.state.value.errors.general)
    }

    @Test fun messagesAreMarkedReadWhenTheLastIsInViewAndAFailureIsRetried() = conversation {
        val phone = phone()
        phone.server.on("GET", reads) { chat(message(1), message(2)) }
        phone.server.on("POST", "$reads/preferences") { throw IOException("rete assente") }
        val model = phone.model()
        model.resumed(); runCurrent()
        assertEquals("finché l'ultimo messaggio non è in vista non si segna niente", 0, phone.server.seen("POST", "$reads/preferences").size)

        model.visible(2); runCurrent()
        assertEquals(1, phone.server.seen("POST", "$reads/preferences").size)
        phone.server.on("POST", "$reads/preferences") { ok("""{"id":0}""") }
        pass(5_000)
        val marks = phone.server.seen("POST", "$reads/preferences")
        assertEquals("non riuscito: ci riprova alla lettura dopo", 2, marks.size)
        assertEquals("2", marks.last().json().string("read_through_id"))
        assertFalse("segnare letto non tocca silenziata e archiviata", "muted" in marks.last().json() || "archived" in marks.last().json())
        pass(5_000)
        assertEquals("una volta segnato non si ripete", 2, phone.server.seen("POST", "$reads/preferences").size)
    }

    @Test fun olderMessagesArriveBeforeTheOnesAlreadyRead() = conversation {
        val phone = phone()
        phone.server.onTarget("GET", { it.startsWith("$reads?after=") }) { chat(*(51L..100L).map { message(it) }.toTypedArray()) }
        phone.server.onTarget("GET", { it.startsWith("$reads?before=") }) { chat(message(49), message(50)) }
        val model = phone.model()
        model.resumed(); runCurrent()
        assertTrue("una pagina piena: prima ce ne possono essere altri", model.state.value.previousAvailable)
        val scrolls = model.state.value.toEnd

        model.older(); runCurrent()
        assertEquals("before=51", phone.gets().last())
        assertEquals((49L..100L).toList(), model.state.value.messages.map { it.id })
        assertFalse(model.state.value.previousAvailable)
        assertEquals("leggere i precedenti non porta in fondo", scrolls, model.state.value.toEnd)
    }

    @Test fun settingsAndTheReportOfAMessage() = conversation {
        val phone = phone()
        var muted = false
        phone.server.on("GET", reads) { chat(message(1), muted = muted) }
        phone.server.on("POST", "$reads/preferences") { muted = true; ok("""{"id":0}""") }
        phone.server.on("POST", "carpool/reports") { changed("case", 5) }
        val saved = entry("chats/7")
        val model = phone.model(saved)
        model.resumed(); runCurrent()

        model.mute(true); runCurrent()
        assertEquals("true", phone.server.seen("POST", "$reads/preferences").single().json().string("muted"))
        assertTrue(model.state.value.data?.muted == true)

        model.startReport(1)
        model.edit { it.copy(reportBody = " Insulti. ", settingsOpen = true) }
        val again = CarpoolChatViewModel(phone.carpool(), saved).kept()
        assertEquals("la segnalazione aperta torna dopo la morte del processo", 1L, again.state.value.form.reporting)
        assertEquals(" Insulti. ", again.state.value.form.reportBody)
        assertTrue(again.state.value.form.settingsOpen)

        model.sendReport(); model.sendReport(); runCurrent()
        val body = phone.server.seen("POST", "carpool/reports").single().json()
        assertEquals("1", body.string("message_id"))
        assertEquals("30", body.string("request_id"))
        assertEquals("harassment", body.string("reason"))
        assertEquals("Insulti.", body.string("body"))
        assertNull("inviata, la finestra si chiude e si resta nella conversazione", model.state.value.form.reporting)
    }
}
