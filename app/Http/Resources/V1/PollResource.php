<?php

declare(strict_types=1);

namespace App\Http\Resources\V1;

use App\Models\Event;
use App\Models\EventPoll;
use App\Models\EventPollOption;
use App\Models\User;

/**
 * Un sondaggio fra amici per chi ha il link.
 *
 * Delle altre persone esce solo il nome che `EventPolls::outcome` ha già
 * deciso di mostrare a chi guarda: mai un identificativo, mai un'email. Chi ha
 * proposto il sondaggio si riconosce da `is_owner`, che parla di chi chiede.
 */
final class PollResource
{
    /**
     * @param  array{options: list<array{option: EventPollOption, voters: list<string>, count: int}>, participants: int, open: bool}  $outcome
     * @return array{
     *     token: string, url: string, note: string|null, closes_at: string|null, open: bool, is_owner: bool, participants: int,
     *     event: array{title: string, slug: string, venue: string|null, timezone: string, poster: array<string, mixed>|null},
     *     options: list<array{id: int, occurrence_id: int, starts_at: string|null, count: int, voters: list<string>, mine: bool}>
     * }
     */
    public static function toArray(EventPoll $poll, Event $event, array $outcome, User $viewer): array
    {
        $event->loadMissing(['city', 'media']);

        return [
            'token' => $poll->token,
            'url' => route('polls.show', $poll->token),
            'note' => $poll->note,
            'closes_at' => $poll->closes_at->toIso8601String(),
            'open' => $outcome['open'],
            'is_owner' => (int) $poll->user_id === (int) $viewer->getKey(),
            'participants' => $outcome['participants'],
            'event' => [
                'title' => (string) $event->title,
                'slug' => (string) $event->slug,
                'venue' => $event->locationVenue()?->name,
                'timezone' => $event->city->timezone,
                'poster' => PosterResource::toArray($event),
            ],
            'options' => array_map(static fn (array $row): array => [
                'id' => (int) $row['option']->getKey(),
                'occurrence_id' => (int) $row['option']->occurrence_id,
                'starts_at' => $row['option']->occurrence?->starts_at->toIso8601String(),
                'count' => $row['count'],
                'voters' => $row['voters'],
                'mine' => $row['option']->votes->contains('user_id', $viewer->getKey()),
            ], $outcome['options']),
        ];
    }
}
