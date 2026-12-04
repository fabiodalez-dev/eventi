<?php

declare(strict_types=1);

use App\DTOs\ConsentState;
use App\Enums\ConsentCategory;
use App\Enums\SponsorshipPlacement;
use App\Enums\UserRole;
use App\Enums\VenueRole;
use App\Models\ConsentScript;
use App\Models\CookieDeclaration;
use App\Models\Organizer;
use App\Models\Sponsorship;
use App\Models\User;
use App\Models\Venue;
use App\Services\Cache\StaticPageDescriptor;
use App\Services\Cache\StaticPages;
use App\Services\Sponsorship\Delivery\Draw;
use App\Services\Sponsorship\Delivery\ImpressionToken;
use App\Services\Sponsorship\Delivery\SeededDraw;
use App\Support\ContentVersion;
use App\Support\Csp;
use Carbon\Carbon;
use Carbon\CarbonImmutable;
use Database\Seeders\CookieDeclarationSeeder;
use Database\Seeders\RolesAndPermissionsSeeder;
use Illuminate\Cookie\CookieValuePrefix;
use Illuminate\Filesystem\Filesystem;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Artisan;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\URL;
use Illuminate\Support\Str;
use Illuminate\Testing\TestResponse;

/*
 * Le copie statiche delle pagine pubbliche (issue #160): cosa si scrive, per
 * chi, con quale nome, e quando smette di valere.
 *
 * Le regole che servono questi file stanno in `public/.htaccess` e le prova
 * con un Apache vero `StaticPagesApacheTest`. Qui si prova la metà PHP: che
 * un file nasca solo per la variante esatta che il web server cercherà, e
 * che non porti mai niente di una sessione.
 */

const SITO = 'https://incitta.test';

beforeEach(function (): void {
    config()->set('page_cache.enabled', true);
    config()->set('page_cache.static.enabled', true);
    config()->set('app.url', SITO);
    Cache::flush();

    $this->pubblica = sys_get_temp_dir().'/pagine-statiche-test-'.bin2hex(random_bytes(6));
    mkdir($this->pubblica, 0o755, true);
    symlink(base_path('public/build'), $this->pubblica.'/build');
    $this->app->usePublicPath($this->pubblica);

    $this->city = testCity();
    freezeLocal($this->city, '2026-11-20 10:00');
    $this->category = testCategory();
    occurrenceAtLocal($this->city, $this->category, '2026-11-20 21:30');
    app()->instance(Draw::class, new SeededDraw(20261204));
});

afterEach(function (): void {
    Carbon::setTestNow();
    (new Filesystem)->deleteDirectory($this->pubblica);
});

/**
 * Una visita come la fa un browser: i cookie arrivano sia nell'intestazione
 * grezza `Cookie` (quella che leggono le regole del web server) sia come
 * cookie di Laravel, cifrati quelli che `EncryptCookies` cifra.
 *
 * @param  array<string, string>  $chiari  cookie che non si cifrano
 * @param  array<string, string>  $cifrati  cookie che Laravel cifra
 * @param  array<string, string>  $intestazioni
 */
function visita(string $percorso, array $chiari = [], array $cifrati = [], array $intestazioni = []): TestResponse
{
    $grezzi = [];
    $cookie = [];

    foreach ($chiari as $nome => $valore) {
        $grezzi[] = $nome.'='.$valore;
        $cookie[$nome] = $valore;
    }

    $chiave = app('encrypter')->getKey();

    foreach ($cifrati as $nome => $valore) {
        $cifrato = app('encrypter')->encrypt(CookieValuePrefix::create($nome, $chiave).$valore, false);
        $grezzi[] = $nome.'='.rawurlencode($cifrato);
        $cookie[$nome] = $cifrato;
    }

    $server = ['HTTP_COOKIE' => implode('; ', $grezzi)];

    foreach ($intestazioni as $nome => $valore) {
        $server['HTTP_'.strtoupper(str_replace('-', '_', $nome))] = $valore;
    }

    return test()->call('GET', SITO.$percorso, [], $cookie, [], $server);
}

function copia(string $relativo): string
{
    return test()->pubblica.'/pagine-statiche/https/incitta.test/'.$relativo;
}

/** @return list<string> tutti i file HTML scritti, relativi alla cartella */
function copieScritte(): array
{
    $radice = test()->pubblica.'/pagine-statiche';

    if (! is_dir($radice)) {
        return [];
    }

    $trovate = [];
    foreach (new RecursiveIteratorIterator(new RecursiveDirectoryIterator($radice, FilesystemIterator::SKIP_DOTS)) as $file) {
        $relativo = substr($file->getPathname(), strlen($radice) + 1);
        if (str_ends_with($relativo, '.html') && ! str_starts_with($relativo, '.cestino/')) {
            $trovate[] = $relativo;
        }
    }
    sort($trovate);

    return $trovate;
}

function sceltaAccettata(): ConsentState
{
    $scelte = [];
    foreach (ConsentCategory::cases() as $categoria) {
        $scelte[$categoria->value] = true;
    }

    return new ConsentState(id: 'prova-consenso', version: config()->string('consent.version'), choices: $scelte);
}

it('scrive la copia statica di una pagina conservata, una volta, dove la cercherà il web server', function (): void {
    visita('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'miss');

    expect(copieScritte())->toBe(['https/incitta.test/t-system/c-nd/eventi/index.html']);

    $prima = filemtime(copia('t-system/c-nd/eventi/index.html'));
    touch(copia('t-system/c-nd/eventi/index.html'), $prima - 100);

    /* Servita dalla cache di pagina: la copia c'è già e non si riscrive. */
    visita('/eventi')->assertHeader('X-Page-Cache', 'hit');
    expect(filemtime(copia('t-system/c-nd/eventi/index.html')))->toBe($prima - 100);

    visita('/')->assertOk();
    visita('/eventi?page=2')->assertOk();
    expect(copieScritte())->toBe([
        'https/incitta.test/t-system/c-nd/eventi/index.html',
        'https/incitta.test/t-system/c-nd/eventi/pagina-2.html',
        'https/incitta.test/t-system/c-nd/index.html',
    ])->and(file_get_contents(test()->pubblica.'/pagine-statiche/.htaccess'))->toContain('Require all denied');
});

it('toglie dalla copia token CSRF e nonce, e mette una CSP con le impronte degli script', function (): void {
    $risposta = visita('/eventi');
    $token = session()->token();
    $nonce = app(Csp::class)->issued();
    $html = (string) file_get_contents(copia('t-system/c-nd/eventi/index.html'));

    expect($token)->toBeString()->not->toBe('')
        ->and((string) $risposta->getContent())->toContain($token)
        ->and($html)->not->toContain($token)
        ->and($html)->not->toContain((string) $nonce)
        ->and($html)->not->toContain('nonce=')
        ->and($html)->not->toMatch('/@@(csrf-token|csp-nonce|live-now|home-next|sponsor-)/')
        ->and($html)->toContain('<meta name="csrf-token" content="">')
        ->and($html)->toContain('<html data-pagina-statica');

    preg_match('/<meta http-equiv="Content-Security-Policy" content="([^"]+)">/', $html, $meta);
    $politica = html_entity_decode($meta[1] ?? '', ENT_QUOTES);
    preg_match('/script-src ([^;]+)/', $politica, $scriptSrc);
    $sorgenti = explode(' ', $scriptSrc[1] ?? '');

    /* Ogni script in linea eseguibile ha la sua impronta nella politica, e
       nient'altro può girare: né `'unsafe-inline'`, né `'self'`. */
    preg_match_all('#<script\b([^>]*)>(.*?)</script>#s', $html, $script, PREG_SET_ORDER);
    $inLinea = array_filter($script, fn (array $s): bool => ! str_contains($s[1], 'src=') && ! str_contains($s[1], 'application/ld+json') && ! str_contains($s[1], 'application/json'));

    expect($inLinea)->not->toBeEmpty();
    foreach ($inLinea as $s) {
        expect($sorgenti)->toContain("'sha256-".base64_encode(hash('sha256', $s[2], true))."'");
    }

    expect(array_filter($sorgenti, fn (string $s): bool => str_ends_with($s, '/build/')))->toHaveCount(1)
        ->and($politica)->not->toContain('unsafe-inline')
        ->and($sorgenti)->not->toContain("'self'")
        ->and($politica)->toContain("object-src 'none'")
        ->and($politica)->not->toContain('frame-ancestors')
        /* La `<meta>` sta prima di qualunque script: altrimenti non li riguarderebbe. */
        ->and(strpos($html, 'http-equiv="Content-Security-Policy"'))->toBeLessThan(strpos($html, '<script'));
});

it('dà l\'impronta solo agli script che nello scheletro hanno il nonce: con uno iniettato non scrive la copia', function (): void {
    $pagine = app(StaticPages::class);
    $citta = (int) $this->city->getKey();
    $generazione = $pagine->generation($citta);
    $scheletro = fn (string $corpo): string => '<!DOCTYPE html><html lang="it"><head><meta charset="utf-8">'
        .'<script nonce="@@csp-nonce@@">window.tema = 1;</script>'
        .'<script type="module" src="'.SITO.'/build/assets/app.js" nonce="@@csp-nonce@@"></script>'
        .'</head><body><h1>Concerto</h1>'.$corpo.'<script type="application/ld+json">{}</script></body></html>';

    /* Ciò che un titolo non sfuggito, o un `{!! !!}` di troppo, metterebbe in
       pagina: in linea o esterno, sempre senza il nonce, che il server dà
       solo alle sue viste. Il segnaposto scritto nel testo lo spegne già
       `CachePage` (`&#64;@`). */
    foreach ([
        'in linea' => '<script>alert(1)</script>',
        'modulo in linea' => '<script type="module">alert(1)</script>',
        'esterno' => '<script src="https://male.example/x.js"></script>',
        'esterno dalla cartella di Vite' => '<script src="/build/assets/app.js"></script>',
        'segnaposto contraffatto' => '<script nonce="&#64;@csp-nonce@@">alert(1)</script>',
    ] as $caso => $iniezione) {
        $richiesta = Request::create(SITO.'/prova/'.Str::slug($caso), 'GET');

        expect($pagine->store($richiesta, $scheletro($iniezione), $citta, $generazione, true))->toBeFalse($caso)
            ->and(copieScritte())->toBe([], $caso);
    }

    expect($pagine->store(Request::create(SITO.'/locali', 'GET'), $scheletro(''), $citta, $generazione, true))->toBeTrue()
        ->and(copieScritte())->toBe(['https/incitta.test/t-system/c-nd/locali/index.html']);

    $html = html_entity_decode((string) file_get_contents(copia('t-system/c-nd/locali/index.html')), ENT_QUOTES);

    expect($html)->toContain("'sha256-".base64_encode(hash('sha256', 'window.tema = 1;', true))."'")
        ->and($html)->toContain(SITO.'/build/')
        ->and($html)->not->toContain('nonce=')
        ->and($html)->not->toContain("'sha256-".base64_encode(hash('sha256', '{}', true))."'");
});

it('separa le varianti di tema e consenso come le legge il web server', function (): void {
    $accettata = sceltaAccettata();
    $variante = StaticPages::consentVariant($accettata);

    visita('/eventi', ['incitta_appearance' => 'dark']);
    visita('/eventi', ['incitta_appearance' => 'light', StaticPages::CONSENT_COOKIE => $variante], ['consenso' => $accettata->encode()]);

    expect($variante)->toMatch('/\A[A-Za-z0-9-]+\.[01]+\z/')
        ->and(copieScritte())->toBe([
            'https/incitta.test/t-dark/c-nd/eventi/index.html',
            'https/incitta.test/t-light/c-'.$variante.'/eventi/index.html',
        ]);
});

it('non scrive niente quando la variante del web server e quella di Laravel non coincidono', function (array $chiari, array $cifrati): void {
    visita('/eventi', $chiari, $cifrati)->assertOk();

    expect(copieScritte())->toBe([]);
})->with([
    'consenso senza il cookie in chiaro' => [[], ['consenso' => 'scelta']],
    'cookie in chiaro senza consenso vero' => [[StaticPages::CONSENT_COOKIE => '2026-08-31.11'], []],
    'cookie in chiaro di un\'altra scelta' => fn () => [[StaticPages::CONSENT_COOKIE => '2020-01-01.11'], ['consenso' => sceltaAccettata()->encode()]],
    'tema doppio' => [['incitta_appearance' => 'qualcosa; incitta_appearance=dark'], []],
]);

it('lascia a PHP le pagine con gli script del consenso, e toglie le copie quando cambiano', function (): void {
    $accettata = sceltaAccettata();
    $variante = (string) StaticPages::consentVariant($accettata);

    visita('/eventi', [StaticPages::CONSENT_COOKIE => $variante], ['consenso' => $accettata->encode()]);
    expect(copieScritte())->toBe(['https/incitta.test/t-system/c-'.$variante.'/eventi/index.html']);

    /* Uno script scritto dal pannello può caricarne altri da chissà dove:
       una `script-src` per impronte e indirizzi non lo descrive. */
    ConsentScript::query()->create(['name' => 'Statistiche', 'category' => ConsentCategory::Statistics, 'code' => 'window.contatore = 1;', 'enabled' => true]);
    expect(copieScritte())->toBe([]);

    visita('/eventi', [StaticPages::CONSENT_COOKIE => $variante], ['consenso' => $accettata->encode()])->assertOk();
    visita('/eventi', [StaticPages::CONSENT_COOKIE => $variante], ['consenso' => $accettata->encode()])->assertOk();
    visita('/eventi')->assertOk();

    expect(copieScritte())->toBe(['https/incitta.test/t-system/c-nd/eventi/index.html']);
});

it('non scrive copie per chi è collegato, ha un messaggio o un cookie che esclude', function (): void {
    $this->actingAs(User::factory()->create());
    visita('/eventi')->assertOk();
    auth()->logout();

    $this->withSession(['status' => 'Fatto', '_flash' => ['new' => ['status'], 'old' => []]]);
    visita('/eventi')->assertOk();
    $this->flushSession();

    visita('/eventi', [StaticPages::DYNAMIC_COOKIE => '1'])->assertOk();
    visita('/eventi', ['remember_web_59ba36addc2b2f9401580f014c7f58ea4e30989d' => 'x'])->assertOk();
    visita('/eventi', ['incitta_location' => 'x'])->assertOk();

    expect(copieScritte())->toBe([]);
});

it('non scrive copie per query string, intestazioni, host e pagine fuori dalle regole', function (string $percorso, array $intestazioni): void {
    visita($percorso, [], [], $intestazioni);

    expect(copieScritte())->toBe([]);
})->with([
    'filtro' => ['/eventi?category=musica', []],
    'pagina 1' => ['/eventi?page=1', []],
    'tracciamento' => ['/eventi?utm_source=newsletter', []],
    'json' => ['/eventi', ['Accept' => 'application/json']],
    'X-Requested-With' => ['/eventi', ['X-Requested-With' => 'fetch']],
    'Authorization' => ['/eventi', ['Authorization' => 'Bearer x']],
    'maiuscole' => ['/Eventi', []],
]);

it('non scrive copie per un host diverso da quello di APP_URL né per la scheda evento', function (): void {
    test()->call('GET', 'https://altro.test/eventi', [], [], [], ['HTTP_COOKIE' => '']);
    $data = occurrenceAtLocal($this->city, $this->category, '2026-11-21 21:00');
    visita('/eventi/'.$data->event->slug);

    expect(copieScritte())->toBe([]);
});

it('a copie spente non scrive niente, e la potatura svuota la cartella', function (): void {
    visita('/eventi');
    expect(copieScritte())->not->toBeEmpty();

    config()->set('page_cache.static.enabled', false);
    visita('/');
    $this->artisan('page-cache:static')->assertSuccessful();

    expect(copieScritte())->toBe([])
        ->and(is_dir($this->pubblica.'/pagine-statiche'))->toBeFalse();
});

it('page-cache:warm tiene fresche anche le copie statiche delle pagine più viste', function (): void {
    URL::forceRootUrl(SITO);
    URL::forceScheme('https');

    $this->artisan('page-cache:warm')->assertSuccessful();

    expect(copieScritte())->toContain('https/incitta.test/t-system/c-nd/index.html')
        ->and(copieScritte())->toContain('https/incitta.test/t-system/c-nd/eventi/index.html');
});

it('toglie le copie della città alla pubblicazione, subito, e ne scrive di nuove', function (): void {
    visita('/eventi');
    visita('/');
    expect(copieScritte())->toHaveCount(2);

    ContentVersion::bump($this->city);

    expect(copieScritte())->toBe([]);

    visita('/eventi')->assertHeader('X-Page-Cache', 'miss');
    expect(copieScritte())->toBe(['https/incitta.test/t-system/c-nd/eventi/index.html']);
});

it('non scrive una copia disegnata con una generazione che nel frattempo è cambiata', function (): void {
    $pagine = app(StaticPages::class);
    $request = Request::create(SITO.'/eventi', 'GET');
    $vecchia = $pagine->generation((int) $this->city->getKey());
    ContentVersion::bump($this->city);

    expect($pagine->store($request, '<html><meta charset="utf-8"></html>', (int) $this->city->getKey(), $vecchia, true))->toBeFalse()
        ->and(copieScritte())->toBe([]);
});

it('a mezzanotte la potatura toglie le copie del giorno prima', function (): void {
    visita('/eventi');
    $this->artisan('page-cache:static')->assertSuccessful();
    expect(copieScritte())->toHaveCount(1);

    freezeLocal($this->city, '2026-11-21 00:00');
    $this->artisan('page-cache:static')->assertSuccessful();

    expect(copieScritte())->toBe([]);
});

it('la potatura toglie le copie oltre il TTL e tiene il totale sotto il tetto', function (): void {
    visita('/eventi');
    $vecchia = copia('t-system/c-nd/eventi/index.html');
    touch($vecchia, CarbonImmutable::now()->subMinutes(config()->integer('page_cache.ttl_minutes') + 1)->getTimestamp());

    config()->set('page_cache.static.max_megabytes', 1);
    $cartella = copia('t-system/c-nd/locali');
    mkdir($cartella, 0o755, true);
    foreach (range(1, 4) as $n) {
        file_put_contents($cartella.'/pagina-'.($n + 1).'.html', str_repeat('x', 400 * 1024));
        touch($cartella.'/pagina-'.($n + 1).'.html', CarbonImmutable::now()->subMinutes(10 - $n)->getTimestamp());
    }

    $this->artisan('page-cache:static')->assertSuccessful();

    /* 1,6 MB contro un tetto di 1 MB: restano le due più recenti (0,8 MB). */
    expect(file_exists($vecchia))->toBeFalse()
        ->and(copieScritte())->toBe([
            'https/incitta.test/t-system/c-nd/locali/pagina-4.html',
            'https/incitta.test/t-system/c-nd/locali/pagina-5.html',
        ]);

    /* E oltre il tetto non si scrive più finché la potatura non ha fatto posto. */
    Cache::forever('pagine-statiche:byte', 2 * 1024 * 1024);
    visita('/');
    expect(file_exists(copia('t-system/c-nd/index.html')))->toBeFalse();
});

it('un errore di scrittura non tocca la risposta', function (): void {
    file_put_contents($this->pubblica.'/pagine-statiche', 'un file al posto della cartella');

    visita('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'miss');
    visita('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'hit');
});

it('dà alla pagina statica sponsorizzazioni e gettoni freschi a ogni visita, senza sessione', function (): void {
    $date = occurrenceAtLocal($this->city, $this->category, '2026-11-21 21:00');
    $campagna = Sponsorship::factory()->placement(SponsorshipPlacement::ListTop)->create([
        'city_id' => $this->city->getKey(),
        'event_id' => $date->event_id,
    ]);
    Artisan::call('sponsorships:plan');

    visita('/eventi')->assertOk();
    $html = (string) file_get_contents(copia('t-system/c-nd/eventi/index.html'));

    /* Nessun gettone nel file: un gettone vale una visualizzazione sola. */
    expect($html)->not->toMatch('/data-sponsorship-token="v1\./')
        ->and($html)->not->toMatch('/data-sponsorship-opportunity-token="o1\./')
        ->and($html)->toContain('<!-- page-cache-sponsor:start -->');

    preg_match('/<meta name="pagina-statica-frammenti" content="([^"]+)">/', $html, $meta);
    $descrittore = html_entity_decode($meta[1] ?? '');
    expect(StaticPageDescriptor::verify($descrittore))->not->toBeNull();

    $prima = $this->call('GET', SITO.'/pagina/frammenti?d='.rawurlencode($descrittore))->assertOk();
    $seconda = $this->call('GET', SITO.'/pagina/frammenti?d='.rawurlencode($descrittore))->assertOk();

    expect($prima->headers->getCookies())->toBe([])
        ->and($prima->headers->get('Cache-Control'))->toContain('no-store')
        ->and($prima->json('slots'))->toHaveCount(1)
        ->and($prima->json('slots.0.html'))->toContain('data-sponsorship="'.$campagna->getKey().'"')
        ->and($prima->json('slots.0.occurrence'))->toBe((int) $date->getKey());

    preg_match('/data-sponsorship-token="([^"]+)"/', (string) $prima->json('slots.0.html'), $uno);
    preg_match('/data-sponsorship-token="([^"]+)"/', (string) $seconda->json('slots.0.html'), $due);

    expect(app(ImpressionToken::class)->verify($uno[1], CarbonImmutable::now()))->not->toBeNull()
        ->and($uno[1])->not->toBe($due[1]);
});

it('rifiuta un descrittore alterato o scaduto', function (): void {
    $valido = StaticPageDescriptor::sign(['c' => (int) $this->city->getKey(), 'x' => CarbonImmutable::now()->addHour()->getTimestamp(), 'l' => [], 's' => [], 't' => ['1:home_hero'], 'o' => []]);
    $scaduto = StaticPageDescriptor::sign(['c' => (int) $this->city->getKey(), 'x' => CarbonImmutable::now()->subMinute()->getTimestamp(), 'l' => [], 's' => [], 't' => [], 'o' => []]);
    [$corpo, $firma] = explode('.', $valido);
    $altro = rtrim(strtr(base64_encode((string) json_encode(['c' => (int) $this->city->getKey(), 'x' => CarbonImmutable::now()->addHour()->getTimestamp(), 'l' => [], 's' => [], 't' => ['99:home_hero'], 'o' => []])), '+/', '-_'), '=');

    $this->get(SITO.'/pagina/frammenti?d='.rawurlencode($valido))->assertOk()->assertJsonCount(1, 'tokens');
    $this->get(SITO.'/pagina/frammenti?d='.rawurlencode($altro.'.'.$firma))->assertStatus(422);
    $this->get(SITO.'/pagina/frammenti?d='.rawurlencode($scaduto))->assertStatus(422);
    $this->get(SITO.'/pagina/frammenti?d=qualunque')->assertStatus(422);
});

it('dà il token CSRF della sessione a chi lo chiede da una pagina statica', function (): void {
    $risposta = $this->get(SITO.'/sessione/token')->assertOk();

    expect($risposta->json('token'))->toBe(session()->token())
        ->and($risposta->headers->get('Cache-Control'))->toContain('no-store');
});

it('accende il cookie di PHP per chi è collegato o ha un messaggio, e lo spegne dopo', function (): void {
    $nomi = fn (TestResponse $r): array => collect($r->headers->getCookies())
        ->mapWithKeys(fn ($c) => [$c->getName() => $c->getValue() === '' ? null : $c->getValue()])->all();

    $this->actingAs(User::factory()->create());
    expect($nomi($this->get(SITO.'/eventi')))->toHaveKey(StaticPages::DYNAMIC_COOKIE, '1');
    auth()->logout();

    /* Un modulo che lascia una conferma e rimanda indietro: la pagina dopo
       la deve disegnare PHP, che la mostra. */
    $invio = $this->from(SITO.'/eventi')->post(SITO.'/consenso', ['action' => 'reject_all'])->assertRedirect();
    expect($nomi($invio))->toHaveKey(StaticPages::DYNAMIC_COOKIE, '1');
    $this->flushSession();

    /* E quando non serve più si spegne. */

    expect($nomi(visita('/eventi', [StaticPages::DYNAMIC_COOKIE => '1'])))->toHaveKey(StaticPages::DYNAMIC_COOKIE, null)
        ->and($nomi(visita('/eventi')))->not->toHaveKey(StaticPages::DYNAMIC_COOKIE);
});

it('tiene il cookie in chiaro del consenso allineato alla scelta vera', function (): void {
    $nomi = fn (TestResponse $r): array => collect($r->headers->getCookies())
        ->mapWithKeys(fn ($c) => [$c->getName() => $c->getValue() === '' ? null : $c->getValue()])->all();

    $scelta = $nomi($this->post(SITO.'/consenso', ['action' => 'accept_all']));
    expect($scelta[StaticPages::CONSENT_COOKIE] ?? null)->toBe(StaticPages::consentVariant(sceltaAccettata()));

    $revoca = $nomi(visita('/eventi', [StaticPages::CONSENT_COOKIE => (string) StaticPages::consentVariant(sceltaAccettata())]));
    expect($revoca)->toHaveKey(StaticPages::CONSENT_COOKIE, null);
});

it('a copie spente non scrive nessuno dei due cookie: il sito manda gli stessi cookie di prima', function (): void {
    config()->set('page_cache.static.enabled', false);
    $nomi = fn (TestResponse $r): array => collect($r->headers->getCookies())->map->getName()->all();

    $this->actingAs(User::factory()->create());
    $collegato = $nomi($this->get(SITO.'/eventi')->assertOk());
    auth()->logout();
    $scelta = $nomi($this->post(SITO.'/consenso', ['action' => 'accept_all']));

    expect($collegato)->not->toContain(StaticPages::DYNAMIC_COOKIE)
        ->and($collegato)->not->toContain(StaticPages::CONSENT_COOKIE)
        ->and($scelta)->toContain('consenso')
        ->and($scelta)->not->toContain(StaticPages::DYNAMIC_COOKIE)
        ->and($scelta)->not->toContain(StaticPages::CONSENT_COOKIE);
});

it('i pannelli danno il cookie di PHP a chi è collegato, anche se non passano dal gruppo web', function (): void {
    (new RolesAndPermissionsSeeder)->run();
    $persona = User::factory()->create();
    $persona->assignRole(UserRole::Admin->value);
    $persona->assignRole(UserRole::VenueOwner->value);
    $locale = Venue::factory()->approved()->create(['city_id' => $this->city->id]);
    $persona->venues()->attach($locale, ['role' => VenueRole::Owner->value, 'invited_at' => now(), 'accepted_at' => now()]);
    $organizzazione = Organizer::create(['name' => 'Suoni in città', 'city_id' => $this->city->id, 'is_active' => true, 'owner_id' => $persona->id]);

    foreach (['/admin', '/gestione/'.$locale->slug, '/organizza/'.$organizzazione->slug] as $pannello) {
        $risposta = $this->actingAs($persona)->get(SITO.$pannello)->assertOk();
        $cookie = collect($risposta->headers->getCookies())->first(fn ($c): bool => $c->getName() === StaticPages::DYNAMIC_COOKIE);

        expect($cookie)->not->toBeNull($pannello)
            ->and($cookie?->getValue())->toBe('1')
            ->and($cookie?->isHttpOnly())->toBeTrue();
    }
});

it('mette i due cookie nel registro dei cookie tecnici dell\'informativa', function (): void {
    $this->seed(CookieDeclarationSeeder::class);

    $righe = CookieDeclaration::query()->whereIn('name', [StaticPages::DYNAMIC_COOKIE, StaticPages::CONSENT_COOKIE])->get();

    expect($righe)->toHaveCount(2)
        ->and($righe->every(fn (CookieDeclaration $riga): bool => $riga->category === ConsentCategory::Necessary))->toBeTrue();
});
