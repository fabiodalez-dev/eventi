<?php

declare(strict_types=1);

use App\Enums\PromotionMode;
use App\Enums\SponsorshipOrderStatus;
use App\Models\SponsorshipOrder;
use App\Models\User;
use App\Models\Venue;
use App\Services\Sponsorship\Payment\PaymentGatewayException;
use App\Services\Sponsorship\Payment\PaymentSessionMissing;
use App\Services\Sponsorship\Payment\StripeGateway;
use Stripe\ApiRequestor;
use Tests\Support\StripeTransportScript;

/**
 * Il gateway vero contro l'SDK vero di Stripe, con il solo trasporto HTTP
 * sostituito: gli altri test usano un gateway finto e non vedrebbero un
 * aggiornamento di `stripe/stripe-php` che cambia come si chiama Stripe o come
 * si leggono le sue risposte. Nessuna richiesta esce dalla macchina.
 */
/** @param  list<array{0: int, 1: array<string, mixed>}>  $responses */
function stripeTransport(array $responses): StripeTransportScript
{
    $transport = new StripeTransportScript($responses);
    ApiRequestor::setHttpClient($transport);

    return $transport;
}

/** @return array<string, mixed> */
function stripeSessionBody(array $fields = []): array
{
    return ['id' => 'cs_test_1', 'object' => 'checkout.session', 'status' => 'open', 'payment_status' => 'unpaid',
        'payment_intent' => null, 'url' => 'https://checkout.stripe.com/c/pay/cs_test_1', ...$fields];
}

beforeEach(function (): void {
    config(['services.stripe.secret' => 'sk_test_fake']);
});

afterEach(function (): void {
    ApiRequestor::setHttpClient(null);
});

it('apre la sessione di Checkout con i parametri di sempre e ne legge la pagina', function (): void {
    $venue = Venue::factory()->approved()->create(['city_id' => testCity()->id, 'name' => 'Circolo Aurora']);
    $owner = User::factory()->create(['email' => 'gestore@example.test']);
    $order = SponsorshipOrder::create(['venue_id' => $venue->id, 'user_id' => $owner->id, 'placement' => 'list_top',
        'mode' => PromotionMode::Selected, 'months' => 3, 'amount_cents' => 16200, 'currency' => 'EUR', 'status' => SponsorshipOrderStatus::PendingPayment]);
    $transport = stripeTransport([[200, stripeSessionBody()]]);

    $session = (new StripeGateway)->checkout($order, 'https://eventi.test/ok', 'https://eventi.test/annulla');

    expect($session->id)->toBe('cs_test_1')
        ->and($session->url)->toBe('https://checkout.stripe.com/c/pay/cs_test_1')
        ->and($session->paid)->toBeFalse()
        ->and($session->paymentIntentId)->toBeNull();

    [$request] = $transport->requests;
    expect($request['method'])->toBe('post')
        ->and($request['url'])->toBe('https://api.stripe.com/v1/checkout/sessions')
        ->and($request['headers'])->toContain('Authorization: Bearer sk_test_fake')
        ->and(collect($request['headers'])->contains(fn (string $h): bool => str_starts_with($h, 'Stripe-Account:')))->toBeFalse()
        ->and($request['params'])->toMatchArray([
            'mode' => 'payment',
            'client_reference_id' => (string) $order->id,
            'customer_email' => 'gestore@example.test',
            'success_url' => 'https://eventi.test/ok',
            'cancel_url' => 'https://eventi.test/annulla',
            'metadata' => ['sponsorship_order_id' => (string) $order->id, 'sponsor' => Venue::class.':'.$venue->id],
        ])
        ->and($request['params']['line_items'][0]['quantity'])->toBe(1)
        ->and($request['params']['line_items'][0]['price_data'])->toMatchArray(['currency' => 'eur', 'unit_amount' => 16200]);
});

it('riconosce una sessione pagata con il pagamento come stringa o come oggetto', function (): void {
    stripeTransport([
        [200, stripeSessionBody(['status' => 'complete', 'payment_status' => 'paid', 'payment_intent' => 'pi_test_1', 'url' => null])],
        [200, stripeSessionBody(['status' => 'complete', 'payment_status' => 'paid', 'payment_intent' => ['id' => 'pi_test_2', 'object' => 'payment_intent'], 'url' => null])],
    ]);
    $gateway = new StripeGateway;

    $stringa = $gateway->session('cs_test_1');
    $oggetto = $gateway->session('cs_test_1');

    expect([$stringa->paid, $stringa->paymentIntentId, $stringa->url])->toBe([true, 'pi_test_1', null])
        ->and([$oggetto->paid, $oggetto->paymentIntentId])->toBe([true, 'pi_test_2']);
});

it('distingue una sessione che non esiste da un altro rifiuto di Stripe', function (): void {
    stripeTransport([
        [404, ['error' => ['type' => 'invalid_request_error', 'code' => 'resource_missing', 'message' => 'No such checkout.session: cs_x']]],
        [400, ['error' => ['type' => 'invalid_request_error', 'code' => 'parameter_invalid', 'message' => 'Invalid id']]],
        [500, ['error' => ['type' => 'api_error', 'message' => 'Errore interno']]],
    ]);
    $gateway = new StripeGateway;

    expect(fn () => $gateway->session('cs_x'))->toThrow(PaymentSessionMissing::class);
    expect(fn () => $gateway->session('cs_y'))->toThrow(fn (PaymentGatewayException $e) => expect($e)->not->toBeInstanceOf(PaymentSessionMissing::class));
    expect(fn () => $gateway->session('cs_z'))->toThrow(PaymentGatewayException::class, 'Errore interno');
});

it('fa scadere solo una sessione ancora aperta', function (): void {
    $transport = stripeTransport([
        [200, stripeSessionBody()],
        [200, stripeSessionBody(['status' => 'expired'])],
        [200, stripeSessionBody(['id' => 'cs_test_2', 'status' => 'expired'])],
        [200, stripeSessionBody(['id' => 'cs_test_3', 'status' => 'complete', 'payment_status' => 'paid'])],
    ]);
    $gateway = new StripeGateway;

    $gateway->expire('cs_test_1');
    $gateway->expire('cs_test_2');
    $gateway->expire('cs_test_3');

    expect(array_map(fn (array $r): string => $r['method'].' '.$r['url'], $transport->requests))->toBe([
        'get https://api.stripe.com/v1/checkout/sessions/cs_test_1',
        'post https://api.stripe.com/v1/checkout/sessions/cs_test_1/expire',
        'get https://api.stripe.com/v1/checkout/sessions/cs_test_2',
        'get https://api.stripe.com/v1/checkout/sessions/cs_test_3',
    ]);
});

it('rimborsa il pagamento indicato', function (): void {
    $transport = stripeTransport([[200, ['id' => 're_test_1', 'object' => 'refund', 'status' => 'succeeded']]]);

    (new StripeGateway)->refund('pi_test_1');

    expect($transport->requests[0]['url'])->toBe('https://api.stripe.com/v1/refunds')
        ->and($transport->requests[0]['params'])->toBe(['payment_intent' => 'pi_test_1']);
});

it('non chiama Stripe senza chiave', function (): void {
    config(['services.stripe.secret' => '']);
    $transport = stripeTransport([]);

    expect(fn () => (new StripeGateway)->session('cs_test_1'))->toThrow(PaymentGatewayException::class, 'STRIPE_SECRET');
    expect($transport->requests)->toBe([]);
});
