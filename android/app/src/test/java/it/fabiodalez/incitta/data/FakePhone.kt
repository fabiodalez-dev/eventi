package it.fabiodalez.incitta.data

import it.fabiodalez.incitta.AppTexts
import it.fabiodalez.incitta.BuildConfig
import it.fabiodalez.incitta.MainViewModel
import it.fabiodalez.incitta.data.management.ApplicationDrafts
import it.fabiodalez.incitta.data.management.ApplicationDraftsTest
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/*
 * Un telefono finto per provare `AppRepository` e `MainViewModel` sulla JVM:
 * il server è un interceptor di OkHttp che risponde da una tabella, la
 * memoria è una mappa al posto di `LocalStore` (che vuole un `Context` e la
 * chiave del Keystore), e la rete gira sul dispatcher del test. Niente rete
 * vera, nessuna attesa.
 */

/** Una risposta del server finto. */
internal class Reply(val status: Int, val body: String)

internal fun ok(data: String, meta: String? = null) = Reply(200, """{"data":$data""" + (meta?.let { ""","meta":$it""" } ?: "") + "}")
internal fun refused(status: Int, message: String, code: String = "ERROR") = Reply(status, """{"error":{"code":"$code","message":"$message"}}""")

/** Una richiesta arrivata al server finto: `target` è il percorso dopo `/api/v1/`, con la query. */
internal class Arrived(val method: String, val target: String, val token: String?, val body: String, val request: Request) {
    val path: String get() = target.substringBefore('?')
    override fun toString() = "$method $target"
}

internal class FakeServer {
    private class Route(val method: String, val matches: (String) -> Boolean, val reply: (Arrived) -> Reply)

    val arrived = mutableListOf<Arrived>()
    private val routes = mutableListOf<Route>()

    /* Le letture che l'app fa da sola all'avvio rispondono vuoto, così ogni prova dichiara solo quello che le serve. */
    init {
        on("GET", "events") { ok("[]") }
        on("GET", "venues") { ok("[]") }
        on("GET", "map/occurrences") { ok("[]") }
        on("GET", "sponsorships/banner") { ok("null") }
        on("GET", "wallet") { ok("""{"google_wallet":false}""") }
        on("GET", "me/content-preferences") { ok("""{"selection":{"hidden_venues":[],"access_needs":[]}}""") }
        on("GET", "me/availability-alerts") { ok("[]") }
        on("GET", "me/opening-alerts") { ok("[]") }
        on("GET", "me/edition-alerts") { ok("[]") }
        on("GET", "me/saved") { ok("[]") }
        on("GET", "me/bookings") { ok("[]") }
    }

    /** Risponde a `method` sul percorso `path` (senza query). L'ultima regola dichiarata vince sulle precedenti; una regola che lancia `IOException` è la rete che manca. */
    fun on(method: String, path: String, reply: (Arrived) -> Reply) {
        routes.add(0, Route(method, { it.substringBefore('?') == path }, reply))
    }

    /** Come [on], ma sceglie guardando tutto l'indirizzo, query compresa. */
    fun onTarget(method: String, matches: (String) -> Boolean, reply: (Arrived) -> Reply) {
        routes.add(0, Route(method, matches, reply))
    }

    fun seen(method: String, path: String): List<Arrived> = arrived.filter { it.method == method && it.path == path }

    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val call = Arrived(
            request.method,
            request.url.toString().removePrefix(BuildConfig.API_BASE_URL),
            request.header("Authorization")?.removePrefix("Bearer "),
            request.body?.let { body -> Buffer().also(body::writeTo).readUtf8() }.orEmpty(),
            request,
        )
        arrived += call
        val reply = routes.firstOrNull { it.method == call.method && it.matches(call.target) }?.reply?.invoke(call)
            ?: refused(404, "Il server finto non conosce $call", "NOT_FOUND")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(reply.status).message("")
            .body(reply.body.toResponseBody("application/json".toMediaType())).build()
    }.build()
}

/**
 * La memoria del telefono in una mappa. Segue `LocalStore` nelle due cose
 * che contano per il repository: uscendo spariscono i biglietti e l'elenco
 * degli eventi in cache, e cambiando persona anche.
 */
internal class MemoryStorage(var stored: Session? = null) : AppStorage {
    var guestWishlist = emptySet<Long>()
    var occurrences = emptyList<Occurrence>()
    var bookings: StoredBookings? = null
    var consent: Boolean? = null
    var verifier: String? = null
    var appearance = "dark"
    var layout: String? = null
    var sessionWrites = 0

    override fun readSession(): Session? = stored
    override fun writeSession(session: Session) {
        if (stored?.user?.id != session.user.id) { bookings = null; occurrences = emptyList() }
        stored = session
        sessionWrites++
    }
    override fun clearSession() { stored = null; bookings = null; occurrences = emptyList() }

    /** Chiamato a ogni lettura dei salvati da ospite: una prova ci ferma un thread nel mezzo della pulizia dopo un 401. */
    var onGuestSavedRead: (() -> Unit)? = null

    override fun guestSavedIds(): Set<Long> { onGuestSavedRead?.invoke(); return guestWishlist }
    override fun setGuestSaved(ids: Set<Long>) { guestWishlist = ids }
    override fun cachedOccurrences(): List<Occurrence> = occurrences
    override fun cacheOccurrences(items: List<Occurrence>) { occurrences = items.take(60) }
    override fun writeBookings(entry: StoredBookings) { bookings = entry }
    override fun readBookings(userId: Long): StoredBookings? = bookings?.takeIf { it.userId == userId }
    override fun privacyConsent(): Boolean? = consent
    override fun setPrivacyConsent(accepted: Boolean) { consent = accepted }
    override fun readMagicVerifier(): String? = verifier
    override fun writeMagicVerifier(value: String) { verifier = value }
    override fun clearMagicVerifier() { verifier = null }
    override fun guestAppearance(): String = appearance
    override fun setGuestAppearance(value: String) { appearance = value }
    override fun cardLayout(): String? = layout
    override fun setCardLayout(value: String) { layout = value }
}

/** Il testo di una risorsa come lo vede una prova: `MainViewModel` chiede l'id, qui torna l'id stesso. */
internal fun resource(id: Int, vararg args: Any): String = "risorsa:$id" + if (args.isEmpty()) "" else args.joinToString(",", "(", ")")

/**
 * L'app in piccolo, con gli stessi pezzi di `AppContainer`: una memoria, un
 * client, chi tiene la sessione, il segnale del 401, le bozze, il repository.
 * `network` è il dispatcher su cui gira la rete (nell'app `Dispatchers.IO`).
 */
internal class FakePhone(network: CoroutineDispatcher, signedIn: Session? = null, guestSaved: Set<Long> = emptySet()) {
    val server = FakeServer()
    val storage = MemoryStorage(signedIn).apply { guestWishlist = guestSaved }
    val expiry = SessionExpiry()
    val api = ApiClient("installazione-di-prova", server.client, network, expiry)
    val sessions = SessionKeeper(storage)
    val drafts = ApplicationDrafts(ApplicationDraftsTest.MemoryVault(), ApplicationDraftsTest.MemoryFiles(), owner = { sessions.session.value?.user?.id })
    val repository = AppRepository(storage, api, sessions, drafts, expiry, "Telefono di prova")

    fun viewModel() = MainViewModel(repository, drafts, AppTexts { id, args -> resource(id, *args) })
}

internal fun user(id: Long, email: String, appearance: String = "dark") = User(id = id, email = email, appearance = appearance)
internal fun userJson(id: Long, email: String, appearance: String = "dark") = """{"id":$id,"email":"$email","appearance":"$appearance"}"""
internal fun authJson(token: String, id: Long, email: String) = """{"token":"$token","user":${userJson(id, email)}}"""

internal fun occurrenceJson(id: Long, title: String = "Evento $id", startsAt: String = "2026-12-10T21:00:00+01:00") =
    """{"occurrence_id":$id,"event_id":${id + 1000},"event_slug":"evento-$id","starts_at":"$startsAt","title":"$title"}"""

internal fun occurrencesJson(vararg ids: Long) = ids.joinToString(",", "[", "]") { occurrenceJson(it) }

internal fun bookingJson(id: Long, occurrenceId: Long, title: String, status: String = "confirmed") =
    """{"id":$id,"occurrence_id":$occurrenceId,"title":"$title","status":"$status","tickets":[{"id":${id * 10},"attendee_name":"Marta Rossi","status":"valid","qr_payload":"codice-$id"}]}"""
