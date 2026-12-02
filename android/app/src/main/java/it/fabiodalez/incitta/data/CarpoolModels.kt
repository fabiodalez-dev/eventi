package it.fabiodalez.incitta.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Le risposte e i corpi dei passaggi in auto, con i nomi del server
 * (`CarpoolController`, `RideResource`, `RideReviews`, le `FormRequest` di
 * `app/Http/Requests/Carpool`). Ogni campo ha un valore predefinito: un
 * campo che il server non manda più non rompe la schermata, uno nuovo viene
 * ignorato (`ignoreUnknownKeys`).
 *
 * Zona, orario, tappe e note di un'offerta arrivano `null` quando fra chi
 * guarda e il conducente c'è un blocco (`RideResource::offer`): per questo
 * sono facoltativi.
 */

/** `CarpoolAccess::state`: se la persona può usare i passaggi, e altrimenti che cosa le manca. */
@Serializable
internal data class CarpoolAccess(
    val eligible: Boolean = false,
    /** `login`, `suspended`, `email`, `whatsapp`, `adult`, `terms`, oppure nulla. */
    val reason: String? = null,
    @SerialName("terms_version") val termsVersion: String = "",
    @SerialName("push_enabled") val pushEnabled: Boolean = true,
)

/** Le pagine dei passaggi che portano lo stato di accesso di chi le guarda (quasi tutte). */
internal interface CarpoolPage { val access: CarpoolAccess }

@Serializable
internal data class RideDriver(val id: Long = 0, val name: String = "", val verified: Boolean = false)

/** La media arriva come numero con un decimale (`4.5`): si mostra com'è, quindi resta testo. */
@Serializable
internal data class RideReviewSummary(val count: Long = 0, val average: String? = null)

@Serializable
internal data class RideOffer(
    val id: Long = 0,
    @SerialName("occurrence_id") val occurrenceId: Long = 0,
    @SerialName("is_own") val isOwn: Boolean = false,
    @SerialName("event_title") val eventTitle: String = "",
    @SerialName("event_url") val eventUrl: String? = null,
    /** `null` quando chi guarda non può leggere le recensioni del conducente. */
    val reviews: RideReviewSummary? = null,
    val driver: RideDriver = RideDriver(),
    val leg: String = "",
    @SerialName("leg_label") val legLabel: String = "",
    val zone: String? = null,
    @SerialName("departure_label") val departureLabel: String? = null,
    /** L'orario nell'ora della città, come lo vuole il modulo (`2026-12-10T21:00`). */
    @SerialName("departure_local") val departureLocal: String? = null,
    val capacity: Int = 1,
    val available: Int = 0,
    val revision: Long = 0,
    val status: String = "",
    @SerialName("status_label") val statusLabel: String = "",
    val note: String? = null,
    val accessibility: String = "",
    @SerialName("accessibility_label") val accessibilityLabel: String = "",
    @SerialName("accessibility_note") val accessibilityNote: String? = null,
    val stops: List<String> = emptyList(),
    @SerialName("can_request") val canRequest: Boolean = false,
    @SerialName("map_url") val mapUrl: String? = null,
)

@Serializable
internal data class RideRequester(val id: Long = 0, val name: String = "")

@Serializable
internal data class RideReview(
    val id: Long = 0,
    val rating: Int = 0,
    val body: String? = null,
    val name: String = "",
)

/** Una richiesta di posto (`RideResource::request`); in «I miei passaggi» porta anche la sua offerta. */
@Serializable
internal data class RideRequestItem(
    val id: Long = 0,
    val seats: Int = 1,
    val note: String? = null,
    val requester: RideRequester = RideRequester(),
    val status: String = "",
    @SerialName("status_label") val statusLabel: String = "",
    @SerialName("chat_id") val chatId: Long? = null,
    @SerialName("can_decide") val canDecide: Boolean = false,
    @SerialName("can_withdraw") val canWithdraw: Boolean = false,
    @SerialName("can_feedback") val canFeedback: Boolean = false,
    @SerialName("can_review") val canReview: Boolean = false,
    @SerialName("passenger_confirmed_at") val passengerConfirmedAt: String? = null,
    @SerialName("review_revision") val reviewRevision: Long = 0,
    val review: RideReview? = null,
    val offer: RideOffer? = null,
)

/** Chi cerca un passaggio per la stessa data (annuncio pubblico). */
@Serializable
internal data class RideWanted(
    val id: Long = 0,
    val name: String = "",
    val zone: String? = null,
    val seats: Int = 1,
    @SerialName("leg_label") val legLabel: String = "",
)

/** Le impostazioni di un modello salvato: quelle dell'offerta da cui è nato. */
@Serializable
internal data class RideTemplateSettings(
    val zone: String? = null,
    val capacity: Int = 1,
    val accessibility: String? = null,
    @SerialName("accessibility_note") val accessibilityNote: String? = null,
    val note: String? = null,
    val stops: List<String>? = null,
)

@Serializable
internal data class RideTemplate(val id: Long = 0, val name: String = "", val settings: RideTemplateSettings = RideTemplateSettings())

@Serializable
internal data class RideSearchItem(
    val id: Long = 0,
    val zone: String? = null,
    val active: Boolean = false,
    @SerialName("event_title") val eventTitle: String? = null,
    @SerialName("leg_label") val legLabel: String = "",
)

@Serializable
internal data class RideMessage(
    val id: Long = 0,
    val body: String = "",
    val mine: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
internal data class RideChatSummary(
    val id: Long = 0,
    val offer: RideOffer = RideOffer(),
    val ride: RideRequestItem = RideRequestItem(),
    val readable: Boolean = false,
    val unread: Int = 0,
)

@Serializable
internal data class CarpoolCaseRow(val id: Long = 0, val status: String = "")

// ------------------------------------------------------------- le pagine

/** `GET carpool/terms` e `carpool/requirements`: il testo delle regole. */
@Serializable
internal data class CarpoolTermsPage(val terms: String = "", override val access: CarpoolAccess = CarpoolAccess()) : CarpoolPage

/** `GET carpool/occurrences/{id}`: i passaggi di una data, chi ne cerca uno, le proprie offerte da proporre. */
@Serializable
internal data class CarpoolDatesPage(
    @SerialName("occurrence_id") val occurrenceId: Long = 0,
    @SerialName("event_title") val eventTitle: String = "",
    @SerialName("event_date") val eventDate: String = "",
    val timezone: String = "",
    @SerialName("starts_at") val startsAt: String = "",
    @SerialName("ends_at") val endsAt: String = "",
    val offers: List<RideOffer> = emptyList(),
    @SerialName("my_offers") val myOffers: List<RideOffer> = emptyList(),
    val wanted: List<RideWanted> = emptyList(),
    @SerialName("wanted_has_more") val wantedHasMore: Boolean = false,
    @SerialName("wanted_page") val wantedPage: Int = 1,
    @SerialName("has_more") val hasMore: Boolean = false,
    val page: Int = 1,
    override val access: CarpoolAccess = CarpoolAccess(),
) : CarpoolPage

/** `GET carpool/occurrences/{id}/offer`: quello che serve al modulo di una nuova offerta. */
@Serializable
internal data class CarpoolCreatePage(
    @SerialName("occurrence_id") val occurrenceId: Long = 0,
    @SerialName("event_title") val eventTitle: String = "",
    @SerialName("event_date") val eventDate: String = "",
    val timezone: String = "",
    @SerialName("starts_at") val startsAt: String = "",
    val templates: List<RideTemplate> = emptyList(),
    /** Solo in `GET carpool/offers/{id}`, che il modulo di modifica legge al posto di questa pagina. */
    val offer: RideOffer? = null,
    override val access: CarpoolAccess = CarpoolAccess(),
) : CarpoolPage

/**
 * `GET carpool/offers/{id}` (l'offerta con le sue richieste) e
 * `GET carpool/requests/{id}` (una richiesta con la sua offerta): la stessa
 * schermata di dettaglio, vista dal conducente o dal passeggero.
 */
@Serializable
internal data class CarpoolRidePage(
    val offer: RideOffer = RideOffer(),
    val requests: List<RideRequestItem> = emptyList(),
    val ride: RideRequestItem? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
    val page: Int = 1,
    override val access: CarpoolAccess = CarpoolAccess(),
) : CarpoolPage

/** `GET carpool/me`: offerte, richieste, ricerche e modelli della persona. */
@Serializable
internal data class CarpoolMinePage(
    val offers: List<RideOffer> = emptyList(),
    val requests: List<RideRequestItem> = emptyList(),
    val searches: List<RideSearchItem> = emptyList(),
    val templates: List<RideTemplate> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    val page: Int = 1,
    @SerialName("requests_has_more") val requestsHasMore: Boolean = false,
    @SerialName("requests_page") val requestsPage: Int = 1,
    @SerialName("searches_has_more") val searchesHasMore: Boolean = false,
    @SerialName("searches_page") val searchesPage: Int = 1,
    override val access: CarpoolAccess = CarpoolAccess(),
) : CarpoolPage

/** `GET carpool/chats`: le conversazioni, attive o archiviate. */
@Serializable
internal data class CarpoolChatsPage(
    val chats: List<RideChatSummary> = emptyList(),
    val archived: Boolean = false,
    @SerialName("has_more") val hasMore: Boolean = false,
    val page: Int = 1,
    override val access: CarpoolAccess = CarpoolAccess(),
) : CarpoolPage

/** `GET carpool/chats/{id}`: una conversazione; `messages` è la pagina chiesta (le ultime, le nuove o le precedenti). */
@Serializable
internal data class CarpoolChatPage(
    val offer: RideOffer = RideOffer(),
    val ride: RideRequestItem = RideRequestItem(),
    val messages: List<RideMessage> = emptyList(),
    val writable: Boolean = false,
    val archived: Boolean = false,
    val muted: Boolean = false,
)

/** `GET carpool/cases` (l'elenco) e `carpool/cases/{id}` (una segnalazione con la corrispondenza). */
@Serializable
internal data class CarpoolCasesPage(
    val cases: List<CarpoolCaseRow> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    val page: Int = 1,
    @SerialName("case_id") val caseId: Long = 0,
    @SerialName("case_status") val caseStatus: String = "",
    val body: String? = null,
    val messages: List<RideMessage> = emptyList(),
    override val access: CarpoolAccess = CarpoolAccess(),
) : CarpoolPage

/** `GET carpool/drivers/{id}/reviews`: le recensioni pubblicate di un conducente. */
@Serializable
internal data class CarpoolReviewsPage(
    @SerialName("driver_name") val driverName: String = "",
    val summary: RideReviewSummary? = null,
    val reviews: List<RideReview> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean = false,
    val page: Int = 1,
)

/** La risposta di un'azione: che cosa è cambiato, per sapere dove andare. */
@Serializable
internal data class CarpoolChange(val entity: String = "", val id: Long = 0)

/** `GET carpool/summary`: quante cose aspettano la persona (il numero sulla campanella). */
@Serializable
internal data class CarpoolSummary(val total: Int = 0)

// ------------------------------------------------- avvisi (me/notifications)

@Serializable
internal data class CommunityNoticeContent(val title: String = "", val body: String = "", val url: String = "")

@Serializable
internal data class CommunityNotice(
    val id: String = "",
    val data: CommunityNoticeContent = CommunityNoticeContent(),
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
internal data class CommunityNoticesMeta(
    val watermark: Long = 0,
    @SerialName("next_cursor") val nextCursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
)

/** `GET me/notifications`: una pagina dell'archivio degli avvisi, con il segno fino a cui «segna tutto come letto». */
@Serializable
internal data class CommunityNotices(
    val data: List<CommunityNotice> = emptyList(),
    val meta: CommunityNoticesMeta = CommunityNoticesMeta(),
)

// ------------------------------------------------------------------ i corpi

/** `POST carpool/actions/declare`: maggiore età e regole accettate, con la versione letta. */
@Serializable
internal data class CarpoolDeclareBody(val adult: Boolean, val terms: Boolean, val version: String)

@Serializable
internal data class CarpoolPushBody(@SerialName("push_enabled") val pushEnabled: Boolean)

/* Nessun valore predefinito nei corpi: un campo uguale al suo predefinito non partirebbe (`encodeDefaults` è spento). */
@Serializable
internal data class CarpoolConfirmBody(val confirm: Boolean)

/** `POST carpool/actions/offer` (nuova, `occurrence_id`) e `actions/update` (modifica, `offer_id` e `revision`). */
@Serializable
internal data class RideOfferBody(
    @SerialName("occurrence_id") val occurrenceId: Long? = null,
    val leg: String,
    val zone: String,
    @SerialName("departure_at") val departureAt: String,
    val capacity: Int,
    val accessibility: String,
    @SerialName("accessibility_note") val accessibilityNote: String,
    val note: String,
    val stops: List<String>,
    @SerialName("driver_declaration") val driverDeclaration: Boolean,
    val draft: Boolean,
    @SerialName("offer_id") val offerId: Long? = null,
    val revision: Long? = null,
)

/** `publish`, `close`, `reopen`, `cancel`: l'offerta, e per pubblicare la dichiarazione del conducente. */
@Serializable
internal data class RideOfferActionBody(
    @SerialName("offer_id") val offerId: Long,
    @SerialName("driver_declaration") val driverDeclaration: Boolean? = null,
)

/** `POST carpool/actions/request`: i posti (chi chiede più gli accompagnatori), la tappa, una nota. */
@Serializable
internal data class RideSeatRequestBody(
    @SerialName("offer_id") val offerId: Long,
    val revision: Long,
    val seats: Int,
    @SerialName("companions_adult") val companionsAdult: Boolean,
    val note: String,
    @SerialName("stop_index") val stopIndex: Int? = null,
)

/** `accept`, `decline`, `withdraw`, e `reduce` con i posti che restano. */
@Serializable
internal data class RideRequestActionBody(@SerialName("request_id") val requestId: Long, val seats: Int? = null)

/** `POST carpool/reports`: una segnalazione alla redazione su un'offerta, una richiesta, una recensione o un messaggio. */
@Serializable
internal data class CarpoolReportBody(
    val reason: String,
    val body: String,
    @SerialName("offer_id") val offerId: Long? = null,
    @SerialName("request_id") val requestId: Long? = null,
    @SerialName("review_id") val reviewId: Long? = null,
    @SerialName("message_id") val messageId: Long? = null,
)

/** Il testo di un messaggio: la risposta a una segnalazione, o un messaggio della conversazione. */
@Serializable
internal data class CarpoolTextBody(val body: String)

@Serializable
internal data class RideSearchBody(
    @SerialName("occurrence_id") val occurrenceId: Long,
    val leg: String,
    val zone: String,
    val seats: Int,
    val accessibility: String,
    @SerialName("earliest_at") val earliestAt: String,
    @SerialName("latest_at") val latestAt: String,
    @SerialName("is_public") val isPublic: Boolean,
    @SerialName("alerts_enabled") val alertsEnabled: Boolean,
)

@Serializable
internal data class RideSearchToggleBody(@SerialName("search_id") val searchId: Long, val active: Boolean)

@Serializable
internal data class RideSuggestBody(@SerialName("search_id") val searchId: Long, @SerialName("offer_id") val offerId: Long)

@Serializable
internal data class RideTemplateBody(@SerialName("offer_id") val offerId: Long, val name: String)

@Serializable
internal data class RideTemplateDeleteBody(@SerialName("template_id") val templateId: Long)

@Serializable
internal data class RideFeedbackBody(@SerialName("request_id") val requestId: Long, val kind: String, val body: String)

/** `POST carpool/requests/{id}/review/save` (voto e testo) e `/remove` (solo la revisione). */
@Serializable
internal data class RideReviewBody(val revision: Long, val rating: Int? = null, val body: String? = null)

/** `POST carpool/chats/{id}/preferences`: silenziata, archiviata, letta fino a un messaggio. */
@Serializable
internal data class RideChatPreferencesBody(
    val muted: Boolean? = null,
    val archived: Boolean? = null,
    @SerialName("read_through_id") val readThroughId: Long? = null,
)
