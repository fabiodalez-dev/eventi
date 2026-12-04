package it.fabiodalez.incitta.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update

/*
 * Quando l'app rilegge profilo e salvati dal server.
 *
 * Fino alla 1.32.0 lo faceva ogni 30 secondi per tutto il tempo in cui restava
 * aperta: `GET /me` più tutte le pagine dei salvati, 120 volte l'ora, e a ogni
 * giro la sessione cifrata veniva riscritta. Quello che serve è accorgersi di
 * un cambiamento fatto altrove (il tema o la vista scelti dal sito, un ruolo
 * appena dato, l'indirizzo confermato dal browser, un evento salvato dal
 * computer), e i momenti in cui può essere successo sono tre:
 *
 * - l'app torna in primo piano (`ON_START`): è il caso di chi conferma
 *   l'indirizzo nel browser o cambia qualcosa dal sito e poi riapre l'app;
 * - arriva una notifica push dell'app per questo account: il server ha appena
 *   detto che qualcosa è cambiato;
 * - sono passati alcuni minuti con l'app aperta, per tutto il resto.
 */

/** Ogni quanto si rilegge con l'app aperta e nessun altro segnale. */
internal const val SESSION_SYNC_INTERVAL_MILLIS = 5 * 60_000L

/** Le notifiche push arrivate per l'account collegato che possono aver cambiato profilo o salvati. */
internal object SessionSync {
    val pushes = MutableStateFlow(0L)

    fun pushArrived() { pushes.update { it + 1 } }
}

/**
 * Vero per le notifiche dell'app (eventi, avvisi a chi gestisce, ruoli), che
 * arrivano senza `notification_id`. Quelle della community lo portano sempre:
 * sono messaggi e richieste di passaggio, anche molti di fila, e il loro
 * contatore si aggiorna già per conto suo (`CommunityUpdates`).
 */
internal fun pushConcernsSession(data: Map<String, String>): Boolean = data["notification_id"].isNullOrEmpty()

/**
 * Rilegge subito, poi a ogni nuovo valore di `signals` e comunque ogni
 * `intervalMillis`. Va lanciata dentro `repeatOnLifecycle(STARTED)`: così
 * «subito» è il ritorno in primo piano, e in secondo piano non gira nulla.
 * Un segnale che arriva mentre una rilettura è in corso la fa ripartire: le
 * richieste di prima si annullano con la coroutine.
 */
internal suspend fun keepSessionSynchronized(
    signals: Flow<*>,
    intervalMillis: Long = SESSION_SYNC_INTERVAL_MILLIS,
    synchronize: suspend () -> Unit,
) {
    signals.collectLatest {
        while (true) {
            synchronize()
            delay(intervalMillis)
        }
    }
}
