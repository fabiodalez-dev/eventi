<?php

declare(strict_types=1);

namespace App\Filament\Shared;

use App\Enums\NotificationType;
use App\Models\Organizer;
use App\Models\User;
use App\Models\Venue;
use Filament\Actions\Action;
use Filament\Facades\Filament;
use Filament\Notifications\Livewire\DatabaseNotifications;
use Filament\Notifications\Notification;
use Filament\Support\Components\Attributes\Unexposed;
use Illuminate\Database\Eloquent\Relations\MorphMany;
use Illuminate\Notifications\DatabaseNotification;
use Livewire\Attributes\Locked;

/**
 * La campanella dei pannelli `/gestione` e `/organizza` (D74).
 *
 * Mostra gli stessi avvisi dell'area «Notifiche» del soggetto nell'app
 * (`GET S/notifications`, `ManagementNoticeController`): le righe
 * dell'archivio dell'account con un tipo che porta dentro la gestione
 * (`NotificationType::opensManagement`) e con `management` di **questo**
 * locale o di **questa** organizzazione. Una riga sola per avviso, letta da
 * tre posti: segnarla come letta qui la segna anche nell'app, e viceversa.
 *
 * La campanella di Filament legge solo le righe scritte nella sua forma
 * (`data.format = filament`); queste sono nella forma dell'archivio
 * (`NotificationMessage`), e `getNotification()` le traduce al volo.
 *
 * Il soggetto si fissa al montaggio, durante la pagina del pannello, quando
 * Filament conosce il tenant: le richieste successive di Livewire non lo
 * conoscono più. Si ricontrolla l'accesso a ogni lettura, con la barriera
 * del pannello (`canAccessTenant`).
 */
final class ManagementBell extends DatabaseNotifications
{
    /*
     * Nessun aggiornamento periodico, come la campanella della redazione: una
     * richiesta ogni trenta secondi per ogni scheda aperta costerebbe più di
     * quanto serve sull'hosting condiviso. La campanella si aggiorna a ogni
     * pagina.
     */
    public static ?string $pollingInterval = null;

    #[Locked]
    public ?string $subjectType = null;

    #[Locked]
    public ?int $subjectId = null;

    public function mount(): void
    {
        $tenant = Filament::getTenant();
        if ($tenant instanceof Venue || $tenant instanceof Organizer) {
            $this->subjectType = $tenant instanceof Venue ? 'venue' : 'organizer';
            $this->subjectId = (int) $tenant->getKey();
        }
    }

    /** @return MorphMany<DatabaseNotification, User> */
    #[Unexposed]
    public function getNotificationsQuery(): MorphMany
    {
        $user = $this->getUser();
        if (! $user instanceof User) {
            abort(401);
        }
        $subject = match ($this->subjectType) {
            'venue' => Venue::query()->find($this->subjectId),
            'organizer' => Organizer::query()->find($this->subjectId),
            default => null,
        };

        $query = $user->notifications()->whereIn('type', self::types());
        if ($subject === null || ! $user->canAccessTenant($subject)) {
            return $query->whereRaw('1 = 0');
        }

        return $query
            ->where('data->management->subject_type', $this->subjectType)
            ->where('data->management->subject_id', $this->subjectId);
    }

    #[Unexposed]
    public function getNotification(DatabaseNotification $notification): Notification
    {
        $data = $notification->data;
        $body = is_string($data['body'] ?? null) && $data['body'] !== '' ? $data['body'] : null;
        $url = is_string($data['url'] ?? null) && $data['url'] !== '' ? $data['url'] : null;
        $type = NotificationType::tryFrom((string) $notification->getAttribute('type'));

        return Notification::make((string) $notification->getKey())
            ->title(is_string($data['title'] ?? null) ? $data['title'] : ($type?->label() ?? ''))
            ->body($body)
            ->icon($type === NotificationType::ManagedDateSoldOut ? 'heroicon-o-ticket' : 'heroicon-o-bell')
            ->iconColor($type === NotificationType::ManagedDateSoldOut ? 'success' : 'gray')
            ->actions($url === null ? [] : [
                Action::make('open')->label(__('notifications.panel_bell.open'))->url($url)->markAsRead(),
            ])
            ->date($this->formatNotificationDate($notification->getAttributeValue('created_at')));
    }

    /** @return list<string> */
    private static function types(): array
    {
        return array_values(array_map(
            static fn (NotificationType $type): string => $type->value,
            array_filter(NotificationType::cases(), static fn (NotificationType $type): bool => $type->opensManagement()),
        ));
    }
}
