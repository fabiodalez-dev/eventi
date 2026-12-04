package it.fabiodalez.incitta.community

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.util.Log
import com.whatsapp.otp.android.sdk.WhatsAppOtpHandler
import com.whatsapp.otp.android.sdk.WhatsAppOtpIncomingIntentHandler
import it.fabiodalez.incitta.appContainer
import it.fabiodalez.incitta.data.WhatsappPendingRequest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** [seen] turns true once the form has read the code: from then on nobody navigates to the WhatsApp screen for it again. */
internal data class ReceivedWhatsappCode(val request: WhatsappPendingRequest, val code: String, val seen: Boolean = false)

/** Only a freshly received code, valid for this session and not yet shown in the form, takes the person to the WhatsApp screen. */
internal fun shouldNavigateToWhatsapp(code: ReceivedWhatsappCode?, token: String?, now: Long): Boolean =
    token != null && code != null && !code.seen && code.request.validFor(token, now)

/**
 * Quello che l'invio e la conferma del codice chiedono al passaggio «con un
 * tocco»: aprirlo prima di chiedere il codice, legarlo al codice spedito,
 * chiuderlo. Nell'app è [PhoneWhatsappHandshake]; il ViewModel della
 * community lo riceve dal costruttore, così non tiene un `Context`.
 */
internal interface WhatsappHandshake {
    /** L'identificativo del passaggio aperto, o `null` se questo telefono non può riceverlo. */
    fun begin(token: String): String?
    fun bind(id: String, token: String, challengeId: String)
    fun clear()
}

internal class PhoneWhatsappHandshake(private val context: Context) : WhatsappHandshake {
    override fun begin(token: String): String? = WhatsappAutofill.begin(context, token)
    override fun bind(id: String, token: String, challengeId: String) = WhatsappAutofill.bind(context, id, token, challengeId)
    override fun clear() = WhatsappAutofill.clear(context)
}

/** The code stays in memory. Only an encrypted, expiring handshake is persisted. */
internal object WhatsappAutofill {
    const val ACTION = "com.whatsapp.otp.OTP_RETRIEVED"
    private const val TAG = "WhatsappOtp"
    private val incoming = MutableStateFlow<ReceivedWhatsappCode?>(null)
    val received = incoming.asStateFlow()

    fun begin(context: Context, token: String): String? {
        clear(context)
        return runCatching {
            val handler = WhatsAppOtpHandler()
            if (!handler.isWhatsAppOtpHandshakeSupported(context)) return null
            val id = UUID.randomUUID()
            context.appContainer.store.writeWhatsappRequest(WhatsappPendingRequest(id.toString(), WhatsappPendingRequest.digest(token), System.currentTimeMillis()))
            handler.sendOtpIntentToWhatsApp(id, context)
            id.toString()
        }.getOrElse { clear(context); null }
    }

    fun bind(context: Context, id: String, token: String, challengeId: String) {
        val store = context.appContainer.store
        val pending = store.readWhatsappRequest() ?: return
        if (pending.id != id || !pending.validFor(token, System.currentTimeMillis())) return
        if (runCatching { UUID.fromString(challengeId).toString() != challengeId }.getOrDefault(true)) return
        val bound = pending.copy(challengeId = challengeId)
        store.writeWhatsappRequest(bound)
        incoming.value?.takeIf { it.request.id == id }?.let { incoming.value = it.copy(request = bound) }
    }

    /**
     * [creator] is a test seam: in the app it is always what [WhatsappSender.read] finds in the intent's `_ci_`.
     * A sender that is not WhatsApp or WhatsApp Business is refused before anything else is read: nothing is stored,
     * nothing opens, and the person types the code by hand.
     */
    fun receive(context: Context, intent: Intent, creator: WhatsappSender.Creator = WhatsappSender.read(intent)): Boolean {
        if (intent.action != ACTION) return false
        if (!WhatsappSender.trusted(creator)) {
            logUntrusted(WhatsappSender.describe(creator))
            if (!WhatsappSender.accepts(creator)) return false
        }
        val container = context.appContainer
        val session = container.session.value ?: return false
        val pending = container.store.readWhatsappRequest() ?: return false
        if (!pending.validFor(session.token, System.currentTimeMillis()) || incoming.value != null) return false
        val code = runCatching { WhatsAppOtpIncomingIntentHandler().getOtpCodeFromWhatsAppIntent(intent, pending.id) }.getOrNull() ?: return false
        if (!pending.accepts(intent.getStringExtra("request_id"), session.token, code, System.currentTimeMillis())) return false
        incoming.value = ReceivedWhatsappCode(pending, code)
        return true
    }

    /**
     * Package name only: never the code, the request id, the phone or the token. Kept in release builds too, so the
     * check can be diagnosed on a phone with the Play build (`adb logcat -s WhatsappOtp`). Timber is only a transitive
     * dependency and no tree is planted, so it would log nothing.
     */
    @SuppressLint("LogNotTimber")
    private fun logUntrusted(sender: String) {
        Log.w(TAG, "one-tap intent from untrusted sender: $sender")
    }

    fun take(context: Context, token: String, challengeId: String): String? {
        val value = incoming.value ?: return null
        if (!value.request.validFor(token, System.currentTimeMillis())) { clear(context); return null }
        if (value.request.challengeId != challengeId) return null
        if (!value.seen) incoming.value = value.copy(seen = true)
        // Readable until confirmation, DELETE, a failed send, a session change or a new begin() clears it:
        // a rotation or a failed confirmation must not lose the code.
        return value.code
    }

    fun clear(context: Context) {
        context.appContainer.store.clearWhatsappRequest()
        discard()
    }

    fun discard() { incoming.value = null }
}
