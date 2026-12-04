<?php

declare(strict_types=1);

namespace Tests\Support;

use RuntimeException;
use Stripe\HttpClient\ClientInterface;

/**
 * Il trasporto HTTP dell'SDK di Stripe sostituito da un copione: registra le
 * richieste e risponde con i corpi preparati dal test, in ordine. Una
 * richiesta in più di quelle previste fa fallire il test.
 */
final class StripeTransportScript implements ClientInterface
{
    /** @var list<array{method: string, url: string, headers: list<string>, params: array<string, mixed>}> */
    public array $requests = [];

    /** @param  list<array{0: int, 1: array<string, mixed>}>  $responses */
    public function __construct(private array $responses) {}

    public function request($method, $absUrl, $headers, $params, $hasFile, $apiMode = 'v1', $maxNetworkRetries = null)
    {
        $this->requests[] = ['method' => $method, 'url' => $absUrl, 'headers' => $headers, 'params' => $params];
        [$status, $body] = array_shift($this->responses) ?? throw new RuntimeException('Richiesta a Stripe non prevista: '.$method.' '.$absUrl);

        return [json_encode($body, JSON_THROW_ON_ERROR), $status, ['request-id' => 'req_test']];
    }
}
