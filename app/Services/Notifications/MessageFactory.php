<?php

declare(strict_types=1);

namespace App\Services\Notifications;

use App\DTOs\NotificationMessage;
use App\Enums\EventCommentStatus;
use App\Enums\EventStatus;
use App\Enums\FollowableType;
use App\Enums\NotificationSkipReason;
use App\Enums\NotificationType;
use App\Enums\OccurrenceStatus;
use App\Filament\Organizer\Resources\Events\EventResource;
use App\Models\City;
use App\Models\Event;
use App\Models\EventComment;
use App\Models\EventOccurrence;
use App\Models\Organizer;
use App\Models\SavedEvent;
use App\Models\SavedSearch;
use App\Models\ScheduledNotification;
use App\Models\User;
use App\Models\Venue;
use App\Models\VenueNotice;
use App\Queries\EventOccurrenceQuery;
use App\Services\Management\ManagementNoticeTarget;
use App\Settings\NewsletterSettings;
use App\Support\Capacity;
use App\Support\CurrentCity;
use App\Support\DateFormatter;
use App\Support\EventUrl;
use App\Support\PublicName;
use App\Support\SoldOut;
use Carbon\CarbonImmutable;
use Filament\Facades\Filament;
use Illuminate\Support\Str;

/**
 * Da una riga di `scheduled_notifications` al testo da mandare — oppure al
 * motivo per cui non c'è più niente da mandare.
 *
 * È il punto in cui si decide se un invio previsto ha ancora senso, e la
 * risposta arriva **dal motore temporale**: "passata", "stasera", "questo
 * weekend" hanno una definizione sola in tutto il prodotto (§8.1, §3 delle
 * convenzioni). Qui non si confronta mai una data con `now()` per stabilire
 * una finestra: si chiede a `EventOccurrenceQuery`.
 *
 * L'unico confronto diretto con l'istante corrente riguarda l'inizio di una
 * data già in mano — un promemoria per qualcosa che è già cominciato non è più
 * un promemoria — ed è la stessa domanda che §15.5 formula come «occorrenza
 * passata → skipped».
 */
final readonly class MessageFactory
{
    public function __construct(private CurrentCity $currentCity) {}

    public function build(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $type = $notification->type();

        if ($type === null) {
            return NotificationSkipReason::MissingSubject;
        }

        return match ($type) {
            NotificationType::EventReminder => $this->reminder($notification, $user),
            NotificationType::EventCancelled => $this->cancelled($notification),
            NotificationType::EventMoved => $this->moved($notification),
            NotificationType::EventAlmostFull => $this->almostFull($notification, $user),
            NotificationType::EventSoldOut => $this->soldOut($notification),
            NotificationType::ManagedDateSoldOut => $this->managedSoldOut($notification, $user),
            NotificationType::VenueNewEvent => $this->venueNewEvent($notification, $user),
            NotificationType::VenueDigest => $this->venueDigest($notification, $user),
            NotificationType::DailyDigest => $this->dailyDigest($user),
            NotificationType::TonightNearby => $this->tonightNearby($user),
            NotificationType::WeekendNewsletter => $this->weekend($user),
            NotificationType::EventPublished => $this->eventPublished($notification),
            NotificationType::EventRejected => $this->eventRejected($notification),
            NotificationType::VenueInactive => $this->venueInactive($notification),
            NotificationType::VenueNotice => $this->venueNotice($notification, $user),
            NotificationType::SavedSearchMatch => $this->savedSearch($notification, $user),
            NotificationType::SavedWeekly => $this->savedWeekly($user),
            NotificationType::TicketsAvailable => $this->ticketsAvailable($notification, $user),
            NotificationType::BookingsOpen => $this->bookingsOpen($notification, $user),
            NotificationType::NextEdition => $this->nextEdition($notification, $user),

            /* Il rapporto mensile al locale non passa da qui: lo compone il comando che lo spedisce, che ha già i numeri del mese. In coda non ci finisce mai, e se ci finisse non ci sarebbe niente da ricostruire. */
            NotificationType::VenueMonthlyReport => NotificationSkipReason::OutOfBand,

            /* Lo stesso per gli avvisi che erano solo email (Q3): li manda la classe dell'email, nell'archivio e in push, mai dalla coda. */
            NotificationType::SponsorshipOrderDecided,
            NotificationType::SponsorshipWeeklyReport,
            NotificationType::VenueApplicationApproved,
            NotificationType::VenueApplicationRejected,
            NotificationType::VenueAccessGranted,
            NotificationType::OrganizerAccessGranted,
            NotificationType::VenueModerated => NotificationSkipReason::OutOfBand,

            NotificationType::CommentReply,
            NotificationType::CommentReaction,
            NotificationType::CommentModerated,
            NotificationType::EventNewComment => $this->comment($notification),
        };
    }

    private function comment(ScheduledNotification $notification): NotificationMessage|NotificationSkipReason
    {
        $comment = $notification->notifiable;
        $type = $notification->type();
        if (! $comment instanceof EventComment || $comment->event === null || $type === null
            || ! Event::query()->readable()->whereKey($comment->event_id)->exists()) {
            return NotificationSkipReason::MissingSubject;
        }
        if ($type === NotificationType::CommentModerated) {
            if ($comment->status !== EventCommentStatus::Hidden || $comment->user_id !== $notification->user_id) {
                return NotificationSkipReason::MissingSubject;
            }
        } elseif (! $comment->isPubliclyVisible()) {
            return NotificationSkipReason::MissingSubject;
        }
        $actor = User::query()->find((int) $notification->context('actor_id', 0));
        if ($type !== NotificationType::CommentModerated && $actor === null) {
            return NotificationSkipReason::MissingSubject;
        }
        if ($type === NotificationType::CommentReaction && ! $comment->reactions()->where('user_id', $actor->id)->exists()) {
            return NotificationSkipReason::MissingSubject;
        }
        $key = match ($type) {
            NotificationType::CommentReply => 'reply',
            NotificationType::CommentReaction => 'reaction',
            NotificationType::CommentModerated => 'moderated',
            default => 'new',
        };
        // Il nome proprio, come sotto il commento: il cognome non esce dall'account.
        $title = __('comments.notifications.'.$key, ['name' => $actor === null ? '' : PublicName::first($actor)]);

        return new NotificationMessage(
            type: $type, subject: $title, heading: $title,
            lines: [$type === NotificationType::CommentModerated ? __('comments.hidden_notice') : Str::limit($comment->body, 140)],
            actionLabel: __('comments.title'), url: $comment->permalink(), eventId: $comment->event_id, commentId: $comment->id,
        );
    }

    // -------------------------------------------------------------- salvataggi

    private function reminder(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $occurrence = $this->occurrence($notification);

        if (! $occurrence instanceof EventOccurrence) {
            return NotificationSkipReason::MissingSubject;
        }

        if ($occurrence->status === OccurrenceStatus::Cancelled) {
            return NotificationSkipReason::OccurrenceCancelled;
        }

        if ($this->hasStarted($occurrence)) {
            return NotificationSkipReason::OccurrencePast;
        }

        /*
         * Chi ha tolto la data dall'agenda non deve ricevere il promemoria,
         * nemmeno se una riga è sopravvissuta a un'esecuzione interrotta a
         * metà. Il controllo costa una lettura ed evita l'unica figuraccia
         * che questo motore può fare verso chi si è già disiscritto da solo.
         */
        $stillSaved = SavedEvent::query()
            ->where('user_id', $user->getKey())
            ->where('occurrence_id', $occurrence->getKey())
            ->exists();

        if (! $stillSaved) {
            return NotificationSkipReason::NotSaved;
        }

        $hours = (int) $notification->context('hours', 0);
        $dates = $this->dates($user);
        $event = $occurrence->event;

        return new NotificationMessage(
            type: NotificationType::EventReminder,
            subject: __('notifications.reminder.subject', [
                'when' => $this->reminderWhen($hours),
                'title' => $event->title,
            ]),
            heading: $event->title,
            lines: [
                __('notifications.reminder.line', [
                    'when' => $dates->dayAndTime($occurrence->business_date, $occurrence->starts_at),
                ]),
                $this->where($occurrence),
                __('notifications.reminder.why'),
            ],
            actionLabel: __('notifications.actions.open_event'),
            url: $this->eventUrl($event),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    private function cancelled(ScheduledNotification $notification): NotificationMessage|NotificationSkipReason
    {
        $occurrence = $this->occurrence($notification, allowCancelled: true);

        if (! $occurrence instanceof EventOccurrence) {
            return NotificationSkipReason::MissingSubject;
        }

        $event = $occurrence->event;
        $dates = $this->dates();

        return new NotificationMessage(
            type: NotificationType::EventCancelled,
            subject: __('notifications.cancelled.subject', ['title' => $event->title]),
            heading: __('notifications.cancelled.heading', ['title' => $event->title]),
            lines: array_values(array_filter([
                __('notifications.cancelled.line', [
                    'when' => $dates->dayAndTime($occurrence->business_date, $occurrence->starts_at),
                ]),
                is_string($occurrence->status_note) && $occurrence->status_note !== ''
                    ? __('notifications.cancelled.note', ['note' => $occurrence->status_note])
                    : null,
                __('notifications.cancelled.why'),
            ])),
            actionLabel: __('notifications.actions.open_event'),
            url: $this->eventUrl($event),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    private function moved(ScheduledNotification $notification): NotificationMessage|NotificationSkipReason
    {
        $occurrence = $this->occurrence($notification);

        if (! $occurrence instanceof EventOccurrence) {
            return NotificationSkipReason::MissingSubject;
        }

        if ($occurrence->status === OccurrenceStatus::Cancelled) {
            return NotificationSkipReason::OccurrenceCancelled;
        }

        if ($this->hasStarted($occurrence)) {
            return NotificationSkipReason::OccurrencePast;
        }

        $event = $occurrence->event;
        $dates = $this->dates();
        $previous = $notification->context('previous_starts_at');

        return new NotificationMessage(
            type: NotificationType::EventMoved,
            subject: __('notifications.moved.subject', ['title' => $event->title]),
            heading: __('notifications.moved.heading', ['title' => $event->title]),
            lines: array_values(array_filter([
                is_string($previous)
                    ? __('notifications.moved.previous', [
                        'when' => $dates->dayAndTime(CarbonImmutable::parse($previous), CarbonImmutable::parse($previous)),
                    ])
                    : null,
                __('notifications.moved.line', [
                    'when' => $dates->dayAndTime($occurrence->business_date, $occurrence->starts_at),
                ]),
                __('notifications.moved.why'),
            ])),
            actionLabel: __('notifications.actions.open_event'),
            url: $this->eventUrl($event),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    private function almostFull(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $date = $this->occurrence($notification);
        if ($date === null || $this->hasStarted($date) || ! in_array($date->status, [OccurrenceStatus::Scheduled, OccurrenceStatus::Moved], true)) {
            return NotificationSkipReason::OccurrencePast;
        }
        if (! EventOccurrenceQuery::for($date->event->city)->forEvent($date->event)->upcoming()->get()->contains('id', $date->id)
            || ! $date->savedEvents()->where('user_id', $user->id)->exists()) {
            return NotificationSkipReason::NothingToSend;
        }
        $capacity = Capacity::for($date);
        if (! $capacity?->isAlmostFull()) {
            return NotificationSkipReason::NothingToSend;
        }

        return new NotificationMessage(
            type: NotificationType::EventAlmostFull,
            subject: __('decision.near_full_subject', ['title' => $date->event->title]),
            heading: __('decision.near_full_subject', ['title' => $date->event->title]),
            lines: [__('decision.near_full_line', ['count' => $capacity->left]), __('decision.near_full_why')],
            actionLabel: __('notifications.actions.open_event'),
            url: EventUrl::occurrence($date), occurrenceId: (int) $date->id, eventId: (int) $date->event_id,
        );
    }

    private function soldOut(ScheduledNotification $notification): NotificationMessage|NotificationSkipReason
    {
        $occurrence = $this->occurrence($notification);

        if (! $occurrence instanceof EventOccurrence) {
            return NotificationSkipReason::MissingSubject;
        }

        if ($this->hasStarted($occurrence)) {
            return NotificationSkipReason::OccurrencePast;
        }

        $event = $occurrence->event;
        $dates = $this->dates();

        return new NotificationMessage(
            type: NotificationType::EventSoldOut,
            subject: __('notifications.sold_out.subject', ['title' => $event->title]),
            heading: __('notifications.sold_out.heading', ['title' => $event->title]),
            lines: [
                __('notifications.sold_out.line', [
                    'when' => $dates->dayAndTime($occurrence->business_date, $occurrence->starts_at),
                ]),
                __('notifications.sold_out.why'),
            ],
            actionLabel: __('notifications.actions.open_event'),
            url: $this->eventUrl($event),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    /**
     * La data esaurita a chi gestisce l'evento (D74). Il collegamento porta
     * alla scheda dell'evento nel pannello da cui la persona lo gestisce —
     * il locale o l'organizzazione, decisi da `ManagementNoticeTarget` con la
     * stessa barriera del pannello — dove stanno le date. Chi nel frattempo
     * ha perso l'accesso non riceve niente: l'avviso parla del suo lavoro,
     * e non lo è più.
     *
     * Non si ricontrolla che la data sia **ancora** esaurita: l'avviso
     * racconta un fatto avvenuto, e la chiave di deduplica non ne farebbe
     * partire un secondo se la data si esaurisse di nuovo cinque minuti dopo.
     */
    private function managedSoldOut(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $occurrence = $this->occurrence($notification);
        if (! $occurrence instanceof EventOccurrence) {
            return NotificationSkipReason::MissingSubject;
        }
        if ($occurrence->status === OccurrenceStatus::Cancelled) {
            return NotificationSkipReason::OccurrenceCancelled;
        }
        if ($this->hasStarted($occurrence)) {
            return NotificationSkipReason::OccurrencePast;
        }
        $event = $occurrence->event;
        $target = app(ManagementNoticeTarget::class)->for($user, NotificationType::ManagedDateSoldOut, (int) $event->getKey());
        $subject = match ($target['subject_type'] ?? null) {
            'venue' => Venue::query()->find($target['subject_id']),
            'organizer' => Organizer::query()->find($target['subject_id']),
            default => null,
        };
        if ($subject === null) {
            return NotificationSkipReason::NothingToSend;
        }
        $cause = (string) $notification->context('cause', SoldOut::MANUAL);
        if (! in_array($cause, [SoldOut::MANUAL, SoldOut::CAPACITY, SoldOut::TIERS], true)) {
            $cause = SoldOut::MANUAL;
        }
        $dates = $this->dates($user);

        return new NotificationMessage(
            type: NotificationType::ManagedDateSoldOut,
            subject: __('notifications.managed_sold_out.subject', ['title' => $event->title]),
            heading: __('notifications.managed_sold_out.heading', ['title' => $event->title]),
            lines: array_values(array_filter([
                __('notifications.managed_sold_out.line', ['when' => $dates->dayAndTime($occurrence->business_date, $occurrence->starts_at)]),
                __('notifications.managed_sold_out.cause.'.$cause),
                $this->where($occurrence),
                __('notifications.managed_sold_out.why'),
            ], static fn (string $line): bool => $line !== '')),
            actionLabel: __('notifications.actions.open_dates'),
            url: $subject instanceof Venue
                /* Per nome di rotta e non con la risorsa del pannello: i servizi non dipendono da Filament (deptrac). */
                ? route('filament.venue.resources.eventi.view', ['tenant' => $subject, 'record' => $event])
                : EventResource::getUrl('view', ['record' => $event], panel: 'organizer', tenant: $subject),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    // ---------------------------------------------------------------- riepiloghi

    /**
     * «Nuovi eventi da chi segui», settimanale e **mai** per singolo evento
     * (§15.4). La finestra è quella del motore — da oggi in avanti — e la
     * novità si misura sull'ultima settimana, che è l'intervallo fra un
     * riepilogo e il precedente.
     */
    private function venueDigest(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $city = $this->city();

        if (! $city instanceof City) {
            return NotificationSkipReason::NothingToSend;
        }

        $since = $notification->context('since');
        $window = is_string($since)
            ? CarbonImmutable::parse($since)
            : CarbonImmutable::now()->subDays(config()->integer('notifications.digests.venue.window_days'));

        $query = EventOccurrenceQuery::for($city)
            ->excludingDemo()
            ->followedBy($user, notifyingOnly: true)
            ->upcoming()
            ->updatedSince($window);

        $items = $this->items($query, config()->integer('notifications.digests.venue.max_items'), $user);

        if ($items === []) {
            return NotificationSkipReason::NothingToSend;
        }

        return new NotificationMessage(
            type: NotificationType::VenueDigest,
            subject: __('notifications.venue_digest.subject'),
            heading: __('notifications.venue_digest.heading'),
            lines: [__('notifications.venue_digest.line', ['count' => count($items)])],
            actionLabel: __('notifications.actions.open_feed'),
            url: route('account.feed'),
            items: $items,
        );
    }

    /**
     * «Stasera nei tuoi generi» (§15.4). "Stasera" lo definisce il motore e
     * nessun altro: è la stessa finestra della homepage (§8.4).
     *
     * Il riepilogo è personale: togliere tutti gli interessi non deve
     * allargare di nascosto l'iscrizione a tutta la città.
     */
    private function dailyDigest(User $user): NotificationMessage|NotificationSkipReason
    {
        $city = $this->city();

        if (! $city instanceof City) {
            return NotificationSkipReason::NothingToSend;
        }

        $query = EventOccurrenceQuery::for($city)->excludingDemo()->tonight()->followedBy($user, notifyingOnly: true);

        $items = $this->items($query, config()->integer('notifications.digests.daily.max_items'), $user);

        if ($items === []) {
            return NotificationSkipReason::NothingToSend;
        }

        return new NotificationMessage(
            type: NotificationType::DailyDigest,
            subject: __('notifications.daily_digest.subject'),
            heading: __('notifications.daily_digest.heading'),
            lines: [__('notifications.daily_digest.line', ['count' => count($items)])],
            actionLabel: __('notifications.actions.open_tonight'),
            url: route('events.today'),
            items: $items,
        );
    }

    /**
     * La spinta della sera: poche date che cominciano stasera, vicine a dove
     * la persona si trova di solito.
     *
     * «Vicino» qui ha un significato preciso e dichiarato: il raggio parte
     * dalle coordinate che la persona ha acconsentito a salvare,
     * tenute in chiaro accanto a quelle cifrate. Chi non le ha (o le ha lasciate
     * scadere) riceve comunque la serata della sua città: meglio una proposta
     * cittadina che nessuna proposta.
     *
     * Sotto il numero minimo di date non parte niente. Un messaggio che
     * interrompe per dire «c'è una cosa» non vale l'interruzione.
     */
    private function tonightNearby(User $user): NotificationMessage|NotificationSkipReason
    {
        $city = $user->city ?? $this->city();

        if (! $city instanceof City) {
            return NotificationSkipReason::NothingToSend;
        }

        $max = config()->integer('notifications.digests.tonight.max_items');
        $min = config()->integer('notifications.digests.tonight.min_items');
        $position = $this->coarsePosition($user);
        $items = [];

        if ($position !== null) {
            $items = $this->items(EventOccurrenceQuery::for($city)->excludingDemo()->tonight()
                ->near($position['lat'], $position['lng'], config()->float('notifications.digests.tonight.radius_km')),
                $max, $user);
        }

        /* Il raggio non toglie il vincolo della città: chi ha salvato la posizione lontano dalla propria città di riferimento — in viaggio, o abitando fra due città — non troverebbe mai niente dentro il raggio, e smetterebbe di ricevere la proposta senza che nessuno se ne accorga.
           La ricaduta sulla città scatta solo quando il raggio non trova proprio nulla, che è il segno che la posizione non serve a questa città. Una data sola dentro il raggio è un'altra cosa: è una sera tranquilla vicino a casa, e sotto il minimo non parte niente come è sempre stato. */
        $vicino = $items !== [];

        if (! $vicino) {
            $items = $this->items(EventOccurrenceQuery::for($city)->excludingDemo()->tonight(), $max, $user);
        }

        if (count($items) < $min) {
            return NotificationSkipReason::NothingToSend;
        }

        return new NotificationMessage(
            type: NotificationType::TonightNearby,
            subject: __('notifications.tonight_nearby.subject'),
            heading: __('notifications.tonight_nearby.heading'),
            lines: [__($vicino ? 'notifications.tonight_nearby.line_near' : 'notifications.tonight_nearby.line_city',
                ['count' => count($items), 'city' => $city->name])],
            actionLabel: __('notifications.actions.open_tonight'),
            url: route('events.today'),
            items: $items,
        );
    }

    /**
     * Le coordinate approssimate di chi riceve, se esistono e non sono scadute.
     *
     * @return array{lat: float, lng: float}|null
     */
    private function coarsePosition(User $user): ?array
    {
        if ($user->location_lat === null || $user->location_lng === null) {
            return null;
        }

        if ($user->location_expires_at !== null && $user->location_expires_at->isPast()) {
            return null;
        }

        return ['lat' => (float) $user->location_lat, 'lng' => (float) $user->location_lng];
    }

    private function weekend(User $user): NotificationMessage|NotificationSkipReason
    {
        $city = $this->city();

        if (! $city instanceof City) {
            return NotificationSkipReason::NothingToSend;
        }

        $items = $this->items(
            EventOccurrenceQuery::for($city)->excludingDemo()->weekend()->newsletterFor($user),
            app(NewsletterSettings::class)->max_items,
            $user,
        );

        if ($items === []) {
            return NotificationSkipReason::NothingToSend;
        }

        return new NotificationMessage(
            type: NotificationType::WeekendNewsletter,
            subject: __('notifications.weekend.subject'),
            heading: __('notifications.weekend.heading'),
            lines: [__('notifications.weekend.line', ['count' => count($items)])],
            actionLabel: __('notifications.actions.open_weekend'),
            url: route('events.weekend'),
            items: $items,
        );
    }

    // ------------------------------------------------------------- ai gestori

    private function venueNewEvent(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $event = $this->event($notification);
        if ($event === null || $event->status !== EventStatus::Published || $event->venue === null
            || (int) $event->venue_id !== (int) $notification->context('venue_id')) {
            return NotificationSkipReason::MissingSubject;
        }
        if (! $user->follows()->ofType(FollowableType::Venue)->notifying()->where('followable_id', $event->venue_id)->exists()) {
            return NotificationSkipReason::PreferenceOff;
        }
        $occurrence = EventOccurrenceQuery::for($event->city)->forEvent($event)->upcoming()->get()->first();
        if ($occurrence === null) {
            return NotificationSkipReason::NothingToSend;
        }

        return new NotificationMessage(
            type: NotificationType::VenueNewEvent,
            subject: __('notifications.venue_new_event.subject', ['venue' => $event->venue->name]),
            heading: $event->title,
            lines: [__('notifications.venue_new_event.line', ['venue' => $event->venue->name, 'title' => $event->title])],
            actionLabel: __('notifications.actions.open_event'),
            url: EventUrl::occurrence($occurrence),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    private function eventPublished(ScheduledNotification $notification): NotificationMessage|NotificationSkipReason
    {
        $event = $this->event($notification);

        if (! $event instanceof Event) {
            return NotificationSkipReason::MissingSubject;
        }

        return new NotificationMessage(
            type: NotificationType::EventPublished,
            subject: __('notifications.event_published.subject', ['title' => $event->title]),
            heading: __('notifications.event_published.heading', ['title' => $event->title]),
            lines: [__('notifications.event_published.line')],
            actionLabel: __('notifications.actions.open_event'),
            url: $this->eventUrl($event),
            eventId: (int) $event->getKey(),
        );
    }

    private function eventRejected(ScheduledNotification $notification): NotificationMessage|NotificationSkipReason
    {
        $event = $this->event($notification);

        if (! $event instanceof Event) {
            return NotificationSkipReason::MissingSubject;
        }

        return new NotificationMessage(
            type: NotificationType::EventRejected,
            subject: __('notifications.event_rejected.subject', ['title' => $event->title]),
            heading: __('notifications.event_rejected.heading', ['title' => $event->title]),
            lines: array_values(array_filter([
                is_string($event->rejection_reason) && $event->rejection_reason !== ''
                    ? __('notifications.event_rejected.reason', ['reason' => $event->rejection_reason])
                    : null,
                __('notifications.event_rejected.line'),
            ])),
            actionLabel: __('notifications.actions.open_panel'),
            url: $event->organizer !== null
                ? EventResource::getUrl('edit', ['record' => $event], panel: 'organizer', tenant: $event->organizer)
                : $this->panelUrl($event->venue),
            eventId: (int) $event->getKey(),
        );
    }

    private function venueInactive(ScheduledNotification $notification): NotificationMessage|NotificationSkipReason
    {
        $venue = $notification->notifiable;

        if (! $venue instanceof Venue) {
            return NotificationSkipReason::MissingSubject;
        }

        return new NotificationMessage(
            type: NotificationType::VenueInactive,
            subject: __('notifications.venue_inactive.subject', ['venue' => $venue->name]),
            heading: __('notifications.venue_inactive.heading', ['venue' => $venue->name]),
            lines: [
                __('notifications.venue_inactive.line', [
                    'days' => config()->integer('notifications.venue_inactivity_days'),
                ]),
            ],
            actionLabel: __('notifications.actions.open_panel'),
            url: $this->panelUrl($venue),
            venueId: (int) $venue->getKey(),
        );
    }

    private function venueNotice(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $notice = $notification->notifiable;
        if (! $notice instanceof VenueNotice || ! $notice->venue instanceof Venue) {
            return NotificationSkipReason::MissingSubject;
        }
        if (! $user->follows()->ofType(FollowableType::Venue)->notifying()->where('followable_id', $notice->venue_id)->exists()) {
            return NotificationSkipReason::PreferenceOff;
        }
        $lines = [$notice->body];
        if ($notice->until !== null) {
            $lines[] = __('notifications.venue_notice.until', ['date' => $this->dates($user)->day(CarbonImmutable::instance($notice->until))]);
        }

        return new NotificationMessage(
            type: NotificationType::VenueNotice,
            subject: __('notifications.venue_notice.subject', ['venue' => $notice->venue->name, 'kind' => $notice->kind->label()]),
            heading: __('notifications.venue_notice.heading', ['venue' => $notice->venue->name, 'kind' => $notice->kind->label()]),
            lines: $lines,
            actionLabel: __('notifications.actions.open_venue'),
            url: route('venues.show', $notice->venue),
        );
    }

    /**
     * Le date nuove di una ricerca salvata: si rileggono al momento dell'invio,
     * e quelle intanto annullate o già cominciate escono da sole.
     */
    private function savedSearch(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $search = $notification->notifiable;
        if (! $search instanceof SavedSearch || ! $search->city instanceof City || (int) $search->user_id !== (int) $user->getKey()) {
            return NotificationSkipReason::MissingSubject;
        }
        $ids = array_values(array_filter(array_map(intval(...), (array) $notification->context('occurrence_ids'))));
        if ($ids === []) {
            return NotificationSkipReason::NothingToSend;
        }
        $query = EventOccurrenceQuery::for($search->city)->excludingDemo()->upcoming()->forOccurrences($ids);
        $items = $this->items($query, config()->integer('notifications.digests.daily.max_items'), $user);
        if ($items === []) {
            return NotificationSkipReason::NothingToSend;
        }

        return new NotificationMessage(
            type: NotificationType::SavedSearchMatch,
            subject: __('notifications.saved_search.subject', ['name' => $search->name]),
            heading: $search->name,
            lines: [trans_choice('notifications.saved_search.line', count($items), ['count' => count($items)])],
            actionLabel: __('notifications.actions.open_search'),
            url: route('events.index', $search->queryString()),
            items: $items,
        );
    }

    /**
     * Le date salvate dei prossimi sette giorni, con lo stato quando non è
     * quello normale: chi apre il riepilogo deve vedere subito che una
     * serata è stata annullata o spostata.
     */
    private function savedWeekly(User $user): NotificationMessage|NotificationSkipReason
    {
        $now = CarbonImmutable::now();
        $dates = $this->dates($user);
        $occurrences = EventOccurrence::query()
            ->whereIn('id', SavedEvent::query()->where('user_id', $user->getKey())->select('occurrence_id'))
            ->where('starts_at', '>', $now)
            ->where('starts_at', '<', $now->addDays(config()->integer('notifications.digests.saved.window_days')))
            ->whereHas('event', fn ($event) => $event->where('status', EventStatus::Published))
            ->with(['event', 'event.venue', 'venue'])
            ->orderBy('starts_at')
            ->limit(config()->integer('notifications.digests.saved.max_items'))
            ->get();
        if ($occurrences->isEmpty()) {
            return NotificationSkipReason::NothingToSend;
        }
        $items = $occurrences->map(function (EventOccurrence $occurrence) use ($dates): array {
            $state = match ($occurrence->status) {
                OccurrenceStatus::Cancelled => ' · '.__('notifications.saved_weekly.cancelled'),
                OccurrenceStatus::Postponed, OccurrenceStatus::Moved => ' · '.__('notifications.saved_weekly.moved'),
                OccurrenceStatus::SoldOut => ' · '.__('notifications.saved_weekly.sold_out'),
                default => '',
            };

            return [
                'title' => (string) $occurrence->event?->title,
                'meta' => trim($dates->dayAndTime($occurrence->business_date, $occurrence->starts_at).' '.$this->where($occurrence)).$state,
                'url' => EventUrl::occurrence($occurrence),
            ];
        })->values()->all();

        return new NotificationMessage(
            type: NotificationType::SavedWeekly,
            subject: __('notifications.saved_weekly.subject'),
            heading: __('notifications.saved_weekly.heading'),
            lines: [trans_choice('notifications.saved_weekly.line', count($items), ['count' => count($items)])],
            actionLabel: __('notifications.actions.open_saved'),
            url: route('account.saved'),
            items: $items,
        );
    }

    /**
     * Una data esaurita è tornata disponibile: si rilegge al momento
     * dell'invio, e se nel frattempo è di nuovo esaurita o passata non parte.
     */
    private function ticketsAvailable(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $occurrence = $this->occurrence($notification);
        if ($occurrence === null || $this->hasStarted($occurrence)
            || $occurrence->status === OccurrenceStatus::Cancelled || $occurrence->status === OccurrenceStatus::SoldOut) {
            return NotificationSkipReason::MissingSubject;
        }
        $event = $occurrence->event;

        return new NotificationMessage(
            type: NotificationType::TicketsAvailable,
            subject: __('notifications.tickets_available.subject', ['title' => $event->title]),
            heading: $event->title,
            lines: [__('notifications.tickets_available.line', ['when' => $this->dates($user)->dayAndTime($occurrence->business_date, $occurrence->starts_at), 'where' => $this->where($occurrence)])],
            actionLabel: __('notifications.actions.open_event'),
            url: EventUrl::occurrence($occurrence),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    private function nextEdition(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $occurrence = $this->occurrence($notification);
        if ($occurrence === null || $this->hasStarted($occurrence) || $occurrence->status === OccurrenceStatus::Cancelled) {
            return NotificationSkipReason::MissingSubject;
        }
        $event = $occurrence->event;

        return new NotificationMessage(
            type: NotificationType::NextEdition,
            subject: __('notifications.next_edition.subject', ['title' => $event->title]),
            heading: $event->title,
            lines: [__('notifications.next_edition.line', ['when' => $this->dates($user)->dayAndTime($occurrence->business_date, $occurrence->starts_at), 'where' => $this->where($occurrence)])],
            actionLabel: __('notifications.actions.open_event'),
            url: EventUrl::occurrence($occurrence),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    private function bookingsOpen(ScheduledNotification $notification, User $user): NotificationMessage|NotificationSkipReason
    {
        $occurrence = $this->occurrence($notification);
        if ($occurrence === null || $this->hasStarted($occurrence) || $occurrence->status === OccurrenceStatus::Cancelled) {
            return NotificationSkipReason::MissingSubject;
        }
        $event = $occurrence->event;

        return new NotificationMessage(
            type: NotificationType::BookingsOpen,
            subject: __('notifications.bookings_open.subject', ['title' => $event->title]),
            heading: $event->title,
            lines: [__('notifications.bookings_open.line', ['when' => $this->dates($user)->dayAndTime($occurrence->business_date, $occurrence->starts_at), 'where' => $this->where($occurrence)])],
            actionLabel: __('notifications.actions.open_event'),
            url: EventUrl::occurrence($occurrence),
            occurrenceId: (int) $occurrence->getKey(),
            eventId: (int) $event->getKey(),
        );
    }

    // ---------------------------------------------------------------- interno

    /**
     * Le voci di un riepilogo, con il proprio collegamento profondo ciascuna:
     * §15.4 vuole che **ogni** notifica porti alla scheda, mai alla home.
     *
     * @return list<array{title: string, meta: string, url: string}>
     */
    private function items(EventOccurrenceQuery $query, int $max, User $user): array
    {
        $dates = $this->dates($user);
        $items = [];

        /** @var EventOccurrence $occurrence */
        foreach ($query->paginate(max($max, 1), 1)->items() as $occurrence) {
            $event = $occurrence->event;

            $items[] = [
                'title' => $event->title,
                'meta' => trim($dates->dayAndTime($occurrence->business_date, $occurrence->starts_at).' '.$this->where($occurrence)),
                'url' => $this->eventUrl($event),
            ];
        }

        return $items;
    }

    /**
     * La data di cui parla il messaggio, solo se il suo evento è ancora
     * pubblico (pubblicato o in archivio). Un evento tornato in bozza, in
     * revisione o rifiutato non deve arrivare per posta e notifica a chi lo
     * seguiva: titolo, orari e luogo nuovi non li ha ancora visti la
     * redazione. L'avviso di annullamento passa anche per un evento annullato.
     */
    private function occurrence(ScheduledNotification $notification, bool $allowCancelled = false): ?EventOccurrence
    {
        $occurrence = $notification->notifiable;

        if (! $occurrence instanceof EventOccurrence) {
            return null;
        }

        $occurrence->loadMissing(['event.venue', 'event.city']);
        $event = $occurrence->event;
        $statuses = $allowCancelled ? [EventStatus::Published, EventStatus::Archived, EventStatus::Cancelled] : [EventStatus::Published, EventStatus::Archived];

        return $event instanceof Event && in_array($event->status, $statuses, true) ? $occurrence : null;
    }

    private function event(ScheduledNotification $notification): ?Event
    {
        $event = $notification->notifiable;

        if (! $event instanceof Event) {
            return null;
        }

        $event->loadMissing('venue');

        return $event;
    }

    private function hasStarted(EventOccurrence $occurrence): bool
    {
        return CarbonImmutable::instance($occurrence->starts_at)->lessThanOrEqualTo(CarbonImmutable::now());
    }

    private function reminderWhen(int $hours): string
    {
        return $hours === 24
            ? __('notifications.reminder.when_tomorrow')
            : trans_choice('notifications.reminder.when_hours', $hours, ['count' => $hours]);
    }

    private function where(EventOccurrence $occurrence): string
    {
        $venue = $occurrence->effectiveVenue();

        if (! $venue instanceof Venue) {
            return '';
        }

        return __('notifications.common.at_venue', [
            'venue' => $venue->name,
            'municipality' => $venue->municipality,
        ]);
    }

    private function eventUrl(Event $event): string
    {
        return route('events.show', $event);
    }

    private function panelUrl(?Venue $venue): string
    {
        if (! $venue instanceof Venue) {
            return url('/');
        }

        return Filament::getPanel('venue')->getUrl($venue) ?? url('/');
    }

    /**
     * Le date si stampano nel fuso di chi legge: è un campo del profilo
     * (§15.2) e non un dettaglio della città. Senza destinatario — o senza
     * fuso dichiarato — vale quello della città servita.
     */
    private function dates(?User $user = null): DateFormatter
    {
        if ($user instanceof User && $user->timezone !== '') {
            return DateFormatter::forTimezone($user->timezone);
        }

        $city = $this->city();

        return DateFormatter::forTimezone($city instanceof City ? $city->timezone : config()->string('app.timezone'));
    }

    private function city(): ?City
    {
        return $this->currentCity->get();
    }
}
