<?php

declare(strict_types=1);

use App\Models\ImportRun;
use App\Models\ImportSource;
use App\Models\User;
use App\Services\Import\HostResolver;
use App\Services\Import\ImportRunner;
use App\Support\SecurityLog;
use Carbon\Carbon;
use Illuminate\Console\Scheduling\Event;
use Illuminate\Console\Scheduling\Schedule;
use Illuminate\Support\Facades\DB;
use Laravel\Sanctum\PersonalAccessToken;
use Spatie\ScheduleMonitor\Support\ScheduledTasks\ScheduledTaskFactory;
use Tests\Support\IcsFixtures;

/*
 * Le tabelle che crescevano senza limite: il registro attività, che porta
 * indirizzo IP e user-agent di ogni accesso, e i token dell'app scaduti. Lo
 * storico degli import non ha bisogno di una potatura notturna: `ImportRunner`
 * tiene già le ultime `import.history_size` esecuzioni per sorgente, e l'ultimo
 * test qui lo fissa.
 */
afterEach(function (): void {
    Carbon::setTestNow();
});

/** @return array<string, Event> */
function potatureInCalendario(): array
{
    return collect(app(Schedule::class)->events())
        ->keyBy(fn (Event $event): string => trim(preg_replace('/^.*artisan[\'"]?\s*/', '', (string) $event->command) ?? ''))
        ->all();
}

it('conserva il registro attività per i novanta giorni dell’informativa', function (): void {
    expect(config('activitylog.clean_after_days'))->toBe(90)
        ->and((string) file_get_contents(database_path('seeders/PageSeeder.php')))
        ->toContain('**Registro delle azioni di redazione** — '.config('activitylog.clean_after_days').' giorni.');
});

it('cancella dal registro le righe oltre la soglia e tiene quelle recenti', function (): void {
    $utente = User::factory()->create();
    $oggi = Carbon::parse('2026-09-10 10:00:00');

    // Un accesso fallito di 91 giorni fa (con IP e user-agent) e una modifica di quattro mesi fa.
    Carbon::setTestNow($oggi->copy()->subDays(91));
    SecurityLog::accessoFallito($utente->email);
    Carbon::setTestNow($oggi->copy()->subDays(120));
    activity('event')->performedOn($utente)->log('vecchia modifica');

    // Dentro la soglia: 89 giorni fa e adesso.
    Carbon::setTestNow($oggi->copy()->subDays(89));
    activity('ticketing')->log('al limite');
    Carbon::setTestNow($oggi);
    SecurityLog::scrivi('token_emesso', $utente);

    expect(DB::table('activity_log')->count())->toBe(4);

    $this->artisan('activitylog:clean', ['--force' => true])->assertSuccessful();

    expect(DB::table('activity_log')->pluck('description')->all())
        ->toEqualCanonicalizing(['al limite', 'token_emesso']);
});

it('cancella i token dell’app scaduti da più di un giorno e tiene gli altri', function (): void {
    Carbon::setTestNow('2026-09-10 10:00:00');
    $utente = User::factory()->create();

    $scaduto = $utente->createToken('telefono vecchio', ['*'], now()->subDays(2))->accessToken;
    $appenaScaduto = $utente->createToken('scaduto stamattina', ['*'], now()->subHours(3))->accessToken;
    $valido = $utente->createToken('telefono', ['*'], now()->addDays(30))->accessToken;
    $senzaScadenza = $utente->createToken('senza scadenza')->accessToken;

    $this->artisan('sanctum:prune-expired', ['--hours' => 24])->assertSuccessful();

    expect(PersonalAccessToken::query()->pluck('id')->all())
        ->toEqualCanonicalizing([$appenaScaduto->id, $valido->id, $senzaScadenza->id])
        ->not->toContain($scaduto->id);
});

it('mette in calendario ogni notte le due potature, sorvegliate come le altre', function (): void {
    $comandi = potatureInCalendario();

    expect($comandi)->toHaveKeys(['activitylog:clean --force', 'sanctum:prune-expired --hours=24'])
        ->and($comandi['activitylog:clean --force']->getExpression())->toBe('0 0 * * *')
        ->and($comandi['sanctum:prune-expired --hours=24']->getExpression())->toBe('0 0 * * *')
        // Una riga al giorno ciascuna: se smettono di girare, `ScheduledTasksCheck` lo dice.
        ->and(ScheduledTaskFactory::createForEvent($comandi['activitylog:clean --force'])->shouldMonitor())->toBeTrue()
        ->and(ScheduledTaskFactory::createForEvent($comandi['sanctum:prune-expired --hours=24'])->shouldMonitor())->toBeTrue();
});

it('tiene lo storico delle esecuzioni entro il tetto per sorgente', function (): void {
    app()->bind(HostResolver::class, fn () => new class implements HostResolver
    {
        public function resolve(string $host): array
        {
            return ['93.184.216.34'];
        }
    });
    $sorgente = ImportSource::factory()->create(['city_id' => testCity()->getKey(), 'url' => IcsFixtures::URL,
        'default_category_id' => testCategory()->getKey()]);
    Carbon::setTestNow('2026-08-20 10:00:00');
    config()->set('import.history_size', 3);
    IcsFixtures::fake('three-date-forms');

    foreach (range(1, 5) as $giro) {
        Carbon::setTestNow(Carbon::now()->addHour());
        app(ImportRunner::class)->run($sorgente->fresh());
    }

    $rimaste = ImportRun::query()->where('import_source_id', $sorgente->getKey())->orderBy('id')->get();

    expect($rimaste)->toHaveCount(3)
        ->and($rimaste->last()->created_at->equalTo(Carbon::now()))->toBeTrue()
        ->and($rimaste->first()->created_at->equalTo(Carbon::now()->subHours(2)))->toBeTrue();
});
