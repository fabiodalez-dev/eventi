package it.fabiodalez.incitta.data

/**
 * Quello che `AppRepository` chiede alla memoria del telefono, e niente di
 * più: nell'app è `LocalStore` (preferenze cifrate con la chiave del
 * Keystore, quindi solo su un telefono), nei test una memoria finta. Le altre
 * cose che `LocalStore` conserva (posizione, letture del controllo ingressi,
 * richieste di WhatsApp e passaggi, bozze, segreto delle notifiche) restano
 * fuori: le usano altri, non il repository.
 */
internal interface AppStorage : SessionStorage {
    /* I salvati di chi non è collegato. */
    fun guestSavedIds(): Set<Long>
    fun setGuestSaved(ids: Set<Long>)

    /* L'ultimo elenco degli eventi, per aprire l'app senza rete. */
    fun cachedOccurrences(): List<Occurrence>
    fun cacheOccurrences(items: List<Occurrence>)

    /* I biglietti per quando manca la rete, solo per la persona che li ha scaricati. */
    fun writeBookings(entry: StoredBookings)
    fun readBookings(userId: Long): StoredBookings?

    fun privacyConsent(): Boolean?
    fun setPrivacyConsent(accepted: Boolean)

    /* Il verificatore PKCE del collegamento spedito per posta. */
    fun readMagicVerifier(): String?
    fun writeMagicVerifier(value: String)
    fun clearMagicVerifier()

    /* Tema e vista degli elenchi di questo dispositivo, anche da ospite. */
    fun guestAppearance(): String
    fun setGuestAppearance(value: String)
    fun cardLayout(): String?
    fun setCardLayout(value: String)
}
