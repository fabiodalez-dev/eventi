<?php

declare(strict_types=1);

use App\Services\Cache\StaticPages;
use App\Support\ContentVersion;
use Carbon\Carbon;
use Illuminate\Filesystem\Filesystem;
use Illuminate\Support\Facades\Cache;

/*
 * Le regole di `public/.htaccess` per le pagine statiche, provate con un
 * Apache vero (issue #160).
 *
 * Il file è lo stesso del repository, copiato così com'è in una radice
 * temporanea; le copie le scrive l'applicazione con richieste vere. Al posto
 * di PHP c'è un `index.php` che Apache, senza interprete, restituisce come
 * testo: «FRONT-CONTROLLER» vuol dire «questa richiesta sarebbe andata a
 * Laravel».
 *
 * In produzione il server è LiteSpeed, che legge le stesse regole ma non è
 * Apache: questo test non lo sostituisce. La verifica sul server con `curl`
 * è in docs/RUNBOOK.md, «Pagine statiche». Senza Apache sulla macchina
 * (`httpd` di Homebrew o `apache2` di Debian con i moduli) il test si salta e
 * lo dice.
 */

/** @return array{binary: string, modules: string}|null */
function apacheDisponibile(): ?array
{
    foreach ([
        ['/opt/homebrew/bin/httpd', '/opt/homebrew/lib/httpd/modules'],
        ['/usr/local/bin/httpd', '/usr/local/lib/httpd/modules'],
        ['/usr/sbin/apache2', '/usr/lib/apache2/modules'],
        ['/usr/sbin/httpd', '/usr/lib64/httpd/modules'],
    ] as [$binary, $modules]) {
        if (is_executable($binary) && is_file($modules.'/mod_rewrite.so') && is_file($modules.'/mod_headers.so')) {
            return ['binary' => $binary, 'modules' => $modules];
        }
    }

    return null;
}

function portaLibera(): int
{
    $socket = stream_socket_server('tcp://127.0.0.1:0');
    $porta = (int) substr((string) stream_socket_get_name($socket, false), strrpos((string) stream_socket_get_name($socket, false), ':') + 1);
    fclose($socket);

    return $porta;
}

/**
 * Una richiesta all'Apache di prova.
 *
 * @param  array<string, string>  $intestazioni
 * @return array{status: int, headers: array<string, string>, body: string}
 */
function adApache(string $percorso, array $intestazioni = [], string $metodo = 'GET'): array
{
    $righe = [];
    foreach ($intestazioni as $nome => $valore) {
        $righe[] = $nome.': '.$valore;
    }

    $contesto = stream_context_create([
        'http' => [
            'method' => $metodo,
            'header' => implode("\r\n", $righe),
            'ignore_errors' => true,
            'follow_location' => 0,
            'timeout' => 10,
        ],
        /* Il certificato del test HTTPS è fatto al momento. */
        'ssl' => ['verify_peer' => false, 'verify_peer_name' => false],
    ]);

    $corpo = (string) @file_get_contents(test()->base.$percorso, false, $contesto);
    $risposta = $http_response_header ?? [];
    preg_match('#^HTTP/\S+\s+(\d{3})#', $risposta[0] ?? '', $stato);
    $headers = [];
    foreach (array_slice($risposta, 1) as $riga) {
        [$nome, $valore] = array_pad(explode(':', $riga, 2), 2, '');
        $headers[strtolower(trim($nome))] = trim($valore);
    }

    return ['status' => (int) ($stato[1] ?? 0), 'headers' => $headers, 'body' => $corpo];
}

/**
 * Scrive la configurazione di Apache e ne avvia uno, su una porta nuova, in
 * HTTP o in HTTPS con un certificato fatto al momento. Il `.htaccess` è
 * quello del repository, o quello passato. Quelli avviati prima restano
 * accesi (sulla loro porta) fino alla fine del test.
 */
function avviaApache(bool $https = false, ?string $htaccess = null): void
{
    $test = test();
    $test->porta = portaLibera();
    $conf = $test->cartella.'/httpd-'.$test->porta.'.conf';
    $radice = $test->cartella.'/radice';
    $moduli = $test->moduli;
    $mpm = is_file($moduli.'/mod_mpm_prefork.so') ? 'mpm_prefork' : 'mpm_event';
    $caricati = [];
    foreach ([$mpm, 'authz_core', 'unixd', 'mime', 'dir', 'rewrite', 'headers', ...($https ? ['socache_shmcb', 'ssl'] : [])] as $modulo) {
        if (is_file($moduli.'/mod_'.$modulo.'.so')) {
            $caricati[] = sprintf('LoadModule %s_module "%s/mod_%s.so"', $modulo, $moduli, $modulo);
        }
    }

    $ssl = [];
    if ($https) {
        exec('openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=127.0.0.1'
            .' -keyout '.escapeshellarg($test->cartella.'/chiave.pem')
            .' -out '.escapeshellarg($test->cartella.'/certificato.pem').' 2>&1', $uscita, $codice);
        expect($codice)->toBe(0, implode("\n", $uscita));
        $ssl = ['SSLEngine on', 'SSLCertificateFile "'.$test->cartella.'/certificato.pem"', 'SSLCertificateKeyFile "'.$test->cartella.'/chiave.pem"'];
    }

    file_put_contents($radice.'/.htaccess', $htaccess ?? (string) file_get_contents(base_path('public/.htaccess')));
    file_put_contents($conf, implode("\n", [
        'ServerRoot "'.$test->cartella.'"',
        'Listen 127.0.0.1:'.$test->porta,
        ...$caricati,
        'PidFile "'.$test->cartella.'/log/httpd-'.$test->porta.'.pid"',
        'ErrorLog "'.$test->cartella.'/log/error-'.$test->porta.'.log"',
        'ServerName 127.0.0.1',
        'TypesConfig /dev/null',
        'AddType text/html .html',
        'DocumentRoot "'.$radice.'"',
        '<Directory "'.$radice.'">',
        '    AllowOverride All',
        '    Require all granted',
        '</Directory>',
        'DirectoryIndex index.php',
        ...$ssl,
        '',
    ]));

    $test->base = ($https ? 'https' : 'http').'://127.0.0.1:'.$test->porta;
    config()->set('app.url', $test->base);
    exec(escapeshellarg($test->apache).' -f '.escapeshellarg($conf).' -k start 2>&1', $uscita, $codice);
    expect($codice)->toBe(0, implode("\n", $uscita));
    $test->avviati = [...$test->avviati, $conf];
}

beforeEach(function (): void {
    $apache = apacheDisponibile();

    if ($apache === null) {
        $this->markTestSkipped('Apache con mod_rewrite e mod_headers non è installato: le regole di .htaccess non si possono provare qui.');
    }

    $this->avviati = [];
    $this->cartella = sys_get_temp_dir().'/pagine-statiche-apache-'.bin2hex(random_bytes(6));
    $radice = $this->cartella.'/radice';
    mkdir($radice, 0o755, true);
    mkdir($this->cartella.'/log', 0o755, true);
    file_put_contents($radice.'/index.php', 'FRONT-CONTROLLER');
    symlink(base_path('public/build'), $radice.'/build');

    $this->apache = $apache['binary'];
    $this->moduli = $apache['modules'];
    avviaApache();

    config()->set('page_cache.enabled', true);
    config()->set('page_cache.static.enabled', true);
    Cache::flush();
    $this->app->usePublicPath($radice);

    $this->city = testCity();
    freezeLocal($this->city, '2026-11-20 10:00');
    occurrenceAtLocal($this->city, testCategory(), '2026-11-20 21:30');
});

afterEach(function (): void {
    Carbon::setTestNow();

    if (isset($this->apache)) {
        foreach ($this->avviati as $conf) {
            exec(escapeshellarg($this->apache).' -f '.escapeshellarg($conf).' -k stop 2>&1');
        }
        (new Filesystem)->deleteDirectory($this->cartella);
    }
});

/** Una visita all'applicazione con l'intestazione `Cookie` grezza, come la manda un browser. */
function aLaravel(string $percorso, string $cookie = ''): void
{
    $chiari = [];
    foreach (array_filter(explode('; ', $cookie)) as $coppia) {
        [$nome, $valore] = explode('=', $coppia, 2);
        $chiari[$nome] = $valore;
    }

    test()->call('GET', test()->base.$percorso, [], $chiari, [], ['HTTP_COOKIE' => $cookie])->assertOk();
}

it('serve le copie senza PHP, con le intestazioni della pagina, e solo alla variante giusta', function (): void {
    /* A cartella vuota le regole non fanno niente. */
    expect(adApache('/eventi')['body'])->toBe('FRONT-CONTROLLER');

    aLaravel('/eventi');
    aLaravel('/');
    aLaravel('/eventi?page=2');
    aLaravel('/eventi', 'incitta_appearance=dark');

    $copia = (string) file_get_contents(public_path('pagine-statiche/http/127.0.0.1:'.$this->porta.'/t-system/c-nd/eventi/index.html'));
    $statica = adApache('/eventi');

    expect($statica['status'])->toBe(200)
        ->and($statica['body'])->toBe($copia)
        ->and($statica['headers']['x-page-cache'] ?? null)->toBe('static')
        ->and($statica['headers']['content-type'] ?? null)->toBe('text/html; charset=utf-8')
        ->and($statica['headers']['cache-control'] ?? null)->toBe('no-cache, private')
        ->and($statica['headers']['x-content-type-options'] ?? null)->toBe('nosniff')
        ->and($statica['headers']['x-frame-options'] ?? null)->toBe('SAMEORIGIN')
        ->and($statica['headers']['referrer-policy'] ?? null)->toBe(config('security.referrer_policy'))
        ->and($statica['headers']['permissions-policy'] ?? null)->toBe(config('security.permissions_policy'))
        ->and($statica['headers']['content-security-policy'] ?? null)->toBe(config('security.csp').'; '.config('security.worker_src'))
        ->and($statica['headers'])->not->toHaveKey('set-cookie')
        ->and($statica['body'])->toContain('<meta http-equiv="Content-Security-Policy"');

    expect(adApache('/')['headers']['x-page-cache'] ?? null)->toBe('static')
        ->and(adApache('/eventi?page=2')['headers']['x-page-cache'] ?? null)->toBe('static')
        ->and(adApache('/eventi?utm_source=newsletter&fbclid=x')['body'])->toBe($copia)
        ->and(adApache('/eventi', ['Cookie' => 'altro=1; incitta_appearance=dark'])['body'])
        ->toBe(file_get_contents(public_path('pagine-statiche/http/127.0.0.1:'.$this->porta.'/t-dark/c-nd/eventi/index.html')))
        ->and(adApache('/eventi', [], 'HEAD')['headers']['x-page-cache'] ?? null)->toBe('static');
});

it('manda a PHP tutto ciò che non corrisponde esattamente a una copia', function (string $percorso, array $intestazioni, string $metodo): void {
    aLaravel('/eventi');
    expect(adApache('/eventi')['headers']['x-page-cache'] ?? null)->toBe('static');

    $risposta = adApache($percorso, $intestazioni, $metodo);

    expect($risposta['body'])->toBe('FRONT-CONTROLLER')
        ->and($risposta['headers'])->not->toHaveKey('x-page-cache');
})->with([
    'POST' => ['/eventi', [], 'POST'],
    'collegato o con un messaggio' => ['/eventi', ['Cookie' => StaticPages::DYNAMIC_COOKIE.'=1'], 'GET'],
    'ricordami' => ['/eventi', ['Cookie' => 'remember_web_59ba36addc2b2f9401580f014c7f58ea4e30989d=x'], 'GET'],
    'posizione ricordata' => ['/eventi', ['Cookie' => 'incitta_location=x'], 'GET'],
    'consenso senza variante' => ['/eventi', ['Cookie' => 'consenso=x'], 'GET'],
    'altra variante del consenso' => ['/eventi', ['Cookie' => 'consenso=x; '.StaticPages::CONSENT_COOKIE.'=2026-08-31.11'], 'GET'],
    'tema senza copia' => ['/eventi', ['Cookie' => 'incitta_appearance=light'], 'GET'],
    'filtro' => ['/eventi?category=musica', [], 'GET'],
    'pagina senza copia' => ['/eventi?page=3', [], 'GET'],
    'ricerca' => ['/eventi?q=jazz', [], 'GET'],
    'json' => ['/eventi', ['Accept' => 'application/json'], 'GET'],
    'X-Requested-With' => ['/eventi', ['X-Requested-With' => 'fetch'], 'GET'],
    'Authorization' => ['/eventi', ['Authorization' => 'Bearer x'], 'GET'],
    'maiuscole' => ['/Eventi', [], 'GET'],
]);

it('non apre la cartella da fuori, né come file né come elenco, comunque si scriva l\'indirizzo', function (string $prefisso): void {
    aLaravel('/eventi');
    $copia = '/http/127.0.0.1:'.$this->porta.'/t-system/c-nd/eventi/index.html';

    /* Il file c'è e l'indirizzo giusto lo riceve. */
    expect(adApache('/eventi')['headers']['x-page-cache'] ?? null)->toBe('static');

    foreach ([$prefisso.$copia, $prefisso.'/', $prefisso] as $percorso) {
        $risposta = adApache($percorso);

        expect($risposta['status'])->toBe(403, $percorso)
            ->and($risposta['body'])->not->toContain('<html data-pagina-statica');
    }
})->with([
    'diretto' => ['/pagine-statiche'],
    'lettera codificata' => ['/%70agine-statiche'],
    'punto' => ['/./pagine-statiche'],
    'risalita' => ['/eventi/../pagine-statiche'],
    'doppia barra' => ['//pagine-statiche'],
    'maiuscole' => ['/PAGINE-STATICHE'],
]);

it('a sito in manutenzione manda tutto a PHP, e riprende a servire le copie quando riapre', function (): void {
    aLaravel('/eventi');
    expect(adApache('/eventi')['headers']['x-page-cache'] ?? null)->toBe('static');

    /* `artisan down` scrive `storage/framework/down`, accanto a `public/`:
       qui accanto alla radice di Apache. */
    mkdir($this->cartella.'/storage/framework', 0o755, true);
    file_put_contents($this->cartella.'/storage/framework/down', '{}');

    expect(adApache('/eventi')['body'])->toBe('FRONT-CONTROLLER')
        ->and(adApache('/')['body'])->toBe('FRONT-CONTROLLER');

    unlink($this->cartella.'/storage/framework/down');
    expect(adApache('/eventi')['headers']['x-page-cache'] ?? null)->toBe('static');
});

it('manda l\'HSTS con le copie servite in HTTPS, anche senza il secondo giro delle regole, e mai in HTTP', function (): void {
    if (! is_file($this->moduli.'/mod_ssl.so') || ! is_file($this->moduli.'/mod_socache_shmcb.so') || trim((string) shell_exec('command -v openssl')) === '') {
        $this->markTestSkipped('Per l\'HTTPS servono mod_ssl, mod_socache_shmcb e openssl.');
    }

    $hsts = 'max-age=31536000; includeSubDomains';

    /* In HTTP (in locale, in CI) l'intestazione non c'è. */
    aLaravel('/eventi');
    expect(adApache('/eventi')['headers']['x-page-cache'] ?? null)->toBe('static')
        ->and(adApache('/eventi')['headers'])->not->toHaveKey('strict-transport-security');

    avviaApache(https: true);
    aLaravel('/eventi');
    $statica = adApache('/eventi');

    expect($statica['headers']['x-page-cache'] ?? null)->toBe('static')
        ->and($statica['headers']['strict-transport-security'] ?? null)->toBe($hsts);

    /* Un server che applica le regole una volta sola, senza ripassarle dopo
       la riscrittura: qui lo si imita togliendo le righe del secondo giro,
       quelle che riconoscono una copia dal suo percorso. */
    $senzaSecondoGiro = preg_replace('/^\s*RewriteRule \^pagine-statiche\/\S* - \[E=[^\]]*\]\n/m', '', (string) file_get_contents(base_path('public/.htaccess')));
    expect($senzaSecondoGiro)->not->toBe(file_get_contents(base_path('public/.htaccess')));

    avviaApache(https: true, htaccess: $senzaSecondoGiro);
    aLaravel('/eventi');
    $statica = adApache('/eventi');

    expect($statica['body'])->toContain('<html data-pagina-statica')
        ->and($statica['headers']['strict-transport-security'] ?? null)->toBe($hsts);
});

it('dopo una pubblicazione la pagina torna a PHP finché non si riscrive', function (): void {
    aLaravel('/eventi');
    expect(adApache('/eventi')['headers']['x-page-cache'] ?? null)->toBe('static');

    ContentVersion::bump($this->city);
    expect(adApache('/eventi')['body'])->toBe('FRONT-CONTROLLER');

    aLaravel('/eventi');
    expect(adApache('/eventi')['headers']['x-page-cache'] ?? null)->toBe('static');

    config()->set('page_cache.static.enabled', false);
    $this->artisan('page-cache:static')->assertSuccessful();
    expect(adApache('/eventi')['body'])->toBe('FRONT-CONTROLLER');
});
