{{--
    La scheda di un evento (§11.5).

    Un evento non è una data: qui si elencano **tutte** le date future, ognuna
    con i propri orari, il proprio stato e il proprio pulsante per il
    calendario. È l'unica forma onesta per una rassegna di dieci serate.
--}}
@php
    $formatter = app(\App\Support\DateFormatter::class);
    /* Una sola istanza per tutta la rassegna: la regola sulle prenotazioni va
       chiesta una volta per data, non ricostruita a ogni riga. */
    $ticketing = app(\App\Services\Ticketing\TicketingService::class);
    $venue = isset($selectedOccurrence) && $selectedOccurrence !== null ? $selectedOccurrence->locationVenue() : $event->locationVenue();
    $organizerInfo = app(\App\Services\Seo\StructuredData::class)->organizer($event);
    /*
     * Quanto spazio occupa DAVVERO. La fascia di apertura e' una griglia a due
     * colonne che si affiancano a 800px (`minmax(min(400px,100%),1fr)`), e da
     * quando questa scheda e' a tutta larghezza ogni colonna vale mezzo
     * schermo: su 1440 sono 719px misurati, non i 448 che si dichiaravano
     * prima — quando la pagina stava ancora dentro il contenitore centrato.
     *
     * Un `sizes` che dichiara meno del vero fa scegliere al browser una
     * variante troppo piccola, e la locandina si vede sgranata; dichiararne
     * di piu' gli fa scaricare peso che non serve. Va tenuto insieme alla
     * geometria: se cambia una, va cambiato l'altro.
     */
    $poster = \App\Support\Poster::imageSet($event)?->withSizes('100vw');
    $custom = is_array($event->custom_location) ? $event->custom_location : [];
    $shareUrl = $meta->canonical ?? route('events.show', $event);
    $dates = $occurrences->isNotEmpty() ? $occurrences : $pastOccurrences;
    $shown = $dates->take(config('eventi.dates_shown'));
    /* Le date che si terranno davvero e non sono ancora finite. Hero,
       capienza, meteo, salvataggi, raccolte e sondaggio partono da qui: una
       data annullata in testa a una rassegna non è «la prossima data». */
    $activeDates = $occurrences->filter(fn ($occurrence) => $occurrence->isAhead())->values();
    $headingOccurrence = $selectedOccurrence ?? $activeDates->first() ?? $dates->first();
    /* Biglietti, prenotazione e telefono hanno senso solo se c'è una data a
       cui andare: sulla pagina di una data, quella; altrimenti almeno una. */
    $canAttend = ($selectedOccurrence !== null ? $selectedOccurrence->isAhead() : $activeDates->isNotEmpty());
    $lineups = $dates->flatMap(fn ($occurrence) => $occurrence->lineups)->unique('id');
    $galleria = $event->getMedia('gallery')->map(fn ($media) => \App\Support\Media\ImageSet::fromMedia($media))->all();
    $video = $event->video();
    $coOrganizers = $event->organizers;

    /* I fatti sovrapposti alla locandina: i primi quattro della scheda
       tecnica. Sono le cose che si guardano prima di decidere — durata, età
       minima, che tipo di posto è — e sopra la piega valgono più che in fondo
       a una tabella che quasi nessuno scorre. La tabella completa resta al suo
       posto, più sotto: qui si anticipa, non si sostituisce. */
    $facts = array_slice(\App\DTOs\FactList::fromMixed($event->facts)->toArray(), 0, 4);

    /* La capienza della PROSSIMA data, non di tutte: la barra sopra la piega
       risponde a «faccio in tempo a prendere il biglietto per la prima?». */
    $nextCapacity = $activeDates->first() !== null
        ? \App\Support\Capacity::for($activeDates->first())
        : null;

    /* Gli indirizzi che finiscono in un `href` passano da `SafeUrl`: Blade
       sfugge il contenuto dell'attributo ma non impedisce che l'indirizzo
       stesso sia `javascript:`, che al clic esegue codice. Li scrive chi
       gestisce il locale o propone l'evento. */
    $ticketUrl = \App\Support\SafeUrl::href($event->ticket_url);
@endphp

<x-layouts.app :meta="$meta" :preload="$poster" og-type="article" wide>
    @if (request()->routeIs('events.show', 'events.occurrence', 'city.events.show', 'city.events.occurrence'))
        <x-content-analytics :subject="$event" type="event" :occurrence="$selectedOccurrence ?? null" />
    @endif
    @if ($isPreview ?? false)
        <p role="status" class="bg-accent text-on-accent p-4 font-bold">{{ __('promotions.preview_notice') }}</p>
    @endif
    <x-slot:head>
        <x-json-ld :data="$structuredData" />

        {{-- La mappa del locale, più in basso, è lo stesso riquadro MapLibre di
             tutto il sito e senza questo script non si accende: restava un
             rettangolo con la propria frase, e sembrava rotta. Il foglio di
             stile che mette al loro posto i comandi di zoom e dello schermo
             intero lo carica `map.js` insieme alla libreria: qui nel `<head>`
             erano ottantatré kilobyte che bloccavano il primo disegno della
             scheda per una mappa che sta in fondo. --}}
        @vite(['resources/js/map.js', 'resources/js/comments.js'])
    </x-slot:head>

    {{-- La riga di ritorno: dove sono e da dove vengo. Nel riferimento è una
         fascia sottile fra la testata e l'apertura, e serve a non lasciare la
         scheda senza contesto quando ci si arriva da una ricerca. --}}
    <nav aria-label="{{ __('ui.breadcrumb') }}" class="flex flex-wrap items-center gap-4 border-b-2 border-line px-gutter py-3.5">
        <a
            href="{{ route('events.index') }}"
            class="inline-flex items-center gap-2 min-h-10 text-sm font-semibold transition-colors hover:text-accent"
        >
            <svg aria-hidden="true" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="square"><path d="M19 12H5M11 5l-7 7 7 7"></path></svg>
            {{ __('events.title') }}
        </a>

        @if ($event->category !== null)
            <a class="inline-flex min-h-10 items-center text-sm font-semibold text-ink-muted hover:text-accent" href="{{ route('events.category', $event->category) }}">{{ $event->category->name }}</a>
        @endif
    </nav>

    {{-- ------------------------------------------------------------------
         La copertina riempie lo sfondo; la locandina leggibile resta nella scheda.
    ------------------------------------------------------------------- --}}
    <section class="event-detail-hero relative isolate grid gap-0.5 border-b-2 border-line bg-line">
        <div class="photo-panel bg-canvas">
            <x-event-artwork :event="$event" :eager="true" sizes="100vw" />
        </div>

        <div class="event-heading-panel flex flex-col justify-center gap-[clamp(1rem,1.8vw,1.5rem)] bg-canvas p-[clamp(1.25rem,2.4vw,2.25rem)]">
            @if ($venue?->zone || $event->is_outdoor)
                <div class="flex flex-wrap gap-2 text-sm text-ink-muted">
                    @if ($venue?->zone)<span class="ui-tag border border-line px-2 py-1">{{ $venue->zone }}</span>@endif
                    @if ($event->is_outdoor)<span class="ui-tag border border-line px-2 py-1">{{ __('events.badge.outdoor') }}</span>@endif
                </div>
            @endif
            @if ($headingOccurrence !== null)
                <time data-event-heading-date
                    datetime="{{ $headingOccurrence->is_all_day ? $formatter->isoDay($headingOccurrence->business_date) : $formatter->iso($headingOccurrence->starts_at) }}"
                    class="text-[clamp(1rem,1.5vw,1.25rem)] leading-snug font-semibold text-ink-muted"
                >
                    @if ($headingOccurrence->is_all_day)
                        {{ __('dates.day_month_year', ['day' => $formatter->dayNumber($headingOccurrence->business_date), 'month' => $formatter->monthName($headingOccurrence->business_date), 'year' => $headingOccurrence->business_date->format('Y')]) }} · {{ __('events.badge.all_day') }}
                    @else
                        {{ __('dates.day_at_time', ['date' => $formatter->instantDate($headingOccurrence->starts_at), 'time' => $formatter->time($headingOccurrence->starts_at)]) }}
                    @endif
                </time>
            @endif
            <h1 class="m-0 font-display text-[clamp(2.125rem,4.4vw,4.75rem)] leading-[0.9] font-extrabold tracking-[-0.045em] uppercase reveal-clip">
                {{ $event->title }}
            </h1>

            @if ($venue !== null || filled($custom['name'] ?? $custom['address'] ?? null))
                <p data-event-heading-venue class="m-0 text-lg font-semibold">
                    @if ($venue !== null)
                        <a href="{{ route('venues.show', $venue) }}" class="underline underline-offset-4">{{ $venue->name }}</a>
                    @else
                        {{ ($custom['name'] ?? null) ?: ($custom['address'] ?? '') }}
                    @endif
                    @if ($venue?->municipality) <span>· {{ $venue->municipality }}</span> @endif
                </p>
            @endif

            @if ($event->subtitle)
                <p class="m-0 max-w-[52ch] text-[clamp(0.875rem,1.1vw,1.031rem)] leading-[1.6] text-pretty text-ink-muted">{{ $event->subtitle }}</p>
            @endif

            @if ($facts !== [])
                        <div class="flex flex-wrap items-stretch gap-0.5">
                            @foreach ($facts as $fatto)
                                <span class="event-hero-fact ui-tag flex flex-col gap-1 border-2 border-line bg-surface px-3 py-2.5">
                                    <span class="font-display text-[0.563rem] leading-none font-extrabold tracking-[0.14em] text-ink-subtle uppercase">{{ $fatto['label'] }}</span>
                                    <span class="font-display text-[0.813rem] leading-none font-extrabold tracking-[-0.01em]">{{ $fatto['value'] }}</span>
                                </span>
                            @endforeach
                        </div>
            @endif

            @if ($nextCapacity !== null && $nextCapacity->percentSold() !== null)
                <div class="flex flex-col gap-2">
                    <div class="h-1 overflow-hidden bg-ink/[0.18]">
                        <div class="h-full origin-left bg-accent animate-[lineGrow_1.2s_cubic-bezier(.2,.8,.2,1)_both]" style="width: {{ $nextCapacity->percentSold() }}%"></div>
                    </div>
                    <div class="flex justify-between gap-3 font-display text-[0.625rem] leading-none font-extrabold tracking-[0.14em] uppercase">
                        <span class="text-ink-muted">{{ __('events.capacity.total', ['count' => $nextCapacity->total]) }}</span>
                        {{-- La stessa regola della riga in «Quando»: a zero posti è «esaurito», non «0 posti». --}}
                        <span class="text-accent">{{ $nextCapacity->isSoldOut() ? __('events.capacity.sold_out') : trans_choice('events.capacity.left', $nextCapacity->left, ['count' => $nextCapacity->left]) }}</span>
                    </div>
                </div>
            @endif

            <div class="flex flex-wrap items-center gap-2">
                @if ($ticketUrl !== null && $canAttend)
                    <a
                        href="{{ $ticketUrl }}" data-content-metric="ticket_clicks"
                        target="_blank"
                        rel="noopener nofollow"
                        class="ui-action inline-flex h-[54px] items-center gap-2 bg-accent px-[22px] font-display text-xs leading-none font-extrabold tracking-[0.14em] text-on-accent uppercase transition-colors hover:bg-brand-strong"
                    >
                        {{ __('events.detail.tickets') }} <x-price-tag :event="$event" :occurrence="$selectedOccurrence ?? null" as="text" class="text-on-accent" />
                        <svg aria-hidden="true" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="square"><path d="M7 17 17 7M9 7h8v8"></path></svg>
                    </a>
                @endif

                @unless ($isPreview ?? false)
                    <x-share-links :links="$shareLinks" :url="$shareUrl" :title="$event->title" :icons-only="true" />
                @endunless
            </div>
        </div>
    </section>

    {{-- **A tutta larghezza sono le fasce, non il corpo.** La riga di ritorno,
         il poster e le griglie in fondo guadagnano ad arrivare al vetro; questa
         colonna no. Senza il limite, su uno schermo da 1440 il testo arriva a
         900px — centoventi caratteri per riga, dove l'occhio tornando a capo
         perde la riga giusta — e su un monitor grande peggiora ancora. --}}
    <div class="event-detail-body mx-auto grid w-full max-w-content grid-cols-[minmax(0,1fr)] gap-8 px-gutter py-[clamp(1.5rem,2.8vw,2.75rem)] lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
        <article class="flex min-w-0 flex-col gap-6">
            {{-- Una data passata non è un evento finito: se la rassegna continua,
                 lo si dice e si porta alla prossima, invece di «è già stato». --}}
            @if ($occurrences->isEmpty() && $pastOccurrences->isNotEmpty())
                <p class="event-detail-notice bg-surface px-4 py-3 text-sm font-semibold text-ink-muted">
                    @if (($nextOccurrence ?? null) !== null)
                        {{ __('events.detail.date_past') }}
                        <a class="text-accent underline underline-offset-4" href="{{ \App\Support\EventUrl::occurrence($nextOccurrence) }}">{{ __('events.detail.next_date', ['date' => $formatter->weekdayDate($nextOccurrence->business_date)]) }}</a>
                    @else
                        {{ __('events.detail.finished') }}
                    @endif
                </p>
            @endif

            {{-- Chi organizza e il salvataggio stanno FUORI dal riquadro delle
                 date, sul fondo della pagina: sono attribuzione e azione, non
                 parte dell'elenco delle date.

                 Sulla stessa riga quando ci stanno — l'attribuzione a
                 sinistra, l'azione a destra — e impilati quando non ci stanno,
                 con l'attribuzione per prima. Non serve un punto di rottura:
                 `flex-wrap` manda a capo quando lo spazio finisce davvero,
                 che e' la domanda giusta. Vale in entrambi i temi. --}}
            @if (filled($organizerInfo['name'] ?? null) || ! ($isPreview ?? false))
                {{-- `items-start` e non `items-center`: il blocco del
                     salvataggio e' alto due righe — il pulsante e il conteggio
                     degli interessati sotto — e centrare l'attribuzione
                     sull'intero blocco la fa scendere sotto la linea del
                     pulsante. Allineandoli in cima e dando all'attribuzione la
                     stessa altezza del pulsante (`min-h-12`), i due testi
                     stanno sulla stessa linea. --}}
                <div class="event-detail-loose flex flex-wrap items-start justify-between gap-x-6 gap-y-3">
                    @if(filled($organizerInfo['name'] ?? null))
                        {{-- NON un contenitore flessibile: in un flex ogni nodo
                             di testo diventa un elemento a se', e lo spazio
                             bianco fra «Organizzato da» e il nome del locale
                             sparisce — le due parole si attaccano. L'altezza
                             che serve ad allinearsi al pulsante ce l'ha gia',
                             perche' il collegamento dentro e' alto 48px. --}}
                        <p class="m-0">Organizzato da
                            @if(filled($organizerInfo['url'] ?? null))<a class="inline-flex min-h-12 items-center underline" href="{{ $organizerInfo['url'] }}">{{ $organizerInfo['name'] }}</a>
                            @else {{ $organizerInfo['name'] }} @endif
                            @foreach ($coOrganizers as $co)
                                {{ __('events.detail.with') }} <a class="inline-flex min-h-12 items-center underline" href="{{ route('organizers.show', $co) }}">{{ $co->name }}</a>
                            @endforeach
                        </p>
                    @endif

                    @if (! ($isPreview ?? false))
                        <x-save-event
                            :event="$event"
                            :occurrences="$activeDates"
                            :saved="app(\App\Support\CurrentSaves::class)->all()"
                            :following="app(\App\Support\CurrentFollows::class)->has(\App\Enums\FollowableType::Event, (int) $event->getKey())"
                        />
                    @endif
                </div>
                @if (! ($isPreview ?? false))
                    <x-edition-alert :event="$event" />
                @endif
            @endif

            @if ($shown->isNotEmpty())
                <section aria-labelledby="date-evento" class="flex flex-col gap-3">
                    <h2 id="date-evento" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('events.detail.when') }}</h2>

                    <ul class="flex flex-col gap-2">
                        @foreach ($shown as $occurrence)
                            <li class="flex min-w-0 flex-col gap-3">
                            <div class="event-date-row grid min-w-0 gap-4 bg-canvas p-4 border-2 border-line sm:grid-cols-[minmax(0,1fr)_auto] sm:p-5">
                                <div class="flex min-w-0 flex-col gap-2">
                                {{-- La data è la risposta a «quando»: in grande, prima di tutto il resto, con l'ora subito sotto. --}}
                                <time
                                    datetime="{{ $occurrence->is_all_day ? $formatter->isoDay($occurrence->business_date) : $formatter->iso($occurrence->starts_at) }}"
                                    class="font-display text-[clamp(1.75rem,4vw,2.75rem)] leading-[0.95] font-extrabold tracking-[-0.03em] text-ink"
                                >
                                    {{ $formatter->weekdayDate($occurrence->business_date) }}
                                </time>
                                <div class="flex min-w-0 flex-wrap items-baseline gap-x-3 gap-y-1">
                                    <span class="text-base font-semibold text-ink">
                                        @if ($occurrence->is_all_day)
                                            {{ __('events.badge.all_day') }}
                                        @else
                                            {{ $formatter->timeRange($occurrence->starts_at, $occurrence->ends_at) }}
                                            @if ($occurrence->ends_at === null)
                                                <span class="text-ink-subtle">{{ __('common.separator') }} {{ __('events.detail.ends_estimated') }} {{ $formatter->time($occurrence->effective_ends_at) }}</span>
                                            @endif
                                        @endif

                                        @if ($occurrence->doors_at !== null)
                                            <span aria-hidden="true">{{ __('common.separator') }}</span>
                                            {{ __('events.detail.doors_at', ['time' => $formatter->time($occurrence->doors_at)]) }}
                                        @endif
                                    </span>

                                    @if (filled($occurrence->highlight))
                                        <x-badge tone="soon" size="sm" class="self-start">{{ $occurrence->highlight }}</x-badge>
                                    @endif

                                    @if ($occurrence->status !== \App\Enums\OccurrenceStatus::Scheduled)
                                        <div class="text-sm font-semibold text-live">
                                            {{ $occurrence->status->label() }}
                                            @if (filled($occurrence->status_note))
                                                <div class="font-normal text-ink-muted"><x-description-content :text="$occurrence->status_note" /></div>
                                            @endif
                                        </div>
                                    @endif
                                </div>

                                {{-- Prima quando (data, ora, se è stata spostata), poi dove, poi posti e biglietti. --}}
                                @if ($occurrence->previous_starts_at !== null)
                                    <p class="text-sm text-ink-muted">{{ __('seo.rescheduled', ['date' => __('dates.day_at_time', ['date' => $formatter->instantDate($occurrence->previous_starts_at), 'time' => $formatter->time($occurrence->previous_starts_at)])]) }}</p>
                                @endif
                                @if($occurrence->locationVenue())
                                    <a class="w-fit text-sm text-ink-muted underline underline-offset-4" href="{{ route('venues.show', $occurrence->locationVenue()) }}">{{ $occurrence->locationVenue()->name }}</a>
                                @endif
                                @if (! ($isPreview ?? false) && ! $occurrence->is($selectedOccurrence ?? null))
                                    <a class="w-fit underline text-accent" href="{{ \App\Support\EventUrl::occurrence($occurrence) }}">{{ __('seo.date_page') }}</a>
                                @endif

                                @php
                                    $dateTiers = \App\Support\TicketTiers::for($event, $occurrence);
                                    $dateCapacity = \App\Support\Capacity::for($occurrence);
                                @endphp

                                @if ($dateCapacity !== null || $occurrence->ticketTiers->isNotEmpty())
                                <div class="flex min-w-0 flex-col gap-2">
                                    @if ($dateCapacity !== null)
                                        <x-capacity-meter :capacity="$dateCapacity" :compact="true" class="max-w-xs" />
                                    @endif

                                    {{-- Il listino di **questa data soltanto**, quando c'è: sostituisce
                                         quello dell'evento, e dirlo qui è l'unico modo perché chi legge
                                         non creda che valga il prezzo scritto più in alto. --}}
                                    @if ($occurrence->ticketTiers->isNotEmpty())
                                        <x-ticket-tiers
                                            :tiers="$dateTiers"
                                            :heading="__('events.tiers.for_this_date')"
                                            :heading-id="'fasce-data-'.$occurrence->getKey()"
                                            level="h3"
                                            class="mt-1"
                                        />
                                    @endif
                                </div>
                                @endif

                                </div>

                                @if ($occurrences->isNotEmpty() && ! ($isPreview ?? false))
                                    @php
                                        /* Il pulsante e la pagina di prenotazione devono decidere con
                                           la stessa regola. `isOpen()` è quella che poi autorizza
                                           davvero il salvataggio; qui si guardavano invece i due
                                           interruttori di configurazione, che dicono se le
                                           prenotazioni *esistono* — non se sono aperte adesso. Su una
                                           data già iniziata il pulsante c'era e la pagina rispondeva
                                           «Le prenotazioni non sono aperte per questa data». */
                                        $prenotabile = $ticketing->isOpen($occurrence);
                                        $configurata = $occurrence->booking_enabled && $occurrence->effectiveVenue()?->ticketing_enabled;
                                        /* L'elenco tiene le date di oggi per tutta la giornata
                                           (`business_date >= oggi`), quindi una serata già finita
                                           resta in pagina fino a mezzanotte: lasciare la cella vuota
                                           farebbe sembrare mancante il pulsante invece che chiuso. */
                                        /* Su una data annullata o rinviata lo stato è già scritto
                                           accanto all'ora: un «le prenotazioni aprono il…» lì sotto
                                           annuncerebbe qualcosa che non succederà. */
                                        $chiusura = match (true) {
                                            $prenotabile, ! $configurata, $occurrence->status->isCalledOff() => null,
                                            $occurrence->status === \App\Enums\OccurrenceStatus::SoldOut => __('ticketing.card.sold_out'),
                                            $occurrence->booking_opens_at !== null && now()->lt($occurrence->booking_opens_at) => __('ticketing.card.opens_on', ['date' => $formatter->instantDate($occurrence->booking_opens_at)]),
                                            default => __('ticketing.card.closed'),
                                        };
                                    @endphp
                                    <div class="flex items-start empty:hidden sm:justify-end">
                                    @if ($booking = $activeBookings->get($occurrence->id))
                                        <x-button :href="route('tickets.show', $booking)" class="min-h-12">{{ __('ticketing.manage_booking') }}</x-button>
                                    @elseif ($prenotabile)
                                        <x-button :href="route('tickets.create', $occurrence)" data-content-metric="booking_clicks" class="min-h-12">{{ __('ticketing.reserve') }}</x-button>
                                    @elseif ($chiusura !== null)
                                        <p class="text-sm text-ink-muted sm:text-right">{{ $chiusura }}</p>
                                    @endif
                                    @if (! ($isPreview ?? false) && $occurrence->isAhead())
                                        <x-availability-alert :occurrence="$occurrence" :event="$event" />
                                        <x-opening-alert :occurrence="$occurrence" :event="$event" />
                                    @endif
                                    </div>
                                    {{-- Calendario e locandina solo per una data che si terrà
                                         e non è finita: annullata o rinviata, metterla in agenda
                                         o stamparla in vetrina sarebbe un appuntamento falso. --}}
                                    @if ($occurrence->isAhead())
                                    <div class="flex flex-wrap items-center gap-2 border-t border-line pt-3 sm:col-span-2">
                                        <a
                                            href="{{ route('events.calendar', ['slug' => $event->slug, 'occurrence' => $occurrence->url_number]) }}" data-content-metric="calendar_clicks"
                                            class="event-utility-action bg-surface-sunken px-3 py-2 font-display text-[0.594rem] leading-none font-extrabold tracking-[0.12em] text-ink uppercase border-2 border-line transition hover:border-accent"
                                        >
                                            {{ __('common.actions.add_to_calendar') }}
                                        </a>

                                        {{-- Google, Outlook e Yahoo. Prima c'era solo Google:
                                             chi ha un calendario Microsoft — cioe' quasi tutti
                                             gli uffici — poteva solo scaricare il file .ics e
                                             aprirlo a mano. --}}
                                        {{-- La locandina A4 col QR: chi organizza la stampa
                                             per la vetrina e chi passa davanti trova la scheda
                                             sempre aggiornata, invece di un orario stampato a
                                             mano che al primo cambio diventa falso. --}}
                                        <a
                                            href="{{ route('events.poster', ['slug' => $event->slug, 'occurrence' => $occurrence->url_number]) }}" data-content-metric="poster_clicks"
                                            class="event-utility-action bg-surface-sunken px-3 py-2 font-display text-[0.594rem] leading-none font-extrabold tracking-[0.12em] text-ink uppercase border-2 border-line transition hover:border-accent"
                                        >
                                            {{ __('common.actions.poster') }}
                                        </a>

                                        @foreach ($calendar->links($occurrence) as $servizio => $indirizzo)
                                            <a
                                                href="{{ $indirizzo }}" data-content-metric="calendar_clicks"
                                                rel="noopener noreferrer"
                                                target="_blank"
                                                class="event-utility-action bg-surface-sunken px-3 py-2 font-display text-[0.594rem] leading-none font-extrabold tracking-[0.12em] text-ink uppercase border-2 border-line transition hover:border-accent"
                                            >
                                                {{ __('common.actions.calendar_'.$servizio) }}
                                            </a>
                                        @endforeach
                                    </div>
                                    @endif
                                @endif
                            </div>
                            {{-- I passaggi solo verso una data che si terrà e non è finita:
                                 su una annullata il clic portava a un 404. --}}
                            @if ($occurrence->isAhead() && ! ($isPreview ?? false))
                                <x-carpool-actions :occurrence="$occurrence" />
                            @endif
                            </li>
                        @endforeach
                    </ul>

                    @if ($dates->count() > $shown->count())
                        <p class="text-sm text-ink-subtle">
                            {{ trans_choice('events.card.more_dates', $dates->count() - $shown->count(), ['count' => $dates->count() - $shown->count()]) }}
                        </p>
                    @endif
                </section>
            @endif

            {{-- Le raccolte si fanno con le date: stanno subito sotto «Quando»,
                 non in testa insieme a chi organizza. --}}
            @if (! ($isPreview ?? false) && $activeDates->isNotEmpty())
                <div class="event-detail-collections"><x-collection-add :occurrences="$activeDates" /></div>
            @endif

            @if (($selectedOccurrence ?? null) && ($occurrenceCount ?? $event->occurrences()->count()) > 1)
                <p class="event-detail-all-dates"><a class="underline text-accent" href="{{ route('events.show', $event) }}">{{ __('seo.all_dates') }}</a></p>
            @endif

            <x-event-description :event="$event" />

            {{-- La scheda tecnica dell'evento: apertura porte, durata, età
                 minima. Coppie etichetta/valore, e nessuna sezione se non ce
                 ne sono (§8.6). Viene prima del meteo e di «Prima di andare»:
                 descrive la serata, quelli servono per andarci. --}}
            <x-fact-table
                :facts="$event->facts"
                :heading="__('events.detail.facts')"
                heading-id="scheda-evento"
            />

            {{-- Le fasce di prezzo: lo stato è per fascia, non per data. È la
                 risposta a «tutto esaurito o ci sono ancora biglietti?» che
                 `OccurrenceStatus::SoldOut` da solo non sa dare.

                 Sulla pagina di una data che ha un listino suo, quello
                 dell'evento non vale: lo dice già «Prezzi di questa data» in
                 «Quando», e ripeterlo qui sotto contraddiceva il prezzo. --}}
            @unless ($selectedOccurrence?->ticketTiers->isNotEmpty())
                <x-ticket-tiers
                    :tiers="$tiers"
                    heading-id="fasce-evento"
                    :note="__('events.detail.tickets_note')"
                />
            @endunless

            {{-- Il meteo della data a cui si andrà: quella scelta se non è finita né
                 annullata, altrimenti la prima che si terrà. --}}
            @if ($weatherDate = ($selectedOccurrence?->isAhead() ? $selectedOccurrence : $activeDates->first()))
                <x-event-weather :occurrence="$weatherDate" />
            @endif
            {{-- Un contenitore solo per l'ordine sul telefono: il componente
                 scrive più blocchi sciolti, e senza un genitore comune non si
                 potevano tenere insieme dopo il meteo. --}}
            <div class="event-detail-editorial flex min-w-0 flex-col gap-6">
                <x-editorial-content :model="$event" :occurrence="$selectedOccurrence ?? null" />
            </div>

            @if ($lineups->isNotEmpty())
                <section aria-labelledby="lineup-evento" class="flex flex-col gap-3">
                    <h2 id="lineup-evento" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('events.detail.lineup') }}</h2>

                    <ul class="flex flex-col gap-2">
                        @foreach ($lineups->sortBy('sort_order') as $act)
                            <li class="flex flex-wrap items-center gap-2 text-sm">
                                <span class="font-semibold text-ink">
                                    @php $sitoArtista = \App\Support\SafeUrl::href($act->url); @endphp
                                    @if ($sitoArtista !== null)
                                        <a class="hover:underline" href="{{ $sitoArtista }}" rel="noopener noreferrer" target="_blank">{{ $act->name }}</a>
                                    @else
                                        {{ $act->name }}
                                    @endif
                                </span>

                                <x-badge tone="neutral" size="sm">{{ $act->role->label() }}</x-badge>

                                @if ($act->starts_at !== null)
                                    <span class="text-ink-subtle">{{ $formatter->time($act->starts_at) }}</span>
                                @endif
                            </li>
                        @endforeach
                    </ul>
                </section>
            @endif

            {{-- Le foto dell'evento: la collezione si caricava dal pannello
                 da sempre e nessuna pagina la mostrava. Stessa griglia della
                 galleria del locale, per lo stesso motivo. --}}
            @if ($galleria !== [])
                <section aria-labelledby="galleria-evento" class="flex flex-col gap-3">
                    <h2 id="galleria-evento" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('events.detail.gallery') }}</h2>

                    <ul class="m-0 grid list-none grid-cols-2 gap-2 p-0 sm:grid-cols-3">
                        @foreach ($galleria as $index => $immagine)
                            <li class="m-0">
                                <x-media-image
                                    :set="$immagine"
                                    :alt="__('events.detail.gallery_alt', ['title' => $event->title, 'number' => $index + 1])"
                                    width="800"
                                    height="600"
                                    sizes="(min-width: 1024px) 15rem, (min-width: 640px) 30vw, 45vw"
                                    class="aspect-[4/3] w-full object-cover"
                                />
                            </li>
                        @endforeach
                    </ul>
                </section>
            @endif

            @if ($event->tags->isNotEmpty())
                <section aria-labelledby="tag-evento" class="flex flex-col gap-3">
                    <h2 id="tag-evento" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('events.detail.tags') }}</h2>

                    <div class="flex flex-wrap gap-2">
                        @foreach ($event->tags as $tag)
                            <a
                                href="{{ route('events.tag', $tag) }}"
                                class="event-utility-action bg-surface px-3 py-1.5 text-sm font-semibold text-ink-muted border-2 border-line transition hover:text-ink hover:border-accent"
                            >
                                #{{ $tag->name }}
                            </a>
                        @endforeach
                    </div>
                </section>
            @endif

            @if (! ($isPreview ?? false) && config('community.enabled') && $activeDates->isNotEmpty())
                <x-poll-form :event="$event" :occurrences="$activeDates" />
            @endif

            {{-- «Chi ci va» riguarda una data precisa, quindi compare solo
                 sulla pagina di quella data: sulla scheda della serie non
                 saprebbe a quale appuntamento riferirsi. E solo se a quella
                 data si può ancora andare: passata o annullata, il server
                 rifiutava il «ci vado». --}}
            @if (! ($isPreview ?? false) && $selectedOccurrence?->isAhead() && config('community.enabled'))
                <x-attendance :occurrence="$selectedOccurrence" />
            @endif

            @if (! ($isPreview ?? false) && $selectedOccurrence?->isAhead())
                <x-presence-share :occurrence="$selectedOccurrence" />
            @endif

            {{-- I commenti stanno sotto i tag, dentro la colonna principale:
                 sono la coda della scheda, non una sezione a larghezza piena
                 come «altri eventi in questo locale». --}}
            @if (! ($isPreview ?? false))
                <x-event-comments
                    :event="$event"
                    :comments="$comments"
                    :page="$commentsPage"
                    :last-page="$commentsLastPage"
                    :total="$commentsTotal"
                    :thread="$commentThread"
                    :replies-page="$repliesPage"
                    :replies-last-page="$repliesLastPage"
                    :missing="$commentMissing ?? false"
                />
            @endif
        </article>

        {{-- **Su telefono la locandina viene prima del testo.**

             Su schermo largo sta nella colonna di destra, accanto al corpo
             della pagina. In una colonna sola invece finirebbe dopo date,
             descrizione, mappa e accessibilità — in fondo a uno scorrimento
             lungo, cioè dove non la vede nessuno. Ed è il pezzo che porta
             l'informazione che spesso da nessun'altra parte esiste: gli ospiti,
             l'orario esatto, il prezzo scritto dall'organizzatore.

             `order` e non un secondo blocco duplicato: il markup resta uno, e
             l'ordine di lettura per chi usa uno screen reader segue quello
             visivo perché a cambiare è la griglia, non il documento. --}}
        <aside class="flex min-w-0 flex-col gap-6 max-lg:order-first">
            @if ($poster !== null)
                <x-event-poster :event="$event" :set="$poster" />
            @endif

            @if ($video !== null)
                <x-video-embed :video="$video" :title="$event->title" />
            @endif


            <section class="flex flex-col gap-3 bg-canvas p-5 border-2 border-line" aria-labelledby="prezzo-evento">
                <h2 id="prezzo-evento" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('events.detail.price') }}</h2>

                <p class="text-card text-ink"><x-price-tag :event="$event" :occurrence="$selectedOccurrence ?? null" as="text" /></p>

                @if (filled($event->price_notes))
                    <p class="text-sm text-ink-muted">{{ $event->price_notes }}</p>
                @endif

                @if ($event->booking_required)
                    <p class="text-sm font-semibold text-ink-muted">{{ __('events.detail.booking_required') }}</p>
                @endif

                {{-- «vuoto invisibile»: questi due contenitori esistono sempre, ma
                     il loro contenuto è tutto condizionale. Senza biglietteria,
                     prenotazione, telefono e note restano due elementi alti
                     zero — e in una colonna con `gap`, un elemento alto zero
                     costa lo stesso una fessura. Sotto al prezzo se ne
                     sommavano due. --}}
                @if ($canAttend)
                <div class="vuoto-invisibile flex flex-col gap-2">
                    @if ($ticketUrl !== null)
                        <a
                            href="{{ $ticketUrl }}" data-content-metric="ticket_clicks"
                            rel="noopener noreferrer"
                            target="_blank"
                            class="ui-action bg-brand px-4 py-2 text-center text-sm font-semibold text-on-brand transition hover:bg-brand-strong"
                        >
                            {{ __('common.actions.buy_tickets') }}
                        </a>
                    @endif

                    @php $prenotazione = \App\Support\SafeUrl::href($event->booking_url); @endphp
                    @if ($prenotazione !== null)
                        <a
                            href="{{ $prenotazione }}" data-content-metric="booking_clicks"
                            rel="noopener noreferrer"
                            target="_blank"
                            class="ui-action bg-surface-sunken px-4 py-2 text-center text-sm font-semibold text-ink border-2 border-line transition hover:border-accent"
                        >
                            {{ __('common.actions.book') }}
                        </a>
                    @endif

                    @if (filled($event->booking_phone))
                        <a
                            href="tel:{{ $event->booking_phone }}"
                            class="bg-surface-sunken px-4 py-2 text-center text-sm font-semibold text-ink border-2 border-line transition hover:border-accent"
                        >
                            {{ __('common.actions.call') }} {{ $event->booking_phone }}
                        </a>
                    @endif
                </div>
                @endif

                <dl class="vuoto-invisibile flex flex-col gap-1 text-sm text-ink-muted">
                    @if (filled($event->age_restriction))
                        <div class="flex gap-2">
                            <dt class="sr-only">{{ __('events.detail.age') }}</dt>
                            <dd>{{ __('events.detail.age_restriction', ['value' => $event->age_restriction]) }}</dd>
                        </div>
                    @endif
                </dl>
            </section>

            @if ($venue === null && filled($custom['address'] ?? null))
                <x-event-location-map :event="$event" />
            @endif

            @if ($venue !== null && ($event->content_details['attendance_mode'] ?? null) !== 'online')
                <section class="flex flex-col gap-4 border-2 border-line bg-canvas p-5" aria-labelledby="luogo-evento">
                    <h2 id="luogo-evento" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">
                        {{ __('events.detail.where') }}
                    </h2>

                    <div class="flex flex-col gap-1.5">
                        <a
                            class="font-display text-[1.125rem] leading-tight font-extrabold tracking-[-0.02em] uppercase hover:text-accent"
                            href="{{ route('venues.show', $venue) }}"
                        >{{ $venue->name }}</a>

                        <p class="m-0 text-sm leading-relaxed font-semibold text-ink-muted">
                            {{ collect([$venue->type?->label(), $venue->zone ?: $venue->municipality])->filter()->implode(' '.__('common.separator').' ') }}
                        </p>
                    </div>

                    {{-- **La presentazione del locale, scritta dal locale.**
                         Chi legge la scheda di una serata sta anche decidendo
                         se gli piace il posto: due righe di chi lo gestisce
                         dicono più di un indirizzo. La scrive il referente in
                         `/gestione` e vale per tutti i suoi eventi — non si
                         ripete a ogni serata. --}}
                    @if (filled($venue->short_description))
                        <p class="m-0 text-[0.875rem] leading-[1.55] whitespace-pre-line text-ink-muted">{{ trim($venue->short_description) }}</p>
                    @endif

                    <p class="m-0 text-sm leading-[1.5] text-ink-muted">
                        {{ $venue->address }}@if (filled($venue->address_extra))<br>{{ $venue->address_extra }}@endif<br>
                        {{ $venue->postal_code }} {{ $venue->municipality }}
                    </p>

                    {{-- I contatti del locale: chi vuole chiedere un posto o
                         sapere se c'è ancora spazio scrive o telefona, e
                         cercarli altrove significa perderli. --}}
                    @if (filled($venue->phone) || filled($venue->email) || filled($venue->website))
                        <div class="venue-contact-list flex flex-col gap-1 text-base leading-relaxed font-semibold">
                            @if (filled($venue->phone))
                                <a class="flex min-h-12 items-center gap-3 hover:text-accent" href="tel:{{ preg_replace('/\s+/', '', $venue->phone) }}"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="size-5 shrink-0"><path d="M22 16.9v3a2 2 0 0 1-2.2 2A19.8 19.8 0 0 1 3.1 5.2 2 2 0 0 1 5.1 3h3l2 5-2 2a16 16 0 0 0 6 6l2-2z"/></svg><span class="min-w-0 [overflow-wrap:anywhere]">{{ $venue->phone }}</span></a>
                            @endif

                            @if (filled($venue->email))
                                <a class="flex min-h-12 items-center gap-3 hover:text-accent" href="mailto:{{ $venue->email }}"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="size-5 shrink-0"><rect x="3" y="5" width="18" height="14" rx="2"/><path d="m3 6 9 7 9-7"/></svg><span class="min-w-0 [overflow-wrap:anywhere]">{{ $venue->email }}</span></a>
                            @endif

                            @php $sitoLocale = \App\Support\SafeUrl::href($venue->website); @endphp
                            @if ($sitoLocale !== null)
                                <a class="flex min-h-12 items-center gap-3 hover:text-accent" href="{{ $sitoLocale }}" rel="noopener noreferrer" target="_blank"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="size-5 shrink-0"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3a18 18 0 0 1 0 18 18 18 0 0 1 0-18"/></svg><span class="min-w-0 [overflow-wrap:anywhere]">{{ __('venues.detail.website') }}</span></a>
                            @endif
                        </div>
                    @endif

                    <x-venue-map :venue="$venue" />
                </section>

                {{-- «Come arrivare» e accessibilità stanno sul locale, non
                     sull'evento: cambiano col luogo e non con la serata. Qui
                     si mostrano perché è dove servono — mentre si decide se
                     andarci. --}}
                <x-transit-guide
                    :transit="$venue->transit"
                    heading-id="come-arrivare-evento"
                    class="bg-canvas p-5 border-2 border-line"
                />

                <x-fact-table
                    :facts="$venue->info"
                    :heading="__('venues.detail.info')"
                    heading-id="info-locale-evento"
                    class="bg-canvas p-5 border-2 border-line"
                />
            @endif

            <x-external-links :links="$event->external_links" />

            @unless ($isPreview ?? false)
            <section class="flex flex-col gap-3" aria-labelledby="condividi-evento">
                <h2 id="condividi-evento" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('common.actions.share') }}</h2>

                <x-share-links :links="$shareLinks" :url="$shareUrl" :title="$event->title" />

                <a
                    href="{{ route('events.report', ['slug' => $event->slug]) }}"
                    class="self-start text-sm font-semibold text-ink-muted underline hover:text-ink"
                >
                    {{ __('common.actions.report') }}
                </a>
            </section>
            @endunless

            {{-- Un locale pubblico che nessuno gestisce: chi lo gestisce lo
                 scopre spesso da qui, guardando una serata a casa sua. È un
                 invito, non un'informazione sulla serata: viene dopo
                 «Condividi», in fondo alla colonna. --}}
            @if ($venue !== null && ! ($isPreview ?? false))
                <x-claim-card :venue="$venue" :compact="true" class="event-detail-claim" />
            @endif
        </aside>
    </div>

    {{-- Le due sezioni in fondo si incolonnano con il corpo, non con il bordo
         dello schermo. La scheda di un evento è un documento e ha un asse
         verticale solo: il titolo, la descrizione e «altri eventi» devono
         partire tutti dalla stessa riga verticale. La home fa il contrario, e
         ha ragione — lì le sezioni sono un tabellone e vanno a filo — ma è
         un'altra pagina, con un'altra natura.

         Il caso è nato rendendo questa scheda a tutta larghezza: prima
         ereditava il rientro dal contenitore del layout e la questione non si
         poneva. --}}
    @if ($atVenue->isNotEmpty() && $venue !== null)
        <section class="mx-auto mt-section w-full max-w-content px-gutter" aria-labelledby="sezione-stesso-locale">
            <x-section-heading
                id="sezione-stesso-locale"
                :title="__('events.sections.same_venue')"
                tone="neutral"
                :href="route('venues.show', $venue)"
            />

            <x-event-grid :occurrences="$atVenue" :show-venue="true" :balanced="true" />
        </section>
    @endif

    @if ($related->isNotEmpty())
        <section class="mx-auto mt-section w-full max-w-content px-gutter" aria-labelledby="sezione-simili">
            <x-section-heading
                id="sezione-simili"
                :title="__('events.sections.similar')"
                tone="neutral"
                :href="$event->category !== null ? route('events.category', $event->category) : route('events.index')"
            />

            <x-event-grid :occurrences="$related" :balanced="true" />
        </section>
    @endif
</x-layouts.app>
