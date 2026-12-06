package it.fabiodalez.incitta.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class ApiEnvelope<T>(
    val data: T,
    val meta: PageMeta? = null,
)

@Serializable
data class PageMeta(
    @SerialName("next_page") val nextPage: Int? = null,
    @SerialName("next_cursor") val nextCursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
    /* Solo in `GET /v1/me/bookings` (D60): le prenotazioni recenti a cui la persona non si è presentata. */
    @SerialName("no_shows") val noShows: Int? = null,
)

@Serializable
data class Occurrence(
    @SerialName("recommendation_reasons") val recommendationReasons: List<String> = emptyList(),
    @SerialName("capacity_left") val capacityLeft: Int? = null,
    /*
     * D74: la data è esaurita per qualunque strada — segnata a mano, posti
     * finiti, listino esaurito — con la stessa regola della card del sito.
     * Un server più vecchio non lo manda: allora vale lo stato `sold_out`.
     */
    @SerialName("sold_out") val soldOut: Boolean = false,
    @SerialName("booking_enabled") val bookingEnabled: Boolean = false,
    /** Quando aprono le prenotazioni, se la data ha la biglietteria attiva e un'apertura fissata. */
    @SerialName("booking_opens_at") val bookingOpensAt: String? = null,
    @SerialName("occurrence_id") val occurrenceId: Long,
    @SerialName("url_number") val urlNumber: Int? = null,
    @SerialName("date_url") val dateUrl: String? = null,
    @SerialName("event_id") val eventId: Long,
    @SerialName("event_slug") val eventSlug: String,
    @SerialName("starts_at") val startsAt: String,
    @SerialName("ends_at") val endsAt: String? = null,
    @SerialName("effective_ends_at") val effectiveEndsAt: String? = null,
    @SerialName("ends_at_estimated") val endsAtEstimated: Boolean = false,
    @SerialName("doors_at") val doorsAt: String? = null,
    @SerialName("is_all_day") val isAllDay: Boolean = false,
    val status: String = "scheduled",
    @SerialName("status_note") val statusNote: String? = null,
    val title: String,
    val subtitle: String? = null,
    @SerialName("short_description") val shortDescription: String? = null,
    val poster: Poster? = null,
    val venue: Venue? = null,
    @SerialName("custom_location") val customLocation: JsonElement? = null,
    val category: Category? = null,
    val tags: List<Tag>? = null,
    val price: Price? = null,
    val tiers: List<TicketTier> = emptyList(),
    @SerialName("is_outdoor") val isOutdoor: Boolean = false,
    val url: String? = null,
    @SerialName("is_saved") val isSaved: Boolean = false,
    @SerialName("interested_count") val interestedCount: Int = 0,
    @SerialName("content_details") val contentDetails: JsonElement? = null,
)

@Serializable
data class Poster(
    val thumb: String? = null,
    val card: String? = null,
    val full: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

@Serializable
data class Venue(
    @SerialName("content_details") val contentDetails: JsonElement? = null,
    val id: Long? = null,
    val slug: String? = null,
    val name: String,
    val municipality: String? = null,
    val zone: String? = null,
    val address: String? = null,
    @SerialName("address_extra") val addressExtra: String? = null,
    @SerialName("postal_code") val postalCode: String? = null,
    @SerialName("province_code") val provinceCode: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("is_verified") val isVerified: Boolean = false,
    val type: String? = null,
    val description: String? = null,
    @SerialName("short_description") val shortDescription: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val website: String? = null,
    @Serializable(with = EmptyStringMapSerializer::class) val socials: Map<String, String> = emptyMap(),
    @SerialName("opening_hours") val openingHours: JsonElement? = null,
    val transit: List<TransitLine> = emptyList(),
    val capacity: Int? = null,
    @Serializable(with = EmptyBooleanMapSerializer::class) val accessibility: Map<String, Boolean> = emptyMap(),
    val info: List<Fact> = emptyList(),
    @SerialName("requires_membership") val requiresMembership: Boolean = false,
    @SerialName("membership_notes") val membershipNotes: String? = null,
    @Serializable(with = CoverUrlSerializer::class) val cover: String? = null,
    @Serializable(with = CoverUrlSerializer::class) val logo: String? = null,
    @SerialName("is_nonprofit") val isNonprofit: Boolean = false,
    @SerialName("upcoming_occurrences") val upcomingOccurrences: Int? = null,
    /** `null` quando il locale non ha orari: non è «chiuso», è «non si sa». */
    @SerialName("open_now") val openNow: Boolean? = null,
    @SerialName("open_until") val openUntil: String? = null,
    /** La chiusura straordinaria in corso, se c'è, e quelle in arrivo: giorni nel fuso della città. */
    @SerialName("closure_now") val closureNow: VenueClosure? = null,
    val closures: List<VenueClosure> = emptyList(),
    /* Solo nella scheda del locale (D60): l'avviso in vista oggi, se c'è. */
    val notice: VenueNotice? = null,
    /* «Gestisci questo locale?» (P13): pubblico e senza referente, nemmeno invitato. `claim_url` è il modulo del sito, che l'app apre nativo. */
    val claimable: Boolean = false,
    @SerialName("claim_url") val claimUrl: String? = null,
)

@Serializable
data class VenueClosure(val from: String, val to: String, val note: String? = null)

@Serializable
data class CustomLocation(
    val name: String? = null,
    val address: String? = null,
    val municipality: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
)

@Serializable
data class Category(
    val id: Long? = null,
    val slug: String? = null,
    val name: String,
    val color: String? = null,
)

@Serializable
data class Tag(
    val id: Long? = null,
    val slug: String,
    val name: String,
    @SerialName("usage_count") val usageCount: Int = 0,
)

@Serializable
data class Price(
    @SerialName("is_partial") val isPartial: Boolean = false,
    val type: String? = null,
    val min: Double? = null,
    val max: Double? = null,
    val currency: String = "EUR",
    val notes: String? = null,
    @SerialName("ticket_url") val ticketUrl: String? = null,
)

@Serializable
data class TicketTier(
    val name: String,
    val price: Double? = null,
    val currency: String? = "EUR",
    val status: String = "available",
    val url: String? = null,
    val note: String? = null,
)

@Serializable
data class ExternalBooking(
    val required: Boolean = false,
    val url: String? = null,
    val phone: String? = null,
)

@Serializable
data class Organizer(val name: String? = null, val url: String? = null, val id: Long? = null, val slug: String? = null, @SerialName("host_fallback") val hostFallback: Boolean = false)

@Serializable
data class ExternalLink(val label: String, val url: String)

@Serializable
data class Fact(val label: String, val value: String)

@Serializable
data class TransitLine(val mode: String, val text: String)

@Serializable
data class EventDetail(
    @SerialName("content_details") val contentDetails: JsonElement? = null,
    val id: Long,
    val slug: String,
    val title: String,
    val subtitle: String? = null,
    @SerialName("short_description") val shortDescription: String? = null,
    val description: String? = null,
    val poster: Poster? = null,
    val venue: Venue? = null,
    @SerialName("custom_location") val customLocation: CustomLocation? = null,
    val category: Category? = null,
    val tags: List<Tag> = emptyList(),
    val price: Price? = null,
    val organizer: Organizer = Organizer(),
    val tiers: List<TicketTier> = emptyList(),
    val booking: ExternalBooking = ExternalBooking(),
    @SerialName("age_restriction") val ageRestriction: String? = null,
    val language: String? = null,
    @SerialName("is_outdoor") val isOutdoor: Boolean = false,
    @SerialName("external_links") val externalLinks: List<ExternalLink> = emptyList(),
    val facts: List<Fact> = emptyList(),
    @SerialName("verification_status") val verificationStatus: String? = null,
    /** Vero quando l'evento non ha più date in programma: si può chiedere l'avviso della prossima edizione. */
    @SerialName("edition_alert_offered") val editionAlertOffered: Boolean = false,
    val occurrences: List<Occurrence> = emptyList(),
    val url: String? = null,
    /* D60: foto dell'evento (stessa forma della locandina), video come semplice descrizione e co-organizzatori. */
    val gallery: List<Poster> = emptyList(),
    val video: EventVideo? = null,
    val organizers: List<Organizer> = emptyList(),
)

/**
 * Il video di un evento: solo la descrizione. L'app non incorpora il lettore
 * e non contatta il fornitore finché chi legge non tocca il riquadro.
 */
@Serializable
data class EventVideo(
    val provider: String,
    @SerialName("embed_url") val embedUrl: String,
    @SerialName("watch_url") val watchUrl: String,
)

/** I co-organizzatori da mostrare: senza doppioni e senza ripetere l'organizzatore principale. */
fun EventDetail.coOrganizers(): List<Organizer> = organizers
    .filter { !it.name.isNullOrBlank() && !it.slug.isNullOrBlank() && it.slug != organizer.slug }
    .distinctBy { it.slug }

@Serializable
data class AuthPayload(
    val token: String,
    @SerialName("token_type") val tokenType: String = "Bearer",
    @SerialName("expires_at") val expiresAt: String? = null,
    val user: User,
    val message: String? = null,
    /* Solo dallo scambio del collegamento: vero quando chiude la registrazione chiesta da questo telefono (Q2). */
    val registration: Boolean = false,
)

@Serializable
data class CommunityAccessState(
    val eligible: Boolean = false,
    val reason: String? = null,
    @SerialName("required_step") val requiredStep: String? = null,
    @SerialName("whatsapp_exempt") val whatsappExempt: Boolean = false,
    @SerialName("can_publish") val canPublish: Boolean = false,
    @SerialName("can_comment") val canComment: Boolean = false,
    @SerialName("can_attend") val canAttend: Boolean = false,
    @SerialName("can_follow") val canFollow: Boolean = false,
)

@Serializable
data class CarpoolAccessState(val eligible: Boolean = false, val reason: String? = null)

@Serializable
data class User(
    val id: Long,
    val name: String? = null,
    val email: String,
    @SerialName("email_verified") val emailVerified: Boolean = false,
    @SerialName("whatsapp_verified") val whatsappVerified: Boolean = false,
    @SerialName("community_access") val communityAccess: CommunityAccessState = CommunityAccessState(),
    @SerialName("carpool_access") val carpoolAccess: CarpoolAccessState = CarpoolAccessState(),
    @SerialName("community_handle") val communityHandle: String? = null,
    @SerialName("whatsapp_prompted") val whatsappPrompted: Boolean = false,
    @SerialName("role_label") val roleLabel: String? = null,
    val appearance: String = "dark",
    /* La vista degli elenchi, condivisa col sito: `full`, `grid`, `list`, oppure null se il profilo non ne ha una. */
    @SerialName("card_layout") val cardLayout: String? = null,
    val timezone: String = "Europe/Rome",
    @SerialName("management_links") val managementLinks: List<ManagementLink> = emptyList(),
    /* `management{venues, organizers, checkin}`: quanti locali, organizzazioni e
       date da controllare all'ingresso. Resta un elemento JSON grezzo perché
       un server vecchio non lo manda e uno nuovo potrebbe mandare `[]` o dei
       booleani: lo legge `managementCounts()`, senza mai far fallire il profilo. */
    val management: kotlinx.serialization.json.JsonElement? = null,
)

@Serializable
data class ApiMessage(val message: String? = null)

@Serializable
data class MergeResult(
    val merged: Int = 0,
    val ignored: Int = 0,
    @SerialName("occurrence_ids") val occurrenceIds: List<Long> = emptyList(),
    val message: String? = null,
)

@Serializable
data class SearchResults(
    val organizers: List<Organizer> = emptyList(),
    val events: List<Occurrence> = emptyList(),
    val venues: List<Venue> = emptyList(),
    val tags: List<Tag> = emptyList(),
)

@Serializable
data class MapMarker(
    val id: Long,
    @SerialName("event_id") val eventId: Long,
    @SerialName("event_slug") val eventSlug: String? = null,
    val lat: Double,
    val lng: Double,
    val title: String,
    @SerialName("starts_at") val startsAt: String,
)

@Serializable
data class ApiProblem(
    val message: String? = null,
    val code: String? = null,
    val fields: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class ApiErrorEnvelope(val error: ApiProblem)

class ApiException(
    val status: Int,
    val problem: ApiProblem?,
) : Exception(problem?.fields?.values?.firstOrNull()?.firstOrNull() ?: problem?.message ?: "Errore di rete ($status)")

data class Session(
    val token: String,
    val user: User,
    val expiresAt: String?,
)

@Serializable
data class ManagementLink(val label: String, val url: String, val icon: String)

fun Occurrence.placeName(): String? {
    venue?.name?.let { return it }
    val place = customLocation as? JsonObject ?: return null
    return (place["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        ?: (place["address"] as? JsonPrimitive)?.contentOrNull
}

/**
 * Se la data è esaurita, per qualunque strada (D74): il campo `sold_out` del
 * server, o lo stato segnato a mano quando il server è più vecchio.
 */
val Occurrence.isSoldOut: Boolean get() = soldOut || status == "sold_out"
