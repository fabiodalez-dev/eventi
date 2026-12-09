package it.fabiodalez.incitta

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.fragment.app.FragmentActivity
import it.fabiodalez.incitta.ui.InCittaApp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers

/*
 * Una FragmentActivity (che è una ComponentActivity) perché lo sblocco della
 * redazione usa il BiometricPrompt di androidx, che vuole i fragment.
 */
class MainActivity : FragmentActivity() {
    private val viewModel: MainViewModel by viewModels { MainViewModel.Factory }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                if (it.fabiodalez.incitta.calendar.NativeCalendar.enabled(applicationContext)) {
                    it.fabiodalez.incitta.calendar.NativeCalendar.refresh(applicationContext)
                } else it.fabiodalez.incitta.calendar.NativeCalendar.disconnect(applicationContext)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSharedPreferences("network_diagnostics", MODE_PRIVATE).edit().clear().apply()
        enableEdgeToEdge()
        it.fabiodalez.incitta.notifications.PushRegistration.refresh(applicationContext)
        /*
         * Una rotazione ricrea l'attività con lo stesso intent: il link è già
         * stato aperto, e riaprirlo porterebbe via da dove si è andati dopo.
         */
        @Suppress("DEPRECATION")
        if (lastNonConfigurationInstance == null) handleIntent(intent)
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalAppContainer provides appContainer) { InCittaApp(viewModel) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        /*
         * Un intent di una notifica per un'altra persona non si apre. E
         * l'indirizzo interno degli avvisi a chi gestisce (P12) e delle
         * schermate dell'account (Q3, `incitta://gestione/…`) si apre solo con
         * il segreto che mettono le notifiche dell'app: un'altra app può
         * mandare qui un intent esplicito, ma non lo conosce.
         */
        if (!it.fabiodalez.incitta.notifications.NotificationLinkProof.accepts(this, intent)) return
        val uri = intent.data ?: return
        /*
         * R14: una pagina del pannello della redazione (`/admin/…`) si apre
         * nell'area nativa solo da una notifica di questa app per la persona
         * collegata; da un'altra app (un intent esplicito, il manifest non
         * dichiara `/admin`) va nel browser, con l'accesso del sito.
         */
        if (it.fabiodalez.incitta.data.editorial.EditorialDestination.parse(uri.toString(), BuildConfig.API_BASE_URL) != null) {
            if (it.fabiodalez.incitta.notifications.NotificationLinkProof.proven(this, intent)) viewModel.openCommunityDestination(uri.toString())
            else openInBrowser(uri)
            return
        }
        /* Un avviso o un collegamento della gestione apre la schermata nativa invece del browser. */
        if(it.fabiodalez.incitta.data.CommunityDestination.parse(uri.toString(), BuildConfig.API_BASE_URL) != null ||
            it.fabiodalez.incitta.data.management.ManagementDestination.parse(uri.toString(), BuildConfig.API_BASE_URL) != null) {
            viewModel.openCommunityDestination(uri.toString())
            return
        }
        when {
            uri.scheme == "incitta" && uri.host == "account" -> openTab(AppTab.ACCOUNT)
            uri.scheme == "incitta" && uri.host == "auth" && uri.path == "/verify-email" ->
                uri.getQueryParameter("url")?.takeIf(String::isNotBlank)?.let(viewModel::confirmEmailLink)
            uri.scheme == "incitta" && uri.host == "auth" -> {
                uri.getQueryParameter("token")?.takeIf(String::isNotBlank)?.let(viewModel::exchangeMagicToken)
            }
            uri.host == "eventi.fabiodalez.it" || uri.host == android.net.Uri.parse(BuildConfig.API_BASE_URL).host -> {
                val rawParts = uri.pathSegments
                val parts = if (rawParts.size > 1 && rawParts[1] in setOf("eventi", "locali", "mappa", "calendario")) rawParts.drop(1) else rawParts
                when {
                    it.fabiodalez.incitta.data.isWebOnlyLink(parts) -> openInBrowser(uri)
                    /* Q1: «Proponi un evento» ha la sua schermata nell'app, anche da ospite. */
                    parts == listOf("proponi-evento") -> viewModel.openSubmission()
                    uri.scheme == "https" && parts == listOf("app", "auth", "magic") ->
                        uri.getQueryParameter("token")?.takeIf(String::isNotBlank)?.let(viewModel::exchangeMagicToken)
                    parts.firstOrNull() == "il-mio-feed" || parts.firstOrNull() == "notifiche" -> openTab(AppTab.ACCOUNT)
                    parts.firstOrNull() == "locali" && parts.size >= 2 -> viewModel.openVenueSlug(parts[1], fromLink = true)
                    parts.firstOrNull() == "organizzatori" && parts.size == 2 -> viewModel.openCommunityDestination(uri.toString())
                    it.fabiodalez.incitta.data.CollectionsRoutes.tokenFrom(parts) != null ->
                        viewModel.openSharedCollection(requireNotNull(it.fabiodalez.incitta.data.CollectionsRoutes.tokenFrom(parts)), fromLink = true)
                    it.fabiodalez.incitta.data.PollsRoutes.tokenFrom(parts) != null ->
                        viewModel.openPoll(requireNotNull(it.fabiodalez.incitta.data.PollsRoutes.tokenFrom(parts)), fromLink = true)
                    parts.firstOrNull() == "mappa" -> openTab(AppTab.MAP)
                    parts.firstOrNull() == "calendario" -> openTab(AppTab.CALENDAR)
                    parts.firstOrNull() == "biglietti" -> openTab(AppTab.TICKETS)
                    // Il riepilogo del lunedì (saved_weekly) porta ai salvati; le serate hanno la loro schermata.
                    it.fabiodalez.incitta.data.personalDestination(parts) == it.fabiodalez.incitta.data.PersonalDestination.SAVED -> openTab(AppTab.SAVED)
                    it.fabiodalez.incitta.data.personalDestination(parts) == it.fabiodalez.incitta.data.PersonalDestination.ATTENDED -> openTab(AppTab.ATTENDED)
                    parts.take(2) == listOf("eventi", "tag") && parts.size >= 3 ->
                        viewModel.openTabLink { viewModel.browseTag(it.fabiodalez.incitta.data.Tag(slug = parts[2], name = parts[2])) }
                    parts.take(2) == listOf("eventi", "categoria") && parts.size >= 3 -> viewModel.openTabLink { viewModel.browseCategory(parts[2]) }
                    parts == listOf("eventi", "oggi") -> openTab(AppTab.HOME) { viewModel.refresh(it.fabiodalez.incitta.data.EventFilter.TODAY) }
                    parts == listOf("eventi", "domani") -> openTab(AppTab.HOME) { viewModel.refresh(it.fabiodalez.incitta.data.EventFilter.TOMORROW) }
                    parts == listOf("eventi", "weekend") -> openTab(AppTab.HOME) { viewModel.refresh(it.fabiodalez.incitta.data.EventFilter.WEEKEND) }
                    parts == listOf("eventi", "gratis") -> openTab(AppTab.HOME) { viewModel.refresh(it.fabiodalez.incitta.data.EventFilter.FREE) }
                    parts.firstOrNull() == "eventi" && parts.size == 3 && parts[2].toIntOrNull()?.let { it > 0 } == true -> viewModel.openDate(parts[1], parts[2].toInt(), fromLink = true)
                    parts.firstOrNull() == "eventi" && parts.size >= 2 -> viewModel.openSlug(parts[1], fromLink = true)
                    else -> openInBrowser(uri)
                }
            }
        }
    }

    private fun openTab(tab: AppTab, then: () -> Unit = {}) = viewModel.openTabLink { viewModel.selectTab(tab); then() }

    /* Un ACTION_VIEW qualsiasi tornerebbe qui: il sito è verificato come nostro. */
    private fun openInBrowser(uri: Uri) {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org")).addCategory(Intent.CATEGORY_BROWSABLE)
        val preferred = packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val installed = packageManager.queryIntentActivities(probe, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }
        it.fabiodalez.incitta.data.pickBrowser(preferred, installed, packageName)?.let { browser ->
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(browser)) }
        }
    }
}
