package it.fabiodalez.incitta.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** L'evento di cui il sondaggio sceglie la data, quanto basta per riconoscerlo e aprirlo. */
@Serializable
data class PollEvent(
    val title: String,
    val slug: String,
    val venue: String? = null,
    val timezone: String = "Europe/Rome",
    val poster: Poster? = null,
)

/** Una data proposta. I nomi di chi ha votato li decide il server con le regole dei profili. */
@Serializable
data class PollOption(
    val id: Long,
    @SerialName("occurrence_id") val occurrenceId: Long,
    @SerialName("starts_at") val startsAt: String,
    val count: Int = 0,
    val voters: List<String> = emptyList(),
    val mine: Boolean = false,
)

/** Un sondaggio fra amici, come lo riporta `GET /v1/community/polls/{token}`: le date sono già in ordine di preferenza. */
@Serializable
data class Poll(
    val token: String,
    val url: String,
    val note: String? = null,
    @SerialName("closes_at") val closesAt: String,
    val open: Boolean = false,
    @SerialName("is_owner") val isOwner: Boolean = false,
    val participants: Int = 0,
    val event: PollEvent,
    val options: List<PollOption> = emptyList(),
) {
    /** La prima data dell'elenco, se qualcuno l'ha votata: come sul sito, l'esito indica e non decide. */
    val favourite: PollOption? get() = options.firstOrNull()?.takeIf { it.count > 0 }
    val voted: Boolean get() = options.any(PollOption::mine)
}

@Serializable
internal data class PollBody(
    val dates: List<Long>,
    val note: String? = null,
    @SerialName("closes_at") val closesAt: String,
)

/**
 * I sondaggi fra amici. Ogni scrittura risponde con il sondaggio aggiornato, e
 * il voto si mette e si toglie con due richieste diverse: ripeterne una persa
 * non la capovolge.
 */
internal class PollsApi(private val api: ApiClient, private val token: String?) {
    private fun auth(): String = requireNotNull(token)

    private fun path(poll: String, rest: String = ""): String {
        require(PollsRoutes.validToken(poll))
        return "community/polls/$poll$rest"
    }

    suspend fun create(dates: List<Long>, note: String, closesAt: String): Poll =
        api.post<ApiEnvelope<Poll>, PollBody>("community/polls", PollBody(dates, note.trim().ifBlank { null }, closesAt), auth(), idempotent = true).data

    suspend fun show(poll: String): Poll = api.get<ApiEnvelope<Poll>>(path(poll), auth()).data

    suspend fun vote(poll: String, option: Long, wanted: Boolean): Poll =
        if (wanted) api.execute<ApiEnvelope<Poll>>(path(poll, "/votes/$option"), "PUT", "{}", auth()).data
        else api.delete<ApiEnvelope<Poll>>(path(poll, "/votes/$option"), auth()).data

    suspend fun leave(poll: String): Poll = api.delete<ApiEnvelope<Poll>>(path(poll, "/votes"), auth()).data

    suspend fun close(poll: String): Poll = api.post<ApiEnvelope<Poll>, Map<String, String>>(path(poll, "/close"), emptyMap(), auth()).data

    suspend fun resendVerification() {
        api.post<ApiEnvelope<ApiMessage>, Map<String, String>>("auth/verification/resend", emptyMap(), auth())
    }
}

/** I percorsi dei sondaggi: `/sondaggi/{token}`, con il gettone di 32 caratteri del server. Non esiste un elenco. */
internal object PollsRoutes {
    private val TOKEN = Regex("[A-Za-z0-9]{32}")

    fun validToken(token: String): Boolean = TOKEN.matches(token)

    /** Il gettone da un percorso già diviso in segmenti, oppure null se il percorso non è un sondaggio. */
    fun tokenFrom(segments: List<String>): String? =
        segments.takeIf { it.size == 2 && it[0] == "sondaggi" }?.get(1)?.takeIf(::validToken)
}

/** Le stesse soglie di `EventPolls` sul server. */
internal object PollRules {
    const val MIN_DATES = 2
    const val MAX_DATES = 5
    const val MAX_DAYS = 14L
    const val NOTE_LENGTH = 300

    /** Le date che si possono proporre: quelle che si terranno e non sono finite, le prime cinque come sul sito. */
    fun selectable(occurrences: List<Occurrence>, now: java.time.Instant = java.time.Instant.now()): List<Occurrence> =
        occurrences.filter { it.isAhead(now) }.take(MAX_DATES)

    fun closingDayAllowed(day: java.time.LocalDate, today: java.time.LocalDate): Boolean =
        !day.isBefore(today) && !day.isAfter(today.plusDays(MAX_DAYS))
}

/**
 * Il sondaggio aperto e la scheda che c'era sotto quando si è aperto.
 *
 * Si vede finché sotto c'è ancora quella: aprendo un altro evento dal
 * sondaggio la scheda ci passa sopra, e tornando indietro il sondaggio è lì.
 */
data class OpenPoll(val token: String, val under: String, val opening: Int = 1)

internal fun detailUnder(event: EventDetail?, venue: Venue?): String = "${event?.slug}|${venue?.slug}"
