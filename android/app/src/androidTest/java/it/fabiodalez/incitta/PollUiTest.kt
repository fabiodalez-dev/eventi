package it.fabiodalez.incitta

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import it.fabiodalez.incitta.data.ApiClient
import it.fabiodalez.incitta.data.Occurrence
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.User
import it.fabiodalez.incitta.ui.InCittaTheme
import it.fabiodalez.incitta.ui.PollScreen
import it.fabiodalez.incitta.ui.ProposeDatesForm
import java.time.OffsetDateTime
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/*
 * D75 sul dispositivo: il sondaggio fra amici aperto dal link, il voto, la
 * chiusura e la creazione dalla scheda. Server finto con uno stato suo, testi
 * letti dalle risorse, niente `MainActivity`.
 */
class PollUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val token = "AbCdEfGhIjKlMnOpQrStUvWxYz012345"
    private val requests = CopyOnWriteArrayList<String>()
    private val marta = Session("poll-session", User(9960, "Marta", "marta@example.test", emailVerified = true), null)
    private fun text(id: Int, vararg args: Any): String = compose.activity.getString(id, *args)

    @Volatile private var mine = false
    @Volatile private var open = true
    @Volatile private var owner = true
    @Volatile private var missing = false
    @Volatile private var closedByOthers = false

    private fun poll() = """{"data":{"token":"$token","url":"https://eventi.fabiodalez.it/sondaggi/$token","note":"Chi viene a teatro?","closes_at":"2030-12-14T22:59:59+00:00",
        "open":$open,"is_owner":$owner,"participants":${if (mine) 2 else 1},"event":{"title":"Amleto","slug":"amleto","venue":"Teatro Verdi","timezone":"Europe/Rome","poster":null},
        "options":[{"id":12,"occurrence_id":92,"starts_at":"2030-12-16T20:00:00+00:00","count":1,"voters":["Anna"],"mine":false},
        {"id":11,"occurrence_id":91,"starts_at":"2030-12-15T20:00:00+00:00","count":${if (mine) 1 else 0},"voters":[${if (mine) "\"tu\"" else ""}],"mine":$mine}]}}"""

    private val client by lazy {
        ApiClient("poll-test", OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val body = request.body?.let { val buffer = okio.Buffer(); it.writeTo(buffer); buffer.readUtf8() }.orEmpty()
            requests += "${request.method} ${path.substringAfter("/api/v1/")} $body"
            var code = 200
            var error = ""
            when {
                missing -> { code = 404; error = "Non trovato." }
                request.method == "PUT" && closedByOthers -> { open = false; code = 409; error = "Questo sondaggio è chiuso." }
                request.method == "PUT" -> mine = true
                request.method == "DELETE" -> mine = false
                path.endsWith("/close") -> open = false
            }
            val reply = if (code == 200) poll() else """{"error":{"code":"ERROR","message":"$error","fields":{}}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("OK").body(reply.toResponseBody("application/json".toMediaType())).build()
        }.build())
    }

    private fun show(content: @Composable () -> Unit) = compose.runOnIdle {
        val container = (compose.activity.application as InCittaApplication).container.withApi(client)
        compose.activity.setContent { CompositionLocalProvider(LocalAppContainer provides container) { InCittaTheme { androidx.compose.material3.Surface { content() } } } }
    }

    private fun showPoll(session: Session? = marta, onLogin: () -> Unit = {}, onOpenEvent: (String) -> Unit = {}) =
        show { PollScreen(token, session, PaddingValues(), onBack = {}, onOpenEvent = onOpenEvent, onLogin = onLogin) }

    private fun waitFor(label: String) = try {
        compose.waitUntil(10000) { compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: Throwable) { throw AssertionError("«$label» non compare; richieste: $requests", e) }

    @Test fun aFriendVotesAndTakesTheVoteBack() {
        owner = false
        var opened = ""
        showPoll(onOpenEvent = { opened = it })
        waitFor(text(R.string.polls_title, "Amleto"))
        compose.onNodeWithText("Chi viene a teatro?", substring = true).performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText(text(R.string.polls_favourite)).assertCountEquals(1)
        compose.onAllNodesWithText(text(R.string.polls_close)).assertCountEquals(0)
        compose.onAllNodesWithText(text(R.string.polls_leave)).assertCountEquals(0)

        compose.onNodeWithTag("poll-vote-11").performScrollTo().assertIsNotSelected().performClick()
        compose.waitUntil(10000) { mine && compose.onAllNodes(hasTestTag("poll-vote-11") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("poll-vote-11").performScrollTo().performClick()
        compose.waitUntil(10000) { !mine && compose.onAllNodes(hasTestTag("poll-vote-11") and isSelected()).fetchSemanticsNodes().isEmpty() }
        assertTrue(requests.any { it.startsWith("PUT community/polls/$token/votes/11") })
        assertTrue(requests.any { it.startsWith("DELETE community/polls/$token/votes/11") })

        compose.onNodeWithText(text(R.string.polls_open_event)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("amleto", opened) }
    }

    @Test fun whoProposedClosesItOnlyAfterConfirming() {
        showPoll()
        waitFor(text(R.string.polls_close))
        compose.onNodeWithText(text(R.string.polls_close)).performScrollTo().performClick()
        waitFor(text(R.string.polls_close_title))
        assertTrue(requests.none { "/close" in it })
        compose.onNodeWithText(text(R.string.polls_close_confirm)).performClick()
        waitFor(text(R.string.polls_closed_done))
        compose.onNodeWithText(text(R.string.polls_closed)).performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithTag("poll-vote-11").assertCountEquals(0)
    }

    @Test fun aPollClosedMeanwhileSaysWhyAndShowsTheOutcome() {
        owner = false; closedByOthers = true
        showPoll()
        waitFor(text(R.string.polls_lead))
        compose.onNodeWithTag("poll-vote-11").performScrollTo().performClick()
        waitFor(text(R.string.polls_closed))
        compose.onNodeWithText("Questo sondaggio è chiuso.").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithTag("poll-vote-11").assertCountEquals(0)
    }

    @Test fun aMissingPollSaysSo() {
        missing = true
        showPoll()
        waitFor(text(R.string.polls_missing))
    }

    @Test fun aGuestIsSentToSignInAndAnUnconfirmedAccountToTheEmail() {
        var login = false
        showPoll(session = null, onLogin = { login = true })
        waitFor(text(R.string.polls_login_body))
        compose.onNodeWithText(text(R.string.collections_login)).performScrollTo().performClick()
        compose.runOnIdle { assertTrue(login) }
        assertTrue("da ospite non parte nessuna richiesta: $requests", requests.isEmpty())

        showPoll(session = marta.copy(token = "poll-unverified", user = marta.user.copy(emailVerified = false)))
        waitFor(text(R.string.polls_verify_body))
        compose.onNodeWithText(text(R.string.email_verification_resend)).performScrollTo().assertIsDisplayed()
    }

    @Test fun proposingTheDatesNeedsTwoOfThemAndOpensThePoll() {
        val start = OffsetDateTime.now().plusDays(20)
        val dates = (1L..4L).map { Occurrence(occurrenceId = 90 + it, eventId = 1, eventSlug = "amleto", startsAt = start.plusDays(it).toString(), title = "Amleto") }
        var created = ""
        show { ProposeDatesForm(marta, dates, null, onDismiss = {}, onLogin = {}, onEmailConfirmed = {}) { created = it } }
        waitFor(text(R.string.polls_submit))
        // Le prime tre sono già scelte: tolte due, non basta più.
        compose.onNodeWithTag("poll-date-91").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag("poll-date-92").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithText(text(R.string.polls_submit)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("poll-date-94").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText(text(R.string.polls_submit)).performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(10000) { created == token }
        assertTrue("$requests", requests.any { it.startsWith("POST community/polls ") && "\"dates\":[93,94]" in it && "\"closes_at\":\"" in it })
    }
}
