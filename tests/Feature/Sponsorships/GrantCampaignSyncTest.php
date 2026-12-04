<?php

declare(strict_types=1);

use App\Enums\EventStatus;
use App\Enums\OccurrenceStatus;
use App\Enums\UserRole;
use App\Enums\VenueStatus;
use App\Models\Event;
use App\Models\EventOccurrence;
use App\Models\ImportSource;
use App\Models\Sponsorship;
use App\Models\SponsorshipGrant;
use App\Models\User;
use App\Models\Venue;
use App\Services\Import\HostResolver;
use App\Services\Import\ImportRunner;
use App\Services\Operations\MinuteTick;
use App\Services\Sponsorship\GrantCampaigns;
use Carbon\Carbon;
use Database\Seeders\RolesAndPermissionsSeeder;
use Illuminate\Console\Scheduling\Schedule;
use Illuminate\Support\Facades\DB;
use Tests\Support\IcsFixtures;

/*
 * Le campagne delle abilitazioni automatiche. Prima le teneva allineate un
 * lavoro che ogni minuto, per ogni abilitazione attiva, riscriveva le date di
 * tutte le campagne e faceva un `firstOrCreate` per ogni evento. Ora nascono
 * quando succede qualcosa — si salva l'abilitazione, si pubblica un evento,
 * arriva la data di inizio — e una riconciliazione oraria raccoglie il resto.
 */
beforeEach(function (): void {
    (new RolesAndPermissionsSeeder)->run();
    $this->venue = Venue::factory()->approved()->create();
    $this->admin = User::factory()->create();
    $this->admin->assignRole(UserRole::Admin->value);
});

/** @param  array<string, mixed>  $attributi */
function eventoDelLocale(array $attributi = [], bool $conData = true): Event
{
    $evento = Event::factory()->create(['venue_id' => test()->venue->id, 'city_id' => test()->venue->city_id,
        'status' => EventStatus::Published, ...$attributi]);

    if ($conData) {
        EventOccurrence::factory()->create(['event_id' => $evento->id, 'starts_at' => now()->addDays(3), 'ends_at' => now()->addDays(3)->addHours(2)]);
    }

    return $evento;
}

/**
 * Un'abilitazione automatica salvata come la salvano pannello, app e ordini:
 * la riga, poi `GrantCampaigns::sync()`.
 *
 * @param  array<string, mixed>  $attributi
 */
function abilitazioneAutomatica(array $attributi = []): SponsorshipGrant
{
    $abilitazione = SponsorshipGrant::create(['venue_id' => test()->venue->id, 'created_by' => test()->admin->id,
        'mode' => 'automatic', 'placement' => 'list_top', 'enabled' => true, 'complimentary' => true,
        'starts_at' => now()->subDay(), 'ends_at' => now()->addMonth(), ...$attributi]);
    app(GrantCampaigns::class)->sync($abilitazione);

    return $abilitazione;
}

function campagneDi(SponsorshipGrant $abilitazione): int
{
    return Sponsorship::withTrashed()->where('sponsorship_grant_id', $abilitazione->id)->count();
}

it('crea al salvataggio di un’abilitazione automatica le campagne dei soli eventi sponsorizzabili', function (): void {
    $primo = eventoDelLocale();
    $secondo = eventoDelLocale();
    eventoDelLocale(['status' => EventStatus::Draft]);
    eventoDelLocale(conData: false);

    $abilitazione = abilitazioneAutomatica();

    expect($abilitazione->sponsorships()->pluck('event_id')->all())->toEqualCanonicalizing([$primo->id, $secondo->id]);
});

it('porta sulle campagne le date nuove dell’abilitazione quando la si salva', function (): void {
    eventoDelLocale();
    $abilitazione = abilitazioneAutomatica();
    $fine = now()->addMonths(3)->startOfSecond();

    $abilitazione->update(['ends_at' => $fine]);
    app(GrantCampaigns::class)->sync($abilitazione);

    expect($abilitazione->sponsorships()->firstOrFail()->ends_at->equalTo($fine))->toBeTrue();
});

it('crea la campagna quando un evento coperto viene pubblicato', function (): void {
    $abilitazione = abilitazioneAutomatica();
    $evento = eventoDelLocale(['status' => EventStatus::Draft]);
    expect(campagneDi($abilitazione))->toBe(0);

    $evento->update(['status' => EventStatus::Published]);

    expect($abilitazione->sponsorships()->pluck('event_id')->all())->toBe([$evento->id]);
});

it('crea la campagna quando la data di un evento pubblicato viene rimessa in programma', function (): void {
    $abilitazione = abilitazioneAutomatica();
    $evento = eventoDelLocale(conData: false);
    $data = EventOccurrence::factory()->create(['event_id' => $evento->id, 'starts_at' => now()->addDays(5), 'ends_at' => now()->addDays(5)->addHours(2),
        'status' => OccurrenceStatus::Cancelled]);
    app(GrantCampaigns::class)->reconcile();
    expect(campagneDi($abilitazione))->toBe(0);

    $data->update(['status' => OccurrenceStatus::Scheduled]);

    expect($abilitazione->sponsorships()->pluck('event_id')->all())->toBe([$evento->id]);
});

it('lascia alla riconciliazione oraria la data nuova di un evento già pubblicato', function (): void {
    $abilitazione = abilitazioneAutomatica();
    $evento = eventoDelLocale(conData: false);

    EventOccurrence::factory()->create(['event_id' => $evento->id, 'starts_at' => now()->addDays(5), 'ends_at' => now()->addDays(5)->addHours(2)]);
    expect(campagneDi($abilitazione))->toBe(0);

    expect(app(GrantCampaigns::class)->reconcile()['created'])->toBe(1)
        ->and($abilitazione->sponsorships()->pluck('event_id')->all())->toBe([$evento->id]);
});

it('crea la campagna dell’evento importato insieme all’evento', function (): void {
    app()->bind(HostResolver::class, fn () => new class implements HostResolver
    {
        public function resolve(string $host): array
        {
            return ['93.184.216.34'];
        }
    });
    Carbon::setTestNow('2026-08-20 10:00:00');
    $abilitazione = abilitazioneAutomatica();
    $sorgente = ImportSource::factory()->create(['city_id' => $this->venue->city_id, 'venue_id' => $this->venue->id,
        'url' => IcsFixtures::URL, 'default_category_id' => testCategory()->getKey()]);
    IcsFixtures::fake('three-date-forms');

    $resoconto = app(ImportRunner::class)->run($sorgente)->toArray();

    expect($resoconto['created'])->toBe(3)
        ->and(campagneDi($abilitazione))->toBe(3);

    Carbon::setTestNow();
});

it('crea la campagna quando un evento passa al locale abilitato', function (): void {
    $abilitazione = abilitazioneAutomatica();
    $altrove = Venue::factory()->approved()->create(['city_id' => $this->venue->city_id]);
    $evento = eventoDelLocale(['venue_id' => $altrove->id]);
    expect(campagneDi($abilitazione))->toBe(0);

    $evento->update(['venue_id' => $this->venue->id]);

    expect(campagneDi($abilitazione))->toBe(1);
});

it('non crea campagne per un’abilitazione a scelta, spenta o di un locale non approvato', function (array $attributi, ?VenueStatus $stato): void {
    if ($stato !== null) {
        $this->venue->update(['status' => $stato]);
    }
    $abilitazione = abilitazioneAutomatica($attributi);

    eventoDelLocale();
    app(GrantCampaigns::class)->reconcile();

    expect(campagneDi($abilitazione))->toBe(0);
})->with([
    'a scelta' => [['mode' => 'selected'], null],
    'spenta' => [['enabled' => false], null],
    'non pagata' => [['complimentary' => false, 'amount_cents' => 5000, 'paid_at' => null], null],
    'scaduta' => [['starts_at' => '2026-01-01 00:00:00', 'ends_at' => '2026-02-01 00:00:00'], null],
    'locale sospeso' => [[], VenueStatus::Suspended],
]);

it('non crea la campagna per una pubblicazione annullata con la sua transazione', function (): void {
    $abilitazione = abilitazioneAutomatica();
    $evento = eventoDelLocale(['status' => EventStatus::Draft]);

    DB::beginTransaction();
    $evento->update(['status' => EventStatus::Published]);
    DB::rollBack();

    expect(campagneDi($abilitazione))->toBe(0)
        ->and($evento->fresh()->status)->toBe(EventStatus::Draft);
});

it('fa nascere la campagna nel minuto in cui l’abilitazione comincia', function (): void {
    $evento = eventoDelLocale();
    $abilitazione = abilitazioneAutomatica(['starts_at' => now()->addHour()]);
    expect(campagneDi($abilitazione))->toBe(0)
        ->and(app(GrantCampaigns::class)->syncStarted())->toBe(0);

    $this->travel(61)->minutes();
    $this->artisan('scheduler:tick', ['--only' => MinuteTick::GRANTS_STARTED])->assertSuccessful();

    expect($abilitazione->sponsorships()->pluck('event_id')->all())->toBe([$evento->id]);

    // Dieci minuti dopo non la riguarda più: quel giro costa una query e non scrive.
    $this->travel(10)->minutes();
    expect(app(GrantCampaigns::class)->syncStarted())->toBe(0);
});

it('recupera ogni ora quello che nessun salvataggio ha segnalato', function (): void {
    $abilitazione = abilitazioneAutomatica();
    $evento = eventoDelLocale(['status' => EventStatus::Draft]);
    // Una pubblicazione scritta senza passare dal modello: nessun observer se ne accorge.
    DB::table('events')->where('id', $evento->id)->update(['status' => EventStatus::Published->value]);
    expect(campagneDi($abilitazione))->toBe(0);

    $esito = app(GrantCampaigns::class)->reconcile();

    expect($esito)->toBe(['dates' => 0, 'created' => 1])
        ->and($abilitazione->sponsorships()->pluck('event_id')->all())->toBe([$evento->id]);
});

it('riconcilia con due letture e nessuna scrittura quando è tutto in ordine, quanti che siano gli eventi', function (): void {
    foreach (range(1, 12) as $numero) {
        eventoDelLocale();
    }
    $abilitazione = abilitazioneAutomatica();
    expect(campagneDi($abilitazione))->toBe(12);
    $aggiornate = $abilitazione->sponsorships()->pluck('updated_at', 'id')->map->toDateTimeString()->all();

    $this->travel(30)->minutes();
    DB::flushQueryLog();
    DB::enableQueryLog();
    $esito = app(GrantCampaigns::class)->reconcile();
    $query = collect(DB::getQueryLog())->pluck('query');
    DB::disableQueryLog();

    expect($esito)->toBe(['dates' => 0, 'created' => 0])
        ->and($query)->toHaveCount(2)
        ->and($query->filter(fn (string $sql): bool => (bool) preg_match('/^\s*(insert|update|delete)/i', $sql)))->toBeEmpty()
        // Prima ogni giro riscriveva le date di tutte le campagne, `updated_at` compreso.
        ->and($abilitazione->sponsorships()->pluck('updated_at', 'id')->map->toDateTimeString()->all())->toBe($aggiornate);
});

it('riallinea le date delle sole campagne rimaste indietro', function (): void {
    eventoDelLocale();
    eventoDelLocale();
    $abilitazione = abilitazioneAutomatica();
    $indietro = $abilitazione->sponsorships()->orderBy('id')->firstOrFail();
    DB::table('sponsorships')->where('id', $indietro->id)->update(['ends_at' => now()->addDays(2)->toDateTimeString()]);

    $esito = app(GrantCampaigns::class)->reconcile();

    expect($esito)->toBe(['dates' => 1, 'created' => 0])
        ->and($indietro->fresh()->ends_at->equalTo($abilitazione->fresh()->ends_at))->toBeTrue();
});

it('non fa rinascere una campagna che la redazione ha tolto', function (): void {
    eventoDelLocale();
    $abilitazione = abilitazioneAutomatica();
    $abilitazione->sponsorships()->firstOrFail()->delete();

    app(GrantCampaigns::class)->reconcile();
    app(GrantCampaigns::class)->sync($abilitazione);

    expect(campagneDi($abilitazione))->toBe(1)
        ->and($abilitazione->sponsorships()->count())->toBe(0);
});

it('mette in calendario la riconciliazione una volta all’ora', function (): void {
    $voce = collect(app(Schedule::class)->events())->first(fn ($evento): bool => $evento->description === 'sponsorship-grants:sync');

    expect($voce)->not->toBeNull()
        ->and($voce->getExpression())->toBe('0 * * * *')
        ->and($voce->withoutOverlapping)->toBeTrue();
});
