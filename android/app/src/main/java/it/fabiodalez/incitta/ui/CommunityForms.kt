package it.fabiodalez.incitta.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.data.*
import it.fabiodalez.incitta.ui.management.common.FormErrors
import it.fabiodalez.incitta.ui.management.common.FormTextField

/*
 * I moduli della community. Nessuno tiene più il suo stato: i valori
 * arrivano da `CommunityViewModel` (che li conserva nello stato salvato) e
 * ogni modifica torna a lui. Gli errori del server per un campo stanno
 * sotto quel campo.
 */

/**
 * La verifica del numero con WhatsApp. Il codice arrivato dall'app di
 * WhatsApp entra nel campo (`autofill`), ma a confermarlo resta la persona.
 * Riceve valori e funzioni invece del ViewModel, così si prova da solo.
 */
@Composable
internal fun CommunityWhatsapp(data: WhatsappState, form: CommunityWhatsappForm, busy: Boolean, errors: FormErrors, token: String?,
    change: ((CommunityWhatsappForm) -> CommunityWhatsappForm) -> Unit, autofill: (String) -> Unit,
    send: () -> Unit, confirm: () -> Unit, revoke: () -> Unit, onProfile: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val incoming by it.fabiodalez.incitta.community.WhatsappAutofill.received.collectAsState()
    val challenge = data.challengeId.orEmpty()
    LaunchedEffect(incoming, challenge) {
        if (!form.autofilled && token != null) it.fabiodalez.incitta.community.WhatsappAutofill.take(context, token, challenge)?.let(autofill)
    }
    Text(stringResource(R.string.community_whatsapp), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(if(data.exempt) R.string.community_wa_exempt else R.string.community_wa_lead), color = Muted)
    if(data.verified) {
        Text(stringResource(R.string.community_verified), color = Acid)
        Button(onClick = onProfile) { Text(stringResource(R.string.community_profile)) }
        TextButton(onClick = { change { it.copy(revokeAsk = true) } }) { Text(stringResource(R.string.community_wa_revoke)) }
    } else if(!data.available) Text(stringResource(R.string.community_wa_unavailable), color = Muted)
    else {
        if(challenge.isNotBlank()) {
            Text(stringResource(R.string.community_wa_sent), color = Acid)
            if(form.autofilled) Text(stringResource(R.string.community_wa_autofilled), color = Acid)
            FormTextField(form.code, { code -> change { it.copy(code = code.filter(Char::isDigit).take(6)) } }, stringResource(R.string.community_wa_code), errors, "whatsapp.code",
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            Button(enabled = !busy && form.code.length == 6, onClick = confirm) { Text(stringResource(R.string.community_wa_confirm)) }
        }
        if(data.autofillAvailable) Text(stringResource(R.string.community_wa_autofill_help), color = Muted, style = MaterialTheme.typography.bodySmall)
        FormTextField(form.phone, { phone -> change { it.copy(phone = phone.take(30)) } }, stringResource(R.string.community_wa_phone), errors, "whatsapp.phone",
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
        Button(enabled = !busy && form.phone.startsWith('+'), onClick = send) { Text(stringResource(R.string.community_wa_send)) }
    }
    if(form.revokeAsk) AlertDialog(onDismissRequest = { change { it.copy(revokeAsk = false) } }, title = { Text(stringResource(R.string.community_wa_revoke)) }, text = { Text(stringResource(R.string.community_wa_revoke_help)) }, confirmButton = {
        TextButton(enabled = !busy, onClick = revoke) { Text(stringResource(R.string.community_wa_revoke)) }
    }, dismissButton = { TextButton(onClick = { change { it.copy(revokeAsk = false) } }) { Text(stringResource(R.string.community_cancel)) } })
}

/** La stessa verifica, collegata al ViewModel della community. */
@Composable
internal fun CommunityWhatsapp(data: WhatsappState, form: CommunityWhatsappForm, busy: Boolean, errors: FormErrors, token: String?, model: CommunityViewModel, onProfile: () -> Unit) =
    CommunityWhatsapp(data, form, busy, errors, token, model::whatsapp, model::autofill, model::sendCode, model::confirmCode, model::revokeWhatsapp, onProfile)

/** Il profilo pubblico: nome, nome utente (controllato mentre lo si scrive), visibilità, e sotto «Altre informazioni» bio, foto, città e locali abituali. */
@Composable
internal fun CommunityProfileEditor(data: CommunitySettings, form: CommunityProfileForm, handleStatus: String?, busy: Boolean, errors: FormErrors, model: CommunityViewModel) {
    val photoPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri -> model.profile { it.copy(avatar = uri?.toString()) } }
    Text(stringResource(R.string.community_profile), style = MaterialTheme.typography.titleLarge)
    FormTextField(form.name, { name -> model.profile { it.copy(name = name.take(80)) } }, stringResource(R.string.community_name), errors, "profile.display_name", singleLine = true)
    FormTextField(form.handle, { model.handle(it) }, stringResource(R.string.community_handle), errors, "profile.handle", singleLine = true)
    handleStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    TextButton(onClick = { model.profile { it.copy(optional = !it.optional) } }) { Text(stringResource(R.string.community_optional_profile)) }
    if(form.optional) {
    FormTextField(form.bio, { bio -> model.profile { it.copy(bio = bio.take(500)) } }, stringResource(R.string.community_bio), errors, "profile.bio", minLines = 3)
    OutlinedButton(enabled = !busy, onClick = { photoPicker.launch("image/*") }) { Text(stringResource(if (form.avatar == null) R.string.community_photo else R.string.community_photo_selected)) }
    Text(stringResource(R.string.community_city), style = MaterialTheme.typography.titleMedium)
    CommunityCheck(stringResource(R.string.community_no_city), form.city == 0L) { model.profile { it.copy(city = 0) } }
    data.cities.forEach { item -> CommunityCheck(item.name, form.city == item.id) { model.profile { it.copy(city = item.id) } } }
    }
    Text(stringResource(R.string.community_visibility), style = MaterialTheme.typography.titleMedium)
    listOf("public" to R.string.community_public, "members" to R.string.community_members, "private" to R.string.community_private_profile).forEach { (value, label) ->
        CommunityCheck(stringResource(label), form.visibility == value) { model.profile { it.copy(visibility = value) } }
    }
    if(form.visibility == "public") CommunityCheck(stringResource(R.string.community_index), form.indexable) { indexable -> model.profile { it.copy(indexable = indexable) } }
    if(form.optional) {
    Text(stringResource(R.string.community_venues), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.community_venues_help), color = Muted)
    OutlinedTextField(form.venueQuery, { query -> model.profile { it.copy(venueQuery = query) } }, label = { Text(stringResource(R.string.community_venue_search)) }, modifier = Modifier.fillMaxWidth())
    data.venues.filter { it.id in form.venues || it.name.contains(form.venueQuery, ignoreCase = true) }.forEach { venue -> CommunityCheck(venue.name, venue.id in form.venues) { checked -> model.profile { it.copy(venues = if(checked) (it.venues + venue.id).distinct() else it.venues - venue.id) } } }
    if(!data.profile?.avatarUrl.isNullOrBlank()) CommunityCheck(stringResource(R.string.community_remove_avatar), form.removeAvatar) { remove -> model.profile { it.copy(removeAvatar = remove) } }
    }
    /* Gli errori dei campi che non sono caselle di testo (la foto, la città, la visibilità, i locali) stanno qui, sopra «Salva». */
    listOf("avatar", "city_id", "visibility", "venue_ids").forEach { field -> errors.field("profile.$field")?.let { Text(it, color = MaterialTheme.colorScheme.error) } }
    Button(enabled = !busy && form.name.isNotBlank() && form.handle.length >= 3, onClick = { model.saveProfile() }) { Text(stringResource(R.string.community_save)) }
}

/** Come si vede un salvataggio: privato, oppure pubblicato in bacheca con due righe (solo con il profilo completo). */
@Composable
internal fun CommunityPublicationEditor(form: CommunityPublicationForm, verified: Boolean, busy: Boolean, errors: FormErrors, model: CommunityViewModel, verify: () -> Unit) {
    Text(stringResource(R.string.community_save_privacy), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.community_privacy_help), color = Muted)
    CommunityCheck(stringResource(R.string.community_private_save), !form.public) { model.publication { it.copy(public = false) } }
    if(verified) {
        CommunityCheck(stringResource(R.string.community_public_save), form.public) { model.publication { it.copy(public = true) } }
        if(form.public) FormTextField(form.body, { body -> model.publication { it.copy(body = body.take(500)) } }, stringResource(R.string.community_body), errors, "publication.body", minLines = 3)
    } else {
        Text(stringResource(R.string.community_verify_required), color = Muted)
        TextButton(onClick = verify) { Text(stringResource(R.string.community_whatsapp)) }
    }
    errors.field("publication.visibility")?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(enabled = !busy && (!form.public || verified), onClick = { model.savePublication() }) { Text(stringResource(R.string.community_save)) }
}
