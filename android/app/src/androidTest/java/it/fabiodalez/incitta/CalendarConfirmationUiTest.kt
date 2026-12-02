package it.fabiodalez.incitta

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import it.fabiodalez.incitta.data.*
import it.fabiodalez.incitta.calendar.NativeCalendar
import it.fabiodalez.incitta.ui.CalendarSubscriptionPanel
import it.fabiodalez.incitta.ui.InCittaTheme
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/*
 * Il pannello parla con un server finto (`withApi`), non con quello vero.
 * Prima chiedeva lo stato del collegamento Google al server di lavoro con un
 * token inventato: la risposta era un 401, che arrivava quando voleva e
 * spostava i pulsanti sotto il dito (l'avviso «non riesco a verificare»), e
 * che da quando un 401 chiude la sessione da qualunque schermata venga
 * (`SessionExpiry`) faceva sparire anche la sessione della prova, e con lei
 * i pulsanti del calendario.
 */
class CalendarConfirmationUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val requests = CopyOnWriteArrayList<String>()

    private val container by lazy {
        compose.activity.appContainer.withApi(ApiClient("calendar-confirmation-test", OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += "${request.method} $path"
            val body = when {
                path.endsWith("/categories") -> """{"data":[{"id":1,"slug":"musica","name":"Musica"}]}"""
                /* Google non attivato sul server: l'avviso che lo dice è il segno che la risposta è arrivata e la pagina non si sposta più. */
                path.endsWith("/me/calendar/google") -> """{"data":{"configured":false,"connected":false}}"""
                else -> """{"data":{}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()))
    }

    @Test fun asksBeforeAddingAndCancelDoesNotConnectAnything() {
        /* La sessione si scrive passando dal contenitore dell'app: è lì che il codice in prova la legge (in memoria), non più dal disco a ogni chiamata. */
        val sessions = compose.activity.appContainer.sessions
        try {
            NativeCalendar.disconnect(compose.activity)
            sessions.accept(Session("confirmation-test", User(990, "Test", "test@example.test"), "2099-01-01T00:00:00Z"))
            compose.runOnIdle { compose.activity.setContent {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    InCittaTheme { Column(Modifier.verticalScroll(rememberScrollState())) { CalendarSubscriptionPanel(initiallyExpanded = true) } }
                }
            } }
            val unconfigured = compose.activity.getString(R.string.google_calendar_unconfigured)
            compose.waitUntil(15_000) { compose.onAllNodesWithText(unconfigured).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Altre opzioni: calendario del telefono").performScrollTo().performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(hasText("Collega al calendario del telefono") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Collega al calendario del telefono").performScrollTo().performClick()
            // Dialogs use a separate Android window; wait for it to be laid out
            // after the click rather than treating its first frame as a failure.
            compose.waitUntil(5_000) {
                runCatching { compose.onNodeWithText("Aggiungere il calendario inCittà?").assertIsDisplayed() }.isSuccess
            }
            compose.onNodeWithText("Aggiungere il calendario inCittà?").assertIsDisplayed()
            compose.onNodeWithText("Annulla").performClick()
            assertFalse(NativeCalendar.enabled(compose.activity))
            compose.runOnIdle { assertTrue("il pannello ha chiesto lo stato di Google al server finto", requests.any { it.endsWith("/me/calendar/google") }) }
        } finally { sessions.close() }
    }
}
