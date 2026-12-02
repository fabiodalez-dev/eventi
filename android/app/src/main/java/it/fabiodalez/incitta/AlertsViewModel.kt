package it.fabiodalez.incitta

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.fabiodalez.incitta.data.AppRepository
import it.fabiodalez.incitta.data.requestFailureMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Gli avvisi che la persona ha chiesto, e quali richieste sono in viaggio. */
data class AlertsUiState(
    /** 13. Le date esaurite per cui aspetta che torni un posto. */
    val availability: Set<Long> = emptySet(),
    /** Le date per cui aspetta l'apertura delle prenotazioni. */
    val openings: Set<Long> = emptySet(),
    /** Gli eventi passati di cui aspetta la prossima edizione. */
    val editions: Set<Long> = emptySet(),
    /** Le date con una richiesta in corso: il loro pulsante non si tocca due volte. */
    val busy: Set<Long> = emptySet(),
    val editionBusy: Boolean = false,
)

/**
 * Quello che gli avvisi hanno da dire alla persona. Lo mostra chi tiene la
 * barra dei messaggi (`MainViewModel`, tramite `InCittaApp`); con `signIn` si
 * va prima alla scheda del profilo, perché l'avviso vuole un account.
 */
data class AlertsEvent(val message: String, val signIn: Boolean = false)

/*
 * «Avvisami»: quando torna un posto, quando aprono le prenotazioni, quando
 * esce la prossima edizione. Era dentro `MainViewModel`; è la prima area
 * uscita di lì perché è la meno intrecciata: cinque campi letti in un punto
 * solo della scheda evento, tre pulsanti, e verso il resto dell'app due sole
 * cose (un messaggio, e «accedi» per chi è ospite). Biglietti e mappa
 * cambiano invece scheda, dettaglio aperto e cronologia del tasto indietro.
 *
 * Segue la sessione da sé: a ogni cambio (accesso, uscita, 401) butta gli
 * avvisi di prima e, se c'è qualcuno, rilegge i suoi.
 */
class AlertsViewModel internal constructor(
    private val repository: AppRepository,
    private val texts: AppTexts,
) : ViewModel() {
    private val _state = MutableStateFlow(AlertsUiState())
    val state: StateFlow<AlertsUiState> = _state.asStateFlow()

    private val outbox = Channel<AlertsEvent>(Channel.BUFFERED)
    val events: Flow<AlertsEvent> = outbox.receiveAsFlow()

    init {
        viewModelScope.launch {
            repository.session.map { it?.token }.distinctUntilChanged().collect { token ->
                _state.value = AlertsUiState()
                if (token != null) refresh()
            }
        }
    }

    /** Rilegge i tre elenchi; lo chiede anche la scheda evento quando si apre. Senza rete resta quello che c'era. */
    fun refresh() {
        val token = repository.session.value?.token ?: return
        viewModelScope.launch {
            try {
                val alerts = repository.availabilityAlerts()
                val openings = repository.openingAlerts()
                val editions = repository.editionAlerts()
                if (repository.session.value?.token == token) _state.update { it.copy(availability = alerts, openings = openings, editions = editions) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
            }
        }
    }

    /* 13. Avvisami se tornano disponibili. */
    fun toggleAvailability(occurrenceId: Long) = toggleDate(
        occurrenceId, R.string.alert_login, R.string.alert_on_done,
        active = { occurrenceId !in it.availability },
        send = { repository.setAvailabilityAlert(occurrenceId, it) },
        store = { state, active -> state.copy(availability = if (active) state.availability + occurrenceId else state.availability - occurrenceId) },
    )

    /* Avvisami quando aprono le prenotazioni. */
    fun toggleOpening(occurrenceId: Long) = toggleDate(
        occurrenceId, R.string.opening_alert_login, R.string.opening_alert_on_done,
        active = { occurrenceId !in it.openings },
        send = { repository.setOpeningAlert(occurrenceId, it) },
        store = { state, active -> state.copy(openings = if (active) state.openings + occurrenceId else state.openings - occurrenceId) },
    )

    private fun toggleDate(
        occurrenceId: Long,
        loginText: Int,
        onText: Int,
        active: (AlertsUiState) -> Boolean,
        send: suspend (Boolean) -> Unit,
        store: (AlertsUiState, Boolean) -> AlertsUiState,
    ) {
        val token = repository.session.value?.token
        if (token == null) { outbox.trySend(AlertsEvent(texts(loginText), signIn = true)); return }
        if (occurrenceId in _state.value.busy) return
        val wanted = active(_state.value)
        _state.update { it.copy(busy = it.busy + occurrenceId) }
        viewModelScope.launch {
            try {
                send(wanted)
                if (repository.session.value?.token == token) {
                    _state.update { store(it, wanted) }
                    outbox.trySend(AlertsEvent(texts(if (wanted) onText else R.string.alert_off_done)))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                outbox.trySend(AlertsEvent(requestFailureMessage(error)))
            } finally {
                _state.update { it.copy(busy = it.busy - occurrenceId) }
            }
        }
    }

    /* Avvisami della prossima edizione. */
    fun toggleEdition(eventId: Long) {
        val token = repository.session.value?.token
        if (token == null) { outbox.trySend(AlertsEvent(texts(R.string.edition_alert_login), signIn = true)); return }
        if (_state.value.editionBusy) return
        val wanted = eventId !in _state.value.editions
        _state.update { it.copy(editionBusy = true) }
        viewModelScope.launch {
            try {
                repository.setEditionAlert(eventId, wanted)
                if (repository.session.value?.token == token) {
                    _state.update { it.copy(editions = if (wanted) it.editions + eventId else it.editions - eventId) }
                    outbox.trySend(AlertsEvent(texts(if (wanted) R.string.edition_alert_on_done else R.string.alert_off_done)))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                outbox.trySend(AlertsEvent(requestFailureMessage(error)))
            } finally {
                _state.update { it.copy(editionBusy = false) }
            }
        }
    }
}
