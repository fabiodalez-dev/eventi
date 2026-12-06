<?php

declare(strict_types=1);

namespace App\Support\Notifications;

use App\Models\Organizer;
use App\Models\User;

/**
 * Chi vede l'interruttore «Date esaurite degli eventi che gestisco»
 * (`managed_sold_out`, D74): chi ha accettato l'accesso ad almeno un locale,
 * oppure è referente o membro di un'organizzazione attiva. Sono le stesse
 * persone che ricevono l'avviso (`NotificationScheduler::announceSoldOut`).
 *
 * Una regola sola per la pagina delle preferenze del sito e per l'API
 * (`managed_sold_out_available` di `GET /v1/me/notification-preferences`),
 * così l'app mostra l'interruttore alle stesse persone.
 */
final class ManagedSoldOutPreference
{
    public static function available(User $user): bool
    {
        return VenueReportPreference::available($user)
            || Organizer::query()->where('is_active', true)->where(fn ($query) => $query
                ->where('owner_id', $user->getKey())->orWhereHas('users', fn ($users) => $users->whereKey($user->getKey())))->exists();
    }
}
