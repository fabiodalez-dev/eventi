package it.fabiodalez.incitta.data

import it.fabiodalez.incitta.data.editorial.EditorialApi
import it.fabiodalez.incitta.data.editorial.EditorialLocalLock
import it.fabiodalez.incitta.data.editorial.EditorialRepository
import it.fabiodalez.incitta.data.management.ClaimDraft
import it.fabiodalez.incitta.data.management.FakeIdentity
import it.fabiodalez.incitta.data.management.FakeTicketing
import it.fabiodalez.incitta.data.management.ManagedVenue
import it.fabiodalez.incitta.data.management.ManagementApplicationsApi
import it.fabiodalez.incitta.data.management.ManagementEventsApi
import it.fabiodalez.incitta.data.management.ManagementRepository
import it.fabiodalez.incitta.data.management.ManagementSubjects
import it.fabiodalez.incitta.data.management.MemoryDevice
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/*
 * «Un 401 elimina la sessione locale» (MOBILE-APP-SPEC, Autenticazione), da
 * qualunque chiamata arrivi: `ApiClient` segnala il token rifiutato,
 * `SessionKeeper` chiude la sessione se è ancora quella. Con un server finto e
 * una memoria al posto di `LocalStore`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionExpiryTest {
    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = UnconfinedTestDispatcher()

    private class Memory(var stored: Session?) : SessionStorage {
        var writes = 0
        var clears = 0
        override fun readSession(): Session? = stored
        override fun writeSession(session: Session) { writes++; stored = session }
        override fun clearSession() { clears++; stored = null }
    }

    private fun session(token: String, userId: Long = 7, appearance: String = "dark") =
        Session(token, User(id = userId, email = "marta@esempio.it", appearance = appearance), null)

    private fun answering(status: Int, code: String) = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("")
            .body("""{"error":{"code":"$code","message":"x"}}""".toResponseBody("application/json".toMediaType())).build()
    }.build()

    /** L'app in piccolo: la memoria, chi tiene la sessione, il segnale e un client che riceve sempre `status`. */
    private class Phone(val memory: Memory, val keeper: SessionKeeper, val api: ApiClient)

    private fun phone(current: Session?, status: Int = 401, code: String = "UNAUTHENTICATED"): Phone {
        val memory = Memory(current)
        val keeper = SessionKeeper(memory)
        val expiry = SessionExpiry().apply { listen { token -> keeper.expire(token) } }
        return Phone(memory, keeper, ApiClient("test", answering(status, code), dispatcher, expiry))
    }

    private suspend fun rejected(call: suspend () -> Unit): Int? = (runCatching { call() }.exceptionOrNull() as? ApiException)?.status

    @Test fun aRejectedTokenClosesTheSessionWhicheverCallFindsOut() = runTest(dispatcher) {
        val venue = ManagementSubjects(venues = listOf(ManagedVenue(id = 12, name = "Circolo Aurora", role = "owner"))).all().single()
        val calls = mapOf<String, suspend (ApiClient, String) -> Unit>(
            "il profilo" to { api, token -> api.get<ApiEnvelope<User>>("me", token) },
            "una scrittura senza risposta" to { api, token -> api.send("me/hidden-venues/4", "POST", token) },
            "un caricamento" to { api, token -> api.upload("community/profile", token, "avatar", byteArrayOf(1), "image/png") },
            "un download" to { api, token -> api.download("management/dates/4/attendees.csv", token, File(folder.root, "partecipanti.csv")) },
            "la community" to { api, token -> CommunityApi(api, token).get("feed") },
            "i moduli di registrazione" to { api, token -> ManagementApplicationsApi(api, token).claim("circolo-aurora", ClaimDraft(), "chiave") },
            "la gestione" to { api, token ->
                val management = ManagementRepository(7, token, FakeTicketing(), FakeIdentity(), null, MemoryDevice(), TestScope(testScheduler), events = ManagementEventsApi(api, token))
                management.events!!.detail(venue, 50)
            },
            "la redazione" to { api, token ->
                val editorial = EditorialRepository(7, token, EditorialApi(api, token), EditorialLocalLock(clock = { 0L }), api)
                editorial.call { editorial.loadDesk() }
            },
        )
        for ((name, call) in calls) {
            val phone = phone(session("gettone-revocato"))
            assertEquals(name, 401, rejected { call(phone.api, "gettone-revocato") })
            assertNull("$name: la sessione in memoria", phone.keeper.session.value)
            assertNull("$name: la sessione sul telefono", phone.memory.stored)
            assertEquals("$name: una pulizia sola", 1, phone.memory.clears)
        }
    }

    @Test fun aLateAnswerForTheOldSessionLeavesTheNewOneAlone() = runTest(dispatcher) {
        /* Il 401 riguarda il token di prima: nel frattempo la persona è rientrata. */
        val phone = phone(session("gettone-nuovo"))
        assertEquals(401, rejected { phone.api.get<ApiEnvelope<User>>("me", "gettone-vecchio") })
        assertEquals(session("gettone-nuovo"), phone.keeper.session.value)
        assertEquals(session("gettone-nuovo"), phone.memory.stored)
        assertEquals(0, phone.memory.clears)
    }

    @Test fun manyRejectionsCloseTheSessionOnce() = runTest(dispatcher) {
        val phone = phone(session("gettone-revocato"))
        repeat(3) { assertEquals(401, rejected { phone.api.get<ApiEnvelope<User>>("me", "gettone-revocato") }) }
        assertEquals(1, phone.memory.clears)
    }

    @Test fun aWrongPasswordOrALockIsNotTheEndOfTheSession() = runTest(dispatcher) {
        /* L'accesso con la password sbagliata è un 401 senza token: chi è già dentro con un altro account resta dentro. */
        val login = phone(session("gettone-buono"), 401, "INVALID_CREDENTIALS")
        assertEquals(401, rejected { login.api.post<ApiEnvelope<AuthPayload>, LoginBody>("auth/login", LoginBody("marta@esempio.it", "sbagliata", "telefono")) })
        assertEquals(0, login.memory.clears)
        /* Lo stesso codice non chiude nulla nemmeno se la richiesta portava il token. */
        assertEquals(401, rejected { login.api.get<ApiEnvelope<User>>("me", "gettone-buono") })
        assertEquals(session("gettone-buono"), login.keeper.session.value)

        /* La redazione chiusa risponde 423: vuole la password, non un nuovo accesso. */
        val locked = phone(session("gettone-buono"), 423, "EDITORIAL_LOCKED")
        assertEquals(423, rejected { EditorialApi(locked.api, "gettone-buono").desk(null) })
        assertEquals(session("gettone-buono"), locked.keeper.session.value)

        val forbidden = phone(session("gettone-buono"), 403, "FORBIDDEN")
        assertEquals(403, rejected { forbidden.api.get<ApiEnvelope<JsonObject>>("management/venues/12/events/50", "gettone-buono") })
        assertEquals(0, forbidden.memory.clears)
    }

    @Test fun aClientThatIsGivenNoSignalUsesTheOneOfTheApp() = runTest(dispatcher) {
        /* I pannelli creano `ApiClient(installationId)` e basta: il loro 401 deve arrivare allo stesso ascoltatore di tutti. */
        val heard = mutableListOf<String>()
        SessionExpiry.shared.listen { heard += it }
        try {
            val panel = ApiClient("test", answering(401, "UNAUTHENTICATED"), dispatcher)
            assertEquals(401, rejected { panel.get<ApiEnvelope<User>>("me", "gettone-revocato") })
            assertEquals(listOf("gettone-revocato"), heard)
        } finally {
            SessionExpiry.shared.listen { }
        }
    }

    @Test fun onlyTheLastListenerHears() {
        val expiry = SessionExpiry()
        val heard = mutableListOf<String>()
        expiry.report("nessuno ascolta ancora")
        expiry.listen { heard += "vecchio:$it" }
        expiry.listen { heard += "nuovo:$it" }
        expiry.report("gettone")
        assertEquals(listOf("nuovo:gettone"), heard)
    }

    @Test fun theProfileIsWrittenOnlyWhenItChanged() {
        val memory = Memory(session("gettone"))
        val keeper = SessionKeeper(memory)

        /* La rilettura periodica trova lo stesso profilo: nessuna scrittura cifrata. */
        repeat(5) { assertTrue(keeper.updateUser("gettone", session("gettone").user)) }
        assertEquals(0, memory.writes)

        /* Il tema cambiato dal sito: una scrittura, e l'app lo vede. */
        assertTrue(keeper.updateUser("gettone", session("gettone", appearance = "light").user))
        assertEquals(1, memory.writes)
        assertEquals("light", keeper.session.value?.user?.appearance)
        assertEquals("light", memory.stored?.user?.appearance)

        /* Una risposta per la sessione di prima, o per un altro account, non tocca nulla. */
        assertFalse(keeper.updateUser("gettone-vecchio", session("gettone-vecchio").user))
        assertFalse(keeper.updateUser("gettone", session("gettone", userId = 8).user))
        assertEquals(1, memory.writes)
        assertEquals(7L, keeper.session.value?.user?.id)
    }

    /*
     * Le pulizie che seguono un'uscita o un cambio di account (calendario del
     * telefono scollegato, push spente) partono dentro la memoria del
     * telefono. `during` è quello che un lavoro su un altro thread vedrebbe
     * controllando il suo token proprio in quel momento: `NativeCalendar.sync`
     * lo fa prima di scrivere gli eventi.
     */
    private class CleaningMemory(stored: Session?) : SessionStorage {
        var stored: Session? = stored
        var during: (() -> Unit)? = null
        var failing = false
        override fun readSession(): Session? = stored
        override fun writeSession(session: Session) {
            during?.invoke()
            if (failing) error("Keystore non disponibile")
            stored = session
        }
        override fun clearSession() { during?.invoke(); stored = null }
    }

    @Test fun aJobOfThePreviousAccountNeverPassesItsCheckOnceTheCleanupHasStarted() {
        val memory = CleaningMemory(session("gettone-di-marta"))
        val keeper = SessionKeeper(memory)
        val seen = mutableListOf<String?>()
        memory.during = { seen += keeper.session.value?.token }

        /* Uscita: mentre il calendario viene scollegato la sessione in memoria non è già più quella. */
        keeper.close()
        assertEquals(listOf<String?>(null), seen)

        /* Cambio di account senza passare dall'uscita: durante la pulizia dei dati di Marta in memoria c'è già l'altro. */
        keeper.accept(session("gettone-di-marta"))
        seen.clear()
        keeper.accept(session("gettone-di-luca", userId = 8))
        assertEquals(listOf<String?>("gettone-di-luca"), seen)

        /* Il 401 passa dalla stessa strada. */
        seen.clear()
        assertTrue(keeper.expire("gettone-di-luca"))
        assertEquals(listOf<String?>(null), seen)
    }

    @Test fun aSessionThatCannotBeWrittenLeavesThePreviousOneInMemory() {
        val memory = CleaningMemory(session("gettone-di-marta"))
        val keeper = SessionKeeper(memory)
        memory.failing = true
        assertTrue(runCatching { keeper.accept(session("gettone-di-luca", userId = 8)) }.isFailure)
        assertEquals(session("gettone-di-marta"), keeper.session.value)
        assertEquals(session("gettone-di-marta"), memory.stored)
    }

    /*
     * L'ordine sfavorevole: un 401 del token vecchio arriva dal thread della
     * rete mentre la persona sta entrando. La pulizia che segue la chiusura
     * (bozze dei collegati, salvati) non deve poter finire DOPO l'accesso
     * nuovo: cancellerebbe le bozze dell'account appena entrato. Il thread
     * della rete si ferma nel mezzo della pulizia; l'accesso, partito in quel
     * momento, deve restare fermo finché la pulizia non è finita.
     */
    @Test fun aSignInWaitsForTheCleanupOfASessionThatExpiredMeanwhile() = runTest(dispatcher) {
        val phone = FakePhone(dispatcher, signedIn = session("gettone-vecchio"))
        val inCleanup = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val order = Collections.synchronizedList(mutableListOf<String>())
        phone.storage.onGuestSavedRead = {
            if (Thread.currentThread().name == "rete") {
                inCleanup.countDown()
                finish.await()
                order += "pulizia finita"
            }
        }

        val network = Thread({ phone.expiry.report("gettone-vecchio") }, "rete")
        network.start()
        inCleanup.await()

        val signIn = Thread({ phone.sessions.accept(session("gettone-nuovo", userId = 8)); order += "accesso" }, "interfaccia")
        try {
            signIn.start()
            /* Senza orologio: si aspetta che l'accesso o si blocchi sul lucchetto o finisca. */
            while (signIn.state != Thread.State.BLOCKED && signIn.state != Thread.State.TERMINATED) Thread.onSpinWait()
            assertEquals("l'accesso aspetta la pulizia", Thread.State.BLOCKED, signIn.state)
        } finally {
            finish.countDown()
            network.join()
            signIn.join()
        }

        assertEquals(listOf("pulizia finita", "accesso"), order)
        assertEquals(session("gettone-nuovo", userId = 8), phone.sessions.session.value)

        /* Le bozze dell'account appena entrato restano: nessuna pulizia arriva dopo. */
        phone.drafts.save("venue", "{}", "luca@esempio.it")
        assertEquals(8L, phone.drafts.load("venue")?.ownerId)
    }

    @Test fun signingInAndOutGoThroughTheSameKeeper() {
        val memory = Memory(null)
        val keeper = SessionKeeper(memory)
        assertNull(keeper.session.value)
        assertFalse(keeper.updateUser("gettone", session("gettone").user))
        assertFalse(keeper.expire("gettone"))

        keeper.accept(session("gettone"))
        assertEquals(session("gettone"), keeper.session.value)
        assertEquals(1, memory.writes)

        keeper.close()
        assertNull(keeper.session.value)
        assertNull(memory.stored)
    }
}
