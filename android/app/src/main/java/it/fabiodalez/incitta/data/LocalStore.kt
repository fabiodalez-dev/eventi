package it.fabiodalez.incitta.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class LocalStore(private val context: Context) : AppStorage, CarpoolPendings {
    private val prefs = context.getSharedPreferences("incitta", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    val installationId: String
        get() = prefs.getString(KEY_INSTALLATION, null) ?: UUID.randomUUID().toString().also {
            prefs.edit { putString(KEY_INSTALLATION, it) }
        }

    override fun guestAppearance(): String {
        val saved = prefs.getString("guest_appearance", null)
        if (saved == "light" || saved == "dark") return saved
        val dark = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        return (if (dark) "dark" else "light").also(::setGuestAppearance)
    }
    override fun setGuestAppearance(value: String) { prefs.edit { putString("guest_appearance", value) } }

    /* L'ultima vista degli elenchi usata su questo dispositivo, anche da ospite. */
    override fun cardLayout(): String? = prefs.getString("card_layout", null)?.takeIf { it in CARD_LAYOUTS }
    override fun setCardLayout(value: String) { prefs.edit { putString("card_layout", value) } }

    fun rememberedPosition(): RememberedPosition? {
        val raw = prefs.getString("remembered_position", null) ?: return null
        val position = runCatching { json.decodeFromString<RememberedPosition>(decrypt(raw)) }.getOrNull()
        if (position?.valid() == true) return position
        forgetPosition()
        return null
    }

    fun rememberPosition(position: RememberedPosition) {
        prefs.edit { putString("remembered_position", encrypt(json.encodeToString(position))) }
    }

    fun forgetPosition() { prefs.edit { remove("remembered_position") } }

    fun nearbyRadius(): Int = prefs.getInt("nearby_radius", 5).takeIf { it == 5 || it == 10 } ?: 5
    fun setNearbyRadius(value: Int) { if (value == 5 || value == 10) prefs.edit { putInt("nearby_radius", value) } }

    override fun writeMagicVerifier(value: String) {
        prefs.edit { putString("magic_verifier", encrypt(value)); putLong("magic_requested_at", System.currentTimeMillis()) }
    }

    override fun readMagicVerifier(): String? {
        if (System.currentTimeMillis() - prefs.getLong("magic_requested_at", 0) > 15 * 60 * 1000) return null
        return prefs.getString("magic_verifier", null)?.let { runCatching { decrypt(it) }.getOrNull() }
    }

    override fun clearMagicVerifier() { prefs.edit { remove("magic_verifier"); remove("magic_requested_at") } }

    internal fun writeWhatsappRequest(request: WhatsappPendingRequest) {
        prefs.edit(commit = true) { putString("whatsapp_handshake", encrypt(json.encodeToString(request))) }
    }

    internal fun readWhatsappRequest(): WhatsappPendingRequest? = prefs.getString("whatsapp_handshake", null)?.let {
        runCatching { json.decodeFromString<WhatsappPendingRequest>(decrypt(it)) }.getOrNull()
    }

    internal fun clearWhatsappRequest() { prefs.edit(commit = true) { remove("whatsapp_handshake") } }

    override fun writeCarpoolPending(command: CarpoolPending) { writeCarpoolPendings((readCarpoolPendings().filterNot { it.key == command.key } + command).takeLast(30)) }
    private fun writeCarpoolPendings(commands: List<CarpoolPending>) { prefs.edit(commit = true) { putString("carpool_pending", encrypt(json.encodeToString(commands))) } }
    override fun removeCarpoolPending(key: String) { writeCarpoolPendings(readCarpoolPendings().filterNot { it.key == key }) }
    override fun readCarpoolPendings(): List<CarpoolPending> = prefs.getString("carpool_pending", null)?.let { runCatching { json.decodeFromString<List<CarpoolPending>>(decrypt(it)) }.getOrNull() }.orEmpty()
    internal fun clearCarpoolPending() { prefs.edit(commit = true) { remove("carpool_pending") } }

    internal fun readCheckins(): List<PendingCheckin> = prefs.getString("checkin_pending", null)?.let {
        runCatching { json.decodeFromString<List<PendingCheckin>>(decrypt(it)) }.getOrNull()
    }.orEmpty()
    internal fun writeCheckins(entries: List<PendingCheckin>) {
        check(prefs.edit().putString("checkin_pending", encrypt(json.encodeToString(entries))).commit())
    }
    private fun clearCheckins() {
        prefs.edit(commit = true) { remove("checkin_pending") }
        clearManifests()
    }

    /*
     * Gli elenchi per il controllo ingressi senza rete, uno per data, cifrati
     * come le letture in attesa. Contengono nomi: dopo 48 ore si cancellano, e
     * spariscono con l'uscita dall'account o il cambio di utente.
     */
    internal fun readManifest(occurrenceId: Long, nowMillis: Long = System.currentTimeMillis()): CheckinManifest? {
        purgeManifests(nowMillis)
        return prefs.getString(MANIFEST_PREFIX + occurrenceId, null)?.let {
            runCatching { json.decodeFromString<CheckinManifest>(decrypt(it)) }.getOrNull()
        }?.takeIf { it.occurrenceId == occurrenceId && !it.expired(nowMillis) }
    }
    internal fun writeManifest(occurrenceId: Long, manifest: CheckinManifest, nowMillis: Long = System.currentTimeMillis()) {
        require(manifest.occurrenceId == occurrenceId)
        purgeManifests(nowMillis)
        prefs.edit(commit = true) { putString(MANIFEST_PREFIX + occurrenceId, encrypt(json.encodeToString(manifest))) }
    }
    private fun purgeManifests(nowMillis: Long) {
        val stale = prefs.all.keys.filter { it.startsWith(MANIFEST_PREFIX) }.filter { key ->
            prefs.getString(key, null)?.let { runCatching { json.decodeFromString<CheckinManifest>(decrypt(it)) }.getOrNull() }?.expired(nowMillis) ?: true
        }
        if (stale.isNotEmpty()) prefs.edit(commit = true) { stale.forEach(::remove) }
    }
    private fun clearManifests() {
        val keys = prefs.all.keys.filter { it.startsWith(MANIFEST_PREFIX) }
        if (keys.isNotEmpty()) prefs.edit(commit = true) { keys.forEach(::remove) }
    }

    /*
     * I biglietti per quando manca la rete: cifrati come la sessione, perché
     * dentro ci sono nomi e codici di ingresso. Si leggono solo per la stessa
     * persona che li ha scaricati e spariscono con il logout.
     */
    override fun writeBookings(entry: StoredBookings) {
        prefs.edit { putString(KEY_BOOKINGS, encrypt(json.encodeToString(entry))) }
    }

    override fun readBookings(userId: Long): StoredBookings? = prefs.getString(KEY_BOOKINGS, null)?.let {
        runCatching { json.decodeFromString<StoredBookings>(decrypt(it)) }.getOrNull()
    }?.takeIf { it.userId == userId }

    internal fun clearBookings() { prefs.edit(commit = true) { remove(KEY_BOOKINGS) } }

    /*
     * La sessione si decifra una volta sola e poi resta in memoria: ogni
     * lettura dal disco passa dalla chiave del Keystore, e prima capitava a
     * ogni ricomposizione di un pannello. Vale perché di `LocalStore` ce n'è
     * uno solo (`AppContainer`): scritture e cancellazioni passano tutte da
     * qui e aggiornano la copia. Il lucchetto copre solo la lettura e la
     * scrittura della copia, mai le pulizie che seguono (calendario, push),
     * che chiamano altro codice.
     */
    private class Held(val session: Session?)
    private val sessionLock = Any()
    @Volatile private var held: Held? = null

    override fun readSession(): Session? {
        held?.let { return it.session }
        var unreadable = false
        val session = synchronized(sessionLock) {
            held?.let { return it.session }
            val encrypted = prefs.getString(KEY_SESSION, null)
            val read = encrypted?.let { runCatching { json.decodeFromString<StoredSession>(decrypt(it)).toSession() }.getOrNull() }
            unreadable = encrypted != null && read == null
            if (!unreadable) held = Held(read)
            read
        }
        /* Una sessione che non si legge più (chiave cambiata, dato rovinato) si butta, con tutto quello che la segue. */
        if (unreadable) clearSession()
        return session
    }

    override fun writeSession(session: Session) {
        val previous = readSession()
        if (previous?.token != session.token) {
            clearWhatsappRequest()
            clearCarpoolPending()
            it.fabiodalez.incitta.community.WhatsappAutofill.discard()
        }
        if (previous?.user?.id != session.user.id) {
            clearCheckins()
            clearBookings()
            cacheOccurrences(emptyList())
            runCatching { it.fabiodalez.incitta.calendar.NativeCalendar.disconnect(context) }
        }
        val stored = StoredSession(session.token, session.user, session.expiresAt)
        synchronized(sessionLock) {
            prefs.edit { putString(KEY_SESSION, encrypt(json.encodeToString(stored))) }
            held = Held(session)
        }
    }

    override fun clearSession() {
        clearCheckins()
        clearBookings()
        clearWhatsappRequest()
        clearCarpoolPending()
        it.fabiodalez.incitta.community.WhatsappAutofill.discard()
        synchronized(sessionLock) {
            prefs.edit { remove(KEY_SESSION); remove(KEY_OCCURRENCES) }
            held = Held(null)
        }
        runCatching { it.fabiodalez.incitta.calendar.NativeCalendar.disconnect(context) }
        it.fabiodalez.incitta.notifications.PushRegistration.disable(context)
    }

    override fun guestSavedIds(): Set<Long> = prefs.getStringSet(KEY_GUEST_SAVED, emptySet())
        .orEmpty()
        .mapNotNull(String::toLongOrNull)
        .toSet()

    override fun setGuestSaved(ids: Set<Long>) {
        prefs.edit { putStringSet(KEY_GUEST_SAVED, ids.map(Long::toString).toSet()) }
    }

    override fun cachedOccurrences(): List<Occurrence> = prefs.getString(KEY_OCCURRENCES, null)
        ?.let { runCatching { json.decodeFromString<List<Occurrence>>(it) }.getOrNull() }
        .orEmpty()

    override fun cacheOccurrences(items: List<Occurrence>) {
        prefs.edit { putString(KEY_OCCURRENCES, json.encodeToString(items.take(60))) }
    }

    override fun privacyConsent(): Boolean? = if (prefs.contains(KEY_PRIVACY_CONSENT)) {
        prefs.getBoolean(KEY_PRIVACY_CONSENT, false)
    } else null

    override fun setPrivacyConsent(accepted: Boolean) {
        prefs.edit { putBoolean(KEY_PRIVACY_CONSENT, accepted) }
    }

    /*
     * Q2: le bozze dei moduli «Registra il tuo locale», della rivendicazione e
     * di «Registra la tua organizzazione», scritte anche da ospite. Cifrate
     * come la sessione; mai la password, che non arriva fin qui
     * (`ApplicationDrafts`).
     */
    internal fun readApplicationDrafts(): String? = prefs.getString(KEY_APPLICATION_DRAFTS, null)?.let { runCatching { decrypt(it) }.getOrNull() }

    internal fun writeApplicationDrafts(value: String?) {
        prefs.edit { if (value == null) remove(KEY_APPLICATION_DRAFTS) else putString(KEY_APPLICATION_DRAFTS, encrypt(value)) }
    }

    /*
     * Il segreto delle notifiche: un valore casuale di questa installazione,
     * cifrato come la sessione, che le notifiche dell'app mettono nel loro
     * intent (`NotificationLinkProof`). Un'altra app installata può mandare a
     * `MainActivity` (esportata per gli App Link) un intent con un indirizzo
     * interno della gestione e un id utente indovinato, ma non conosce questo
     * valore. Non segue la sessione: una notifica arrivata prima dell'uscita
     * la ferma già il controllo sull'utente.
     */
    @Synchronized internal fun notificationLinkSecret(): String {
        prefs.getString(KEY_NOTIFICATION_SECRET, null)?.let { stored -> runCatching { decrypt(stored) }.getOrNull()?.let { return it } }
        val bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val secret = Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
        prefs.edit(commit = true) { putString(KEY_NOTIFICATION_SECRET, encrypt(secret)) }
        return secret
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ciphertext = Base64.encodeToString(
            cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8)),
            Base64.NO_WRAP,
        )
        return "$iv.$ciphertext"
    }

    private fun decrypt(value: String): String {
        val parts = value.split('.', limit = 2)
        require(parts.size == 2)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)),
        )
        return String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
    }

    @kotlinx.serialization.Serializable
    private data class StoredSession(
        val token: String,
        val user: User,
        val expiresAt: String? = null,
    ) {
        fun toSession() = Session(token, user, expiresAt)
    }

    private companion object {
        const val KEY_INSTALLATION = "installation_id"
        const val KEY_SESSION = "session"
        const val KEY_GUEST_SAVED = "guest_saved"
        const val KEY_APPLICATION_DRAFTS = "application_drafts"
        const val KEY_NOTIFICATION_SECRET = "notification_link_secret"
        const val KEY_OCCURRENCES = "occurrences"
        const val KEY_PRIVACY_CONSENT = "privacy_consent"
        const val KEY_BOOKINGS = "bookings_offline"
        const val MANIFEST_PREFIX = "checkin_manifest_"
        const val KEY_ALIAS = "incitta_session_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
