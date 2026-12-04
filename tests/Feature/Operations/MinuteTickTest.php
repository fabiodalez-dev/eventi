<?php

declare(strict_types=1);

use App\Actions\ScheduleEventPublication;
use App\Enums\EventStatus;
use App\Services\Operations\MinuteTick;
use App\Services\Operations\MinuteTickOutcomes;
use App\Services\Operations\SchedulerOverview;
use App\Support\Health\MinuteJobsCheck;
use App\Support\RequestMemo;
use Carbon\CarbonImmutable;
use Illuminate\Console\Scheduling\Event;
use Illuminate\Console\Scheduling\Schedule;
use Illuminate\Contracts\Console\Kernel;
use Illuminate\Foundation\Console\ClosureCommand;
use Illuminate\Support\Facades\Artisan;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Exceptions;
use Spatie\Health\Enums\Status;
use Spatie\ScheduleMonitor\Support\ScheduledTasks\ScheduledTaskFactory;
use Tests\Support\VenueIsolationScenario;

/*
 * `scheduler:tick` fa in un processo solo tre comandi che prima erano tre
 * avvii di Laravel al minuto. Questi test fissano ciò che ognuno aveva nello
 * scheduler e deve avere ancora: il suo turno, il suo blocco contro le
 * sovrapposizioni, il suo errore senza conseguenze per gli altri.
 */

/** Mette un comando finto al posto di uno vero, dopo che lo scheduler ha caricato i suoi. */
function lavoroFinto(string $nome, Closure $corpo): void
{
    Artisan::all();
    app(Kernel::class)->registerCommand(new ClosureCommand($nome, $corpo));
}

/**
 * I tre comandi del giro sostituiti da finti che scrivono il proprio nome.
 *
 * @param  array<string, Closure>  $altri  corpi diversi per alcuni
 */
function lavoriCheSiSegnano(array $altri = []): ArrayObject
{
    $registro = new ArrayObject;

    foreach (['ticketing:promote', 'social:publish-due', 'events:publish-due'] as $nome) {
        $corpo = $altri[$nome] ?? null;
        lavoroFinto($nome, function () use ($registro, $nome, $corpo): void {
            $registro->append($nome);
            if ($corpo !== null) {
                $corpo();
            }
        });
    }

    return $registro;
}

/** @return array<string, Event> */
function vociAlMinuto(): array
{
    return collect(app(Schedule::class)->events())
        ->filter(fn (Event $event): bool => $event->getExpression() === '* * * * *')
        ->keyBy(fn (Event $event): string => trim(preg_replace('/^.*artisan[\'"]?\s*/', '', (string) $event->command) ?? ''))
        ->all();
}

it('mette in calendario un giro solo al posto dei tre comandi', function (): void {
    $voci = vociAlMinuto();

    expect($voci)->toHaveKey('scheduler:tick')
        ->and($voci)->not->toHaveKeys(['ticketing:promote', 'social:publish-due', 'events:publish-due'])
        // Il giro non ha un blocco suo: un lavoro lento non deve fermare gli altri nei minuti dopo.
        ->and($voci['scheduler:tick']->withoutOverlapping)->toBeFalse()
        ->and(array_keys(MinuteTick::JOBS))->toBe(['ticketing:promote', 'social:publish-due', MinuteTick::GRANTS_STARTED, 'events:publish-due'])
        // Dieci voci al minuto prima (nove processi e una funzione), sette adesso.
        ->and(collect($voci)->except('page-cache:static'))->toHaveCount(7);
});

it('la potatura delle pagine statiche non avvia un processo finché sono spente e la cartella non c\'è', function (): void {
    config()->set('page_cache.static.enabled', false);
    $voce = vociAlMinuto()['page-cache:static'] ?? null;

    expect($voce)->not->toBeNull()
        ->and($voce->filtersPass(app()))->toBe(is_dir(public_path(config()->string('page_cache.static.directory'))));

    config()->set('page_cache.static.enabled', true);
    expect($voce->filtersPass(app()))->toBeTrue();
});

it('lascia fuori dalla sorveglianza ogni lavoro al minuto', function (): void {
    foreach (vociAlMinuto() as $nome => $voce) {
        expect(ScheduledTaskFactory::createForEvent($voce)->shouldMonitor())->toBeFalse("{$nome} scrive ancora nello storico del monitor");
    }
});

it('esegue i lavori nell’ordine di prima e rilascia i loro blocchi', function (): void {
    $registro = lavoriCheSiSegnano();

    $this->artisan('scheduler:tick')->assertSuccessful();

    expect($registro->getArrayCopy())->toBe(['ticketing:promote', 'social:publish-due', 'events:publish-due']);

    foreach (array_keys(MinuteTick::JOBS) as $nome) {
        $blocco = Cache::lock(MinuteTick::lockName($nome), 5);
        expect($blocco->get())->toBeTrue("il blocco di {$nome} è rimasto preso");
        $blocco->release();
    }
});

it('non ferma i lavori seguenti quando uno fallisce, e segnala l’errore', function (): void {
    Exceptions::fake();
    $registro = lavoriCheSiSegnano(['social:publish-due' => fn () => throw new RuntimeException('Meta non risponde')]);

    $this->artisan('scheduler:tick')->assertFailed();

    expect($registro->getArrayCopy())->toBe(['ticketing:promote', 'social:publish-due', 'events:publish-due']);
    Exceptions::assertReported(fn (RuntimeException $errore): bool => $errore->getMessage() === 'Meta non risponde');

    // Il blocco del lavoro fallito non resta preso: al minuto dopo riparte.
    $blocco = Cache::lock(MinuteTick::lockName('social:publish-due'), 5);
    expect($blocco->get())->toBeTrue();
});

it('salta il lavoro ancora in corso da un giro precedente e fa gli altri', function (): void {
    $registro = lavoriCheSiSegnano();
    expect(Cache::lock(MinuteTick::lockName('events:publish-due'), 600)->get())->toBeTrue();

    $esiti = app(MinuteTick::class)->run();

    expect($registro->getArrayCopy())->toBe(['ticketing:promote', 'social:publish-due'])
        ->and($esiti['events:publish-due'])->toBe(MinuteTick::SKIPPED)
        ->and($esiti['ticketing:promote'])->toBe(MinuteTick::DONE);
});

it('tiene preso il blocco di un lavoro per tutta la sua durata', function (): void {
    $durante = null;
    lavoriCheSiSegnano(['ticketing:promote' => function () use (&$durante): void {
        $durante = Cache::lock(MinuteTick::lockName('ticketing:promote'), 5)->get();
    }]);

    app(MinuteTick::class)->run();

    expect($durante)->toBeFalse();
});

it('non porta nel lavoro seguente lingua, memoria e transazioni di quello prima', function (): void {
    $lingua = app()->getLocale();
    $livello = DB::transactionLevel();
    $visto = [];

    lavoriCheSiSegnano([
        'ticketing:promote' => function (): void {
            app()->setLocale('de');
            RequestMemo::remember('prova-del-giro', fn (): string => 'del primo lavoro');
            DB::beginTransaction();
            DB::table('cache_locks')->insert(['key' => 'riga-lasciata-a-meta', 'owner' => 'x', 'expiration' => 1]);
        },
        'social:publish-due' => function () use (&$visto): void {
            $visto = [
                'lingua' => app()->getLocale(),
                'memoria' => RequestMemo::remember('prova-del-giro', fn (): string => 'del secondo lavoro'),
                'livello' => DB::transactionLevel(),
            ];
        },
    ]);

    app(MinuteTick::class)->run();

    expect($visto)->toBe(['lingua' => $lingua, 'memoria' => 'del secondo lavoro', 'livello' => $livello])
        ->and(DB::table('cache_locks')->where('key', 'riga-lasciata-a-meta')->exists())->toBeFalse();
});

it('mette in fondo il lavoro durante il quale il giro precedente è morto', function (): void {
    $registro = lavoriCheSiSegnano();
    // Un errore fatale: il segno del lavoro in corso è rimasto, il suo blocco è stato rilasciato alla chiusura.
    Cache::put('scheduler-tick:in-corso', 'ticketing:promote', 600);

    app(MinuteTick::class)->run();

    expect($registro->getArrayCopy())->toBe(['social:publish-due', 'events:publish-due', 'ticketing:promote'])
        ->and(Cache::get('scheduler-tick:in-corso'))->toBeNull();
});

it('non scambia per morto un lavoro che un altro giro sta ancora facendo', function (): void {
    $registro = lavoriCheSiSegnano();
    Cache::put('scheduler-tick:in-corso', 'ticketing:promote', 600);
    expect(Cache::lock(MinuteTick::lockName('ticketing:promote'), 600)->get())->toBeTrue();

    app(MinuteTick::class)->run();

    expect($registro->getArrayCopy())->toBe(['social:publish-due', 'events:publish-due']);
});

it('esegue un lavoro solo quando lo si chiede per nome', function (): void {
    $registro = lavoriCheSiSegnano();

    $this->artisan('scheduler:tick', ['--only' => 'events:publish-due'])->assertSuccessful();
    $this->artisan('scheduler:tick', ['--only' => 'non-esiste'])->assertFailed();

    expect($registro->getArrayCopy())->toBe(['events:publish-due']);
});

it('pubblica davvero l’evento programmato arrivato a scadenza', function (): void {
    $s = VenueIsolationScenario::make();
    $s->venueA->update(['auto_publish' => true]);
    $evento = $s->publishedEventA;
    $evento->update(['status' => EventStatus::Draft]);
    app(ScheduleEventPublication::class)->schedule($evento, $s->ownerA, CarbonImmutable::now()->addHour());

    $this->artisan('scheduler:tick')->assertSuccessful();
    expect($evento->fresh()->status)->toBe(EventStatus::Draft);

    $this->travel(61)->minutes();
    $this->artisan('scheduler:tick')->assertSuccessful();

    expect($evento->fresh()->status)->toBe(EventStatus::Published);
});

it('elenca ancora nella pagina dei cron i lavori del giro, sotto di lui', function (): void {
    $nomi = collect(app(SchedulerOverview::class)->tasks())->pluck('name')->values();
    $giro = $nomi->search('scheduler:tick');

    expect($giro)->not->toBeFalse()
        ->and($nomi->slice($giro + 1, count(MinuteTick::JOBS))->values()->all())->toBe(array_keys(MinuteTick::JOBS));
});

it('ricorda l esito di ogni lavoro, senza il messaggio dell errore', function (): void {
    Exceptions::fake();
    $this->travelTo('2026-12-02 10:00:00');
    lavoriCheSiSegnano(['social:publish-due' => fn () => throw new RuntimeException('marta@esempio.it non ha un canale')]);

    $this->artisan('scheduler:tick')->assertFailed();

    $esiti = app(MinuteTickOutcomes::class);
    $fallito = $esiti->get('social:publish-due');

    expect($esiti->get('ticketing:promote'))->toMatchArray(['last_status' => 'riuscito', 'consecutive_failures' => 0, 'last_failure' => null])
        ->and($esiti->get('ticketing:promote')['last_success']->toDateTimeString())->toBe('2026-12-02 10:00:00')
        ->and($fallito)->toMatchArray(['last_status' => 'fallito', 'consecutive_failures' => 1, 'last_success' => null])
        /* Classe e punto del codice: il messaggio, che qui contiene un indirizzo, resta nel log. */
        ->and($fallito['failure'])->toStartWith('RuntimeException (MinuteTickTest.php:')
        ->and($fallito['failure'])->not->toContain('marta');

    /* Il comando che esce con un codice diverso da zero si racconta con il messaggio del giro. */
    lavoroFinto('events:publish-due', fn (): int => 3);
    $this->artisan('scheduler:tick', ['--only' => 'events:publish-due'])->assertFailed();

    expect($esiti->get('events:publish-due')['failure'])->toBe('Il comando events:publish-due è uscito con il codice 3.');

    /* Un giro riuscito azzera il conto e tiene la data dell'ultimo errore. */
    lavoriCheSiSegnano();
    $this->travelTo('2026-12-02 10:01:00');
    $this->artisan('scheduler:tick')->assertSuccessful();

    expect($esiti->get('social:publish-due'))->toMatchArray(['last_status' => 'riuscito', 'consecutive_failures' => 0])
        ->and($esiti->get('social:publish-due')['last_failure']?->toDateTimeString())->toBe('2026-12-02 10:00:00');
});

it('mostra nella pagina dei cron l ultimo esito di ogni lavoro del giro, non quello del giro', function (): void {
    Exceptions::fake();
    $this->travelTo('2026-12-02 10:00:00');
    lavoriCheSiSegnano(['ticketing:promote' => fn () => throw new LogicException('posti negativi')]);

    $this->artisan('scheduler:tick')->assertFailed();

    $righe = collect(app(SchedulerOverview::class)->tasks())->keyBy('name');

    expect($righe['ticketing:promote'])->toMatchArray(['last_failed' => '02/12/2026 10:00:00', 'last_finished' => null, 'consecutive_failures' => 1, 'monitored' => true])
        ->and($righe['ticketing:promote']['last_error'])->toStartWith('LogicException (')
        ->and($righe['events:publish-due'])->toMatchArray(['last_finished' => '02/12/2026 10:00:00', 'last_failed' => null, 'last_error' => null]);
});

it('il controllo dei lavori al minuto diventa rosso dopo cinque fallimenti di fila dello stesso lavoro', function (): void {
    Exceptions::fake();
    $this->travelTo('2026-12-02 10:00:00');
    lavoriCheSiSegnano(['events:publish-due' => fn () => throw new RuntimeException('guasto')]);

    expect(MinuteJobsCheck::new()->run()->status)->toEqual(Status::ok());

    foreach (range(1, 4) as $minuto) {
        $this->artisan('scheduler:tick')->assertFailed();
        $this->travel(1)->minutes();
    }
    expect(MinuteJobsCheck::new()->run()->status)->toEqual(Status::ok());

    $this->artisan('scheduler:tick')->assertFailed();
    $esito = MinuteJobsCheck::new()->run();

    expect($esito->status)->toEqual(Status::failed())
        ->and($esito->getNotificationMessage())->toContain('events:publish-due (5 volte di fila')->toContain('RuntimeException')
        ->not->toContain('ticketing:promote');
});

it('il controllo diventa rosso quando un lavoro viene saltato da troppo tempo per un blocco rimasto preso', function (): void {
    /* Un processo ucciso dall'hosting: il blocco resta preso e il giro salta il lavoro, senza errori. */
    $this->travelTo('2026-12-02 10:00:00');
    lavoriCheSiSegnano();
    $this->artisan('scheduler:tick')->assertSuccessful();
    expect(Cache::lock(MinuteTick::lockName('ticketing:promote'), 3600)->get())->toBeTrue();

    $this->travelTo('2026-12-02 10:30:00');
    $this->artisan('scheduler:tick')->assertSuccessful();
    expect(MinuteJobsCheck::new()->run()->status)->toEqual(Status::ok());

    $this->travelTo('2026-12-02 10:31:00');
    $this->artisan('scheduler:tick')->assertSuccessful();
    $esito = MinuteJobsCheck::new()->run();

    expect($esito->status)->toEqual(Status::failed())
        ->and($esito->getNotificationMessage())->toContain('ticketing:promote (ultimo successo 31 minuti fa)')
        ->not->toContain('events:publish-due');
});

it('misura anche un lavoro che non è mai riuscito, dal primo giro in cui compare', function (): void {
    $this->travelTo('2026-12-02 10:00:00');
    lavoriCheSiSegnano();
    expect(Cache::lock(MinuteTick::lockName('ticketing:promote'), 3600)->get())->toBeTrue();

    $this->artisan('scheduler:tick')->assertSuccessful();
    $this->travelTo('2026-12-02 10:31:00');

    expect(MinuteJobsCheck::new()->run()->getNotificationMessage())->toContain('ticketing:promote (mai riuscito in 31 minuti)');
});

it('tiene i blocchi dei lavori del giro entro un quarto d ora, la lista d attesa compresa', function (): void {
    /* Un blocco rimasto preso da un processo ucciso ferma il lavoro fino alla scadenza: con 1440 minuti, un giorno senza promozioni. */
    expect(MinuteTick::JOBS['ticketing:promote'])->toBe(15)
        ->and(max(MinuteTick::JOBS))->toBeLessThanOrEqual(15);
});
