<?php

declare(strict_types=1);

use App\Exceptions\ImportException;
use App\Jobs\Import\ImportSourceJob;
use App\Models\Event;
use App\Models\ImportRun;
use App\Models\ImportSource;
use App\Services\Import\HostResolver;
use App\Services\Import\ImportRunner;
use Carbon\Carbon;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\Http;
use Tests\Support\IcsFixtures;

/*
 * Una sorgente non si legge due volte insieme. Succedeva per due strade: la
 * coda riconsegnava un import lento dopo 90 secondi mentre il lavoro ne aveva
 * 120 per finire, e `ShouldBeUnique` non sapeva niente di una lettura partita
 * fuori dalla coda («Leggi adesso», `import:run --sync`).
 */
beforeEach(function (): void {
    app()->bind(HostResolver::class, fn () => new class implements HostResolver
    {
        public function resolve(string $host): array
        {
            return ['93.184.216.34'];
        }
    });
    $this->city = testCity();
    $this->category = testCategory();
    $this->source = ImportSource::factory()->create([
        'city_id' => $this->city->getKey(),
        'url' => IcsFixtures::URL,
        'default_category_id' => $this->category->getKey(),
    ]);

    Carbon::setTestNow(localInstant($this->city, '2026-08-20 12:00:00'));
});

afterEach(function (): void {
    Carbon::setTestNow();
});

/**
 * Il calendario risponde, ma mentre la prima lettura lo sta scaricando ne
 * parte un'altra sulla stessa sorgente: `$durante` è ciò che fa l'altra.
 */
function calendarioConLetturaConcorrente(Closure $durante): void
{
    $scaricamenti = 0;

    Http::fake([IcsFixtures::URL => function () use (&$scaricamenti, $durante) {
        if (++$scaricamenti === 1) {
            $durante();
        }

        return Http::response(IcsFixtures::body('three-date-forms'), 200, ['Content-Type' => 'text/calendar']);
    }]);
}

it('rifiuta una seconda lettura della stessa sorgente mentre la prima è in corso', function (): void {
    $seconda = null;

    calendarioConLetturaConcorrente(function () use (&$seconda): void {
        try {
            app(ImportRunner::class)->run($this->source->fresh());
        } catch (ImportException $exception) {
            $seconda = $exception;
        }
    });

    $report = app(ImportRunner::class)->run($this->source)->toArray();

    expect($seconda)->toBeInstanceOf(ImportException::class)
        ->and($seconda->isAlreadyRunning())->toBeTrue()
        ->and($seconda->getMessage())->toBe(__('import.errors.already_running'))
        // Una sola lettura ha scritto: tre eventi creati, nessuno «aggiornato» da un secondo giro.
        ->and($report['created'])->toBe(3)
        ->and($report['unchanged'])->toBe(0)
        ->and(Event::query()->count())->toBe(3)
        ->and(ImportRun::query()->where('import_source_id', $this->source->getKey())->count())->toBe(1)
        // La lettura rifiutata non è un guasto della sorgente.
        ->and($this->source->fresh()->last_error)->toBeNull();
});

it('non fa importare al lavoro di coda una sorgente già in lettura', function (): void {
    $rimessoInCoda = null;

    calendarioConLetturaConcorrente(function () use (&$rimessoInCoda): void {
        $lavoro = new ImportSourceJob((int) $this->source->getKey());
        $lavoro->withFakeQueueInteractions();
        $lavoro->handle(app(ImportRunner::class));

        $lavoro->assertReleased(config()->integer('import.lock_seconds'));
        $rimessoInCoda = true;
    });

    app(ImportRunner::class)->run($this->source);

    expect($rimessoInCoda)->toBeTrue()
        ->and(Event::query()->count())->toBe(3)
        ->and(ImportRun::query()->where('import_source_id', $this->source->getKey())->count())->toBe(1);
});

it('lascia leggere insieme due sorgenti diverse', function (): void {
    $altra = ImportSource::factory()->create([
        'city_id' => $this->city->getKey(),
        'url' => 'https://altro.test/eventi.ics',
        'default_category_id' => $this->category->getKey(),
    ]);
    Http::fake(['https://altro.test/*' => Http::response(IcsFixtures::body('three-date-forms'), 200, ['Content-Type' => 'text/calendar'])]);

    $concorrente = null;
    calendarioConLetturaConcorrente(function () use (&$concorrente, $altra): void {
        $concorrente = app(ImportRunner::class)->run($altra)->toArray();
    });

    app(ImportRunner::class)->run($this->source);

    expect($concorrente['created'])->toBe(3)
        ->and(ImportRun::query()->count())->toBe(2);
});

it('libera la sorgente a lettura finita, anche quando fallisce', function (): void {
    // La prima volta risponde una pagina di cortesia, la seconda il calendario.
    Http::fake([IcsFixtures::URL => Http::sequence()
        ->push('non è un calendario', 200, ['Content-Type' => 'text/html'])
        ->push(IcsFixtures::body('three-date-forms'), 200, ['Content-Type' => 'text/calendar'])]);

    expect(fn () => app(ImportRunner::class)->run($this->source))->toThrow(ImportException::class);

    expect(app(ImportRunner::class)->run($this->source->fresh())->toArray()['created'])->toBe(3);
});

it('tiene il lock della sorgente finché scrive e lo libera da solo se il processo muore', function (): void {
    $nome = 'import:sorgente:'.$this->source->getKey();
    $durante = null;

    calendarioConLetturaConcorrente(function () use ($nome, &$durante): void {
        $durante = Cache::lock($nome, 10)->get();
    });
    app(ImportRunner::class)->run($this->source);

    expect($durante)->toBeFalse();

    // Un processo ucciso a metà lascia il lock preso: dopo `import.lock_seconds` la sorgente torna leggibile.
    expect(Cache::lock($nome, config()->integer('import.lock_seconds'))->get())->toBeTrue()
        ->and(fn () => app(ImportRunner::class)->run($this->source->fresh()))->toThrow(ImportException::class);

    Carbon::setTestNow(Carbon::now()->addSeconds(config()->integer('import.lock_seconds') + 1));

    expect(app(ImportRunner::class)->run($this->source->fresh())->toArray()['unchanged'])->toBe(3);
});

it('considera perso un lavoro di coda solo dopo il tempo massimo di un import', function (): void {
    $configurazione = require base_path('config/queue.php');

    expect($configurazione['connections']['database']['retry_after'])
        ->toBeGreaterThan(config()->integer('import.job.timeout'))
        ->and(config()->integer('import.lock_seconds'))->toBeGreaterThan(config()->integer('import.job.timeout'));
});
