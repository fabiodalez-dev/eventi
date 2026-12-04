package it.fabiodalez.incitta.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.fabiodalez.incitta.data.*
import it.fabiodalez.incitta.ui.management.common.FormErrors

/*
 * I moduli dentro le schermate dei passaggi. Nessuno tiene più il suo stato:
 * i valori arrivano dal ViewModel della schermata (che li conserva nello
 * stato salvato) e ogni modifica torna a lui.
 */

/** Chiedere un posto su un'offerta: i posti (con gli accompagnatori), la tappa, una nota. */
@Composable
internal fun CpRequestForm(offer: RideOffer,seat: CarpoolSeatForm,busy: Boolean,errors: FormErrors,change:((CarpoolSeatForm)->CarpoolSeatForm)->Unit,submit:()->Unit) {
    Text(cpText("request_help"));CpSeats(seat.seats,{seats->change{it.copy(seats=seats)}},offer.available.coerceIn(1,8));Text(cpText("group_help"),style=MaterialTheme.typography.bodySmall)
    CpFieldError(errors,"seat.seats")
    if(seat.seats>1) { CpCheck("companions",seat.adult){adult->change{it.copy(adult=adult)}}; CpFieldError(errors,"seat.companions_adult") }
    if(offer.stops.isNotEmpty()) {
        Text(cpText("stop_select"));Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){RadioButton(seat.stop==-1,{change{it.copy(stop=-1)}});Text(cpText("origin"))}
        offer.stops.forEachIndexed {i,label->Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){RadioButton(seat.stop==i,{change{it.copy(stop=i)}});Text(label)}}
        CpFieldError(errors,"seat.stop_index")
    }
    CpField("note",seat.note,500,{note->change{it.copy(note=note)}},true,errors,"seat.note")
    CpButton("request",!busy && (seat.seats==1 || seat.adult),submit)
}

/** Una richiesta di posto con quello che chi guarda può farne: decidere, ritirarla, ridurre i posti, aprire la conversazione. */
@Composable
internal fun CpRide(ride: RideRequestItem,state: CarpoolUi<CarpoolRidePage, CarpoolRideForm>,model: CarpoolRideViewModel,navigate:(String)->Unit) {
    val busy=state.busy
    val form=state.form
    HorizontalDivider();Text(ride.requester.name,style=MaterialTheme.typography.titleMedium);Text(cpText("requested_seats","count" to ride.seats));Text(ride.statusLabel);ride.note?.takeIf{it.isNotBlank()}?.let{Text(it)}
    if(ride.canDecide) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf("accept","decline").forEach {action->CpButton(action,!busy){model.decide(ride.id,action=="accept")}}}
    if(ride.canWithdraw) {
        CpButton("withdraw",!busy){model.edit{it.copy(withdrawAsk=ride.id)}}
        if(form.withdrawAsk==ride.id) AlertDialog(onDismissRequest={model.edit{it.copy(withdrawAsk=null)}},text={Text(cpText("confirm_withdraw"))},confirmButton={CpButton("withdraw",!busy){model.withdraw(ride.id)}},dismissButton={CpButton("back"){model.edit{it.copy(withdrawAsk=null)}}})
        if(ride.status=="accepted" && ride.seats>1) {val seats=form.reduce[ride.id] ?: (ride.seats-1);CpSeats(seats,{value->model.edit{it.copy(reduce=it.reduce+(ride.id to value))}},ride.seats-1);CpFieldError(state.errors,"ride.seats");CpButton("reduce",!busy){model.reduce(ride.id,seats)}}
    }
    if((ride.chatId ?: 0)>0) CpButton("open_chat"){navigate("chats/${ride.chatId}")}
    CpButton("open_details"){navigate("requests/${ride.id}")}
}

/** La recensione del passeggero a viaggio fatto: prima la conferma di aver viaggiato, poi voto e testo. */
@Composable
internal fun CpRideReview(ride: RideRequestItem,state: CarpoolUi<CarpoolRidePage, CarpoolRideForm>,model: CarpoolRideViewModel) {
    val busy=state.busy
    val review=state.form.review
    fun change(update:(CarpoolReviewForm)->CarpoolReviewForm)=model.edit{it.copy(review=update(it.review))}
    Text(cpText("reviews.title"),style=MaterialTheme.typography.titleLarge);Text(cpText("reviews.optional"))
    if(ride.passengerConfirmedAt.isNullOrBlank()) {CpCheck("reviews.confirm_label",review.confirm){confirm->change{it.copy(confirm=confirm)}};CpFieldError(state.errors,"review.confirm");CpButton("reviews.confirm",review.confirm&&!busy){model.review("confirm")}}
    else {
        Text(cpText("reviews.confirmed"));Text(cpText("reviews.verified_only"),style=MaterialTheme.typography.bodySmall)
        Text(cpText("reviews.rating"));Row { (1..5).forEach {star -> TextButton(onClick={change{it.copy(rating=star)}},modifier=Modifier.weight(1f).heightIn(min=48.dp),enabled=!busy){Text(if(star<=review.rating)"★" else "☆",style=MaterialTheme.typography.headlineSmall)} } }
        CpFieldError(state.errors,"review.rating")
        CpField("reviews.body",review.body,1000,{body->change{it.copy(body=body)}},true,state.errors,"review.body")
        CpButton("reviews.save",review.rating in 1..5&&!busy){model.review("save")}
        if((ride.review?.id ?: 0)>0) {CpButton("reviews.remove",!busy){change{it.copy(removeAsk=true)}};if(review.removeAsk)AlertDialog(onDismissRequest={change{it.copy(removeAsk=false)}},text={Text(cpText("reviews.remove_confirm"))},confirmButton={CpButton("reviews.remove",!busy){model.review("remove")}},dismissButton={CpButton("back"){change{it.copy(removeAsk=false)}}})}
    }
}

/** Una segnalazione alla redazione. `key` dice su che cosa («offer», «request», «review:8»): ogni cosa ha il suo modulo. */
@Composable
internal fun <D : Any, F : Any> CpReport(key:String,state:CarpoolUi<D, F>,model:CarpoolPageViewModel<D, F>,send:()->Unit) {
    val form=state.reports[key] ?: CarpoolReportForm()
    CpButton("report"){model.report(key){it.copy(open=!it.open)}}
    if(form.open) {CpChoice("reason",form.reason,listOf("money","safety","harassment","no_show","accessibility","other").map {it to "reasons.$it"}){reason->model.report(key){it.copy(reason=reason)}};CpFieldError(state.errors,"report:$key.reason");CpField("details",form.body,2000,{body->model.report(key){it.copy(body=body)}},true,state.errors,"report:$key.body");CpButton("send",form.body.trim().length>=10&&!state.busy,send)}
}

/** Com'è andato il viaggio: un riscontro per la redazione, non una recensione. */
@Composable
internal fun CpFeedback(state: CarpoolUi<CarpoolRidePage, CarpoolRideForm>,model: CarpoolRideViewModel) {
    val feedback=state.form.feedback
    fun change(update:(CarpoolFeedbackForm)->CarpoolFeedbackForm)=model.edit{it.copy(feedback=update(it.feedback))}
    CpButton("feedback"){change{it.copy(open=!it.open)}}
    if(feedback.open) {Text(cpText("feedback_help"));CpChoice("feedback",feedback.kind,listOf("travelled","withdrew","no_show","problem").map{it to "RideFeedbackKind.$it"}){kind->change{it.copy(kind=kind)}};CpFieldError(state.errors,"feedback.kind");CpField("note",feedback.body,1000,{body->change{it.copy(body=body)}},true,state.errors,"feedback.body");CpButton("send",!state.busy){model.sendFeedback()}}
}

/** I filtri sull'elenco dei passaggi di una data: «Filtra» apre lo stesso elenco su un indirizzo con i filtri. */
@Composable
internal fun CpFilters(filter: CarpoolFilterForm,change:((CarpoolFilterForm)->CarpoolFilterForm)->Unit,submit:()->Unit) {
    CpField("zone",filter.zone,120,{zone->change{it.copy(zone=zone)}});CpChoice("seek",filter.leg,listOf("all" to "all")+cpLegs){leg->change{it.copy(leg=leg)}};CpSeats(filter.seats,{seats->change{it.copy(seats=seats)}});CpChoice("accessibility",filter.accessibility,cpAccessibility){accessibility->change{it.copy(accessibility=accessibility)}};CpChoice("sort",filter.sort,listOf("departure" to "sort_departure","recent" to "sort_recent")){sort->change{it.copy(sort=sort)}}
    CpButton("filter",action=submit)
}

/** La ricerca da salvare per una data: chi cerca un passaggio viene avvisato quando ne compare uno adatto. */
@Composable
internal fun CpSearch(state: CarpoolUi<CarpoolDatesPage, CarpoolDatesForm>,model: CarpoolDatesViewModel) {
    val search=state.form.search
    val errors=state.errors
    fun change(update:(CarpoolSearchForm)->CarpoolSearchForm)=model.edit{it.copy(search=update(it.search))}
    CpButton("search_create"){model.edit{it.copy(searchOpen=!it.searchOpen)}}
    if(state.form.searchOpen) {
        CpChoice("seek",search.leg,cpLegs){leg->change{it.copy(leg=leg)}};CpFieldError(errors,"search.leg");CpField("zone",search.zone,120,{zone->change{it.copy(zone=zone)}},errors=errors,field="search.zone");CpSeats(search.seats,{seats->change{it.copy(seats=seats)}});CpFieldError(errors,"search.seats");CpChoice("accessibility",search.accessibility,cpAccessibility){accessibility->change{it.copy(accessibility=accessibility)}};CpFieldError(errors,"search.accessibility")
        CpDateTime("earliest",search.earliest.orEmpty()){earliest->change{it.copy(earliest=earliest)}};CpFieldError(errors,"search.earliest_at");CpDateTime("latest",search.latest.orEmpty()){latest->change{it.copy(latest=latest)}};CpFieldError(errors,"search.latest_at");CpCheck("search_public",search.public){public->change{it.copy(public=public)}};CpCheck("search_create",search.alerts){alerts->change{it.copy(alerts=alerts)}}
        CpButton("save",!state.busy && !search.earliest.isNullOrBlank() && !search.latest.isNullOrBlank()){model.saveSearch()}
    }
}
