package it.fabiodalez.incitta

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import it.fabiodalez.incitta.data.ApiClient
import it.fabiodalez.incitta.data.AppRepository
import it.fabiodalez.incitta.data.CarpoolApi
import it.fabiodalez.incitta.data.CollectionsApi
import it.fabiodalez.incitta.data.CommunityApi
import it.fabiodalez.incitta.data.LocalStore
import it.fabiodalez.incitta.data.SavedSearchesApi
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.SessionExpiry
import it.fabiodalez.incitta.data.SessionKeeper
import it.fabiodalez.incitta.data.editorial.EditorialGraph
import it.fabiodalez.incitta.data.management.ApplicationDrafts
import it.fabiodalez.incitta.data.management.LocalManagementStore
import it.fabiodalez.incitta.data.management.ManagementGraph
import kotlinx.coroutines.flow.StateFlow

/*
 * Le dipendenze dell'app, in un posto solo e scritte a mano: niente Hilt né
 * Koin, perché sono poche e così si leggono tutte in una pagina.
 *
 * Fino alla 1.32.0 ogni pannello costruiva il suo `ApiClient` e il suo
 * `LocalStore` (33 e 52 punti), alcuni nel corpo di un composable: a ogni
 * ricomposizione un oggetto nuovo e una decifratura con la chiave del
 * Keystore. E di `AppRepository` ce n'erano due, quello di `MainViewModel` e
 * quello del widget, con il secondo che si prendeva il segnale del 401 al
 * posto del primo.
 *
 * Ora c'è UN `LocalStore` (con la sessione decifrata una volta e tenuta in
 * memoria), UN `ApiClient`, UN `SessionKeeper` e UN `AppRepository` per
 * processo. Quello che dipende dalla sessione (gestione, redazione, le API
 * dei pannelli che vogliono il token) non è un'istanza ma una fabbrica.
 *
 * - I composable lo leggono con [appContainer].
 * - Servizi, widget, receiver e gli `object` che ricevono un `Context` lo
 *   leggono con [Context.appContainer].
 * - Tutto nasce alla prima richiesta (`lazy`): un widget che si aggiorna con
 *   l'app chiusa costruisce solo quello che usa.
 */
internal class AppContainer private constructor(
    private val app: Context,
    original: AppContainer?,
    apiOverride: ApiClient?,
) {
    constructor(context: Context) : this(context.applicationContext, null, null)

    /** L'unico `LocalStore`: preferenze cifrate, sessione compresa. */
    val store: LocalStore = original?.store ?: LocalStore(app)

    /*
     * Il segnale del 401. Quello dell'app è `SessionExpiry.shared`, lo stesso
     * che usa un `ApiClient` creato senza dirgli altro (i client con il server
     * finto dei test strumentati): chi ascolta è l'`AppRepository` qui sotto.
     * Un contenitore derivato per un test ne ha uno suo, per non togliere
     * l'ascolto a quello dell'app.
     */
    private val expiry: SessionExpiry = if (original == null) SessionExpiry.shared else SessionExpiry()

    /** L'unico client HTTP verso l'API. */
    val api: ApiClient by lazy { apiOverride ?: ApiClient(store.installationId, expiry = expiry) }

    /** Chi tiene la sessione in memoria e decide come cambia; si scrive solo passando da qui. */
    val sessions: SessionKeeper by lazy { original?.sessions ?: SessionKeeper(store) }

    /** La sessione da osservare: i composable con `collectAsStateWithLifecycle`, il resto con `.value`. */
    val session: StateFlow<Session?> get() = sessions.session

    /** Le bozze dei moduli di registrazione (Q2): un solo quaderno, per il modulo e per l'accesso. */
    val applicationDrafts: ApplicationDrafts by lazy {
        original?.applicationDrafts ?: ApplicationDrafts.create(store, app.cacheDir) { session.value?.user?.id }
    }

    /** I testi di `res/values` per chi non è un composable (`MainViewModel`). */
    val texts: AppTexts = AppTexts { id, args -> app.getString(id, *args) }

    val repository: AppRepository by lazy {
        AppRepository(store, api, sessions, applicationDrafts, expiry, "${Build.MANUFACTURER} ${Build.MODEL}".trim())
    }

    /** La gestione di locali e organizzazioni: un repository per sessione, chiuso al cambio di account. */
    val management: ManagementGraph by lazy { ManagementGraph(api, LocalManagementStore(store), app.cacheDir) }

    /** La redazione: un repository per sessione, buttato (con il suo sblocco) al cambio di account. */
    val editorial: EditorialGraph by lazy { EditorialGraph(api) }

    /* Le API dei pannelli pubblici che vogliono il token: nascono per la sessione che le chiede. */
    private val avatars by lazy { it.fabiodalez.incitta.data.PhoneAvatars(app) }
    fun community(token: String?): CommunityApi = CommunityApi(api, token, avatars)

    /** Il passaggio del codice da WhatsApp all'app, per il ViewModel della community che non ha un `Context`. */
    val whatsappHandshake: it.fabiodalez.incitta.community.WhatsappHandshake by lazy { it.fabiodalez.incitta.community.PhoneWhatsappHandshake(app) }
    fun carpool(token: String): CarpoolApi = CarpoolApi(api, token, store)
    fun collections(token: String?): CollectionsApi = CollectionsApi(api, token)
    fun polls(token: String?): it.fabiodalez.incitta.data.PollsApi = it.fabiodalez.incitta.data.PollsApi(api, token)
    fun savedSearches(token: String): SavedSearchesApi = SavedSearchesApi(api, token)

    /**
     * Per i test: lo stesso telefono (preferenze, sessione, bozze) con un
     * altro client, di solito uno con il server finto. Si passa alle
     * schermate con `CompositionLocalProvider(LocalAppContainer provides …)`.
     */
    fun withApi(api: ApiClient): AppContainer = AppContainer(app, this, api)
}

/** I testi dell'app per chi non ha un `Context`: nei test basta una funzione. */
internal fun interface AppTexts {
    fun format(id: Int, args: Array<out Any>): String
}

internal operator fun AppTexts.invoke(id: Int, vararg args: Any): String = format(id, args)

/** Registrata nel manifest: esiste per tenere il contenitore, che vive quanto il processo. */
class InCittaApplication : Application() {
    internal val container: AppContainer by lazy { AppContainer(this) }
}

/** Il contenitore dell'app da un `Context` qualunque (attività, servizio, widget, `applicationContext`). */
internal val Context.appContainer: AppContainer
    get() = (applicationContext as? InCittaApplication)?.container
        ?: error("L'applicazione non è InCittaApplication: controlla android:name nel manifest.")

/**
 * Il contenitore per i composable. `MainActivity` fornisce quello dell'app;
 * una prova ne fornisce uno finto con `CompositionLocalProvider`. Chi non
 * fornisce nulla (le prove che fanno `setContent` su una `ComponentActivity`)
 * riceve quello dell'applicazione, che è quella vera anche nei test.
 */
internal val LocalAppContainer = staticCompositionLocalOf<AppContainer?> { null }

@Composable
@ReadOnlyComposable
internal fun appContainer(): AppContainer = LocalAppContainer.current ?: LocalContext.current.appContainer
