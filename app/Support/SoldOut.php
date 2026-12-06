<?php

declare(strict_types=1);

namespace App\Support;

use App\Enums\OccurrenceStatus;
use App\Enums\TicketTierStatus;
use App\Models\EventOccurrence;

/**
 * Se una data è esaurita, per qualunque strada ci sia arrivata (D74).
 *
 * Le strade sono tre, e prima di D74 ognuna aveva il suo lettore:
 *
 * - **a mano**: il gestore o la redazione segnano la data come esaurita
 *   (`OccurrenceStatus::SoldOut`), dal pannello o dall'app;
 * - **dai posti**: le prenotazioni riempiono `booking_capacity`, oppure il
 *   locale scrive zero posti rimasti in `capacity_left` (`Capacity`);
 * - **dal listino**: tutte le fasce di prezzo della data, o dell'evento se la
 *   data non ne ha di sue, sono esaurite.
 *
 * La usano l'avviso a chi gestisce, quello a chi ha salvato la data, e il
 * campo `sold_out` delle date nell'API e nella card del sito: chi guarda e
 * chi viene avvisato devono dare la stessa risposta.
 */
final class SoldOut
{
    public const MANUAL = 'manual';

    public const CAPACITY = 'capacity';

    public const TIERS = 'tiers';

    public static function is(EventOccurrence $date): bool
    {
        return self::cause($date) !== null;
    }

    /**
     * La stessa risposta per le liste — card del sito e campo `sold_out`
     * dell'API — senza interrogare il listino data per data: le fasce
     * contano solo se sono già caricate (la scheda dell'evento le carica).
     * `$capacity` è quella che chi chiama ha già calcolato, per non
     * ricontare le prenotazioni.
     */
    public static function shown(EventOccurrence $date, ?Capacity $capacity): bool
    {
        if ($date->status === OccurrenceStatus::SoldOut) {
            return true;
        }
        if ($date->status !== OccurrenceStatus::Scheduled && $date->status !== OccurrenceStatus::Moved) {
            return false;
        }
        if ($capacity?->isSoldOut() === true) {
            return true;
        }
        $event = $date->relationLoaded('event') ? $date->event : null;
        if ($event === null || ! $date->relationLoaded('ticketTiers') || ! $event->relationLoaded('ticketTiers')) {
            return false;
        }
        $tiers = TicketTiers::for($event, $date);

        return $tiers->isNotEmpty() && $tiers->every(static fn ($tier): bool => $tier->status === TicketTierStatus::SoldOut);
    }

    /**
     * Lo stato della data come lo scrivono le date dei pannelli: «Esaurito»
     * anche quando a esaurirla sono i posti e non lo stato, così chi arriva
     * dall'avviso (D74) trova la data che gli è stata segnalata.
     */
    public static function panelLabel(EventOccurrence $date): string
    {
        return $date->status !== OccurrenceStatus::SoldOut && self::shown($date, Capacity::for($date))
            ? OccurrenceStatus::SoldOut->label()
            : $date->status->label();
    }

    /**
     * Perché la data è esaurita (`manual`, `capacity`, `tiers`), o `null` se
     * non lo è. Una data annullata o rinviata non è «esaurita»: è
     * un'altra notizia, con il suo avviso.
     */
    public static function cause(EventOccurrence $date): ?string
    {
        if ($date->status === OccurrenceStatus::SoldOut) {
            return self::MANUAL;
        }
        if ($date->status !== OccurrenceStatus::Scheduled && $date->status !== OccurrenceStatus::Moved) {
            return null;
        }
        if (Capacity::for($date)?->isSoldOut() === true) {
            return self::CAPACITY;
        }
        $event = $date->event;
        if ($event === null) {
            return null;
        }
        $tiers = TicketTiers::for($event, $date);

        return $tiers->isNotEmpty() && $tiers->every(static fn ($tier): bool => $tier->status === TicketTierStatus::SoldOut)
            ? self::TIERS
            : null;
    }
}
