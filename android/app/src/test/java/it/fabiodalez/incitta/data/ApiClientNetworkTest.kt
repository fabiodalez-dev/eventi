package it.fabiodalez.incitta.data

import it.fabiodalez.incitta.BuildConfig
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/*
 * La rete dell'app con un server finto: le intestazioni di ogni tipo di
 * richiesta, i tempi massimi, e la chiamata HTTP che si annulla con la
 * coroutine. `ApiClient` gira sul dispatcher del test: ogni chiamata finisce
 * prima di tornare, senza attese.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ApiClientNetworkTest {
    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = UnconfinedTestDispatcher()
    private val seen = mutableListOf<Request>()

    private fun answer(chain: Interceptor.Chain, status: Int = 200, payload: String = """{"data":{}}"""): Response =
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("")
            .body(payload.toResponseBody("application/json".toMediaType())).build()

    private fun api(base: OkHttpClient.Builder = OkHttpClient.Builder(), respond: (Interceptor.Chain) -> Response = { answer(it) }) =
        ApiClient("installazione-0001", base.addInterceptor { chain -> seen += chain.request(); respond(chain) }.build(), dispatcher)

    private fun Request.allHeaders(): Map<String, String?> = headers.names().associateWith { header(it) }

    private val common = mapOf(
        "Accept" to "application/json",
        "Accept-Language" to "it",
        "X-Installation-ID" to "installazione-0001",
        "User-Agent" to "inCitta-Android/${BuildConfig.VERSION_NAME}",
    )
    private val signedIn = common + ("Authorization" to "Bearer gettone")

    @Test fun everyKindOfRequestCarriesTheHeadersItAlwaysDid() = runTest(dispatcher) {
        val api = api()

        api.get<ApiEnvelope<Map<String, String>>>("events")
        assertEquals("da ospite", common, seen.last().allHeaders())

        api.get<ApiEnvelope<Map<String, String>>>("me", "gettone")
        assertEquals("lettura", signedIn, seen.last().allHeaders())

        api.post<ApiEnvelope<Map<String, String>>, Map<String, String>>("me/saved", emptyMap(), "gettone", idempotent = true)
        val key = seen.last().header("Idempotency-Key")
        assertEquals("scrittura con chiave", 36, key?.length)
        assertEquals(signedIn + ("Idempotency-Key" to key), seen.last().allHeaders())

        api.post<ApiEnvelope<Map<String, String>>, Map<String, String>>("auth/login", emptyMap())
        assertEquals("scrittura da ospite", common, seen.last().allHeaders())

        api.delete<ApiEnvelope<Map<String, String>>>("me/saved/4", "gettone")
        assertEquals("cancellazione", signedIn, seen.last().allHeaders())

        api.send("me/hidden-venues/4", "POST", "gettone")
        assertEquals("senza corpo di risposta", signedIn, seen.last().allHeaders())
        api.send("push", "POST", null)
        assertEquals("senza corpo, da ospite", common, seen.last().allHeaders())

        api.upload("community/profile", "gettone", "avatar", byteArrayOf(1, 2, 3), "image/png", idempotencyKey = "chiave-dell-invio")
        assertEquals("caricamento", signedIn + ("Idempotency-Key" to "chiave-dell-invio"), seen.last().allHeaders())
        api.upload("community/profile", "gettone", "avatar", byteArrayOf(1, 2, 3), "image/png")
        assertEquals("caricamento senza chiave", signedIn, seen.last().allHeaders())

        api.download("management/dates/4/attendees.csv", "gettone", File(folder.root, "partecipanti.csv"))
        assertEquals("download", signedIn, seen.last().allHeaders())
    }

    @Test fun theBannerMetricKeepsItsOwnShortSetOfHeaders() = runTest(dispatcher) {
        val api = api { answer(it, 204, "") }
        val banner = SponsoredBanner(1, "concerto", "Concerto", "Oggi · 21:00", "Teatro", advertiser = "Teatro", expiresAt = "2999-01-01T00:00:00+00:00", metricToken = "giornaliero")

        api.sponsorshipMetric(banner, click = false, page = "home")
        assertEquals(mapOf("Accept" to "application/json", "X-Installation-ID" to "installazione-0001", "X-Metric-Token" to "giornaliero"), seen.last().allHeaders())

        api.sponsorshipMetric(banner.copy(impressionToken = "usa-e-getta"), click = true, page = "home")
        assertEquals(
            mapOf("Accept" to "application/json", "X-Installation-ID" to "installazione-0001", "X-Metric-Token" to "giornaliero", "X-Impression-Token" to "usa-e-getta"),
            seen.last().allHeaders(),
        )
    }

    @Test fun callsHaveAnOverallLimitAndFilesGetMoreTime() = runTest(dispatcher) {
        data class Limits(val connect: Int, val read: Int, val write: Int, val callSeconds: Long)
        val limits = mutableListOf<Limits>()
        /* Il server finto sta sopra il client dell'app, così la prova misura i tempi veri. */
        val api = api(ApiClient("x").client.newBuilder()) { chain ->
            limits += Limits(chain.connectTimeoutMillis(), chain.readTimeoutMillis(), chain.writeTimeoutMillis(), TimeUnit.NANOSECONDS.toSeconds(chain.call().timeout().timeoutNanos()))
            answer(chain)
        }

        api.get<ApiEnvelope<Map<String, String>>>("events")
        assertEquals(Limits(10_000, 20_000, 20_000, 30), limits.last())
        api.send("me/hidden-venues/4", "POST", "gettone")
        assertEquals(Limits(10_000, 20_000, 20_000, 30), limits.last())

        api.upload("community/profile", "gettone", "avatar", byteArrayOf(1), "image/png")
        assertEquals(Limits(10_000, 60_000, 60_000, 180), limits.last())
        api.download("management/dates/4/attendees.csv", "gettone", File(folder.root, "partecipanti.csv"))
        assertEquals(Limits(10_000, 60_000, 60_000, 180), limits.last())
    }

    @Test fun anOverallTimeoutReadsAsAServerThatDidNotAnswer() = runTest(dispatcher) {
        /* `callTimeout` scaduto: OkHttp lancia `InterruptedIOException("timeout")`, non `SocketTimeoutException`. */
        val api = api { throw java.io.InterruptedIOException("timeout") }
        val error = runCatching { api.get<ApiEnvelope<Map<String, String>>>("events") }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals("Il server non ha risposto in tempo. Riprova.", requestFailureMessage(error!!))
    }

    @Test fun cancellingTheCoroutineCancelsTheHttpCall() = runTest(dispatcher) {
        val screen = CoroutineScope(dispatcher + Job())
        var cancelledOnTheWire: Boolean? = null
        val api = api { chain ->
            /* La richiesta è partita e il server non ha ancora risposto: la schermata si chiude adesso. */
            screen.cancel()
            cancelledOnTheWire = chain.call().isCanceled()
            /* Come fa OkHttp con una chiamata annullata: nessuna risposta, un errore di rete. */
            if (chain.call().isCanceled()) throw IOException("Canceled")
            answer(chain)
        }
        var delivered = false
        val search = screen.launch(start = CoroutineStart.UNDISPATCHED) {
            api.get<ApiEnvelope<Map<String, String>>>("events?q=jazz")
            delivered = true
        }

        assertEquals(1, seen.size)
        assertEquals("annullare la coroutine deve annullare anche la chiamata HTTP", true, cancelledOnTheWire)
        assertTrue(search.isCancelled)
        assertFalse(delivered)
    }

    @Test fun aRequestCancelledBeforeItStartsNeverReachesTheServer() = runTest(dispatcher) {
        val screen = CoroutineScope(dispatcher + Job())
        val api = api()
        val search = screen.launch(start = CoroutineStart.LAZY) { api.get<ApiEnvelope<Map<String, String>>>("events?q=jazz") }
        search.cancel()
        search.join()
        assertTrue(seen.isEmpty())
    }

    @Test fun aDownloadCancelledHalfwayIsCancelledOnTheWireAndLeavesNoFile() = runTest(dispatcher) {
        val screen = CoroutineScope(dispatcher + Job())
        var cancelledOnTheWire: Boolean? = null
        val api = api { chain ->
            val half = object : ForwardingSource(Buffer().writeUtf8("la prima metà del file")) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val count = super.read(sink, byteCount)
                    if (count == -1L) {
                        /* La prima metà è arrivata: la schermata si chiude mentre il resto è in viaggio. */
                        screen.cancel()
                        cancelledOnTheWire = chain.call().isCanceled()
                        if (chain.call().isCanceled()) throw IOException("Canceled")
                    }
                    return count
                }
            }.buffer()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("").body(object : ResponseBody() {
                override fun contentType(): MediaType = "application/pdf".toMediaType()
                override fun contentLength(): Long = -1
                override fun source(): BufferedSource = half
            }).build()
        }
        val target = File(folder.root, "locandina.pdf")
        val download = screen.launch(start = CoroutineStart.UNDISPATCHED) { api.download("management/dates/4/poster.pdf", "gettone", target) }

        assertEquals(true, cancelledOnTheWire)
        assertTrue(download.isCancelled)
        assertFalse("il file a metà non resta sul telefono", target.exists())
    }
}
