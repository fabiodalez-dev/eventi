{{--
    La scheda di un locale (§11.9): chi è, dove sta, quando è aperto, che cosa
    ci succede adesso e che cosa ci è successo.

    L'archivio degli eventi passati ha una paginazione propria (`?archivio=2`):
    è la parte che rende la pagina interessante per un motore di ricerca e non
    deve rubare il posto ai prossimi appuntamenti.
--}}
@php
    $formatter = app(\App\Support\DateFormatter::class);
    $logo = \App\Support\Media\ImageSet::forCollection($venue, 'logo');
    $cover = \App\Support\Media\ImageSet::forCollection($venue, 'cover')?->withSizes('(min-width: 1280px) 1200px, 100vw');
    $socials = is_array($venue->socials) ? $venue->socials : [];
    $accessibility = $venue->accessibility;
    $hours = is_array($venue->opening_hours) ? $venue->opening_hours : [];
    $days = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'];
    $avviso = $venue->currentNotice();
    $gallery = $venue->getMedia('gallery')->map(fn ($media) => \App\Support\Media\ImageSet::fromMedia($media))->all();
@endphp

<x-layouts.app :meta="app(\App\Services\Seo\EditorialContent::class)->meta($venue, $meta)" :preload="$cover">
    <x-content-analytics :subject="$venue" type="venue" />
    <x-slot:head>
        <x-json-ld :data="$structuredData" />

        {{-- **Senza questo la mappa non si accende.**

             Il riquadro MapLibre è nel markup — `x-venue-map` lo disegna — ma
             chi lo anima è `map.js`, e qui non c'era: restava un rettangolo
             vuoto con la sua frase, senza un errore in console e senza niente
             che dicesse cosa mancava. È il modo peggiore di rompersi, perché
             sembra un problema di dati o di rete.

             Lo stesso `@vite` sta in home, nella mappa, nella lista eventi e
             nella scheda evento. Questa pagina era l'unica ad averne bisogno e
             a non averlo.

             Il foglio di stile di MapLibre — quello che mette al loro posto
             i comandi (+, −, schermo intero) — non si dichiara più qui: lo
             chiede `map.js` insieme alla libreria, quando la mappa sta per
             entrare nello schermo. Nel `<head>` bloccava il primo disegno
             della pagina per una mappa che sta più in basso. --}}
        @vite('resources/js/map.js')
    </x-slot:head>

    <nav aria-label="{{ __('ui.breadcrumb') }}" class="text-sm text-ink-subtle">
        <a class="hover:text-ink" href="{{ route('venues.index') }}">{{ __('venues.title') }}</a>
    </nav>

    @if ($cover !== null)
        <x-media-image
            :set="$cover"
            :alt="__('venues.card.cover_alt', ['venue' => $venue->name])"
            width="1600"
            height="900"
            :sizes="$cover->sizes"
            :eager="true"
            class="mt-4 aspect-[16/9] w-full object-cover "
        />
    @endif

    <header data-venue-header class="mt-6 grid grid-cols-[64px_minmax(0,1fr)] items-start gap-x-4 gap-y-4 sm:grid-cols-[80px_minmax(0,1fr)] lg:grid-cols-[80px_minmax(0,1fr)_auto]">
        <span class="flex size-16 items-center justify-center overflow-hidden border-2 border-line bg-canvas text-lg font-bold text-on-brand-soft sm:size-20 [&>picture]:block [&>picture]:size-full">
            @if ($logo !== null)
                <x-media-image
                    :set="$logo"
                    :alt="__('venues.card.logo_alt', ['venue' => $venue->name])"
                    width="128"
                    height="128"
                    sizes="(min-width: 640px) 80px, 64px"
                    :color="true"
                    :show-placeholder="false"
                    class="size-full object-contain p-1"
                />
            @else
                <span aria-hidden="true">{{ \Illuminate\Support\Str::of($venue->name)->squish()->explode(' ')->take(2)->map(fn (string $word): string => \Illuminate\Support\Str::upper(mb_substr($word, 0, 1)))->implode('') }}</span>
            @endif
        </span>

        <div class="flex min-w-0 flex-1 flex-col gap-2">
            <h1 class="m-0 break-words font-display text-2xl font-extrabold leading-tight tracking-tight text-ink sm:text-3xl lg:text-4xl">{{ $venue->name }}</h1>

            <p class="flex flex-wrap items-center gap-2 text-sm text-ink-muted">
                <span>{{ $venue->type->label() }}</span>
                <span aria-hidden="true">{{ __('common.separator') }}</span>
                <span>{{ $venue->municipality }}</span>
                @if (filled($venue->zone))
                    <span aria-hidden="true">{{ __('common.separator') }}</span>
                    <a class="hover:text-ink hover:underline" href="{{ route('events.index', ['zone' => $venue->zone]) }}">{{ $venue->zone }}</a>
                @endif
            </p>
        </div>

        <div class="col-span-2 flex flex-wrap gap-2 lg:col-start-2 lg:row-start-2">
            <x-open-now :venue="$venue" />
            @if ($venue->is_verified)
                <x-badge tone="brand">{{ __('venues.badge.verified') }}</x-badge>
            @endif

            @if ($venue->is_nonprofit)
                <x-badge tone="free">{{ __('venues.badge.nonprofit') }}</x-badge>
            @endif

            @if ($venue->requires_membership)
                <x-badge tone="muted">{{ __('venues.badge.membership') }}</x-badge>
            @endif

            @if ($accessibility->has(\App\Enums\AccessibilityFeature::StepFreeEntrance))
                <x-badge tone="neutral">{{ __('venues.badge.accessible') }}</x-badge>
            @endif
        </div>

        <div class="col-span-2 flex items-start [&>a]:inline-flex [&>a]:min-h-12 [&>a]:items-center [&_button]:min-h-12 lg:col-span-1 lg:col-start-3 lg:row-start-1 lg:row-span-2">
            <x-follow-button :type="\App\Enums\FollowableType::Venue" :id="$venue->getKey()" class="ui-action" />
                <x-follow-preferences :venue="$venue" />
        </div>
    </header>

    @auth
        @php $nascosto = in_array((int) $venue->getKey(), app(\App\Services\Account\ContentPreferences::class)->hiddenVenues(auth()->user()), true); @endphp
        <div class="mt-4 flex flex-wrap items-center gap-3 text-sm">
            @if ($nascosto)<p class="m-0 text-ink-muted">{{ __('account.hidden_venues.hidden_notice') }}</p>@endif
            <form method="POST" action="{{ $nascosto ? route('account.hidden-venues.destroy', $venue->getKey()) : route('account.hidden-venues.store', $venue->getKey()) }}" @unless($nascosto) data-confirm="{{ __('account.hidden_venues.hidden') }}" @endunless>
                @csrf @if ($nascosto) @method('DELETE') @endif
                <button type="submit" class="ui-action inline-flex min-h-12 items-center font-semibold underline">{{ $nascosto ? __('account.hidden_venues.show') : __('account.hidden_venues.hide') }}</button>
            </form>
        </div>
    @endauth

    <x-claim-card :venue="$venue" class="mt-6" />

    @if ($avviso !== null)
        <aside role="note" aria-label="{{ $avviso->kind->label() }}" class="mt-5 border-2 border-accent bg-canvas p-4">
            <p class="m-0 text-xs font-bold uppercase tracking-wide text-accent">{{ $avviso->kind->label() }}@if ($avviso->until) · {{ __('venues.detail.notice_until', ['date' => $formatter->day($avviso->until)]) }}@endif</p>
            <p class="m-0 mt-1 whitespace-pre-line text-sm text-ink">{{ $avviso->body }}</p>
        </aside>
    @endif

    <div class="mt-8 grid grid-cols-[minmax(0,1fr)] gap-8 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
        <div class="flex min-w-0 flex-col gap-8">
            <x-editorial-content :model="$venue" />
            @if (filled($venue->description))
                <section aria-labelledby="descrizione-locale" class="flex flex-col gap-3">
                    <h2 id="descrizione-locale" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('venues.detail.about') }}</h2>

                    <div class="flex flex-col gap-3 text-ink-muted">
                        <x-description-content :text="$venue->description" />
                    </div>
                </section>
            @endif

            {{-- La galleria del locale: fino a trenta foto che si potevano
                 caricare da sempre e che nessuna pagina mostrava. Una griglia
                 e non un carosello, perche' un carosello nasconde tutto tranne
                 una foto e chiede un gesto per ognuna delle altre: qui le
                 fotografie sono il contorno della scheda, non il suo centro.
                 A 390 px restano due colonne — una sola farebbe scorrere la
                 pagina per mezzo minuto prima di arrivare alle date. --}}
            @if ($gallery !== [])
                <section aria-labelledby="galleria-locale" class="flex flex-col gap-3">
                    <h2 id="galleria-locale" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('venues.detail.gallery') }}</h2>

                    <ul class="m-0 grid list-none grid-cols-2 gap-2 p-0 sm:grid-cols-3">
                        @foreach ($gallery as $index => $immagine)
                            <li class="m-0">
                                <x-media-image
                                    :set="$immagine"
                                    :alt="__('venues.detail.gallery_alt', ['venue' => $venue->name, 'number' => $index + 1])"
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

            @if ($occurrences->isNotEmpty())
                <section aria-labelledby="prossimi-locale">
                    <x-section-heading
                        id="prossimi-locale"
                        :title="__('venues.detail.upcoming_events')"
                        tone="brand"
                        :href="route('events.index', ['venue' => $venue->slug])"
                    />

                    {{-- Senza `eager`: questa griglia sta a più di una
                         schermata dall'inizio (circa 1500 px su telefono, 1650
                         su scrivania), e l'immagine da non far aspettare qui è
                         la copertina in cima. L'attributo c'era, ma la griglia
                         non lo dichiarava e non faceva niente. --}}
                    <x-event-grid :occurrences="$occurrences->take(8)" :show-venue="false" />
                </section>
            @else
                <x-empty-state :title="__('events.empty.venue_title')" :description="__('events.empty.venue_body')">
                    <a
                        href="{{ route('events.index') }}"
                        class="ui-action bg-brand px-4 py-2.5 font-display text-[0.688rem] leading-none font-extrabold tracking-[0.14em] text-on-brand uppercase transition hover:bg-brand-strong"
                    >
                        {{ __('events.redirects.to_all') }}
                    </a>
                </x-empty-state>
            @endif

            @if ($archive->total() > 0)
                <section aria-labelledby="archivio-locale">
                    <x-section-heading id="archivio-locale" :title="__('venues.detail.past_events')" tone="neutral" />

                    <ul class="flex flex-col gap-2">
                        @foreach ($archive as $occurrence)
                            <li class="flex flex-wrap items-baseline justify-between gap-3 bg-canvas px-4 py-3 border-2 border-line">
                                <a class="font-semibold text-ink hover:underline" href="{{ \App\Support\EventUrl::occurrence($occurrence) }}">
                                    {{ $occurrence->event->title }}
                                </a>

                                <time datetime="{{ $formatter->isoDay($occurrence->business_date) }}" class="text-sm text-ink-subtle">
                                    {{ $formatter->weekdayDate($occurrence->business_date) }}
                                </time>
                            </li>
                        @endforeach
                    </ul>

                    <x-pagination :paginator="$archive" />
                </section>
            @endif
            <x-public-contact :target="$venue" />
            <x-catalog-reviews :subject="$venue" :reviews="$reviews" />
        </div>

        <aside class="flex min-w-0 flex-col gap-6">
            <section class="flex flex-col gap-3 bg-canvas p-5 border-2 border-line" aria-labelledby="dove-locale">
                <h2 id="dove-locale" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('venues.detail.address') }}</h2>

                <p class="text-sm text-ink-muted">
                    {{ $venue->address }}@if (filled($venue->address_extra)), {{ $venue->address_extra }}@endif<br>
                    {{ $venue->postal_code }} {{ $venue->municipality }} ({{ $venue->province_code }})
                </p>

                <x-venue-map :venue="$venue" />
            </section>

            @if ($hours !== [])
                <section class="flex flex-col gap-3 bg-canvas p-5 border-2 border-line" aria-labelledby="orari-locale">
                    <h2 id="orari-locale" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('venues.detail.opening_hours') }}</h2>

                    <dl class="flex flex-col gap-1 text-sm">
                        @foreach ($days as $day)
                            <div class="flex justify-between gap-3">
                                <dt class="text-ink-muted">{{ __('dates.weekdays.'.$day) }}</dt>
                                <dd class="text-ink">
                                    @php $slots = is_array($hours[$day] ?? null) ? $hours[$day] : []; @endphp

                                    @if ($slots === [])
                                        {{ __('venues.detail.closed') }}
                                    @else
                                        {{ collect($slots)->map(fn (array $slot): string => ($slot['open'] ?? '').'–'.($slot['close'] ?? ''))->implode(', ') }}
                                    @endif
                                </dd>
                            </div>
                        @endforeach
                    </dl>
                </section>
            @endif

            @php $closures = \App\Support\VenueClosures::upcoming(is_array($venue->closures) ? $venue->closures : null, $venue->city?->timezone ?? config('app.timezone')); @endphp
            @if ($closures !== [])
                {{-- Le chiusure finite spariscono anche da una pagina in cache: le nasconde il browser (`open-now.js`). --}}
                <section class="flex flex-col gap-3 bg-canvas p-5 border-2 border-line" aria-labelledby="chiusure-locale" data-venue-closures data-timezone="{{ $venue->city?->timezone ?? config('app.timezone') }}">
                    <h2 id="chiusure-locale" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('venues.detail.closures') }}</h2>
                    <ul class="flex flex-col gap-1 text-sm">
                        @foreach ($closures as $closure)
                            <li data-closure-ends="{{ $closure['to'] }}">
                                {{ $closure['from'] === $closure['to']
                                    ? __('venues.detail.closure_day', ['day' => \Carbon\CarbonImmutable::parse($closure['from'])->locale('it')->isoFormat('D MMMM YYYY')])
                                    : __('venues.detail.closure_range', ['from' => \Carbon\CarbonImmutable::parse($closure['from'])->locale('it')->isoFormat('D MMMM'), 'to' => \Carbon\CarbonImmutable::parse($closure['to'])->locale('it')->isoFormat('D MMMM YYYY')]) }}@if ($closure['note']) · {{ $closure['note'] }}@endif
                            </li>
                        @endforeach
                    </ul>
                </section>
            @endif

            {{-- «Come arrivare»: sta sul locale perché cambia col luogo e non
                 con la serata, ed è la domanda che si fa dopo aver deciso di
                 andarci. --}}
            <x-transit-guide :transit="$venue->transit" class="bg-canvas p-5 border-2 border-line" />

            <x-accessibility-list :accessibility="$accessibility" class="bg-canvas p-5 border-2 border-line" />

            <x-fact-table
                :facts="$venue->info"
                :heading="__('venues.detail.info')"
                heading-id="info-locale"
                class="bg-canvas p-5 border-2 border-line"
            />

            @if (filled($venue->phone) || filled($venue->email) || filled($venue->website) || $socials !== [])
                <section class="flex flex-col gap-2 bg-canvas p-5 border-2 border-line" aria-labelledby="contatti-locale">
                    <h2 id="contatti-locale" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('venues.detail.contacts') }}</h2>

                    @if (filled($venue->phone))
                        <a class="text-sm text-brand hover:underline" href="tel:{{ $venue->phone }}">{{ $venue->phone }}</a>
                    @endif

                    @if (filled($venue->email))
                        <a class="text-sm text-brand hover:underline" href="mailto:{{ $venue->email }}">{{ $venue->email }}</a>
                    @endif

                    @php $sitoLocale = \App\Support\SafeUrl::href($venue->website); @endphp
                    @if ($sitoLocale !== null)
                        <a class="text-sm text-brand hover:underline" href="{{ $sitoLocale }}" rel="noopener noreferrer" target="_blank">
                            {{ __('common.actions.website') }}
                        </a>
                    @endif

                    @foreach ($socials as $network => $url)
                        @if (is_string($url) && filled($url))
                            <a class="text-sm text-brand hover:underline" href="{{ $url }}" rel="noopener noreferrer" target="_blank">
                                {{ \Illuminate\Support\Str::title((string) $network) }}
                            </a>
                        @endif
                    @endforeach
                </section>
            @endif

            @if ($venue->requires_membership && filled($venue->membership_notes))
                <section class="flex flex-col gap-2 bg-canvas p-5 border-2 border-line" aria-labelledby="tessera-locale">
                    <h2 id="tessera-locale" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('venues.detail.membership') }}</h2>
                    <div class="text-sm text-ink-muted"><x-description-content :text="$venue->membership_notes" /></div>
                </section>
            @endif

            {{-- Il calendario di questo locale, da sottoscrivere: è la forma
                 più utile del feed di §11.10, e quella per cui un locale ha
                 interesse a tenere aggiornate le proprie date. --}}
            <x-feed-links :filters="$feedFilters" :public-url="route('venues.calendar', $venue->slug)" :programme-url="route('venues.programme', $venue->slug)" />

            <section class="flex flex-col gap-3" aria-labelledby="condividi-locale">
                <h2 id="condividi-locale" class="font-display text-[clamp(1.25rem,1.8vw,1.75rem)] leading-none font-extrabold tracking-[-0.03em] uppercase">{{ __('common.actions.share') }}</h2>

                <x-share-links :url="route('venues.show', $venue)" :title="$venue->name" :links="$shareLinks" />

                <a
                    href="{{ route('venues.report', ['slug' => $venue->slug]) }}"
                    class="self-start text-sm font-semibold text-ink-muted underline hover:text-ink"
                >
                    {{ __('common.actions.report') }}
                </a>
            </section>
        </aside>
    </div>
</x-layouts.app>
