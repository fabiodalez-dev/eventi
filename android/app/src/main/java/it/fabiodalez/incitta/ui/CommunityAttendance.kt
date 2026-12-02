package it.fabiodalez.incitta.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.appContainer
import it.fabiodalez.incitta.data.*

/** «Chi ci va» nella scheda di un evento. Stato e rete stanno in `CommunityAttendanceViewModel`, uno per l'attività, che segue la data mostrata. */
@Composable
internal fun CommunityAttendance(id: Long, session: Session?, saved: Boolean, navigate: (String) -> Unit, login: () -> Unit, refresh: () -> Unit) {
    val container = appContainer()
    val model: CommunityAttendanceViewModel = screenViewModel("community-attendance") { CommunityAttendanceViewModel(container::community, it) }
    val state by model.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val changed by rememberUpdatedState(refresh)
    LaunchedEffect(model, id, session?.token) { model.show(id, session?.token) }
    LaunchedEffect(model) { model.changes.collect { changed() } }
    /* Chiudendo la scheda (non ruotando lo schermo) il riquadro si svuota e le chiamate in corso si annullano. */
    DisposableEffect(model) { onDispose { if (activity?.isChangingConfigurations != true) model.hide() } }
    /* Finché il ViewModel non segue questa data (il primo istante, o il passaggio a un'altra) non c'è niente di suo da mostrare. */
    if (state.occurrenceId != id || state.unavailable) return
    val busy = state.busy
    Column(Modifier.fillMaxWidth().padding(top = 22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.community_attendance_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.community_attendance_help), style = MaterialTheme.typography.bodySmall, color = Muted)
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(onClick = { model.retry() }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(stringResource(R.string.community_attendance_retry)) } }
        val data = state.data
        if(data == null && state.error == null) Text(stringResource(R.string.community_attendance_loading))
        if(data != null) {
            Text(stringResource(R.string.community_attendance_count, data.count))
            data.attendees.forEach { person -> TextButton(onClick = { navigate("profile/${person.handle.orEmpty()}") }) { Text(person.displayName) } }
            val access = data.access
            val going = data.going
            if(going || access.canAttend) {
                OutlinedButton(enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), onClick = { model.toggle() }) { Text(stringResource(if(going) R.string.community_not_going else R.string.community_going)) }
            } else if(access.reason in listOf("suspended", "impersonation")) {
                Text(stringResource(R.string.community_attendance_blocked))
            } else {
                if(access.requiredStep.isNullOrBlank()) Text(stringResource(R.string.community_attendance_private))
                Button(onClick = { if(session == null) login() else navigate(if(access.requiredStep == "whatsapp") "whatsapp" else "settings") }) { Text(stringResource(R.string.community_attendance_setup)) }
            }
            if(session != null && saved) TextButton(onClick = { navigate("save/$id") }) { Text(stringResource(R.string.community_recommend_action)) }
        }
    }
}
