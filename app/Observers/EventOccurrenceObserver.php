<?php

declare(strict_types=1);

namespace App\Observers;

use App\Actions\Account\SaveOccurrenceForFollowers;
use App\Enums\EventStatus;
use App\Enums\OccurrenceStatus;
use App\Models\Category;
use App\Models\City;
use App\Models\Event;
use App\Models\EventOccurrence;
use App\Models\Venue;
use App\Services\Notifications\NotificationScheduler;
use App\Services\Sponsorship\GrantCampaigns;
use App\Services\Ticketing\AvailabilityAlerts;
use App\Support\ContentVersion;
use Carbon\Carbon;
use Carbon\CarbonImmutable;
use DateTimeInterface;
use Illuminate\Support\Facades\DB;
use Illuminate\Validation\ValidationException;

/**
 * Le due colonne calcolate di `event_occurrences` (§8.2 e §8.3) nascono qui e
 * solo qui: sono persistite e indicizzate, e nessuna parte dell'applicazione le
 * scrive a mano.
 *
 * ```
 * business_date =
 *     data locale - 1 giorno   se l'ora locale di starts_at sta in [00:00, city.night_cutoff_time)
 *                              E la categoria dell'evento ha is_nightlife = true
 *     data locale              altrimenti
 *
 * effective_ends_at =
 *     ends_at                                        se presente
 *     fine dell'orario di apertura del giorno        se is_all_day
 *     starts_at + category.default_duration_minutes  altrimenti
 *     fine della giornata locale                     se la categoria non dichiara una durata
 * ```
 *
 * Il doppio vincolo di §8.2 è voluto: un cutoff applicato alla sola città non
 * distinguerebbe un after techno da un convegno mattutino.
 */
final class EventOccurrenceObserver
{
    /**
     * Chiavi accettate in `venues.opening_hours`, nell'ordine ISO della
     * settimana. Il formato è
     * `{"mon": [{"open": "10:00", "close": "18:00"}], ...}`; una fascia che
     * chiude prima di aprire attraversa la mezzanotte.
     */
    private const WEEKDAY_KEYS = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'];

    /**
     * Gli attributi che una data generata eredita dalla serie: se uno di questi
     * viene modificato a mano, quella data non segue più la regola.
     */
    private const SERIES_ATTRIBUTES = ['starts_at', 'ends_at', 'doors_at', 'is_all_day', 'status', 'practical_details', 'cost_breakdown'];

    /**
     * Una data aggiunta, spostata o annullata cambia i conteggi del calendario
     * mensile, che §12.3 tiene in cache per mezz'ora: la si invalida qui.
     */
    public function saved(EventOccurrence $occurrence): void
    {
        $event = $this->forgetCalendar($occurrence);

        /*
         * Una data spostata o rimessa in programma può rendere di nuovo
         * sponsorizzabile un evento pubblicato che aveva solo date passate o
         * annullate: se un'abilitazione automatica lo copre, la campagna
         * nasce adesso. Una data **nuova** su un evento già pubblicato la
         * raccoglie la riconciliazione oraria (`GrantCampaigns::reconcile`).
         */
        if ($event instanceof Event && $event->status === EventStatus::Published
            && $occurrence->wasChanged(['status', 'starts_at', 'ends_at', 'effective_ends_at', 'deleted_at'])) {
            DB::afterCommit(static fn () => app(GrantCampaigns::class)->syncEvent($event));
        }
    }

    public function creating(EventOccurrence $occurrence): void
    {
        // Prenota il numero sotto lock, anche per import concorrenti.
        // Il contatore non dipende dalle date rimaste dopo una cancellazione.
        $occurrence->url_number = DB::transaction(function () use ($occurrence): int {
            $event = DB::table('events')->where('id', $occurrence->event_id)->lockForUpdate()->first();
            if ($event === null) {
                throw ValidationException::withMessages(['event_id' => 'Evento inesistente.']);
            }
            $number = (int) $event->next_occurrence_number;
            DB::table('events')->where('id', $event->id)->update(['next_occurrence_number' => $number + 1]);

            return $number;
        });
    }

    /**
     * «Segui questo evento» (§15.3): una data nuova di una serie seguita entra
     * subito nell'agenda di chi la segue. Sta nell'observer e non
     * nell'azione che genera le ricorrenze perché vale anche per la data
     * aggiunta a mano dal gestore, che per chi segue è la stessa notizia.
     */
    public function created(EventOccurrence $occurrence): void
    {
        app(SaveOccurrenceForFollowers::class)($occurrence);
    }

    /**
     * Il gancio di §15.5: **la modifica dell'occorrenza riprogramma o annulla
     * gli invii collegati**. Sta nell'observer e non nei pannelli perché una
     * data si sposta da tre posti diversi — redazione, gestore, import — e in
     * tutti e tre chi l'ha in agenda deve essere avvisato allo stesso modo.
     *
     * ```
     * orario spostato   → aggiorna send_at (e avvisa chi ha salvato)
     * status cancelled  → annulla i promemoria E accoda l'annullamento
     * occorrenza passata → skipped
     * ```
     */
    public function updated(EventOccurrence $occurrence): void
    {
        $scheduler = app(NotificationScheduler::class);
        if ($occurrence->wasChanged(['capacity', 'capacity_left', 'booking_capacity'])) {
            $scheduler->announceAlmostFull($occurrence);
            /* Zero posti rimasti scritti a mano, o una capienza ridotta sotto
               le prenotazioni: la data è esaurita anche senza lo stato (D74). */
            if (! $occurrence->wasChanged('status')) {
                $scheduler->announceSoldOut($occurrence);
            }
        }
        if ($occurrence->wasChanged('venue_id') && ! $occurrence->wasChanged(['starts_at', 'status'])) {
            $scheduler->announceMove($occurrence, $this->previousStart($occurrence));
        }

        if ($occurrence->wasChanged('status') && $occurrence->getOriginal('status') === OccurrenceStatus::SoldOut) {
            app(AvailabilityAlerts::class)->announceIfAvailable($occurrence);
        }

        if ($occurrence->wasChanged('status')) {
            match ($occurrence->status) {
                OccurrenceStatus::Cancelled => $scheduler->announceCancellation($occurrence),
                OccurrenceStatus::SoldOut => $scheduler->announceSoldOut($occurrence),
                OccurrenceStatus::Postponed, OccurrenceStatus::Moved => $scheduler->announceMove(
                    $occurrence,
                    $this->previousStart($occurrence),
                ),
                default => null,
            };
        }

        if (! $occurrence->wasChanged('starts_at')) {
            return;
        }

        /*
         * Riprogrammare **non** è ricreare: le righe in attesa cambiano
         * orario, non si moltiplicano. È la differenza che lo scenario I di
         * §18 chiede di dimostrare, ed è anche la ragione per cui la
         * `dedupe_key` non contiene l'orario del promemoria.
         */
        $scheduler->reschedule($occurrence);
        $scheduler->announceMove($occurrence, $this->previousStart($occurrence));
    }

    public function deleted(EventOccurrence $occurrence): void
    {
        $this->forgetCalendar($occurrence);
    }

    public function saving(EventOccurrence $occurrence): void
    {
        if ($occurrence->exists && $occurrence->isDirty('starts_at') && $occurrence->getOriginal('starts_at') !== null) {
            $occurrence->previous_starts_at = $occurrence->getOriginal('starts_at');
        }
        // L'observer scatta su qualunque salvataggio, anche su un modello
        // incompleto: si legge l'attributo grezzo invece di darlo per buono.
        $startsAt = $occurrence->getAttribute('starts_at');

        if (! $startsAt instanceof DateTimeInterface) {
            return;
        }

        $event = $this->resolveEvent($occurrence);

        if (! $event instanceof Event) {
            return;
        }

        $city = $event->city;
        $category = $event->category;
        if ($occurrence->venue_id !== null && $occurrence->isDirty('venue_id')) {
            $occurrence->unsetRelation('venue');
            $venue = $occurrence->venue;
            if ($venue === null || (int) $venue->city_id !== (int) $event->city_id) {
                throw ValidationException::withMessages(['venue_id' => 'Scegli un locale della città dell’evento.']);
            }
        }

        if (! $city instanceof City || ! $category instanceof Category) {
            return;
        }

        $startsAtLocal = CarbonImmutable::instance($startsAt)->setTimezone($city->timezone);

        $occurrence->business_date = Carbon::instance($this->businessDate($startsAtLocal, $city, $category));
        $occurrence->effective_ends_at = Carbon::instance($this->effectiveEndsAt($occurrence, $startsAtLocal, $category, $occurrence->effectiveVenue()));
    }

    /**
     * Una data della serie che viene annullata, spostata o allungata smette di
     * seguire la regola e diventa un'**eccezione** (§7.8): è il flag che dice a
     * chi legge la serie che quella data non è più deducibile dalla RRULE, e che
     * `GenerateOccurrencesAction` non deve considerare rigenerabile.
     *
     * Le altre date della serie non vengono toccate: qui si scrive soltanto sul
     * modello che sta già per essere salvato.
     */
    public function updating(EventOccurrence $occurrence): void
    {
        if ($occurrence->recurrence_id === null || $occurrence->is_exception) {
            return;
        }

        foreach (self::SERIES_ATTRIBUTES as $attribute) {
            if ($occurrence->isDirty($attribute)) {
                $occurrence->is_exception = true;
                $this->excludeOriginalSlot($occurrence);

                return;
            }
        }
    }

    /**
     * Una data della serie spostata lascia libero il suo posto nella regola, e
     * `GenerateOccurrencesAction` — che inserisce le date mancanti, «Ripeti»
     * dal pannello o il comando mensile — lo avrebbe riempito di nuovo: la
     * serata del giovedì spostata al sabato ricompariva anche il giovedì. Il
     * posto originale entra quindi fra le `exdates` della serie (D20), scritto
     * nell'ora locale della città come le legge il generatore.
     */
    private function excludeOriginalSlot(EventOccurrence $occurrence): void
    {
        $original = $occurrence->getOriginal('starts_at');

        if (! $occurrence->isDirty('starts_at') || ! $original instanceof DateTimeInterface) {
            return;
        }

        $recurrence = $occurrence->recurrence;
        $timezone = $this->resolveEvent($occurrence)?->city?->timezone;

        if ($recurrence === null || ! is_string($timezone)) {
            return;
        }

        $slot = CarbonImmutable::instance($original)->setTimezone($timezone)->format('Y-m-d H:i:s');
        $exdates = is_array($recurrence->exdates) ? $recurrence->exdates : [];

        if (! in_array($slot, $exdates, true)) {
            $recurrence->exdates = [...$exdates, $slot];
            $recurrence->save();
        }
    }

    /**
     * Giornata evento: un concerto che comincia venerdì alle 23:30 e uno che
     * comincia sabato alle 2:00 appartengono entrambi a venerdì.
     */
    private function businessDate(CarbonImmutable $startsAtLocal, City $city, Category $category): CarbonImmutable
    {
        $secondsOfDay = $startsAtLocal->hour * 3600 + $startsAtLocal->minute * 60 + $startsAtLocal->second;

        if ($category->is_nightlife && $secondsOfDay < $this->secondsOfDay($city->night_cutoff_time)) {
            return $startsAtLocal->subDay()->startOfDay();
        }

        return $startsAtLocal->startOfDay();
    }

    /**
     * Restituisce sempre un istante in UTC: il cast `datetime` di Eloquent
     * scrive il valore con il fuso che l'oggetto porta con sé, non con quello
     * dell'applicazione. Passargli un orario locale significherebbe salvare
     * un'ora sbagliata di uno o due fusi.
     */
    private function effectiveEndsAt(
        EventOccurrence $occurrence,
        CarbonImmutable $startsAtLocal,
        Category $category,
        ?Venue $venue,
    ): CarbonImmutable {
        $endsAt = $occurrence->ends_at;

        if ($endsAt !== null) {
            return CarbonImmutable::instance($endsAt)->utc();
        }

        if ($occurrence->is_all_day) {
            return $this->closingTime($startsAtLocal, $venue)->utc();
        }

        $duration = $category->default_duration_minutes;

        if ($duration !== null && $duration > 0) {
            return $startsAtLocal->addMinutes($duration)->utc();
        }

        return $startsAtLocal->endOfDay()->utc();
    }

    /**
     * Orario di chiusura del locale nel giorno dell'occorrenza. Senza locale o
     * senza orari dichiarati vale la fine della giornata locale.
     */
    private function closingTime(CarbonImmutable $startsAtLocal, ?Venue $venue): CarbonImmutable
    {
        $openingHours = $venue?->opening_hours;

        if (! is_array($openingHours)) {
            return $startsAtLocal->endOfDay();
        }

        $ranges = $openingHours[self::WEEKDAY_KEYS[$startsAtLocal->dayOfWeekIso - 1]] ?? null;

        if (! is_array($ranges)) {
            return $startsAtLocal->endOfDay();
        }

        $closing = null;

        foreach ($ranges as $range) {
            if (! is_array($range) || ! is_string($range['open'] ?? null) || ! is_string($range['close'] ?? null)) {
                continue;
            }

            $open = $this->secondsOfDay($range['open']);
            $close = $this->secondsOfDay($range['close']);
            $candidate = $startsAtLocal->startOfDay()->addSeconds($close <= $open ? $close + 86400 : $close);

            if ($closing === null || $candidate->greaterThan($closing)) {
                $closing = $candidate;
            }
        }

        return $closing ?? $startsAtLocal->endOfDay();
    }

    private function secondsOfDay(string $time): int
    {
        $parts = array_map(intval(...), explode(':', $time));

        return $parts[0] * 3600 + ($parts[1] ?? 0) * 60 + ($parts[2] ?? 0);
    }

    /**
     * Preferisce la relazione già caricata — è così che
     * `GenerateOccurrencesAction` evita una query per ogni data generata —
     * e altrimenti la carica, evento cestinato compreso.
     */
    private function resolveEvent(EventOccurrence $occurrence): ?Event
    {
        if ($occurrence->relationLoaded('event')) {
            $event = $occurrence->getRelation('event');

            if ($event instanceof Event && $event->relationLoaded('city') && $event->relationLoaded('category')) {
                return $event;
            }
        }

        return Event::withTrashed()
            ->with(['city', 'category', 'venue'])
            ->find($occurrence->getAttribute('event_id'));
    }

    /**
     * Dove si trovava la data prima di essere spostata: serve al messaggio,
     * che dice «era giovedì alle 21, ora è venerdì alle 22» invece di
     * limitarsi al nuovo orario. `null` quando l'orario non è cambiato.
     */
    private function previousStart(EventOccurrence $occurrence): ?DateTimeInterface
    {
        $previous = $occurrence->getOriginal('starts_at');

        if ($previous instanceof DateTimeInterface) {
            return $previous;
        }

        return is_string($previous) && $previous !== '' ? CarbonImmutable::parse($previous) : null;
    }

    /**
     * L'evento si prende da `resolveEvent()`, che preferisce la relazione già
     * caricata: una serie generata a blocchi non deve pagare una query in più
     * per ogni data solo per sapere di quale città sia il calendario.
     */
    private function forgetCalendar(EventOccurrence $occurrence): ?Event
    {
        $event = $this->resolveEvent($occurrence);

        if ($event instanceof Event) {
            ContentVersion::bump((int) $event->city_id);
        }

        return $event;
    }
}
