package it.fabiodalez.incitta.data

/**
 * Il punto in cui un 401 diventa la fine della sessione.
 *
 * La specifica dice che un 401 elimina la sessione locale, ma i client HTTP
 * nascono in decine di punti (ogni pannello ne crea uno, la gestione e la
 * redazione hanno i loro) e non conoscono `AppRepository`: finora lo facevano
 * soltanto i salvati e la rilettura del profilo, mentre il resto mostrava
 * «la sessione è scaduta» e lasciava tutto com'era. Qui `ApiClient` dice quale
 * token il server ha rifiutato, e chi tiene la sessione decide: la chiude se
 * è ancora quella, non fa nulla se nel frattempo ne è entrata un'altra.
 *
 * Ascolta uno solo, l'ultimo che si è registrato: l'`AppRepository` vivo.
 * Uno precedente (di un'attività ormai chiusa) non deve ripulire una seconda
 * volta lo stesso telefono.
 */
internal class SessionExpiry {
    @Volatile private var listener: ((String) -> Unit)? = null

    /** Chi tiene la sessione; chiamato dal thread della rete, con il token rifiutato. */
    fun listen(listener: (token: String) -> Unit) { this.listener = listener }

    /** Il server ha risposto 401 a una richiesta partita con questo token. */
    fun report(token: String) { listener?.invoke(token) }

    companion object {
        /** Il segnale dell'app: lo usa ogni `ApiClient` che non ne riceve un altro. */
        val shared = SessionExpiry()
    }
}
