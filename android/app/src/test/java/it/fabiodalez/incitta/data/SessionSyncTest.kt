package it.fabiodalez.incitta.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/* Quando l'app rilegge profilo e salvati: al ritorno in primo piano, dopo una push dell'app, e poi ogni qualche minuto. Con l'orologio finto del test. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionSyncTest {
    @Test fun itReadsAtOnceThenAfterAPushAndEveryFewMinutes() = runTest {
        val pushes = MutableStateFlow(0L)
        var reads = 0
        val foreground = launch { keepSessionSynchronized(pushes) { reads++ } }

        /* L'app è appena tornata in primo piano. */
        runCurrent()
        assertEquals(1, reads)

        /* Ogni 30 secondi qui ci sarebbero già state nove riletture. */
        advanceTimeBy(SESSION_SYNC_INTERVAL_MILLIS - 1)
        runCurrent()
        assertEquals(1, reads)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, reads)

        /* Una push dell'app: si rilegge subito, e i minuti si contano da lì. */
        advanceTimeBy(60_000)
        pushes.value = 1
        runCurrent()
        assertEquals(3, reads)
        advanceTimeBy(SESSION_SYNC_INTERVAL_MILLIS - 1)
        runCurrent()
        assertEquals(3, reads)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(4, reads)

        /* In secondo piano (`repeatOnLifecycle` annulla il blocco) non gira più nulla. */
        foreground.cancel()
        advanceTimeBy(SESSION_SYNC_INTERVAL_MILLIS * 3)
        runCurrent()
        assertEquals(4, reads)
    }

    @Test fun theIntervalIsMinutesNotSeconds() {
        assertTrue(SESSION_SYNC_INTERVAL_MILLIS >= 3 * 60_000L)
    }

    @Test fun onlyTheNoticesOfTheAppAskForAReading() {
        /* `AppPush`: un evento salvato che cambia, un avviso a chi gestisce. */
        assertTrue(pushConcernsSession(mapOf("type" to "event_updated", "user_id" to "7", "url" to "https://esempio.it/eventi/jazz")))
        assertTrue(pushConcernsSession(mapOf("type" to "management", "notification_id" to "")))
        /* `CommunityPush`: messaggi e passaggi, anche molti di fila. */
        assertFalse(pushConcernsSession(mapOf("type" to "carpool_message", "user_id" to "7", "notification_id" to "9c1d")))
    }
}
