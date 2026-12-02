<?php

declare(strict_types=1);

use Illuminate\Console\Scheduling\Event;
use Illuminate\Console\Scheduling\Schedule;
use Illuminate\Filesystem\Filesystem;

/*
 * `storage/logs` entro una dimensione nota.
 *
 * In produzione `schedule.log` era arrivato a 117 MB — il cron ci accoda una
 * riga al minuto, per sempre — e i log giornalieri dell'applicazione non
 * venivano mai cancellati: a dicembre c'erano ancora quelli di settembre.
 */
beforeEach(function (): void {
    $this->radice = sys_get_temp_dir().'/eventi-log-test-'.bin2hex(random_bytes(8));
    mkdir($this->radice.'/logs', 0700, true);
    $this->app->useStoragePath($this->radice);
    $this->log = fn (string $nome): string => $this->radice.'/logs/'.$nome;

    /* Soglie piccole, per non scrivere megabyte: sopra ~50 KB si tengono gli ultimi ~10. */
    config(['operations.logs' => [
        'cron_files' => ['schedule.log', 'queue.log'],
        'max_megabytes' => 0.05,
        'keep_megabytes' => 0.01,
        'daily_days' => 14,
    ]]);

    /* Duemila righe numerate, circa 78 KB. */
    $this->righe = fn (): string => implode('', array_map(
        static fn (int $n): string => sprintf("riga %04d dello scheduler, lunga quanto serve\n", $n),
        range(0, 1999),
    ));
});

afterEach(function (): void {
    (new Filesystem)->deleteDirectory($this->radice);
});

it('accorcia il log del cron tenendo le righe recenti, senza cambiare file sotto chi ci scrive', function (): void {
    $file = ($this->log)('schedule.log');
    file_put_contents($file, ($this->righe)());

    /* Il cron: lo ha aperto in accodamento (`>>`) prima che il comando parta, e ci scriverà dopo. */
    $cron = fopen($file, 'ab');
    $inode = fileinode($file);

    $this->artisan('logs:prune')->expectsOutputToContain('schedule.log: liberati')->assertSuccessful();

    clearstatcache();
    $righe = explode("\n", rtrim((string) file_get_contents($file), "\n"));

    expect(fileinode($file))->toBe($inode)
        ->and(filesize($file))->toBeLessThan(12 * 1024)
        ->and($righe[0])->toContain('logs:prune')
        /* La prima riga conservata è intera, non il moncone di dove è caduto il taglio. */
        ->and($righe[1])->toMatch('/^riga \d{4} dello scheduler, lunga quanto serve$/')
        ->and(end($righe))->toBe('riga 1999 dello scheduler, lunga quanto serve')
        ->and(implode("\n", $righe))->not->toContain('riga 0000');

    fwrite($cron, "riga scritta dal cron dopo il taglio\n");
    fclose($cron);
    clearstatcache();

    $dopo = (string) file_get_contents($file);

    /* Finisce in fondo allo stesso file, senza buchi di zeri in mezzo. */
    expect($dopo)->toEndWith("riga 1999 dello scheduler, lunga quanto serve\nriga scritta dal cron dopo il taglio\n")
        ->and($dopo)->not->toContain("\0")
        ->and(filesize($file))->toBe(strlen($dopo));
});

it('tratta allo stesso modo queue.log e lascia stare i file sotto la soglia e quelli che non sono del cron', function (): void {
    file_put_contents(($this->log)('queue.log'), ($this->righe)());
    file_put_contents(($this->log)('schedule.log'), "poche righe\n");
    file_put_contents(($this->log)('laravel.log'), ($this->righe)());

    $this->artisan('logs:prune')->assertSuccessful();
    clearstatcache();

    expect(filesize(($this->log)('queue.log')))->toBeLessThan(12 * 1024)
        ->and(file_get_contents(($this->log)('schedule.log')))->toBe("poche righe\n")
        ->and(file_get_contents(($this->log)('laravel.log')))->toBe(($this->righe)());
});

it('cancella i log giornalieri più vecchi dei giorni configurati, e solo quelli', function (): void {
    $this->travelTo('2026-12-02 04:35:00');

    foreach ([
        'laravel-2026-09-10.log', 'laravel-2026-11-17.log', 'laravel-2026-11-18.log', 'laravel-2026-12-02.log',
        'laravel.log', 'laravel-copia.log', 'altro-2026-01-01.log',
    ] as $nome) {
        file_put_contents(($this->log)($nome), "x\n");
    }

    $this->artisan('logs:prune')->expectsOutputToContain('oltre i 14 giorni: 2 cancellati')->assertSuccessful();

    $rimasti = array_map(basename(...), glob($this->radice.'/logs/*'));
    sort($rimasti);

    /* Quattordici giorni prima del 2 dicembre è il 18 novembre: resta. */
    expect($rimasti)->toBe([
        'altro-2026-01-01.log', 'laravel-2026-11-18.log', 'laravel-2026-12-02.log', 'laravel-copia.log', 'laravel.log',
    ]);
});

it('con --dry-run dice cosa farebbe e non tocca niente', function (): void {
    $this->travelTo('2026-12-02 04:35:00');
    file_put_contents(($this->log)('schedule.log'), ($this->righe)());
    file_put_contents(($this->log)('laravel-2026-09-10.log'), "x\n");

    $this->artisan('logs:prune', ['--dry-run' => true])
        ->expectsOutputToContain('schedule.log: da liberare')
        ->expectsOutputToContain('1 da cancellare')
        ->assertSuccessful();

    expect(file_get_contents(($this->log)('schedule.log')))->toBe(($this->righe)())
        ->and(is_file(($this->log)('laravel-2026-09-10.log')))->toBeTrue();
});

it('non segue un collegamento fuori dalla cartella dei log', function (): void {
    $altrove = $this->radice.'/altrove.log';
    file_put_contents($altrove, ($this->righe)());
    symlink($altrove, ($this->log)('schedule.log'));

    $this->artisan('logs:prune')->assertSuccessful();

    expect(file_get_contents($altrove))->toBe(($this->righe)());
});

it('gira ogni notte dallo scheduler', function (): void {
    $evento = collect(app(Schedule::class)->events())
        ->first(fn (Event $event): bool => str_ends_with((string) $event->command, ' logs:prune'));

    expect($evento)->not->toBeNull()
        ->and($evento->getExpression())->toBe('35 4 * * *');
});
