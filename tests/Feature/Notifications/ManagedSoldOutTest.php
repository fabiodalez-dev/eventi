<?php

declare(strict_types=1);

use App\DTOs\NotificationMessage;
use App\Enums\EventStatus;
use App\Enums\NotificationChannel;
use App\Enums\NotificationSkipReason;
use App\Enums\NotificationStatus;
use App\Enums\NotificationType;
use App\Enums\OccurrenceStatus;
use App\Enums\TicketTierStatus;
use App\Enums\VenueRole;
use App\Filament\Shared\ManagementBell;
use App\Models\EventOccurrence;
use App\Models\Organizer;
use App\Models\SavedEvent;
use App\Models\ScheduledNotification;
use App\Models\TicketTier;
use App\Models\User;
use App\Notifications\Scheduled\ScheduledMessage;
use App\Services\Notifications\MessageFactory;
use App\Services\Notifications\NotificationDispatcher;
use App\Services\Notifications\NotificationScheduler;
use App\Services\Ticketing\TicketingService;
use App\Support\Capacity;
use App\Support\Notifications\PreferenceLinks;
use App\Support\SoldOut;
use Carbon\Carbon;
use Database\Seeders\RolesAndPermissionsSeeder;
use Filament\Facades\Filament;
use Illuminate\Support\Collection;
use Illuminate\Support\Str;
use Laravel\Sanctum\Sanctum;
use Livewire\Livewire;

/*
 * D74: quando una data di un evento va esaurita — a mano, per i posti finiti
 * o per il listino — lo sanno chi gestisce il locale e l'organizzazione
 * dell'evento (`ManagedDateSoldOut`) e chi l'ha salvata (`EventSoldOut`),
 * una volta sola per data, con il rispetto delle preferenze; l'avviso porta
 * alle date dell'evento nel pannello e nell'app, e compare nella campanella
 * del pannello del soggetto.
 */
beforeEach(function (): void {
    (new RolesAndPermissionsSeeder)->run();
    $this->city = testCity();
    freezeLocal($this->city, '2026-12-06 12:00');
    $this->date = occurrenceAtLocal($this->city, testCategory(), '2026-12-12 21:00');
    $this->event = $this->date->event;
    $this->venue = $this->event->venue;

    $this->venueOwner = User::factory()->create();
    $this->venueOwner->venues()->attach($this->venue, ['role' => VenueRole::Owner->value, 'invited_at' => now(), 'accepted_at' => now()]);
    $this->invited = User::factory()->create();
    $this->invited->venuesIncludingInvited()->attach($this->venue, ['role' => VenueRole::Editor->value, 'invited_at' => now(), 'accepted_at' => null]);

    $this->organizerOwner = User::factory()->create();
    $this->organizerMember = User::factory()->create();
    $this->organizer = Organizer::create(['name' => 'Collettivo Portici', 'city_id' => $this->city->id, 'owner_id' => $this->organizerOwner->id, 'is_active' => true]);
    $this->organizer->users()->attach($this->organizerMember);
    $this->event->update(['organizer_id' => $this->organizer->id]);

    $this->saver = User::factory()->create();
    SavedEvent::factory()->create(['user_id' => $this->saver->id, 'occurrence_id' => $this->date->id]);
    $this->stranger = User::factory()->create();
});

afterEach(function (): void {
    Carbon::setTestNow();
    Filament::setTenant(null);
    Filament::setCurrentPanel(null);
});

function managedRows(?EventOccurrence $date = null): Collection
{
    return ScheduledNotification::query()->ofType(NotificationType::ManagedDateSoldOut->value)
        ->when($date !== null, fn ($query) => $query->where('notifiable_id', $date->id))->get();
}

// ------------------------------------------------------------------ chi riceve

it('avvisa chi gestisce il locale e l organizzazione, e chi ha salvato la data, quando la si segna esaurita', function (): void {
    $this->date->update(['status' => OccurrenceStatus::SoldOut]);

    expect(managedRows()->pluck('user_id')->sort()->values()->all())
        ->toBe(collect([$this->venueOwner->id, $this->organizerOwner->id, $this->organizerMember->id])->sort()->values()->all())
        ->and(managedRows()->first()->context('cause'))->toBe(SoldOut::MANUAL)
        ->and(managedRows()->first()->dedupe_key)->toStartWith('managed_sold_out:user_')
        ->and(ScheduledNotification::query()->ofType(NotificationType::EventSoldOut->value)->pluck('user_id')->all())->toBe([$this->saver->id]);
});

it('non avvisa i gestori di una bozza o di un evento dimostrativo', function (): void {
    $this->event->update(['status' => EventStatus::Draft]);
    $this->date->update(['status' => OccurrenceStatus::SoldOut]);
    expect(managedRows())->toHaveCount(0);

    $demo = occurrenceAtLocal($this->city, testCategory(), '2026-12-13 21:00', event: ['is_demo' => true]);
    $demo->event->venue->members()->attach($this->venueOwner, ['role' => VenueRole::Owner->value, 'invited_at' => now(), 'accepted_at' => now()]);
    $demo->update(['status' => OccurrenceStatus::SoldOut]);
    expect(managedRows($demo))->toHaveCount(0);
});

it('non scrive niente per una data che non è esaurita o è già cominciata', function (): void {
    $scheduler = app(NotificationScheduler::class);
    expect($scheduler->announceSoldOut($this->date))->toBe(0);

    $past = occurrenceAtLocal($this->city, testCategory(), '2026-12-01 21:00', occurrence: ['capacity_left' => 0]);
    expect($scheduler->announceSoldOut($past))->toBe(0)
        ->and(ScheduledNotification::query()->count())->toBe(0);
});

// ------------------------------------------------------------------ le tre strade

it('avvisa quando il locale scrive zero posti rimasti, una volta sola anche se i posti oscillano', function (): void {
    $this->date->update(['capacity_left' => 3]);
    expect(managedRows())->toHaveCount(0);

    $this->date->update(['capacity_left' => 0]);
    expect(managedRows())->toHaveCount(3)
        ->and(managedRows()->first()->context('cause'))->toBe(SoldOut::CAPACITY);

    // Un posto si libera e viene ripreso: la stessa notizia, non una seconda.
    $this->date->update(['capacity_left' => 1]);
    $this->date->update(['capacity_left' => 0]);
    $this->date->update(['status' => OccurrenceStatus::SoldOut]);

    expect(managedRows())->toHaveCount(3)
        ->and(ScheduledNotification::query()->ofType(NotificationType::EventSoldOut->value)->count())->toBe(1);
});

it('avvisa quando le prenotazioni riempiono la data, anche con la lista d attesa che avanza', function (): void {
    $this->venue->update(['ticketing_enabled' => true]);
    $this->date->update(['booking_enabled' => true, 'booking_capacity' => 2, 'booking_waitlist' => true]);
    $service = app(TicketingService::class);

    $first = $service->reserve(User::factory()->create(), $this->date->fresh(), ['Ada'], (string) Str::uuid(), false);
    expect(managedRows())->toHaveCount(0);

    $service->reserve(User::factory()->create(), $this->date->fresh(), ['Bruno'], (string) Str::uuid(), false);
    expect(managedRows())->toHaveCount(3)
        ->and(managedRows()->first()->context('cause'))->toBe(SoldOut::CAPACITY);

    // Si libera un posto, la coda lo riprende: la data è di nuovo piena, ma la notizia c'è già.
    $service->reserve(User::factory()->create(), $this->date->fresh(), ['Carla'], (string) Str::uuid(), true);
    $service->cancel($first, $first->user);

    expect(managedRows())->toHaveCount(3)
        ->and(SoldOut::is($this->date->fresh()))->toBeTrue();
});

it('avvisa quando si esaurisce l ultima fascia di biglietti della data', function (): void {
    $intero = TicketTier::factory()->create(['event_id' => $this->event->id, 'name' => 'Intero', 'price' => 20]);
    TicketTier::factory()->soldOut()->create(['event_id' => $this->event->id, 'name' => 'Ridotto', 'price' => 12]);
    expect(managedRows())->toHaveCount(0);

    $intero->update(['status' => TicketTierStatus::SoldOut]);

    expect(managedRows($this->date))->toHaveCount(3)
        ->and(managedRows()->first()->context('cause'))->toBe(SoldOut::TIERS);
});

// ------------------------------------------------------------------ invio e preferenze

it('manda l avviso con il testo, il pannello e la schermata dell app giusti', function (): void {
    $this->date->update(['capacity_left' => 0]);
    $row = managedRows()->firstWhere('user_id', $this->organizerMember->id);

    $message = app(MessageFactory::class)->build($row, $this->organizerMember);

    expect($message)->toBeInstanceOf(NotificationMessage::class)
        ->and($message->heading)->toBe('Tutto esaurito per '.$this->event->title)
        ->and($message->lines)->toContain('Sono finiti i posti disponibili.')
        ->and($message->url)->toBe(url('/organizza/'.$this->organizer->slug.'/eventi/'.$this->event->getRouteKey()))
        ->and($message->occurrenceId)->toBe($this->date->id);

    $notification = new ScheduledMessage($message, NotificationChannel::Database);
    expect($notification->toArray($this->organizerMember)['management'])
        ->toBe(['subject_type' => 'organizer', 'subject_id' => $this->organizer->id, 'area' => 'dates', 'id' => $this->event->id])
        ->and($notification->toFcm($this->organizerMember)->toArray()['data'])->toMatchArray([
            'type' => 'managed_date_sold_out',
            'management_subject_type' => 'organizer',
            'management_area' => 'dates',
            'management_id' => (string) $this->event->id,
        ]);

    // Chi gestisce il locale va al pannello del locale.
    $venueMessage = app(MessageFactory::class)->build(managedRows()->firstWhere('user_id', $this->venueOwner->id), $this->venueOwner);
    expect($venueMessage->url)->toStartWith(url('/gestione/'.$this->venue->slug.'/eventi/'))
        ->and((new ScheduledMessage($venueMessage))->toArray($this->venueOwner)['management']['subject_type'])->toBe('venue');
});

it('arriva nell archivio dell account e rispetta l interruttore managed_sold_out', function (): void {
    $this->organizerOwner->forceFill(['notification_preferences' => ['managed_sold_out' => false]])->save();
    $this->date->update(['status' => OccurrenceStatus::SoldOut]);

    app(NotificationDispatcher::class)->run();

    $member = $this->organizerMember->notifications()->where('type', 'managed_date_sold_out')->sole();
    expect($member->data['title'])->toBe('Tutto esaurito per '.$this->event->title)
        ->and($member->data['management']['area'])->toBe('dates')
        ->and($this->organizerOwner->notifications()->count())->toBe(0)
        ->and(managedRows()->firstWhere('user_id', $this->organizerOwner->id)->last_error)->toBe(NotificationSkipReason::PreferenceOff->value)
        ->and(managedRows()->firstWhere('user_id', $this->organizerMember->id)->status)->toBe(NotificationStatus::Sent);
});

it('non manda niente a chi nel frattempo ha perso l accesso', function (): void {
    $this->date->update(['status' => OccurrenceStatus::SoldOut]);
    $this->organizer->users()->detach($this->organizerMember);

    expect(app(MessageFactory::class)->build(managedRows()->firstWhere('user_id', $this->organizerMember->id), $this->organizerMember->fresh()))
        ->toBe(NotificationSkipReason::NothingToSend);
});

// ------------------------------------------------------------------ campanella e area «Notifiche»

it('compare nella campanella del pannello del soggetto, e non in quella di un altro', function (): void {
    $this->date->update(['status' => OccurrenceStatus::SoldOut]);
    app(NotificationDispatcher::class)->run();
    $this->actingAs($this->organizerMember);

    Filament::setCurrentPanel(Filament::getPanel('organizer'));
    Filament::setTenant($this->organizer);
    $bell = Livewire::test(ManagementBell::class)
        ->assertSet('subjectType', 'organizer')
        // Dal Filament 5.12 l'elenco si disegna a campanella aperta.
        ->set('isOpen', true);
    // Filament scrive le virgolette del titolo come &#34;, assertSee le cerca
    // come &quot;: si confronta il testo decodificato, come lo legge chi gestisce.
    expect(html_entity_decode($bell->html(), ENT_QUOTES | ENT_HTML5))->toContain('Tutto esaurito per '.$this->event->title)
        ->and($bell->instance()->getUnreadNotificationsCount())->toBe(1);

    $other = Organizer::create(['name' => 'Altro collettivo', 'city_id' => $this->city->id, 'owner_id' => $this->organizerMember->id, 'is_active' => true]);
    Filament::setTenant($other);
    expect(Livewire::test(ManagementBell::class)->instance()->getUnreadNotificationsCount())->toBe(0);

    // Segnata come letta nel pannello, è letta anche nell'app.
    Filament::setTenant($this->organizer);
    $id = $this->organizerMember->notifications()->sole()->id;
    Livewire::test(ManagementBell::class)->call('markNotificationAsRead', $id);
    Sanctum::actingAs($this->organizerMember);
    $this->getJson('/api/v1/management/organizers/'.$this->organizer->id.'/notifications')->assertOk()
        ->assertJsonPath('data.0.type', 'managed_date_sold_out')
        ->assertJsonPath('data.0.read', true)
        ->assertJsonPath('meta.unread_count', 0);
});

it('mostra la campanella nelle pagine dei due pannelli', function (): void {
    $this->actingAs($this->organizerOwner)->get('/organizza/'.$this->organizer->slug)->assertOk()->assertSeeLivewire(ManagementBell::class);
    $this->actingAs($this->venueOwner)->get('/gestione/'.$this->venue->slug)->assertOk()->assertSeeLivewire(ManagementBell::class);
});

// ------------------------------------------------------------------ preferenze

it('mostra l interruttore a chi gestisce, nel sito e nell api', function (): void {
    Sanctum::actingAs($this->organizerMember);
    $this->getJson('/api/v1/me/notification-preferences')->assertOk()
        ->assertJsonPath('data.managed_sold_out_available', true)
        ->assertJsonPath('data.managed_sold_out', true);
    $this->patchJson('/api/v1/me/notification-preferences', ['managed_sold_out' => false])->assertOk()
        ->assertJsonPath('data.managed_sold_out', false);

    Sanctum::actingAs($this->stranger);
    $this->getJson('/api/v1/me/notification-preferences')->assertOk()
        ->assertJsonPath('data.managed_sold_out_available', false);

    $this->actingAs($this->venueOwner)->get(route('account.notifications'))->assertRedirect();
});

it('non spegne l interruttore a chi non lo vede quando salva le preferenze dal sito', function (): void {
    $url = PreferenceLinks::preferences($this->stranger);
    $this->actingAs($this->stranger)->patch(str_replace('/notifiche/preferenze/', '/notifiche/preferenze/', $url), ['reminders' => '1', 'delivery' => 'auto'])->assertRedirect();
    expect($this->stranger->fresh()->notificationPreferences()->managedSoldOut)->toBeTrue();

    $url = PreferenceLinks::preferences($this->venueOwner);
    $this->actingAs($this->venueOwner)->get($url)->assertOk()->assertSee('Date esaurite degli eventi che gestisco');
    $this->actingAs($this->venueOwner)->patch($url, ['reminders' => '1', 'delivery' => 'auto'])->assertRedirect();
    expect($this->venueOwner->fresh()->notificationPreferences()->managedSoldOut)->toBeFalse();
});

// ------------------------------------------------------------------ pubblico

it('dice esaurita la data con zero posti, nell api e nella card del sito', function (): void {
    $this->date->update(['capacity_left' => 0]);

    $this->getJson('/api/v1/events/'.$this->event->slug)->assertOk()
        ->assertJsonPath('data.occurrences.0.sold_out', true);
    expect(SoldOut::shown($this->date->fresh(), Capacity::for($this->date->fresh())))->toBeTrue();

    $html = Blade::render('<x-event-card :occurrence="$o" />', ['o' => $this->date->fresh()->load('event.venue', 'event.category')->loadCount('interestedUsers as interested_count')]);
    expect($html)->toContain(__('events.badge.sold_out'));
});
