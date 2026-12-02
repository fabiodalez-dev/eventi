<?php

declare(strict_types=1);

use App\Actions\ScheduleEventPublication;
use App\Enums\EventStatus;
use App\Services\Operations\MinuteTick;
use App\Services\Operations\SchedulerOverview;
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
        ->and($voci)->toHaveCount(7);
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
