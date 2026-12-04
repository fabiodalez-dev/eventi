<?php

declare(strict_types=1);

use App\DTOs\ConsentState;
use App\Enums\ConsentCategory;
use App\Http\Middleware\CachePage;
use App\Models\Category;
use App\Models\City;
use App\Models\Venue;
use App\Services\Cache\LiveWindows;
use App\Services\Calendar\MonthCalendar;
use App\Services\Search\FilterFacets;
use Carbon\Carbon;
use Carbon\CarbonImmutable;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\Cookie as CookieJar;
use Illuminate\Support\Facades\DB;
use Illuminate\Testing\TestResponse;
use Symfony\Component\HttpFoundation\Cookie;
use Tests\Support\TemporaryEnvironment;

it('keeps the page cache alive for at least thirty minutes', function (): void {
    /* Con `putenv` e `$_ENV` il test leggeva il 30 di `.env` (da `$_SERVER`) e passava senza provare il minimo: vedi `TemporaryEnvironment`. */
    $configuration = TemporaryEnvironment::with(
        ['PAGE_CACHE_TTL_MINUTES' => '5'],
        fn (): array => require base_path('config/page_cache.php'),
    );
    $sopraIlMinimo = TemporaryEnvironment::with(
        ['PAGE_CACHE_TTL_MINUTES' => '45'],
        fn (): array => require base_path('config/page_cache.php'),
    );

    expect($configuration['ttl_minutes'])->toBe(30)
        ->and($sopraIlMinimo['ttl_minutes'])->toBe(45);
});

/**
 * La tabella di §12.3, riga per riga.
 */
describe('chiave arrotondata al quarto d\'ora', function (): void {
    /*
     * È il punto su cui §12.3 insiste: «l'arrotondamento al quarto d'ora è ciò
     * che rende la cache utile: senza, ogni secondo genera una chiave diversa e
     * la cache non serve a niente».
     */
    it('da la stessa chiave a tre secondi di distanza', function (): void {
        $city = testCity();

        freezeLocal($city, '2026-09-12 21:03:07');
        $prima = LiveWindows::key($city, LiveWindows::ONGOING);

        freezeLocal($city, '2026-09-12 21:03:10');
        $dopo = LiveWindows::key($city, LiveWindows::ONGOING);

        expect($dopo)->toBe($prima);
    });

    it('da una chiave diversa a venti minuti di distanza', function (): void {
        $city = testCity();

        freezeLocal($city, '2026-09-12 21:03:07');
        $prima = LiveWindows::key($city, LiveWindows::ONGOING);

        freezeLocal($city, '2026-09-12 21:23:07');
        $dopo = LiveWindows::key($city, LiveWindows::ONGOING);

        expect($dopo)->not->toBe($prima);
    });

    it('cambia esattamente allo scoccare del quarto d\'ora', function (): void {
        $city = testCity();

        freezeLocal($city, '2026-09-12 21:14:59');
        $prima = LiveWindows::key($city, LiveWindows::ONGOING);

        freezeLocal($city, '2026-09-12 21:15:00');
        $dopo = LiveWindows::key($city, LiveWindows::ONGOING);

        expect($prima)->toContain('21:00')
            ->and($dopo)->toContain('21:15');
    });

    it('tiene separate le due finestre e le due citta', function (): void {
        $padova = testCity();
        $verona = City::factory()->padova()->create(['name' => 'Verona', 'slug' => 'verona']);

        freezeLocal($padova, '2026-09-12 21:03:00');

        expect(LiveWindows::key($padova, LiveWindows::ONGOING))
            ->not->toBe(LiveWindows::key($padova, LiveWindows::STARTING_SOON))
            ->not->toBe(LiveWindows::key($verona, LiveWindows::ONGOING));
    });

    it('non ricalcola la finestra dentro lo stesso quarto d\'ora', function (): void {
        $city = testCity();
        $category = testCategory();

        occurrenceAtLocal($city, $category, '2026-09-12 20:00', '2026-09-12 23:00');

        $windows = app(LiveWindows::class);
        $conteggio = 0;
        DB::listen(function () use (&$conteggio): void {
            $conteggio++;
        });

        freezeLocal($city, '2026-09-12 21:03:07');
        $windows->ongoing($city, 6);
        $freddo = $conteggio;

        /*
         * A tre secondi di distanza la chiave è la stessa: l'interrogazione del
         * motore — quella con le giunzioni e le finestre — non parte più, e
         * resta solo la rilettura per chiave primaria con le sue relazioni.
         */
        $conteggio = 0;
        freezeLocal($city, '2026-09-12 21:03:10');

        expect($windows->ongoing($city, 6))->toHaveCount(1)
            ->and($conteggio)->toBeLessThan($freddo);
    });
});

describe('full-page cache dello scheletro', function (): void {
    beforeEach(function (): void {
        config()->set('page_cache.enabled', true);
    });

    it('serve la seconda richiesta dalla copia salvata', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'miss');
        $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'hit');
    });

    it('conserva la pagina compressa e la restituisce identica', function (): void {
        testCity();
        Cache::flush();

        $first = $this->get('/')->assertOk()->assertHeader('X-Page-Cache', 'miss')->getContent();
        $second = $this->get('/')->assertOk()->assertHeader('X-Page-Cache', 'hit')->getContent();

        $key = collect(Cache::get('page-cache-index', []))->first();
        $cached = Cache::get($key);

        /* Identica salvo i gettoni usa e getta, che sono nuovi a ogni risposta
           per costruzione (quello dello spazio vuoto della home compreso). */
        $senzaGettoni = fn (string $html): string => preg_replace('/\b[vo]1\.\d+\.[a-z_]+\.\d+\.[0-9a-f]{16}\.[A-Za-z0-9_-]{43}\b/', '[gettone]', $html) ?? $html;

        expect($senzaGettoni((string) $second))->toBe($senzaGettoni((string) $first))
            ->and($cached)->toBeString()
            ->and(str_starts_with((string) $cached, "\x1f\x8b"))->toBeTrue()
            ->and(strlen((string) $cached))->toBeLessThan((int) (strlen($first) / 4));
    });

    it('refreshes live homepage windows without expiring the page skeleton', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:00', '2026-09-12 23:00');

        freezeLocal($city, '2026-09-12 20:55');
        $this->get('/')->assertOk()
            ->assertHeader('X-Page-Cache', 'miss')
            ->assertSee(__('events.sections.starting_soon'));

        freezeLocal($city, '2026-09-12 21:05');
        $this->get('/')->assertOk()
            ->assertHeader('X-Page-Cache', 'hit')
            ->assertSee(__('events.sections.ongoing'));
    });

    it('smette di servire la copia quando un evento viene pubblicato', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $this->get('/eventi')->assertHeader('X-Page-Cache', 'miss');
        $this->get('/eventi')->assertHeader('X-Page-Cache', 'hit');

        occurrenceAtLocal($city, $category, '2026-09-13 21:30', event: ['title' => 'Serata nuova']);

        $this->get('/eventi')
            ->assertHeader('X-Page-Cache', 'miss')
            ->assertSee('Serata nuova');
    });

    it('rimette il token della sessione che sta guardando', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $this->get('/eventi');

        $risposta = $this->get('/eventi');

        $risposta->assertHeader('X-Page-Cache', 'hit')
            ->assertSee(csrf_token(), escape: false)
            ->assertDontSee('@@csrf-token@@');
    });

    /*
     * Il traffico da newsletter e social arriva a ondate — cioe' esattamente
     * quando la cache servirebbe — e arriva con `utm_*` appeso. Con l'indirizzo
     * intero nella chiave quelle visite facevano miss al 100%: ognuna scriveva
     * una voce sua che nessuno avrebbe piu' riletto.
     */
    it('ignora i parametri di tracciamento nella chiave', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'miss');

        $this->get('/eventi?utm_source=newsletter&utm_medium=email&gclid=xyz&fbclid=abc')
            ->assertOk()
            ->assertHeader('X-Page-Cache', 'hit');
    });

    /*
     * Il rovescio della stessa medaglia: se bastasse inventare un parametro per
     * ottenere una voce nuova, chiunque potrebbe far crescere la cache a
     * piacere. Su un disco quasi pieno non e' un fastidio, e' un modo per
     * fermare il sito.
     */
    it('non lascia inventare chiavi nuove a chi passa', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $middleware = app(CachePage::class);

        $chiavi = collect(range(1, 20))
            ->map(fn (int $n): string => $middleware->key(Request::create('/eventi?spazzatura='.$n)))
            ->unique();

        expect($chiavi)->toHaveCount(1);
    });

    it('tiene distinte le pagine e i filtri veri', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $middleware = app(CachePage::class);

        expect($middleware->key(Request::create('/eventi?page=2')))
            ->not->toBe($middleware->key(Request::create('/eventi')))
            ->and($middleware->key(Request::create('/eventi?price=free')))
            ->not->toBe($middleware->key(Request::create('/eventi')));
    });

    it('separates theme variants without accepting arbitrary cookie values', function (): void {
        testCity();
        $middleware = app(CachePage::class);

        $system = $middleware->key(Request::create('/'));
        $light = $middleware->key(Request::create('/', 'GET', [], ['incitta_appearance' => 'light']));
        $dark = $middleware->key(Request::create('/', 'GET', [], ['incitta_appearance' => 'dark']));
        $invalid = $middleware->key(Request::create('/', 'GET', [], ['incitta_appearance' => 'invented']));

        expect($light)->not->toBe($dark)
            ->and($light)->not->toBe($system)
            ->and($invalid)->toBe($system);
    });

    /*
     * Comporre la chiave non deve interrogare il database.
     *
     * Sembra un dettaglio e non lo è: `key()` gira **prima** di andare a
     * vedere se la pagina è già pronta, quindi il suo costo lo pagano
     * soprattutto le richieste che la trovano — cioè quelle che questa cache
     * esiste per rendere veloci. C'era dentro una `whereHas` sulle concessioni
     * attive che da sola valeva 1,59 ms su 1,81, ed è finita in
     * `App\Support\Sponsorship\ActiveGrants`.
     *
     * La riga qui sotto serve a far fallire il giorno in cui qualcuno la
     * rimette: una query in più su questo percorso non rompe niente e non si
     * vede, se non nel conto del server.
     */
    it('compone la chiave senza interrogare il database', function (): void {
        $city = testCity();
        occurrenceAtLocal($city, testCategory(), '2026-09-12 21:30');
        freezeLocal($city, '2026-09-12 18:00');

        $middleware = app(CachePage::class);
        $middleware->key(Request::create('/eventi'));

        DB::flushQueryLog();
        DB::enableQueryLog();

        for ($i = 0; $i < 5; $i++) {
            $middleware->key(Request::create('/eventi'));
        }

        expect(DB::getQueryLog())->toBeEmpty();
    });

    /*
     * La ricerca libera non entra nella chiave — non e' fra i parametri
     * ammessi — quindi la pagina che la porta non deve essere ne' scritta ne'
     * riletta: senza la guardia su `q`, `/eventi?q=jazz` e `/eventi?q=rock`
     * finirebbero sulla stessa voce e la seconda riceverebbe i risultati della
     * prima.
     */
    it('non salva in cache la pagina di una ricerca libera', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        /*
         * Non essendo servibile, la pagina non porta nemmeno l'intestazione:
         * `handle()` esce prima di scriverla. E' questo che la distingue da una
         * pagina servibile che ha solo fatto miss.
         */
        $this->get('/eventi?q=jazz')->assertOk()->assertHeaderMissing('X-Page-Cache');
        $this->get('/eventi?q=jazz')->assertOk()->assertHeaderMissing('X-Page-Cache');

        /* E non deve nemmeno leggere la voce riempita senza la ricerca. */
        $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'miss');
        $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'hit');
        $this->get('/eventi?q=rock')->assertOk()->assertHeaderMissing('X-Page-Cache');
    });

    /*
     * Gli stessi filtri scritti in ordine diverso sono la stessa domanda: il
     * pannello dei filtri li emette in un ordine, un link condiviso a mano ne
     * porta un altro.
     */
    it('non guarda l\'ordine dei filtri', function (): void {
        $middleware = app(CachePage::class);

        expect($middleware->key(Request::create('/eventi?price=free&sort=soon')))
            ->toBe($middleware->key(Request::create('/eventi?sort=soon&price=free')));
    });

    /*
     * Il guasto che questo middleware esiste per non fare: una persona che
     * riceve la pagina di un'altra. Il documento porta dentro il banner e lo
     * script delle statistiche, quindi la scelta sul consenso e' parte della
     * chiave — senza, il primo che accetta riempirebbe la cache di pagine col
     * contatore acceso e le servirebbe a chi non ha ancora scelto.
     */
    it('non serve a chi non ha scelto la pagina di chi ha accettato', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $accettato = (new ConsentState('alice', (string) config('consent.version'), [
            ConsentCategory::Necessary->value => true,
            ConsentCategory::Statistics->value => true,
            ConsentCategory::Marketing->value => true,
        ]))->encode();

        $diAlice = $this->withCookie((string) config('consent.cookie'), $accettato)->get('/eventi');
        $diAlice->assertOk()->assertHeader('X-Page-Cache', 'miss');

        /* `call()` e non `get()`: il secondo rimanderebbe anche i cookie
           dichiarati con `withCookie`, e Bob si ritroverebbe addosso la scelta
           di Alice — cioe' il test misurerebbe se stesso. Bob non ha scelto
           niente: la sua e' un'altra chiave, quindi un'altra copia, e la sua
           pagina ha ancora il banner. */
        $diBob = $this->call('GET', '/eventi');
        $diBob->assertOk()->assertHeader('X-Page-Cache', 'miss');

        expect($diBob->getContent())->not->toBe($diAlice->getContent());
    });

    /*
     * L'altra meta' dello stesso rischio, che nessun test copriva: le
     * intestazioni non si conservano. Se la copia salvata si portasse dietro i
     * `Set-Cookie` della richiesta che l'ha riempita, ogni visitatore
     * successivo riceverebbe i cookie di quella persona — che e' il modo piu'
     * grave possibile di sbagliare una cache.
     */
    it('non riemette i cookie della richiesta che ha riempito la cache', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $nomi = static fn (TestResponse $risposta): array => array_map(
            static fn (Cookie $cookie): string => $cookie->getName(),
            $risposta->baseResponse->headers->getCookies(),
        );

        /* Una risposta che porta un cookie di quella persona sola: e' la
           situazione che riempie la cache in produzione — la scelta appena
           registrata, il collegamento appena creato. */
        CookieJar::queue(cookie('ricordo-di-alice', 'segreto', 60));

        $diAlice = $this->get('/eventi');
        $diAlice->assertHeader('X-Page-Cache', 'miss');
        expect($nomi($diAlice))->toContain('ricordo-di-alice');

        /* Tolto dalla coda: da qui in poi nessuno mette piu' quel cookie sulle
           risposte. Se ricomparisse su quella di Bob potrebbe arrivare da un
           posto solo — la copia salvata. */
        CookieJar::unqueue('ricordo-di-alice');

        $diBob = $this->get('/eventi');
        $diBob->assertHeader('X-Page-Cache', 'hit');
        expect($nomi($diBob))->not->toContain('ricordo-di-alice');

        /*
         * L'assertione che regge davvero: nella cache c'e' una **stringa**, non
         * una risposta. E' la forma a rendere impossibile il guasto — un
         * archivio che non ha un posto dove mettere le intestazioni non puo'
         * riemetterle. Un domani che conservasse la risposta intera passerebbe
         * ancora le due righe qui sopra, perche' `CachePage` e' un middleware
         * di rotta e i cookie glieli attaccano addosso piu' tardi: fallirebbe
         * qui, che e' il punto in cui il rischio nasce.
         */
        expect(Cache::get(app(CachePage::class)->key(Request::create(url('/eventi')))))->toBeString();
    });

    it('non mette in cache la ricerca ne una posizione', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $this->get('/cerca?q=concerto')->assertOk()->assertHeaderMissing('X-Page-Cache');

        $this->get('/eventi?near='.$city->center_lat.','.$city->center_lng.'&radius_km=5')
            ->assertOk()
            ->assertHeaderMissing('X-Page-Cache');
    });
});

describe('conteggi del calendario', function (): void {
    it('sta in cache per mezz\'ora e cade alla pubblicazione', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-12 18:00');

        $calendario = app(MonthCalendar::class);
        $mese = CarbonImmutable::parse('2026-09-01', $city->timezone);

        expect($calendario->digest($city, $mese)['2026-09-12']['count'])->toBe(1);

        occurrenceAtLocal($city, $category, '2026-09-12 22:30');

        expect($calendario->digest($city, $mese)['2026-09-12']['count'])->toBe(2);
    });
});

describe('tassonomie', function (): void {
    it('restano disponibili dopo la scadenza e si aggiornano subito alle modifiche', function (): void {
        Cache::flush();

        testCity();
        Category::factory()->create(['name' => 'Teatro', 'slug' => 'teatro']);

        $facets = app(FilterFacets::class);

        expect($facets->categories())->toHaveCount(1);

        Category::factory()->create(['name' => 'Cinema', 'slug' => 'cinema']);

        // Il salvataggio invalida la copia, senza attendere le ventiquattro ore.
        expect($facets->categories())->toHaveCount(2);

        Carbon::setTestNow(CarbonImmutable::now()->addHours(25));

        expect($facets->categories())->toHaveCount(2);
    });

    it('rivede i locali di una citta appena vengono approvati', function (): void {
        $city = testCity();

        $facets = app(FilterFacets::class);
        expect($facets->venues($city))->toHaveCount(0);

        Venue::factory()->approved()->create(['city_id' => $city->getKey()]);

        // L'observer aggiorna la versione senza interventi manuali.
        expect($facets->venues($city))->toHaveCount(1);
    });
});

/*
 * La cache di produzione è `file` (D5), e `cache.serializable_classes` è
 * `false`: nessuna classe PHP viene ricostruita da ciò che sta in cache. Il
 * driver `array` dei test non serializza nulla, quindi un oggetto messo in
 * cache **passa** nei test e **rompe** in produzione con un
 * `__PHP_Incomplete_Class`. Questi due test girano sul driver vero.
 */
describe('cio che finisce in cache regge il driver file', function (): void {
    beforeEach(function (): void {
        config()->set('cache.default', 'file');
        Cache::store('file')->flush();
    });

    afterEach(function (): void {
        Cache::store('file')->flush();
        config()->set('cache.default', 'array');
    });

    it('rilegge la mappa del sito dalla copia su disco', function (): void {
        $city = testCity();
        $category = testCategory();
        occurrenceAtLocal($city, $category, '2026-09-12 21:30');

        freezeLocal($city, '2026-09-01 12:00');

        $prima = $this->get('/sitemap-eventi-1.xml')->assertOk()->getContent();
        $seconda = $this->get('/sitemap-eventi-1.xml')->assertOk()->getContent();

        expect($seconda)->toBe($prima)
            ->and($seconda)->toContain('<loc>');
    });

    it('rilegge le tassonomie dalla copia su disco', function (): void {
        $city = testCity();
        Category::factory()->create(['name' => 'Teatro', 'slug' => 'teatro']);

        $facets = app(FilterFacets::class);

        expect($facets->categories())->toHaveCount(1);

        // La seconda lettura passa dal disco: se in cache fossero finiti dei
        // modelli, qui uscirebbe un __PHP_Incomplete_Class.
        expect($facets->categories()->first()->name)->toBe('Teatro')
            ->and($facets->venues($city))->toHaveCount(0);
    });
});
