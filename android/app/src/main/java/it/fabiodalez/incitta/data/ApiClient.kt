package it.fabiodalez.incitta.data

import it.fabiodalez.incitta.BuildConfig
import it.fabiodalez.incitta.data.management.DownloadedFile
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/*
 * I tempi massimi della rete, pensati per un telefono in movimento.
 * - Connessione: dieci secondi, poi è meglio dire «riprova» che restare appesi.
 * - Lettura e scrittura: venti secondi di silenzio fra un pezzo e l'altro.
 * - `callTimeout`: il tetto su tutta la chiamata, dal DNS all'ultimo byte del
 *   corpo. Senza, una risposta che arriva a gocce non finisce mai e la
 *   schermata resta in «caricamento».
 * Caricamenti (locandine, foto, CSV) e download (esportazioni, PDF, zip delle
 * grafiche) spostano più dati su una rete che in salita è lenta: per loro un
 * minuto di silenzio e tre minuti in tutto, sullo stesso client (stesse
 * connessioni, stessi interceptor) derivato con `newBuilder()`.
 */
private const val CONNECT_TIMEOUT_SECONDS = 10L
private const val TRANSFER_TIMEOUT_SECONDS = 20L
private const val CALL_TIMEOUT_SECONDS = 30L
private const val FILE_TRANSFER_TIMEOUT_SECONDS = 60L
private const val FILE_CALL_TIMEOUT_SECONDS = 180L

private val sharedHttpClient = OkHttpClient.Builder()
    .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .readTimeout(TRANSFER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .writeTimeout(TRANSFER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .build()

private fun OkHttpClient.forFiles(): OkHttpClient = newBuilder()
    .readTimeout(FILE_TRANSFER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .writeTimeout(FILE_TRANSFER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .callTimeout(FILE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .build()

private val sharedFileClient by lazy { sharedHttpClient.forFiles() }

internal class ApiClient(
    @PublishedApi internal val installationId: String,
    @PublishedApi internal val client: OkHttpClient = sharedHttpClient,
    /* Dove gira la rete: `Dispatchers.IO` nell'app, il dispatcher del test nelle prove, così nessuna risposta arriva dopo la fine della prova. */
    @PublishedApi internal val io: CoroutineDispatcher = Dispatchers.IO,
    /* A chi si dice che il server ha rifiutato un token (401): nell'app è il segnale comune che `AppRepository` ascolta, qualunque schermata abbia creato questo client. */
    private val expiry: SessionExpiry = SessionExpiry.shared,
) {
    @PublishedApi internal val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
    }

    /* Il client dei file: quello comune per l'app, uno derivato da quello del test nelle prove (che così conserva il suo server finto). */
    private val fileClient: OkHttpClient by lazy { if (client === sharedHttpClient) sharedFileClient else client.forFiles() }

    suspend inline fun <reified T> get(path: String, token: String? = null): T =
        execute(path, "GET", null, token)

    suspend fun sponsorshipMetric(banner: SponsoredBanner, click: Boolean, page: String) {
        if (!banner.validAt()) return
        exchange(sponsorshipMetricRequest(banner, click, page)) { /* A metric returns 204, not a JSON envelope. */ }
    }

    /**
     * La richiesta di una misura del banner. Porta sempre il gettone
     * giornaliero (`X-Metric-Token`), che ogni versione del server accetta, e
     * in più quello usa e getta (`X-Impression-Token`) quando il server l'ha
     * mandato: il server conta una volta per gettone, e un clic arrivato prima
     * della sua visualizzazione registra tutte e due.
     */
    internal fun sponsorshipMetricRequest(banner: SponsoredBanner, click: Boolean, page: String, clickId: String = UUID.randomUUID().toString()): Request {
        val metric = if (click) "clicks" else "impressions"
        return newRequest("reports/sponsorships/${banner.id}/metrics/$metric", token = null, described = false)
            .header("X-Metric-Token", banner.metricToken)
            .apply { banner.impressionToken?.takeIf { it.isNotBlank() }?.let { header("X-Impression-Token", it) } }
            .post(json.encodeToString(buildMap {
                put("placement", "banner")
                put("page", page)
                if (click) put("click_id", clickId)
            }).toRequestBody(JSON_MEDIA)).build()
    }

    suspend inline fun <reified T, reified B> post(
        path: String,
        body: B,
        token: String? = null,
        idempotent: Boolean = false,
    ): T = execute(path, "POST", json.encodeToString(body), token, idempotent)

    suspend inline fun <reified T> delete(path: String, token: String): T =
        execute(path, "DELETE", "{}", token)

    suspend inline fun <reified T, reified B> delete(path: String, body: B, token: String): T =
        execute(path, "DELETE", json.encodeToString(body), token)

    suspend inline fun <reified T> execute(
        path: String,
        method: String,
        body: String?,
        token: String?,
        idempotent: Boolean = false,
    ): T = withContext(io) {
        val payload = call(request(path, method, body, token, idempotent))
        try {
            json.decodeFromString<T>(payload)
        } catch (error: SerializationException) {
            throw ApiPayloadException(error)
        }
    }

    /**
     * L'unico punto in cui nascono le intestazioni di una richiesta all'API:
     * prima erano scritte in quattro copie. Ogni richiesta dice che vuole
     * JSON e da quale installazione parte; lingua e nome dell'app le portano
     * tutte tranne la misura di un banner (`described = false`), che è sempre
     * partita senza e resta così; il token c'è solo per chi è collegato.
     */
    private fun newRequest(path: String, token: String?, described: Boolean = true): Request.Builder =
        Request.Builder()
            .url(BuildConfig.API_BASE_URL + path.removePrefix("/"))
            .header("Accept", "application/json")
            .apply { if (described) header("Accept-Language", "it") }
            .header("X-Installation-ID", installationId)
            .apply {
                if (described) header("User-Agent", "inCitta-Android/${BuildConfig.VERSION_NAME}")
                if (token != null) header(AUTHORIZATION, BEARER + token)
            }

    @PublishedApi internal fun request(path: String, method: String, body: String?, token: String?, idempotent: Boolean): Request =
        newRequest(path, token)
            .apply { if (idempotent) header("Idempotency-Key", UUID.randomUUID().toString()) }
            .method(
                method,
                when {
                    body != null -> body.toRequestBody(JSON_MEDIA)
                    method == "GET" -> null
                    else -> ByteArray(0).toRequestBody(JSON_MEDIA)
                },
            )
            .build()

    /**
     * Manda la richiesta e passa la risposta a `read`. Ogni chiamata dell'app
     * passa da qui, e qui stanno le tre cose che valgono per tutte.
     *
     * - Gira su `io`, e ci resta finché la risposta non è letta.
     * - Se la coroutine viene annullata (la schermata si chiude, il filtro
     *   cambia mentre la ricerca di prima è ancora in viaggio) la chiamata
     *   HTTP si annulla con lei: `execute()` è bloccante e da solo non se ne
     *   accorgerebbe, continuando a occupare il server e la connessione per
     *   una risposta che nessuno aspetta più. La continuazione si registra
     *   prima di partire e chiama `Call.cancel()` dal thread che annulla;
     *   la richiesta gira sul thread di `io`, così con il dispatcher di un
     *   test finisce prima di tornare, senza attese.
     * - Un 401 a una richiesta partita con un token viene segnalato, vedi
     *   [SessionExpiry].
     */
    private suspend fun <T> exchange(request: Request, client: OkHttpClient = this.client, read: (Response) -> T): T = withContext(io) {
        val call = client.newCall(request)
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            continuation.resumeWith(runCatching {
                val response = try {
                    call.execute()
                } catch (error: IOException) {
                    throw IOException("Connessione non disponibile. Riprova tra poco.", error)
                }
                response.use(read)
            })
        }
    }

    /**
     * Una risposta non riuscita diventa `ApiException`, con il motivo scritto
     * dal server quando c'è. Il 401 di una richiesta con il token chiude la
     * sessione di quel token, da qualunque schermata sia partita: prima lo
     * facevano solo i salvati e la rilettura del profilo. Un accesso con la
     * password sbagliata è anche lui un 401, ma parte senza token e non
     * riguarda nessuna sessione.
     */
    private fun rejected(response: Response): ApiException {
        val problem = try {
            json.decodeFromString<ApiErrorEnvelope>(response.body.string()).error
        } catch (_: SerializationException) {
            null
        }
        if (response.code == 401 && problem?.code != INVALID_CREDENTIALS) {
            response.request.header(AUTHORIZATION)?.takeIf { it.startsWith(BEARER) }?.let { expiry.report(it.removePrefix(BEARER)) }
        }
        return ApiException(response.code, problem)
    }

    /** Esegue la richiesta e restituisce il corpo; una risposta non riuscita diventa `ApiException`. */
    @PublishedApi internal suspend fun call(request: Request, files: Boolean = false): String =
        exchange(request, if (files) fileClient else client) { response ->
            if (!response.isSuccessful) throw rejected(response)
            response.body.string()
        }

    /**
     * Una richiesta che risponde senza corpo (204, o un 201 di cui non serve
     * il contenuto): gli errori passano dalla stessa lettura di `execute`, ma
     * un corpo vuoto non viene mai dato in pasto al parser JSON.
     */
    suspend fun send(path: String, method: String, token: String?, body: String? = null) {
        val request = newRequest(path, token).method(method, (body ?: "{}").toRequestBody(JSON_MEDIA)).build()
        exchange(request) { response -> if (!response.isSuccessful) throw rejected(response) }
    }

    /**
     * Un caricamento multipart: un file nel campo `fieldName` più i campi di
     * testo di `extra`, con le stesse intestazioni e la stessa lettura degli
     * errori di `execute`. Risponde con il JSON del server, o con un oggetto
     * vuoto se il server non manda corpo. Lo usano il profilo della community
     * (`avatar`) e le immagini della gestione (`image`).
     */
    suspend fun upload(
        path: String,
        token: String,
        fieldName: String,
        bytes: ByteArray,
        mime: String,
        fileName: String = uploadFileName(fieldName, mime),
        extra: List<Pair<String, String>> = emptyList(),
        idempotencyKey: String? = null,
    ): kotlinx.serialization.json.JsonObject = withContext(io) {
        val payload = call(uploadRequest(path, token, fieldName, bytes, mime, fileName, extra, idempotencyKey), files = true)
        if (payload.isBlank()) return@withContext kotlinx.serialization.json.JsonObject(emptyMap())
        try {
            json.decodeFromString<kotlinx.serialization.json.JsonObject>(payload)
        } catch (error: SerializationException) {
            throw ApiPayloadException(error)
        }
    }

    internal fun uploadRequest(
        path: String,
        token: String,
        fieldName: String,
        bytes: ByteArray,
        mime: String,
        fileName: String,
        extra: List<Pair<String, String>>,
        idempotencyKey: String? = null,
    ): Request {
        val multipart = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
        extra.forEach { (key, value) -> multipart.addFormDataPart(key, value) }
        multipart.addFormDataPart(fieldName, fileName, bytes.toRequestBody(mime.toMediaType()))
        return newRequest(path, token)
            .apply { if (idempotencyKey != null) header("Idempotency-Key", idempotencyKey) }
            .post(multipart.build())
            .build()
    }

    /**
     * Scarica un file prodotto dal server (il CSV dei partecipanti, la lista
     * d'ingresso in PDF) dentro `target`, a pezzi e senza tenerlo in memoria.
     * Gli errori passano dalla stessa lettura di `execute`; se il download si
     * interrompe (anche perché la schermata si è chiusa) il file a metà si
     * cancella.
     */
    suspend fun download(path: String, token: String, target: java.io.File): DownloadedFile =
        exchange(request(path, "GET", null, token, false), fileClient) { response ->
            if (!response.isSuccessful) throw rejected(response)
            val mime = response.body.contentType()?.let { type -> "${type.type}/${type.subtype}" } ?: "application/octet-stream"
            target.parentFile?.mkdirs()
            try {
                response.body.byteStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            } catch (error: IOException) {
                target.delete()
                throw IOException("Connessione non disponibile. Riprova tra poco.", error)
            }
            DownloadedFile(target, mime)
        }

    companion object {
        @PublishedApi internal val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val AUTHORIZATION = "Authorization"
        private const val BEARER = "Bearer "
        /* Il codice del server per email o password sbagliate: un 401 che non parla di una sessione. */
        private const val INVALID_CREDENTIALS = "INVALID_CREDENTIALS"

        /** Il nome del file nel multipart: conta solo l'estensione, che il server confronta col tipo vero. */
        internal fun uploadFileName(fieldName: String, mime: String): String =
            fieldName + "." + when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
    }
}

@kotlinx.serialization.Serializable
data class LoginBody(
    val email: String,
    val password: String,
    @kotlinx.serialization.SerialName("device_name") val deviceName: String,
    /* Serve solo se l'account non è ancora confermato: il collegamento che il server rimanda si scambia con il verificatore di questa installazione (D64). */
    @kotlinx.serialization.SerialName("code_challenge") val codeChallenge: String? = null,
)

@kotlinx.serialization.Serializable
data class RegisterBody(
    val name: String? = null,
    val email: String,
    val password: String,
    @kotlinx.serialization.SerialName("password_confirmation") val passwordConfirmation: String,
    @kotlinx.serialization.SerialName("device_name") val deviceName: String,
    @kotlinx.serialization.SerialName("first_name") val firstName: String? = null,
    @kotlinx.serialization.SerialName("last_name") val lastName: String? = null,
    /* La sfida PKCE: il collegamento che arriva per posta si scambia solo con il verificatore di questa installazione (D64). */
    @kotlinx.serialization.SerialName("code_challenge") val codeChallenge: String? = null,
)

@kotlinx.serialization.Serializable
data class SaveBody(@kotlinx.serialization.SerialName("occurrence_id") val occurrenceId: Long)

@kotlinx.serialization.Serializable
data class MergeBody(@kotlinx.serialization.SerialName("occurrence_ids") val occurrenceIds: List<Long>)

@kotlinx.serialization.Serializable
data class MagicLinkBody(val email: String, @kotlinx.serialization.SerialName("code_challenge") val codeChallenge: String)

@kotlinx.serialization.Serializable
data class MagicExchangeBody(val token: String, @kotlinx.serialization.SerialName("code_verifier") val codeVerifier: String, @kotlinx.serialization.SerialName("device_name") val deviceName: String)

@kotlinx.serialization.Serializable
data class DeleteAccountBody(val confirmation: String, val password: String)
