<?php

declare(strict_types=1);

namespace App\Http\Controllers\Web;

use App\Http\Controllers\Controller;
use App\Http\Middleware\CachePage;
use App\Models\City;
use App\Services\Cache\StaticPageDescriptor;
use App\Services\Cache\StaticPageDocument;
use App\Services\Sponsorship\Delivery\ImpressionToken;
use App\Services\Sponsorship\SponsorSlots;
use App\Support\CurrentCity;
use Carbon\CarbonImmutable;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;

/**
 * Le due richieste leggere delle pagine statiche (issue #160).
 *
 * `fragments()` riempie dopo il caricamento ciò che in un file servito a
 * tutti non può stare: le sezioni dal vivo, le sponsorizzazioni estratte per
 * questa visita, i gettoni delle visualizzazioni. Non apre una sessione e non
 * scrive cookie (la rotta toglie i middleware della sessione), quindi non
 * sa chi guarda e non può rispondere con niente di personale: è la stessa
 * pagina che `CachePage` darebbe a un anonimo. Legge dalla cache come
 * `CachePage::restore()`, senza disegnare la pagina.
 *
 * `token()` dà il token CSRF della sessione ai browser che non mandano
 * `Sec-Fetch-Site`: lo chiede `resources/js/static-page.js` prima di inviare
 * un modulo da una pagina statica.
 */
final class StaticPageController extends Controller
{
    public function fragments(Request $request, SponsorSlots $slots, ImpressionToken $tokens): JsonResponse
    {
        $descriptor = StaticPageDescriptor::verify((string) $request->query('d', ''));
        $city = $descriptor === null ? null : City::query()->active()->find($descriptor['c']);

        if ($descriptor === null || ! $city instanceof City) {
            return $this->json(['message' => 'Descrittore non valido.'], 422);
        }

        app(CurrentCity::class)->set($city);

        /* Le viste dei frammenti stampano `@csrf`: una sessione usa e getta,
           mai salvata e mai mandata al browser, il cui token poi si toglie. */
        $session = app('session')->driver('array');
        $session->start();
        $request->setLaravelSession($session);

        $live = [];

        foreach ($descriptor['l'] as $name => $hash) {
            $fragment = StaticPageDocument::anonymous($name === 'live-now' ? CachePage::liveNowFragment() : CachePage::homeNextFragment());
            $inner = StaticPageDocument::liveInner($name, $fragment);
            /* Uguale alla copia: niente da sostituire, e la locandina che fa da
               LCP resta quella già dipinta. */
            $live[$name] = $inner === null || sha1($inner) === $hash ? null : $inner;
        }

        $now = CarbonImmutable::now('UTC');
        $regions = [];

        foreach ($descriptor['s'] as $payload) {
            $drawn = $slots->draw($payload, $now);
            $regions[] = [
                'html' => StaticPageDocument::anonymous(ImpressionToken::fillPlaceholders($drawn['html'] ?? '', $now)),
                'occurrence' => $drawn['occurrence'] ?? null,
            ];
        }

        $impressions = [];

        foreach ($descriptor['t'] as $pair) {
            [$row, $placement] = explode(':', $pair, 2);
            $impressions[] = $tokens->sign((int) $row, $placement, $now);
        }

        $opportunities = [];

        foreach ($descriptor['o'] as $pair) {
            [$cityId, $placement] = explode(':', $pair, 2);
            $opportunities[] = $tokens->signOpportunity((int) $cityId, $placement, $now);
        }

        return $this->json([
            'live' => $live,
            'slots' => $regions,
            'tokens' => $impressions,
            'opportunities' => $opportunities,
        ]);
    }

    public function token(Request $request): JsonResponse
    {
        return $this->json(['token' => $request->session()->token()]);
    }

    /** @param  array<string, mixed>  $data */
    private function json(array $data, int $status = 200): JsonResponse
    {
        return response()->json($data, $status)
            ->header('Cache-Control', 'no-store, private')
            ->header('X-LiteSpeed-Cache-Control', 'no-cache');
    }
}
