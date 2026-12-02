package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.fabiodalez.incitta.data.ApiException
import it.fabiodalez.incitta.data.AttendanceState
import it.fabiodalez.incitta.data.CommunityApi
import it.fabiodalez.incitta.data.communityFailureMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal data class AttendanceUi(
    /** La data di cui si mostra il riquadro; `null` quando nessuna scheda evento lo sta mostrando. */
    val occurrenceId: Long? = null,
    val data: AttendanceState? = null,
    val busy: Boolean = false,
    val error: String? = null,
    /** Il server non ha «Chi ci va» per questa data (404): il riquadro non si mostra. */
    val unavailable: Boolean = false,
)

/*
 * «Chi ci va», il riquadro in fondo alla scheda di un evento: quante persone
 * della community vanno a quella data, chi sono, e il pulsante «Ci vado».
 *
 * Non è una schermata con una voce di navigazione sua: sta dentro la scheda
 * evento, che il guscio apre e chiude senza `NavHost`. Per questo il
 * ViewModel è uno solo per l'attività e segue la data mostrata: `show` lo
 * punta su una data (e sulla sessione di chi guarda), `hide` lo svuota e
 * annulla le chiamate quando la scheda si chiude. Dopo una rotazione `show`
 * arriva di nuovo con la stessa data e non succede niente.
 */
internal class CommunityAttendanceViewModel(
    private val community: (String?) -> CommunityApi,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(AttendanceUi(occurrenceId = saved[OCCURRENCE], error = saved[ERROR]))
    val state: StateFlow<AttendanceUi> = _state.asStateFlow()

    /** Un segnale ogni volta che la partecipazione cambia: il guscio rilegge l'account. */
    private val outbox = Channel<Unit>(Channel.BUFFERED)
    val changes: Flow<Unit> = outbox.receiveAsFlow()

    private var api: CommunityApi? = null
    private var token: String? = null
    private var started = false
    private var reading: Job? = null
    private var acting: Job? = null

    private fun set(change: (AttendanceUi) -> AttendanceUi) {
        val after = change(_state.value)
        _state.value = after
        saved[OCCURRENCE] = after.occurrenceId
        saved[ERROR] = after.error
    }

    /** La scheda di una data è davanti alla persona. La stessa data con la stessa sessione (una rotazione) non rilegge. */
    fun show(occurrenceId: Long, token: String?) {
        val same = _state.value.occurrenceId == occurrenceId
        if (started && same && this.token == token) return
        val restored = !started && same
        started = true
        this.token = token
        api = community(token)
        reading?.cancel()
        acting?.cancel()
        /* Rinato dallo stato salvato per la stessa data: l'esito che si stava leggendo resta finché non arriva la risposta. */
        set { AttendanceUi(occurrenceId = occurrenceId, error = if (restored) it.error else null) }
        load(keepError = restored)
    }

    /** La scheda si è chiusa: niente resta in viaggio. */
    fun hide() {
        reading?.cancel()
        acting?.cancel()
        started = false
        set { AttendanceUi() }
    }

    fun retry() = load(keepError = false)

    private fun load(keepError: Boolean) {
        val api = api ?: return
        val id = _state.value.occurrenceId ?: return
        reading?.cancel()
        if (!keepError) set { it.copy(error = null) }
        reading = viewModelScope.launch {
            try {
                val data = api.attendance(id)
                set { it.copy(data = data, error = if (keepError) it.error else null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiException && e.status == 404) set { it.copy(unavailable = true) } else set { it.copy(error = communityFailureMessage(e)) }
            }
        }
    }

    /** «Ci vado» o il passo indietro. Un secondo tocco mentre il primo è in viaggio non parte. */
    fun toggle() {
        val api = api ?: return
        val current = _state.value
        val id = current.occurrenceId ?: return
        val going = current.data?.going ?: return
        if (current.busy) return
        set { it.copy(busy = true, error = null) }
        acting = viewModelScope.launch {
            try {
                api.setAttendance(id, !going)
                /* Il cambio è fatto: il guscio rilegge account e salvati anche se la rilettura qui sotto non riesce, come prima. */
                outbox.trySend(Unit)
                val data = api.attendance(id)
                set { it.copy(data = data) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                set { it.copy(error = communityFailureMessage(e)) }
            } finally {
                set { it.copy(busy = false) }
            }
        }
    }

    private companion object {
        const val OCCURRENCE = "occurrence"
        const val ERROR = "error"
    }
}
