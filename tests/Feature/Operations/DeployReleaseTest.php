<?php

declare(strict_types=1);

use App\Support\Health\MaintenanceModeCheck;
use App\Support\HostingHtaccess;
use App\Support\ReleaseFailure;
use Illuminate\Contracts\Process\ProcessResult;
use Illuminate\Filesystem\Filesystem;
use Illuminate\Process\PendingProcess;
use Illuminate\Support\Facades\Http;
use Illuminate\Support\Facades\Process;
use Illuminate\Support\Sleep;
use Spatie\Health\Enums\Status;

/**
 * Cosa fa il rilascio quando un passo fallisce.
 *
 * Git, composer, tar e artisan sono sostituiti da un server finto che tiene
 * tre cose: il commit in uso, se il sito è in manutenzione, e l'elenco dei
 * comandi ricevuti. Ogni test fa fallire un passo e guarda dove si ritrova il
 * sito: aperto sul codice di prima, oppure chiuso — ma solo dalle migrazioni
 * in poi, o quando il ripristino stesso non riesce.
 *
 * Che `git reset --keep` e i due elenchi di git facciano davvero ciò che qui
 * si dà per buono lo prova `tests/Unit/ReleaseRollbackTest.php`, con un
 * repository vero.
 */
final class FintoServerDiRilascio
{
    public string $head;

    /** @var list<string> */
    public array $comandi = [];

    /** @var list<string> */
    public array $righe = [];

    /** @var array<string, int> Quante volte far fallire un comando, per etichetta. */
    public array $guasti = [];

    public string $nonTracciati = '';

    public string $inArrivo = "A\0app/Nuovo.php\0A\0database/migrations/2026_12_02_000000_nuova.php\0";

    public string $modificheTracciate = '';

    /** Un allineamento fallito che lascia file scritti a metà. */
    public bool $allineamentoSporca = false;

    /** Se `bootstrap/cache/config.php` esiste: `composer install` lo toglie, `optimize` lo rifà. */
    public bool $cacheDellaConfigurazione = false;

    /** Lo stato della cache della configurazione quando il sito riapre. */
    public ?bool $cacheAllaRiapertura = null;

    /** Main riscritto: il commit da rilasciare non discende da quello in uso. */
    public bool $nonDiscende = false;

    /**
     * `public/.htaccess` com'è nel commit in uso (`git show HEAD:public/.htaccess`).
     * Se non è vuoto, `git status` confronta con lui il file sul disco.
     */
    public string $htaccessVersionato = '';

    /** `public/.htaccess` nel commit in arrivo, se il commit lo cambia. */
    public ?string $htaccessInArrivo = null;

    /** Il file versionato di prima, per `git reset` dopo un allineamento riuscito. */
    private ?string $htaccessDiPrima = null;

    public function __construct(
        public readonly string $prima,
        public readonly string $dopo,
        public readonly string $asset,
        private readonly string $storage,
    ) {
        $this->head = $prima;
    }

    public function __invoke(PendingProcess $processo): ProcessResult
    {
        /** @var list<string> $comando */
        $comando = (array) $processo->command;
        $etichetta = $this->etichetta($comando);

        $this->comandi[] = $etichetta;
        $this->righe[] = implode(' ', $comando);

        if (($this->guasti[$etichetta] ?? 0) > 0) {
            $this->guasti[$etichetta]--;

            if ($etichetta === 'git merge' && $this->allineamentoSporca) {
                $this->modificheTracciate = 'M app/Models/Event.php';
            }

            return Process::result(errorOutput: 'guasto finto: '.$etichetta, exitCode: 1);
        }

        if ($etichetta === 'git merge-base' && $this->nonDiscende) {
            return Process::result(exitCode: 1);
        }

        /* Come git: un file modificato che il commit in arrivo cambia non si
           sovrascrive. */
        if ($etichetta === 'git merge' && $this->htaccessInArrivo !== null && $this->htaccessSporco()) {
            return Process::result(errorOutput: "error: Your local changes to the following files would be overwritten by merge:\n\tpublic/.htaccess", exitCode: 1);
        }

        return Process::result(output: $this->effetto($etichetta, $comando));
    }

    /** I comandi che cambiano qualcosa, nell'ordine in cui sono arrivati. */
    public function passi(): array
    {
        return array_values(array_filter(
            $this->comandi,
            static fn (string $c): bool => ! str_starts_with($c, 'git rev-parse')
                && ! in_array($c, ['git fetch', 'git log', 'git show', 'git ls-tree', 'git status', 'git ls-files', 'git diff', 'git merge-base'], true),
        ));
    }

    public function htaccess(): string
    {
        return (string) @file_get_contents(public_path('.htaccess'));
    }

    private function htaccessSporco(): bool
    {
        return $this->htaccessVersionato !== '' && $this->htaccess() !== $this->htaccessVersionato;
    }

    public function dimentica(): void
    {
        $this->comandi = [];
        $this->righe = [];
    }

    /** @param  list<string>  $comando */
    private function etichetta(array $comando): string
    {
        if (($comando[1] ?? '') === 'artisan') {
            return 'artisan '.$comando[2];
        }

        if (($comando[2] ?? '') === 'install') {
            return 'composer install';
        }

        if ($comando[0] === 'tar') {
            return match ($comando[1]) {
                '-czf' => 'tar copia degli asset',
                '-xf' => 'tar installa gli asset',
                '-xzf' => 'tar ripristina gli asset',
                default => 'tar',
            };
        }

        if ($comando[1] === 'rev-parse') {
            return 'git rev-parse '.$comando[2];
        }

        if ($comando[1] === 'archive') {
            return str_ends_with($comando[3], 'code.tar') ? 'git archive del codice' : 'git archive degli asset';
        }

        return 'git '.$comando[1];
    }

    /** @param  list<string>  $comando */
    private function effetto(string $etichetta, array $comando): string
    {
        switch ($etichetta) {
            case 'git rev-parse HEAD':
                return $this->head;
            case 'git rev-parse origin/main':
                return $this->dopo;
            case 'git rev-parse origin/assets':
                return $this->asset;
            case 'git log':
                return in_array('origin/assets', $comando, true) ? 'asset per '.$this->dopo : 'abc1234 un rilascio';
            case 'git show':
                if (($comando[2] ?? '') === 'HEAD:public/.htaccess') {
                    return $this->htaccessVersionato;
                }

                return (string) json_encode(['sha' => $this->dopo, 'checks' => 'passed', 'run_id' => '123']);
            case 'git checkout':
                file_put_contents(public_path('.htaccess'), $this->htaccessVersionato);

                return '';
            case 'git ls-tree':
                return "100644 blob abc\tmanifest.json";
            case 'git status':
                return $this->modificheTracciate !== '' || ! $this->htaccessSporco() ? $this->modificheTracciate : 'M public/.htaccess';
            case 'git ls-files':
                return $this->nonTracciati;
            case 'git diff':
                return $this->inArrivo;
            case 'git archive del codice':
                file_put_contents(substr($comando[3], strlen('--output=')), 'codice');

                return '';
            case 'tar copia degli asset':
                file_put_contents($comando[2], 'asset');

                return '';
            case 'artisan down':
                file_put_contents($this->storage.'/framework/down', '{}');

                return '';
            case 'composer install':
                $this->cacheDellaConfigurazione = false;

                return '';
            case 'artisan optimize':
                $this->cacheDellaConfigurazione = true;

                return '';
            case 'artisan up':
                $this->cacheAllaRiapertura = $this->cacheDellaConfigurazione;
                @unlink($this->storage.'/framework/down');

                return '';
            case 'git merge':
                $this->head = $comando[3];

                if ($this->htaccessInArrivo !== null) {
                    $this->htaccessDiPrima = $this->htaccessVersionato;
                    $this->htaccessVersionato = $this->htaccessInArrivo;
                    file_put_contents(public_path('.htaccess'), $this->htaccessInArrivo);
                }

                return '';
            case 'git reset':
                $this->head = $comando[3];

                if ($this->htaccessDiPrima !== null && $comando[3] === $this->prima) {
                    $this->htaccessVersionato = $this->htaccessDiPrima;
                    file_put_contents(public_path('.htaccess'), $this->htaccessDiPrima);
                }

                return '';
            default:
                return '';
        }
    }
}

beforeEach(function (): void {
    $this->radice = sys_get_temp_dir().'/eventi-deploy-test-'.bin2hex(random_bytes(8));
    foreach (['/storage/framework', '/storage/app/private', '/public/build'] as $cartella) {
        mkdir($this->radice.$cartella, 0700, true);
    }

    $this->app->useStoragePath($this->radice.'/storage');
    $this->app->usePublicPath($this->radice.'/public');
    $this->app->detectEnvironment(fn (): string => 'production');

    config([
        'deploy.php_binary' => 'php',
        'deploy.composer_binary' => 'composer',
        'deploy.assets_branch' => 'assets',
        'deploy.retry_after_minutes' => 15,
        'filesystems.links' => [$this->radice.'/public/storage' => $this->radice.'/storage/app/public'],
    ]);

    $this->server = new FintoServerDiRilascio(
        prima: str_repeat('a', 40),
        dopo: str_repeat('b', 40),
        asset: str_repeat('c', 40),
        storage: $this->radice.'/storage',
    );

    Process::fake($this->server->__invoke(...));
});

afterEach(function (): void {
    (new Filesystem)->deleteDirectory($this->radice);
});

it('rilascia, riapre il sito e non lascia traccia di fallimenti', function (): void {
    ReleaseFailure::record($this->server->dopo, 'dipendenze PHP', reopened: true);

    $this->artisan('deploy:pull')->assertExitCode(0);

    $stato = json_decode((string) file_get_contents(storage_path('app/private/release-status.json')), true);

    expect($this->server->passi())->toBe([
        'artisan backup:run', 'artisan backup:clean', 'git archive del codice', 'tar copia degli asset', 'artisan down',
        'git merge', 'composer install', 'git archive degli asset', 'tar installa gli asset',
        'artisan migrate', 'artisan db:seed', 'artisan db:seed', 'artisan schedule-monitor:sync', 'artisan filament:assets',
        'artisan optimize', 'artisan queue:restart', 'artisan deploy:verify', 'artisan up',
    ])
        ->and(app()->isDownForMaintenance())->toBeFalse()
        ->and($this->server->head)->toBe($this->server->dopo)
        ->and($stato['sha'])->toBe($this->server->dopo)
        ->and(ReleaseFailure::last())->toBeNull();
});

it('si ferma a sito aperto, senza toccare niente, se un file non tracciato sta dove il commit ne porta uno', function (): void {
    /*
     * Il guasto vero: un file copiato a mano sul server per provare una
     * correzione. `git merge --ff-only` si rifiutava di sovrascriverlo, ma lo
     * si scopriva dopo `artisan down` e il sito restava in 503.
     */
    $this->server->nonTracciati = "app/Nuovo.php\0appunti-miei.txt\0";

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('file non tracciati')
        ->expectsOutputToContain('app/Nuovo.php')
        ->doesntExpectOutputToContain('appunti-miei.txt')
        ->assertExitCode(1);

    expect($this->server->passi())->toBe([])
        ->and(app()->isDownForMaintenance())->toBeFalse()
        ->and(glob(storage_path('app/private/releases/*')))->toBe([])
        ->and($this->server->head)->toBe($this->server->prima);
});

it('riapre subito il sito se git non riesce ad allineare il codice', function (): void {
    $this->server->guasti = ['git merge' => 1];

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('il sito è di nuovo aperto')
        ->assertExitCode(1);

    expect(array_slice($this->server->passi(), 4))->toBe(['artisan down', 'git merge', 'artisan up'])
        ->and(app()->isDownForMaintenance())->toBeFalse()
        ->and($this->server->head)->toBe($this->server->prima)
        ->and(ReleaseFailure::last())->toMatchArray(['sha' => $this->server->dopo, 'step' => 'allinea il commit verificato', 'reopened' => true]);
});

/**
 * Il server vero prima della issue #160: cPanel ha aggiunto in fondo al
 * `public/.htaccess` di allora il suo blocco per PHP 8.4, e il commit in
 * arrivo cambia lo stesso file (le regole delle pagine statiche, che portano
 * anche il blocco, identico). `git merge --ff-only` si rifiuterebbe di
 * sovrascriverlo a ogni giro.
 */
function htaccessConIlBloccoDiCpanel(FintoServerDiRilascio $server): string
{
    $server->htaccessVersionato = "<IfModule mime_module>\n    AddType application/x-httpd-ea-php84 .php\n</IfModule>\n";
    $sulServer = $server->htaccessVersionato."\n".HostingHtaccess::BLOCK."\n";
    file_put_contents(public_path('.htaccess'), $sulServer);
    $server->inArrivo .= "M\0public/.htaccess\0";
    $server->htaccessInArrivo = $server->htaccessVersionato."RewriteRule ^pagine-statiche(/|$) - [F]\n\n".HostingHtaccess::BLOCK."\n";

    return $sulServer;
}

it('sul file di prima con il blocco di cPanel, lo toglie, allinea, e il file nuovo lo riporta', function (): void {
    htaccessConIlBloccoDiCpanel($this->server);

    $this->artisan('deploy:pull')->assertExitCode(0);

    expect(array_slice($this->server->passi(), 4, 3))->toBe(['artisan down', 'git checkout', 'git merge'])
        ->and($this->server->righe)->toContain('git checkout -- public/.htaccess')
        ->and($this->server->head)->toBe($this->server->dopo)
        ->and($this->server->htaccess())->toBe($this->server->htaccessInArrivo)
        ->and($this->server->htaccess())->toContain('AddHandler application/x-httpd-ea-php84')
        ->and(app()->isDownForMaintenance())->toBeFalse();
});

it('senza togliere il blocco di cPanel git si rifiuterebbe di allineare', function (): void {
    htaccessConIlBloccoDiCpanel($this->server);

    $risultato = ($this->server)(Process::command(['git', 'merge', '--ff-only', $this->server->dopo]));

    expect($risultato->successful())->toBeFalse()
        ->and($risultato->errorOutput())->toContain('would be overwritten');
});

it('sul file nuovo, che ha già il blocco, non c\'è niente da togliere e il rilascio non si ferma', function (): void {
    /* Il server dopo il primo rilascio con il blocco versionato: pulito. */
    $this->server->htaccessVersionato = "Options -Indexes\n\n".HostingHtaccess::BLOCK."\n";
    file_put_contents(public_path('.htaccess'), $this->server->htaccessVersionato);
    $this->server->inArrivo .= "M\0public/.htaccess\0";
    $this->server->htaccessInArrivo = "Options -Indexes\nRewriteEngine On\n\n".HostingHtaccess::BLOCK."\n";

    $this->artisan('deploy:pull')->assertExitCode(0);

    expect($this->server->passi())->not->toContain('git checkout')
        ->and($this->server->head)->toBe($this->server->dopo)
        ->and($this->server->htaccess())->toContain('AddHandler application/x-httpd-ea-php84');
});

it('con il blocco di cPanel e un commit che non tocca public/.htaccess lo lascia dov\'è', function (): void {
    $sulServer = htaccessConIlBloccoDiCpanel($this->server);
    $this->server->inArrivo = "A\0app/Nuovo.php\0";
    $this->server->htaccessInArrivo = null;

    $this->artisan('deploy:pull')->assertExitCode(0);

    expect($this->server->passi())->not->toContain('git checkout')
        ->and($this->server->htaccess())->toBe($sulServer);
});

it('se dopo aver tolto il blocco di cPanel l\'allineamento fallisce, lo rimette e riapre sul codice di prima', function (): void {
    $sulServer = htaccessConIlBloccoDiCpanel($this->server);
    $this->server->guasti = ['git merge' => 1];

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('il sito è di nuovo aperto')
        ->assertExitCode(1);

    expect(app()->isDownForMaintenance())->toBeFalse()
        ->and($this->server->head)->toBe($this->server->prima)
        ->and($this->server->htaccess())->toBe($sulServer);
});

it('se il rilascio si annulla dopo l\'allineamento, il codice di prima torna con il blocco di cPanel', function (): void {
    $sulServer = htaccessConIlBloccoDiCpanel($this->server);
    $this->server->guasti = ['composer install' => 1];

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('il sito è di nuovo aperto')
        ->assertExitCode(1);

    expect($this->server->passi())->toContain('git reset')
        ->and($this->server->head)->toBe($this->server->prima)
        ->and($this->server->htaccess())->toBe($sulServer)
        ->and(app()->isDownForMaintenance())->toBeFalse();
});

it('dopo up chiede la home: se risponde 200 il rilascio è riuscito', function (): void {
    config(['deploy.http_check.enabled' => true, 'deploy.http_check.url' => null, 'app.url' => 'https://incitta.test']);
    Http::fake(['https://incitta.test' => Http::response('ok', 200)]);

    $this->artisan('deploy:pull')->assertExitCode(0);

    Http::assertSent(fn ($richiesta): bool => $richiesta->url() === 'https://incitta.test');
    expect(ReleaseFailure::last())->toBeNull();
});

it('se dopo up la home non risponde 200 il rilascio fallisce in modo visibile, a sito aperto sul codice nuovo', function (int $stato, int $richieste): void {
    Sleep::fake();
    config(['deploy.http_check.enabled' => true, 'deploy.http_check.url' => 'https://incitta.test/']);
    Http::fake(['https://incitta.test/' => Http::response('errore', $stato)]);

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('NON RISPONDE')
        ->assertExitCode(1);

    $controllo = MaintenanceModeCheck::new()->run();

    expect(ReleaseFailure::last())->toMatchArray([
        'sha' => $this->server->dopo,
        'step' => 'verifica HTTP della home (risposta '.$stato.')',
        'reopened' => true,
        'released' => true,
    ])
        ->and($this->server->head)->toBe($this->server->dopo)
        ->and(app()->isDownForMaintenance())->toBeFalse()
        ->and($controllo->status)->toEqual(Status::failed())
        ->and($controllo->getNotificationMessage())->toContain('la home non rispondeva');

    /* Un errore si riprova tre volte prima di arrendersi; un reindirizzamento
       è già una risposta, e non è 200. */
    Http::assertSentCount($richieste);
})->with(['500' => [500, 3], '503' => [503, 3], '302' => [302, 1]]);

it('a verifica spenta (test, CI) non chiede niente', function (): void {
    Http::fake();

    $this->artisan('deploy:pull')->assertExitCode(0);

    Http::assertNothingSent();
});

it('non riapre se un allineamento fallito ha lasciato il codice a metà', function (): void {
    $this->server->guasti = ['git merge' => 1];
    $this->server->allineamentoSporca = true;

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('RESTA IN MANUTENZIONE')
        ->assertExitCode(1);

    expect($this->server->passi())->not->toContain('artisan up')
        ->and(app()->isDownForMaintenance())->toBeTrue();
});

it('annulla il rilascio e riapre sul codice di prima se un passo fallisce prima delle migrazioni', function (string $guasto, array $ripristino): void {
    $this->server->guasti = [$guasto => 1];

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('il sito è di nuovo aperto su aaaaaaa')
        ->assertExitCode(1);

    $passi = $this->server->passi();
    $daDove = array_search($guasto, $passi, true);

    /* `composer install` cancella la cache della configurazione: il ripristino la rifà prima di riaprire. */
    expect(array_slice($passi, $daDove + 1))->toBe([...$ripristino, 'artisan deploy:verify', 'artisan optimize', 'artisan up'])
        ->and($passi)->not->toContain('artisan migrate')
        ->and(app()->isDownForMaintenance())->toBeFalse()
        ->and($this->server->head)->toBe($this->server->prima)
        ->and(ReleaseFailure::last())->toMatchArray(['sha' => $this->server->dopo, 'reopened' => true]);
})->with([
    /* Composer può aver già cambiato `vendor`: si rimette quello del lock di prima. Gli asset non sono stati toccati. */
    'le dipendenze PHP' => ['composer install', ['git reset', 'composer install']],
    'il recupero degli asset' => ['git archive degli asset', ['git reset', 'composer install']],
    /* Un'estrazione a metà lascia un manifesto nuovo con file vecchi: tornano quelli dello snapshot. */
    'l installazione degli asset' => ['tar installa gli asset', ['git reset', 'composer install', 'tar ripristina gli asset']],
]);

it('ripristina con il commit di prima e con lo snapshot appena creato', function (): void {
    $this->server->guasti = ['tar installa gli asset' => 1];

    $this->artisan('deploy:pull')->assertExitCode(1);

    $snapshot = glob(storage_path('app/private/releases/*'))[0];

    expect($this->server->righe)
        ->toContain('git reset --keep '.$this->server->prima)
        ->toContain('tar -xzf '.$snapshot.'/build.tar.gz -C '.public_path());
});

it('con --skip-composer non tocca le dipendenze nemmeno nel ripristino', function (): void {
    $this->server->guasti = ['git archive degli asset' => 1];

    $this->artisan('deploy:pull', ['--skip-composer' => true])->assertExitCode(1);

    expect($this->server->passi())->not->toContain('composer install')
        ->and(array_slice($this->server->passi(), -3))->toBe(['git reset', 'artisan deploy:verify', 'artisan up']);
});

it('lascia il sito chiuso se nemmeno il ripristino riesce', function (string $guasto, int $volte): void {
    /* Meglio un 503 dichiarato di un sito riaperto su un codice a metà. */
    $this->server->guasti = ['composer install' => 1, $guasto => $volte];

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('RESTA IN MANUTENZIONE')
        ->assertExitCode(1);

    expect($this->server->passi())->not->toContain('artisan up')
        ->and(app()->isDownForMaintenance())->toBeTrue()
        ->and(ReleaseFailure::last())->toMatchArray(['reopened' => false]);
})->with([
    'git non torna indietro' => ['git reset', 1],
    'composer fallisce anche sul lock di prima' => ['composer install', 2],
    'il sito ripristinato non passa la verifica' => ['artisan deploy:verify', 1],
    'le cache del sito ripristinato non si rifanno' => ['artisan optimize', 1],
]);

it('dalle migrazioni in poi lascia il sito chiuso, e il controllo di salute avvisa', function (string $guasto): void {
    /*
     * La scelta di `docs/CI-CD.md`: lo schema può essere già cambiato, e
     * tornare indietro da soli rischierebbe di cancellare prenotazioni
     * arrivate nel frattempo. Resta chiuso — ma ora qualcuno lo viene a
     * sapere.
     */
    $this->server->guasti = [$guasto => 1];

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('RESTA IN MANUTENZIONE')
        ->assertExitCode(1);

    expect($this->server->passi())->not->toContain('artisan up')
        ->and($this->server->passi())->not->toContain('git reset')
        ->and(app()->isDownForMaintenance())->toBeTrue()
        ->and($this->server->head)->toBe($this->server->dopo);

    /* Undici minuti dopo `artisan down`. */
    touch(storage_path('framework/down'), now()->subMinutes(11)->getTimestamp());

    $esito = MaintenanceModeCheck::new()->run();

    expect($esito->status)->toEqual(Status::failed())
        ->and($esito->getNotificationMessage())->toContain('11 minuti')
        ->toContain('bbbbbbb')
        ->toContain(str_replace('artisan ', '', $guasto));
})->with([
    'la migrazione' => ['artisan migrate'],
    'le cache' => ['artisan optimize'],
    'la verifica finale' => ['artisan deploy:verify'],
]);

it('il giro automatico non riprova subito il commit appena fallito, quello a mano sì', function (): void {
    $this->travelTo('2026-12-02 10:00:00');
    $this->server->guasti = ['composer install' => 1];
    $this->artisan('deploy:pull', ['--if-behind' => true])->assertExitCode(1);

    /* Cinque minuti dopo, il giro successivo dello scheduler. */
    $this->travelTo('2026-12-02 10:05:00');
    $this->server->dimentica();
    $this->artisan('deploy:pull', ['--if-behind' => true])
        ->expectsOutputToContain('riprova dopo le 10:15')
        ->assertExitCode(0);

    expect($this->server->passi())->toBe([])
        ->and(app()->isDownForMaintenance())->toBeFalse();

    /* Passata l'attesa riprova da solo, e stavolta riesce. */
    $this->travelTo('2026-12-02 10:16:00');
    $this->artisan('deploy:pull', ['--if-behind' => true])->assertExitCode(0);

    expect($this->server->head)->toBe($this->server->dopo)
        ->and(ReleaseFailure::last())->toBeNull();
});

it('un rilascio lanciato a mano non aspetta', function (): void {
    ReleaseFailure::record($this->server->dopo, 'dipendenze PHP', reopened: true);

    $this->artisan('deploy:pull')->assertExitCode(0);

    expect($this->server->head)->toBe($this->server->dopo);
});

it('non chiude il sito se il commit non discende da quello in uso, e lo dice', function (): void {
    /*
     * Main riscritto con un force-push: `git merge --ff-only` fallirebbe a
     * ogni giro, dopo backup e `artisan down`. Lo si sa prima, a sito aperto.
     */
    $this->server->nonDiscende = true;

    $this->artisan('deploy:pull')
        ->expectsOutputToContain('non discende')
        ->assertExitCode(1);

    expect($this->server->passi())->toBe([])
        ->and($this->server->comandi)->toContain('git merge-base')
        ->and(app()->isDownForMaintenance())->toBeFalse()
        ->and(glob(storage_path('app/private/releases/*')))->toBe([])
        ->and(ReleaseFailure::last())->toMatchArray(['sha' => $this->server->dopo, 'reopened' => true, 'attempts' => 1]);

    expect(MaintenanceModeCheck::new()->run()->status)->toEqual(Status::warning());
});

it('dopo due annullamenti sullo stesso commit il giro automatico smette, a mano si riparte', function (): void {
    /* Lo stesso guasto due volte, su un passo che il ripristino non ripete. */
    $this->server->guasti = ['git archive degli asset' => 2];

    $this->travelTo('2026-12-02 10:00:00');
    $this->artisan('deploy:pull', ['--if-behind' => true])->assertExitCode(1);

    $this->travelTo('2026-12-02 10:16:00');
    $this->artisan('deploy:pull', ['--if-behind' => true])->assertExitCode(1);

    expect(ReleaseFailure::last())->toMatchArray(['sha' => $this->server->dopo, 'reopened' => true, 'attempts' => 2]);

    /* Il guasto è passato, ma il giro automatico non lo sa e non chiude più il sito per provarci: né dopo un quarto d'ora né il giorno dopo. */
    foreach (['2026-12-02 10:32:00', '2026-12-03 09:00:00'] as $quando) {
        $this->travelTo($quando);
        $this->server->dimentica();
        $this->artisan('deploy:pull', ['--if-behind' => true])
            ->expectsOutputToContain('non lo riprova più')
            ->assertExitCode(0);

        expect($this->server->passi())->toBe([])
            ->and(app()->isDownForMaintenance())->toBeFalse();
    }

    /* Il controllo di salute è giallo e dice che serve una mano. */
    $esito = MaintenanceModeCheck::new()->run();
    expect($esito->status)->toEqual(Status::warning())
        ->and($esito->getNotificationMessage())->toContain('bbbbbbb')->toContain('prepara gli asset')->toContain('2 volte')->toContain('non lo riprova piu');

    /* `deploy:pull` lanciato a mano riparte, riesce, e il giallo se ne va. */
    $this->artisan('deploy:pull')->assertExitCode(0);

    expect($this->server->head)->toBe($this->server->dopo)
        ->and(ReleaseFailure::last())->toBeNull()
        ->and(MaintenanceModeCheck::new()->run()->status)->toEqual(Status::ok());
});

it('un commit nuovo riparte anche dopo che il giro automatico si era fermato su quello prima', function (): void {
    ReleaseFailure::record(str_repeat('d', 40), 'dipendenze PHP', reopened: true);
    ReleaseFailure::record(str_repeat('d', 40), 'dipendenze PHP', reopened: true);

    $this->artisan('deploy:pull', ['--if-behind' => true])->assertExitCode(0);

    expect($this->server->head)->toBe($this->server->dopo)
        ->and(ReleaseFailure::last())->toBeNull();
});

it('con il server già sull ultimo commit dimentica il fallimento a sito aperto, non quello a sito chiuso', function (): void {
    /* Main riportato indietro sul commit in uso: il rilascio fallito non arriverà mai, e il giallo non deve restare per sempre. */
    $this->server->head = $this->server->dopo;
    ReleaseFailure::record(str_repeat('d', 40), 'dipendenze PHP', reopened: true);

    $this->artisan('deploy:pull', ['--if-behind' => true])->expectsOutputToContain('Niente di nuovo')->assertExitCode(0);

    expect(ReleaseFailure::last())->toBeNull();

    ReleaseFailure::record($this->server->dopo, 'migrate', reopened: false);
    $this->artisan('deploy:pull', ['--if-behind' => true])->assertExitCode(0);

    expect(ReleaseFailure::last())->toMatchArray(['step' => 'migrate', 'reopened' => false]);
});

it('un annullamento rende giallo il controllo sulla manutenzione, non rosso', function (): void {
    $this->server->guasti = ['composer install' => 1];

    $this->artisan('deploy:pull')->assertExitCode(1);

    $esito = MaintenanceModeCheck::new()->run();

    expect(app()->isDownForMaintenance())->toBeFalse()
        ->and($esito->status)->toEqual(Status::warning())
        ->and($esito->getShortSummary())->toBe('rilascio annullato')
        ->and($esito->getNotificationMessage())->toContain('sul codice di prima')->toContain('1 volta')->toContain('riprova dopo');
});

it('dopo un annullamento riapre con la cache della configurazione rifatta', function (): void {
    /*
     * `composer install` (lo script `post-autoload-dump` di Laravel) cancella
     * `bootstrap/cache/config.php`; il server finto fa lo stesso, e solo
     * `optimize` lo riscrive. Senza il passo nel ripristino il sito riapriva
     * senza cache.
     */
    $this->server->guasti = ['tar installa gli asset' => 1];
    $this->server->cacheDellaConfigurazione = true;

    $this->artisan('deploy:pull')->expectsOutputToContain('il sito è di nuovo aperto')->assertExitCode(1);

    $riga = array_search('artisan up', $this->server->passi(), true);

    expect($this->server->cacheAllaRiapertura)->toBeTrue()
        ->and(array_slice($this->server->passi(), $riga - 2, 3))->toBe(['artisan deploy:verify', 'artisan optimize', 'artisan up']);
});
