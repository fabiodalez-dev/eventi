package it.fabiodalez.incitta.community

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.fabiodalez.incitta.appContainer
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.User
import it.fabiodalez.incitta.data.WhatsappPendingRequest
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real SDK intent parser and Android Keystore; never sends a WhatsApp message. */
@RunWith(AndroidJUnit4::class)
class WhatsappAutofillTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    /* La sessione si scrive passando dal contenitore dell'app: è lì che il codice in prova la legge (in memoria), non più dal disco a ogni chiamata. */
    private val sessions = context.appContainer.sessions
    private val store = context.appContainer.store
    private val session = Session("instrumentation-session", User(91, email = "otp@example.test"), null)
    private val challenge = UUID.randomUUID().toString()
    private lateinit var request: WhatsappPendingRequest

    @Before fun prepare() {
        reset()
        sessions.accept(session)
        request = WhatsappPendingRequest(UUID.randomUUID().toString(), WhatsappPendingRequest.digest(session.token), System.currentTimeMillis())
        store.writeWhatsappRequest(request)
    }

    @After fun reset() {
        WhatsappAutofill.discard()
        sessions.close()
        context.getSharedPreferences("incitta", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun callback(id: String? = request.id, code: String? = "123456") = Intent(WhatsappAutofill.ACTION)
        .putExtra("request_id", id).putExtra("code", code)

    /* Il mittente è WhatsApp, come sul telefono: qui si prova il resto dei controlli. Chi non è WhatsApp è nelle prove in fondo. */
    private fun receive(intent: Intent, creator: WhatsappSender.Creator = WhatsappSender.Creator.Package("com.whatsapp")) =
        WhatsappAutofill.receive(context, intent, creator)

    @Test fun validCodeIsBoundToTheServerChallengeAndStaysReadableUntilCleared() {
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        assertTrue(receive(callback()))
        assertEquals(false, WhatsappAutofill.received.value?.seen)
        assertEquals("123456", WhatsappAutofill.take(context, session.token, challenge))
        assertEquals("123456", WhatsappAutofill.take(context, session.token, challenge))
        assertEquals(true, WhatsappAutofill.received.value?.seen)
        assertFalse(receive(callback()))
        WhatsappAutofill.clear(context)
        assertNull(WhatsappAutofill.take(context, session.token, challenge))
        assertNull(store.readWhatsappRequest())
    }

    @Test fun anotherChallengeCannotConsumeTheCode() {
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        assertTrue(receive(callback()))
        assertNull(WhatsappAutofill.take(context, session.token, UUID.randomUUID().toString()))
        assertEquals(false, WhatsappAutofill.received.value?.seen)
        assertEquals("123456", WhatsappAutofill.take(context, session.token, challenge))
    }

    @Test fun missingMalformedOrForgedNonceCannotFillTheForm() {
        listOf(null, "", "not-a-uuid", UUID.randomUUID().toString(), " ${request.id}").forEach {
            assertFalse(receive(callback(id = it)))
            assertNull(WhatsappAutofill.received.value)
        }
    }

    @Test fun onlyTheOtpActionAndAsciiSixDigitCodeAreAccepted() {
        assertFalse(receive(callback().setAction(Intent.ACTION_VIEW)))
        listOf(null, "", "12345", "1234567", "１２３４５６", "123456\n").forEach {
            assertFalse(receive(callback(code = it)))
            assertNull(WhatsappAutofill.received.value)
        }
    }

    @Test fun expiredHandshakeCannotReceiveOrBind() {
        store.writeWhatsappRequest(request.copy(createdAt = System.currentTimeMillis() - WhatsappPendingRequest.MAX_AGE_MS))
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        assertNull(store.readWhatsappRequest()?.challengeId)
        assertFalse(receive(callback()))
    }

    @Test fun changingAccountClearsStoredAndReceivedCodes() {
        assertTrue(receive(callback()))
        sessions.accept(session.copy(token = "another-session", user = User(92, email = "other@example.test")))
        assertNull(store.readWhatsappRequest())
        assertNull(WhatsappAutofill.received.value)
        assertFalse(receive(callback()))
    }

    @Test fun logoutRejectsAnOtherwiseValidCallback() {
        sessions.close()
        assertNull(store.readWhatsappRequest())
        assertFalse(receive(callback()))
    }

    @Test fun codeArrivingBeforeTheHttpResponseWaitsForItsChallenge() {
        assertTrue(receive(callback()))
        assertNull(WhatsappAutofill.take(context, session.token, challenge))
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        assertEquals("123456", WhatsappAutofill.take(context, session.token, challenge))
    }

    @Test fun duplicateCallbackCannotReplaceTheFirstCode() {
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        assertTrue(receive(callback()))
        assertFalse(receive(callback(code = "654321")))
        assertEquals("123456", WhatsappAutofill.take(context, session.token, challenge))
    }

    @Test fun handshakeSurvivesMemoryLossButPlaintextOtpIsNeverPersisted() {
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        assertTrue(receive(callback()))
        val stored = context.getSharedPreferences("incitta", Context.MODE_PRIVATE).all.toString()
        listOf("123456", request.id, challenge, session.token).forEach { assertFalse(stored.contains(it)) }
        WhatsappAutofill.discard()
        assertNull(WhatsappAutofill.take(context, session.token, challenge))
        assertEquals(challenge, store.readWhatsappRequest()?.challengeId)
        assertTrue(receive(callback()))
    }

    @Test fun obsoleteHttpResponseCannotBindTheNewHandshake() {
        val replacement = request.copy(id = UUID.randomUUID().toString())
        store.writeWhatsappRequest(replacement)
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        assertNull(store.readWhatsappRequest()?.challengeId)
        assertFalse(receive(callback()))
    }

    @Test fun malformedOrCrossSessionChallengeBindingIsRejected() {
        WhatsappAutofill.bind(context, request.id, session.token, "malformed")
        assertNull(store.readWhatsappRequest()?.challengeId)
        WhatsappAutofill.bind(context, request.id, "other-session", challenge)
        assertNull(store.readWhatsappRequest()?.challengeId)
    }

    @Test fun whatsappBusinessIsAcceptedLikeWhatsapp() {
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        assertTrue(receive(callback(), WhatsappSender.Creator.Package("com.whatsapp.w4b")))
        assertEquals("123456", WhatsappAutofill.take(context, session.token, challenge))
    }

    @Test fun aSenderThatIsNotWhatsappNeverFillsTheFormEvenWithTheRightNonce() {
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        val untrusted = listOf(
            WhatsappSender.Creator.Missing,
            WhatsappSender.Creator.WrongType,
            WhatsappSender.Creator.Package(null),
            WhatsappSender.Creator.Package("com.whatsapp.evil"),
            WhatsappSender.Creator.Package(context.packageName),
        )
        untrusted.forEach {
            assertFalse(it.toString(), receive(callback(), it))
            assertNull(WhatsappAutofill.received.value)
            assertNull(WhatsappAutofill.take(context, session.token, challenge))
        }
        // Il rifiuto non consuma il passaggio: il codice vero di WhatsApp, se arriva dopo, compila ancora il campo.
        assertEquals(challenge, store.readWhatsappRequest()?.challengeId)
        assertTrue(receive(callback()))
        assertEquals("123456", WhatsappAutofill.take(context, session.token, challenge))
    }

    @Test fun theRealIntentPathRefusesACallbackWhoseCiWasNotCreatedByWhatsapp() {
        WhatsappAutofill.bind(context, request.id, session.token, challenge)
        // Nessun punto di prova: il mittente lo legge `WhatsappSender.read` dal PendingIntent vero, passato per un Parcel.
        val fromThisApp = throughParcel(callback().putExtra(WhatsappSender.EXTRA_CREATOR, ownPendingIntent(context)))
        assertFalse(WhatsappAutofill.receive(context, fromThisApp))
        assertFalse(WhatsappAutofill.receive(context, throughParcel(callback())))
        assertNull(WhatsappAutofill.received.value)
        assertNull(WhatsappAutofill.take(context, session.token, challenge))
    }
}
