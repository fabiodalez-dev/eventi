package it.fabiodalez.incitta.ui

import it.fabiodalez.incitta.appContainer
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import coil3.compose.AsyncImage
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.data.*
import it.fabiodalez.incitta.ui.management.common.FormTextField
import it.fabiodalez.incitta.ui.management.common.resolve
import kotlinx.serialization.Serializable

/** L'unica voce della pila della community: serve a dare al suo ViewModel uno stato salvato e una fine. */
@Serializable
internal data object CommunityHome

/*
 * La community. Sezioni, moduli, esiti e rete stanno in `CommunityViewModel`;
 * qui restano l'aspetto e quello che riguarda il guscio (accedere, aprire un
 * evento, tornare ai passaggi dopo la verifica).
 *
 * Il `NavHost` ha una sola destinazione: la pila delle sezioni la tiene il
 * ViewModel. Serve perché la voce della pila dà al ViewModel il suo
 * `SavedStateHandle`, e `ScreenViewModels` lo chiude quando la community si
 * chiude davvero.
 */
@Composable
internal fun CommunityScreen(session: Session?, padding: PaddingValues, savedIds: Set<Long>, initial: String = "feed",
    onBack: () -> Unit, onLogin: () -> Unit, onOpen: (Occurrence) -> Unit, onSave: (Long) -> Unit, onProfileSaved: () -> Unit,
    onDestination: (String) -> Unit = {}) = ScreenViewModels {
    val container = appContainer()
    /* Quello che arriva dal guscio, sempre aggiornato: così il grafo del `NavHost` non si ricostruisce a ogni ricomposizione. */
    val host = rememberUpdatedState(CommunityHost(session, padding, savedIds, initial, onBack, onLogin, onOpen, onSave, onProfileSaved, onDestination))
    NavHost(rememberNavController(), startDestination = CommunityHome, modifier = Modifier.fillMaxSize(),
        enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None }, popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }) {
        composable<CommunityHome> {
            val now = host.value
            val model: CommunityViewModel = screenViewModel { CommunityViewModel(container.community(now.session?.token), container.whatsappHandshake, it, now.initial, now.session?.user) }
            CommunityContent(model, now.session, now.padding, now.savedIds, now.initial, now.onBack, now.onLogin, now.onOpen, now.onSave, now.onProfileSaved, now.onDestination)
        }
    }
}

private class CommunityHost(val session: Session?, val padding: PaddingValues, val savedIds: Set<Long>, val initial: String,
    val onBack: () -> Unit, val onLogin: () -> Unit, val onOpen: (Occurrence) -> Unit, val onSave: (Long) -> Unit, val onProfileSaved: () -> Unit, val onDestination: (String) -> Unit)

@Composable
private fun CommunityContent(model: CommunityViewModel, session: Session?, padding: PaddingValues, savedIds: Set<Long>, initial: String,
    onBack: () -> Unit, onLogin: () -> Unit, onOpen: (Occurrence) -> Unit, onSave: (Long) -> Unit, onProfileSaved: () -> Unit, onDestination: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val saved = state.saved
    val route = state.route
    val busy = state.busy
    val user = state.user
    val errors = state.errors
    val token = session?.token
    val whatsappCode by it.fabiodalez.incitta.community.WhatsappAutofill.received.collectAsState()
    val profileSaved by rememberUpdatedState(onProfileSaved)
    val navigate: (String) -> Unit = model::navigate
    fun back() { if (!model.back()) onBack() }
    BackHandler { back() }
    LaunchedEffect(model, initial) { model.open(initial) }
    LaunchedEffect(model, whatsappCode) {
        if (it.fabiodalez.incitta.community.shouldNavigateToWhatsapp(whatsappCode, token, System.currentTimeMillis())) model.openWhatsapp()
    }
    LaunchedEffect(model) { model.events.collect { event -> when (event) { CommunityEvent.ProfileSaved -> profileSaved() } } }
    Column(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()).verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { back() }) { Text(stringResource(R.string.community_back)) }
            TextButton(onClick = { model.refresh() }) { Text(stringResource(R.string.community_refresh)) }
        }
        Text(stringResource(R.string.community_title), style = MaterialTheme.typography.headlineLarge)
        PeekTabRow {
            TextButton(onClick = { if (session != null) navigate("feed") else onLogin() }) { Text(stringResource(R.string.community_feed)) }
            TextButton(onClick = { navigate("people") }) { Text(stringResource(R.string.community_people)) }
            TextButton(onClick = { if (session != null) navigate("settings") else onLogin() }) { Text(stringResource(R.string.community_profile)) }
            TextButton(onClick = { if (session != null) navigate("inbox") else onLogin() }) { Text(stringResource(R.string.community_inbox)) }
        }
        saved.error?.let { Text(it.ifBlank { stringResource(R.string.community_error) }, color = MaterialTheme.colorScheme.error) }
        /* Gli errori sono tutti sotto i campi: in cima basta dire di guardarli. */
        if (saved.error == null && saved.fieldErrors.isNotEmpty()) Text(stringResource(R.string.management_form_fix), color = MaterialTheme.colorScheme.error)
        saved.status?.let { Text(stringResource(it.text()), color = Acid) }
        saved.notice?.let { Text(stringResource(it.text()), color = MaterialTheme.colorScheme.onSurface) }
        if (user?.emailVerified == false) {
            Text(stringResource(R.string.community_email), color = Muted)
            OutlinedButton(enabled = !busy, onClick = { model.resendEmail() }) { Text(stringResource(R.string.community_email_send)) }
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (val section = state.section) {
            null -> Unit
            is CommunitySection.Feed -> {
                CommunityCheck(stringResource(R.string.community_discover), saved.filters.discover) { model.discover(it) }
                CommunityCheck(stringResource(R.string.community_event_order), saved.filters.eventOrder) { model.eventOrder(it) }
                CommunityCheck(stringResource(R.string.community_past), saved.filters.past) { model.past(it) }
                if (section.posts.isEmpty()) { Text(stringResource(R.string.community_empty), color = Muted); OutlinedButton(onClick = { navigate("people") }) { Text(stringResource(R.string.community_people)) } }
                section.posts.forEach { post -> CommunityPostCard(post, token, savedIds, onOpen, onSave, { navigate("profile/$it") }, { navigate("post/$it") }, { navigate("save/$it") }) }
            }
            is CommunitySection.People -> {
                OutlinedTextField(saved.filters.search, { model.search(it) }, label = { Text(stringResource(R.string.community_search)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(onClick = { model.submitSearch() }) { Text(stringResource(R.string.community_people)) }
                CommunityCheck(stringResource(R.string.community_featured), saved.filters.featured) { model.featured(it) }
                if (section.people.isEmpty()) Text(stringResource(R.string.community_no_people), color = Muted)
                section.people.forEach { person ->
                    CommunityPerson(person, token) { navigate("profile/${person.handle.orEmpty()}") }
                    if (!person.isOwn) OutlinedButton(enabled = !busy, onClick = { if(session == null) onLogin() else model.follow(person.userId, person.isFollowing) }) { Text(stringResource(if(person.isFollowing) R.string.community_unfollow else R.string.community_follow)) }
                    HorizontalDivider(color = Rule)
                }
            }
            is CommunitySection.Profile -> {
                val profile = section.page.profile
                CommunityPerson(profile, token) { }
                Text(stringResource(R.string.community_counts, profile.followersCount, profile.followingCount), color = Muted)
                if (profile.isOwn) Button(onClick = { navigate("settings") }) { Text(stringResource(R.string.community_profile)) }
                else {
                    Button(enabled = !busy, onClick = { if (session == null) onLogin() else model.follow(profile.userId, profile.isFollowing) }) { Text(stringResource(if(profile.isFollowing) R.string.community_unfollow else R.string.community_follow)) }
                    if (session != null) {
                        TextButton(onClick = { model.askBlock(profile.userId, true) }, enabled = !busy) { Text(stringResource(R.string.community_block)) }
                        Text(stringResource(R.string.community_block_help), color = Muted, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { model.askReport("community_profile", profile.id) }) { Text(stringResource(R.string.community_report)) }
                    }
                }
                section.page.venues.takeIf { it.isNotEmpty() }?.let { venues ->
                    Text(stringResource(R.string.community_venues), style = MaterialTheme.typography.titleLarge)
                    /* Il server manda lo `slug` del locale, non un indirizzo: il guscio apre la sua scheda nell'app. */
                    venues.forEach { venue -> TextButton(onClick = { communityVenueUrl(venue.slug)?.let(onDestination) }) { Text(venue.name) } }
                }
                CommunityCheck(stringResource(R.string.community_past), saved.filters.past) { model.past(it) }
                section.page.participations.forEach { occurrence ->
                    TextButton(onClick = { onOpen(occurrence) }) { Text("${occurrence.title} · ${shortDate(occurrence.startsAt)}") }
                }
                section.page.posts.forEach { post -> CommunityPostCard(post, token, savedIds, onOpen, onSave, { navigate("profile/$it") }, { navigate("post/$it") }, { navigate("save/$it") }) }
            }
            is CommunitySection.Post -> {
                val post = section.page.post
                val comments = section.page.comments
                val form = saved.post
                CommunityPostCard(post, token, savedIds, onOpen, onSave, { navigate("profile/$it") }, {}, { navigate("save/$it") })
                if (session != null) TextButton(onClick = { model.askReport("community_post", post.id) }) { Text(stringResource(R.string.community_report)) }
                Text(stringResource(R.string.community_comments), style = MaterialTheme.typography.titleLarge)
                if (comments.isEmpty()) Text(stringResource(R.string.community_no_comments), color = Muted)
                comments.forEach { comment ->
                    val parent = comment.parentId ?: 0
                    Column(Modifier.padding(start = if(parent > 0) 18.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorizontalDivider(color = Rule)
                        val handle = comment.handle.orEmpty()
                        // A hidden author arrives as "Utente" with no handle: it stays plain text, not a dead link.
                        Box(Modifier.heightIn(min = 48.dp).then(if (handle.isNotBlank()) Modifier.clickable(role = Role.Button) { navigate("profile/$handle") } else Modifier), contentAlignment = Alignment.CenterStart) {
                            Text(comment.displayName, style = MaterialTheme.typography.titleSmall)
                        }
                        if (parent > 0) Text("${stringResource(R.string.community_reply_to)} ${comments.firstOrNull { it.id == parent }?.displayName ?: stringResource(R.string.community_member)}", color = Muted, style = MaterialTheme.typography.labelSmall)
                        Text(comment.body)
                        if(post.canComment && parent == 0L) TextButton(onClick = { model.replyTo(comment.id) }) { Text(stringResource(R.string.community_reply)) }
                        if(comment.canDelete) TextButton(enabled = !busy, onClick = { model.askDeleteComment(comment.id) }) { Text(stringResource(R.string.community_delete_comment)) }
                        if(session != null) TextButton(onClick = { model.askReport("community_comment", comment.id) }) { Text(stringResource(R.string.community_report)) }
                    }
                }
                if(post.canComment) {
                    form.replyTo?.let { Text("${stringResource(R.string.community_reply_to)} #$it"); TextButton(onClick = { model.replyTo(null) }) { Text(stringResource(R.string.community_cancel)) } }
                    FormTextField(form.body, { model.commentBody(it) }, stringResource(R.string.community_write), errors, "post.body", minLines = 3)
                    Button(enabled = !busy && form.body.isNotBlank(), onClick = { model.sendComment() }) { Text(stringResource(R.string.community_send)) }
                } else { Text(stringResource(R.string.community_verify_required), color = Muted); Button(onClick = { if(session == null) onLogin() else navigate(if(user?.communityAccess?.eligible == true) "settings" else "whatsapp") }) { Text(stringResource(R.string.community_whatsapp)) } }
            }
            is CommunitySection.Whatsapp -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CommunityWhatsapp(section.state, saved.whatsapp, busy, errors, token, model) { navigate("settings") }
                if(!section.state.verified) TextButton(enabled = !busy, onClick = { model.skipWhatsapp() }) { Text(stringResource(R.string.community_later)) }
            }
            is CommunitySection.Settings -> {
                if(!section.settings.verified) { Text(stringResource(R.string.community_verify_required)); Button(onClick = { navigate("whatsapp") }) { Text(stringResource(R.string.community_whatsapp)) } }
                else CommunityProfileEditor(section.settings, saved.profile, state.handleStatus?.resolve(), busy, errors, model)
                TextButton(onClick = { navigate("whatsapp") }) { Text(stringResource(R.string.community_whatsapp)) }
                TextButton(onClick = { navigate("followers") }) { Text(stringResource(R.string.community_followers)) }
            }
            is CommunitySection.Composer -> CommunityPublicationEditor(saved.publication, section.composer.access.canPublish, busy, errors, model) { navigate(if(section.composer.access.requiredStep == "profile") "settings" else "whatsapp") }
            is CommunitySection.Relations -> {
                val relations = section.relations
                PeekTabRow {
                    TextButton(onClick = { navigate("following") }) { Text(stringResource(R.string.community_following_list)) }
                    TextButton(onClick = { navigate("followers") }) { Text(stringResource(R.string.community_followers)) }
                    TextButton(onClick = { navigate("blocks") }) { Text(stringResource(R.string.community_safety)) }
                }
                Text(stringResource(R.string.community_followers), style = MaterialTheme.typography.titleLarge)
                (if(route == "blocks") emptyList() else if(route == "following") relations.following else relations.followers).forEach { follower -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { follower.handle?.takeIf { it.isNotEmpty() }?.let { navigate("profile/$it") } }) { Text(follower.displayName) }
                    if(route == "following") TextButton(enabled = !busy, onClick = { model.follow(follower.userId, true) }) { Text(stringResource(R.string.community_unfollow)) }
                    else TextButton(enabled = !busy, onClick = { model.askBlock(follower.userId, false) }) { Text(stringResource(R.string.community_more_actions)) }
                } }
                (if(route == "blocks") relations.blocks else emptyList()).forEach { block -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(block.displayName); TextButton(enabled = !busy, onClick = { model.unblock(block.userId) }) { Text(stringResource(R.string.community_unblock)) }
                } }
            }
            is CommunitySection.Inbox -> {
                TextButton(enabled = !busy, onClick = { model.readAllNotices() }) { Text(stringResource(R.string.community_read_all)) }
                if (section.notices.data.isEmpty()) Text(stringResource(R.string.community_no_notifications), color = Muted)
                section.notices.data.forEach { notification ->
                    val item = notification.data
                    Text(item.title, style = MaterialTheme.typography.titleMedium); Text(item.body, color = Muted)
                    val url = item.url
                    val native = when { url.contains("/bacheca/post/") -> url.substringAfterLast('/').toLongOrNull()?.let { "post/$it" }; url.endsWith("/persone-che-mi-seguono") -> "followers"; else -> null }
                    if (native != null) TextButton(onClick = { navigate(native) }) { Text(stringResource(R.string.community_open)) }
                    else if (url.isNotBlank()) TextButton(onClick = { onDestination(url) }) { Text(stringResource(R.string.community_open)) }
                    HorizontalDivider(color = Rule)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if(saved.page > 1 && route != "inbox") OutlinedButton(onClick = { model.previousPage() }) { Text(stringResource(R.string.community_previous)) }
            if(route == "inbox" && saved.cursors.size > 1) OutlinedButton(onClick = { model.previousPage() }) { Text(stringResource(R.string.community_previous)) }
            if(state.hasMore) OutlinedButton(onClick = { model.nextPage() }) { Text(stringResource(R.string.community_next)) }
        }
    }
    saved.report?.let { target ->
        AlertDialog(onDismissRequest = { model.closeReport() }, title = { Text(stringResource(R.string.community_report)) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                saved.error?.let { Text(it.ifBlank { stringResource(R.string.community_error) }, color = MaterialTheme.colorScheme.error) }
                FormTextField(target.note, { model.reportNote(it) }, stringResource(R.string.community_report_note), errors, "report.note", modifier = Modifier)
            }
        }, confirmButton = {
            Row {
                TextButton(enabled = !busy, onClick = { model.sendReport("offensive") }) { Text(stringResource(R.string.community_report_offensive)) }
                TextButton(enabled = !busy, onClick = { model.sendReport("spam") }) { Text(stringResource(R.string.community_report_spam)) }
            }
        }, dismissButton = { TextButton(onClick = { model.closeReport() }) { Text(stringResource(R.string.community_cancel)) } })
    }
    if (saved.deleteComment != null) AlertDialog(onDismissRequest = { model.dismissDeleteComment() }, title = { Text(stringResource(R.string.community_delete_comment)) }, text = { Text(stringResource(R.string.community_delete_comment_help)) }, confirmButton = {
        TextButton(enabled = !busy, onClick = { model.confirmDeleteComment() }) { Text(stringResource(R.string.community_delete_comment)) }
    }, dismissButton = { TextButton(onClick = { model.dismissDeleteComment() }) { Text(stringResource(R.string.community_cancel)) } })
    if (saved.block != null) AlertDialog(onDismissRequest = { model.dismissBlock() }, title = { Text(stringResource(R.string.community_block)) }, text = { Text(stringResource(R.string.community_block_help)) }, confirmButton = {
        TextButton(enabled = !busy, onClick = { model.confirmBlock() }) { Text(stringResource(R.string.community_block)) }
    }, dismissButton = { TextButton(onClick = { model.dismissBlock() }) { Text(stringResource(R.string.community_cancel)) } })
}

/** L'esito riuscito di un'azione, nel testo di `res/values`. */
private fun CommunityStatus.text(): Int = when (this) {
    CommunityStatus.SAVED -> R.string.community_saved
    CommunityStatus.BLOCKED -> R.string.community_blocked
    CommunityStatus.UNBLOCKED -> R.string.community_unblocked
    CommunityStatus.COMMENT_DELETED -> R.string.community_comment_deleted
    CommunityStatus.REPORTED -> R.string.community_reported
    CommunityStatus.READ_ALL -> R.string.community_read_all_done
}

private fun CommunityAdvice.text(): Int = when (this) {
    CommunityAdvice.WHATSAPP_UNCERTAIN -> R.string.community_wa_send_uncertain
}

@Composable
private fun CommunityPerson(person: CommunityProfile, token: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // Same convention as RichImage: photos are desaturated in the dark theme, in colour in the light one.
        val matrix = remember { ColorMatrix().apply { setToSaturation(0f) } }
        person.avatarUrl?.takeIf { it.isNotBlank() }?.let { AsyncImage(communityAvatarRequest(LocalContext.current, it, token), null, Modifier.size(64.dp), colorFilter = if (isLightTheme) null else ColorFilter.colorMatrix(matrix)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(person.displayName, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.community_verified), color = Acid, style = MaterialTheme.typography.labelSmall)
            person.bio?.takeIf { it.isNotBlank() }?.let { Text(it, color = Muted) }
        }
    }
}

@Composable
private fun CommunityPostCard(post: CommunityPost, token: String?, saved: Set<Long>, onOpen: (Occurrence) -> Unit, onSave: (Long) -> Unit,
    onPerson: (String) -> Unit, onPost: (Long) -> Unit, onPrivacy: (Long) -> Unit) {
    HorizontalDivider(color = Rule)
    val author = post.author
    CommunityPerson(author, token) { onPerson(author.handle.orEmpty()) }
    Text(stringResource(if(post.intent == "attend") R.string.community_attend else R.string.community_recommend), color = Acid)
    post.body?.takeIf { it.isNotBlank() }?.let { Text(it) }
    val json = appContainer().api.json
    val occurrence = remember(post) { post.occurrence(json) }
    occurrence?.let { EventRow(it, it.occurrenceId in saved, onOpen, onSave, layout = LocalCardLayout.current.takeUnless { layout -> layout == "grid" } ?: "full") }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = { onPost(post.id) }) { Text(stringResource(R.string.community_comments)) }
        if(post.isOwn && occurrence != null) TextButton(onClick = { onPrivacy(occurrence.occurrenceId) }) { Text(stringResource(R.string.community_save_privacy)) }
    }
}

@Composable
internal fun CommunityCheck(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onChange(!checked) }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Checkbox(checked, onCheckedChange = null); Text(label, Modifier.padding(top = 12.dp))
    }
}
