package it.fabiodalez.incitta.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.community.WhatsappAutofill
import it.fabiodalez.incitta.community.WhatsappSender
import it.fabiodalez.incitta.appContainer
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.User
import it.fabiodalez.incitta.data.WhatsappPendingRequest
import it.fabiodalez.incitta.data.WhatsappState
import it.fabiodalez.incitta.ui.management.common.FormErrors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class WhatsappAutofillUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val session = Session("ui-otp-session", User(91, email = "otp@example.test"), null)
    private val challenge = UUID.randomUUID().toString()
    private val nonce = UUID.randomUUID().toString()
    /* Il modulo non tiene più il suo stato: qui lo tiene la prova, come nell'app lo tiene `CommunityViewModel`. */
    private var form by mutableStateOf(CommunityWhatsappForm())
    private var submitted: CommunityWhatsappForm? = null

    @Before fun prepare() {
        reset()
        /* La sessione si scrive passando dal contenitore dell'app: è lì che il codice in prova la legge (in memoria), non più dal disco a ogni chiamata. */
        context.appContainer.sessions.accept(session)
        context.appContainer.store.writeWhatsappRequest(WhatsappPendingRequest(nonce, WhatsappPendingRequest.digest(session.token), System.currentTimeMillis(), challenge))
    }

    @After fun reset() {
        WhatsappAutofill.discard()
        context.appContainer.sessions.close()
        context.getSharedPreferences("incitta", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun render(challengeId: String = challenge) {
        form = CommunityWhatsappForm(challenge = challengeId)
        compose.setContent {
            InCittaTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
                CommunityWhatsapp(WhatsappState(available = true, autofillAvailable = true, verified = false, challengeId = challengeId), form, false, FormErrors.None, session.token,
                    change = { update -> form = update(form) }, autofill = { code -> form = form.copy(code = code, autofilled = true) },
                    send = { throw AssertionError("Il codice non va chiesto di nuovo") }, confirm = { submitted = form }, revoke = {}, onProfile = {})
            } }
        }
    }

    /* Di norma il codice arriva da WhatsApp; `sender` cambia il mittente per la prova di chi non lo è. */
    private fun deliver(sender: WhatsappSender.Creator = WhatsappSender.Creator.Package("com.whatsapp")) =
        WhatsappAutofill.receive(context, Intent(WhatsappAutofill.ACTION).putExtra("request_id", nonce).putExtra("code", "123456"), sender)

    @Test fun receivedCodeFillsTheFieldButRequiresAnExplicitConfirmation() {
        render()
        compose.runOnIdle { assertTrue(deliver()) }
        compose.onNode(hasSetTextAction() and hasText(context.getString(R.string.community_wa_code))).assertTextContains("123456")
        compose.onNodeWithText(context.getString(R.string.community_wa_autofilled)).assertIsDisplayed()
        compose.runOnIdle { assertNull(submitted) }
        compose.onNodeWithText(context.getString(R.string.community_wa_confirm)).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(challenge, submitted?.challenge)
            assertEquals("123456", submitted?.code)
            // The form never clears the handshake itself: only a successful confirmation in CommunityViewModel does,
            // so a failed attempt can be retried with the same code.
            assertEquals(challenge, context.appContainer.store.readWhatsappRequest()?.challengeId)
        }
    }

    @Test fun codeForAnotherChallengeNeverFillsTheVisibleForm() {
        render(UUID.randomUUID().toString())
        compose.runOnIdle { assertTrue(deliver()) }
        compose.onNodeWithText("123456").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.community_wa_confirm)).assertIsNotEnabled()
        compose.runOnIdle { assertNull(submitted) }
    }

    @Test fun manualCopyCodeRemainsAvailableWithoutAnyCallback() {
        render()
        compose.onNode(hasSetTextAction() and hasText(context.getString(R.string.community_wa_code))).performTextInput("654321")
        compose.onNodeWithText(context.getString(R.string.community_wa_confirm)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("654321", submitted?.code) }
    }

    @Test fun codeFromASenderThatIsNotWhatsappLeavesTheFieldToTheHand() {
        render()
        compose.runOnIdle { assertFalse(deliver(WhatsappSender.Creator.Package("com.whatsapp.evil"))) }
        compose.onNodeWithText("123456").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.community_wa_autofilled)).assertDoesNotExist()
        compose.runOnIdle { assertNull(submitted) }
        compose.onNode(hasSetTextAction() and hasText(context.getString(R.string.community_wa_code))).performTextInput("654321")
        compose.onNodeWithText(context.getString(R.string.community_wa_confirm)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("654321", submitted?.code) }
    }
}
