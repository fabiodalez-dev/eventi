package it.fabiodalez.incitta.data

import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import kotlinx.serialization.serializer
import java.security.MessageDigest
import java.util.UUID

/** Retry identity contains only a fingerprint, never chat text or credentials. */
@kotlinx.serialization.Serializable
internal data class CarpoolPending(val fingerprint: String, val key: String, val session: String) {
    fun matches(path: String, body: JsonObject, token: String): Boolean =
        fingerprint == digest(path + "\n" + body.toString()) && session == digest(token)
    companion object {
        fun create(path: String, body: JsonObject, token: String) = CarpoolPending(digest(path + "\n" + body.toString()), UUID.randomUUID().toString(), digest(token))
        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Dove restano le chiavi delle azioni non ancora confermate dal server:
 * nell'app è `LocalStore` (cifrato), nei test una lista. Una stessa azione
 * (stesso percorso, stesso corpo, stessa sessione) riparte con la stessa
 * `request_key`, così un invio ripetuto dopo un errore di rete, o un doppio
 * tocco, sul server conta una volta sola.
 */
internal interface CarpoolPendings {
    fun readCarpoolPendings(): List<CarpoolPending>
    fun writeCarpoolPending(command: CarpoolPending)
    fun removeCarpoolPending(key: String)
}

internal class CarpoolApi(private val api: ApiClient, private val token: String, private val store: CarpoolPendings) {
    val json: Json get() = api.json

    /** La risposta grezza di una lettura: resta per chi guarda un campo solo; le schermate usano [page]. */
    suspend fun get(path: String): JsonObject = api.get("carpool/$path", token)

    /** Una pagina dei passaggi (`{"data": {...}}`) nel suo modello. */
    suspend fun <T> page(path: String, type: DeserializationStrategy<T>): T = decode(get(path)["data"] ?: JsonObject(emptyMap()), type)
    suspend inline fun <reified T> page(path: String): T = page(path, serializer<T>())

    /** `GET carpool/summary`: il numero sulla campanella. */
    suspend fun summary(): CarpoolSummary = page("summary")

    suspend fun change(path: String, body: JsonObject = buildJsonObject {}): CarpoolChange {
        val pending = store.readCarpoolPendings().firstOrNull { it.matches(path, body, token) } ?: CarpoolPending.create(path, body, token).also(store::writeCarpoolPending)
        val request = buildJsonObject { body.forEach { (k, v) -> put(k, v) }; put("request_key", pending.key) }
        val response: JsonObject = api.execute("carpool/$path", "POST", request.toString(), token)
        store.removeCarpoolPending(pending.key)
        return decode(response["data"] ?: JsonObject(emptyMap()), CarpoolChange.serializer())
    }

    /** Un'azione con il suo corpo tipizzato; i campi `null` non partono, come vuole il server per quelli facoltativi. */
    suspend inline fun <reified B> send(path: String, body: B): CarpoolChange = change(path, json.encodeToJsonElement(body).jsonObject)

    suspend fun preferences(chat: Long, body: RideChatPreferencesBody) {
        api.execute<JsonObject>("carpool/chats/$chat/preferences", "POST", json.encodeToString(RideChatPreferencesBody.serializer(), body), token)
    }

    suspend fun notifications(cursor: String? = null): CommunityNotices =
        api.get("me/notifications?limit=30" + (cursor?.let { "&cursor=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""), token)
    suspend fun readNotification(id: String) { api.execute<JsonObject>("me/notifications/$id/read", "PATCH", "{}", token) }
    suspend fun readNotifications(through: Long) { api.post<JsonObject, JsonObject>("me/notifications/read-all", buildJsonObject { put("through", through) }, token) }

    private suspend fun <T> decode(element: JsonElement, type: DeserializationStrategy<T>): T = withContext(api.io) {
        try { json.decodeFromJsonElement(type, element) } catch (error: SerializationException) { throw ApiPayloadException(error) }
    }
}
