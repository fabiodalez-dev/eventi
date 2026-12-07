@file:Suppress("DEPRECATION")

package it.fabiodalez.incitta.ui

import it.fabiodalez.incitta.data.placeName
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.automirrored.outlined.Accessible
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import it.fabiodalez.incitta.data.isAhead
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import it.fabiodalez.incitta.AppUiState
import it.fabiodalez.incitta.data.EventDetail
import it.fabiodalez.incitta.data.isSoldOut
import it.fabiodalez.incitta.data.EventFilter
import it.fabiodalez.incitta.data.MapMarker
import it.fabiodalez.incitta.data.Occurrence
import it.fabiodalez.incitta.data.Price
import it.fabiodalez.incitta.data.Tag
import it.fabiodalez.incitta.data.Venue
import it.fabiodalez.incitta.data.coOrganizers
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.IconFactory
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import androidx.core.view.doOnLayout
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

private const val MAP_STYLE = "https://tiles.openfreemap.org/styles/dark"

@Composable
fun CompleteEventDetailScreen(
    detail: EventDetail,
    loadWeather: suspend (Long) -> it.fabiodalez.incitta.data.EventWeather,
    related: List<Occurrence>,
    savedIds: Set<Long>,
    onBack: () -> Unit,
    onSave: (Long) -> Unit,
    onVenue: (Venue) -> Unit,
    onTag: (Tag) -> Unit,
    onOpenEvent: (Occurrence) -> Unit,
    onReserve: (Occurrence) -> Unit,
    onOrganizer: (String) -> Unit = {},
    carpoolVerified: Boolean = false,
    onCarpool: (Long, Boolean) -> Unit = { _, _ -> },
    community: @Composable (Long) -> Unit = {},
    comments: @Composable () -> Unit = {},
    dateActions: @Composable (Occurrence) -> Unit = {},
    editionAction: @Composable () -> Unit = {},
    session: it.fabiodalez.incitta.data.Session? = null,
    onLogin: () -> Unit = {},
    onPollCreated: (String) -> Unit = {},
    onEmailConfirmed: () -> Unit = {},
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var proposing by androidx.compose.runtime.saveable.rememberSaveable(detail.id) { mutableStateOf(false) }
    val proposable = remember(detail) { it.fabiodalez.incitta.data.PollRules.selectable(detail.occurrences) }
    var collectionFor by remember(detail.id) { mutableStateOf<Long?>(null) }
    var carpoolPrompt by remember(detail.id) { mutableStateOf<Pair<Long,Boolean>?>(null) }
    carpoolPrompt?.let { (id, offer) -> AlertDialog(onDismissRequest={carpoolPrompt=null}, title={Text(cpText("free"))}, text={Text(cpText("onboarding"))}, confirmButton={CpButton("requirements"){carpoolPrompt=null;onCarpool(id,offer)}}, dismissButton={CpButton("back"){carpoolPrompt=null}}) }
    var posterLightbox by remember(detail.id) { mutableStateOf(false) }
    var galleryLightbox by remember(detail.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(detail.id) { scrollState.scrollTo(0) }
    Box(Modifier.fillMaxSize()) {
        Surface(Modifier.fillMaxSize(), color = Ink, contentColor = Paper) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                val posterUrl = detail.poster?.full ?: detail.poster?.card
                Box(Modifier.fillMaxWidth().heightIn(min = 440.dp)) {
                    PosterImage(posterUrl, Modifier.matchParentSize())
                    Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x18171412), Color(0xEB171412)))))
                    Column(Modifier.fillMaxWidth().heightIn(min = 440.dp).padding(24.dp), verticalArrangement = Arrangement.Bottom) {
                        Text(detail.category?.name.orEmpty(), color = Color(0xFFEDE7DF))
                        detail.occurrences.firstOrNull()?.let { Text("${shortDate(it.startsAt)} · ${clock(it.startsAt)}", color = Color(0xFFEDE7DF), modifier = Modifier.padding(top = 10.dp)) }
                        Text(detail.title, color = Color(0xFFFAF8F4), style = MaterialTheme.typography.displayMedium, modifier = Modifier.padding(top = 10.dp))
                        detail.venue?.let { venue -> Text(venue.name, color = Color(0xFFEDE7DF), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp).heightIn(min = 48.dp).clickable { onVenue(venue) }) }
                        detail.subtitle?.takeIf(String::isNotBlank)?.let { Text(it, color = Color(0xFFEDE7DF)) }
                        EventShareActions(detail.title, detail.url ?: "https://eventi.fabiodalez.it/eventi/${detail.slug}", Modifier.padding(top = 16.dp))
                    }
                }
                if (posterUrl != null) {
                    DetailSection("LOCANDINA") {
                        EventPoster(posterUrl, detail.id, Modifier.fillMaxWidth(), naturalAspect = true, onClick = { posterLightbox = true })
                        Text("Tocca per vedere la locandina a schermo intero.", modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }

                EventGallerySection(detail.gallery) { galleryLightbox = it }
                detail.video?.let { EventVideoSection(it) }

                val coOrganizers = detail.coOrganizers()
                if (detail.organizer.name != null || detail.externalLinks.isNotEmpty() || coOrganizers.isNotEmpty()) {
                    DetailSection("LINK E ORGANIZZATORE") {
                        detail.organizer.name?.let { name ->
                            LabeledValue("Organizza", name)
                            if (detail.organizer.slug != null) SmallLink("TUTTI GLI EVENTI DELL'ORGANIZZATORE") { onOrganizer(detail.organizer.slug) }
                            else if (detail.organizer.hostFallback && detail.venue != null) SmallLink("TUTTI GLI EVENTI DEL LOCALE") { onVenue(detail.venue) }
                            else detail.organizer.url?.let { url -> SmallLink("SITO DELL'ORGANIZZATORE") { openUrl(context, url) } }
                        }
                        coOrganizers.forEach { coOrganizer ->
                            SmallLink(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_coorganizer, coOrganizer.name.orEmpty())) { coOrganizer.slug?.let(onOrganizer) }
                        }
                        detail.externalLinks.forEach { link -> SmallLink(link.label.uppercase()) { openUrl(context, link.url) } }
                    }
                }

                DetailSection("QUANDO") {
                    if (detail.occurrences.isEmpty()) Text("Nessuna data futura disponibile.", color = Muted)
                    detail.occurrences.forEachIndexed { index, occurrence ->
                        if (index > 0) HorizontalDivider(Modifier.padding(vertical = 14.dp), color = Rule)
                        OccurrenceDateBlock(detail, occurrence, occurrence.occurrenceId in savedIds, onSave) { collectionFor = it }
                        // Prenotazione, passaggi e «chi ci va» solo per una data che si terrà e non è finita, come sul sito.
                        val ahead = occurrence.isAhead()
                        if (occurrence.bookingEnabled && ahead) {
                            Button(onClick = { onReserve(occurrence) }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), shape = ControlShape) {
                                Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.ticket_reserve))
                            }
                        }
                        dateActions(occurrence)
                        /* «Chi ci va» e i passaggi si aprono subito solo per la
                           prima data. Caricarli per ogni data di una rassegna
                           settimanale faceva una richiesta per data tutte
                           insieme, e il server rispondeva «Troppe richieste». */
                        var social by remember(occurrence.occurrenceId) { mutableStateOf(index == 0) }
                        if (!ahead) {
                            // niente: la data è annullata, rinviata o già finita
                        } else if (!social) {
                            TextButton(onClick = { social = true }, contentPadding = PaddingValues(0.dp), modifier = Modifier.padding(top = 8.dp)) {
                                Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.community_attendance_title) + " e passaggi")
                            }
                        } else {
                            community(occurrence.occurrenceId)
                            // Prima l'azione principale dell'evento, poi i passaggi per arrivarci.
                            Text(cpText("subtitle"), modifier=Modifier.padding(top=22.dp, bottom=10.dp), style=MaterialTheme.typography.bodySmall)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                CpButton("seek") {if(carpoolVerified) onCarpool(occurrence.occurrenceId,false) else carpoolPrompt=occurrence.occurrenceId to false}
                                CpButton("offer") {if(carpoolVerified) onCarpool(occurrence.occurrenceId,true) else carpoolPrompt=occurrence.occurrenceId to true}
                            }
                        }
                    }
                    /* Con più date la domanda è quando andarci: il sondaggio fra amici, come sul sito. */
                    if (proposable.size >= it.fabiodalez.incitta.data.PollRules.MIN_DATES) {
                        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = Rule)
                        androidx.compose.material3.OutlinedButton(onClick = { proposing = true }, shape = ControlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.polls_create))
                        }
                    }
                }

                detail.description?.takeIf(String::isNotBlank)?.let { description ->
                    DetailSection("DESCRIZIONE") {
                        Text(
                            text = description,
                            style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
                            maxLines = Int.MAX_VALUE,
                            overflow = TextOverflow.Clip,
                            softWrap = true,
                        )
                    }
                }

                if (detail.facts.isNotEmpty() || detail.ageRestriction != null || detail.language != null || detail.isOutdoor) {
                    DetailSection("INFORMAZIONI") {
                        detail.facts.forEach { LabeledValue(it.label, it.value) }
                        detail.ageRestriction?.let { LabeledValue("Età", it) }
                        detail.language?.let { LabeledValue("Lingua", languageName(it)) }
                        LabeledValue("Spazio", if (detail.isOutdoor) "All'aperto" else "Al coperto")
                    }
                }

                if (detail.occurrences.all { it.price == detail.price } || detail.booking.url != null || detail.price?.ticketUrl != null || detail.booking.phone != null) DetailSection("PREZZO") {
                    if (detail.occurrences.all { it.price == detail.price }) {
                    Text(priceText(detail.price), style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, color = Acid)
                    detail.price?.notes?.let { Text(it, color = Muted, modifier = Modifier.padding(top = 8.dp)) }
                    if (detail.tiers.isNotEmpty()) {
                        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = Rule)
                        detail.tiers.forEach { tier ->
                            val amount = tier.price?.let { formatEuro(it) } ?: "Prezzo non indicato"
                            LabeledValue(tier.name, "$amount · ${tierStatus(tier.status)}")
                            tier.note?.let { Text(it, color = Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium) }
                            tier.url?.let { url -> SmallLink("ACQUISTA") { openUrl(context, url) } }
                        }
                    }
                    }
                    val bookingUrl = detail.booking.url ?: detail.price?.ticketUrl
                    if (bookingUrl != null) {
                        Spacer(Modifier.height(12.dp))
                        ActionButton(if (detail.booking.required) "PRENOTAZIONE OBBLIGATORIA" else "BIGLIETTI", Icons.AutoMirrored.Outlined.OpenInNew) { openUrl(context, bookingUrl) }
                    }
                    detail.booking.phone?.let { phone -> SmallLink("PRENOTA AL TELEFONO · $phone") { dial(context, phone) } }
                }

                detail.venue?.takeIf { (detail.contentDetails as? JsonObject)?.get("attendance_mode")?.jsonPrimitive?.contentOrNull != "online" }?.let { venue ->
                    DetailSection("DOVE") {
                        Text(venue.name.uppercase(), style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, modifier = Modifier.heightIn(min = 48.dp).clickable { onVenue(venue) })
                        venue.type?.let { Text(it.replace('_', ' ').uppercase(), color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelMedium) }
                        venue.description?.let { Text(it, modifier = Modifier.padding(top = 10.dp)) }
                        Text(address(venue), color = Muted, modifier = Modifier.padding(top = 10.dp))
                        venue.phone?.let { SmallLink(it) { dial(context, it) } }
                        venue.email?.let { SmallLink(it) { openUrl(context, "mailto:$it") } }
                        venue.website?.let { SmallLink("VAI AL SITO") { openUrl(context, it) } }
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { onVenue(venue) },
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = ControlShape,
                            border = BorderStroke(2.dp, Acid),
                        ) { Text("SCOPRI IL LOCALE") }
                        if (venue.lat != null && venue.lng != null) {
                            Spacer(Modifier.height(14.dp))
                            PinnedMap(MapPoint(venue.lat, venue.lng, venue.name), Modifier.fillMaxWidth().height(250.dp)) { onVenue(venue) }
                            MapCaption("${venue.name} · TOCCA IL PUNTO PER APRIRE IL LOCALE")
                            Spacer(Modifier.height(10.dp))
                            ActionButton("INDICAZIONI", Icons.Outlined.Map) { directions(context, venue.lat, venue.lng, venue.name) }
                        }
                    }
                    if ((detail.contentDetails as? JsonObject)?.get("practical_items") == null) AccessibilitySection(venue)
                }

                if (detail.venue == null && detail.customLocation != null && (detail.contentDetails as? JsonObject)?.get("attendance_mode")?.jsonPrimitive?.contentOrNull != "online") {
                    val place = detail.customLocation
                    DetailSection("DOVE") {
                        Text((place.name ?: "LUOGO DELL'EVENTO").uppercase(), style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
                        Text(listOfNotNull(place.address, place.municipality).joinToString(" · "), color = Muted, modifier = Modifier.padding(top = 8.dp))
                        if (place.lat != null && place.lng != null) {
                            Spacer(Modifier.height(14.dp))
                            PinnedMap(MapPoint(place.lat, place.lng, place.name ?: detail.title), Modifier.fillMaxWidth().height(250.dp)) {
                                directions(context, place.lat, place.lng, place.name ?: detail.title)
                            }
                            MapCaption("${place.name ?: detail.title} · TOCCA IL PUNTO PER LE INDICAZIONI")
                            Spacer(Modifier.height(10.dp))
                            ActionButton("INDICAZIONI", Icons.Outlined.Map) { directions(context, place.lat, place.lng, place.name ?: detail.title) }
                        }
                    }
                }

                /*
                 * Lo stesso filo della scheda sul sito: prima la serata (meteo e
                 * «prima di andare» subito dopo «dove»), poi i tag e la comunità
                 * (commenti), e in fondo «Condividi», che non dice
                 * niente della serata. Prima condividere stava prima di meteo e
                 * informazioni pratiche, come sul sito dal telefono.
                 *
                 * Il meteo è una sezione sua, non una riga dentro «Quando», e
                 * `EventWeatherSection` non disegna niente quando la previsione
                 * non c'è, quindi qui non resta un riquadro vuoto.
                 */
                detail.occurrences.firstOrNull()?.let { EventWeatherSection(it.occurrenceId, loadWeather) }

                if (detail.occurrences.none { it.contentDetails != null }) EditorialInformation(detail.contentDetails)

                if (detail.tags.isNotEmpty()) {
                    DetailSection("TAG") {
                        PeekTabRow {
                            detail.tags.forEach { tag -> TagButton(tag) { onTag(tag) } }
                        }
                    }
                }

                comments()

                editionAction()

                DetailSection("CONDIVIDI") {
                    ActionButton("CONDIVIDI QUESTO EVENTO", Icons.Outlined.Share) { share(context, detail.title, detail.url ?: "https://eventi.fabiodalez.it/eventi/${detail.slug}") }
                }

                if (related.isNotEmpty()) {
                    DetailSection("EVENTI SIMILI") {
                        EventCards(related, savedIds, onOpenEvent, onSave)
                    }
                }

                Column(Modifier.padding(18.dp)) {
                    OutlinedButton(
                        onClick = { openUrl(context, "https://eventi.fabiodalez.it/eventi/${detail.slug}/segnala") },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = ControlShape,
                        border = BorderStroke(2.dp, Rule),
                    ) { Text("SEGNALA UN ERRORE") }
                    Spacer(Modifier.height(24.dp))
                }
                }
            }
        }
        if (posterLightbox) {
            PosterLightbox(
                url = detail.poster?.full ?: detail.poster?.card,
                title = detail.title,
                onClose = { posterLightbox = false },
            )
        }
        collectionFor?.let { occurrenceId ->
            AddToCollectionSheet(session, occurrenceId, onDismiss = { collectionFor = null }, onLogin = onLogin)
        }
        if (proposing) {
            ProposeDatesSheet(session, proposable, timezone = null, onDismiss = { proposing = false }, onLogin = onLogin, onEmailConfirmed = onEmailConfirmed) { token ->
                proposing = false
                onPollCreated(token)
            }
        }
        galleryLightbox?.let { url ->
            PosterLightbox(
                url = url,
                title = androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_gallery_full, detail.title),
                onClose = { galleryLightbox = null },
            )
        }
    }
}

/**
 * Le foto dell'evento in due colonne. Al tocco si apre la versione grande
 * nello stesso riquadro a schermo intero della locandina.
 */
@Composable
private fun EventGallerySection(gallery: List<it.fabiodalez.incitta.data.Poster>, onOpen: (String) -> Unit) {
    val photos = gallery.filter { (it.card ?: it.full ?: it.thumb) != null }
    if (photos.isEmpty()) return
    DetailSection(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_gallery)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            photos.chunked(2).forEachIndexed { row, pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEachIndexed { column, photo ->
                        val position = row * 2 + column + 1
                        val description = androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_gallery_photo, position, photos.size)
                        val large = photo.full ?: photo.card ?: photo.thumb
                        Box(
                            Modifier.weight(1f).aspectRatio(1f).clipToBounds()
                                .background(if (isLightTheme) MaterialTheme.colorScheme.surfaceVariant else Color(0xFF202020))
                                .clickable(onClickLabel = description) { large?.let(onOpen) }
                                .semantics { contentDescription = description },
                        ) {
                            AsyncImage(photo.card ?: photo.thumb ?: photo.full, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Il video come riquadro nostro: icona, fornitore e una riga che dice dove si
 * apre. Niente WebView e nessuna richiesta al fornitore prima del tocco: al
 * tocco si apre `watch_url` nel browser o nell'app del fornitore.
 */
@Composable
private fun EventVideoSection(video: it.fabiodalez.incitta.data.EventVideo) {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val provider = when (video.provider.lowercase(Locale.ROOT)) {
        "youtube" -> androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_video_youtube)
        "vimeo" -> androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_video_vimeo)
        else -> video.provider.replaceFirstChar { it.titlecase(Locale.ITALIAN) }
    }
    DetailSection(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_video)) {
        Surface(
            onClick = { runCatching { uriHandler.openUri(video.watchUrl) } },
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
            shape = CardShape,
            color = if (isLightTheme) MaterialTheme.colorScheme.surfaceVariant else Color(0xFF202020),
            border = BorderStroke(1.dp, Rule),
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Outlined.PlayCircle, contentDescription = null, tint = Acid, modifier = Modifier.size(48.dp))
                Column(Modifier.weight(1f)) {
                    Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_video_watch, provider), style = MaterialTheme.typography.titleMedium)
                    Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.event_video_note, provider), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = Acid)
            }
        }
    }
}

/** Lo stato di una data quando non è «in programma», con le parole del sito. */
internal fun occurrenceStatusLabel(status: String): String? = when (status) {
    "cancelled" -> "ANNULLATO"
    "postponed" -> "RINVIATO"
    "sold_out" -> "ESAURITO"
    "moved" -> "SPOSTATO"
    else -> null
}

@Composable
private fun OccurrenceDateBlock(detail: EventDetail, occurrence: Occurrence, saved: Boolean, onSave: (Long) -> Unit, onCollect: (Long) -> Unit) {
    val context = LocalContext.current
    InterestedBadge(occurrence.interestedCount)
    // La data risponde a «quando»: in grande, come sul sito.
    Text(
        fullDate(occurrence.startsAt),
        style = androidx.compose.material3.MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 31.sp, letterSpacing = (-0.6).sp),
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
    )
    // Prima quando (data e ora), poi dove.
    Text(timeRange(occurrence), color = Acid, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
    /* Esaurita anche quando lo dicono i posti finiti e non lo stato (D74). */
    (occurrenceStatusLabel(occurrence.status) ?: occurrenceStatusLabel("sold_out").takeIf { occurrence.isSoldOut })
        ?.let { Text(it, color = Acid, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)) }
    occurrence.placeName()?.let { Text(it, color = Muted, modifier = Modifier.padding(top = 4.dp)) }
    occurrence.statusNote?.let { Text(it, color = Muted, modifier = Modifier.padding(top = 6.dp)) }
    Text(priceText(occurrence.price), color = Acid, modifier = Modifier.padding(top = 6.dp))
    occurrence.capacityLeft?.takeUnless { occurrence.isSoldOut }?.let { remaining -> Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.known_remaining, remaining), color = Muted, modifier = Modifier.padding(top = 4.dp)) }
    if (occurrence.contentDetails != null) {
        var showPractical by remember(occurrence.occurrenceId) { mutableStateOf(detail.occurrences.size == 1) }
        TextButton(onClick = { showPractical = !showPractical }, contentPadding = PaddingValues(0.dp), modifier = Modifier.padding(top = 6.dp)) {
            Text(androidx.compose.ui.res.stringResource(if (showPractical) it.fabiodalez.incitta.R.string.decision_hide_details else it.fabiodalez.incitta.R.string.decision_show_details))
        }
        if (showPractical) EditorialInformation(occurrence.contentDetails)
    }

    // Calendario e salvataggio solo per una data che si terrà e non è finita.
    if (occurrence.isAhead()) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { addToCalendar(context, detail, occurrence) },
            modifier = Modifier.weight(1f),
            shape = ControlShape,
            border = BorderStroke(2.dp, Rule),
        ) { Text("CALENDARIO", fontSize = 11.sp) }
        Button(
            onClick = { onSave(occurrence.occurrenceId) },
            modifier = Modifier.weight(1f),
            shape = ControlShape,
            colors = ButtonDefaults.buttonColors(containerColor = if (saved) Acid else Paper, contentColor = Ink),
        ) { Text(if (saved) "SALVATA" else "SALVA", fontSize = 11.sp) }
    }
    TextButton(onClick = { onCollect(occurrence.occurrenceId) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.collections_add))
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun VenueDetailScreen(
    venue: Venue,
    loadReviews: suspend (Int) -> it.fabiodalez.incitta.data.VenueReviewPage,
    submitReview: suspend (Int?, String, Int) -> Unit,
    deleteReview: suspend () -> Unit,
    onVerifyReviews: () -> Unit = {},
    reportReview: suspend (Long, String) -> Unit = { _, _ -> },
    /* Per chi gestisce il locale: «Rispondi alle recensioni» apre la gestione. */
    onOpenManagement: ((String) -> Unit)? = null,
    events: List<Occurrence>,
    pastEvents: List<Occurrence>,
    savedIds: Set<Long>,
    onBack: () -> Unit,
    onOpenEvent: (Occurrence) -> Unit,
    onSave: (Long) -> Unit,
    session: it.fabiodalez.incitta.data.Session? = null,
    onLogin: () -> Unit = {},
    hidden: Boolean = false,
    onHiddenChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    LaunchedEffect(venue.id, venue.slug) { scrollState.scrollTo(0) }
    Surface(Modifier.fillMaxSize(), color = Ink, contentColor = Paper) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            DetailBar("IN CITTÀ / LOCALE", onBack)
            Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                RichImage(venue.cover, Modifier.fillMaxWidth().aspectRatio(16f / 10f))
                venue.notice?.let { VenueNoticeBox(it) }
                Column(Modifier.padding(18.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(72.dp).border(1.dp, Rule).padding(4.dp), contentAlignment = Alignment.Center) {
                            if (venue.logo != null) AsyncImage(venue.logo, "Logo di ${venue.name}", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            else Text(venue.name.split(" ").filter(String::isNotBlank).take(2).joinToString("") { it.take(1).uppercase() }, color = Acid)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(venue.name, style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
                            Text(listOfNotNull(venue.type?.replace('_', ' '), venue.municipality).joinToString(" · "), color = Muted, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (venue.isVerified) VenueBadge("Verificato")
                        if (venue.isNonprofit) VenueBadge("No profit")
                        if (venue.requiresMembership) VenueBadge("Riservato ai soci")
                        if (venue.accessibility["step_free_entrance"] == true) VenueBadge("Accessibile")
                    }
                    Spacer(Modifier.height(12.dp))
                    VenueFollowButton(venue.id, session, onLogin)
                    OpenNowLabel(venue, Modifier.padding(top = 12.dp))
                    VenueClosuresList(venue, Modifier.padding(top = 10.dp))
                    venue.slug?.let { slug ->
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { openUrl(context, it.fabiodalez.incitta.data.venueCalendarUrl(it.fabiodalez.incitta.BuildConfig.API_BASE_URL, slug)) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = ControlShape,
                            border = BorderStroke(1.dp, Rule),
                        ) {
                            Icon(Icons.Outlined.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.venue_calendar_ics), modifier = Modifier.padding(start = 8.dp).weight(1f))
                        }
                        Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.venue_calendar_ics_help), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    }
                    Text(address(venue), color = Muted, modifier = Modifier.padding(top = 12.dp))
                    venue.description?.let { Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 16.dp)) }
                    // Solo per chi è dentro: nascondere è una preferenza del profilo.
                    if (session != null) HideVenueAction(venue, hidden, onHiddenChange)
                    /* «Gestisci questo locale?» (P13): apre il modulo nativo, anche all'ospite (Q2). */
                    if (venue.claimable) VenueClaimCard(venue.name, modifier = Modifier.padding(top = 16.dp)) {
                        venue.claimUrl?.let { url -> onOpenManagement?.invoke(url) }
                    }
                    if (venue.requiresMembership) {
                        Text("TESSERA RICHIESTA", color = Ink, modifier = Modifier.padding(top = 14.dp).background(Acid).padding(10.dp), style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                        venue.membershipNotes?.let { Text(it, color = Muted, modifier = Modifier.padding(top = 8.dp)) }
                    }
                }
                DetailSection("CONTATTI") {
                    venue.phone?.let { SmallLink(it) { dial(context, it) } }
                    venue.email?.let { SmallLink(it) { openUrl(context, "mailto:$it") } }
                    venue.website?.let { SmallLink("VAI AL SITO") { openUrl(context, it) } }
                    venue.socials.forEach { (name, url) -> SmallLink(name.uppercase()) { openUrl(context, url) } }
                }
                if (venue.lat != null && venue.lng != null) {
                    DetailSection("MAPPA") {
                        PinnedMap(MapPoint(venue.lat, venue.lng, venue.name), Modifier.fillMaxWidth().height(280.dp)) {
                            directions(context, venue.lat, venue.lng, venue.name)
                        }
                        MapCaption("${venue.name} · TOCCA IL PUNTO PER LE INDICAZIONI")
                        Spacer(Modifier.height(10.dp))
                        ActionButton("INDICAZIONI", Icons.Outlined.Map) { directions(context, venue.lat, venue.lng, venue.name) }
                    }
                }
                AccessibilitySection(venue)
                openingHours(venue)?.takeIf { it.isNotEmpty() }?.let { hours ->
                    DetailSection("ORARI") { hours.forEach { (day, value) -> LabeledValue(day, value) } }
                }
                EditorialInformation(venue.contentDetails)
                if (venue.transit.isNotEmpty()) {
                    DetailSection("COME ARRIVARE") { venue.transit.forEach { LabeledValue(it.mode.replace('_', ' '), it.text) } }
                }
                if (venue.info.isNotEmpty() || venue.capacity != null) {
                    DetailSection("INFORMAZIONI DEL LOCALE") {
                        venue.capacity?.let { LabeledValue("Capienza", "$it persone") }
                        venue.info.forEach { LabeledValue(it.label, it.value) }
                    }
                }
                PublicContactSection("venues", venue.slug.orEmpty(), session, onLogin)
                VenueReviewsSection(venue.slug.orEmpty(), session?.user?.id, onLogin, loadReviews, submitReview, deleteReview, onVerify = onVerifyReviews, report = reportReview, onManage = onOpenManagement)
                DetailSection("TUTTI GLI EVENTI") {
                    if (events.isEmpty()) Text("Nessun evento futuro in calendario.", color = Muted)
                    EventCards(events, savedIds, onOpenEvent, onSave)
                }
                if (pastEvents.isNotEmpty()) {
                    DetailSection("EVENTI PASSATI") {
                        EventCards(pastEvents, savedIds, onOpenEvent, onSave)
                    }
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@Composable
fun VenuesScreen(state: AppUiState, padding: PaddingValues, onVenue: (Venue) -> Unit, onOpenNow: (Boolean) -> Unit = {}, onOpenNowRetry: () -> Unit = {}, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf<String?>(null) }
    val canonicalTypes = listOf(
        "associazione", "teatro", "bar", "centro_sociale", "circolo", "club",
        "pub", "cinema", "libreria", "galleria", "spazio_pubblico", "ristorante", "altro",
    )
    val types = (canonicalTypes + state.venues.mapNotNull(Venue::type)).distinct()
    // «Aperti adesso» chiede al server l'elenco filtrato: gli orari si calcolano là, nel fuso del locale.
    val source = if (state.venuesOpenNow) state.openNowVenues.orEmpty() else state.venues
    val filtered = source.filter { venue ->
        val needle = query.trim().lowercase(Locale.ITALIAN)
        val matchesText = needle.isBlank() || listOfNotNull(
            venue.name, venue.description, venue.shortDescription, venue.address,
            venue.zone, venue.municipality, venue.type?.replace('_', ' '),
        ).any { it.lowercase(Locale.ITALIAN).contains(needle) }
        matchesText && (selectedType == null || venue.type == selectedType)
    }
    LazyColumn(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
        item { ScreenHeader("LOCALI", "POSTI DOVE SUCCEDE QUALCOSA", onBack) }
        item {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("FILTRA PER NOME, ZONA O INDIRIZZO") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    shape = ControlShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Paper,
                        unfocusedTextColor = Paper,
                        focusedBorderColor = Acid,
                        unfocusedBorderColor = Rule,
                        focusedLabelColor = Acid,
                        unfocusedLabelColor = Muted,
                        cursorColor = Acid,
                    ),
                )
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpenNowFilter(state, onOpenNow, onOpenNowRetry)
                }
                PeekTabRow(Modifier.padding(top = 12.dp)) {
                    VenueTypeFilter("TUTTI", selectedType == null) { selectedType = null }
                    types.forEach { type ->
                        VenueTypeFilter(venueTypeLabel(type), selectedType == type) { selectedType = type }
                    }
                }
                Text("${filtered.size} LOCALI", color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 12.dp))
            }
        }
        if (filtered.isEmpty() && !(state.venuesOpenNow && (state.openNowLoading || state.openNowError != null))) {
            item {
                if (state.venuesOpenNow && state.openNowVenues?.isEmpty() == true) Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.venues_open_now_empty), color = Muted, modifier = Modifier.padding(24.dp))
                else Text("Nessun locale corrisponde ai filtri.", color = Muted, modifier = Modifier.padding(24.dp))
            }
        }
        items(filtered, key = { it.slug ?: it.id ?: it.name }) { venue ->
            Row(Modifier.fillMaxWidth().height(156.dp).clickable { onVenue(venue) }) {
                RichImage(venue.cover, Modifier.width(118.dp).fillMaxHeight())
                Column(Modifier.weight(1f).padding(14.dp)) {
                    Eyebrow(venue.type?.let(::venueTypeLabel) ?: "LOCALE")
                    Text(venue.name.uppercase(), style = androidx.compose.material3.MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    OpenNowLabel(venue)
                    Spacer(Modifier.weight(1f))
                    Text("${venue.municipality ?: "PADOVA"} · ${venue.upcomingOccurrences ?: 0} EVENTI", color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                }
            }
            HorizontalDivider(color = Rule)
        }
    }
}

@Composable
private fun VenueTypeFilter(label: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Acid else Ink,
            contentColor = if (selected) Ink else Paper,
        ),
        border = BorderStroke(2.dp, if (selected) Acid else Rule),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(label, style = androidx.compose.material3.MaterialTheme.typography.labelMedium) }
}

/**
 * Il Calendario come sul sito (`/calendario`): il mese in griglia con il
 * numero di eventi per giorno, e sotto le date del giorno scelto. Si apre su
 * oggi, oppure sul giorno toccato nel calendario della home.
 */
@Composable
fun CalendarScreen(state: AppUiState, padding: PaddingValues, onOpen: (Occurrence) -> Unit, onSave: (Long) -> Unit, onBack: () -> Unit, onSelectDay: (java.time.LocalDate) -> Unit = {}, onSetupShown: () -> Unit = {}) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val api = it.fabiodalez.incitta.appContainer().api
    val token = state.session?.token
    val today = romeToday()
    val selected = state.calendarDay?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: today
    var month by remember(state.calendarDay) { mutableStateOf(java.time.YearMonth.from(selected)) }
    val counts = rememberMonthCounts(month, token)?.days
    var dayEvents by remember(selected, token) { mutableStateOf<List<Occurrence>?>(null) }
    var dayFailed by remember(selected, token) { mutableStateOf(false) }
    var dayRetry by remember(selected) { mutableStateOf(0) }
    LaunchedEffect(selected, token, dayRetry) {
        dayFailed = false
        dayEvents = try {
            // 50 è il massimo che l'API accetta per pagina: oltre risponde 422.
            api.get<it.fabiodalez.incitta.data.ApiEnvelope<List<Occurrence>>>("events?date=$selected&limit=50", token).data
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            dayFailed = true
            null
        }
    }
    val firstMonth = java.time.YearMonth.from(today)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var setupOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    /* Dal banner della home: si scende alle opzioni del calendario e le si apre. */
    LaunchedEffect(state.calendarSetup) {
        if (!state.calendarSetup) return@LaunchedEffect
        setupOpen = true
        onSetupShown()
        val count = androidx.compose.runtime.snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
        listState.scrollToItem(count - 1)
    }
    LazyColumn(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()), state = listState) {
        item { ScreenHeader("CALENDARIO", "LE DATE IN CITTÀ, GIORNO PER GIORNO", onBack) }
        item(key = "calendar-month") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { month = month.minusMonths(1) }, enabled = month.isAfter(firstMonth)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Mese precedente") }
                    Text(monthTitle(month), style = androidx.compose.material3.MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    IconButton(onClick = { month = month.plusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.ArrowForward, "Mese successivo") }
                }
                counts?.values?.sum()?.let { total -> Text(if (total == 1) "1 evento questo mese" else "$total eventi questo mese", color = Muted, modifier = Modifier.padding(bottom = 8.dp)) }
                MonthCalendarGrid(month, counts, selected, onSelectDay)
            }
        }
        item(key = "calendar-day-title") {
            Text(
                selected.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.ITALIAN)).uppercase(),
                color = Ink, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).background(Acid).padding(12.dp, 9.dp),
                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
            )
        }
        val events = dayEvents
        when {
            dayFailed -> item {
                Column(Modifier.padding(24.dp)) {
                    Text("Non riesco a caricare le date di questo giorno.", color = Muted)
                    TextButton(onClick = { dayRetry++ }) { Text("RIPROVA") }
                }
            }
            events == null -> item { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(18.dp)) }
            events.isEmpty() -> item { Text("Nessun evento in questo giorno.", color = Muted, modifier = Modifier.padding(24.dp)) }
            else -> {
                item(key = "calendar-layout") { CardLayoutBar() }
                eventCards(events, state.cardLayout, state.savedIds, onOpen, onSave)
            }
        }
        item(key = "calendar-subscribe") { androidx.compose.runtime.key(setupOpen) { CalendarSubscriptionPanel(initiallyExpanded = setupOpen) } }
    }
}

@Composable
fun MapScreen(
    state: AppUiState,
    padding: PaddingValues,
    onMarker: (List<MapMarker>) -> Unit,
    onFilter: (EventFilter) -> Unit,
    onSearchFilters: (Map<String, String>) -> Unit,
    onOpen: (Occurrence) -> Unit,
    onDismissPreview: () -> Unit,
) {
    var showMapFilters by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
        val venueCount = state.mapMarkers.distinctBy { "%.5f:%.5f".format(Locale.US, it.lat, it.lng) }.size
        ScreenHeader("MAPPA", "$venueCount LUOGHI · ${state.mapMarkers.size} APPUNTAMENTI")
        OutlinedButton(onClick = { showMapFilters = !showMapFilters }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 48.dp)) {
            Text(androidx.compose.ui.res.stringResource(if (showMapFilters) it.fabiodalez.incitta.R.string.map_filters_close else it.fabiodalez.incitta.R.string.map_filters_open))
        }
        if (showMapFilters) {
            val active = state.mapSearchFilters ?: when (state.mapFilter) {
                EventFilter.ALL -> emptyMap()
                EventFilter.TODAY -> mapOf("preset" to "today")
                EventFilter.TOMORROW -> mapOf("preset" to "tomorrow")
                EventFilter.WEEKEND -> mapOf("preset" to "weekend")
                EventFilter.FREE -> mapOf("price" to "free")
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                SearchFilters(state.copy(discoveryFilters = active)) { filters, _ ->
                    showMapFilters = false
                    onSearchFilters(filters)
                }
            }
        }
        if (state.isMapLoading && state.mapMarkers.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("CARICAMENTO MAPPA…", color = Muted) }
        } else if (state.mapMarkers.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("NESSUN APPUNTAMENTO PER QUESTO FILTRO", color = Muted) }
        } else {
            val points = state.mapMarkers.map { MapPoint(it.lat, it.lng, it.title, it) }
            val coordinates = state.mapSearchFilters?.get("near")?.split(',')?.mapNotNull { it.toDoubleOrNull() }
            val userPosition = coordinates?.takeIf { it.size == 2 && it[0] in -90.0..90.0 && it[1] in -180.0..180.0 }?.let { LatLng(it[0], it[1]) }
            val mapOpacity by rememberResultsAlpha(state.isMapLoading, state.mapMarkers)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                key(state.mapFilter, state.mapMarkers.map(MapMarker::id)) {
                    InteractiveMap(points, Modifier.fillMaxSize().graphicsLayer { alpha = mapOpacity }, 11.2, userPosition) { group ->
                        onMarker(group.mapNotNull(MapPoint::payload))
                    }
                }
                if (state.mapPreviewEvents.isNotEmpty()) {
                    MapVenuePreview(
                        events = state.mapPreviewEvents,
                        total = state.mapPreviewTotal,
                        onOpen = onOpen,
                        onDismiss = onDismissPreview,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MapVenuePreview(events: List<Occurrence>, total: Int, onOpen: (Occurrence) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val venueName = events.firstOrNull()?.venue?.name ?: "LUOGO EVENTO"
    Surface(modifier.fillMaxWidth().heightIn(max = 390.dp), color = Ink, contentColor = Paper, border = BorderStroke(2.dp, Acid)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("EVENTI IN QUESTO LUOGO", color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                    Text(venueName.uppercase(), style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
                    Text("$total APPUNTAMENTI", color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Chiudi anteprima") }
            }
            events.forEach { event ->
                HorizontalDivider(Modifier.padding(vertical = 9.dp), color = Rule)
                Row(Modifier.fillMaxWidth().clickable { onOpen(event) }.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PosterImage(event.poster?.card ?: event.poster?.full ?: event.poster?.thumb, Modifier.width(72.dp).height(96.dp))
                    Column(Modifier.weight(1f)) {
                        Text(event.category?.name?.uppercase() ?: "EVENTO", color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                        Text(event.title.uppercase(), style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                        Text("${fullDate(event.startsAt)} · ${timeRange(event)}", color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                        Text(priceText(event.price).uppercase(), color = Acid, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                        Text("APRI EVENTO →", modifier = Modifier.align(Alignment.End).padding(top = 5.dp), style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (total > events.size) {
                Text("MOSTRATI I PRIMI ${events.size} DI $total APPUNTAMENTI", color = Muted, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
fun ConsentOverlay(onChoice: (Boolean) -> Unit) {
    val context = LocalContext.current
    val maxHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 48.dp
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = .85f)), contentAlignment = Alignment.BottomCenter) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState()).padding(20.dp).padding(bottom = 20.dp)) {
            Text("DUE PAROLE SU COSA SALVIAMO", color = Paper, style = MaterialTheme.typography.headlineMedium)
            Text(
                "L'app conserva sul dispositivo sessione, preferenze e date salvate. Mappe, immagini e link esterni possono inviare dati tecnici ai rispettivi fornitori. Consulta le informative per sapere quali dati sono usati e come modificare la scelta.",
                color = Muted,
                modifier = Modifier.padding(top = 12.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onChoice(true) }, modifier = Modifier.weight(1f).height(50.dp), shape = ControlShape, colors = ButtonDefaults.buttonColors(containerColor = Acid, contentColor = MaterialTheme.colorScheme.onPrimary)) { Text("ACCETTA") }
                OutlinedButton(onClick = { onChoice(false) }, modifier = Modifier.weight(1f).height(50.dp), shape = ControlShape, border = BorderStroke(2.dp, Rule)) { Text("RIFIUTA", color = Paper) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { openUrl(context, "https://eventi.fabiodalez.it/pagine/privacy") }) { Text("PRIVACY", color = Paper) }
                TextButton(onClick = { openUrl(context, "https://eventi.fabiodalez.it/pagine/cookie") }) { Text("COOKIE POLICY", color = Paper) }
            }
        }
    }
}

private data class MapPoint(val lat: Double, val lng: Double, val title: String, val payload: MapMarker? = null)

/**
 * La mappa di un locale o di un evento, come sul sito: ferma sul punto, con
 * + e − (e due dita) per lo zoom attorno al centro, e un pulsante per
 * aprirla a tutto schermo. A schermo intero vale lo stesso: si guarda da
 * vicino o da lontano, non ci si sposta.
 */
@Composable
private fun PinnedMap(point: MapPoint, modifier: Modifier, zoom: Double = 15.5, onMarker: () -> Unit) {
    var fullscreen by remember { mutableStateOf(false) }
    var inline by remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
    val points = remember(point) { listOf(point) }
    Box(modifier) {
        InteractiveMap(points, Modifier.fillMaxSize(), zoom, pinned = true, onMapReady = { inline = it }) { onMarker() }
        MapZoomControls(Modifier.align(Alignment.TopEnd).padding(10.dp), { inline }, onFullscreen = { fullscreen = true }, fullscreen = false)
    }
    if (fullscreen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { fullscreen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            var large by remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
            Box(Modifier.fillMaxSize().background(Ink)) {
                InteractiveMap(points, Modifier.fillMaxSize(), inline?.cameraPosition?.zoom ?: zoom, pinned = true, onMapReady = { large = it }) { onMarker() }
                MapZoomControls(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp), { large }, onFullscreen = { fullscreen = false }, fullscreen = true)
            }
        }
    }
}

@Composable
private fun MapZoomControls(modifier: Modifier, map: () -> org.maplibre.android.maps.MapLibreMap?, onFullscreen: () -> Unit, fullscreen: Boolean) {
    @Composable
    fun Control(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
        IconButton(onClick = onClick, modifier = Modifier.size(48.dp).background(androidx.compose.ui.graphics.Color.White)) {
            Icon(icon, contentDescription = label, tint = androidx.compose.ui.graphics.Color(0xFF141413))
        }
    }
    Column(modifier.border(2.dp, androidx.compose.ui.graphics.Color(0xFF141413)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Control(Icons.Outlined.Add, "Ingrandisci") { map()?.animateCamera(CameraUpdateFactory.zoomIn(), 250) }
        Control(Icons.Outlined.Remove, "Rimpicciolisci") { map()?.animateCamera(CameraUpdateFactory.zoomOut(), 250) }
        Control(if (fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen, if (fullscreen) "Chiudi lo schermo intero" else "Mappa a schermo intero", onFullscreen)
    }
}

@Suppress("DEPRECATION")
@Composable
private fun InteractiveMap(
    points: List<MapPoint>,
    modifier: Modifier,
    zoom: Double,
    userPosition: LatLng? = null,
    pinned: Boolean = false,
    onMapReady: (org.maplibre.android.maps.MapLibreMap) -> Unit = {},
    onMarker: (List<MapPoint>) -> Unit = {},
) {
    val context = LocalContext.current
    /* Da `LocalResources` e non da `LocalContext`: le misure dei segnaposto seguono un cambio di configurazione (lint `LocalContextResourcesRead`). */
    val displayMetrics = androidx.compose.ui.platform.LocalResources.current.displayMetrics
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val light = isLightTheme
    val positionLabel = androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.map_your_position)
    val mapView = remember(points, light, userPosition, pinned) {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map ->
                val center = points.firstOrNull()?.let { LatLng(it.lat, it.lng) } ?: LatLng(45.4064, 11.8768)
                map.setMaxZoomPreference(19.0)
                map.cameraPosition = CameraPosition.Builder().target(center).zoom(zoom).build()
                map.uiSettings.apply {
                    isCompassEnabled = true
                    isLogoEnabled = false
                    isAttributionEnabled = true
                    isZoomGesturesEnabled = true
                    /* La mappa di un locale o di un evento resta sul punto:
                       niente trascinamento, e lo zoom (due dita, doppio tocco)
                       sempre attorno al centro, come sul sito. */
                    isScrollGesturesEnabled = !pinned
                    isRotateGesturesEnabled = false
                    isTiltGesturesEnabled = false
                    if (pinned) isCompassEnabled = false
                }
                if (pinned) this@apply.doOnLayout { view -> map.uiSettings.focalPoint = android.graphics.PointF(view.width / 2f, view.height / 2f) }
                onMapReady(map)
                map.setStyle(Style.Builder().fromUri(if (light) "https://tiles.openfreemap.org/styles/positron" else MAP_STYLE)) {
                    val markerGroups = mutableMapOf<Long, List<MapPoint>>()
                    val groupPositions = mutableMapOf<Long, LatLng>()
                    val groupVenueCounts = mutableMapOf<Long, Int>()
                    val iconFactory = IconFactory.getInstance(context)

                    fun renderMarkers() {
                        map.clear()
                        markerGroups.clear()
                        groupPositions.clear()
                        groupVenueCounts.clear()
                        userPosition?.let { position ->
                            map.addMarker(MarkerOptions().position(position).title(positionLabel).icon(iconFactory.fromBitmap(userLocationBitmap(displayMetrics))))
                        }
                        val venueGroups = points.groupBy { point ->
                            "%.5f:%.5f".format(Locale.US, point.lat, point.lng)
                        }.values.toList()
                        val screenPoints = venueGroups.map { venueGroup ->
                            val point = venueGroup.first()
                            val screen = map.projection.toScreenLocation(LatLng(point.lat, point.lng))
                            screen.x to screen.y
                        }
                        val spacing = (markerDiameterDp(venueGroups.size) + 4) * displayMetrics.density
                        clusterMapPoints(screenPoints, spacing).forEach { indices ->
                            val venueGroupCluster = indices.map(venueGroups::get)
                            val group = venueGroupCluster.flatten()
                            val position = LatLng(group.map(MapPoint::lat).average(), group.map(MapPoint::lng).average())
                            val venueCount = venueGroupCluster.size
                            val icon = iconFactory.fromBitmap(mapMarkerBitmap(venueCount, displayMetrics, light))
                            val marker = map.addMarker(MarkerOptions().position(position).icon(icon))
                            markerGroups[marker.id] = group
                            groupPositions[marker.id] = position
                            groupVenueCounts[marker.id] = venueCount
                        }
                    }

                    map.setOnMarkerClickListener { marker ->
                        val group = markerGroups[marker.id].orEmpty()
                        val position = groupPositions[marker.id]
                        val venueCount = groupVenueCounts[marker.id] ?: 0
                        if (venueCount > 1 && map.cameraPosition.zoom < 14.1 && position != null) {
                            map.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(position, (map.cameraPosition.zoom + 2.0).coerceAtMost(14.2)),
                                350,
                            )
                        } else if (group.isNotEmpty()) {
                            onMarker(group)
                        }
                        group.isNotEmpty()
                    }
                    map.addOnCameraIdleListener(::renderMarkers)
                    renderMarkers()
                    this@apply.doOnLayout {
                        val locations = (points.map { LatLng(it.lat, it.lng) } + listOfNotNull(userPosition)).distinctBy { it.latitude to it.longitude }
                        if (locations.size > 1) {
                            map.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(locations).build(), (48 * displayMetrics.density).toInt()))
                        } else if (locations.size == 1) {
                            map.moveCamera(CameraUpdateFactory.newLatLngZoom(locations.first(), zoom.coerceAtLeast(14.0)))
                        }
                    }
                }
            }
        }
    }
    DisposableEffect(mapView, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }
    androidx.compose.runtime.key(mapView) { AndroidView(factory = { mapView }, modifier = modifier.background(Ink)) }
}

private fun userLocationBitmap(metrics: android.util.DisplayMetrics): Bitmap {
    val size = (48 * metrics.density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bitmap.density = metrics.densityDpi
    val canvas = Canvas(bitmap)
    canvas.scale(metrics.density, metrics.density)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = android.graphics.Color.argb(45, 33, 86, 189)
    canvas.drawCircle(24f, 24f, 23f, paint)
    paint.color = android.graphics.Color.rgb(247, 249, 255)
    canvas.drawCircle(24f, 24f, 18f, paint)
    paint.color = android.graphics.Color.rgb(33, 86, 189)
    canvas.drawCircle(24f, 24f, 15f, paint)
    paint.color = android.graphics.Color.rgb(247, 249, 255)
    canvas.drawCircle(24f, 19f, 4f, paint)
    canvas.drawRoundRect(17f, 25f, 31f, 33f, 5f, 5f, paint)
    return bitmap
}

internal fun mapMarkerBitmap(count: Int, metrics: android.util.DisplayMetrics, light: Boolean = false): Bitmap {
    val size = markerDiameterDp(count)
    val center = size / 2f
    val pixels = (size * metrics.density).toInt().coerceAtLeast(size)
    val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
    bitmap.density = metrics.densityDpi
    val canvas = Canvas(bitmap)
    canvas.scale(metrics.density, metrics.density)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    if (count == 1) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = if (light) android.graphics.Color.argb(95, 181, 77, 35) else android.graphics.Color.argb(95, 204, 255, 0)
        canvas.drawCircle(center, center, 28f, paint)
        paint.style = Paint.Style.FILL
        paint.color = if (light) android.graphics.Color.rgb(181, 77, 35) else android.graphics.Color.rgb(204, 255, 0)
        canvas.drawCircle(center, center, 20f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = if (light) android.graphics.Color.rgb(250, 249, 246) else android.graphics.Color.rgb(11, 11, 11)
        canvas.drawCircle(center, center, 20f, paint)
    } else {
        paint.style = Paint.Style.FILL
        paint.color = if (light) android.graphics.Color.rgb(181, 77, 35) else android.graphics.Color.rgb(204, 255, 0)
        canvas.drawCircle(center, center, center - 3f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.color = if (light) android.graphics.Color.rgb(250, 249, 246) else android.graphics.Color.rgb(11, 11, 11)
        canvas.drawCircle(center, center, center - 3f, paint)
    }
    // Keep the count visible after a cluster splits into individual venues.
    paint.style = Paint.Style.FILL
    paint.color = if (light) android.graphics.Color.rgb(250, 249, 246) else android.graphics.Color.rgb(11, 11, 11)
    paint.textAlign = Paint.Align.CENTER
    paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
    paint.textSize = if (count >= 100) 16f else 18f
    val baseline = center - (paint.ascent() + paint.descent()) / 2f
    canvas.drawText(if (count > 99) "99+" else count.toString(), center, baseline, paint)
    return bitmap
}

@Composable
private fun AccessibilitySection(venue: Venue) {
    val enabled = venue.accessibility.filterValues { it }
    if (enabled.isEmpty()) return
    DetailSection("ACCESSIBILITÀ") {
        enabled.keys.forEach { key ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.Accessible, null, tint = Acid)
                Text(accessibilityLabel(key).uppercase(), modifier = Modifier.padding(start = 10.dp), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun DetailBar(title: String, onBack: () -> Unit, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(58.dp).background(Acid), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(56.dp)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Indietro", tint = Ink) }
        Text(title, color = Ink, style = androidx.compose.material3.MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
private fun ScreenHeader(title: String, subtitle: String, onBack: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Indietro") }
            Column(Modifier.padding(horizontal = if (onBack == null) 18.dp else 4.dp)) {
                Text(title, style = androidx.compose.material3.MaterialTheme.typography.headlineLarge)
                Text(subtitle, color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
            }
        }
        HorizontalDivider(thickness = 2.dp, color = Paper)
    }
}

/*
 * Una sezione della scheda evento, nei due impianti.
 *
 * Nello scuro la pagina e' un tabellone: le sezioni stanno tutte sullo stesso
 * nero e a separarle e' il filo pieno da 2dp sotto il titolo. Nel chiaro sono
 * riquadri incassati, con lo stesso colore del sito (--surface, #F1F0EC) e lo
 * stesso raggio da pannello: li' a separare sono lo sfondo e lo spazio, e il
 * filo nero da 2dp sarebbe una riga di troppo su un fondo gia' chiuso.
 *
 * `internal` e non `private` perche' la serve anche EventWeatherSection, che
 * dal riordino e' una sezione a se'.
 */
@Composable
internal fun DetailSection(title: String, content: @Composable () -> Unit) {
    if (isLightTheme) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant,
            shape = CardShape,
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(title, color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(12.dp))
                content()
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 18.dp)) {
        Text(title, color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
        HorizontalDivider(Modifier.padding(top = 8.dp, bottom = 14.dp), thickness = 2.dp, color = Paper)
        content()
    }
}

@Composable
private fun RichImage(url: String?, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    /* Il bianco e nero appartiene al tema scuro, dove tutte le fotografie del
       riferimento sono desaturate. Nel chiaro il colore c'e' da subito, come
       sul sito. */
    val matrix = remember { ColorMatrix().apply { setToSaturation(0f) } }
    val filtro = if (isLightTheme) null else ColorFilter.colorMatrix(matrix)
    Box(modifier.background(if (isLightTheme) MaterialTheme.colorScheme.surfaceVariant else Color(0xFF202020)).clipToBounds()) {
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = contentScale, colorFilter = filtro)
        else Text("IN CITTÀ", color = Acid, modifier = Modifier.align(Alignment.Center), style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun EventPoster(url: String?, revealKey: Any, modifier: Modifier, naturalAspect: Boolean = false, onClick: () -> Unit) {
    var naturalRatio by remember(url, revealKey) { mutableStateOf(3f / 4f) }
    var loaded by remember(url, revealKey) { mutableStateOf(false) }
    var revealColor by remember(url, revealKey) { mutableStateOf(false) }
    LaunchedEffect(loaded, url, revealKey) {
        if (loaded && url != null) {
            delay(320)
            revealColor = true
        }
    }
    /* Nello scuro la locandina entra in bianco e nero e riprende colore in un
       secondo e mezzo: e' la sua entrata in scena. Nel chiaro non c'e' nessuna
       entrata da fare — il colore e' lo stato normale — e far comparire la
       locandina grigia per poi colorarla sarebbe un effetto senza motivo. */
    val chiaro = isLightTheme
    val saturation by animateFloatAsState(
        targetValue = if (chiaro || revealColor) 1f else 0f,
        animationSpec = tween(durationMillis = if (chiaro) 0 else 1500),
        label = "poster-color-reveal",
    )
    val matrix = remember(saturation) { ColorMatrix().apply { setToSaturation(saturation) } }
    Box(modifier.then(if (naturalAspect) Modifier.aspectRatio(naturalRatio) else Modifier).clipToBounds().clickable(enabled = url != null, onClick = onClick)) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = "Locandina, tocca per ingrandire",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
                colorFilter = ColorFilter.colorMatrix(matrix),
                onSuccess = { loaded = true; val size = it.painter.intrinsicSize; if (size.width > 0 && size.height > 0) naturalRatio = size.width / size.height },
            )
        } else {
            Text("IN CITTÀ", color = Acid, modifier = Modifier.align(Alignment.Center), style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun PosterLightbox(url: String?, title: String, onClose: () -> Unit) {
    if (url == null) return
    BackHandler(onBack = onClose)
    Box(
        Modifier.fillMaxSize().background(Color(0xF7000000)).clickable(onClick = onClose).statusBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = url,
            contentDescription = "Locandina completa di $title",
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 70.dp).clickable { },
            contentScale = ContentScale.Fit,
        )
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Acid).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title.uppercase(), color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
            IconButton(onClick = onClose, modifier = Modifier.size(58.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = "Chiudi locandina", tint = Ink)
            }
        }
    }
}

@Composable private fun Eyebrow(text: String) = Text(text.uppercase(), color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 7.dp))

@Composable
private fun LabeledValue(label: String, value: String) {
    /* Etichetta e valore sulla stessa linea di base: con l'allineamento in
       alto l'etichetta, più piccola, stava più su del valore. */
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label.uppercase(), color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelMedium, modifier = Modifier.width(112.dp).alignByBaseline())
        Text(value, modifier = Modifier.weight(1f).alignByBaseline(), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun TagButton(tag: Tag, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, shape = ControlShape, border = BorderStroke(1.dp, Rule)) { Text("#${tag.name}") }
}

@Composable
private fun SmallLink(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(vertical = 5.dp)) {
        Text(text.uppercase(), color = Paper, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = Acid, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ActionButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(48.dp), shape = ControlShape, colors = ButtonDefaults.buttonColors(containerColor = Paper, contentColor = Ink)) {
        Text(text, modifier = Modifier.weight(1f))
        Icon(icon, null)
    }
}

internal fun priceText(price: Price?): String = when (price?.type) {
    "free" -> "Ingresso gratuito"
    "donation" -> price.notes ?: "Offerta libera"
    "ticket", "paid" -> when {
        price.isPartial && price.min != null -> "${formatEuro(price.min)} · ${price.notes.orEmpty()}"
        price.min != null && price.max != null && price.min != price.max -> "${formatEuro(price.min)} – ${formatEuro(price.max)}"
        price.min != null -> formatEuro(price.min)
        price.max != null -> "Fino a ${formatEuro(price.max)}"
        else -> "A pagamento"
    }
    "membership" -> price.notes ?: "Ingresso con tessera"
    else -> price?.notes ?: "Prezzo non indicato"
}

private fun formatEuro(value: Double): String = if (value % 1.0 == 0.0) "${value.toInt()} €" else String.format(Locale.ITALIAN, "%.2f €", value)
private fun tierStatus(value: String): String = when (value) { "sold_out" -> "Esaurito"; "not_on_sale" -> "Non in vendita"; else -> "Disponibile" }
private fun accessibilityLabel(key: String): String = when (key) {
    "step_free_entrance" -> "Ingresso senza scalini"
    "accessible_toilets" -> "Servizi igienici accessibili"
    "reserved_seating" -> "Posti riservati"
    "tactile_path" -> "Percorso tattile"
    "assistance_on_request" -> "Assistenza su richiesta"
    "guide_dog_allowed" -> "Cani guida ammessi"
    else -> key.replace('_', ' ')
}
private fun venueTypeLabel(value: String): String = when (value) {
    "centro_sociale" -> "CENTRO SOCIALE"
    "spazio_pubblico" -> "SPAZIO PUBBLICO"
    else -> value.replace('_', ' ').uppercase(Locale.ITALIAN)
}
private fun languageName(value: String): String = when (value.lowercase()) { "it" -> "Italiano"; "en" -> "Inglese"; else -> value.uppercase() }
private fun address(venue: Venue): String = listOfNotNull(venue.address, venue.addressExtra, venue.postalCode, venue.municipality).joinToString(" ").ifBlank { venue.municipality ?: "Indirizzo non indicato" }
private fun openingHours(venue: Venue): List<Pair<String, String>>? {
    val root = venue.openingHours as? JsonObject ?: return null
    val labels = mapOf("mon" to "Lunedì", "tue" to "Martedì", "wed" to "Mercoledì", "thu" to "Giovedì", "fri" to "Venerdì", "sat" to "Sabato", "sun" to "Domenica")
    return labels.mapNotNull { (key, label) ->
        val intervals = root[key] as? JsonArray ?: return@mapNotNull null
        val value = intervals.mapNotNull { element ->
            val row = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val open = row["open"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val close = row["close"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            "$open–$close"
        }.joinToString(", ")
        if (value.isBlank()) null else label to value
    }
}

private val fullFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ITALIAN)
private val shortFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN)
private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ITALIAN)
private fun parsed(value: String): OffsetDateTime? = runCatching { OffsetDateTime.parse(value) }.getOrNull()
private fun fullDate(value: String): String = parsed(value)?.format(fullFormatter)?.replaceFirstChar { it.uppercase() } ?: value.take(10)
internal fun shortDate(value: String): String = parsed(value)?.format(shortFormatter)?.uppercase() ?: value.take(10)
private fun clock(value: String): String = parsed(value)?.format(clockFormatter) ?: "--:--"
internal fun timeRange(event: Occurrence): String {
    if (event.isAllDay) return "Tutto il giorno"
    val end = event.endsAt ?: event.effectiveEndsAt
    val prefix = "Dalle ${clock(event.startsAt)}"
    return if (end == null) prefix else "$prefix · ${if (event.endsAtEstimated) "fine stimata " else "fino alle "}${clock(end)}"
}

private fun addToCalendar(context: android.content.Context, detail: EventDetail, occurrence: Occurrence) {
    openGoogleCalendar(
        context = context,
        event = occurrence,
        title = detail.title,
        description = detail.description ?: detail.shortDescription,
        location = (occurrence.venue ?: detail.venue)?.let { "${it.name}, ${address(it)}" } ?: detail.customLocation?.let { listOfNotNull(it.name, it.address, it.municipality).joinToString(", ") },
        url = detail.url ?: "https://eventi.fabiodalez.it/eventi/${detail.slug}",
    )
}

@Composable
private fun MapCaption(text: String) {
    Column(Modifier.fillMaxWidth().background(Acid).padding(10.dp)) {
        Text(text.uppercase(), color = Ink, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
        Text("© OPENFREEMAP · © OPENSTREETMAP", color = Ink, fontSize = 10.sp)
    }
}

private fun mapFilterLabel(filter: EventFilter): String = when (filter) {
    EventFilter.TODAY -> "OGGI"
    EventFilter.TOMORROW -> "DOMANI"
    EventFilter.WEEKEND -> "WEEKEND"
    EventFilter.FREE -> "GRATIS"
    EventFilter.ALL -> "TUTTI"
}

private fun share(context: android.content.Context, title: String, url: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, "$title\n$url")
    }, "Condividi evento"))
}
private fun openUrl(context: android.content.Context, url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) } }
private fun dial(context: android.content.Context, phone: String) = openUrl(context, "tel:${phone.filter { it.isDigit() || it == '+' }}")
private fun directions(context: android.content.Context, lat: Double, lng: Double, label: String) {
    val encoded = URLEncoder.encode(label, StandardCharsets.UTF_8.toString())
    openUrl(context, "geo:$lat,$lng?q=$lat,$lng($encoded)")
}

/** L'avviso del locale in alto nella scheda: tipo, testo e «fino al …». */
@Composable
private fun VenueNoticeBox(notice: it.fabiodalez.incitta.data.VenueNotice) {
    val kind = androidx.compose.ui.res.stringResource(when (notice.kind) {
        "pause" -> it.fabiodalez.incitta.R.string.venue_notice_pause
        "closure" -> it.fabiodalez.incitta.R.string.venue_notice_closure
        "reopening" -> it.fabiodalez.incitta.R.string.venue_notice_reopening
        else -> it.fabiodalez.incitta.R.string.venue_notice_info
    })
    val until = notice.untilDate()?.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ITALIAN))
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 18.dp).border(2.dp, Acid, ControlShape).padding(14.dp)) {
        Text(
            if (until != null) androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.venue_notice_heading_until, kind, until) else kind,
            color = Acid,
            style = MaterialTheme.typography.labelLarge,
        )
        Text(notice.body, modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun VenueBadge(label: String) {
    Text(label, modifier = Modifier.border(1.dp, Rule, ControlShape).padding(horizontal = 10.dp, vertical = 6.dp), color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
}
