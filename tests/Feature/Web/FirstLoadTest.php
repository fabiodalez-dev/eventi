<?php

declare(strict_types=1);

use App\Models\User;
use App\Models\Venue;
use App\Support\Fonts;
use Carbon\Carbon;
use Illuminate\Support\Facades\File;
use Illuminate\Testing\TestResponse;

/**
 * Il primo caricamento da telefono: cosa parte subito e cosa aspetta.
 *
 * Quattro cose pesavano sulla prima schermata senza che un test le guardasse:
 * GSAP fra i moduli che ogni pagina scarica prima di dirsi pronta, il foglio
 * di stile della mappa nel `<head>` di pagine in cui la mappa sta in fondo, la
 * prima locandina di un elenco rinviata come l'ultima, e il carattere dei
 * titoli scoperto solo dopo aver letto il CSS. Ognuna si rompe con una riga —
 * un `import` in cima a un file, un `@vite` copiato da un'altra vista — e
 * nessuna si vede a occhio: la pagina funziona lo stesso, solo più tardi.
 */
afterEach(function (): void {
    Carbon::setTestNow();
});

/**
 * @return array<string, array{file: string, imports?: list<string>, dynamicImports?: list<string>, isEntry?: bool}>
 */
function buildManifest(): array
{
    /** @var array<string, array{file: string, imports?: list<string>, dynamicImports?: list<string>, isEntry?: bool}> $manifest */
    $manifest = json_decode((string) file_get_contents(public_path('build/manifest.json')), true, flags: JSON_THROW_ON_ERROR);

    return $manifest;
}

/**
 * I file che il browser scarica **prima** di eseguire un ingresso: lui e tutto
 * ciò che importa in modo statico, a catena. Sono le righe `modulepreload`
 * che `@vite` stampa nel `<head>`.
 *
 * @param  array<string, array{file: string, imports?: list<string>, dynamicImports?: list<string>}>  $manifest
 * @return array<string, string> chiave del manifest => file
 */
function staticClosure(array $manifest, string $entry): array
{
    $seen = [];
    $queue = [$entry];

    while ($queue !== []) {
        $key = array_shift($queue);

        if (isset($seen[$key]) || ! isset($manifest[$key])) {
            continue;
        }

        $seen[$key] = $manifest[$key]['file'];
        array_push($queue, ...($manifest[$key]['imports'] ?? []));
    }

    return $seen;
}

/**
 * Tutto ciò che un ingresso può arrivare a scaricare, import dinamici compresi.
 *
 * @param  array<string, array{file: string, imports?: list<string>, dynamicImports?: list<string>}>  $manifest
 * @return array<string, string>
 */
function reachableChunks(array $manifest, string $entry): array
{
    $seen = [];
    $queue = [$entry];

    while ($queue !== []) {
        $key = array_shift($queue);

        if (isset($seen[$key]) || ! isset($manifest[$key])) {
            continue;
        }

        $seen[$key] = $manifest[$key]['file'];
        array_push($queue, ...($manifest[$key]['imports'] ?? []), ...($manifest[$key]['dynamicImports'] ?? []));
    }

    return $seen;
}

function builtFile(string $file): string
{
    return (string) file_get_contents(public_path('build/'.$file));
}

/** Il peso compresso di un insieme di file della build, ognuno contato una volta. */
function gzipWeight(string ...$files): int
{
    return array_sum(array_map(
        fn (string $file): int => strlen((string) gzencode(builtFile($file), 9)),
        array_values(array_unique($files)),
    ));
}

/**
 * I caratteri annunciati nel `<head>`, nell'ordine in cui compaiono.
 *
 * @return list<array{file: string, media: string}>
 */
function fontPreloads(TestResponse $response): array
{
    preg_match_all('#<link rel="preload" as="font"[^>]*>#', (string) $response->getContent(), $righe);

    return array_map(function (string $riga): array {
        expect($riga)->toContain('type="font/woff2"')->toContain('crossorigin');
        preg_match('#/build/assets/([a-z-]+?)-latin-#', $riga, $file);
        preg_match('#media="([^"]*)"#', $riga, $media);

        return ['file' => $file[1] ?? '', 'media' => $media[1] ?? ''];
    }, $righe[0]);
}

/*
 * Le librerie si riconoscono da ciò che contengono, non dal nome del file:
 * `_gsap` è la proprietà che GSAP appende a ogni elemento che anima, e
 * `leaflet-pane` una classe che Leaflet scrive nel DOM. Sono stringhe, quindi
 * sopravvivono alla minificazione; il nome di un chunk lo decide il bundler e
 * cambia da una versione all'altra.
 */
const GSAP_SIGNATURE = '_gsap';
const LEAFLET_SIGNATURE = 'leaflet-pane';

/** Gli ingressi che carica il sito pubblico. Il pannello ha i suoi. */
const PUBLIC_ENTRIES = [
    'resources/js/app.js',
    'resources/js/map.js',
    'resources/js/calendar.js',
    'resources/js/comments.js',
    'resources/js/push.js',
];

describe('GSAP fuori dal percorso critico', function (): void {
    it('nessun ingresso del sito scarica GSAP prima di potersi eseguire', function (string $entry): void {
        $manifest = buildManifest();

        expect($manifest)->toHaveKey($entry);

        foreach (staticClosure($manifest, $entry) as $key => $file) {
            expect(str_contains(builtFile($file), GSAP_SIGNATURE))
                ->toBeFalse("{$entry} importa in modo statico {$key} ({$file}), che contiene GSAP");
        }
    })->with(PUBLIC_ENTRIES);

    it('GSAP resta raggiungibile a richiesta, da app.js e dalla mappa', function (string $entry): void {
        $manifest = buildManifest();

        $conGsap = array_filter(
            reachableChunks($manifest, $entry),
            fn (string $file): bool => str_ends_with($file, '.js') && str_contains(builtFile($file), GSAP_SIGNATURE),
        );

        /* Se questo cade, il test qui sopra passerebbe anche senza GSAP nella
           build: la firma non riconoscerebbe più niente. */
        expect($conGsap)->not->toBeEmpty();
    })->with(['resources/js/app.js', 'resources/js/map.js']);

    it('il nucleo di GSAP ha un file suo, senza moduli nostri dentro', function (): void {
        $gsap = array_values(array_filter(
            array_column(buildManifest(), 'file'),
            fn (string $file): bool => preg_match('#^assets/gsap-[\w-]+\.js$#', $file) === 1,
        ));

        expect($gsap)->toHaveCount(1);

        /* `data-sponsorship` è ciò che legge il conteggio delle
           sponsorizzazioni: era il modulo finito nello stesso file di GSAP. */
        expect(builtFile($gsap[0]))
            ->toContain(GSAP_SIGNATURE)
            ->not->toContain('data-sponsorship')
            ->not->toContain('prefers-reduced-motion');
    });

    it('il sito pubblico non scarica mai il codice della mappa del pannello', function (string $entry): void {
        $manifest = buildManifest();
        $raggiungibili = reachableChunks($manifest, $entry);

        expect($raggiungibili)->not->toHaveKey('resources/js/filament-map.js');

        foreach ($raggiungibili as $key => $file) {
            if (! str_ends_with($file, '.js')) {
                continue;
            }

            expect(str_contains(builtFile($file), LEAFLET_SIGNATURE))
                ->toBeFalse("{$entry} arriva a {$key} ({$file}), che contiene Leaflet");
        }
    })->with(PUBLIC_ENTRIES);

    it('riconosce Leaflet nel pacchetto del pannello', function (): void {
        // La controprova della firma: nel pannello Leaflet c'è, e si deve vedere.
        $conLeaflet = array_filter(
            reachableChunks(buildManifest(), 'resources/js/filament-map.js'),
            fn (string $file): bool => str_ends_with($file, '.js') && str_contains(builtFile($file), LEAFLET_SIGNATURE),
        );

        expect($conLeaflet)->not->toBeEmpty();
    });
});

describe('il peso del percorso critico ha un tetto', function (): void {
    /*
     * In byte compressi, sulla build vera. Sono **tetti, non obiettivi**: stanno
     * larghi rispetto ai valori del 2/12/2026 (fra parentesi) e servono a una
     * cosa sola — che il peso non cresca senza che qualcuno lo abbia deciso.
     * Quando cresce per una ragione buona si alza il numero qui, con la
     * ragione nel messaggio di commit.
     *
     * Lighthouse in pipeline ha gli stessi tetti sul peso trasferito
     * (`lighthouserc.cjs`), ma quel lavoro si può mettere in pausa
     * (`CI_LIGHTHOUSE_PAUSED`); questo test gira sempre, insieme agli altri.
     */
    it('ciò che ogni pagina scarica prima di eseguire app.js sta sotto i 30 kB', function (): void {
        // app.js, il modulo condiviso con la mappa e l'helper di Vite (24,1 kB).
        expect(gzipWeight(...array_values(staticClosure(buildManifest(), 'resources/js/app.js'))))->toBeLessThan(30_000);
    });

    it('con la mappa in pagina si resta sotto i 35 kB', function (): void {
        // Lo stesso, più map.js: MapLibre arriva solo quando la mappa entra nello schermo (28,8 kB).
        $manifest = buildManifest();

        expect(gzipWeight(
            ...array_values(staticClosure($manifest, 'resources/js/app.js')),
            ...array_values(staticClosure($manifest, 'resources/js/map.js')),
        ))->toBeLessThan(35_000);
    });

    it('il foglio di stile del sito sta sotto i 38 kB', function (): void {
        // È l'unico foglio che blocca il primo disegno (31,3 kB).
        expect(gzipWeight(buildManifest()['resources/css/app.css']['file']))->toBeLessThan(38_000);
    });

    it('le animazioni restano nel budget dichiarato: 30 kB con GSAP, 10 kB per Flip', function (): void {
        // docs/PIANO-UI-UX-GSAP.md. Arrivano dopo il primo disegno, ma su una
        // rete lenta contendono comunque la banda alle immagini (28,6 e 9,2 kB).
        $manifest = buildManifest();

        $animazioni = array_filter(
            staticClosure($manifest, 'resources/js/motion.js'),
            fn (string $file): bool => ! str_contains($file, 'preload-helper'),
        );
        $flip = array_values(array_filter(
            array_column($manifest, 'file'),
            fn (string $file): bool => preg_match('#^assets/Flip-[\w-]+\.js$#', $file) === 1,
        ));

        expect($animazioni)->toHaveCount(2)
            ->and(gzipWeight(...array_values($animazioni)))->toBeLessThan(30_000)
            ->and($flip)->toHaveCount(1)
            ->and(gzipWeight($flip[0]))->toBeLessThan(10_000);
    });
});

describe('il foglio di stile della mappa arriva con la libreria', function (): void {
    it('nessuna vista lo dichiara nel <head>', function (): void {
        $viste = collect(File::allFiles(resource_path('views')))
            ->filter(fn (SplFileInfo $file): bool => str_contains((string) file_get_contents($file->getPathname()), 'resources/css/map.css'))
            ->map(fn (SplFileInfo $file): string => $file->getRelativePathname())
            ->values()
            ->all();

        expect($viste)->toBe([]);
    });

    it('non è più un ingresso della build: lo importa map.js', function (): void {
        $manifest = buildManifest();

        expect($manifest['resources/css/map.css']['isEntry'] ?? false)->toBeFalse();

        $map = builtFile($manifest['resources/js/map.js']['file']);

        /* Il pacchetto della mappa elenca il foglio fra le dipendenze da
           caricare prima di risolvere l'import: è ciò che impedisce alla
           mappa di disegnarsi senza stile. */
        expect($map)->toMatch('#assets/map-[\w-]+\.css#');
    });

    it('la mappa aspetta foglio e libreria insieme', function (): void {
        $source = (string) file_get_contents(resource_path('js/map.js'));

        expect($source)->toMatch('/Promise\.all\(\[\s*import\("maplibre-gl"\),\s*import\("\.\.\/css\/map\.css"\)\s*\]\)/');
    });

    it('la scheda evento non mette il foglio della mappa fra quelli che bloccano il disegno', function (): void {
        $city = testCity();
        freezeLocal($city, '2026-09-07 12:00:00');
        $venue = Venue::factory()->approved()->create(['city_id' => $city->getKey()]);
        $occurrence = occurrenceAtLocal($city, testCategory(), '2026-09-10 21:00:00', venue: $venue);

        $html = $this->get(route('events.show', $occurrence->event))->assertOk()->getContent();

        expect($html)
            ->toMatch('#<script[^>]+src="[^"]*/build/assets/map-[\w-]+\.js"#')
            ->not->toMatch('#<link[^>]+href="[^"]*/build/assets/map-[\w-]+\.css"#');
    });
});

/**
 * Le locandine delle card di una pagina, nell'ordine in cui compaiono.
 *
 * @return list<array{loading: string, priority: string, style: string}>
 */
function cardPosters(TestResponse $response): array
{
    $document = new DOMDocument;
    @$document->loadHTML((string) $response->getContent());

    $posters = [];

    foreach ((new DOMXPath($document))->query('//article[contains(@class, "event-card")]//img[@data-poster-reveal]') ?: [] as $image) {
        /** @var DOMElement $image */
        $posters[] = [
            'loading' => $image->getAttribute('loading'),
            'priority' => $image->getAttribute('fetchpriority'),
            'style' => $image->getAttribute('style'),
        ];
    }

    return $posters;
}

describe('le prime locandine di un elenco non si rinviano', function (): void {
    beforeEach(function (): void {
        $this->city = testCity();
        $this->category = testCategory();
        freezeLocal($this->city, '2026-09-07 12:00:00');
    });

    it('nell’elenco eventi la prima locandina parte subito e ha la precedenza, le altre aspettano', function (): void {
        foreach (range(1, 4) as $giorno) {
            occurrenceAtLocal($this->city, $this->category, "2026-09-1{$giorno} 21:00:00", event: ['poster' => "/storage/locandina-{$giorno}.jpg"]);
        }

        $posters = cardPosters($this->get('/eventi')->assertOk());

        /*
         * Una sola, non la prima riga: sul telefono le card sono in colonna, e
         * togliere il rinvio anche alle successive le mette a contendere la
         * banda alla sola che si vede. Misurato: con quattro l'LCP dell'elenco
         * peggiorava di oltre un secondo rispetto a nessuna.
         */
        expect($posters)->toHaveCount(4)
            ->and(array_column($posters, 'loading'))->toBe(['eager', 'lazy', 'lazy', 'lazy'])
            ->and(array_column($posters, 'priority'))->toBe(['high', 'auto', 'auto', 'auto'])
            /* La card resta identica a prima: nessun segnaposto sfocato dietro
               la locandina, che è riservato alle aperture di pagina. */
            ->and(array_filter(array_column($posters, 'style')))->toBe([]);
    });

    it('nei risultati di ricerca vale la stessa regola', function (): void {
        foreach (range(1, 3) as $giorno) {
            occurrenceAtLocal($this->city, $this->category, "2026-09-1{$giorno} 21:00:00", event: ['title' => "Mercatino numero {$giorno}", 'poster' => "/storage/locandina-{$giorno}.jpg"]);
        }

        $posters = cardPosters($this->get('/cerca?q=mercatino')->assertOk());

        expect(array_column($posters, 'loading'))->toBe(['eager', 'lazy', 'lazy'])
            ->and(array_column($posters, 'priority'))->toBe(['high', 'auto', 'auto']);
    });

    it('le griglie in fondo alla pagina restano rinviate', function (): void {
        $venue = Venue::factory()->approved()->create(['city_id' => $this->city->getKey()]);

        foreach (range(1, 3) as $giorno) {
            occurrenceAtLocal($this->city, $this->category, "2026-09-1{$giorno} 21:00:00", event: ['poster' => "/storage/locandina-{$giorno}.jpg"], venue: $venue);
        }

        /* La scheda del locale ha la copertina in cima e la griglia a più di
           una schermata: lì l'immagine da non far aspettare è la copertina. */
        $locale = cardPosters($this->get(route('venues.show', $venue->slug))->assertOk());

        expect($locale)->not->toBeEmpty()
            ->and(array_unique(array_column($locale, 'loading')))->toBe(['lazy'])
            ->and(array_unique(array_column($locale, 'priority')))->toBe(['auto']);

        /* In home la sola immagine urgente è l'apertura, fuori dalle card. */
        $home = cardPosters($this->get('/')->assertOk());

        expect($home)->not->toBeEmpty()
            ->and(array_unique(array_column($home, 'loading')))->toBe(['lazy']);
    });

    it('la griglia dichiara la proprietà invece di lasciarla cadere fra gli attributi', function (): void {
        $occorrenze = collect(range(1, 3))->map(fn (int $giorno) => occurrenceAtLocal(
            $this->city, $this->category, "2026-09-1{$giorno} 21:00:00", event: ['poster' => "/storage/locandina-{$giorno}.jpg"],
        )->loadCount('interestedUsers as interested_count'));

        $html = (string) $this->blade('<x-event-grid :occurrences="$occorrenze" :eager="2" :toggle="false" />', ['occorrenze' => $occorrenze]);

        expect($html)
            ->not->toMatch('/<div[^>]*\seager=/')
            ->and(substr_count($html, 'loading="eager"'))->toBe(2)
            ->and(substr_count($html, 'loading="lazy"'))->toBe(1)
            /* Senza `priority` nessuna card scavalca le altre immagini. */
            ->and($html)->not->toContain('fetchpriority="high"');
    });
});

describe('i caratteri si annunciano prima del foglio di stile', function (): void {
    beforeEach(function (): void {
        $this->city = testCity();
        freezeLocal($this->city, '2026-09-07 12:00:00');
    });

    it('alla prima visita annuncia i due caratteri dei titoli, ognuno per il suo sistema', function (): void {
        expect(fontPreloads($this->get('/')->assertOk()))->toBe([
            ['file' => 'manrope', 'media' => ''],
            ['file' => 'archivo', 'media' => '(prefers-color-scheme: dark)'],
            ['file' => 'bricolage-grotesque', 'media' => '(prefers-color-scheme: light)'],
        ]);
    });

    it('con il tema già scelto annuncia solo il suo', function (string $tema, string $titoli): void {
        expect(fontPreloads($this->withUnencryptedCookie('incitta_appearance', $tema)->get('/')->assertOk()))->toBe([
            ['file' => 'manrope', 'media' => ''],
            ['file' => $titoli, 'media' => ''],
        ]);
    })->with([
        'scuro' => ['dark', 'archivo'],
        'chiaro' => ['light', 'bricolage-grotesque'],
    ]);

    it('un cookie inventato vale come nessuna scelta', function (): void {
        expect(fontPreloads($this->withUnencryptedCookie('incitta_appearance', 'rosa')->get('/')->assertOk()))->toHaveCount(3);
    });

    it('la scelta del profilo vince sul cookie del browser', function (): void {
        $utente = User::factory()->create(['appearance' => 'light']);

        $preloads = fontPreloads($this->actingAs($utente)->withUnencryptedCookie('incitta_appearance', 'dark')->get('/')->assertOk());

        expect(array_column($preloads, 'file'))->toBe(['manrope', 'bricolage-grotesque']);
    });

    it('i tre caratteri esistono nella build: senza, il preload sparirebbe in silenzio', function (): void {
        expect(Fonts::latin('manrope'))->not->toBeNull()
            ->and(Fonts::latin('archivo'))->not->toBeNull()
            ->and(Fonts::latin('bricolage'))->not->toBeNull()
            ->and(Fonts::preloads(null))->toHaveCount(3);
    });

    it('lascia `font-display: block`: è una scelta dichiarata, e il preload è ciò che la rende sostenibile', function (): void {
        $css = (string) file_get_contents(resource_path('css/fonts.css'));

        expect(substr_count($css, 'font-display: block'))->toBe(substr_count($css, '@font-face'));
    });
});
