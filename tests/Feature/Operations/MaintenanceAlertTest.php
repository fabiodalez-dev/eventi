<?php

declare(strict_types=1);

use App\Support\Health\MaintenanceModeCheck;
use App\Support\Health\ScheduledTasksCheck;
use Illuminate\Console\Scheduling\Event;
use Illuminate\Console\Scheduling\Schedule;
use Illuminate\Contracts\Foundation\MaintenanceMode;
use Illuminate\Filesystem\Filesystem;
use Illuminate\Support\Facades\Queue;
use Spatie\Health\Checks\Check;
use Spatie\Health\Checks\Checks\QueueCheck;
use Spatie\Health\Enums\Status;
use Spatie\Health\Facades\Health;

/*
 * Il sito rimasto in manutenzione dopo un rilascio fermo alle migrazioni.
 *
 * Restare chiuso è una scelta (`docs/CI-CD.md`); che nessuno lo venisse a
 * sapere no: in manutenzione lo scheduler salta tutto, quindi anche il
 * comando che manda gli allarmi. Qui si prova la catena intera — lo scheduler
 * lo esegue a sito chiuso, il controllo diventa rosso, l'email parte davvero.
 */
beforeEach(function (): void {
    $this->radice = sys_get_temp_dir().'/eventi-manutenzione-test-'.bin2hex(random_bytes(8));
    mkdir($this->radice.'/framework', 0700, true);
    mkdir($this->radice.'/app/private', 0700, true);
    $this->app->useStoragePath($this->radice);

    /* Il sito chiuso da tanti minuti: la data è quella del file di `artisan down`. */
    $this->chiusoDa = function (int $minuti): void {
        file_put_contents(storage_path('framework/down'), '{}');
        touch(storage_path('framework/down'), now()->subMinutes($minuti)->getTimestamp());
    };
});

afterEach(function (): void {
    (new Filesystem)->deleteDirectory($this->radice);
});

function comandoSchedulato(string $nome): Event
{
    return collect(app(Schedule::class)->events())
        ->first(fn (Event $event): bool => str_ends_with((string) $event->command, ' '.$nome));
}

it('a sito aperto non dice niente', function (): void {
    $esito = MaintenanceModeCheck::new()->run();

    expect($esito->status)->toEqual(Status::ok())
        ->and($esito->getShortSummary())->toBe('sito aperto');
});

it('non si allarma per la manutenzione di un rilascio normale', function (): void {
    ($this->chiusoDa)(3);

    $esito = MaintenanceModeCheck::new()->run();

    expect($esito->status)->toEqual(Status::ok())
        ->and($esito->meta['minuti'])->toBe(3);
});

it('diventa rosso quando il sito è chiuso da più di dieci minuti', function (): void {
    ($this->chiusoDa)(10);
    expect(MaintenanceModeCheck::new()->run()->status)->toEqual(Status::ok());

    ($this->chiusoDa)(11);
    $esito = MaintenanceModeCheck::new()->run();

    expect($esito->status)->toEqual(Status::failed())
        ->and($esito->getNotificationMessage())->toContain('in manutenzione da 11 minuti')->toContain('RUNBOOK');
});

it('prende la soglia dalla configurazione', function (): void {
    config(['operations.maintenance.alert_after_minutes' => 30]);
    ($this->chiusoDa)(11);

    expect(MaintenanceModeCheck::new()->run()->status)->toEqual(Status::ok());
});

it('conta i minuti anche quando la manutenzione non sta su file', function (): void {
    /* Con un altro driver non c'è una data da leggere: vale la prima volta che il controllo trova il sito chiuso. */
    $this->app->instance(MaintenanceMode::class, new class implements MaintenanceMode
    {
        public function activate(array $payload): void {}

        public function deactivate(): void {}

        public function active(): bool
        {
            return true;
        }

        public function data(): array
        {
            return [];
        }
    });

    $this->travelTo('2026-12-02 10:00:00');
    expect(MaintenanceModeCheck::new()->run()->status)->toEqual(Status::ok());

    $this->travelTo('2026-12-02 10:11:00');
    expect(MaintenanceModeCheck::new()->run()->status)->toEqual(Status::failed());
});

it('fa girare i controlli di salute e il battito dello scheduler anche a sito chiuso', function (): void {
    /* È ciò che `schedule:run` guarda prima di saltare un comando in manutenzione. */
    expect(comandoSchedulato('health:check')->runsInMaintenanceMode())->toBeTrue()
        ->and(comandoSchedulato('health:schedule-check-heartbeat')->runsInMaintenanceMode())->toBeTrue()
        /* Gli altri no: a sito chiuso non si importa e non si notifica. */
        ->and(comandoSchedulato('import:run')->runsInMaintenanceMode())->toBeFalse()
        ->and(comandoSchedulato('notifications:send')->runsInMaintenanceMode())->toBeFalse();
});

it('a sito chiuso manda davvero l avviso, per email e senza passare dalla coda', function (): void {
    /*
     * La coda a sito chiuso è ferma: un avviso accodato resterebbe lì fino
     * alla riapertura, cioè arriverebbe quando non serve più.
     */
    Queue::fake();
    config(['health.notifications.enabled' => true, 'health.notifications.mail.to' => ['allarmi@example.test']]);
    Health::clearChecks();
    Health::checks([MaintenanceModeCheck::new()->label(__('health.labels.maintenance'))]);

    ($this->chiusoDa)(12);
    expect(app()->isDownForMaintenance())->toBeTrue();

    $this->artisan('health:check')->assertSuccessful();

    $messaggi = app('mailer')->getSymfonyTransport()->messages();

    expect($messaggi)->toHaveCount(1)
        ->and($messaggi[0]->getOriginalMessage()->getTo()[0]->getAddress())->toBe('allarmi@example.test')
        ->and($messaggi[0]->getOriginalMessage()->getHtmlBody())->toContain('Sito in manutenzione')->toContain('in manutenzione da 12 minuti');

    Queue::assertNothingPushed();
});

it('a sito chiuso non giudica coda e comandi schedulati, che sono fermi per costruzione', function (): void {
    /*
     * Andrebbero in rosso dopo cinque minuti, prima del controllo sulla
     * manutenzione, e si prenderebbero l'unico avviso dell'ora per dire una
     * cosa che non è il guasto.
     */
    $controlli = Health::registeredChecks()->keyBy(fn (Check $check): string => $check::class);

    expect($controlli[QueueCheck::class]->shouldRun())->toBeTrue()
        ->and($controlli[ScheduledTasksCheck::class]->shouldRun())->toBeTrue()
        ->and($controlli[MaintenanceModeCheck::class]->shouldRun())->toBeTrue();

    ($this->chiusoDa)(1);

    expect($controlli[QueueCheck::class]->shouldRun())->toBeFalse()
        ->and($controlli[ScheduledTasksCheck::class]->shouldRun())->toBeFalse()
        ->and($controlli[MaintenanceModeCheck::class]->shouldRun())->toBeTrue()
        ->and(config('health.treat_skipped_as_failure'))->toBeFalse();
});
