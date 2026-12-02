package it.fabiodalez.incitta.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import it.fabiodalez.incitta.LocalAppContainer
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.appContainer
import it.fabiodalez.incitta.data.ApiClient
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.User
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/*
 * Offrire un passaggio e ruotare lo schermo a metà: il modulo, con quello
 * che c'è scritto e con l'errore del server sotto il campo, resta com'è; il
 * server non riceve un secondo invio e la pagina non viene riletta.
 *
 * Il server è un interceptor di OkHttp dentro un contenitore finto
 * (`withApi`); i testi si leggono dalle risorse.
 */
class CarpoolOfferRotationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val session = Session("carpool-rotation-session", User(9951, email = "passaggi@example.test"), null)
    private val requests = CopyOnWriteArrayList<String>()
    private fun text(id: Int): String = compose.activity.getString(id)

    private val page = """{"data":{"occurrence_id":41,"event_title":"Concerto in piazza","timezone":"Europe/Rome","starts_at":"2031-12-10T20:00:00+00:00","ends_at":"2031-12-10T23:00:00+00:00",
        "event_date":"10/12/2031 21:00","templates":[],"access":{"eligible":true,"reason":null,"terms_version":"2026-09","push_enabled":true}}}"""
    private val refusedZone = "Scrivi una zona più precisa."

    private val container by lazy {
        context.appContainer.withApi(ApiClient("carpool-rotation-test", OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += "${request.method} $path"
            val (status, body) = when {
                path.endsWith("/carpool/occurrences/41/offer") -> 200 to page
                path.endsWith("/carpool/requirements") -> 200 to """{"data":{"terms":"Regole dei passaggi gratuiti.","access":{"eligible":true,"reason":null,"terms_version":"2026-09","push_enabled":true}}}"""
                path.endsWith("/carpool/actions/offer") -> 422 to """{"error":{"code":"VALIDATION_ERROR","message":"I dati inviati non sono validi.","fields":{"zone":["$refusedZone"]}}}"""
                else -> 200 to """{"data":{}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()))
    }

    private fun show() = compose.runOnIdle {
        compose.activity.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                InCittaTheme { Surface { CarpoolScreen(session, PaddingValues(), "create/41", onBack = {}, onLogin = {}, onVerify = {}, onDestination = {}) } }
            }
        }
    }

    private fun waitFor(label: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    private fun field(label: Int) = compose.onNode(hasSetTextAction() and hasText(text(label)))
    private fun count(request: String) = requests.count { it.startsWith(request) }

    @Test fun theOfferFormSurvivesARotation() {
        show()
        waitFor(text(R.string.cp_zone))
        field(R.string.cp_zone).performScrollTo().performTextInput("Arcella")
        field(R.string.cp_note).performScrollTo().performTextInput("Parto puntuale")
        compose.onNodeWithText("+").performScrollTo().performClick()
        compose.onNode(isToggleable()).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.cp_create)).performScrollTo().performClick()
        waitFor(refusedZone)

        /* La rotazione: l'attività rinasce, la schermata si ricompone da capo. */
        compose.activityRule.scenario.recreate()
        show()

        waitFor(text(R.string.cp_zone))
        field(R.string.cp_zone).performScrollTo().assertTextContains("Arcella")
        field(R.string.cp_note).performScrollTo().assertTextContains("Parto puntuale")
        compose.onNodeWithText("2").performScrollTo().assertIsDisplayed()
        compose.onNode(isToggleable()).performScrollTo().assertIsOn()
        compose.onNodeWithText(refusedZone).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.cp_create)).performScrollTo().assertIsEnabled()
        compose.runOnIdle {
            assertEquals("la rotazione non rimanda l'offerta", 1, count("POST /api/v1/carpool/actions/offer"))
            assertEquals("né rilegge la pagina: il ViewModel è rimasto", 1, count("GET /api/v1/carpool/occurrences/41/offer"))
        }
    }

    @Test fun theStackOfScreensSurvivesARotation() {
        show()
        waitFor(text(R.string.cp_zone))
        /*
         * «Requisiti» è una voce sopra il modulo: dopo la rotazione si è ancora lì, e «indietro» riporta al modulo.
         * È l'ultima della riga che scorre di lato: su un telefono stretto è fuori dallo schermo, e un tocco
         * senza scorrere prima cade fuori dalla riga e non apre nulla.
         */
        compose.onNodeWithText(text(R.string.cp_requirements)).performScrollTo().performClick()
        waitFor(text(R.string.cp_adult_status))
        compose.activityRule.scenario.recreate()
        show()
        waitFor(text(R.string.cp_adult_status))
        compose.onNodeWithText(text(R.string.cp_back)).performClick()
        waitFor(text(R.string.cp_zone))
    }
}
