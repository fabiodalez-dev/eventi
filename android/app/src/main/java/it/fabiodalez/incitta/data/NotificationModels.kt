package it.fabiodalez.incitta.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class NotificationPreferences(
    val delivery: String = "auto",
    val reminders: Boolean = true,
    @SerialName("reminder_hours") val reminderHours: List<Int> = listOf(24, 3),
    @SerialName("quiet_hours") val quietHours: kotlinx.serialization.json.JsonElement? = null,
    @SerialName("quiet_hours_effective") val quietHoursEffective: QuietHours? = null,
    @SerialName("marketing_opt_in") val marketingOptIn: Boolean = false,
    @SerialName("sold_out") val soldOut: Boolean = true,
    @SerialName("venue_digest") val venueDigest: Boolean = true,
    @SerialName("daily_digest") val dailyDigest: Boolean = false,
    @SerialName("daily_digest_time") val dailyDigestTime: String? = null,
    val tonight: Boolean = false,
    @SerialName("tonight_days") val tonightDays: List<Int> = listOf(5, 6),
    @SerialName("tonight_time") val tonightTime: String = "18:00",
    @SerialName("push_available") val pushAvailable: Boolean = false,
    /* Risposte e reazioni ai propri commenti, come la pagina delle preferenze del sito. */
    val comments: Boolean = true,
    /* Il rapporto mensile dei locali gestiti (W-ST-10): l'interruttore c'è solo con `venue_report_available`. */
    @SerialName("venue_report") val venueReport: Boolean = true,
    @SerialName("venue_report_available") val venueReportAvailable: Boolean = false,
    /* D74: le date esaurite degli eventi gestiti; l'interruttore c'è solo con `managed_sold_out_available`. */
    @SerialName("managed_sold_out") val managedSoldOut: Boolean = true,
    @SerialName("managed_sold_out_available") val managedSoldOutAvailable: Boolean = false,
)

@Serializable
data class NotificationInterest(val id: Long, val name: String, val selected: Boolean = false)

@Serializable
data class NotificationInterests(
    val categories: List<NotificationInterest> = emptyList(),
    val venues: List<NotificationInterest> = emptyList(),
)

@Serializable
data class InterestSelection(val categories: List<Long>, val venues: List<Long>)

@Serializable
data class InboxContent(
    val title: String = "",
    val body: String = "",
    val url: String = "",
    /* Gli avvisi a chi gestisce (P12): la schermata della gestione da aprire al posto dell'`url`. */
    val management: it.fabiodalez.incitta.data.management.ManagementNoticeTarget? = null,
) {
    /** Dove porta il tocco: la gestione nell'app quando il server l'ha detto, altrimenti l'`url`. */
    val target: String get() = it.fabiodalez.incitta.data.management.noticeTarget(management, url)
}

@Serializable
data class InboxNotification(val id: String, val data: InboxContent, val read: Boolean = false)

@Serializable
data class PushDeviceBody(
    @SerialName("push_token") val pushToken: String,
    @SerialName("installation_id") val installationId: String,
    val platform: String,
    @SerialName("app_version") val appVersion: String = it.fabiodalez.incitta.BuildConfig.VERSION_NAME,
    val locale: String = "it",
)

@Serializable
data class QuietHours(val from: String, val to: String)
