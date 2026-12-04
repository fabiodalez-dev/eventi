package it.fabiodalez.incitta.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import coil3.network.httpHeaders
import kotlinx.coroutines.withContext
import androidx.core.net.toUri

/** La foto scelta per il profilo, già letta: i byte e il tipo dichiarato dal telefono. */
internal class AvatarPhoto(val bytes: ByteArray, val mime: String)

/**
 * Chi legge la foto scelta dall'indirizzo che il telefono ha dato alla
 * schermata. Nell'app è [PhoneAvatars], che passa dal `ContentResolver`;
 * nei test una funzione. Una foto illeggibile o troppo grande è un
 * [CommunityInputException] con il testo per la persona.
 */
internal fun interface AvatarSource { fun read(uri: String): AvatarPhoto }

internal class PhoneAvatars(private val context: android.content.Context) : AvatarSource {
    override fun read(uri: String): AvatarPhoto {
        val photoError = context.getString(it.fabiodalez.incitta.R.string.community_photo_error)
        val avatar = uri.toUri()
        // An unreadable or oversized photo is the user's choice to fix, not a network failure.
        val bytes = try { context.contentResolver.openInputStream(avatar)?.use { it.readAvatarBytes() } }
            catch (_: java.io.IOException) { null } catch (_: SecurityException) { null }
            ?: throw CommunityInputException(photoError)
        if (bytes.size > 2 * 1024 * 1024) throw CommunityInputException(photoError)
        return AvatarPhoto(bytes, context.contentResolver.getType(avatar) ?: "application/octet-stream")
    }
}

/** L'immagine di un profilo: quelle servite dall'API vogliono il token e non si tengono in cache. */
internal fun communityAvatarRequest(context: android.content.Context, url: String, token: String?): coil3.request.ImageRequest {
    val headers = coil3.network.NetworkHeaders.Builder()
    if (token != null && url.startsWith(it.fabiodalez.incitta.BuildConfig.API_BASE_URL + "community/avatar/")) headers.set("Authorization", "Bearer $token")
    return coil3.request.ImageRequest.Builder(context).data(url).httpHeaders(headers.build())
        .memoryCachePolicy(coil3.request.CachePolicy.DISABLED).diskCachePolicy(coil3.request.CachePolicy.DISABLED).build()
}

/** L'indirizzo pubblico di un locale abituale: il guscio lo apre nella scheda nativa del locale. */
internal fun communityVenueUrl(slug: String, apiBaseUrl: String = it.fabiodalez.incitta.BuildConfig.API_BASE_URL): String? =
    slug.takeIf { it.isNotBlank() }?.let { apiBaseUrl.substringBefore("/api/") + "/locali/" + it }

/**
 * Community requests share the ordinary bearer session; no provider keys enter the app.
 *
 * Le letture e le azioni delle schermate hanno ciascuna il suo metodo con
 * il suo modello; `get` e `change` restano per chi guarda una risposta
 * grezza. La community non ha una chiave di idempotenza sul server: che un
 * doppio tocco non parta due volte lo garantisce chi chiama (i ViewModel).
 */
internal class CommunityApi(private val api: ApiClient, val token: String?, private val avatars: AvatarSource = AvatarSource { throw CommunityInputException("") }) {
    val json get() = api.json
    private fun signed(): String = requireNotNull(token)
    private fun encoded(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    suspend fun get(path: String): JsonObject = api.get("community/$path", token)
    suspend fun change(path: String, body: JsonObject = buildJsonObject {}, method: String = "POST"): JsonObject =
        api.execute("community/$path", method, body.toString(), signed())

    // ---- letture
    suspend fun feed(page: Int, discover: Boolean, byEvent: Boolean, past: Boolean): ApiEnvelope<List<CommunityPost>> =
        api.get("community/feed?page=$page&scope=${if (discover) "discover" else "following"}&sort=${if (byEvent) "event" else "recent"}&past=${if (past) 1 else 0}", token)
    suspend fun people(page: Int, query: String, featured: Boolean): ApiEnvelope<List<CommunityProfile>> =
        api.get("community/people?page=$page&q=${encoded(query)}&featured=${if (featured) 1 else 0}", token)
    suspend fun profile(handle: String, page: Int, past: Boolean): CommunityProfilePage =
        api.get<ApiEnvelope<CommunityProfilePage>>("community/people/$handle?page=$page&attendance_page=$page&past=${if (past) 1 else 0}", token).data
    suspend fun post(id: String, page: Int): CommunityPostPage = api.get<ApiEnvelope<CommunityPostPage>>("community/posts/$id?page=$page", token).data
    suspend fun composer(occurrence: String): CommunityComposer = api.get<ApiEnvelope<CommunityComposer>>("community/saved/$occurrence", token).data
    suspend fun settings(): CommunitySettings = api.get<ApiEnvelope<CommunitySettings>>("community/profile", token).data
    suspend fun relations(tab: String, page: Int): CommunityRelations =
        api.get<ApiEnvelope<CommunityRelations>>("community/followers?page=$page&following_page=$page&tab=$tab", token).data
    suspend fun whatsapp(): WhatsappState = api.get<ApiEnvelope<WhatsappState>>("community/whatsapp", token).data
    suspend fun handle(handle: String): HandleAnswer = api.get<ApiEnvelope<HandleAnswer>>("community/profile/handle?handle=${encoded(handle)}", token).data
    suspend fun attendance(occurrence: Long): AttendanceState = api.get<ApiEnvelope<AttendanceState>>("community/occurrences/$occurrence/attendance", token).data
    suspend fun notifications(cursor: String? = null): CommunityNotices = api.get("me/notifications?limit=30" + (cursor?.let { "&cursor=" + encoded(it) } ?: ""), signed())
    suspend fun refreshUser(): User = api.get<ApiEnvelope<User>>("me", signed()).data

    // ---- azioni
    private suspend inline fun <reified B> send(path: String, body: B, method: String = "POST"): JsonObject =
        api.execute("community/$path", method, json.encodeToString(body), signed())

    suspend fun follow(user: Long, follow: Boolean) { change("people/$user/follow", method = if (follow) "POST" else "DELETE") }
    suspend fun block(user: Long, block: Boolean) { change("people/$user/block", method = if (block) "POST" else "DELETE") }
    suspend fun comment(post: Long, body: CommunityCommentBody) { send("posts/$post/comments", body) }
    suspend fun deleteComment(id: Long) { change("comments/$id", method = "DELETE") }
    suspend fun report(body: CommunityReportBody) { send("reports", body) }
    suspend fun publish(occurrence: String, body: CommunityPublicationBody) { send("saved/$occurrence", body, "PUT") }
    suspend fun setAttendance(occurrence: Long, going: Boolean) { send("saved/$occurrence/attendance", CommunityAttendanceBody(going)) }
    suspend fun sendWhatsapp(body: WhatsappSendBody): WhatsappSent =
        api.execute<ApiEnvelope<WhatsappSent>>("community/whatsapp", "POST", json.encodeToString(body), signed()).data
    suspend fun confirmWhatsapp(body: WhatsappConfirmBody) { send("whatsapp/confirm", body) }
    suspend fun revokeWhatsapp() { change("whatsapp", method = "DELETE") }
    suspend fun skipWhatsapp() { change("whatsapp/skip") }
    suspend fun readNotifications(through: Long) { api.post<JsonObject, JsonObject>("me/notifications/read-all", buildJsonObject { put("through", through) }, signed()) }
    suspend fun resendEmail() { api.post<JsonObject, JsonObject>("auth/verification/resend", buildJsonObject {}, signed()) }

    /** Salva il profilo; con una foto nuova (`avatar` è l'indirizzo che il telefono ha dato alla schermata) parte come modulo multipart. */
    suspend fun saveProfile(body: CommunityProfileBody, avatar: String?) {
        val fields = json.encodeToJsonElement(body).jsonObject
        if (avatar == null) { change("profile", fields); return }
        withContext(api.io) {
            val photo = avatars.read(avatar)
            api.upload("community/profile", signed(), "avatar", photo.bytes, photo.mime,
                fileName = ApiClient.uploadFileName("profile", photo.mime), extra = multipartFields(fields))
        }
    }
}

/**
 * I campi di testo di un modulo multipart: le liste diventano `chiave[]`
 * (una lista vuota manda un solo `chiave[]` vuoto, così il server la svuota),
 * `null` diventa stringa vuota, i booleani `1`/`0`.
 */
internal fun multipartFields(body: JsonObject): List<Pair<String, String>> = buildList {
    body.forEach { (key, value) ->
        if (value is JsonArray) {
            if (value.isEmpty()) add("$key[]" to "")
            else value.forEach { add("$key[]" to (it as JsonPrimitive).content) }
        } else if (value == JsonNull) {
            add(key to "")
        } else {
            val primitive = value as JsonPrimitive
            add(key to (primitive.booleanOrNull?.let { if (it) "1" else "0" } ?: primitive.content))
        }
    }
}

/** Read at most the upload limit plus one sentinel byte, including on Android 8. */
internal fun java.io.InputStream.readAvatarBytes(): ByteArray = readAtMost(2 * 1024 * 1024)

/**
 * Legge al massimo `limit` byte più uno di sentinella: chi chiama capisce che
 * il file è troppo grande senza che un fornitore infinito riempia la memoria.
 */
internal fun java.io.InputStream.readAtMost(limit: Int): ByteArray {
    val bytes = ByteArray(limit + 1)
    var offset = 0
    while (offset < bytes.size) {
        val count = read(bytes, offset, bytes.size - offset)
        if (count < 0) break
        if (count == 0) {
            val next = read()
            if (next < 0) break
            bytes[offset++] = next.toByte()
        } else offset += count
    }
    return bytes.copyOf(offset)
}

/** A problem the user fixes in the form (e.g. the photo): its message is shown as is. */
internal class CommunityInputException(message: String) : Exception(message)

internal fun communityFailureMessage(error: Throwable): String =
    if (error is CommunityInputException) error.message.orEmpty() else requestFailureMessage(error)

internal fun JsonObject.text(key: String, fallback: String = ""): String = (get(key) as? JsonPrimitive)?.contentOrNull ?: fallback
internal fun JsonObject.flag(key: String): Boolean = (get(key) as? JsonPrimitive)?.booleanOrNull ?: false
internal fun JsonObject.number(key: String): Long = (get(key) as? JsonPrimitive)?.longOrNull ?: 0L
internal fun JsonObject.obj(key: String): JsonObject = get(key) as? JsonObject ?: buildJsonObject {}
internal fun JsonObject.rows(key: String): List<JsonObject> = (get(key) as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
