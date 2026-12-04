package it.fabiodalez.incitta.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged

/** La conversazione di una richiesta. Rete, attese e messaggi stanno in `CarpoolChatViewModel`; qui resta quello che si vede e dove sta l'elenco. */
@Composable
internal fun CpChat(model:CarpoolChatViewModel,onRequest:(Long)->Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val messages=state.messages
    val form=state.form
    val busy=state.busy
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val list=rememberLazyListState()
    /* La lettura periodica gira solo con la schermata in primo piano. */
    LifecycleResumeEffect(model) {model.resumed();onPauseOrDispose {model.paused()}}
    LaunchedEffect(model,list) {snapshotFlow {!list.canScrollForward}.collect(model::atEnd)}
    LaunchedEffect(model,list,lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            snapshotFlow {val last=state.messages.lastOrNull()?.id ?: 0L;if(!list.canScrollForward && list.layoutInfo.visibleItemsInfo.any{it.key==last}) last else 0L}
                .distinctUntilChanged().collect(model::visible)
        }
    }
    /* L'ultima richiesta di scendere in fondo già eseguita. Salvata: dopo una rotazione non si riporta in fondo chi stava rileggendo più su. */
    var followed by rememberSaveable {mutableIntStateOf(0)}
    LaunchedEffect(state.toEnd) {
        if(state.toEnd==followed) return@LaunchedEffect
        followed=state.toEnd
        // A dedicated older-page item precedes messages.
        if(state.messages.isNotEmpty()) {if(state.animateToEnd) list.animateScrollToItem(state.messages.size) else list.scrollToItem(state.messages.size)}
    }
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        state.data?.let {row ->
            Text(row.offer.eventTitle,style=MaterialTheme.typography.titleMedium)
            cpLine(row.offer.zone.orEmpty(),row.offer.departureLabel.orEmpty()).takeIf{it.isNotBlank()}?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
            CpButton("open_details"){onRequest(row.ride.id)}
            TextButton(onClick={model.edit{it.copy(settingsOpen=!it.settingsOpen)}}){Text(cpText("chat_settings"))}
            if(form.settingsOpen){CpCheck("muted",row.muted){model.mute(it)};CpCheck("archive_chat",row.archived){model.archive(it)}}
        }
        Text(cpText("chat_context"),style=MaterialTheme.typography.bodySmall)
        state.errors.general?.let{Text(it,color=MaterialTheme.colorScheme.error);CpButton("retry",!busy){model.retry()}}
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(vertical=12.dp)) {
            item(key="older") {if(state.previousAvailable && messages.isNotEmpty()) CpButton("older",!busy){model.older()}}
            items(messages,key={it.id}) {message ->
                Column(Modifier.fillMaxWidth(),horizontalAlignment=if(message.mine)androidx.compose.ui.Alignment.End else androidx.compose.ui.Alignment.Start) {
                    Column(Modifier.fillMaxWidth(.87f).background(MaterialTheme.colorScheme.surfaceVariant,ControlShape).padding(12.dp)) {
                        Text(message.body);Text(message.createdAt,style=MaterialTheme.typography.labelSmall)
                        TextButton(onClick={model.startReport(message.id)}){Text(cpText("report"))}
                    }
                }
            }
        }
        if(state.data?.writable==true) {
            val refused=state.errors.field("message.body")
            OutlinedTextField(form.text,{text->if(text.length<=2000)model.edit{it.copy(text=text)}},label={Text(cpText("message"))},modifier=Modifier.fillMaxWidth(),maxLines=4,enabled=!busy,
                isError=refused!=null,supportingText=refused?.let{message->{Text(message)}})
            CpButton("send",form.text.isNotBlank()&&!busy){model.send()}
        } else Text(cpText("chat_readonly"),modifier=Modifier.padding(vertical=12.dp))
    }
    if(form.reporting!=null) AlertDialog(onDismissRequest={model.closeReport()},title={Text(cpText("report"))},text={Column{CpField("details",form.reportBody,2000,{body->model.edit{it.copy(reportBody=body)}},true,state.errors,"report.body");state.errors.general?.let{Text(it,color=MaterialTheme.colorScheme.error)}}},
        confirmButton={CpButton("send",form.reportBody.trim().length>=5&&!busy){model.sendReport()}},dismissButton={CpButton("back",!busy){model.closeReport()}})
}
