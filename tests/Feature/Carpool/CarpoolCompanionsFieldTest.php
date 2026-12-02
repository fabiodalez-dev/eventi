<?php

declare(strict_types=1);

use App\Models\RideRequest;
use Illuminate\Support\Str;

/*
 * «Chiedi un posto»: la dichiarazione sugli accompagnatori.
 *
 * La casella era governata da tre attributi di Alpine (`x-data`, `x-show`,
 * `:required`) in un sito che Alpine non lo carica: restava sempre in vista e
 * non era mai obbligatoria nel browser. Ora la mostra e la pretende
 * `resources/js/carpool-companions.js` (provato in `tests/js`); qui si guarda
 * ciò che il server stampa e ciò che il server pretende, che è la regola vera.
 */

it('il modulo non porta attributi di Alpine e dichiara i due agganci dello script', function (): void {
    $offer = cpOffer($this);

    $html = (string) $this->actingAs($this->passenger->fresh(), 'web')->get(route('carpool.offer', $offer))->assertOk()->getContent();

    preg_match('/<form[^>]*data-offer-request-form.*?<\/form>|data-offer-request-form.*?<\/form>/s', $html, $modulo);

    expect($modulo[0] ?? '')
        ->toContain('name="seats"')
        ->toMatch('/<input[^>]*name="seats"[^>]*data-companions-seats/s')
        ->toMatch('/<label data-companions[^>]*>\s*<input type="checkbox" name="companions_adult"/')
        ->not->toContain('x-data')
        ->not->toContain('x-show')
        ->not->toContain('x-model')
        ->not->toContain(':required');
});

it('senza JavaScript la casella resta visibile: chi chiede due posti deve poterla spuntare', function (): void {
    $offer = cpOffer($this);

    $html = (string) $this->actingAs($this->passenger->fresh(), 'web')->get(route('carpool.offer', $offer))->assertOk()->getContent();

    /* È lo script a nasconderla con un posto solo. Stampata già nascosta,
       senza script non comparirebbe mai e il server rifiuterebbe ogni
       richiesta di gruppo senza che si possa rimediare. */
    expect($html)->not->toMatch('/<label data-companions[^>]*\shidden/');
});

it('il server pretende la dichiarazione con più di un posto, qualunque cosa faccia il browser', function (): void {
    $offer = cpOffer($this);
    $this->actingAs($this->passenger->fresh(), 'web');

    $this->from(route('carpool.offer', $offer))
        ->post(route('carpool.action', 'request'), ['request_key' => (string) Str::uuid(), 'offer_id' => $offer->id, 'revision' => 1, 'seats' => 2])
        ->assertRedirect(route('carpool.offer', $offer))
        ->assertSessionHasErrors('companions_adult');

    expect(RideRequest::count())->toBe(0);
});

it('con un posto solo la dichiarazione non serve', function (): void {
    $offer = cpOffer($this);
    $this->actingAs($this->passenger->fresh(), 'web');

    $this->from(route('carpool.offer', $offer))
        ->post(route('carpool.action', 'request'), ['request_key' => (string) Str::uuid(), 'offer_id' => $offer->id, 'revision' => 1, 'seats' => 1])
        ->assertSessionHasNoErrors();

    expect(RideRequest::count())->toBe(1);
});

it('dopo un rifiuto il modulo riparte con i posti e la spunta già scritti', function (): void {
    $offer = cpOffer($this, data: ['capacity' => 1]);
    $this->actingAs($this->passenger->fresh(), 'web');

    $this->from(route('carpool.offer', $offer))
        ->post(route('carpool.action', 'request'), ['request_key' => (string) Str::uuid(), 'offer_id' => $offer->id, 'revision' => 1, 'seats' => 2, 'companions_adult' => '1'])
        ->assertRedirect(route('carpool.offer', $offer))
        ->assertSessionHasErrors('seats');

    $html = (string) $this->get(route('carpool.offer', $offer))->assertOk()->getContent();

    expect($html)
        ->toMatch('/<input[^>]*name="seats"[^>]*value="2"/s')
        ->toMatch('/<input type="checkbox" name="companions_adult" value="1"\s+checked/');
});
