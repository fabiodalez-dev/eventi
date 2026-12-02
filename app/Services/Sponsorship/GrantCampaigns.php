<?php

declare(strict_types=1);

namespace App\Services\Sponsorship;

use App\Enums\EventStatus;
use App\Enums\PromotionMode;
use App\Enums\SponsorshipStatus;
use App\Models\Event;
use App\Models\Sponsorship;
use App\Models\SponsorshipGrant;
use App\Models\User;
use App\Support\Sponsorship\SponsorableEvents;
use Carbon\CarbonImmutable;
use Illuminate\Database\Eloquent\Builder;
use Illuminate\Database\Query\Builder as QueryBuilder;
use Illuminate\Database\Query\JoinClause;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Gate;

/**
 * Le campagne che nascono da un'abilitazione: scelte una per una dal
 * committente (`choose`), messe dalla redazione approvando una richiesta che
 * indicava già l'evento (`attach`), o create da sole per tutti gli eventi in
 * modalità automatica (`sync`).
 *
 * In tutte e tre le strade l'evento deve essere sponsorizzabile — pubblicato e
 * con una data ancora da fare — e lo controlla il server, non la pagina.
 *
 * Le campagne automatiche nascono quando succede qualcosa — si salva
 * l'abilitazione (`sync`), si pubblica o si sposta un evento (`syncEvent`),
 * arriva la data di inizio (`syncStarted`) — e una riconciliazione oraria
 * (`reconcile`) raccoglie quello che resta.
 */
final class GrantCampaigns
{
    public function choose(User $user, SponsorshipGrant $grant, Event $event): Sponsorship
    {
        Gate::forUser($user)->authorize('update', $event);

        return $this->attach($grant, $event);
    }

    /** Senza controllo dell'utente: la usa chi ha già deciso, cioè la redazione che approva. */
    public function attach(SponsorshipGrant $grant, Event $event): Sponsorship
    {
        return DB::transaction(function () use ($grant, $event): Sponsorship {
            $grant = SponsorshipGrant::query()->lockForUpdate()->findOrFail($grant->id);
            abort_unless($grant->mode === PromotionMode::Selected && $grant->coversEvent($event)
                && SponsorableEvents::isSponsorable($event)
                && SponsorshipGrant::active()->whereKey($grant->id)->exists(), 403);

            $campaign = $this->campaign($grant, $event);
            abort_if($campaign->trashed(), 403);
            $campaign->update(['status' => SponsorshipStatus::Active]);

            return $campaign;
        });
    }

    /**
     * Un'abilitazione appena salvata: le date delle sue campagne seguono le
     * sue e, in modalità automatica, ogni suo evento sponsorizzabile ha la
     * propria campagna. La chiama chi la salva: le pagine del pannello,
     * l'app della redazione, l'approvazione di un ordine, la procedura
     * guidata delle campagne.
     */
    public function sync(SponsorshipGrant $grant): void
    {
        if (! SponsorshipGrant::active()->whereKey($grant->id)->exists()) {
            return;
        }
        $grant->sponsorships()->update(['starts_at' => $grant->starts_at, 'ends_at' => $grant->ends_at]);
        if ($grant->mode !== PromotionMode::Automatic) {
            return;
        }
        $this->createMissing(grantIds: [(int) $grant->id]);
    }

    /**
     * Un evento appena pubblicato, importato, spostato o con una data rimessa
     * in programma: se un'abilitazione automatica attiva lo copre e non ha
     * ancora la sua campagna, nasce adesso. La chiamano gli observer di
     * `Event` e `EventOccurrence` e l'import.
     */
    public function syncEvent(Event $event): int
    {
        if ($event->status !== EventStatus::Published || $event->trashed()) {
            return 0;
        }

        return $this->createMissing(eventId: (int) $event->id);
    }

    /**
     * Le abilitazioni entrate in vigore negli ultimi minuti senza che nessuno
     * le salvasse: è arrivata la data di inizio, o quella del pagamento. Gira
     * ogni minuto dentro `scheduler:tick`, e quando non c'è niente costa una
     * query.
     */
    public function syncStarted(int $minutes = 5, ?CarbonImmutable $now = null): int
    {
        $now ??= CarbonImmutable::now('UTC');
        $since = $now->subMinutes($minutes);

        $started = SponsorshipGrant::active($now)
            ->where(fn (Builder $query) => $query->where('starts_at', '>', $since)->orWhere('paid_at', '>', $since))
            ->get();

        foreach ($started as $grant) {
            $this->sync($grant);
        }

        return $started->count();
    }

    /**
     * La riconciliazione oraria: rimette a posto quello che nessun salvataggio
     * ha segnalato (un locale tornato approvato, un giro saltato). Due query
     * quando è tutto in ordine: una cerca le campagne con le date diverse da
     * quelle della loro abilitazione, una le coppie abilitazione-evento senza
     * campagna.
     *
     * Prima girava ogni minuto e per ogni abilitazione attiva faceva una
     * `exists`, un `UPDATE` senza condizioni e un `firstOrCreate` per evento.
     *
     * @return array{dates: int, created: int}
     */
    public function reconcile(?CarbonImmutable $now = null): array
    {
        $now ??= CarbonImmutable::now('UTC');

        $misaligned = SponsorshipGrant::active($now)
            ->whereHas('sponsorships', fn (Builder $campaigns) => $campaigns->where(fn (Builder $dates) => $dates
                ->whereColumn('sponsorships.starts_at', '!=', 'sponsorship_grants.starts_at')
                ->orWhereColumn('sponsorships.ends_at', '!=', 'sponsorship_grants.ends_at')))
            ->get();

        foreach ($misaligned as $grant) {
            $grant->sponsorships()->update(['starts_at' => $grant->starts_at, 'ends_at' => $grant->ends_at]);
        }

        return ['dates' => $misaligned->count(), 'created' => $this->createMissing(now: $now)];
    }

    /**
     * Crea le campagne che mancano: **una query** trova le coppie
     * (abilitazione automatica attiva, evento sponsorizzabile che copre) senza
     * una riga in `sponsorships` — cestinate comprese, perché una campagna
     * tolta dalla redazione non deve rinascere. Poi si scrive solo per quelle.
     *
     * @param  list<int>|null  $grantIds
     */
    private function createMissing(?array $grantIds = null, ?int $eventId = null, ?CarbonImmutable $now = null): int
    {
        $now ??= CarbonImmutable::now('UTC');

        $pairs = SponsorableEvents::scope(Event::query(), $now)
            // Come `SponsorshipGrant::eventsQuery()`: il locale se c'è, altrimenti l'organizzatore.
            ->join('sponsorship_grants', fn (JoinClause $join) => $join
                ->where(fn (JoinClause $venue) => $venue->whereNotNull('sponsorship_grants.venue_id')
                    ->whereColumn('sponsorship_grants.venue_id', 'events.venue_id'))
                ->orWhere(fn (JoinClause $organizer) => $organizer->whereNull('sponsorship_grants.venue_id')
                    ->whereColumn('sponsorship_grants.organizer_id', 'events.organizer_id')))
            ->where('sponsorship_grants.mode', PromotionMode::Automatic->value)
            ->whereIn('sponsorship_grants.id', SponsorshipGrant::active($now)->select('sponsorship_grants.id'))
            ->when($grantIds !== null, fn (Builder $query) => $query->whereIn('sponsorship_grants.id', $grantIds ?? []))
            ->when($eventId !== null, fn (Builder $query) => $query->where('events.id', $eventId))
            ->whereNotExists(fn (QueryBuilder $existing) => $existing->selectRaw('1')->from('sponsorships')
                ->whereColumn('sponsorships.sponsorship_grant_id', 'sponsorship_grants.id')
                ->whereColumn('sponsorships.event_id', 'events.id')
                ->whereColumn('sponsorships.placement', 'sponsorship_grants.placement'))
            ->toBase()
            ->select(['events.id as event_id', 'sponsorship_grants.id as grant_id'])
            ->orderBy('sponsorship_grants.id')->orderBy('events.id')
            ->get();

        if ($pairs->isEmpty()) {
            return 0;
        }

        $grants = SponsorshipGrant::query()->with(['venue', 'organizer'])->findMany($pairs->pluck('grant_id')->unique())->keyBy('id');
        $events = Event::query()->findMany($pairs->pluck('event_id')->unique())->keyBy('id');
        $created = 0;

        foreach ($pairs as $pair) {
            $grant = $grants->get($pair->grant_id);
            $event = $events->get($pair->event_id);

            if ($grant instanceof SponsorshipGrant && $event instanceof Event) {
                $created += $this->campaign($grant, $event)->wasRecentlyCreated ? 1 : 0;
            }
        }

        return $created;
    }

    private function campaign(SponsorshipGrant $grant, Event $event): Sponsorship
    {
        return Sponsorship::withTrashed()->firstOrCreate([
            'sponsorship_grant_id' => $grant->id, 'event_id' => $event->id, 'placement' => $grant->placement,
        ], [
            'city_id' => $event->city_id, 'created_by' => $grant->created_by,
            'status' => SponsorshipStatus::Active, 'starts_at' => $grant->starts_at, 'ends_at' => $grant->ends_at,
            'advertiser_name' => $grant->sponsorName(), 'weight' => 1, 'priority' => 0, 'currency' => 'EUR',
        ]);
    }
}
