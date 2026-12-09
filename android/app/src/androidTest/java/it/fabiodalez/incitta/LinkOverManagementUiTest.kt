package it.fabiodalez.incitta

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import it.fabiodalez.incitta.data.ApiClient
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.User
import it.fabiodalez.incitta.ui.InCittaApp
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/*
 * Un link del sito arriva mentre nella gestione c'è un evento scritto a metà:
 * la scheda del link si vede, e con «indietro» il modulo è com'era. Tutta
 * l'app con un server finto; i testi si leggono dalle risorse.
 */
class LinkOverManagementUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val member = """{"id":9970,"name":"Referente","email":"referente@example.test","email_verified":true,"whatsapp_prompted":true}"""
    private lateinit var model: MainViewModel
    private fun text(id: Int): String = compose.activity.getString(id)

    private val container by lazy {
        context.appContainer.withApi(ApiClient("link-over-management-test", OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val (code, data) = when {
                path.endsWith("/v1/me") -> 200 to """{"data":$member}"""
                path.endsWith("/config") -> 200 to """{"data":{"features":{"management":true}}}"""
                path.endsWith("/management/subjects") -> 200 to """{"data":{"venues":[{"id":12,"name":"Circolo Aurora","role":"owner","city":{"name":"Padova","timezone":"Europe/Rome"},"permissions":{"events_create":true,"events_publish_directly":true}}],"organizers":[]}}"""
                path.endsWith("/events/form") -> 200 to """{"data":{"categories":[{"id":4,"name":"Musica dal vivo"}],"defaults":{"category_id":4,"price_type":"free"},"city":{"id":1,"name":"Padova","timezone":"Europe/Rome"}}}"""
                path.endsWith("/v1/events/otello") -> 200 to """{"data":{"id":5,"slug":"otello","title":"Otello in piazza"}}"""
                path.contains("/management/") && path.contains("/events") -> 200 to """{"data":[],"meta":{"next_page":null,"total":0}}"""
                path.contains("/management/") -> 200 to """{"data":{}}"""
                else -> 200 to """{"data":[]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("").body(data.toResponseBody("application/json".toMediaType())).build()
        }.build()))
    }

    @Before fun signIn() = context.appContainer.sessions.accept(Session("link-over-management", User(9970, "Referente", "referente@example.test", emailVerified = true), null)).let { }

    @After fun signOut() {
        context.appContainer.sessions.close()
        context.getSharedPreferences("incitta", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun show() = compose.runOnIdle {
        model = ViewModelProvider(compose.activity, viewModelFactory { initializer { MainViewModel.create(container) } })[MainViewModel::class.java]
        model.setPrivacyConsent(false)
        compose.activity.setContent { CompositionLocalProvider(LocalAppContainer provides container) { InCittaApp(model) } }
    }

    private fun waitFor(label: String) = try {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(label, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: Throwable) { throw AssertionError("«$label» non compare", e) }

    private fun writeHalfAnEvent() {
        show()
        compose.runOnIdle { model.openCommunityDestination(BuildConfig.API_BASE_URL.substringBefore("/api/") + "/gestione") }
        waitFor(text(R.string.management_area_events))
        compose.onAllNodesWithText(text(R.string.management_area_events)).onFirst().performScrollTo().performClick()
        waitFor(text(R.string.management_events_empty))
        compose.onAllNodesWithText(text(R.string.management_events_new)).onFirst().performClick()
        waitFor(text(R.string.management_events_save_draft))
        compose.onNodeWithText(text(R.string.management_events_field_title)).performScrollTo().performTextInput("Jazz a metà")
    }

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test fun anEventLinkShowsTheEventAndBackFindsTheFormAgain() {
        writeHalfAnEvent()
        compose.runOnIdle { model.openSlug("otello", fromLink = true) }
        waitFor("Otello in piazza")
        compose.onNodeWithText("Jazz a metà").assertDoesNotExist()
        back()
        waitFor("Jazz a metà")
    }

    @Test fun aCommunityLinkGoesOverTheManagementAndBackFindsTheFormAgain() {
        writeHalfAnEvent()
        compose.runOnIdle { model.openCommunityDestination(BuildConfig.API_BASE_URL.substringBefore("/api/") + "/persone") }
        waitFor(text(R.string.community_title))
        compose.onNodeWithText("Jazz a metà").assertDoesNotExist()
        back()
        waitFor("Jazz a metà")
    }

    @Test fun aRotationKeepsTheLinkInFrontAndTheFormUnderIt() {
        writeHalfAnEvent()
        compose.runOnIdle { model.openCommunityDestination(BuildConfig.API_BASE_URL.substringBefore("/api/") + "/persone") }
        waitFor(text(R.string.community_title))
        compose.activityRule.scenario.recreate()
        show()
        waitFor(text(R.string.community_title))
        compose.onNodeWithText("Jazz a metà").assertDoesNotExist()
        back()
        waitFor("Jazz a metà")
    }

    @Test fun closingTheManagementForgetsWhereItWas() {
        writeHalfAnEvent()
        compose.runOnIdle { model.openSlug("otello", fromLink = true) }
        waitFor("Otello in piazza")
        /* Dalla barra si va altrove: la gestione non torna da sola, e riaperta riparte dall'inizio. */
        compose.runOnIdle { model.selectTab(AppTab.ACCOUNT) }
        compose.waitForIdle()
        compose.onNodeWithText("Jazz a metà").assertDoesNotExist()
        compose.runOnIdle { model.openCommunityDestination(BuildConfig.API_BASE_URL.substringBefore("/api/") + "/gestione") }
        waitFor(text(R.string.management_area_events))
        compose.onNodeWithText("Jazz a metà").assertDoesNotExist()
    }
}
