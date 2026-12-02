package it.fabiodalez.incitta.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import it.fabiodalez.incitta.data.*
import it.fabiodalez.incitta.ui.management.common.FormErrors
import it.fabiodalez.incitta.ui.management.common.FormTextField

@Composable
internal fun CpButton(key: String, enabled: Boolean = true, action: () -> Unit) {
    OutlinedButton(onClick=action, enabled=enabled, modifier=Modifier.heightIn(min=48.dp)) { Text(cpText(key)) }
}
/** The main action of a screen: filled once it can be used, so it is clear when the form is complete. */
@Composable
internal fun CpPrimaryButton(key: String, enabled: Boolean = true, action: () -> Unit) {
    androidx.compose.material3.Button(onClick=action, enabled=enabled, modifier=Modifier.heightIn(min=48.dp)) { Text(cpText(key)) }
}
/** Un campo di testo dei passaggi; con `errors` e `field` mostra sotto di sé l'errore del server per quel campo, come nella gestione. */
@Composable
internal fun CpField(key: String, value: String, limit: Int, onChange: (String) -> Unit, multiline: Boolean = false, errors: FormErrors = FormErrors.None, field: String = "") {
    FormTextField(value, { if(it.length <= limit) onChange(it) }, cpText(key), errors, field, singleLine=!multiline, minLines=if(multiline) 3 else 1)
}
/** L'errore del server per un campo che non è una casella di testo (posti, data, scelta, spunta): sta sotto il controllo. */
@Composable
internal fun CpFieldError(errors: FormErrors, field: String) {
    errors.field(field)?.let { Text(it, color=MaterialTheme.colorScheme.error, style=MaterialTheme.typography.bodySmall) }
}
@Composable
internal fun CpCheck(key: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) { Checkbox(checked, onChange); Text(cpText(key), modifier=Modifier.weight(1f)) }
}
@Composable
internal fun CpChoice(key: String, value: String, options: List<Pair<String,String>>, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Text(cpText(key), style=MaterialTheme.typography.labelLarge)
    Box { OutlinedButton(onClick={expanded=true}, modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text(cpText(options.firstOrNull { it.first == value }?.second ?: options.first().second)) }
        DropdownMenu(expanded, {expanded=false}) { options.forEach { (id,label) -> DropdownMenuItem(text={Text(cpText(label))}, onClick={onChange(id);expanded=false}) } } }
}
@Composable
internal fun CpSeats(value: Int, onChange: (Int) -> Unit, maximum: Int = 8) {
    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Text(cpText("seats"), modifier=Modifier.weight(1f))
        OutlinedButton(onClick={onChange(value-1)}, enabled=value>1, modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp)) { Text("−") }
        Text(value.toString(), modifier=Modifier.padding(12.dp))
        OutlinedButton(onClick={onChange(value+1)}, enabled=value<maximum, modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp)) { Text("+") }
    }
}
@Composable
internal fun CpDateTime(key: String, value: String, onChange: (String) -> Unit) {
    val context=LocalContext.current
    val parsed=runCatching { LocalDateTime.parse(value) }.getOrElse { LocalDateTime.now().plusHours(1).withSecond(0).withNano(0) }
    Text(cpText(key), style=MaterialTheme.typography.labelLarge)
    OutlinedButton(onClick={ android.app.DatePickerDialog(context, {_,y,m,d ->
        android.app.TimePickerDialog(context,{_,h,min -> onChange(LocalDateTime.of(y,m+1,d,h,min).toString())},parsed.hour,parsed.minute,true).show()
    },parsed.year,parsed.monthValue-1,parsed.dayOfMonth).show() },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
        Text(parsed.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")))
    }
}
internal val cpAccessibility = listOf("not_specified", "folding_chair", "wheelchair_space").map { it to "RideAccessibility.$it" }
internal val cpLegs = listOf("outbound", "return").map { it to "RideLeg.$it" }
internal fun cpLocal(value: String, zone: String): String = runCatching { java.time.Instant.parse(value).atZone(java.time.ZoneId.of(zone.ifBlank { "Europe/Rome" })).toLocalDateTime().withSecond(0).withNano(0).toString() }.getOrDefault("")

/** Il modulo di un'offerta, nuova o da modificare. Quello che c'è scritto sta in `CarpoolOfferFormViewModel`, non qui. */
@Composable
internal fun CpOfferForm(data: CarpoolCreatePage, state: CarpoolUi<CarpoolCreatePage, CarpoolOfferForm>, model: CarpoolOfferFormViewModel) {
    val form=state.form
    val busy=state.busy
    val errors=state.errors
    val creating=!model.editing
    if(creating && data.templates.isNotEmpty()) {
        var expanded by remember { mutableStateOf(false) }
        Box { CpButton("templates") { expanded=true }; DropdownMenu(expanded,{expanded=false}) { data.templates.forEach { template -> DropdownMenuItem(text={Text(template.name)},onClick={
            model.useTemplate(template);expanded=false
        }) } } }
    }
    if(creating) { CpChoice("seek",form.leg,cpLegs) {leg -> model.edit {it.copy(leg=leg)}}; CpFieldError(errors,"offer.leg") }
    CpField(if(form.leg=="return") "return_zone" else "zone",form.zone,120,{zone -> model.edit {it.copy(zone=zone)}},errors=errors,field="offer.zone")
    CpDateTime("departure",form.departure) {departure -> model.edit {it.copy(departure=departure)}}
    CpFieldError(errors,"offer.departure_at")
    CpSeats(form.seats,{seats -> model.edit {it.copy(seats=seats)}});Text(cpText("seat_help"),style=MaterialTheme.typography.bodySmall)
    CpFieldError(errors,"offer.capacity")
    CpChoice("accessibility",form.accessibility,cpAccessibility) {accessibility -> model.edit {it.copy(accessibility=accessibility)}}
    CpFieldError(errors,"offer.accessibility")
    Text(cpText("accessibility_disclaimer"),style=MaterialTheme.typography.bodySmall)
    CpField("accessibility_note",form.accessibilityNote,300,{note -> model.edit {it.copy(accessibilityNote=note)}},errors=errors,field="offer.accessibility_note")
    Text(cpText("stops")); (0..2).forEach { index -> CpField("stop",form.stops.getOrNull(index).orEmpty(),120,{value -> model.stop(index,value)}) }
    CpFieldError(errors,"offer.stops")
    CpField("note",form.note,500,{note -> model.edit {it.copy(note=note)}},true,errors,"offer.note")
    if(creating) { CpCheck("driver_declaration",form.declaration) {declaration -> model.edit {it.copy(declaration=declaration)}}; CpFieldError(errors,"offer.driver_declaration") }
    CpButton(if(creating) "create" else "update", !busy && form.zone.isNotBlank() && form.departure.isNotBlank() && (!creating || form.declaration)) {model.submit(false)}
    if(creating) CpButton("draft",!busy && form.zone.isNotBlank() && form.declaration) {model.submit(true)}
}
