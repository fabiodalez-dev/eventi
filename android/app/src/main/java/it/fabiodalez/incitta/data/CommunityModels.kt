package it.fabiodalez.incitta.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/*
 * Le risposte e i corpi della community, con i nomi del server
 * (`CommunityController`, `CommunityResource`, `WhatsappController`,
 * `CommunityAccess::state`). Ogni campo ha un valore predefinito.
 *
 * Tre campi restano `JsonElement` di proposito, perché il server non li
 * manda sempre nella stessa forma e una forma inattesa non deve far cadere
 * la pagina: la data di una pubblicazione (può mancare o essere incompleta),
 * `suggested` del profilo (un oggetto, oppure `[]` quando non c'è niente da
 * proporre) e `delivery` dell'invio del codice.
 */

/** Un profilo pubblico (`CommunityResource::profile`). */
@Serializable
internal data class CommunityProfile(
    val id: Long = 0,
    @SerialName("user_id") val userId: Long = 0,
    val handle: String? = null,
    @SerialName("display_name") val displayName: String = "",
    val bio: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("city_id") val cityId: Long? = null,
    val visibility: String? = null,
    val indexable: Boolean = false,
    @SerialName("followers_count") val followersCount: Long = 0,
    @SerialName("following_count") val followingCount: Long = 0,
    @SerialName("is_following") val isFollowing: Boolean = false,
    @SerialName("is_own") val isOwn: Boolean = false,
)

/** Una pubblicazione: «ci vado» o «lo consiglio», con la data a cui si riferisce. */
@Serializable
internal data class CommunityPost(
    val id: Long = 0,
    val body: String? = null,
    val intent: String = "",
    val author: CommunityProfile = CommunityProfile(),
    @SerialName("occurrence") val occurrenceJson: JsonElement? = null,
    @SerialName("is_own") val isOwn: Boolean = false,
    @SerialName("can_comment") val canComment: Boolean = false,
) {
    /** A post whose event is missing or malformed still renders, just without the event row. */
    fun occurrence(json: Json): Occurrence? = (occurrenceJson as? JsonObject)?.let { runCatching { json.decodeFromJsonElement(Occurrence.serializer(), it) }.getOrNull() }
}

/** Un commento; l'autore di un profilo non visibile arriva come «Iscritto», senza nome utente. */
@Serializable
internal data class CommunityComment(
    val id: Long = 0,
    @SerialName("parent_id") val parentId: Long? = null,
    val body: String = "",
    @SerialName("display_name") val displayName: String = "",
    val handle: String? = null,
    @SerialName("can_delete") val canDelete: Boolean = false,
)

/** Un locale abituale del profilo (`VenueResource::summary`): il server manda lo `slug`, non un indirizzo. */
@Serializable
internal data class CommunityVenue(val id: Long = 0, val slug: String = "", val name: String = "")

/** `GET community/people/{handle}`. */
@Serializable
internal data class CommunityProfilePage(
    val profile: CommunityProfile = CommunityProfile(),
    val posts: List<CommunityPost> = emptyList(),
    val participations: List<Occurrence> = emptyList(),
    @SerialName("participations_has_more") val participationsHasMore: Boolean = false,
    val venues: List<CommunityVenue> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

/** `GET community/posts/{id}`. */
@Serializable
internal data class CommunityPostPage(
    val post: CommunityPost = CommunityPost(),
    val comments: List<CommunityComment> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
)

/** `GET community/whatsapp`: lo stato della verifica del numero. */
@Serializable
internal data class WhatsappState(
    val exempt: Boolean = false,
    val available: Boolean = false,
    @SerialName("autofill_available") val autofillAvailable: Boolean = false,
    val verified: Boolean = false,
    /** Il codice già spedito e ancora valido, se c'è. */
    @SerialName("challenge_id") val challengeId: String? = null,
)

/** La risposta a `POST community/whatsapp`. */
@Serializable
internal data class WhatsappSent(
    @SerialName("challenge_id") val challengeId: String = "",
    val delivery: JsonElement? = null,
) {
    /** The server answers `delivery: uncertain` when the provider may not have delivered the code; anything else means sent. */
    val uncertain: Boolean get() = (delivery as? JsonPrimitive)?.contentOrNull == "uncertain"
}

@Serializable
internal data class CommunityOption(val id: Long = 0, val name: String = "")

/** `GET community/profile`: il profilo da modificare con quello che serve al modulo. */
@Serializable
internal data class CommunitySettings(
    val profile: CommunityProfile? = null,
    @SerialName("venue_ids") val venueIds: List<Long> = emptyList(),
    val venues: List<CommunityOption> = emptyList(),
    val verified: Boolean = false,
    val suggested: JsonElement? = null,
    val cities: List<CommunityOption> = emptyList(),
) {
    /** Il nome proposto a chi non ha ancora un profilo (il nome di battesimo, mai il cognome). */
    val suggestedName: String get() = ((suggested as? JsonObject)?.get("display_name") as? JsonPrimitive)?.contentOrNull.orEmpty()
}

/** `GET community/profile/handle`: se il nome utente è libero, e altrimenti perché no. */
@Serializable
internal data class HandleAnswer(val available: Boolean = false, val reason: String? = null)

/** `GET community/saved/{occurrence}`: come è pubblicato oggi il salvataggio di una data. */
@Serializable
internal data class CommunityComposer(
    val visibility: String = "",
    val body: String? = null,
    val access: CommunityAccessState = CommunityAccessState(),
)

/** Una persona negli elenchi di chi segue, di chi è seguito e dei bloccati. */
@Serializable
internal data class CommunityFollower(
    @SerialName("user_id") val userId: Long = 0,
    @SerialName("display_name") val displayName: String = "",
    val handle: String? = null,
)

/** `GET community/followers`: le tre liste insieme. */
@Serializable
internal data class CommunityRelations(
    val followers: List<CommunityFollower> = emptyList(),
    val following: List<CommunityFollower> = emptyList(),
    val blocks: List<CommunityFollower> = emptyList(),
    @SerialName("following_has_more") val followingHasMore: Boolean = false,
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
internal data class CommunityAttendee(@SerialName("display_name") val displayName: String = "", val handle: String? = null)

/** `GET community/occurrences/{id}/attendance`: chi va a una data, e se chi guarda può dirlo. */
@Serializable
internal data class AttendanceState(
    val access: CommunityAccessState = CommunityAccessState(),
    val going: Boolean = false,
    val count: Int = 0,
    val attendees: List<CommunityAttendee> = emptyList(),
)

// ------------------------------------------------------------------ i corpi

@Serializable
internal data class CommunityCommentBody(val body: String, @SerialName("parent_id") val parentId: Long? = null)

/** `type` è `community_profile`, `community_post` o `community_comment`; `reason` è `offensive` o `spam`. */
@Serializable
internal data class CommunityReportBody(val type: String, val id: Long, val reason: String, val note: String)

@Serializable
internal data class CommunityPublicationBody(val visibility: String, val body: String, val intent: String)

@Serializable
internal data class CommunityAttendanceBody(val going: Boolean)

/** `delivery: one_tap` quando WhatsApp può consegnare il codice all'app senza copiarlo. */
@Serializable
internal data class WhatsappSendBody(val phone: String, val delivery: String? = null)

@Serializable
internal data class WhatsappConfirmBody(@SerialName("challenge_id") val challengeId: String, val code: String)

/**
 * `POST community/profile`. `city_id` è un `JsonElement` perché deve partire
 * anche quando è `null` («nessuna città»): il resto dell'app non manda i
 * campi nulli (`explicitNulls = false`), e qui un campo assente lascerebbe
 * la città di prima.
 */
@Serializable
internal data class CommunityProfileBody(
    @SerialName("display_name") val displayName: String,
    val handle: String,
    val bio: String,
    val visibility: String,
    val indexable: Boolean,
    @SerialName("venue_ids") val venueIds: List<Long>,
    @SerialName("remove_avatar") val removeAvatar: Boolean,
    /* Senza valore predefinito: uno uguale al predefinito non partirebbe (`encodeDefaults` è spento). */
    @SerialName("city_id") val cityId: JsonElement,
) {
    constructor(displayName: String, handle: String, bio: String, visibility: String, indexable: Boolean, venueIds: List<Long>, removeAvatar: Boolean, city: Long?) :
        this(displayName, handle, bio, visibility, indexable, venueIds, removeAvatar, city?.let { JsonPrimitive(it) } ?: JsonNull)
}
