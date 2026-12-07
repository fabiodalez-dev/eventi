<?php

declare(strict_types=1);

namespace App\Http\Controllers\Api\V1;

use App\Http\Controllers\Controller;
use App\Http\Resources\V1\PollResource;
use App\Models\EventPoll;
use App\Models\EventPollOption;
use App\Models\User;
use App\Services\Community\EventPolls;
use App\Support\Api\ApiResponse;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;

/**
 * I sondaggi fra amici nell'app: le stesse regole del sito
 * (`Community\PollController`), perché le decide `EventPolls`.
 *
 * Due differenze. Il voto si mette e si toglie con due richieste distinte, non
 * con un interruttore: ripetere una richiesta persa non la capovolge. E ogni
 * scrittura risponde con il sondaggio aggiornato, così l'app non deve
 * chiederlo di nuovo per mostrare chi altri ha votato nel frattempo.
 */
final class PollController extends Controller
{
    public function __construct(private readonly EventPolls $polls) {}

    public function store(Request $request): JsonResponse
    {
        $data = $request->validate([
            'dates' => ['required', 'array', 'min:'.EventPolls::MIN_OPTIONS, 'max:'.EventPolls::MAX_OPTIONS],
            'dates.*' => ['integer', 'min:1'],
            'note' => ['nullable', 'string', 'max:300'],
            'closes_at' => ['required', 'date_format:Y-m-d'],
        ]);
        $user = $this->user($request);

        $poll = $this->polls->create($user, array_values(array_map(intval(...), $data['dates'])),
            $data['note'] ?? null, $this->polls->closingAt($user, $data['closes_at']));

        return $this->respond($poll, $user, 201);
    }

    public function show(Request $request, EventPoll $poll): JsonResponse
    {
        return $this->respond($poll, $this->user($request));
    }

    public function vote(Request $request, EventPoll $poll, EventPollOption $option): JsonResponse
    {
        $user = $this->user($request);
        $this->polls->setVote($user, $poll, $option, true);

        return $this->respond($poll, $user);
    }

    public function unvote(Request $request, EventPoll $poll, EventPollOption $option): JsonResponse
    {
        $user = $this->user($request);
        $this->polls->setVote($user, $poll, $option, false);

        return $this->respond($poll, $user);
    }

    public function leave(Request $request, EventPoll $poll): JsonResponse
    {
        $user = $this->user($request);
        $this->polls->leave($user, $poll);

        return $this->respond($poll, $user);
    }

    public function close(Request $request, EventPoll $poll): JsonResponse
    {
        $user = $this->user($request);
        $this->polls->close($user, $poll);

        return $this->respond($poll, $user);
    }

    private function respond(EventPoll $poll, User $viewer, int $status = 200): JsonResponse
    {
        $event = $this->polls->eventOrFail($poll);

        return ApiResponse::item(PollResource::toArray($poll, $event, $this->polls->outcome($poll, $viewer), $viewer), status: $status);
    }

    private function user(Request $request): User
    {
        $user = $request->user();
        abort_unless($user instanceof User, 401);

        return $user;
    }
}
