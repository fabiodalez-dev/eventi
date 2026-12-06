package it.fabiodalez.incitta.ui

import it.fabiodalez.incitta.data.placeName
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.data.authValidationMessage
import it.fabiodalez.incitta.data.hasEnded
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import it.fabiodalez.incitta.AppUiState
import it.fabiodalez.incitta.data.EventDetail
import it.fabiodalez.incitta.data.EventFilter
import it.fabiodalez.incitta.data.Occurrence
import it.fabiodalez.incitta.data.isSoldOut
import androidx.compose.ui.platform.testTag
import it.fabiodalez.incitta.data.Tag
import it.fabiodalez.incitta.data.Venue
import java.time.OffsetDateTime
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun EventsScreen(
    state: AppUiState,
    padding: PaddingValues,
    onOpen: (Occurrence) -> Unit,
    onSave: (Long) -> Unit,
    onRefresh: () -> Unit,
    onFilter: (EventFilter) -> Unit,
    onCalendar: () -> Unit,
    onVenues: () -> Unit,
    inlineBanner: it.fabiodalez.incitta.data.SponsoredBanner? = null,
    onBannerImpression: (it.fabiodalez.incitta.data.SponsoredBanner) -> Unit = {},
    onBannerOpen: (it.fabiodalez.incitta.data.SponsoredBanner) -> Unit = {},
    onOrganizers: () -> Unit = {},
    onTonight: () -> Unit = {},
    onEvents: () -> Unit = {},
    onMap: () -> Unit = {},
    onCalendarDay: (java.time.LocalDate) -> Unit = {},
    onPreset: (EventFilter) -> Unit = {},
    /* «Registra il tuo locale / la tua organizzazione» (P13): il percorso del sito (`registra-il-tuo-locale`), aperto nativo da collegati. */
    onRegister: ((String) -> Unit)? = null,
    onLogin: () -> Unit = {},
    onCalendarSetup: () -> Unit = onCalendar,
) {
    val overview = rememberHomeOverview(state.session?.token, state.occurrences.size)
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()),
    ) {
        if (state.isOffline) item { StatusStrip("MODALITÀ OFFLINE · ULTIMO AGGIORNAMENTO DISPONIBILE") }
        item { Ticker() }
        item(key = "home-hero") { HomeHero(overview?.stats, "Padova", onFilter = onPreset, onEvents = onEvents, onMap = onMap, onTonight = onTonight) }
        item {
            PeekTabRow(Modifier.padding(start = 18.dp)) {
                FilterLabel("TUTTI", state.eventFilter == EventFilter.ALL) { onFilter(EventFilter.ALL) }
                FilterLabel("OGGI", state.eventFilter == EventFilter.TODAY) { onFilter(EventFilter.TODAY) }
                FilterLabel("DOMANI", state.eventFilter == EventFilter.TOMORROW) { onFilter(EventFilter.TOMORROW) }
                FilterLabel("WEEKEND", state.eventFilter == EventFilter.WEEKEND) { onFilter(EventFilter.WEEKEND) }
                FilterLabel("GRATIS", state.eventFilter == EventFilter.FREE) { onFilter(EventFilter.FREE) }
                FilterLabel("CALENDARIO", false, onCalendar)
                FilterLabel("LOCALI", false, onVenues)
                FilterLabel("ORGANIZZATORI", false, onOrganizers)
                IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp).background(Paper)) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Aggiorna", tint = Ink)
                }
            }
        }
        item(key = "home-calendar") { HomeCalendarSection(state.session?.token, onCalendarDay, onCalendar) }
        overview?.sections?.get("next")?.takeIf { it.isNotEmpty() }?.let { next ->
            item(key = "starting-soon") { StartingSoonSection(next, overview.nextMode == "personal", state.savedIds, onOpen, onSave) }
        }
        item(key = "personal-feed") { PersonalFeedPanel(state, onOpen, onSave) { onFilter(EventFilter.ALL) } }
        item(key = "today-and-nearby") { NearbyPanel(state, onOpen, onSave) }
        if (state.isLoading && state.occurrences.isEmpty()) {
            item { LoadingBlock() }
        } else if (state.occurrences.isNotEmpty()) {
            val featured = state.occurrences.first()
            item {
                Spacer(Modifier.height(24.dp))
                FeatureCard(featured, featured.occurrenceId in state.savedIds, onOpen, onSave)
                SectionTitle("IN PROGRAMMA", "${state.occurrences.size} APPUNTAMENTI")
                CardLayoutBar()
            }
            eventCards(state.occurrences.drop(1).take(5), state.cardLayout, state.savedIds, onOpen, onSave)
            if (state.occurrences.size > 6 && inlineBanner != null) {
                item(key = "inline-sponsored-event") {
                    SponsoredEventBanner(inlineBanner, { onBannerImpression(inlineBanner) }, { onBannerOpen(inlineBanner) })
                }
            }
            eventCards(state.occurrences.drop(6), state.cardLayout, state.savedIds, onOpen, onSave)
        }
        item(key = "organize") { OrganizeCta(signedIn = state.session != null, onRegister = onRegister, onLogin = onLogin) }
        overview?.stats?.let { stats -> item(key = "home-stats") { HomeStatsStrip(stats) } }
        item { CalendarBanner(onCalendarSetup) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun SearchScreen(
    state: AppUiState,
    padding: PaddingValues,
    onSearch: (String) -> Unit,
    onOpen: (Occurrence) -> Unit,
    onSave: (Long) -> Unit,
    onVenue: (Venue) -> Unit,
    onTag: (Tag) -> Unit,
    onClearTag: () -> Unit,
    onOrganizer: (String) -> Unit = {},
    onEditDiscovery: () -> Unit = {},
    onClearDiscovery: () -> Unit = {},
    onFilters: (Map<String, String>, String, String) -> Unit = { _, _, _ -> },
    onLoadMore: () -> Unit = {},
    onDismissProfileAccess: () -> Unit = {},
    onSaveSearch: (String) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var revealResults by remember { mutableStateOf(false) }
    val resultsAlpha by rememberResultsAlpha(state.isSearching, state.searchResults)
    LaunchedEffect(revealResults, state.isSearching) {
        if (revealResults && !state.isSearching) {
            withFrameNanos { }
            listState.scrollToItem(minOf(1, (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)))
            revealResults = false
        }
    }
    LazyColumn(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()), state = listState) {
        item {
            Column(Modifier.padding(18.dp)) {
                Text(if (state.tab == it.fabiodalez.incitta.AppTab.EVENTS) "EVENTI" else "CERCA", style = androidx.compose.material3.MaterialTheme.typography.displayMedium)
                state.discoverySummary?.let { summary ->
                    Text(summary, modifier = Modifier.padding(vertical = 12.dp), color = Acid)
                    Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.tonight_filtered), color = Muted)
                    TextButton(onClick = onEditDiscovery, modifier = Modifier.heightIn(min = 48.dp)) { Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.tonight_edit_filters)) }
                    TextButton(onClick = { query = ""; onClearDiscovery() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.tonight_clear_filters)) }
                }
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; onSearch(it) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("EVENTO, LUOGO, CATEGORIA") },
                    shape = ControlShape,
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    colors = fieldColors(),
                )
                Text(androidx.compose.ui.res.stringResource(it.fabiodalez.incitta.R.string.search_live_help), color = Muted, modifier = Modifier.padding(top = 10.dp))
                SearchFilters(state, query, collapsible = true, onCollapse = { revealResults = true }, profileAccess = state.accessNeeds, onDismissProfileAccess = onDismissProfileAccess) { filters, summary -> onFilters(filters, summary, query) }
                if (it.fabiodalez.incitta.data.SavedSearchFilters.canSave(state.discoveryFilters, query)) {
                    OutlinedButton(
                        onClick = { onSaveSearch(query) },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp),
                        shape = ControlShape,
                    ) { Text(stringResource(R.string.saved_search_button)) }
                    Text(stringResource(if (state.session == null) R.string.saved_search_help_guest else R.string.saved_search_help), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
                state.activeTag?.let { tag ->
                    Button(
                        onClick = onClearTag,
                        modifier = Modifier.padding(top = 14.dp),
                        shape = ControlShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Acid, contentColor = Ink),
                    ) {
                        Text("#${tag.name.uppercase()}")
                        Icon(Icons.Outlined.Close, contentDescription = "Rimuovi filtro tag", modifier = Modifier.padding(start = 8.dp).size(18.dp))
                    }
                }
            }
        }
        if (state.isSearching) item { LoadingBlock() }
        if ((query.trim().length >= 3 || state.activeTag != null || state.discoverySummary != null) && !state.isSearching && state.searchError == null && state.searchResults.isEmpty() && state.searchVenues.isEmpty() && state.searchTags.isEmpty() && state.searchOrganizers.isEmpty()) {
            item { EmptyBlock("NESSUN RISULTATO", "Prova un genere, il nome di un locale o una parola più breve.") }
        }
        val venues = when {
            state.tab == it.fabiodalez.incitta.AppTab.EVENTS -> emptyList()
            state.discoverySummary != null -> emptyList()
            state.activeTag != null -> emptyList()
            query.trim().length >= 3 -> state.searchVenues
            else -> state.venues
        }
        if (state.searchTags.isNotEmpty()) {
            item {
                PeekTabRow(Modifier.padding(start = 18.dp, top = 8.dp, bottom = 8.dp)) {
                    state.searchTags.forEach { tag -> FilterLabel("#${tag.name}", false) { onTag(tag) } }
                }
            }
        }
        if (venues.isNotEmpty()) item { SectionTitle("LOCALI", resultCount(venues.size)) }
        if (query.trim().length >= 3 && state.activeTag == null && state.searchOrganizers.isNotEmpty()) {
            item { SectionTitle("ORGANIZZATORI", resultCount(state.searchOrganizers.size)) }
            items(state.searchOrganizers, key = { "organizer-${it.id}" }) { organizer ->
                TextButton(onClick = { organizer.slug?.let(onOrganizer) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(organizer.name.orEmpty()) }
            }
        }
        items(venues, key = { "venue-${it.id}-${it.slug}" }) { venue -> VenueResultRow(venue, onVenue) }
        if (state.searchResults.isNotEmpty()) item {
            SectionTitle(
                state.activeTag?.let { "EVENTI · #${it.name.uppercase()}" } ?: "EVENTI",
                resultCount(state.searchResults.size),
            )
            CardLayoutBar()
        }
        eventCards(state.searchResults, state.cardLayout, state.savedIds, onOpen, onSave, rowModifier = Modifier.graphicsLayer { alpha = resultsAlpha })
        state.searchError?.let { error -> item {
            Column(Modifier.padding(18.dp)) {
                Text(error, color = Paper)
                TextButton(onClick = { if (state.searchNextCursor != null) onLoadMore() else onSearch(query) }) { Text("RIPROVA") }
            }
        } }
        if (state.searchNextCursor != null && state.searchError == null) item {
            OutlinedButton(onClick = onLoadMore, enabled = !state.isLoadingMoreEvents,
                modifier = Modifier.fillMaxWidth().padding(18.dp).heightIn(min = 48.dp), shape = ControlShape) {
                Text(if (state.isLoadingMoreEvents) "CARICAMENTO…" else "MOSTRA ALTRI EVENTI")
            }
        }
    }
}

@Composable
fun SavedScreen(
    state: AppUiState,
    padding: PaddingValues,
    onOpen: (Occurrence) -> Unit,
    onSave: (Long) -> Unit,
    onPrivacy: ((Long) -> Unit)? = null,
    onProfile: (() -> Unit)? = null,
    onCollections: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var mode by remember { mutableIntStateOf(0) }
    var calendarPreview by remember { mutableStateOf<List<Occurrence>>(emptyList()) }
    val items = state.savedOccurrences.filter { it.hasEnded() == (mode == 2) }
        .let { if (mode == 2) it.sortedByDescending(Occurrence::startsAt) else it.sortedBy(Occurrence::startsAt) }
    val initialMonth = remember(items) {
        items.firstOrNull()?.let { date(it.startsAt)?.let { value -> YearMonth.from(value) } } ?: YearMonth.now()
    }
    var calendarMonth by remember(items) { mutableStateOf(initialMonth) }
    var selectedDate by remember(calendarMonth) { mutableStateOf<LocalDate?>(null) }
    val listState = rememberLazyListState()
    val calendarItems = items.filter { event ->
        val day = date(event.startsAt)?.toLocalDate()
        day != null && YearMonth.from(day) == calendarMonth && (selectedDate == null || day == selectedDate)
    }
    val grouped = calendarItems.groupBy { it.startsAt.take(10) }.toSortedMap()

    LaunchedEffect(mode) { listState.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()), state = listState) {
        if (onProfile != null) item { TextButton(onClick = onProfile, modifier = Modifier.padding(horizontal = 18.dp).heightIn(min = 48.dp)) { Text("Il mio profilo") } }
        item {
            Column(Modifier.padding(18.dp)) {
                Text("SALVATI", style = androidx.compose.material3.MaterialTheme.typography.displayMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (state.session == null) "RESTANO SU QUESTO DISPOSITIVO · ACCEDI PER SINCRONIZZARLI"
                    else "SINCRONIZZATI CON ${state.session.user.email.uppercase()}",
                    color = Acid,
                    style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                )
                PeekTabRow(Modifier.padding(top = 18.dp)) {
                    ModeButton("LISTA", mode == 0, Modifier) { mode = 0 }
                    ModeButton("CALENDARIO", mode == 1, Modifier.width(156.dp)) { mode = 1 }
                    ModeButton(stringResource(R.string.saved_past), mode == 2, Modifier) { mode = 2 }
                }
            }
        }
        if (state.session != null && onCollections != null) item {
            OutlinedButton(onClick = onCollections, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).heightIn(min = 48.dp), shape = ControlShape) {
                Text(stringResource(R.string.collections_open_profile))
            }
        }
        item { SavedCalendarActions(state) }
        if (state.isLoading) item { LoadingBlock() }
        if (!state.isLoading && items.isEmpty() && mode != 1) {
            item { EmptyBlock("LA LISTA È VUOTA", "Tocca il segnalibro su un evento per ritrovarlo qui.") }
        }
        if (mode != 1) {
            if (items.isNotEmpty()) item(key = "saved-card-layout") { CardLayoutBar() }
            eventCards(items, state.cardLayout, items.map(Occurrence::occurrenceId).toSet(), onOpen, onSave) { occurrence ->
                if (state.session != null && onPrivacy != null) TextButton(onClick = { onPrivacy(occurrence.occurrenceId) }, modifier = Modifier.padding(horizontal = if (state.cardLayout == "grid") 0.dp else 18.dp)) { Text(stringResource(R.string.community_save_privacy)) }
            }
        } else {
            item(key = "saved-calendar-grid-$calendarMonth") {
                SavedMonthCalendar(
                    month = calendarMonth,
                    events = items,
                    selectedDate = selectedDate,
                    onPrevious = { calendarMonth = calendarMonth.minusMonths(1) },
                    onNext = { calendarMonth = calendarMonth.plusMonths(1) },
                    onSelect = { day ->
                        val matches = items.filter { date(it.startsAt)?.toLocalDate() == day }
                        selectedDate = if (selectedDate == day) null else day
                        calendarPreview = matches
                    },
                )
            }
            if (!state.isLoading && items.isEmpty()) {
                item { EmptyBlock("NESSUN EVENTO NEL CALENDARIO", "Salva una data per vederla evidenziata nel mese e aggiungerla a Google Calendar.") }
            }
            if (calendarItems.isEmpty() && items.isNotEmpty()) {
                item { EmptyBlock("NESSUN SALVATO IN QUESTO PERIODO", "Cambia mese oppure seleziona un altro giorno.") }
            }
            grouped.forEach { (_, events) ->
                item(key = "saved-day-${events.first().startsAt.take(10)}") {
                    Text(
                        formatFullDate(events.first().startsAt),
                        color = Ink,
                        modifier = Modifier.fillMaxWidth().background(Acid).padding(12.dp, 9.dp),
                        style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                    )
                }
                items(events, key = { "saved-calendar-${it.occurrenceId}" }) { event ->
                    SavedCalendarRow(
                        event = event,
                        onOpen = { calendarPreview = listOf(event) },
                        onGoogleCalendar = { openGoogleCalendar(context, event) },
                    )
                }
            }
        }
    }
    if (calendarPreview.isNotEmpty()) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { calendarPreview = emptyList() }) {
            androidx.compose.material3.Surface(color = Ink, contentColor = Paper, border = BorderStroke(2.dp, Acid)) {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    TextButton(onClick = { calendarPreview = emptyList() }, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.saved_preview_close), color = Acid)
                    }
                    calendarPreview.forEach { event ->
                        Text(event.title, style = MaterialTheme.typography.titleLarge)
                        Text(formatFullDate(event.startsAt), color = Muted)
                        Text(timeRange(event), color = Muted)
                        event.placeName()?.let { Text(it) }
                        Text(priceText(event.price), color = Acid)
                        Button(onClick = { calendarPreview = emptyList(); onOpen(event) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.saved_preview_open))
                        }
                        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Rule)
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedMonthCalendar(
    month: YearMonth,
    events: List<Occurrence>,
    selectedDate: LocalDate?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    val eventCounts = events.mapNotNull { event -> date(event.startsAt)?.toLocalDate() }
        .groupingBy { it }
        .eachCount()
    val first = month.atDay(1)
    val cells = List(42) { index ->
        val day = index - (first.dayOfWeek.value - 1) + 1
        if (day in 1..month.lengthOfMonth()) month.atDay(day) else null
    }
    val monthLabel = month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ITALIAN)).uppercase()

    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) { Text("←", fontSize = 24.sp) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("IL MIO CALENDARIO", color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                Text(monthLabel, style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
            }
            TextButton(onClick = onNext, modifier = Modifier.size(48.dp)) { Text("→", fontSize = 24.sp) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            listOf("L", "M", "M", "G", "V", "S", "D").forEach { label ->
                Box(Modifier.weight(1f).height(28.dp), contentAlignment = Alignment.Center) {
                    Text(label, color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                }
            }
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    val count = day?.let(eventCounts::get) ?: 0
                    val selected = day != null && day == selectedDate
                    Box(
                        Modifier.weight(1f).aspectRatio(1f)
                            .padding(2.dp)
                            .background(if (selected) Acid else if (count > 0) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable(enabled = day != null) { day?.let(onSelect) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (day != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(day.dayOfMonth.toString(), color = if (selected) Ink else Paper, fontWeight = if (count > 0) FontWeight.Bold else FontWeight.Normal)
                                if (count > 0) {
                                    Text("$count", color = if (selected) Ink else Acid, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
        Text(stringResource(R.string.saved_calendar_help), color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun SavedCalendarRow(event: Occurrence, onOpen: () -> Unit, onGoogleCalendar: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(formatTime(event), color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
        Text(eventTitle(event.title), style = androidx.compose.material3.MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 3.dp))
        Text(event.placeName() ?: "Luogo da verificare", color = Muted, modifier = Modifier.padding(top = 4.dp))
        OutlinedButton(
            onClick = onGoogleCalendar,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp),
            shape = ControlShape,
            border = BorderStroke(2.dp, Acid),
        ) {
            Icon(Icons.Outlined.CalendarMonth, contentDescription = null, tint = Acid)
            Text("APRI IN GOOGLE CALENDAR", modifier = Modifier.padding(start = 8.dp))
        }
    }
    HorizontalDivider(color = Rule)
}

@Composable
fun AccountScreen(
    state: AppUiState,
    padding: PaddingValues,
    onLogin: (String, String) -> Unit,
    onRegister: (String, String, String, String) -> Unit,
    onMagic: (String) -> Unit,
    onLogout: () -> Unit,
    onDeleteAccount: (String) -> Unit,
    onTickets: () -> Unit,
    onClearAuthError: () -> Unit = {},
    onInterestsSaved: () -> Unit = {},
    onAppearance: (String) -> Unit = {},
    onSaved: () -> Unit = {},
    onProfileSaved: () -> Unit = {},
    onCommunity: () -> Unit = {},
    onCarpool: () -> Unit = {}, onCarpoolMessages: () -> Unit = {}, onCommunityInbox: () -> Unit = {}, communityTotal: Int = 0, onManagement: () -> Unit = {}, onPublicProfile: () -> Unit = {}, onRelationships: () -> Unit = {}, onVerification: () -> Unit = {},
    onAttended: () -> Unit = {},
    onCollections: () -> Unit = {},
    onOpenSavedSearch: (it.fabiodalez.incitta.data.SavedSearch) -> Unit = {},
    onResendConfirmation: () -> Unit = {},
    onDismissConfirmation: () -> Unit = {},
    onInvitations: () -> Unit = {},
    onApplications: () -> Unit = {},
    /* P12: un collegamento di `management_links` con una schermata nativa si apre nella gestione. */
    onManagementLink: (String) -> Unit = {},
    /* La riga «Amministrazione» apre la redazione nell'app. */
    onEditorial: () -> Unit = {},
) {
    if (state.session != null) {
        ProfileScreen(state, padding, onTickets, onSaved, onLogout, onDeleteAccount, onInterestsSaved, onAppearance, onProfileSaved, onCommunity, onCarpool, onCarpoolMessages, onCommunityInbox, communityTotal, onManagement, onPublicProfile, onRelationships, onVerification, onAttended, onCollections, onOpenSavedSearch, onInvitations, onApplications, onManagementLink, onEditorial)
        return
    }
    state.pendingEmailConfirmation?.let { pending ->
        CheckMailScreen(state, pending, padding, onResendConfirmation, onDismissConfirmation)
        return
    }

    var mode by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }
    val confirmationMismatch = stringResource(R.string.auth_confirmation_mismatch)
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val error = validationError ?: state.authError
    fun clearError() { validationError = null; onClearAuthError() }
    fun submit(magic: Boolean = false) {
        if (state.isAuthenticating) return
        focus.clearFocus()
        keyboard?.hide()
        onClearAuthError()
        validationError = authValidationMessage(email, password, mode == 1, magic)?.let(context::getString)
        if (!magic && mode == 1 && validationError == null && confirmation != password) {
            validationError = confirmationMismatch
        }
        if (validationError == null) {
            if (magic) onMagic(email.trim())
            else if (mode == 0) onLogin(email.trim(), password)
            else onRegister(name, lastName, email.trim(), password)
        }
    }
    Column(
        Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()).imePadding(),
    ) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
        Column(Modifier.padding(18.dp)) {
            AppearancePicker(state.defaultAppearance, state.appearanceSaving, false, onAppearance)
            Spacer(Modifier.height(24.dp))
            Text("ENTRA IN CITTÀ", style = androidx.compose.material3.MaterialTheme.typography.displayMedium)
            Text("Sincronizza i tuoi eventi senza perdere quelli salvati come ospite.", color = Muted, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp))
            Row(Modifier.fillMaxWidth()) {
                ModeButton("ACCEDI", mode == 0, Modifier.weight(1f)) { if (!state.isAuthenticating) { mode = 0; clearError() } }
                ModeButton("REGISTRATI", mode == 1, Modifier.weight(1f)) { if (!state.isAuthenticating) { mode = 1; clearError() } }
            }
            Spacer(Modifier.height(18.dp))
            if (mode == 1) {
                AuthField(name, { name = it }, "NOME (FACOLTATIVO)")
                Spacer(Modifier.height(10.dp))
                AuthField(lastName, { lastName = it }, stringResource(R.string.auth_last_name), enabled = !state.isAuthenticating)
                Spacer(Modifier.height(10.dp))
            }
            AuthField(email, { email = it; clearError() }, "EMAIL", enabled = !state.isAuthenticating)
            Spacer(Modifier.height(10.dp))
            AuthField(password, { password = it; clearError() }, "PASSWORD", password = true, enabled = !state.isAuthenticating)
            if (mode == 1) {
                Spacer(Modifier.height(10.dp))
                AuthField(confirmation, { confirmation = it; clearError() }, stringResource(R.string.auth_confirm_password), password = true, enabled = !state.isAuthenticating)
                Text(stringResource(R.string.auth_registration_help), color = Muted, modifier = Modifier.padding(top = 12.dp))
                TextButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, (it.fabiodalez.incitta.BuildConfig.API_BASE_URL.removeSuffix("api/v1/") + "pagine/privacy").toUri()))
                }) { Text(stringResource(R.string.auth_privacy)) }
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { submit() },
                enabled = !state.isAuthenticating,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = ControlShape,
                colors = ButtonDefaults.buttonColors(containerColor = Acid, contentColor = Ink, disabledContainerColor = Rule),
            ) {
                if (state.isAuthenticating) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.auth_in_progress))
                }
                else Text(if (mode == 0) "ACCEDI" else "CREA ACCOUNT")
            }
            Spacer(Modifier.height(22.dp))
            HorizontalDivider(thickness = 2.dp, color = Rule)
            TextButton(onClick = { submit(magic = true) }, enabled = !state.isAuthenticating, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("INVIAMI UN LINK DI ACCESSO", color = Paper)
            }
            Text("Il link è monouso. Non rivela se l’indirizzo è già registrato.", color = Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
        }
    }
        if (error != null) {
            // Keep feedback outside the scrolling form, visible above keyboard/navigation.
            Text(error, color = Danger, modifier = Modifier.fillMaxWidth().background(Ink).padding(18.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive })
        }
    }
}

/**
 * «Controlla la posta» (D64): la registrazione risponde allo stesso modo che
 * l'indirizzo sia nuovo o già registrato, e l'accesso arriva dal collegamento
 * spedito. Aperto da questo telefono, l'app lo scambia con il verificatore
 * salvato qui ([MainViewModel.exchangeMagicToken]) e la schermata lascia il
 * posto al profilo.
 */
@Composable
private fun CheckMailScreen(
    state: AppUiState,
    pending: it.fabiodalez.incitta.data.PendingEmailConfirmation,
    padding: PaddingValues,
    onResend: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()),
    ) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp)) {
            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.auth_check_mail_title), style = androidx.compose.material3.MaterialTheme.typography.displayMedium,
                modifier = Modifier.semantics { heading() })
            Text(
                stringResource(if (pending.fromLogin) R.string.auth_check_mail_login_body else R.string.auth_check_mail_body, pending.email),
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(stringResource(R.string.auth_check_mail_device), color = Muted, modifier = Modifier.padding(top = 12.dp))
            Text(stringResource(R.string.auth_check_mail_help), color = Muted, modifier = Modifier.padding(top = 12.dp, bottom = 20.dp))
            Button(
                onClick = onResend,
                enabled = !state.isAuthenticating,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = ControlShape,
                colors = ButtonDefaults.buttonColors(containerColor = Acid, contentColor = Ink, disabledContainerColor = Rule),
            ) {
                if (state.isAuthenticating) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(stringResource(R.string.auth_check_mail_resend))
            }
            TextButton(onClick = onBack, enabled = !state.isAuthenticating, modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 8.dp)) {
                Text(stringResource(R.string.auth_check_mail_back), color = Paper)
            }
        }
        state.authError?.let { error ->
            Text(error, color = Danger, modifier = Modifier.fillMaxWidth().background(Ink).padding(18.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive })
        }
    }
}

@Composable
fun EventDetailScreen(
    detail: EventDetail,
    savedIds: Set<Long>,
    onBack: () -> Unit,
    onSave: (Long) -> Unit,
) {
    val context = LocalContext.current
    val occurrence = detail.occurrences.firstOrNull()
    androidx.compose.material3.Surface(
        modifier = Modifier.fillMaxSize(),
        color = Ink,
        contentColor = Paper,
    ) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(58.dp).background(Acid),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(56.dp)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Indietro", tint = Ink) }
            Text("IN CITTÀ / EVENTO", color = Ink, style = androidx.compose.material3.MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            occurrence?.let {
                IconButton(onClick = { onSave(it.occurrenceId) }, modifier = Modifier.size(56.dp)) {
                    Icon(if (it.occurrenceId in savedIds) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, "Salva", tint = Ink)
                }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            EventArtwork(detail.poster?.full ?: detail.poster?.card)
            Column(Modifier.padding(18.dp)) {
                MetaLabel(detail.category?.name ?: "EVENTO")
                Text(eventTitle(detail.title), style = androidx.compose.material3.MaterialTheme.typography.displayMedium)
                detail.subtitle?.let { Text(it, color = Muted, style = androidx.compose.material3.MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
                HorizontalDivider(Modifier.padding(vertical = 20.dp), thickness = 2.dp, color = Paper)
                occurrence?.let {
                    FactLine(Icons.Outlined.CalendarMonth, formatFullDate(it.startsAt))
                    FactLine(Icons.Outlined.Schedule, formatTime(it))
                }
                detail.venue?.let {
                    FactLine(Icons.Outlined.LocationOn, listOfNotNull(it.name, it.address, it.municipality).joinToString(" · "))
                }
                PriceLabel(detail.price)
                detail.description?.let {
                    HorizontalDivider(Modifier.padding(vertical = 20.dp), color = Rule)
                    Text("COSA SAPERE", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, color = Acid)
                    Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp))
                }
                Spacer(Modifier.height(24.dp))
                detail.price?.ticketUrl?.let { url ->
                    PrimaryAction("BIGLIETTI", Icons.AutoMirrored.Outlined.OpenInNew) { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                    Spacer(Modifier.height(10.dp))
                }
                PrimaryAction("CONDIVIDI", Icons.Outlined.Share) {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, detail.url ?: "https://eventi.fabiodalez.it/eventi/${detail.slug}")
                    }, "Condividi evento"))
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
    }
}

@Composable
internal fun BrandHeader(compact: Boolean = false, onBack: (() -> Unit)? = null, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(if (compact) 64.dp else 74.dp).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Indietro", tint = Paper) }
        }
        Text("IN", style = androidx.compose.material3.MaterialTheme.typography.headlineLarge, color = Acid)
        Text("CITTÀ", style = androidx.compose.material3.MaterialTheme.typography.headlineLarge, color = Paper)
        Spacer(Modifier.weight(1f))
        if (onBack == null) Column(horizontalAlignment = Alignment.End) {
            Text("PADOVA", style = androidx.compose.material3.MaterialTheme.typography.labelLarge, color = Paper)
            Text("VENETO / IT", color = Muted, fontSize = 10.sp)
        }
        action()
    }
    HorizontalDivider(thickness = 2.dp, color = Paper)
}

@Composable
private fun Ticker() {
    Row(Modifier.fillMaxWidth().height(34.dp).background(Acid).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("●  ORA IN CITTÀ", color = Ink, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
        Spacer(Modifier.weight(1f))
        Text("EVENTI · LUOGHI · PERSONE", color = Ink, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun StatusStrip(text: String) {
    Text(text, color = Ink, modifier = Modifier.fillMaxWidth().background(Paper).padding(10.dp), style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
}

@Composable
internal fun FilterLabel(text: String, selected: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.height(48.dp)
            .background(if (selected) Acid else Ink)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button; this.selected = selected }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) Ink else Paper, style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun FeatureCard(event: Occurrence, saved: Boolean, onOpen: (Occurrence) -> Unit, onSave: (Long) -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 440.dp).clickable { onOpen(event) }) {
        PosterImage(event.poster?.full ?: event.poster?.card, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x18171412), Color(0xEB171412)))))
        Column(Modifier.fillMaxWidth().heightIn(min = 440.dp).padding(24.dp), verticalArrangement = Arrangement.Bottom) {
            Text("${event.category?.name.orEmpty()} · ${formatDay(event.startsAt)}", color = Color(0xFFEDE7DF))
            Text(eventTitle(event.title), color = Color(0xFFFAF8F4), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(top = 10.dp))
            Text(event.placeName().orEmpty(), color = Color(0xFFEDE7DF), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        }
        SaveButton(saved, Modifier.align(Alignment.TopEnd)) { onSave(event.occurrenceId) }
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun VenueResultRow(venue: Venue, onOpen: (Venue) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(126.dp).clickable { onOpen(venue) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PosterImage(venue.logo ?: venue.cover, Modifier.width(112.dp).fillMaxHeight(), preserveArtwork = venue.logo != null, contain = venue.logo != null)
        Column(Modifier.weight(1f).padding(14.dp)) {
            Text(venue.type?.replace('_', ' ')?.uppercase() ?: "LOCALE", color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
            Text(venue.name.uppercase(), style = androidx.compose.material3.MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(venue.address, venue.municipality).joinToString(" · ").uppercase(), color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
    HorizontalDivider(thickness = 1.dp, color = Rule)
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun SectionTitle(title: String, detail: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 22.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, style = androidx.compose.material3.MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
        Text(detail, color = Muted, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
    }
    HorizontalDivider(thickness = 2.dp, color = Paper)
}

/** «Esaurito» sulle card, nei tre impianti (D74). */
@Composable
internal fun SoldOutLabel(style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelLarge) {
    Text(stringResource(R.string.event_card_sold_out), color = Acid, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, style = style,
        modifier = Modifier.testTag("sold-out-label"))
}

@Composable
internal fun EventRow(event: Occurrence, saved: Boolean, onOpen: (Occurrence) -> Unit, onSave: (Long) -> Unit, layout: String = LocalCardLayout.current) {
    when (layout) {
        "list" -> { EventListRow(event, saved, onOpen, onSave); return }
        "grid" -> { EventGridCard(event, saved, onOpen, onSave); return }
    }
    /*
     * Due impianti, lo stesso contenuto.
     *
     * Nello scuro la card e' una fascia del tabellone: nessuna cornice, il
     * fondo della pagina, e a separarla dalla successiva un divisore pieno.
     * Nel chiaro e' un riquadro staccato su fondo sollevato, con gli angoli
     * tondi e la locandina ritagliata dentro — e fra una e l'altra c'e' spazio,
     * non una riga.
     *
     * Le due strade differiscono per contenitore e per spaziatura, non per
     * contenuto: il corpo e' lo stesso composable, cosi' una modifica al
     * contenuto non puo' applicarsi a un tema solo.
     */
    val chiaro = isLightTheme
    val corpo: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().clickable { onOpen(event) }) {
            EventArtwork(event.poster?.card ?: event.poster?.full ?: event.poster?.thumb)
            Row(Modifier.fillMaxWidth().padding(if (chiaro) 14.dp else 18.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (chiaro) 6.dp else 8.dp)) {
                    event.recommendationReasons.forEach { Text(it, color = Muted, style = MaterialTheme.typography.labelMedium) }
                    /* Esaurita: lo si dice invece di «Posti residui: 0», come la card del sito (D74). */
                    if (event.isSoldOut) SoldOutLabel() else event.capacityLeft?.let { Text(stringResource(R.string.known_remaining, it), color = Muted) }
                    InterestedBadge(event.interestedCount)
                    Text(event.category?.name.orEmpty(), color = Muted, style = MaterialTheme.typography.labelMedium)
                    Text(eventTitle(event.title), style = MaterialTheme.typography.titleLarge)
                    Text(event.placeName() ?: "Luogo da verificare", color = Muted)
                    Text("${formatDay(event.startsAt)} · ${if (event.isAllDay) "Tutto il giorno" else formatClock(event.startsAt)}", color = Acid, style = MaterialTheme.typography.labelLarge)
                }
                SaveButton(saved) { onSave(event.occurrenceId) }
            }
        }
    }

    if (chiaro) {
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            color = CardSurface,
            contentColor = Paper,
            shape = CardShape,
        ) { corpo() }
        Spacer(Modifier.height(12.dp))
    } else {
        corpo()
        HorizontalDivider(thickness = 1.dp, color = Rule)
        Spacer(Modifier.height(16.dp))
    }
}

/*
 * La riga compatta (`list`): locandina piccola a sinistra, titolo, luogo e
 * ora a destra, il segnalibro in fondo. Come sul sito, per scorrere tante
 * date senza perdere la locandina.
 */
@Composable
private fun EventListRow(event: Occurrence, saved: Boolean, onOpen: (Occurrence) -> Unit, onSave: (Long) -> Unit) {
    val chiaro = isLightTheme
    val contenuto: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().clickable { onOpen(event) }.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            PosterImage(event.poster?.thumb ?: event.poster?.card ?: event.poster?.full, Modifier.width(76.dp).aspectRatio(3f / 4f).clip(if (chiaro) PosterShape else androidx.compose.ui.graphics.RectangleShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                event.category?.name?.let { Text(it, color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                Text(eventTitle(event.title), style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(event.placeName() ?: "Luogo da verificare", color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text("${formatDay(event.startsAt)} · ${if (event.isAllDay) "Tutto il giorno" else formatClock(event.startsAt)}", color = Acid, style = MaterialTheme.typography.labelMedium)
                if (event.isSoldOut) SoldOutLabel(MaterialTheme.typography.labelMedium)
            }
            SaveButton(saved) { onSave(event.occurrenceId) }
        }
    }
    if (chiaro) {
        androidx.compose.material3.Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = CardSurface, contentColor = Paper, shape = CardShape) { contenuto() }
        Spacer(Modifier.height(10.dp))
    } else {
        contenuto()
        HorizontalDivider(thickness = 1.dp, color = Rule)
    }
}

/*
 * La card della griglia (`grid`): due per riga, locandina sopra, titolo,
 * giorno e ora sotto; il segnalibro sta sulla locandina, dove c'è posto.
 */
@Composable
private fun EventGridCard(event: Occurrence, saved: Boolean, onOpen: (Occurrence) -> Unit, onSave: (Long) -> Unit) {
    val chiaro = isLightTheme
    val contenuto: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().clickable { onOpen(event) }) {
            Box {
                PosterImage(event.poster?.card ?: event.poster?.thumb ?: event.poster?.full, Modifier.fillMaxWidth().aspectRatio(3f / 4f))
                SaveButton(saved, Modifier.align(Alignment.TopEnd).padding(6.dp)) { onSave(event.occurrenceId) }
            }
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(eventTitle(event.title), style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(formatDay(event.startsAt), color = Acid, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                if (!event.isAllDay) Text(formatClock(event.startsAt), color = Muted, style = MaterialTheme.typography.labelSmall)
                if (event.isSoldOut) SoldOutLabel(MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (chiaro) {
        androidx.compose.material3.Surface(Modifier.fillMaxWidth(), color = CardSurface, contentColor = Paper, shape = CardShape) { contenuto() }
    } else {
        Column(Modifier.fillMaxWidth().border(1.dp, Rule)) { contenuto() }
    }
}

@Composable
internal fun InterestedBadge(count: Int) {
    if (count <= 0) return
    Text(
        text = if (count == 1) "1 persona interessata" else "$count persone interessate",
        style = MaterialTheme.typography.labelSmall,
        color = Muted,
        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, ControlShape).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun SaveButton(saved: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    /* Nel chiaro il comando e' un disco pieno quando la data e' salvata e la
       superficie incassata quando non lo e'; nello scuro resta il quadrato
       pieno del tabellone. */
    val forma = if (isLightTheme) androidx.compose.foundation.shape.CircleShape else androidx.compose.ui.graphics.RectangleShape
    val fondo = when {
        saved -> Acid
        isLightTheme -> MaterialTheme.colorScheme.surfaceVariant
        else -> Ink
    }
    IconButton(
        onClick = onClick,
        modifier = modifier.size(if (isLightTheme) 44.dp else 52.dp).clip(forma).background(fondo).semantics { role = Role.Button },
    ) {
        Icon(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, if (saved) "Rimuovi dai salvati" else "Salva", tint = if (saved) Ink else Paper)
    }
}

@Composable
internal fun EventArtwork(url: String?) {
    /* Nel chiaro la locandina sta DENTRO il riquadro tondo e ne segue gli
       angoli; nello scuro arriva ai bordi, che e' il taglio del tabellone. */
    val cornice = if (isLightTheme) Modifier.padding(10.dp).clip(PosterShape) else Modifier
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        PosterImage(url, cornice.fillMaxWidth().aspectRatio(3f / 4f))
    }
}

@Composable
internal fun PosterImage(url: String?, modifier: Modifier, concertFallback: Boolean = false, preserveArtwork: Boolean = true, contain: Boolean = false) {
    val matrix = remember { ColorMatrix().apply { setToSaturation(0f) } }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant).clipToBounds()) {
        if (url != null || concertFallback) {
            AsyncImage(
                model = url ?: it.fabiodalez.incitta.R.drawable.event_concert_placeholder,
                error = if (concertFallback) androidx.compose.ui.res.painterResource(it.fabiodalez.incitta.R.drawable.event_concert_placeholder) else null,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (contain) ContentScale.Fit else ContentScale.Crop,
                colorFilter = if (url != null && preserveArtwork) null else ColorFilter.colorMatrix(matrix),
            )
        } else {
            Text("IN CITTÀ", color = Acid, modifier = Modifier.align(Alignment.Center), style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun EmptyBlock(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(32.dp, 52.dp)) {
        Text(title, style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
        Text(body, color = Muted, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun LoadingBlock() {
    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Acid, strokeWidth = 3.dp)
    }
}

@Composable
private fun MetaLabel(text: String) {
    Text(text.uppercase(), color = Acid, style = androidx.compose.material3.MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 7.dp))
}

@Composable
private fun FactLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = Acid, modifier = Modifier.size(22.dp))
        Text(text.uppercase(), modifier = Modifier.padding(start = 12.dp), style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun PriceLabel(price: it.fabiodalez.incitta.data.Price?) {
    val text = priceText(price)
    Text(text.uppercase(), color = Ink, modifier = Modifier.padding(top = 12.dp).background(Acid).padding(horizontal = 12.dp, vertical = 8.dp), style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
}

@Composable
private fun PrimaryAction(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(54.dp), shape = ControlShape, colors = ButtonDefaults.buttonColors(containerColor = Paper, contentColor = Ink)) {
        Text(text, modifier = Modifier.weight(1f))
        Icon(icon, null)
    }
}

@Composable
private fun ModeButton(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(containerColor = if (selected) Acid else Rule, contentColor = if (selected) Ink else Paper),
    ) { Text(text, maxLines = 1, softWrap = false) }
}

@Composable
private fun AuthField(value: String, change: (String) -> Unit, label: String, password: Boolean = false, enabled: Boolean = true) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(label) },
        shape = ControlShape,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        colors = fieldColors(),
    )
}

@Composable
private fun fieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Ink,
    unfocusedContainerColor = Ink,
    focusedTextColor = Paper,
    unfocusedTextColor = Paper,
    focusedIndicatorColor = Acid,
    unfocusedIndicatorColor = Rule,
    focusedLabelColor = Acid,
    unfocusedLabelColor = Muted,
    cursorColor = Acid,
)

private val dayFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN)
private val fullDateFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ITALIAN)
private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ITALIAN)

private fun date(value: String): OffsetDateTime? = runCatching { OffsetDateTime.parse(value) }.getOrNull()
private fun formatDay(value: String): String = date(value)?.format(dayFormatter)?.uppercase() ?: value.take(10)
private fun formatFullDate(value: String): String = date(value)?.format(fullDateFormatter)?.uppercase() ?: value.take(10)
private fun formatClock(value: String): String = date(value)?.format(clockFormatter) ?: "--:--"
private fun formatTime(event: Occurrence): String = if (event.isAllDay) "TUTTO IL GIORNO" else "ORE ${formatClock(event.startsAt)}"

/** «1 RISULTATO», «3 RISULTATI»: il conteggio sopra ogni gruppo della ricerca. */
internal fun resultCount(count: Int): String = if (count == 1) "1 RISULTATO" else "$count RISULTATI"
