package it.fabiodalez.incitta.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.data.*
import kotlinx.serialization.Serializable

/** Una voce della pila dei passaggi: l'indirizzo interno della schermata («offers/12», «occurrences/5?zone=…»). */
@Serializable
internal data class CarpoolEntry(val route: String)

/*
 * I passaggi in auto. La schermata tiene l'intestazione e la pila delle sue
 * schermate interne; ogni voce della pila ha il suo ViewModel (vedi
 * `CarpoolViewModels.kt`), che vive finché la voce è nella pila e conserva
 * nello stato salvato quello che la persona ha scritto.
 */
@Composable
internal fun CarpoolScreen(session: Session?, padding: PaddingValues, initialRoute: String, onBack: () -> Unit, onLogin: (String) -> Unit, onVerify: (String) -> Unit, onDestination: (String) -> Unit) = ScreenViewModels {
    val container=it.fabiodalez.incitta.appContainer()
    val api=remember(session?.token) {session?.token?.let(container::carpool)}
    val models=remember(api) {carpoolViewModels(api)}
    val nav=rememberNavController()
    val start=remember {CarpoolEntry(initialRoute)}
    /* L'indirizzo con cui il guscio ha aperto la schermata. Salvato: dopo una rotazione non è «un indirizzo nuovo» e la pila ritrovata resta com'è. */
    var opened by rememberSaveable {mutableStateOf(initialRoute)}
    val entry by nav.currentBackStackEntryAsState()
    val route=entry?.toRoute<CarpoolEntry>()?.route ?: opened
    fun navigate(path: String) {if(route!=path) nav.navigate(CarpoolEntry(path))}
    fun back() {if(nav.previousBackStackEntry!=null) nav.popBackStack() else onBack()}
    BackHandler {back()}
    /* Il guscio chiede un'altra schermata mentre questa è aperta (un avviso, la campanella): si riparte da lì, senza la pila di prima. */
    LaunchedEffect(initialRoute) {
        if(opened!=initialRoute) {opened=initialRoute;nav.navigate(CarpoolEntry(initialRoute)) {popUpTo(nav.graph.id) {inclusive=true}}}
    }
    /* Una sola posizione di scorrimento per tutte le schermate interne, come prima. */
    val scroll=rememberScrollState()
    /* Quello che le schermate interne leggono da fuori, sempre aggiornato: così il grafo del `NavHost` non si ricostruisce a ogni ricomposizione. */
    val host=rememberUpdatedState(CarpoolHost(session,models,::navigate,onLogin,onVerify,onDestination))
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,top=16.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            CpButton("back") {back()}; Text(cpText("title"),style=MaterialTheme.typography.titleLarge)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            listOf("mine" to "me","messages" to "chats","notice_summary" to "inbox","support" to "cases","requirements" to "requirements").forEach { (key,path) ->
                TextButton(onClick={navigate(path)}) {Text(if(key=="notice_summary") stringResource(R.string.community_inbox) else cpText(key))}
            }
        }
        NavHost(nav,startDestination=start,modifier=Modifier.fillMaxSize(),
            enterTransition={EnterTransition.None},exitTransition={ExitTransition.None},popEnterTransition={EnterTransition.None},popExitTransition={ExitTransition.None}) {
            composable<CarpoolEntry> {stackEntry ->
                val here=remember(stackEntry) {CarpoolRoute(stackEntry.toRoute<CarpoolEntry>().route)}
                val now=host.value
                if(now.session==null) Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {Text(cpText("free"));Text(cpText("onboarding"));CpButton("login"){now.onLogin(here.raw)}}
                else CarpoolDestination(here,now.models,scroll,now.navigate,now.onLogin,now.onVerify,now.onDestination)
            }
        }
    }
}

private class CarpoolHost(val session: Session?, val models: ViewModelProvider.Factory, val navigate: (String) -> Unit,
    val onLogin: (String) -> Unit, val onVerify: (String) -> Unit, val onDestination: (String) -> Unit)

/** La schermata di una voce della pila, con il ViewModel del suo tipo. */
@Composable
private fun CarpoolDestination(route: CarpoolRoute, models: ViewModelProvider.Factory, scroll: ScrollState, navigate: (String) -> Unit, onLogin: (String) -> Unit, onVerify: (String) -> Unit, onDestination: (String) -> Unit) {
    if(route.isChat) {CpChat(viewModel<CarpoolChatViewModel>(factory=models),onRequest={navigate("requests/$it")});return}
    when(route.kind) {
        "terms","requirements" -> CarpoolPageFrame(viewModel<CarpoolRequirementsViewModel>(factory=models),scroll,navigate,onDestination) {model,state,row ->
            if(route.raw=="requirements" && !row.access.eligible) CpGate(row.access,state,model,{onVerify(route.raw)},{onLogin(route.raw)},navigate)
            else if(route.kind=="terms") {Text(cpText("terms"),style=MaterialTheme.typography.headlineMedium);Text(row.terms)}
            else {
                Text(cpText("verified"));Text(cpText("adult_status"));CpButton("terms") {navigate("terms")}
                CpCheck("push",row.access.pushEnabled) {model.push(it)}
                Text(cpText("adult_revoke_help"))
                CpCheck("adult_revoke",state.form.revoke) {revoke -> model.edit {it.copy(revoke=revoke)}};CpButton("adult_revoke",state.form.revoke && !state.busy) {model.revokeAdult()}
            }
        }
        "create","edit" -> CarpoolPageFrame(viewModel<CarpoolOfferFormViewModel>(factory=models),scroll,navigate,onDestination) {model,state,row ->
            if(!row.access.eligible) CpGate(row.access,state,model,{onVerify(route.raw)},{onLogin(route.raw)},navigate)
            else {Text(row.eventTitle.ifEmpty {row.offer?.eventTitle.orEmpty()},style=MaterialTheme.typography.headlineMedium);Text(row.eventDate);CpOfferForm(row,state,model)}
        }
        "occurrences" -> CarpoolPageFrame(viewModel<CarpoolDatesViewModel>(factory=models),scroll,navigate,onDestination) {model,state,row ->
            if(!row.access.eligible) CpGate(row.access,state,model,{onVerify(route.raw)},{onLogin(route.raw)},navigate)
            else {
                val busy=state.busy
                Text(row.eventTitle,style=MaterialTheme.typography.headlineMedium);Text(row.eventDate);CpButton("offer") {navigate("create/${row.occurrenceId}")}
                CpButton("filter") {model.edit {it.copy(filterOpen=!it.filterOpen)}}
                if(state.form.filterOpen) CpFilters(state.form.filter,{update -> model.edit {it.copy(filter=update(it.filter))}}) {model.filterRoute()?.let(navigate)}
                if(row.offers.isEmpty()) Text(cpText("empty_offers"))
                row.offers.forEach {offer -> CpOffer(offer,{navigate("offers/${offer.id}")},{navigate("drivers/${offer.driver.id}/reviews")})}
                CpPaging(row.page,row.hasMore,route,navigate)
                if(row.wanted.isNotEmpty()) {
                    Text(cpText("wanted"),style=MaterialTheme.typography.titleLarge)
                    row.wanted.forEach {wanted ->
                        Text("${wanted.name} · ${wanted.zone.orEmpty()} · ${wanted.legLabel}")
                        Text(cpText("requested_seats","count" to wanted.seats))
                        row.myOffers.forEach {offer -> OutlinedButton(onClick={model.suggest(wanted.id,offer.id)},enabled=!busy) {Text(cpText("suggest")+" · "+offer.departureLabel.orEmpty())} }
                    }
                    CpPaging(row.wantedPage,row.wantedHasMore,route,navigate,"wanted_page")
                }
                HorizontalDivider();CpSearch(state,model)
            }
        }
        "offers","requests" -> CarpoolPageFrame(viewModel<CarpoolRideViewModel>(factory=models),scroll,navigate,onDestination) {model,state,row ->
            val busy=state.busy
            val form=state.form
            val offer=row.offer
            if(route.kind=="offers") {
                val uri=LocalUriHandler.current
                CpOffer(offer,null,{navigate("drivers/${offer.driver.id}/reviews")})
                CpButton("event") {offer.eventUrl?.takeIf{it.isNotBlank()}?.let(onDestination)}
                // Con un blocco tra chi guarda e il conducente zona, orario e mappa arrivano null: niente pulsante che non apre nulla.
                offer.mapUrl?.takeIf{it.startsWith("https://www.google.com/maps/search/?") }?.let {url -> CpButton("map") {uri.openUri(url)}}
                offer.note?.takeIf{it.isNotBlank()}?.let {Text(it)}
                Text(offer.accessibilityLabel);offer.accessibilityNote?.takeIf{it.isNotBlank()}?.let{Text(it)};Text(cpText("accessibility_disclaimer"),style=MaterialTheme.typography.bodySmall)
                if(offer.isOwn) {
                    if(offer.status in listOf("draft","open","closed")) {
                        CpButton("update",!busy) {navigate("edit/${offer.id}")}
                        val action=offer.nextStep()
                        if(action=="publish") {CpCheck("driver_declaration",form.declaration) {declaration -> model.edit {it.copy(declaration=declaration)}};CpFieldError(state.errors,"status.driver_declaration")}
                        CpButton(action,!busy && (action!="publish" || form.declaration)) {model.changeStatus()}
                        CpButton("cancel",!busy) {model.edit {it.copy(cancelAsk=true)}}
                        if(form.cancelAsk) AlertDialog(onDismissRequest={model.edit {it.copy(cancelAsk=false)}},text={Text(cpText("confirm_cancel"))}, confirmButton={CpButton("cancel",!busy){model.cancelOffer()}},dismissButton={CpButton("back"){model.edit {it.copy(cancelAsk=false)}}})
                    }
                    CpField("template_name",form.templateName,80,{name -> model.edit {it.copy(templateName=name)}},errors=state.errors,field="template.name");CpButton("template",form.templateName.isNotBlank() && !busy) {model.saveTemplate()}
                } else if(offer.canRequest && row.requests.none {it.status in listOf("pending","accepted")}) {
                    CpRequestForm(offer,form.seat,busy,state.errors,{update -> model.edit {it.copy(seat=update(it.seat))}}) {model.requestSeats()}
                }
                row.requests.forEach {ride -> CpRide(ride,state,model,navigate)}
                CpPaging(row.page,row.hasMore,route,navigate)
                CpReport("offer",state,model) {model.sendReport("offer",offerId=offer.id)}
            } else {
                val ride=row.ride ?: RideRequestItem()
                CpOffer(offer,{navigate("offers/${offer.id}")},{navigate("drivers/${offer.driver.id}/reviews")})
                CpRide(ride,state,model,navigate)
                if(ride.canReview) CpRideReview(ride,state,model)
                if(ride.canFeedback) CpFeedback(state,model)
                CpReport("request",state,model) {model.sendReport("request",requestId=ride.id)}
            }
        }
        "me" -> CarpoolPageFrame(viewModel<CarpoolMineViewModel>(factory=models),scroll,navigate,onDestination) {model,state,row ->
            val busy=state.busy
            Text(cpText("mine"),style=MaterialTheme.typography.headlineMedium)
            if(row.offers.isEmpty() && row.requests.isEmpty()) Text(cpText("empty_mine"))
            Text(cpText("offered"),style=MaterialTheme.typography.titleLarge)
            row.offers.forEach {offer->CpOffer(offer,{navigate("offers/${offer.id}")},{navigate("drivers/${offer.driver.id}/reviews")})};CpPaging(row.page,row.hasMore,route,navigate)
            Text(cpText("requested"),style=MaterialTheme.typography.titleLarge)
            row.requests.forEach {ride->CpOffer(ride.offer ?: RideOffer(),{navigate("requests/${ride.id}")},null);Text(ride.statusLabel)};CpPaging(row.requestsPage,row.requestsHasMore,route,navigate,"requests_page")
            Text(cpText("searches"),style=MaterialTheme.typography.titleLarge)
            row.searches.forEach {search->Text(search.eventTitle.orEmpty()+" · "+search.zone.orEmpty());Text(search.legLabel);CpButton(if(search.active)"search_stop" else "search_start",!busy){model.toggleSearch(search)}}
            CpPaging(row.searchesPage,row.searchesHasMore,route,navigate,"searches_page")
            if(row.templates.isNotEmpty()) Text(cpText("templates"),style=MaterialTheme.typography.titleLarge)
            row.templates.forEach {template->Text(template.name);CpButton("delete",!busy){model.deleteTemplate(template.id)}}
        }
        "chats" -> CarpoolPageFrame(viewModel<CarpoolChatsViewModel>(factory=models),scroll,navigate,onDestination) {_,_,row ->
            Text(cpText("messages"),style=MaterialTheme.typography.headlineMedium)
            CpButton(if(row.archived)"active_chats" else "archived_chats") {navigate("chats?archived="+if(row.archived)"0" else "1")}
            if(row.chats.isEmpty()) Text(cpText("empty_messages"))
            row.chats.forEach {chat-> Text(chat.offer.eventTitle);Text(chat.offer.zone.orEmpty()+" · "+chat.ride.requester.name);if(chat.unread>0)Text(cpText("notice_summary","count" to chat.unread));CpButton("open_chat",chat.readable){navigate("chats/${chat.id}")};HorizontalDivider()};CpPaging(row.page,row.hasMore,route,navigate)
        }
        "cases" -> CarpoolPageFrame(viewModel<CarpoolSupportViewModel>(factory=models),scroll,navigate,onDestination) {model,state,row ->
            if(route.parts.size==1) {Text(cpText("cases"),style=MaterialTheme.typography.headlineMedium);if(row.cases.isEmpty()) Text(cpText("empty_cases"));row.cases.forEach {case->OutlinedButton(onClick={navigate("cases/${case.id}")}) {Text(cpText("case","id" to case.id)+" · "+cpText("CarpoolCaseStatus.${case.status}"))}};CpPaging(row.page,row.hasMore,route,navigate)}
            else {Text(cpText("case","id" to row.caseId),style=MaterialTheme.typography.headlineMedium);Text(row.caseStatus);Text(row.body.orEmpty());row.messages.forEach {Text(it.body);Text(it.createdAt,style=MaterialTheme.typography.labelSmall);HorizontalDivider()};if(row.messages.size==50) CpButton("older"){navigate("cases/${row.caseId}?before=${row.messages.first().id}")};CpField("reply",state.form.reply,2000,{reply -> model.edit {it.copy(reply=reply)}},true,state.errors,"reply.body");CpButton("send",!state.busy && state.form.reply.trim().length>=10){model.reply()}}
        }
        "drivers" -> CarpoolPageFrame(viewModel<CarpoolReviewsViewModel>(factory=models),scroll,navigate,onDestination) {model,state,row ->
            Text(row.driverName,style=MaterialTheme.typography.headlineMedium);Text(cpText("reviews.period"));val summary=row.summary ?: RideReviewSummary();if(summary.count>0)Text(cpText("reviews.summary","average" to summary.average.orEmpty(),"count" to summary.count)) else Text(cpText("reviews.none"))
            row.reviews.forEach {review->Text(review.name,style=MaterialTheme.typography.titleMedium);Text("★ "+review.rating+" / 5");Text(review.body.orEmpty());CpReport("review:${review.id}",state,model){model.sendReport("review:${review.id}",reviewId=review.id)};HorizontalDivider()};CpPaging(row.page,row.hasMore,route,navigate)
        }
        "inbox" -> CarpoolPageFrame(viewModel<CarpoolInboxViewModel>(factory=models),scroll,navigate,onDestination) {model,state,row ->
            CpButton("read_all",!state.busy){model.readAll()}
            row.data.forEach {notice->Text(notice.data.title,style=MaterialTheme.typography.titleMedium);Text(notice.data.body);Text(notice.createdAt,style=MaterialTheme.typography.labelSmall)
                OutlinedButton(onClick={model.open(notice)}){Text(cpText("notifications.open"))};HorizontalDivider()}
            row.meta.nextCursor?.takeIf{it.isNotBlank()}?.let {cursor->CpButton("older"){navigate("inbox?cursor=$cursor")}}
        }
    }
}

/**
 * Il telaio comune delle schermate dei passaggi: la barra mentre si legge o
 * si invia, l'errore con «Riprova», poi il contenuto quando la pagina c'è.
 * Qui si dice anche al ViewModel quando la schermata è davanti alla persona,
 * e si va dove lui chiede dopo un'azione riuscita.
 */
@Composable
private fun <D : Any, F : Any, M : CarpoolPageViewModel<D, F>> CarpoolPageFrame(model: M, scroll: ScrollState, navigate: (String) -> Unit, onDestination: (String) -> Unit,
    content: @Composable ColumnScope.(M, CarpoolUi<D, F>, D) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    ScreenPresence(model,model::shown,model::left)
    LaunchedEffect(state.navigate) {state.navigate?.let {model.navigated();navigate(it)}}
    LaunchedEffect(state.open) {state.open?.let {model.opened();onDestination(it)}}
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        if(state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.errors.general?.let {Text(it,color=MaterialTheme.colorScheme.error);CpButton("retry",!state.busy) {model.retry()}}
        /* Gli errori sono tutti sotto i campi: in cima basta dire di guardarli. */
        if(state.errors.general==null && state.errors.fields.isNotEmpty()) Text(stringResource(R.string.management_form_fix),color=MaterialTheme.colorScheme.error)
        state.data?.let {row -> content(model,state,row)}
    }
}

/** Quello che manca per usare i passaggi: accedere, verificare email o WhatsApp, oppure dichiarare la maggiore età e accettare le regole. */
@Composable
internal fun <D : Any, F : Any> CpGate(access: CarpoolAccess, state: CarpoolUi<D, F>, model: CarpoolPageViewModel<D, F>, onVerify: () -> Unit, onLogin: () -> Unit, navigate: (String) -> Unit) {
    Text(cpText("requirements"),style=MaterialTheme.typography.headlineMedium);Text(cpText("free"));Text(cpText("onboarding"))
    when(access.reason) {
        "login"->CpButton("login",action=onLogin)
        "email","whatsapp"->CpButton(if(access.reason=="email")"email" else "whatsapp",action=onVerify)
        "suspended"->{Text(cpText("suspended"));CpButton("support"){navigate("cases")}}
        else->{val gate=state.gate;CpCheck("adult",gate.adult){adult->model.gate{it.copy(adult=adult)}};CpFieldError(state.errors,"gate.adult");CpCheck("terms_accept",gate.terms){terms->model.gate{it.copy(terms=terms)}};CpFieldError(state.errors,"gate.terms");CpButton("terms"){navigate("terms")};CpPrimaryButton("enable",gate.adult&&gate.terms&&!state.busy){model.enable(access.termsVersion)}}
    }
}

/** Le parti di una riga dell'offerta senza i vuoti: zona e orario possono arrivare null quando c'è un blocco. */
internal fun cpLine(vararg parts: String): String = parts.filter { it.isNotBlank() }.joinToString(" · ")

@Composable
internal fun CpOffer(offer: RideOffer, onOpen: (() -> Unit)?, onReviews: (() -> Unit)?) {
    HorizontalDivider();Text(offer.eventTitle,style=MaterialTheme.typography.titleLarge);Text(cpLine(offer.zone.orEmpty(),offer.legLabel));offer.departureLabel?.takeIf{it.isNotBlank()}?.let{Text(it)};Text(offer.driver.name,style=MaterialTheme.typography.titleMedium)
    if(offer.driver.verified) Text(cpText("verified"),style=MaterialTheme.typography.labelMedium)
    Text(cpText("available","count" to offer.available)+" · "+offer.statusLabel)
    val summary=offer.reviews
    if(onReviews!=null && summary!=null) TextButton(onClick=onReviews){Text(if(summary.count==0L)cpText("reviews.title") else cpText("reviews.summary","average" to summary.average.orEmpty(),"count" to summary.count))}
    if(onOpen!=null) CpButton("open_details",action=onOpen)
}

@Composable
internal fun CpPaging(page: Int, more: Boolean, route: CarpoolRoute, navigate: (String)->Unit, pageKey: String="page") {
    val current=page.coerceAtLeast(1)
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {if(current>1)CpButton("back"){navigate(route.withPage(pageKey,current-1))};if(more)CpButton("older"){navigate(route.withPage(pageKey,current+1))}}
}
