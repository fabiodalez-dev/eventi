@props([
    'paginator',
    /* "Da 1 a 24 di 143 risultati" sotto ai controlli */
    'summary' => false,
    'label' => null,
])

@php
    /* Nessuna pagina, nessun contenitore: la barra semplicemente non esiste. */
    $hasPages = $paginator->hasPages();

    $isNumbered = $paginator instanceof \Illuminate\Pagination\LengthAwarePaginator;

    /* `elements()` del paginatore è protetto: la finestra di numeri si compone
       dalla stessa `UrlWindow` che usa Laravel per le proprie viste. */
    $elements = [];

    if ($isNumbered) {
        $window = \Illuminate\Pagination\UrlWindow::make($paginator->onEachSide(1));

        $elements = array_filter([
            $window['first'],
            is_array($window['slider']) ? __('common.ellipsis') : null,
            $window['slider'],
            is_array($window['last']) ? __('common.ellipsis') : null,
            $window['last'],
        ]);
    }

    $link = 'inline-flex min-w-10 items-center justify-center border border-line bg-surface px-3.5 py-2 text-sm font-semibold text-ink transition hover:border-line-strong hover:bg-surface-sunken';
    $disabled = 'inline-flex min-w-10 items-center justify-center border border-line px-3.5 py-2 text-sm font-semibold text-ink-subtle';
    $current = 'inline-flex min-w-10 items-center justify-center bg-brand px-3.5 py-2 text-sm font-semibold text-on-brand';
@endphp

@if ($hasPages)
    <nav {{ $attributes->class(['mt-8']) }} role="navigation" aria-label="{{ $label ?? __('ui.pagination.label') }}">
        {{-- Da telefono una riga sola: frecce e «Pagina X di Y»; i numeri
             e le etichette delle frecce tornano da 640 px in su. --}}
        <div class="flex items-center justify-center gap-2 sm:flex-wrap">
            @if ($paginator->previousPageUrl())
                <a href="{{ $paginator->previousPageUrl() }}" rel="prev" class="{{ $link }} shrink-0 gap-1.5">
                    <x-lucide name="arrow-left" class="size-3.5" /><span class="max-sm:sr-only">{{ __('ui.pagination.previous') }}</span>
                </a>
            @else
                <span class="{{ $disabled }} shrink-0 gap-1.5" aria-disabled="true">
                    <x-lucide name="arrow-left" class="size-3.5" /><span class="max-sm:sr-only">{{ __('ui.pagination.previous') }}</span>
                </span>
            @endif

            @if ($isNumbered)
                <span class="px-1 text-sm font-semibold whitespace-nowrap text-ink sm:hidden">{{ __('ui.pagination.page_of', ['page' => $paginator->currentPage(), 'last' => $paginator->lastPage()]) }}</span>
            @endif

            @foreach ($elements as $element)
                @if (is_string($element))
                    <span class="px-1 text-ink-subtle max-sm:hidden" aria-hidden="true">{{ $element }}</span>
                @endif

                @if (is_array($element))
                    @foreach ($element as $page => $url)
                        @if ($page == $paginator->currentPage())
                            {{-- Uno `span` non ha un ruolo che possa portare un
                                 `aria-label`: la frase per chi ascolta sta nel
                                 testo, e il numero nudo resta a chi guarda. --}}
                            <span class="{{ $current }} max-sm:hidden" aria-current="page">
                                <span class="sr-only">{{ __('ui.pagination.current_page', ['page' => $page]) }}</span>
                                <span aria-hidden="true">{{ $page }}</span>
                            </span>
                        @else
                            <a href="{{ $url }}" class="{{ $link }} max-sm:hidden" aria-label="{{ __('ui.pagination.go_to_page', ['page' => $page]) }}">
                                {{ $page }}
                            </a>
                        @endif
                    @endforeach
                @endif
            @endforeach

            @if ($paginator->nextPageUrl())
                <a href="{{ $paginator->nextPageUrl() }}" rel="next" class="{{ $link }} shrink-0 gap-1.5">
                    <span class="max-sm:sr-only">{{ __('ui.pagination.next') }}</span><x-lucide name="arrow-right" class="size-3.5" />
                </a>
            @else
                <span class="{{ $disabled }} shrink-0 gap-1.5" aria-disabled="true">
                    <span class="max-sm:sr-only">{{ __('ui.pagination.next') }}</span><x-lucide name="arrow-right" class="size-3.5" />
                </span>
            @endif
        </div>

        @if ($summary && $isNumbered)
            <p class="mt-3 text-center text-sm text-ink-subtle">
                {{ __('ui.pagination.showing', [
                    'first' => $paginator->firstItem(),
                    'last' => $paginator->lastItem(),
                    'total' => $paginator->total(),
                ]) }}
            </p>
        @endif
    </nav>
@endif
