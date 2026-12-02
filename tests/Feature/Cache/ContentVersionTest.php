<?php

declare(strict_types=1);

use App\Actions\Account\RemoveSavedOccurrence;
use App\Actions\Account\SaveOccurrences;
use App\Models\Event;
use App\Models\User;
use App\Support\ContentVersion;
use Carbon\Carbon;
use Carbon\CarbonImmutable;
use Illuminate\Cache\Events\WritingKey;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Event as EventBus;
use Illuminate\Support\Facades\File;
use Illuminate\Support\Sleep;

/*
 * `ContentVersion` è il solo segnale di invalidazione delle cache di una città
 * (D30.9). Tre cose lo tengono utile: non lo tocca il clic di chi salva una
 * data, non cambia per una transazione annullata, e due scritture vicine non
 * si pestano i piedi.
 */
beforeEach(function (): void {
    $this->city = testCity();
    $this->category = testCategory();
    freezeLocal($this->city, '2026-09-10 12:00');
    $this->data = occurrenceAtLocal($this->city, $this->category, '2026-09-12 21:00', event: ['title' => 'Serata di tango in piazza']);
    $this->user = User::factory()->create();
    config()->set('page_cache.enabled', true);
});

afterEach(function (): void {
    Carbon::setTestNow();
    CarbonImmutable::setTestNow();
});

/**
 * Un altro visitatore, anonimo: chi è collegato non riceve mai una pagina
 * dalla cache, e nemmeno chi ha in sessione il messaggio «salvato».
 */
function daOspite(): void
{
    auth()->logout();
    app('auth')->forgetGuards();
    test()->flushSession();
}

it('non cambia la versione della città quando qualcuno salva o toglie una data', function (): void {
    $prima = ContentVersion::for($this->city);

    app(SaveOccurrences::class)->one($this->user, $this->data);
    expect(DB::table('saved_events')->where('user_id', $this->user->id)->count())->toBe(1)
        ->and(ContentVersion::for($this->city))->toBe($prima);

    expect(app(RemoveSavedOccurrence::class)($this->user, (int) $this->data->getKey()))->toBeTrue()
        ->and(ContentVersion::for($this->city))->toBe($prima);
});

it('continua a servire dalla cache l’elenco dopo il salvataggio di un utente', function (): void {
    $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'miss')->assertSee('Serata di tango in piazza');
    $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'hit');

    $this->actingAs($this->user)
        ->post(route('account.saved.store'), ['occurrence_id' => $this->data->getKey()])
        ->assertSessionHasNoErrors();
    expect(DB::table('saved_events')->where('user_id', $this->user->id)->count())->toBe(1);

    daOspite();
    $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'hit')->assertSee('Serata di tango in piazza');

    $this->actingAs($this->user)
        ->delete(route('account.saved.destroy', ['occurrence' => $this->data->getKey()]))
        ->assertSessionHasNoErrors();

    daOspite();
    $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'hit');
});

it('mostra subito a chi ha salvato il proprio stato, fuori dalla cache', function (): void {
    $this->get('/eventi')->assertOk()->assertHeader('X-Page-Cache', 'miss');
    $rimuovi = route('account.saved.destroy', ['occurrence' => $this->data->getKey()]);

    $this->actingAs($this->user)->get('/eventi')->assertOk()
        ->assertHeaderMissing('X-Page-Cache')
        ->assertDontSee('action="'.$rimuovi.'"', false);

    $this->actingAs($this->user)->post(route('account.saved.store'), ['occurrence_id' => $this->data->getKey()]);

    $this->actingAs($this->user)->get('/eventi')->assertOk()
        ->assertHeaderMissing('X-Page-Cache')
        ->assertSee('action="'.$rimuovi.'"', false);
});

it('invalida ancora l’elenco quando cambia un evento', function (): void {
    $this->get('/eventi')->assertHeader('X-Page-Cache', 'miss');
    $this->get('/eventi')->assertHeader('X-Page-Cache', 'hit');

    $this->data->event->update(['title' => 'Serata di milonga in piazza']);

    $this->get('/eventi')->assertHeader('X-Page-Cache', 'miss')->assertSee('Serata di milonga in piazza');
});

it('non cambia la versione per una transazione annullata', function (): void {
    $prima = ContentVersion::for($this->city);

    DB::beginTransaction();
    $this->data->event->update(['title' => 'Titolo che non resterà']);
    ContentVersion::bump($this->city);
    expect(ContentVersion::for($this->city))->toBe($prima);
    DB::rollBack();

    expect(ContentVersion::for($this->city))->toBe($prima)
        ->and(Event::query()->whereKey($this->data->event_id)->value('title'))->toBe('Serata di tango in piazza');
});

it('cambia la versione solo dopo il commit', function (): void {
    $prima = ContentVersion::for($this->city);

    DB::transaction(function () use ($prima): void {
        $this->data->event->update(['title' => 'Serata di milonga in piazza']);

        expect(ContentVersion::for($this->city))->toBe($prima);
    });

    expect(ContentVersion::for($this->city))->toBeGreaterThan($prima);
});

it('cambia subito la versione fuori da una transazione', function (): void {
    $prima = ContentVersion::for($this->city);

    ContentVersion::bump($this->city);
    ContentVersion::bump((int) $this->city->getKey());

    expect(ContentVersion::for($this->city))->toBe($prima + 2);
});

it('scrive il numero tenendo il lock, così due scritture vicine non si sovrappongono', function (): void {
    $chiave = 'contenuti:versione:'.$this->city->getKey();
    $liberoDuranteLaScrittura = null;

    EventBus::listen(WritingKey::class, function (WritingKey $scrittura) use ($chiave, &$liberoDuranteLaScrittura): void {
        if ($scrittura->key !== $chiave) {
            return;
        }

        // Un altro processo che in questo istante provasse a scrivere lo stesso numero.
        $altro = Cache::lock($chiave.':lock', 5);
        $liberoDuranteLaScrittura = $altro->get();
        if ($liberoDuranteLaScrittura) {
            $altro->release();
        }
    });

    ContentVersion::bump($this->city);

    expect($liberoDuranteLaScrittura)->toBeFalse();

    // Finita la scrittura il lock è di nuovo libero: la successiva non aspetta.
    $dopo = Cache::lock($chiave.':lock', 5);
    expect($dopo->get())->toBeTrue();
    $dopo->release();
});

it('regge con la cache su file, quella di produzione', function (): void {
    $cartella = storage_path('framework/testing/versione-'.bin2hex(random_bytes(4)));
    config()->set('cache.stores.file.path', $cartella);
    config()->set('cache.stores.file.lock_path', $cartella);
    config()->set('cache.default', 'file');
    Cache::forgetDriver('file');

    try {
        ContentVersion::bump($this->city);
        ContentVersion::bump($this->city);
        ContentVersion::bump($this->city);

        expect(ContentVersion::for($this->city))->toBe(3);
    } finally {
        File::deleteDirectory($cartella);
        config()->set('cache.default', 'array');
    }
});

it('scrive comunque il numero quando il lock resta occupato', function (): void {
    $chiave = 'contenuti:versione:'.$this->city->getKey();
    $prima = ContentVersion::for($this->city);

    // Un processo ucciso a metà: il lock resta preso e nessuno lo rilascia.
    expect(Cache::lock($chiave.':lock', 600)->get())->toBeTrue();
    // L'attesa non dorme davvero: fa avanzare l'orologio fermo del test.
    Sleep::fake(syncWithCarbon: true);

    ContentVersion::bump($this->city);

    expect(ContentVersion::for($this->city))->toBe($prima + 1);
});
