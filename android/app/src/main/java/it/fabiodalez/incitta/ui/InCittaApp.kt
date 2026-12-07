package it.fabiodalez.incitta.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import it.fabiodalez.incitta.R
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.fabiodalez.incitta.AppTab
import it.fabiodalez.incitta.MainViewModel
import it.fabiodalez.incitta.supportsSponsoredBanner
import it.fabiodalez.incitta.data.offersAvailabilityAlert
import it.fabiodalez.incitta.data.offersOpeningAlert
import it.fabiodalez.incitta.data.offersPresence

@Composable
fun InCittaApp(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val container = it.fabiodalez.incitta.appContainer()
    /* Gli avvisi («avvisami») hanno il loro ViewModel, che vive con l'attività come quello principale. */
    val alerts: it.fabiodalez.incitta.AlertsViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        factory = viewModelFactory { initializer { it.fabiodalez.incitta.AlertsViewModel(container.repository, container.texts) } },
    )
    val alertState by alerts.state.collectAsStateWithLifecycle()
    /* I loro messaggi escono nella barra di tutti; da ospite si passa prima dal profilo. */
    LaunchedEffect(alerts, viewModel) {
        alerts.events.collect { event -> if (event.signIn) viewModel.requireSignIn(event.message) else viewModel.showMessage(event.message) }
    }
    /* Aprendo una scheda evento da un elenco si rileggono, come prima. */
    LaunchedEffect(alerts, viewModel) { viewModel.eventOpened.collect { alerts.refresh() } }
    InCittaTheme(light = state.appearance == "light") {
    androidx.compose.runtime.CompositionLocalProvider(LocalCardLayout provides state.cardLayout, LocalCardLayoutChange provides viewModel::setCardLayout, it.fabiodalez.incitta.ui.submission.LocalProposeEvent provides viewModel::openSubmission) {
        /* Salvato: una rotazione o la chiusura dell'app da parte del sistema riportano nella gestione, non nel profilo. */
        var managementOpen by androidx.compose.runtime.saveable.rememberSaveable(state.session?.token) { mutableStateOf(false) }
        var managementDestination by remember(state.session?.token) { mutableStateOf<it.fabiodalez.incitta.data.management.ManagementDestination?>(null) }
        /* Cambiando account il repository della gestione (e il ritentativo delle letture) della sessione vecchia si chiude. */
        LaunchedEffect(state.session?.token) { container.management.retain(state.session?.token) }
        /* La redazione nell'app (riga «Amministrazione» del profilo): salvata come la gestione; cambiando account si chiude e il suo sblocco si butta. */
        var editorialOpen by androidx.compose.runtime.saveable.rememberSaveable(state.session?.token) { mutableStateOf(false) }
        LaunchedEffect(state.session?.token) { container.editorial.retain(state.session?.token) }
        /* R14: un indirizzo `/admin/…` (avviso, collegamento dell'app) da aprire nell'area appena è sbloccata. */
        var editorialDestination by remember(state.session?.token) { mutableStateOf<it.fabiodalez.incitta.data.editorial.EditorialDestination?>(null) }
        var collectionsOpen by remember(state.session?.token) { mutableStateOf(false) }
        /*
         * Salvati: una rotazione (il manifest non dichiara `configChanges`) o
         * la chiusura dell'app da parte del sistema riportano sulla pagina
         * dell'organizzatore, nella community o nei passaggi, e non alla
         * scheda che c'era sotto. `returnCarpool` è il passaggio a cui
         * tornare dopo l'accesso o la verifica: senza, chi ruota lo schermo
         * sul modulo di accesso non ci tornerebbe più.
         */
        var organizerSlug by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
        var communityRoute by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
        var carpoolRoute by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
        var returnCarpool by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
        var communityTotal by remember(state.session?.token) { androidx.compose.runtime.mutableIntStateOf(0) }
        val communityRevision by it.fabiodalez.incitta.data.CommunityUpdates.revision.collectAsStateWithLifecycle()
        var tonightOpen by remember { mutableStateOf(false) }
        /*
         * Un link del sito arriva dove si stava lavorando: le aree aperte si
         * mettono da parte e tornano con «indietro». `areaStates` conserva
         * quello che c'era dentro (la pila e i moduli) finché sono da parte,
         * e lo dimentica appena si chiudono davvero.
         */
        val areaStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        var parkedAreas by androidx.compose.runtime.saveable.rememberSaveable(state.session?.token, stateSaver = OpenAreas.Saver) { mutableStateOf<OpenAreas?>(null) }
        var parkedDestination by remember(state.session?.token) { mutableStateOf<it.fabiodalez.incitta.data.management.ManagementDestination?>(null) }
        var areaOpening by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
        fun openAreas() = OpenAreas(managementOpen, editorialOpen, collectionsOpen, tonightOpen, organizerSlug, communityRoute, carpoolRoute)
        fun showAreas(areas: OpenAreas) {
            managementOpen = areas.management; editorialOpen = areas.editorial; collectionsOpen = areas.collections; tonightOpen = areas.tonight
            organizerSlug = areas.organizer; communityRoute = areas.community; carpoolRoute = areas.carpool
        }
        fun parkAreas() {
            if (parkedAreas == null && openAreas().any) { parkedAreas = openAreas(); parkedDestination = managementDestination }
            showAreas(OpenAreas()); managementDestination = null
        }
        fun returnToAreas() {
            parkedAreas?.let { areas -> showAreas(areas); managementDestination = parkedDestination }
            parkedAreas = null; parkedDestination = null
        }
        /* «Indietro» dalla community, dai passaggi o da un organizzatore aperti da un link sopra un'altra area. */
        fun returnFromDestination() { if (state.linkVisit.phase != it.fabiodalez.incitta.LinkPhase.OVER) returnToAreas() }
        val appUri = androidx.compose.ui.platform.LocalUriHandler.current
        fun openDestination(url: String) {
            /* Q1: `/proponi-evento` è la schermata nativa, da ospiti e da collegati. */
            if (it.fabiodalez.incitta.data.isEventSubmissionLink(url, it.fabiodalez.incitta.BuildConfig.API_BASE_URL)) { viewModel.openSubmission(); return }
            /* R14: una pagina del pannello della redazione, per chi ne fa parte, si apre nell'area nativa; agli altri resta il browser. */
            val editorial = it.fabiodalez.incitta.data.editorial.EditorialDestination.parse(url, it.fabiodalez.incitta.BuildConfig.API_BASE_URL)
            val person = state.session?.user
            if (editorial != null && person != null && it.fabiodalez.incitta.data.editorial.showsEditorialEntry(person)) {
                organizerSlug = null; carpoolRoute = null; communityRoute = null; collectionsOpen = false
                managementOpen = false; managementDestination = null
                editorialDestination = editorial
                editorialOpen = true
                return
            }
            val target = it.fabiodalez.incitta.data.CommunityDestination.parse(url, it.fabiodalez.incitta.BuildConfig.API_BASE_URL)
            val parsed = if (target == null) it.fabiodalez.incitta.data.management.ManagementDestination.parse(url, it.fabiodalez.incitta.BuildConfig.API_BASE_URL) else null
            val management = parsed?.takeIf { state.session != null }
            /* Q2: da ospite si aprono nativi i tre moduli di registrazione; «Le mie richieste» chiede prima l'accesso. */
            val guestForm = (parsed as? it.fabiodalez.incitta.data.management.ManagementDestination.Registration)?.takeIf { state.session == null }
            if (guestForm != null) {
                organizerSlug = null; carpoolRoute = null; communityRoute = null
                if (guestForm.form == it.fabiodalez.incitta.data.management.RegistrationForm.Applications) viewModel.loginForApplication(guestForm)
                else { managementDestination = guestForm; managementOpen = true }
            } else if (management != null) {
                organizerSlug = null; carpoolRoute = null; communityRoute = null
                managementDestination = management
                managementOpen = true
            } else if(target != null) {
                organizerSlug = null
                if(target.area == "carpool") { communityRoute = null; carpoolRoute = target.route }
                else { carpoolRoute = null; communityRoute = target.route }
            } else if(url.startsWith(it.fabiodalez.incitta.BuildConfig.API_BASE_URL.substringBefore("/api/")+"/")) {
                val uri = android.net.Uri.parse(url)
                when(uri.pathSegments.firstOrNull()) {
                    "eventi" -> uri.pathSegments.getOrNull(1)?.let(viewModel::openSlug)
                    "locali" -> uri.pathSegments.getOrNull(1)?.let(viewModel::openVenueSlug)
                    "organizzatori" -> organizerSlug = uri.pathSegments.getOrNull(1)
                    "raccolte" -> it.fabiodalez.incitta.data.CollectionsRoutes.tokenFrom(uri.pathSegments)?.let(viewModel::openSharedCollection) ?: appUri.openUri(url)
                    "sondaggi" -> it.fabiodalez.incitta.data.PollsRoutes.tokenFrom(uri.pathSegments)?.let(viewModel::openPoll) ?: appUri.openUri(url)
                    else -> appUri.openUri(url)
                }
                carpoolRoute = null; communityRoute = null
            }
        }
        /*
         * «Proponi un evento» si apre sopra quello che c'è (la scheda di un
         * evento, la community…) e tornando indietro lo si ritrova. Se invece
         * mentre è aperta si va altrove (le icone in alto, un avviso, un'altra
         * scheda), la proposta si chiude: la bozza resta nel suo ViewModel.
         */
        val submissionOverlays = listOf(managementOpen, editorialOpen, collectionsOpen, tonightOpen, organizerSlug, communityRoute, carpoolRoute,
            state.selected?.slug, state.selectedVenue?.slug, state.bookingDate?.occurrenceId, state.sharedCollectionToken, state.poll?.token, state.tab).joinToString("|")
        var submissionBase by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(state.submissionOpen, submissionOverlays) {
            when {
                !state.submissionOpen -> submissionBase = null
                submissionBase == null -> submissionBase = submissionOverlays
                submissionBase != submissionOverlays -> viewModel.closeSubmission()
            }
        }
        val whatsappCode by it.fabiodalez.incitta.community.WhatsappAutofill.received.collectAsStateWithLifecycle()
        val tonightState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        /*
         * Cambiando scheda le schermate aperte sopra si chiudono. Vale quando
         * la scheda cambia davvero: alla rinascita dopo una rotazione questo
         * effetto riparte con la scheda di prima, e senza il confronto
         * chiuderebbe la community o i passaggi appena ritrovati.
         */
        var tabSeen by remember { mutableStateOf(state.tab) }
        LaunchedEffect(state.tab) {
            if (tabSeen == state.tab) return@LaunchedEffect
            tabSeen = state.tab
            tonightOpen = false; communityRoute = null; carpoolRoute = null
        }
        var linkSeen by remember { mutableStateOf(state.linkVisit) }
        LaunchedEffect(state.linkVisit) {
            /* L'app chiusa dal sistema durante la visita: la scheda del link non c'è più, le aree sì. */
            if (state.linkVisit.opening == 0 && parkedAreas != null && !openAreas().any) { returnToAreas(); return@LaunchedEffect }
            if (linkSeen == state.linkVisit) return@LaunchedEffect
            linkSeen = state.linkVisit
            when (state.linkVisit.phase) {
                it.fabiodalez.incitta.LinkPhase.OVER -> parkAreas()
                it.fabiodalez.incitta.LinkPhase.RETURNED -> returnToAreas()
                it.fabiodalez.incitta.LinkPhase.TAB -> { showAreas(OpenAreas()); managementDestination = null; parkedAreas = null; parkedDestination = null }
                it.fabiodalez.incitta.LinkPhase.NONE -> Unit
            }
        }
        /* Andati altrove senza «indietro» (la barra in basso): quello che era da parte non serve più, come quando si chiude un'area. */
        LaunchedEffect(parkedAreas, openAreas(), state.linkVisit.phase) {
            if (parkedAreas != null && !openAreas().any && state.linkVisit.phase != it.fabiodalez.incitta.LinkPhase.OVER) { parkedAreas = null; parkedDestination = null }
            if (!managementOpen && parkedAreas?.management != true) areaStates.removeState(OpenAreas.MANAGEMENT)
            if (!editorialOpen && parkedAreas?.editorial != true) areaStates.removeState(OpenAreas.EDITORIAL)
            if (communityRoute == null && parkedAreas?.community == null) areaStates.removeState(OpenAreas.COMMUNITY)
            if (carpoolRoute == null && parkedAreas?.carpool == null) areaStates.removeState(OpenAreas.CARPOOL)
        }
        /* Un sondaggio appena aperto chiude ciò che gli starebbe davanti; alla rinascita dopo una rotazione no, perché non è un'apertura nuova. */
        var pollSeen by remember { mutableStateOf(state.poll?.opening) }
        LaunchedEffect(state.poll?.opening) {
            if (pollSeen == state.poll?.opening) return@LaunchedEffect
            pollSeen = state.poll?.opening
            if (state.poll != null) {
                managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false
                organizerSlug = null; carpoolRoute = null; communityRoute = null
            }
        }
        LaunchedEffect(state.communityDestination) {
            state.communityDestination?.let { url ->
                val base = it.fabiodalez.incitta.BuildConfig.API_BASE_URL
                val community = it.fabiodalez.incitta.data.CommunityDestination.parse(url, base)
                val staysInManagement = it.fabiodalez.incitta.data.management.ManagementDestination.parse(url, base) != null && community == null
                val staysInEditorial = it.fabiodalez.incitta.data.editorial.EditorialDestination.parse(url, base) != null
                /* Gestione e redazione coprono tutto il resto: un link che non è loro le mette da parte, e «indietro» le ritrova. */
                if ((managementOpen && !staysInManagement) || (editorialOpen && !staysInEditorial && !staysInManagement)) parkAreas()
                /* Lo stesso indirizzo di prima, dopo aver girato dentro la community o i passaggi: si riparte da lì. */
                if (community != null && community.route == (if (community.area == "carpool") carpoolRoute else communityRoute)) areaOpening += 1
                tonightOpen = false
                openDestination(url)
                viewModel.consumeCommunityDestination(url)
            }
        }
        /* Q2: dopo l'accesso il modulo di registrazione torna nella gestione, con la bozza del telefono. */
        LaunchedEffect(state.applicationScope, state.session?.token) {
            val scope = state.applicationScope ?: return@LaunchedEffect
            if (state.session == null) return@LaunchedEffect
            viewModel.applicationScopeOpened()
            val destination = it.fabiodalez.incitta.data.management.DraftScopes.destination(scope) ?: return@LaunchedEffect
            tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = null; collectionsOpen = false
            managementDestination = destination
            managementOpen = true
        }
        /* Come sopra: conta il cambio di sessione (uscita, accesso, 401), non la rinascita con la sessione di prima. */
        var tokenSeen by remember { mutableStateOf(state.session?.token) }
        LaunchedEffect(state.session?.token) {
            if (tokenSeen == state.session?.token) return@LaunchedEffect
            tokenSeen = state.session?.token
            if(state.session == null) { carpoolRoute = null; communityRoute = null; communityTotal = 0 }
            else returnCarpool?.let { carpoolRoute = it; communityRoute = null; returnCarpool = null }
        }
        LaunchedEffect(whatsappCode, state.session?.token) {
            if (it.fabiodalez.incitta.community.shouldNavigateToWhatsapp(whatsappCode, state.session?.token, System.currentTimeMillis())) {
                managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; communityRoute = "whatsapp"
            }
        }
        var promptedCommunity by androidx.compose.runtime.saveable.rememberSaveable(state.session?.user?.id) { mutableStateOf(false) }
        /* Salvato: ruotando lo schermo l'invito spariva senza una risposta, e il server non sapeva di averlo già mostrato. */
        var whatsappInvite by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val eventOpen = state.selected != null && state.visiblePoll == null && communityRoute == null && state.bookingDate == null
        LaunchedEffect(state.session?.user?.emailVerified, state.session?.user?.whatsappPrompted, eventOpen) {
            val person = state.session?.user
            if (person != null && !person.communityAccess.whatsappExempt && shouldPromptWhatsapp(person.emailVerified, person.whatsappVerified, person.whatsappPrompted, promptedCommunity, eventOpen)) {
                promptedCommunity = true
                whatsappInvite = true
            }
        }
        if (whatsappInvite) {
            val inviteScope = rememberCoroutineScope()
            val inviteToken = state.session?.token
            // Either answer closes the invitation for good: the server records it as already shown.
            val closeInvite: (Boolean) -> Unit = { verify ->
                whatsappInvite = false
                inviteScope.launch {
                    runCatching { container.community(inviteToken).skipWhatsapp() }
                    viewModel.refreshProfile()
                }
                if (verify) { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; communityRoute = "whatsapp" }
            }
            AlertDialog(
                onDismissRequest = { closeInvite(false) },
                title = { Text(stringResource(R.string.community_whatsapp_invite_title)) },
                text = { Text(stringResource(R.string.community_whatsapp_invite_body)) },
                confirmButton = { TextButton(onClick = { closeInvite(true) }) { Text(stringResource(R.string.community_whatsapp_invite_verify)) } },
                dismissButton = { TextButton(onClick = { closeInvite(false) }) { Text(stringResource(R.string.community_whatsapp_invite_skip)) } },
            )
        }
        val snackbar = remember { SnackbarHostState() }
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val accessibility = androidx.compose.ui.platform.LocalContext.current.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle, state.session?.token, communityRevision) {
            val token = state.session?.token ?: return@LaunchedEffect
            val cpApi = container.carpool(token)
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                while(true) {
                    try { communityTotal = cpApi.summary().total }
                    catch(e: kotlinx.coroutines.CancellationException) { throw e }
                    catch(_: Exception) { }
                    kotlinx.coroutines.delay(30_000)
                }
            }
        }
        var lastBannerImpression by remember { mutableStateOf<Long?>(null) }
        val eventList = carpoolRoute == null && communityRoute == null && !tonightOpen && organizerSlug == null && state.tab == AppTab.HOME && state.selected == null && state.selectedVenue == null && state.visiblePoll == null && !state.submissionOpen
        var navigationRevealed by remember(state.tab, state.selected?.slug, state.selectedVenue?.slug, organizerSlug, tonightOpen) { mutableStateOf(false) }
        val threshold = with(LocalDensity.current) { 96.dp.toPx() }
        val navigationRequired = state.visiblePoll != null || (!tonightOpen && !eventList && state.selected == null && state.selectedVenue == null)
        val revealNavigation = remember(state.tab, state.selected?.slug, state.selectedVenue?.slug, organizerSlug, tonightOpen, threshold) { object : NestedScrollConnection {
            val navigation = ScrollNavigation(threshold)
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
                    navigation.scroll(consumed.y)?.let { navigationRevealed = it }
                }
                return Offset.Zero
            }
        } }
        LaunchedEffect(lifecycle, state.session?.token) {
            /* Profilo e salvati: al ritorno in primo piano, dopo una push dell'app e poi ogni qualche minuto (`SessionSync`), non più ogni 30 secondi. */
            if (state.session != null) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                it.fabiodalez.incitta.data.keepSessionSynchronized(it.fabiodalez.incitta.data.SessionSync.pushes) {
                    viewModel.synchronizeAppearance()
                    viewModel.synchronizeSaved()
                }
            }
        }
        val bannerAllowed = remember(eventList, state.session?.user?.id) {
            lastBannerImpression?.let { android.os.SystemClock.elapsedRealtime() - it >= 300_000 } ?: true
        }
        val bannerScreen = eventList && bannerAllowed && !imeVisible
        val excludedEvent = state.selected?.slug

        LaunchedEffect(bannerScreen, state.discoveryFilters, state.eventFilter, excludedEvent, state.selectedVenue?.slug, state.activeTag?.slug, state.session?.user?.id, lifecycle) {
            viewModel.clearSponsoredBanner()
            if (bannerScreen) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                try {
                    viewModel.refreshSponsoredBanner(excludedEvent)
                    kotlinx.coroutines.awaitCancellation()
                } finally { viewModel.clearSponsoredBanner() }
            }
        }
        LaunchedEffect(state.sponsoredBanner?.expiresAt) {
            state.sponsoredBanner?.let {
                val expiry = runCatching { java.time.Instant.parse(it.expiresAt).toEpochMilli() }.getOrDefault(0L)
                kotlinx.coroutines.delay((expiry - System.currentTimeMillis()).coerceAtLeast(0L))
                viewModel.clearSponsoredBanner()
            }
        }

        LaunchedEffect(state.message) {
            state.message?.let {
                snackbar.showSnackbar(it)
                viewModel.clearMessage()
            }
        }

        BackHandler(
            enabled = tonightOpen || organizerSlug != null || state.selected != null || state.selectedVenue != null || state.tab != AppTab.HOME,
            onBack = { if (tonightOpen && state.selected == null && state.selectedVenue == null && state.bookingDate == null) tonightOpen = false else if (organizerSlug != null) { organizerSlug = null; returnFromDestination() } else viewModel.goBack() },
        )

        // Paint and reserve the system navigation area even when our tabs fade out.
        // Android 15 forces edge-to-edge: navigationBarColor alone cannot protect it.
        AppSafeArea {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
        val headerEvent = state.selected?.takeIf { organizerSlug == null && state.bookingDate == null && state.selectedVenue == null && state.visiblePoll == null }
        BrandHeader(compact = true, onBack = if (headerEvent != null) viewModel::goBack else null) {
            headerEvent?.occurrences?.firstOrNull()?.let { occurrence ->
                androidx.compose.material3.IconButton(onClick = { viewModel.toggleSaved(occurrence.occurrenceId) }) {
                    Icon(Icons.Outlined.BookmarkBorder, if (occurrence.occurrenceId in state.savedIds) "Rimuovi dai salvati" else "Salva questa data", tint = if (occurrence.occurrenceId in state.savedIds) Acid else Paper)
                }
            }
            androidx.compose.material3.IconButton(onClick = { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = "feed" }) {
                Icon(androidx.compose.material.icons.Icons.Outlined.People, androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.community_title), tint = Paper)
            }
            androidx.compose.material3.IconButton(onClick = { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; communityRoute = null; carpoolRoute = "inbox" }) {
                androidx.compose.material3.BadgedBox(badge = { if(communityTotal > 0) androidx.compose.material3.Badge { Text(if(communityTotal > 99) "99+" else communityTotal.toString()) } }) {
                    Icon(androidx.compose.material.icons.Icons.Outlined.Notifications, cpText("notice_summary", "count" to communityTotal), tint = Paper)
                }
            }
            HeaderThemeSwitch(state.appearance, viewModel::toggleQuickAppearance)
        }
        Scaffold(
            modifier = Modifier.nestedScroll(revealNavigation),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = Ink,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                androidx.compose.animation.AnimatedVisibility(
                    visible = !imeVisible && (navigationRequired || navigationRevealed || accessibility?.isTouchExplorationEnabled == true),
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)),
                ) {
                    /*
                     * Due impianti per la stessa barra.
                     *
                     * Nello scuro chiude la pagina: un divisore pieno da 2px e
                     * una fascia a tutta larghezza sul nero — e' il tabellone.
                     *
                     * Nel chiaro GALLEGGIA, come sul sito: rientra di dodici
                     * pixel per lato, ha gli angoli tondi e sta su fondo scuro
                     * anche a tema chiaro. E' quello che la fa leggere come un
                     * comando invece che come un piede di pagina, e il motivo
                     * per cui il colore qui e' scritto esplicito invece di
                     * venire dal tema: la barra e' scura in ENTRAMBI i temi, e
                     * chiederlo al tema chiaro darebbe una barra chiara su
                     * fondo chiaro.
                     */
                    val chiaro = isLightTheme
                    androidx.compose.foundation.layout.Column(
                        modifier = if (chiaro) Modifier.padding(horizontal = 12.dp, vertical = 8.dp) else Modifier,
                    ) {
                    if (!chiaro) HorizontalDivider(thickness = 2.dp, color = Paper)
                    BottomAppBar(
                        containerColor = if (chiaro) androidx.compose.ui.graphics.Color(0xFF262624) else Ink,
                        contentColor = if (chiaro) androidx.compose.ui.graphics.Color(0xFFFAF9F6) else Paper,
                        modifier = (if (chiaro) Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)) else Modifier).height(56.dp),
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp),
                    ) {
                        NavItem(state.tab, AppTab.HOME, "Home", Icons.Outlined.Home, { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = null; viewModel.selectTab(it) })
                        NavItem(state.tab, AppTab.EVENTS, "Eventi", Icons.Outlined.ConfirmationNumber, { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = null; viewModel.selectTab(it) })
                        NavItem(state.tab, AppTab.CALENDAR, "Calendario", Icons.Outlined.CalendarMonth, { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = null; viewModel.selectTab(it) })
                        NavItem(state.tab, AppTab.MAP, "Mappa", Icons.Outlined.Map, { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = null; viewModel.selectTab(it) })
                        NavItem(state.tab, AppTab.SEARCH, "Cerca", Icons.Outlined.Search, { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = null; viewModel.selectTab(it) })
                        NavItem(state.tab, AppTab.SAVED, "Salvati", Icons.Outlined.BookmarkBorder, { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = null; viewModel.selectTab(it) })
                        NavItem(if (state.tab == AppTab.TICKETS || state.tab == AppTab.ATTENDED) AppTab.ACCOUNT else state.tab, AppTab.ACCOUNT, "Profilo", Icons.Outlined.AccountCircle, { managementOpen = false; editorialOpen = false; collectionsOpen = false; tonightOpen = false; organizerSlug = null; carpoolRoute = null; communityRoute = null; viewModel.selectTab(it) })
                    }
                }
                }
            },
        ) { padding ->
            val selectedVenue = state.selectedVenue
            val selected = state.selected

            when {
                state.submissionOpen -> it.fabiodalez.incitta.ui.submission.EventSubmissionRoute(state.session, padding, onBack = viewModel::closeSubmission)
                managementOpen && state.session == null -> {
                    /* Q2: l'ospite apre i moduli di registrazione fuori dalla gestione. */
                    val form = managementDestination as? it.fabiodalez.incitta.data.management.ManagementDestination.Registration
                    if (form == null) LaunchedEffect(Unit) { managementOpen = false }
                    else it.fabiodalez.incitta.ui.management.registration.GuestRegistrationScreen(
                        destination = form,
                        padding = padding,
                        signUp = it.fabiodalez.incitta.ui.management.registration.GuestSignUp { name, email, password -> viewModel.signUpForApplication(name, email, password) },
                        onSignIn = { destination -> managementOpen = false; managementDestination = null; viewModel.loginForApplication(destination) },
                        onBack = { managementOpen = false; managementDestination = null },
                    )
                }
                managementOpen -> areaStates.SaveableStateProvider(OpenAreas.MANAGEMENT) { androidx.compose.runtime.key(state.session?.token) { it.fabiodalez.incitta.ui.management.ManagementScreen(state.session, padding, destination = managementDestination) { managementOpen = false; managementDestination = null; viewModel.refreshProfile() } } }
                editorialOpen -> areaStates.SaveableStateProvider(OpenAreas.EDITORIAL) { androidx.compose.runtime.key(state.session?.token) { it.fabiodalez.incitta.ui.editorial.EditorialScreen(state.session, padding, onOpenInApp = { url -> openDestination(url) }, destination = editorialDestination, onDestinationOpened = { editorialDestination = null }) { editorialOpen = false; editorialDestination = null; returnFromDestination(); viewModel.refreshProfile() } } }
                carpoolRoute != null -> areaStates.SaveableStateProvider(OpenAreas.CARPOOL) { androidx.compose.runtime.key(state.session?.token, areaOpening) { CarpoolScreen(state.session, padding, carpoolRoute!!,
                    onBack = { carpoolRoute = null; returnFromDestination() },
                    onLogin = { path -> returnCarpool = path; carpoolRoute = null; viewModel.selectTab(AppTab.ACCOUNT) },
                    onVerify = { path -> returnCarpool = path; carpoolRoute = null; communityRoute = "whatsapp" },
                    onDestination = ::openDestination) } }
                tonightOpen && selected == null && selectedVenue == null && state.bookingDate == null -> Box(Modifier.fillMaxSize().padding(padding)) {
                    tonightState.SaveableStateProvider("tonight-${state.session?.user?.id}") {
                    TonightWizard(state.session,
                        onBack = { tonightOpen = false },
                        onResults = { filters, summary -> tonightOpen = false; viewModel.applyDiscovery(filters, summary) })
                    }
                }
                organizerSlug != null -> Box(Modifier.fillMaxSize().padding(padding)) {
                    OrganizerScreen(organizerSlug!!, state.session, state.savedIds,
                        onVerifyReviews = { organizerSlug = null; communityRoute = "whatsapp" },
                        onLogin = { organizerSlug = null; viewModel.selectTab(AppTab.ACCOUNT) },
                        onBack = { organizerSlug = null; returnFromDestination() }, onOrganizer = { organizerSlug = it }, onOpenManagement = ::openDestination,
                        onOpen = { organizerSlug = null; viewModel.open(it) }, onSave = viewModel::toggleSaved)
                }
                state.bookingDate != null -> ReservationScreen(state, padding, viewModel::reserve, viewModel::goBack, onResendVerification = viewModel::resendEmailVerification, onEmailConfirmed = viewModel::emailConfirmed) { state.bookingDate?.let(viewModel::startReservation) }
                communityRoute != null -> areaStates.SaveableStateProvider(OpenAreas.COMMUNITY) { androidx.compose.runtime.key(state.session?.token, areaOpening) { CommunityScreen(state.session, padding, state.savedIds, communityRoute!!,
                    onBack = { communityRoute = null; returnFromDestination() }, onLogin = { communityRoute = null; viewModel.selectTab(AppTab.ACCOUNT) },
                    onOpen = { communityRoute = null; viewModel.open(it) }, onSave = viewModel::toggleSaved, onDestination = ::openDestination,
                    onProfileSaved = { viewModel.refreshProfile(); if(returnCarpool != null) { carpoolRoute = returnCarpool; returnCarpool = null; communityRoute = null } else if(selected != null) { communityRoute = null } }) } }
                state.visiblePoll != null -> PollScreen(state.visiblePoll!!, state.session, padding,
                    onBack = viewModel::closePoll, onOpenEvent = viewModel::openPollEvent,
                    onLogin = { viewModel.loginForPoll(state.visiblePoll!!) }, onEmailConfirmed = viewModel::refreshProfile)
                selectedVenue != null -> Box(Modifier.fillMaxSize().padding(padding)) {
                    VenueDetailScreen(
                        venue = selectedVenue,
                        onVerifyReviews = { communityRoute = "whatsapp" },
                        reportReview = { id, body -> viewModel.reportVenueReview(requireNotNull(selectedVenue.slug), id, body) },
                        onOpenManagement = ::openDestination,
                        loadReviews = { page -> viewModel.venueReviews(requireNotNull(selectedVenue.slug), page) },
                        submitReview = { rating, body, revision -> viewModel.submitVenueReview(requireNotNull(selectedVenue.slug), rating, body, revision) },
                        deleteReview = { viewModel.deleteVenueReview(requireNotNull(selectedVenue.slug)) },
                        session = state.session,
                        onLogin = { viewModel.selectTab(AppTab.ACCOUNT) },
                        events = state.venueOccurrences,
                        pastEvents = state.venuePastOccurrences,
                        savedIds = state.savedIds,
                        onBack = viewModel::goBack,
                        onOpenEvent = viewModel::open,
                        onSave = viewModel::toggleSaved,
                        hidden = selectedVenue.id != null && selectedVenue.id in state.hiddenVenueIds,
                        onHiddenChange = { hide -> selectedVenue.id?.let { id -> viewModel.setVenueHidden(id, hide) } },
                    )
                }

                selected != null -> Box(Modifier.fillMaxSize().padding(padding)) {
                    CompleteEventDetailScreen(
                        detail = selected,
                        loadWeather = viewModel::eventWeather,
                        related = state.relatedOccurrences,
                        savedIds = state.savedIds,
                        onBack = viewModel::goBack,
                        onSave = viewModel::toggleSaved,
                        onVenue = viewModel::openVenue,
                        onTag = viewModel::browseTag,
                        onOpenEvent = viewModel::open,
                        onReserve = viewModel::startReservation,
                        onOrganizer = { organizerSlug = it },
                        carpoolVerified = state.session?.user?.carpoolAccess?.eligible == true,
                        community = { id -> CommunityAttendance(id, state.session, id in state.savedIds, { communityRoute = it }, { viewModel.loginForComments(selected.slug) }, viewModel::refreshProfile) },
                        onCarpool = { id, offer -> carpoolRoute = if(offer) "create/$id" else "occurrences/$id" },
                        editionAction = {
                            if (selected.editionAlertOffered) {
                                EditionAlertSection(active = selected.id in alertState.editions, busy = alertState.editionBusy) { alerts.toggleEdition(selected.id) }
                            }
                        },
                        dateActions = { occurrence ->
                            // 13. Su una data esaurita, l'avviso di quando torna disponibile.
                            if (occurrence.offersAvailabilityAlert(selected.tiers)) {
                                AvailabilityAlertButton(
                                    active = occurrence.occurrenceId in alertState.availability,
                                    busy = occurrence.occurrenceId in alertState.busy,
                                ) { alerts.toggleAvailability(occurrence.occurrenceId) }
                            }
                            // Prenotazioni non ancora aperte: l'avviso di quando aprono.
                            if (occurrence.offersOpeningAlert()) {
                                OpeningAlertButton(
                                    opensAt = occurrence.bookingOpensAt.orEmpty(),
                                    active = occurrence.occurrenceId in alertState.openings,
                                    busy = occurrence.occurrenceId in alertState.busy,
                                ) { alerts.toggleOpening(occurrence.occurrenceId) }
                            }
                            // 15. «Sono qui» per la data che comincia entro dodici ore o è in corso.
                            if (occurrence.offersPresence()) {
                                PresenceSection(
                                    occurrence = occurrence,
                                    title = selected.title,
                                    link = state.presenceLinks[occurrence.occurrenceId],
                                    busy = state.presenceBusy,
                                    defaultName = state.session?.user?.name.orEmpty(),
                                    timezone = state.session?.user?.timezone,
                                    onCreate = { name, note, created -> viewModel.createPresence(occurrence.occurrenceId, name, note, created) },
                                    onStop = { viewModel.stopPresence(occurrence.occurrenceId) },
                                )
                            }
                        },
                        session = state.session,
                        onLogin = { viewModel.loginForComments(selected.slug) },
                        onPollCreated = viewModel::openPoll,
                        onEmailConfirmed = viewModel::refreshProfile,
                        comments = {
                            EventCommentsSection(
                                slug = selected.slug,
                                userId = state.session?.user?.id,
                                onLogin = { viewModel.loginForComments(selected.slug) },
                                load = { page, thread, replies -> viewModel.eventComments(selected.slug, page, thread, replies) },
                                submit = { body, parent -> viewModel.postComment(selected.slug, body, parent) },
                                react = { id, type -> viewModel.reactComment(selected.slug, id, type) },
                                delete = { id -> viewModel.deleteComment(selected.slug, id) },
                                resend = viewModel::resendCommentConfirmation,
                                emailVerified = state.session?.user?.emailVerified == true,
                                onModerate = ::openDestination,
                            )
                        },
                    )
                }

                state.sharedCollectionToken != null -> SharedCollectionScreen(state.sharedCollectionToken!!, padding,
                    onBack = viewModel::closeSharedCollection, onOpenOccurrence = viewModel::openOccurrence)
                collectionsOpen -> androidx.compose.runtime.key(state.session?.token) { CollectionsScreen(state.session, padding,
                    onBack = { collectionsOpen = false }, onOpenOccurrence = viewModel::openOccurrence,
                    onLogin = { collectionsOpen = false; viewModel.selectTab(AppTab.ACCOUNT) }) }

                else -> when (state.tab) {
                    AppTab.HOME -> EventsScreen(
                        state,
                        padding,
                        viewModel::open,
                        viewModel::toggleSaved,
                        { viewModel.refresh() },
                        viewModel::refresh,
                        { viewModel.selectTab(AppTab.CALENDAR) },
                        { viewModel.selectTab(AppTab.VENUES) },
                        inlineBanner = state.sponsoredBanner?.takeIf { bannerScreen && it.validAt() },
                        onOrganizers = { organizerSlug = "" },
                        onTonight = { tonightOpen = true },
                        onEvents = { viewModel.selectTab(AppTab.EVENTS) },
                        onMap = { viewModel.selectTab(AppTab.MAP) },
                        onCalendarDay = viewModel::openCalendarDay,
                        onCalendarSetup = viewModel::openCalendarSetup,
                        onPreset = viewModel::openEventsPreset,
                        onRegister = { path -> openDestination(it.fabiodalez.incitta.BuildConfig.API_BASE_URL.substringBefore("/api/") + "/" + path) },
                        onLogin = { viewModel.selectTab(AppTab.ACCOUNT) },
                        onBannerImpression = { banner ->
                            lastBannerImpression = android.os.SystemClock.elapsedRealtime()
                            viewModel.bannerMetric(banner, false)
                        },
                        onBannerOpen = { banner ->
                            if (banner.validAt()) {
                                viewModel.bannerMetric(banner, true)
                                banner.occurrenceId?.let(viewModel::openOccurrence) ?: viewModel.openSlug(banner.eventSlug)
                            }
                        },
                    )
                    AppTab.MAP -> MapScreen(
                        state = state,
                        padding = padding,
                        onMarker = viewModel::previewMarkers,
                        onFilter = viewModel::applyMapFilter,
                        onSearchFilters = viewModel::updateMapFilters,
                        onOpen = viewModel::open,
                        onDismissPreview = viewModel::dismissMapPreview,
                    )
                    AppTab.EVENTS, AppTab.SEARCH -> SearchScreen(
                        state,
                        padding,
                        viewModel::search,
                        viewModel::open,
                        viewModel::toggleSaved,
                        viewModel::openVenue,
                        viewModel::browseTag,
                        viewModel::clearTagFilter,
                        onOrganizer = { organizerSlug = it },
                        onEditDiscovery = { tonightOpen = true },
                        onClearDiscovery = viewModel::clearDiscovery,
                        onFilters = viewModel::updateSearchFilters,
                        onLoadMore = viewModel::loadMoreEvents,
                        onDismissProfileAccess = viewModel::dismissProfileAccess,
                        onSaveSearch = viewModel::saveSearch,
                    )
                    AppTab.SAVED -> SavedScreen(state, padding, viewModel::open, viewModel::toggleSaved, onPrivacy = { communityRoute = "save/$it" }, onCollections = { collectionsOpen = true }, onProfile = { viewModel.selectTab(AppTab.ACCOUNT) })
                    AppTab.ACCOUNT -> AccountScreen(
                        state = state,
                        padding = padding,
                        onLogin = viewModel::login,
                        onRegister = viewModel::register,
                        onMagic = viewModel::requestMagicLink,
                        onLogout = viewModel::logout,
                        onDeleteAccount = viewModel::deleteAccount,
                        onTickets = { viewModel.selectTab(AppTab.TICKETS) },
                        onManagement = { managementDestination = null; managementOpen = true },
                        onInvitations = { managementDestination = it.fabiodalez.incitta.data.management.ManagementDestination.Invitations; managementOpen = true },
                        onApplications = { managementDestination = it.fabiodalez.incitta.data.management.ManagementDestination.Registration(it.fabiodalez.incitta.data.management.RegistrationForm.Applications); managementOpen = true },
                        onManagementLink = { url -> openDestination(url) },
                        onEditorial = { managementOpen = false; editorialOpen = true },
                        onCollections = { collectionsOpen = true },
                        onOpenSavedSearch = viewModel::openSavedSearch,
                        onClearAuthError = viewModel::clearAuthError,
                        onResendConfirmation = viewModel::resendEmailConfirmation,
                        onDismissConfirmation = viewModel::dismissEmailConfirmation,
                        onInterestsSaved = viewModel::interestsChanged,
                        onAppearance = viewModel::setAppearance,
                        onSaved = { viewModel.selectTab(AppTab.SAVED) },
                        onProfileSaved = viewModel::refreshProfile,
                        onCommunity = { carpoolRoute = null; communityRoute = "feed" },
                        onPublicProfile = { communityRoute = "settings" }, onRelationships = { communityRoute = "following" }, onVerification = { communityRoute = "whatsapp" },
                        onCarpool = { carpoolRoute = "me" }, onCarpoolMessages = { carpoolRoute = "chats" }, onCommunityInbox = { carpoolRoute = "inbox" }, communityTotal = communityTotal,
                        onAttended = { viewModel.selectTab(AppTab.ATTENDED) },
                    )
                    AppTab.CALENDAR -> CalendarScreen(state, padding, viewModel::open, viewModel::toggleSaved, { viewModel.selectTab(AppTab.HOME) }, viewModel::selectCalendarDay, viewModel::calendarSetupShown)
                    AppTab.VENUES -> VenuesScreen(state, padding, viewModel::openVenue, viewModel::setVenuesOpenNow, viewModel::loadOpenNowVenues) { viewModel.selectTab(AppTab.HOME) }
                    AppTab.TICKETS -> TicketsScreen(state, padding, viewModel::cancelBooking, viewModel::loadBookings, viewModel::resendBooking, viewModel::addToWallet, viewModel::consumeWalletLink, viewModel::sendTicket, onResendVerification = viewModel::resendEmailVerification, onEmailConfirmed = viewModel::emailConfirmed) { viewModel.selectTab(AppTab.ACCOUNT) }
                    AppTab.ATTENDED -> AttendedScreen(
                        session = state.session,
                        padding = padding,
                        load = viewModel::attended,
                        onOpen = viewModel::openOccurrence,
                        onVenue = viewModel::openVenueSlug,
                        onOrganizer = { organizerSlug = it },
                        onBack = { viewModel.selectTab(AppTab.ACCOUNT) },
                    )
                }
            }
        }
        }
        if (state.privacyConsent == null) ConsentOverlay(viewModel::setPrivacyConsent)
        }
    }
    }
}

@Composable
internal fun HeaderThemeSwitch(appearance: String, onSwitch: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onSwitch) {
        Icon(
            if (appearance == "light") Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
            contentDescription = if (appearance == "light") "Passa al tema scuro" else "Passa al tema chiaro",
            tint = Paper,
        )
    }
}

@Composable
internal fun AppSafeArea(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Ink).windowInsetsPadding(WindowInsets.safeDrawing).clipToBounds()) {
        content()
    }
}

@Composable
private fun RowScope.NavItem(
    current: AppTab,
    tab: AppTab,
    label: String,
    icon: ImageVector,
    select: (AppTab) -> Unit,
) {
    /*
     * Nel chiaro la voce attiva e' una pastiglia terracotta con l'icona chiara
     * sopra, dentro una barra scura: gli stessi colori del sito, che qui non
     * possono venire dal tema perche' la barra e' scura mentre il tema e'
     * chiaro. Nello scuro resta il lime su nero.
     */
    /* Con sette voci ognuna è larga poco più di 50dp, e la pastiglia di
       `NavigationBarItem` (64dp fissi) usciva dalla voce e dal bordo tondo
       della barra. Qui la pastiglia sta dentro la voce, con un margine. */
    val chiaro = isLightTheme
    val selected = current == tab
    val pill = if (chiaro) androidx.compose.ui.graphics.Color(0xFFB54D23) else Acid
    val tint = when {
        selected && chiaro -> androidx.compose.ui.graphics.Color(0xFFFAF9F6)
        selected -> Ink
        chiaro -> androidx.compose.ui.graphics.Color(0xFFC9C7C1)
        else -> Muted
    }
    androidx.compose.foundation.layout.Box(
        Modifier.weight(1f).fillMaxHeight()
            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.Tab, onClick = { select(tab) })
            .semantics { contentDescription = label },
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Box(
            Modifier.padding(horizontal = 4.dp).fillMaxWidth().height(36.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
                .background(if (selected) pill else androidx.compose.ui.graphics.Color.Transparent),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp)) }
    }
}
