<?php

declare(strict_types=1);

use App\Enums\ProfileVisibility;
use App\Models\CommunityProfile;
use App\Models\EventOccurrence;
use App\Models\EventPoll;
use App\Models\EventPollVote;
use App\Models\User;
use App\Services\Community\EventPolls;
use Carbon\Carbon;
use Carbon\CarbonImmutable;
use Illuminate\Support\Str;
use Laravel\Sanctum\Sanctum;

/*
 * I sondaggi fra amici dall'app: le regole sono quelle del sito, qui contano
 * la forma della risposta, il voto esplicito e ciò che non deve uscire.
 */

beforeEach(function (): void {
    config(['community.enabled' => true]);
    $this->city = testCity(['is_active' => true]);
    $this->category = testCategory();
    freezeLocal($this->city, '2026-09-10 18:00');
    $first = occurrenceAtLocal($this->city, $this->category, '2026-09-15 21:00');
    $this->event = $first->event;
    $second = EventOccurrence::factory()->create([
        'event_id' => $first->event_id, 'doors_at' => null,
        'starts_at' => localInstant($this->city, '2026-09-16 21:00')->utc(),
        'ends_at' => localInstant($this->city, '2026-09-16 21:00')->addHours(2)->utc(),
    ]);
    $this->dates = [$first->id, $second->id];
    $this->owner = User::factory()->create(['city_id' => $this->city->id]);
    $this->friend = User::factory()->create(['city_id' => $this->city->id]);
});

afterEach(function (): void {
    Carbon::setTestNow();
    CarbonImmutable::setTestNow();
});

function apiPoll(array $fields = []): array
{
    Sanctum::actingAs(test()->owner);

    return test()->postJson('/api/v1/community/polls', ['dates' => test()->dates, 'note' => 'Chi viene?', 'closes_at' => '2026-09-14', ...$fields])
        ->assertCreated()->json('data');
}

it('crea il sondaggio e risponde con tutto quello che serve alla schermata', function (): void {
    $data = apiPoll();

    expect($data['token'])->toHaveLength(32)
        ->and($data['url'])->toBe(route('polls.show', $data['token']))
        ->and($data['note'])->toBe('Chi viene?')
        ->and($data['open'])->toBeTrue()
        ->and($data['is_owner'])->toBeTrue()
        ->and($data['participants'])->toBe(0)
        ->and($data['event']['title'])->toBe($this->event->title)
        ->and($data['event']['slug'])->toBe($this->event->slug)
        ->and($data['event']['timezone'])->toBe($this->city->timezone)
        ->and(array_column($data['options'], 'occurrence_id'))->toEqualCanonicalizing($this->dates)
        ->and(array_keys($data['options'][0]))->toBe(['id', 'occurrence_id', 'starts_at', 'count', 'voters', 'mine']);
});

it('mette e toglie il voto senza capovolgerlo quando la richiesta si ripete', function (): void {
    $poll = apiPoll();
    $vote = "/api/v1/community/polls/{$poll['token']}/votes/{$poll['options'][0]['id']}";
    Sanctum::actingAs($this->friend);

    foreach ([1, 2] as $ignored) {
        $data = $this->putJson($vote)->assertOk()->json('data');
        expect($data['participants'])->toBe(1)->and($data['is_owner'])->toBeFalse()
            ->and(collect($data['options'])->firstWhere('mine', true))->toMatchArray(['id' => $poll['options'][0]['id'], 'count' => 1, 'voters' => [__('polls.you')]]);
    }
    foreach ([1, 2] as $ignored) {
        expect($this->deleteJson($vote)->assertOk()->json('data.participants'))->toBe(0);
    }
    expect(EventPollVote::query()->count())->toBe(0);
});

it('fa uscire chi ha votato togliendo tutti i suoi voti e lascia quelli degli altri', function (): void {
    $poll = apiPoll();
    $base = "/api/v1/community/polls/{$poll['token']}";
    $this->putJson("$base/votes/{$poll['options'][0]['id']}")->assertOk();
    Sanctum::actingAs($this->friend);
    foreach ($poll['options'] as $option) {
        $this->putJson("$base/votes/{$option['id']}")->assertOk();
    }

    $data = $this->deleteJson("$base/votes")->assertOk()->json('data');

    expect($data['participants'])->toBe(1)->and(array_column($data['options'], 'mine'))->toBe([false, false])
        ->and(EventPollVote::query()->pluck('user_id')->all())->toBe([$this->owner->id]);
});

it('lascia chiudere solo a chi ha proposto e poi rifiuta i voti con 409', function (): void {
    $poll = apiPoll();
    $base = "/api/v1/community/polls/{$poll['token']}";
    Sanctum::actingAs($this->friend);
    $this->postJson("$base/close")->assertForbidden();

    Sanctum::actingAs($this->owner);
    expect($this->postJson("$base/close")->assertOk()->json('data.open'))->toBeFalse();

    Sanctum::actingAs($this->friend);
    $this->putJson("$base/votes/{$poll['options'][0]['id']}")->assertStatus(409);
    $this->getJson($base)->assertOk()->assertJsonPath('data.open', false);
});

it('mostra i nomi con le regole dei profili e mai identificativi o email', function (): void {
    $poll = apiPoll();
    $base = "/api/v1/community/polls/{$poll['token']}";
    $closed = User::factory()->create(['city_id' => $this->city->id]);
    foreach ([[$this->friend, 'amica_aperta', 'Amica Aperta', ProfileVisibility::Public], [$closed, 'amico_chiuso', 'Amico Chiuso', ProfileVisibility::Private]] as [$user, $handle, $name, $visibility]) {
        (new CommunityProfile)->forceFill(['user_id' => $user->id, 'handle' => $handle, 'display_name' => $name, 'visibility' => $visibility])->save();
        Sanctum::actingAs($user);
        $this->putJson("$base/votes/{$poll['options'][0]['id']}")->assertOk();
    }

    Sanctum::actingAs($this->owner);
    $response = $this->getJson($base)->assertOk();

    expect($response->json('data.options.0.voters'))->toEqualCanonicalizing(['Amica Aperta', __('community.member')]);
    $response->assertDontSee('Amico Chiuso')->assertDontSee($closed->email)->assertDontSee($this->friend->email)->assertDontSee('user_id');
});

it('vuole un account confermato e risponde 404 a un codice inventato o all’opzione di un altro sondaggio', function (): void {
    $poll = apiPoll();
    $other = apiPoll();
    $this->getJson('/api/v1/community/polls/'.Str::random(32))->assertNotFound();
    $this->putJson("/api/v1/community/polls/{$poll['token']}/votes/{$other['options'][0]['id']}")->assertNotFound();
    $this->deleteJson("/api/v1/community/polls/{$poll['token']}/votes/{$other['options'][0]['id']}")->assertNotFound();

    Sanctum::actingAs(User::factory()->unverified()->create(['city_id' => $this->city->id]));
    $this->getJson("/api/v1/community/polls/{$poll['token']}")->assertForbidden();
    $this->app['auth']->forgetGuards();
    $this->getJson("/api/v1/community/polls/{$poll['token']}")->assertUnauthorized();
});

it('risponde 404 sull’app e sul sito quando l’evento è stato cancellato', function (): void {
    $poll = apiPoll();
    $this->event->delete();

    $this->getJson("/api/v1/community/polls/{$poll['token']}")->assertNotFound();
    $this->putJson("/api/v1/community/polls/{$poll['token']}/votes/{$poll['options'][0]['id']}")->assertNotFound();
    $this->actingAs($this->owner, 'web')->get('/sondaggi/'.$poll['token'])->assertNotFound();
});

it('chiude alla fine del giorno scelto nella città, dal sito e dall’app', function (): void {
    $end = '2026-09-14 23:59:59';
    $api = apiPoll();
    $this->actingAs($this->owner, 'web')->post('/sondaggi', ['dates' => $this->dates, 'closes_at' => '2026-09-14'])->assertRedirect();

    foreach (EventPoll::query()->get() as $poll) {
        expect($poll->closes_at->timezone($this->city->timezone)->format('Y-m-d H:i:s'))->toBe($end);
    }
    $this->get('/sondaggi/'.$api['token'])->assertOk()->assertSee(__('polls.open_until', ['data' => '14/09/2026']));

    freezeLocal($this->city, '2026-09-15 00:00');
    expect(EventPoll::query()->firstOrFail()->isOpen())->toBeFalse();
});

it('accetta quattordici giorni pieni e rifiuta il quindicesimo, ieri e un formato diverso', function (): void {
    apiPoll(['closes_at' => '2026-09-24']);
    foreach (['2026-09-25', '2026-09-09', '24/09/2026', '2026-09-20T10:00:00Z'] as $day) {
        $this->postJson('/api/v1/community/polls', ['dates' => $this->dates, 'closes_at' => $day])->assertUnprocessable()->assertJsonStructure(['error' => ['fields' => ['closes_at']]]);
    }
    expect(EventPoll::query()->count())->toBe(1);
});

it('non crea due sondaggi quando l’app ripete la stessa creazione', function (): void {
    Sanctum::actingAs($this->owner);
    $body = ['dates' => $this->dates, 'closes_at' => '2026-09-14'];
    $headers = ['Idempotency-Key' => (string) Str::uuid()];

    $first = $this->postJson('/api/v1/community/polls', $body, $headers)->assertCreated()->json('data.token');
    expect($this->postJson('/api/v1/community/polls', $body, $headers)->json('data.token'))->toBe($first)
        ->and(EventPoll::query()->count())->toBe(1);
});

it('si ferma a dieci persone ma lascia togliere il voto a chi c’è già', function (): void {
    $poll = apiPoll();
    $model = EventPoll::query()->firstOrFail();
    $option = $model->options()->firstOrFail();
    $people = User::factory()->count(EventPolls::MAX_PARTICIPANTS)->create();
    $people->each(fn (User $user) => app(EventPolls::class)->setVote($user, $model, $option, true));
    $vote = "/api/v1/community/polls/{$poll['token']}/votes/{$option->id}";

    $this->putJson($vote)->assertUnprocessable()->assertJsonPath('error.fields.vote.0', __('polls.errors.full', ['max' => 10]));
    Sanctum::actingAs($people->first());
    expect($this->deleteJson($vote)->assertOk()->json('data.participants'))->toBe(9);
});
