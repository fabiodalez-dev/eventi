package it.fabiodalez.incitta.data

import it.fabiodalez.incitta.BuildConfig
import it.fabiodalez.incitta.data.management.DownloadedFile
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private val sharedHttpClient = OkHttpClient.Builder().build()

internal class ApiClient(
    @PublishedApi internal val installationId: String,
    @PublishedApi internal val client: OkHttpClient = sharedHttpClient,
    /* Dove gira la rete: `Dispatchers.IO` nell'app, il dispatcher del test nelle prove, così nessuna risposta arriva dopo la fine della prova. */
    @PublishedApi internal val io: CoroutineDispatcher = Dispatchers.IO,
) {
    @PublishedApi internal val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
    }

    suspend inline fun <reified T> get(path: String, token: String? = null): T =
        execute(path, "GET", null, token)

    suspend fun sponsorshipMetric(banner: SponsoredBanner, click: Boolean, page: String) = withContext(io) {
        if (!banner.validAt()) return@withContext
        client.newCall(sponsorshipMetricRequest(banner, click, page)).execute().use { /* A metric returns 204, not a JSON envelope. */ }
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
        return Request.Builder()
            .url(BuildConfig.API_BASE_URL + "reports/sponsorships/${banner.id}/metrics/$metric")
            .header("Accept", "application/json")
            .header("X-Installation-ID", installationId)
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

    @PublishedApi internal fun request(path: String, method: String, body: String?, token: String?, idempotent: Boolean): Request =
        Request.Builder()
            .url(BuildConfig.API_BASE_URL + path.removePrefix("/"))
            .header("Accept", "application/json")
            .header("Accept-Language", "it")
            .header("X-Installation-ID", installationId)
            .header("User-Agent", "inCitta-Android/${BuildConfig.VERSION_NAME}")
            .apply {
                if (token != null) header("Authorization", "Bearer $token")
                if (idempotent) header("Idempotency-Key", UUID.randomUUID().toString())
            }
            .method(
                method,
                when {
                    body != null -> body.toRequestBody(JSON_MEDIA)
                    method == "GET" -> null
                    else -> ByteArray(0).toRequestBody(JSON_MEDIA)
                },
            )
            .build()

    /** Esegue la richiesta e restituisce il corpo; una risposta non riuscita diventa `ApiException`. */
    @PublishedApi internal fun call(request: Request): String {
        val response = try {
            client.newCall(request).execute()
        } catch (error: IOException) {
            throw IOException("Connessione non disponibile. Riprova tra poco.", error)
        }
        return response.use {
            val payload = it.body.string()
            if (!it.isSuccessful) {
                val problem = try {
                    json.decodeFromString<ApiErrorEnvelope>(payload).error
                } catch (_: SerializationException) {
                    null
                }
                throw ApiException(it.code, problem)
            }
            payload
        }
    }

    /**
     * Una richiesta che risponde senza corpo (204, o un 201 di cui non serve
     * il contenuto): gli errori passano dalla stessa lettura di `execute`, ma
     * un corpo vuoto non viene mai dato in pasto al parser JSON.
     */
    suspend fun send(path: String, method: String, token: String?, body: String? = null) = withContext(io) {
        val request = Request.Builder()
            .url(BuildConfig.API_BASE_URL + path.removePrefix("/"))
            .header("Accept", "application/json")
            .header("Accept-Language", "it")
            .header("X-Installation-ID", installationId)
            .header("User-Agent", "inCitta-Android/${BuildConfig.VERSION_NAME}")
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .method(method, (body ?: "{}").toRequestBody(JSON_MEDIA))
            .build()
        val response = try {
            client.newCall(request).execute()
        } catch (error: IOException) {
            throw IOException("Connessione non disponibile. Riprova tra poco.", error)
        }
        response.use {
            if (!it.isSuccessful) {
                val problem = try {
                    json.decodeFromString<ApiErrorEnvelope>(it.body.string()).error
                } catch (_: SerializationException) {
                    null
                }
                throw ApiException(it.code, problem)
            }
        }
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
        val payload = call(uploadRequest(path, token, fieldName, bytes, mime, fileName, extra, idempotencyKey))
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
        return Request.Builder()
            .url(BuildConfig.API_BASE_URL + path.removePrefix("/"))
            .header("Accept", "application/json")
            .header("Accept-Language", "it")
            .header("X-Installation-ID", installationId)
            .header("User-Agent", "inCitta-Android/${BuildConfig.VERSION_NAME}")
            .header("Authorization", "Bearer $token")
            .apply { if (idempotencyKey != null) header("Idempotency-Key", idempotencyKey) }
            .post(multipart.build())
            .build()
    }

    /**
     * Scarica un file prodotto dal server (il CSV dei partecipanti, la lista
     * d'ingresso in PDF) dentro `target`, a pezzi e senza tenerlo in memoria.
     * Gli errori passano dalla stessa lettura di `execute`; se il download si
     * interrompe il file a metà si cancella.
     */
    suspend fun download(path: String, token: String, target: java.io.File): DownloadedFile = withContext(io) {
        val response = try {
            client.newCall(request(path, "GET", null, token, false)).execute()
        } catch (error: IOException) {
            throw IOException("Connessione non disponibile. Riprova tra poco.", error)
        }
        response.use {
            if (!it.isSuccessful) {
                val problem = try {
                    json.decodeFromString<ApiErrorEnvelope>(it.body.string()).error
                } catch (_: SerializationException) {
                    null
                }
                throw ApiException(it.code, problem)
            }
            val mime = it.body.contentType()?.let { type -> "${type.type}/${type.subtype}" } ?: "application/octet-stream"
            target.parentFile?.mkdirs()
            try {
                it.body.byteStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            } catch (error: IOException) {
                target.delete()
                throw IOException("Connessione non disponibile. Riprova tra poco.", error)
            }
            DownloadedFile(target, mime)
        }
    }

    companion object {
        @PublishedApi internal val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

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
