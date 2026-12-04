{{--
    La griglia di card usata da homepage, liste, scheda evento e scheda locale.

    Il contesto temporale non lo decide questo componente: lo riceve da chi
    disegna la sezione, che sa da quale finestra di `EventOccurrenceQuery`
    arrivano le occorrenze (§8, D23).

    **Perché il divisore sta sui bordi delle card e non sotto la griglia**
    (D46). Il riferimento ottiene le righe da due pixel dando alla griglia il
    colore del divisore e alle card quello della pagina: lo spazio fra l'una e
    l'altra è il fondo che traspare. Funziona finché l'ultima riga è piena —
    ma `auto-fill` tiene in piedi le colonne anche quando le card finiscono, e
    lì quel fondo non è più una riga sottile: è un rettangolo grigio grande
    quanto tre card mancanti. Con una sezione di una sola data, che è il caso
    normale in un giorno feriale, mezza pagina diventa grigia.

    Quindi il divisore lo disegnano le card, sul bordo destro e su quello
    inferiore. Nessun raddoppio, perché ogni card ne disegna due soli; le celle
    vuote restano fondo pagina; e l'elenco resta il tabellone continuo che
    deve essere, senza angoli arrotondati e senza ombre.

    **Perché il numero di voci non cambia più il formato.** Prima, fino a tre
    occorrenze, la sezione passava a un formato orizzontale. Nel riferimento
    una griglia con due card è una griglia con due card: le colonne si
    riempiono da sinistra e il resto della riga resta fondo. Un elenco che
    cambia forma a seconda di quanto è lungo costringe chi guarda a rileggerlo
    ogni volta.

    **Le tre viste del telefono.** Sotto i 640 px chi guarda sceglie fra card a
    tutta riga, griglia a due colonne e riga compatta (`<x-card-layout-toggle>`,
    stampato qui una volta per pagina; `toggle` lo spegne). Il CSS delle viste
    sta in `resources/css/pages/home.css` e si aggancia a `.event-grid` e a
    `[data-card-list]`, per gli elenchi che non passano da qui.
--}}
@props([
    'occurrences',
    'context' => 'upcoming',
    'showVenue' => true,
    'level' => 'h3',
    'showPoster' => true,
    /* La numerazione progressiva delle card. Si spegne dove le card non sono
       un elenco ordinato — i risultati di una ricerca, per esempio, dove il
       numero suggerirebbe una classifica che non c'è. */
    'numbered' => true,
    /* Da quale numero parte questa griglia: le liste paginate continuano il
       conteggio invece di ricominciare da «01» a ogni pagina. */
    'offset' => 0,
    /* Related-event groups use 1 / 2 / 4 columns, never an orphaned 3 + 1. */
    'balanced' => false,
    /* Il selettore della vista sul telefono, una volta per pagina. Le griglie
       `balanced` (eventi correlati) non lo stampano: sono un complemento della
       scheda, non un elenco da sfogliare. */
    'toggle' => true,
    /* Quante card, dalla prima, scaricano la locandina senza rinvio (`true`
       vale una: la prima). Lo dichiara la pagina, e solo se la griglia sta in
       cima: l'HTML è lo stesso per telefono e scrivania — e, con la cache di
       pagina, per tutti i visitatori — quindi il numero non può dipendere da
       chi guarda.

       **Una, non una riga intera.** Sul telefono le card sono in colonna e
       sopra la piega ce n'è una sola: togliere il rinvio anche alle tre
       successive le mette a contendere la banda proprio a quella. Misurato con
       Lighthouse (profilo mobile) sull'elenco eventi: con quattro card senza
       rinvio l'LCP è salito da 5,9 a 7,2 secondi, con una sola è sceso. Su
       schermo largo le altre card della prima riga restano `lazy`, ma sono
       già nello schermo e partono al primo calcolo dell'impaginazione.

       Su una griglia in fondo alla pagina (scheda locale, eventi correlati,
       sezioni della home) resta spento: lì toglierebbe banda all'immagine di
       apertura per locandine che nessuno sta guardando. */
    'eager' => false,
    /* La prima card passa davanti alle altre immagini (`fetchpriority`).
       Una sola per pagina: è la locandina più grande sopra la piega. */
    'priority' => false,
])

@php
    $senzaRinvio = $eager === true ? 1 : max(0, (int) $eager);
@endphp

@if ($toggle && ! $balanced)
    <x-card-layout-toggle class="mb-3" />
@endif

<div {{ $attributes->class([
    'event-grid grid gap-4 md:gap-6',
    'grid-cols-1 sm:grid-cols-2 xl:grid-cols-4' => $balanced,
    '[grid-template-columns:repeat(auto-fill,minmax(min(298px,100%),1fr))]' => ! $balanced,
]) }}>
    @foreach ($occurrences as $occurrence)
        <x-event-card
            :occurrence="$occurrence"
            :context="$context"
            :show-venue="$showVenue"
            :level="$level"
            :show-poster="$showPoster"
            :index="$numbered ? $offset + $loop->iteration : null"
            :eager="$loop->index < $senzaRinvio"
            :priority="$priority && $loop->first"
            class="border-r-2 border-b-2 border-line"
        />
    @endforeach
</div>
