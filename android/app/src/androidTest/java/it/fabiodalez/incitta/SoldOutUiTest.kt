package it.fabiodalez.incitta

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import it.fabiodalez.incitta.data.ApiClient
import it.fabiodalez.incitta.data.Occurrence
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.User
import it.fabiodalez.incitta.data.management.ManagementDestination
import it.fabiodalez.incitta.data.management.ManagementNoticeTarget
import it.fabiodalez.incitta.ui.EventRow
import it.fabiodalez.incitta.ui.InCittaTheme
import it.fabiodalez.incitta.ui.LocalCardLayout
import it.fabiodalez.incitta.ui.management.ManagementScreen
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/*
 * D74 sul dispositivo: l'avviso «Tutto esaurito» a chi gestisce apre le
 * date dell'evento nell'organizzazione giusta, l'interruttore dell'area
 * «Notifiche» lo spegne sul server, e il pubblico legge «Esaurito» sulla
 * card anche quando a esaurire la data sono i posti finiti. Server finto,
 * testi letti dalle risorse.
 */
class SoldOutUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val requests = CopyOnWriteArrayList<String>()
    private fun text(id: Int, vararg args: Any): String = compose.activity.getString(id, *args)

    private val subjects = """{"data":{"venues":[],"organizers":[{"id":3,"slug":"collettivo-portici","name":"Collettivo Portici","city":{"name":"Padova","timezone":"Europe/Rome"},"role":"member",
        "permissions":{"events_create":true,"analytics_view":true}}],"checkin_only":false}}"""
    private val date = """{"id":77,"starts_at":"2026-12-12T20:00:00+00:00","business_date":"2026-12-12","status":{"value":"scheduled","label":"In programma"},
        "capacity":100,"capacity_left":0,"sold_out":true,"abilities":{"update":true}}"""
    private val notice = """{"id":"n1","type":"managed_date_sold_out","read":false,"created_at":"2026-12-06T11:00:00+00:00",
        "data":{"title":"Tutto esaurito per Concerto della sera","body":"La data del 12 dicembre alle 21:00 è esaurita.","url":"https://x/organizza/collettivo-portici/eventi/concerto",
        "management":{"subject_type":"organizer","subject_id":3,"area":"dates","id":41}}}"""

    private fun show(destination: ManagementDestination? = null) {
        var soldOut = true
        val client = ApiClient("sold-out-test", OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = request.body?.let { val buffer = okio.Buffer(); it.writeTo(buffer); buffer.readUtf8() }.orEmpty()
            requests += "${request.method} ${request.url.encodedPath} $body"
            val path = request.url.encodedPath
            if (request.method == "PATCH" && path.endsWith("/me/notification-preferences")) soldOut = body.contains("\"managed_sold_out\":true")
            val data = when {
                path.endsWith("/config") -> """{"data":{"features":{"management":true}}}"""
                path.endsWith("/management/subjects") -> subjects
                path.endsWith("/organizers/3/events/41/dates") -> """{"data":[$date],"meta":{"next_page":null,"total":1,"event":{"id":41,"title":"Concerto della sera"}}}"""
                path.endsWith("/organizers/3/notifications") -> """{"data":[$notice],"meta":{"next_cursor":null,"has_more":false,"unread_count":1}}"""
                path.endsWith("/me/notification-preferences") -> """{"data":{"venue_report":true,"venue_report_available":false,"managed_sold_out":$soldOut,"managed_sold_out_available":true}}"""
                else -> """{"data":{}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(data.toResponseBody("application/json".toMediaType())).build()
        }.build())
        compose.runOnIdle { compose.activity.setContent { InCittaTheme { androidx.compose.material3.Surface {
            ManagementScreen(Session("sold-out-session", User(9950, "Membro", "membro@example.test"), null), PaddingValues(), client, destination) {}
        } } } }
    }

    private fun waitFor(label: String) = try {
        compose.waitUntil(10000) { compose.onAllNodesWithText(label, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: Throwable) { throw AssertionError("«$label» non compare; richieste: $requests", e) }

    @Test fun theNoticeOpensTheDatesOfTheEventWithTheSoldOutDate() {
        val target = ManagementNoticeTarget("organizer", 3, "dates", 41).uri()!!
        show(ManagementDestination.parse(target, "https://eventi.fabiodalez.it/api/v1/"))
        waitFor(text(R.string.management_dates_sold_out_badge))
        compose.onNodeWithText(text(R.string.management_dates_sold_out_badge)).performScrollTo().assertIsDisplayed()
        assertTrue(requests.any { it.startsWith("GET ") && it.contains("/management/organizers/3/events/41/dates") })
    }

    @Test fun theAreaListsTheNoticeAndTurnsTheSoldOutAlertOff() {
        show()
        // «Notifiche» sta in «Tutte le aree», sotto le scorciatoie del riepilogo.
        waitFor(text(R.string.overview_all_areas))
        compose.onNodeWithText(text(R.string.overview_all_areas)).performScrollTo().performClick()
        waitFor(text(R.string.management_area_notifications))
        compose.onAllNodesWithText(text(R.string.management_area_notifications)).onFirst().performScrollTo().performClick()
        waitFor("Tutto esaurito per Concerto della sera")
        compose.onNodeWithText(text(R.string.management_notices_sold_out)).performScrollTo().assertIsDisplayed()
        compose.onNode(hasStateDescription(text(R.string.management_notices_sold_out)) and isToggleable()).performScrollTo().assertIsOn().performClick()
        waitFor(text(R.string.management_notices_sold_out_off))
        compose.onNode(hasStateDescription(text(R.string.management_notices_sold_out)) and isToggleable()).assertIsOff()
        assertTrue(requests.any { it.startsWith("PATCH ") && it.contains("/me/notification-preferences") && it.contains("\"managed_sold_out\":false") })

        // Il tocco sull'avviso porta alle date dell'evento.
        compose.onNodeWithText("Tutto esaurito per Concerto della sera").performScrollTo().performClick()
        waitFor(text(R.string.management_dates_sold_out_badge))
        assertTrue(requests.any { it.startsWith("GET ") && it.contains("/management/organizers/3/events/41/dates") })
    }

    @Test fun thePublicCardSaysSoldOutInsteadOfZeroSeats() {
        val full = Occurrence(occurrenceId = 1, eventId = 41, eventSlug = "concerto", startsAt = "2026-12-12T20:00:00Z", title = "Concerto della sera", capacityLeft = 0, soldOut = true)
        val open = full.copy(occurrenceId = 2, title = "Reading in libreria", capacityLeft = 12, soldOut = false)
        compose.runOnIdle { compose.activity.setContent { InCittaTheme { Column {
            androidx.compose.runtime.CompositionLocalProvider(LocalCardLayout provides "cards") {
                EventRow(full, saved = false, onOpen = {}, onSave = {})
                EventRow(open, saved = false, onOpen = {}, onSave = {})
            }
        } } } }
        compose.onAllNodesWithTag("sold-out-label", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText(text(R.string.event_card_sold_out), useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText(text(R.string.known_remaining, 0), useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText(text(R.string.known_remaining, 12), useUnmergedTree = true).assertExists()
    }
}
