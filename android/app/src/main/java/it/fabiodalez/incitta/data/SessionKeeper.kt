package it.fabiodalez.incitta.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Dove la sessione resta fra un avvio e l'altro: nell'app è `LocalStore`, che la cifra. */
internal interface SessionStorage {
    fun readSession(): Session?
    fun writeSession(session: Session)
    fun clearSession()
}

/**
 * La sessione in memoria e le regole con cui cambia, in un posto solo e senza
 * Android, così si provano.
 *
 * - Chi rilegge il profilo aggiorna l'utente solo se la sessione è ancora
 *   quella della richiesta, e scrive su disco solo se l'utente è cambiato
 *   davvero: la rilettura periodica trova quasi sempre lo stesso profilo, e
 *   ogni scrittura costa una cifratura con la chiave del Keystore.
 * - Un 401 chiude la sessione solo se il token rifiutato è quello di adesso:
 *   una risposta in ritardo per la sessione di prima non tocca quella nuova,
 *   e dieci 401 insieme la chiudono una volta sola.
 *
 * - La memoria cambia PRIMA delle pulizie. Chiudere o cambiare la sessione
 *   mette in moto cose fuori di qui (`LocalStore` scollega il calendario del
 *   telefono, spegne le push, butta biglietti e letture in attesa), e altro
 *   codice gira intanto su altri thread confrontando il suo token con
 *   `session.value`: la sincronizzazione del calendario, la registrazione
 *   delle push, il servizio delle notifiche. Se la memoria cambiasse dopo,
 *   in quella finestra un lavoro partito per l'account di prima passerebbe
 *   il controllo a pulizia già fatta, e riscriverebbe i suoi dati dopo
 *   l'uscita. Così invece chi controlla dopo l'inizio della pulizia trova
 *   già la sessione nuova (o nessuna).
 *
 * I metodi sono sincronizzati perché il 401 arriva dal thread della rete
 * mentre accesso e uscita partono dall'interfaccia.
 */
internal class SessionKeeper(private val storage: SessionStorage) {
    private val state = MutableStateFlow(storage.readSession())
    val session: StateFlow<Session?> = state.asStateFlow()

    /** Una sessione nuova: accesso, o scambio del collegamento arrivato per posta. */
    @Synchronized fun accept(session: Session) {
        val before = state.value
        state.value = session
        try {
            storage.writeSession(session)
        } catch (error: Throwable) {
            /* Non si è riusciti a scriverla (la cifratura passa dal Keystore): in memoria torna quella di prima, come se l'accesso non fosse avvenuto. */
            state.value = before
            throw error
        }
    }

    /**
     * Il profilo riletto dal server per la sessione `token`. Falso se nel
     * frattempo la sessione è cambiata o il profilo è di un altro account:
     * allora non si tocca nulla.
     */
    @Synchronized fun updateUser(token: String, user: User): Boolean {
        val current = state.value ?: return false
        if (current.token != token || current.user.id != user.id) return false
        if (current.user == user) return true
        val updated = current.copy(user = user)
        storage.writeSession(updated)
        state.value = updated
        return true
    }

    /** Uscita, eliminazione dell'account, o il momento prima di un nuovo accesso. */
    @Synchronized fun close() {
        state.value = null
        storage.clearSession()
    }

    /**
     * Il server ha rifiutato `token`: vero se era la sessione di adesso, che
     * così si chiude, e allora `afterClose` (la pulizia di bozze e salvati)
     * gira subito, dentro lo stesso blocco. Fuori dal blocco un accesso
     * partito intanto dall'interfaccia poteva entrare fra la chiusura e la
     * pulizia, e la pulizia, arrivata dopo, cancellava le bozze dell'account
     * appena entrato. Qui `accept` aspetta che la pulizia sia finita.
     */
    @Synchronized fun expire(token: String, afterClose: () -> Unit = {}): Boolean {
        if (state.value?.token != token) return false
        close()
        afterClose()
        return true
    }
}
