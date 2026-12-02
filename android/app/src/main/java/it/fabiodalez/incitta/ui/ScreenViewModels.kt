package it.fabiodalez.incitta.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.util.UUID

/*
 * I ViewModel delle schermate che il guscio pubblico apre sopra le sue
 * schede (passaggi, community). Il guscio non ha un `NavHost`: le apre e le
 * chiude con uno stato (`carpoolRoute`, `communityRoute`), quindi senza
 * altro i loro ViewModel finirebbero nello store dell'attività e ci
 * resterebbero, con le chiamate in corso, fino alla chiusura dell'app.
 *
 * Qui ogni schermata aperta ha il suo store, tenuto da un ViewModel
 * dell'attività:
 * - una rotazione ricrea l'attività ma non questo ViewModel, quindi la
 *   schermata ritrova i suoi ViewModel con quello che stavano facendo;
 * - quando la schermata si chiude davvero (non per una rotazione) lo store
 *   si svuota: i ViewModel vengono chiusi e le chiamate in corso annullate;
 * - dopo la morte del processo lo store rinasce vuoto e i ViewModel si
 *   ricreano dal loro `SavedStateHandle`.
 *
 * Dentro `ScreenViewModels` la schermata mette il suo `NavHost`: le voci
 * della pila danno a ogni ViewModel il `SavedStateHandle` e lo chiudono
 * quando la voce esce dalla pila, come nella gestione e nella redazione.
 */
internal class ScreenStores : ViewModel() {
    private val stores = mutableMapOf<String, ViewModelStore>()

    fun store(id: String): ViewModelStore = stores.getOrPut(id) { ViewModelStore() }

    fun close(id: String) { stores.remove(id)?.clear() }

    override fun onCleared() {
        stores.values.forEach(ViewModelStore::clear)
        stores.clear()
    }
}

@Composable
internal fun ScreenViewModels(content: @Composable () -> Unit) {
    /* Salvato: dopo una rotazione la schermata ritrova lo store di prima; due aperture diverse non se lo contendono. */
    val id = rememberSaveable { UUID.randomUUID().toString() }
    val stores: ScreenStores = viewModel(factory = viewModelFactory { initializer { ScreenStores() } })
    val activity = LocalActivity.current
    val owner = remember(stores, id) {
        object : ViewModelStoreOwner { override val viewModelStore: ViewModelStore = stores.store(id) }
    }
    DisposableEffect(stores, id) {
        onDispose { if (activity?.isChangingConfigurations != true) stores.close(id) }
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

/** Il ViewModel di una voce della pila, con il suo `SavedStateHandle` (che porta anche gli argomenti della rotta). */
@Composable
internal inline fun <reified VM : ViewModel> screenViewModel(key: String? = null, crossinline create: (SavedStateHandle) -> VM): VM =
    viewModel(key = key, factory = viewModelFactory { initializer { create(createSavedStateHandle()) } })

/**
 * Dice a un ViewModel quando la sua schermata è davanti alla persona e
 * quando non lo è più. Una rotazione non conta: la schermata torna subito, e
 * il ViewModel non deve rileggere né dimenticare l'esito che stava mostrando.
 */
@Composable
internal fun ScreenPresence(model: Any, onShown: () -> Unit, onLeft: () -> Unit) {
    val activity = LocalActivity.current
    DisposableEffect(model) {
        onShown()
        onDispose { if (activity?.isChangingConfigurations != true) onLeft() }
    }
}
