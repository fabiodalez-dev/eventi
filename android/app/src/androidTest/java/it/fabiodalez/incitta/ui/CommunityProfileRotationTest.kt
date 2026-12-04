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
 * Il profilo pubblico della community compilato a metà e una rotazione: i
 * campi, la sezione «Personalizza» aperta e l'errore del server sotto il
 * nome utente restano; il server non riceve un secondo salvataggio.
 *
 * Il server è un interceptor di OkHttp dentro un contenitore finto
 * (`withApi`); i testi si leggono dalle risorse.
 */
class CommunityProfileRotationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val member = User(9952, email = "community@example.test", emailVerified = true)
    private val session = Session("community-rotation-session", member, null)
    private val requests = CopyOnWriteArrayList<String>()
    private fun text(id: Int): String = compose.activity.getString(id)

    private val taken = "Questo nome utente è già preso."

    private val container by lazy {
        context.appContainer.withApi(ApiClient("community-rotation-test", OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += "${request.method} $path"
            val (status, body) = when {
                path.endsWith("/v1/me") -> 200 to """{"data":{"id":9952,"email":"community@example.test","email_verified":true,"community_access":{"eligible":true}}}"""
                path.endsWith("/community/profile/handle") -> 200 to """{"data":{"handle":"marta_r","available":true,"reason":null}}"""
                path.endsWith("/community/profile") && request.method == "GET" ->
                    200 to """{"data":{"profile":null,"venue_ids":[],"venues":[],"verified":true,"access":{"eligible":true},"suggested":{"display_name":"Marta"},"cities":[{"id":2,"name":"Padova"}]}}"""
                path.endsWith("/community/profile") -> 422 to """{"error":{"code":"VALIDATION_ERROR","message":"I dati inviati non sono validi.","fields":{"handle":["$taken"]}}}"""
                else -> 200 to """{"data":{}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()))
    }

    private fun show() = compose.runOnIdle {
        compose.activity.setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                InCittaTheme { Surface {
                    CommunityScreen(session, PaddingValues(), emptySet(), "settings", onBack = {}, onLogin = {}, onOpen = {}, onSave = {}, onProfileSaved = {})
                } }
            }
        }
    }

    private fun waitFor(label: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    private fun field(label: Int) = compose.onNode(hasSetTextAction() and hasText(text(label)))
    private fun count(request: String) = requests.count { it == request }

    @Test fun theProfileFormSurvivesARotation() {
        show()
        waitFor(text(R.string.community_handle))
        field(R.string.community_name).performScrollTo().assertTextContains("Marta")
        field(R.string.community_name).performTextReplacement("Marta R.")
        field(R.string.community_handle).performScrollTo().performTextInput("marta_r")
        compose.onNodeWithText(text(R.string.community_optional_profile)).performScrollTo().performClick()
        field(R.string.community_bio).performScrollTo().performTextInput("Concerti e teatro")
        compose.onNodeWithText(text(R.string.community_public)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.community_save)).performScrollTo().performClick()
        waitFor(taken)

        /* La rotazione: l'attività rinasce, la schermata si ricompone da capo. */
        compose.activityRule.scenario.recreate()
        show()

        waitFor(text(R.string.community_handle))
        field(R.string.community_name).performScrollTo().assertTextContains("Marta R.")
        field(R.string.community_handle).performScrollTo().assertTextContains("marta_r")
        /* «Personalizza» era aperto: il campo c'è ancora, con il suo testo. */
        field(R.string.community_bio).performScrollTo().assertTextContains("Concerti e teatro")
        /* Con il profilo «per tutti» c'è la spunta dei motori di ricerca: la scelta è rimasta. */
        compose.onNodeWithText(text(R.string.community_index)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(taken).performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("la rotazione non rimanda il salvataggio", 1, count("POST /api/v1/community/profile"))
            assertEquals("né rilegge il profilo: il ViewModel è rimasto", 1, count("GET /api/v1/community/profile"))
        }
    }
}
