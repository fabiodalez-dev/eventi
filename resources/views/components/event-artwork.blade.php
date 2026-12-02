{{--
    La locandina di un evento, a colori, nella cornice comune.

    `eager` toglie il rinvio; `priority` decide se passa davanti alle altre
    immagini (`null`: come `eager`); `placeholder` se dietro si vede il
    segnaposto sfocato (`null`: come `eager`, cioè solo nelle aperture di
    pagina). Le card degli elenchi chiedono `eager` senza le altre due: la
    locandina parte subito, ma la card resta identica a prima.
--}}
@props(['event', 'eager' => false, 'priority' => null, 'placeholder' => null, 'sizes' => '(min-width: 1024px) 33vw, (min-width: 640px) 50vw, 100vw'])
@php($artwork = \App\Support\Poster::imageSet($event))
<div {{ $attributes->class('event-poster-frame') }}>
    @if ($artwork !== null)
        <x-media-image :set="$artwork" :alt="__('events.card.poster_alt', ['title' => $event->title])" width="600" height="800" :sizes="$sizes" :eager="$eager" :priority="$priority" :color="true" data-poster-reveal class="poster-reveal" :show-placeholder="$placeholder ?? $eager" />
    @else
        <span data-event-hero-placeholder class="flex size-full items-center justify-center p-4 text-center text-sm text-ink-muted">{{ __('events.card.poster_missing') }}</span>
    @endif
</div>
