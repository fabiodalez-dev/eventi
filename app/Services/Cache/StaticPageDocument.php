<?php

declare(strict_types=1);

namespace App\Services\Cache;

use App\Http\Middleware\CachePage;
use App\Services\Sponsorship\Delivery\ImpressionToken;
use App\Services\Sponsorship\SponsorSlots;
use App\Support\Csp;
use Carbon\CarbonImmutable;
use Illuminate\Http\Request;

/**
 * Dallo scheletro di `CachePage` alla pagina statica.
 *
 * Lo scheletro porta segnaposto che PHP riempie a ogni risposta. Un file
 * servito dal web server non passa da PHP, quindi ognuno va risolto qui, una
 * volta per tutte, oppure lasciato al browser:
 *
 * - **Token CSRF**: vuoto. I browser attuali mandano `Sec-Fetch-Site:
 *   same-origin` con ogni modulo e ogni `fetch`, e Laravel 13
 *   (`PreventRequestForgery::hasValidOrigin`) li accetta per quello; per gli
 *   altri `resources/js/static-page.js` chiede il token a `/sessione/token`
 *   prima di inviare un modulo, e ripete una chiamata che ha ricevuto 419.
 * - **Nonce della CSP**: tolto. Al suo posto una `<meta http-equiv>` con la
 *   `script-src` di **questa** pagina, che autorizza gli stessi script che il
 *   nonce avrebbe autorizzato: quelli che nello scheletro portano
 *   `nonce="@@csp-nonce@@"`, cioè quelli scritti dalle nostre viste con
 *   `@cspNonce`, da Vite e da Livewire. Ognuno entra per impronta SHA-256 se
 *   è in linea, per indirizzo esatto se è esterno (la cartella `/build/` per
 *   Vite, l'indirizzo dell'analitica). Niente `'unsafe-inline'`, niente
 *   `'self'`, niente `'strict-dynamic'`. Uno script eseguibile **senza** il
 *   segnaposto del nonce è proprio ciò che il nonce esiste per bloccare (un
 *   `<script>` finito in pagina dal testo di un utente): dargli un'impronta
 *   lo renderebbe eseguibile, quindi la pagina non diventa statica e resta a
 *   PHP, dove la CSP con il nonce lo blocca. Lo stesso per gli script che
 *   non si sanno descrivere per impronta o indirizzo (gli script del
 *   consenso scritti dal pannello, che possono caricarne altri da chissà
 *   dove).
 * - **«In corso», «Inizia tra poco»**: disegnati adesso, e il browser li
 *   chiede di nuovo a `/pagina/frammenti` dopo il caricamento. Il server li
 *   rimanda solo se sono cambiati (l'impronta è nel descrittore), così la
 *   locandina che fa da LCP non viene sostituita per niente.
 * - **Regioni sponsorizzate**: un'estrazione adesso, senza gettoni, che il
 *   browser sostituisce con quella estratta per la sua visita. Così lo spazio
 *   è già occupato e la pagina non salta.
 * - **Gettoni delle visualizzazioni** fuori dalle regioni (l'apertura della
 *   home, gli spazi vuoti): vuoti, con la loro collocazione nel descrittore
 *   firmato; il browser li riceve freschi da `/pagina/frammenti` prima di
 *   iniziare a misurare. Un gettone vale una visualizzazione: in un file
 *   servito a tutti non può stare.
 */
final class StaticPageDocument
{
    /** Gli script che non si eseguono: la CSP non li riguarda. */
    private const INERT_TYPES = ['application/ld+json', 'application/json'];

    private const LIVE_REGION = '/<!-- page-cache-%s:start -->(.*?)<!-- page-cache-%s:end -->/s';

    /** Un segnaposto dello scheletro che qui non si è saputo risolvere. */
    private const LEFTOVER = '/@@(?:csrf-token|csp-nonce|live-now|home-next|sponsor-)/';

    /**
     * L'attributo che `CachePage::depersonalise()` lascia al posto del nonce:
     * c'è solo sugli script autorizzati dal nonce, perché un segnaposto
     * scritto nel testo di un utente `CachePage` lo spegne prima.
     */
    private const NONCE_ATTRIBUTE = ' nonce="@@csp-nonce@@"';

    public function __construct(private readonly SponsorSlots $slots) {}

    /** La pagina statica, oppure `null` se questa pagina non può esserlo. */
    public function build(string $skeleton, Request $request, int $cityId): ?string
    {
        if (preg_match('/<meta charset="utf-8">/i', $skeleton) !== 1 || preg_match('/<html\b/i', $skeleton) !== 1
            || str_contains($skeleton, 'data-consent-script')) {
            return null;
        }

        $html = $skeleton;
        $descriptor = ['c' => $cityId, 'x' => 0, 'l' => [], 's' => [], 't' => [], 'o' => []];

        $html = str_replace('@@live-now@@', CachePage::liveNowFragment(), $html);
        $html = str_replace('@@home-next@@', CachePage::homeNextFragment(), $html);

        $html = preg_replace_callback('/@@sponsor-slot:([A-Za-z0-9_-]+)@@/', function (array $match) use (&$descriptor): string {
            $drawn = $this->slots->draw($match[1]);
            $descriptor['s'][] = $match[1];

            return '<!-- page-cache-sponsor:start -->'.self::withoutTokens($drawn['html'] ?? '').'<!-- page-cache-sponsor:end -->';
        }, $html) ?? $html;

        $html = preg_replace_callback(
            '/data-sponsorship-token="@@sponsor-token:([1-9]\d{0,18}):([a-z_]{1,32})@@"/',
            static function (array $match) use (&$descriptor): string {
                $descriptor['t'][] = $match[1].':'.$match[2];

                return 'data-sponsorship-token="" data-static-gettone';
            },
            $html,
        ) ?? $html;

        $html = preg_replace_callback(
            '/data-sponsorship-opportunity-token="@@sponsor-opportunity:([1-9]\d{0,9}):([a-z_]{1,32})@@"/',
            static function (array $match) use (&$descriptor): string {
                $descriptor['o'][] = $match[1].':'.$match[2];

                return 'data-sponsorship-opportunity-token="" data-static-occasione';
            },
            $html,
        ) ?? $html;

        /* I frammenti appena disegnati portano il nonce di questa richiesta:
           per le regole qui sotto valgono come lo scheletro, quindi il loro
           nonce diventa il segnaposto. */
        $nonce = app(Csp::class)->issued();

        if ($nonce !== null) {
            $html = str_replace(' nonce="'.e($nonce).'"', self::NONCE_ATTRIBUTE, $html);
        }

        $html = self::anonymous($html);
        $html = str_replace('@@csrf-token@@', '', $html);

        /* Le sorgenti si leggono finché il segnaposto del nonce dice ancora
           quali script lo avevano. */
        $scriptSrc = $this->scriptSources($html, $request);
        $html = str_replace(self::NONCE_ATTRIBUTE, '', $html);

        if ($scriptSrc === null || preg_match(self::LEFTOVER, $html) === 1 || count($descriptor['s']) > 10 || count($descriptor['t']) > 20 || count($descriptor['o']) > 20) {
            return null;
        }

        foreach (StaticPageDescriptor::LIVE as $name) {
            if (preg_match(sprintf(self::LIVE_REGION, $name, $name), $html, $region) === 1) {
                $descriptor['l'][$name] = sha1($region[1]);
            }
        }

        $head = '<meta http-equiv="Content-Security-Policy" content="'.e($this->policy($scriptSrc)).'">';

        if ($descriptor['l'] !== [] || $descriptor['s'] !== [] || $descriptor['t'] !== [] || $descriptor['o'] !== []) {
            $descriptor['x'] = CarbonImmutable::now()->addMinutes(config()->integer('page_cache.ttl_minutes') + 15)->getTimestamp();
            $head .= "\n    ".'<meta name="pagina-statica-frammenti" content="'.e(StaticPageDescriptor::sign($descriptor)).'">';
        }

        $html = preg_replace('/<html\b/i', '<html data-pagina-statica', $html, 1) ?? $html;

        return preg_replace('/<meta charset="utf-8">/i', '$0'."\n    ".str_replace('$', '\\$', $head), $html, 1);
    }

    /**
     * Un frammento disegnato per la pagina statica o per `/pagina/frammenti`,
     * senza ciò che appartiene alla richiesta che l'ha disegnato: il token
     * CSRF della sua sessione e il nonce della sua CSP.
     */
    public static function anonymous(string $html): string
    {
        $session = app('request')->hasSession() ? app('request')->session()->token() : null;

        if (is_string($session) && $session !== '') {
            $html = str_replace($session, '', $html);
        }

        $nonce = app(Csp::class)->issued();

        if ($nonce !== null) {
            $html = str_replace([' nonce="'.$nonce.'"', $nonce], '', $html);
        }

        return $html;
    }

    /** L'interno di una sezione dal vivo, come lo confronta il descrittore. */
    public static function liveInner(string $name, string $fragment): ?string
    {
        return preg_match(sprintf(self::LIVE_REGION, $name, $name), $fragment, $region) === 1 ? $region[1] : null;
    }

    /** Un'estrazione mostrata nella copia, in attesa di quella della visita: nessun gettone. */
    private static function withoutTokens(string $html): string
    {
        $html = SponsorSlots::tokensToPlaceholders($html);
        $html = preg_replace(ImpressionToken::PLACEHOLDER_PATTERN, '', $html) ?? $html;

        return preg_replace(ImpressionToken::OPPORTUNITY_PLACEHOLDER_PATTERN, '', $html) ?? $html;
    }

    /**
     * Le sorgenti della `script-src` di questa pagina, o `null` se c'è uno
     * script eseguibile senza il segnaposto del nonce, o uno che non si sa
     * autorizzare per indirizzo o per impronta.
     *
     * @return list<string>|null
     */
    private function scriptSources(string $html, Request $request): ?array
    {
        $origin = $request->getSchemeAndHttpHost();
        /* Gli script di Vite arrivano dall'indirizzo degli asset, che di
           solito è lo stesso della pagina ma può essere fissato da `APP_URL`
           o `ASSET_URL`. */
        $assets = parse_url(asset('build/'));
        $assetOrigin = is_array($assets) && isset($assets['scheme'], $assets['host'])
            ? $assets['scheme'].'://'.$assets['host'].(isset($assets['port']) ? ':'.$assets['port'] : '')
            : $origin;
        $analytics = config('analytics.src');
        $strict = config()->boolean('security.script_src.enabled');
        $sources = [];

        preg_match_all('#<script\b([^>]*)>(.*?)</script\s*>#is', $html, $scripts, PREG_SET_ORDER);

        foreach ($scripts as [, $attributes, $body]) {
            $src = preg_match('/\ssrc\s*=\s*"([^"]*)"/i', $attributes, $found) === 1 ? html_entity_decode($found[1]) : null;
            $type = preg_match('/\stype\s*=\s*"([^"]*)"/i', $attributes, $found) === 1 ? strtolower(trim($found[1])) : '';

            if ($src === null && in_array($type, self::INERT_TYPES, true)) {
                continue;
            }

            /* Il nonce lo dà solo il server, e solo agli script delle sue
               viste: uno script eseguibile senza è un'iniezione. Con la
               `script-src` spenta (`SECURITY_SCRIPT_SRC=false`) PHP non la
               blocca e non c'è nonce da confrontare: la `<meta>` non avrà
               `script-src`, come la risposta di PHP. */
            if ($strict && ! str_contains($attributes, self::NONCE_ATTRIBUTE)) {
                return null;
            }

            if ($src === null) {
                $sources[] = "'sha256-".base64_encode(hash('sha256', $body, true))."'";

                continue;
            }

            $url = parse_url(str_starts_with($src, '/') && ! str_starts_with($src, '//') ? $origin.$src : $src);

            if (! is_array($url) || ! isset($url['scheme'], $url['host']) || ! in_array($url['scheme'], ['http', 'https'], true)) {
                return null;
            }

            $scriptOrigin = $url['scheme'].'://'.$url['host'].(isset($url['port']) ? ':'.$url['port'] : '');
            $path = $url['path'] ?? '/';

            if (in_array($scriptOrigin, [$origin, $assetOrigin], true) && str_starts_with($path, '/build/')) {
                $sources[] = $scriptOrigin.'/build/';
            } elseif (is_string($analytics) && $analytics !== '' && $src === $analytics) {
                $sources[] = $scriptOrigin.$path;
            } else {
                return null;
            }
        }

        return array_values(array_unique($sources));
    }

    /**
     * La politica nella `<meta>`: quella del sito (`security.csp`, tranne
     * `frame-ancestors`, che in una `<meta>` non vale e la manda
     * l'intestazione di `.htaccess`), la `script-src` della pagina e la
     * `worker-src`.
     *
     * @param  list<string>  $scriptSrc
     */
    private function policy(array $scriptSrc): string
    {
        $directives = array_filter(
            array_map('trim', explode(';', config()->string('security.csp'))),
            static fn (string $directive): bool => $directive !== '' && ! str_starts_with(strtolower($directive), 'frame-ancestors'),
        );

        if (config()->boolean('security.script_src.enabled')) {
            $directives[] = $scriptSrc === [] ? "script-src 'none'" : 'script-src '.implode(' ', $scriptSrc);
        }

        $directives[] = config()->string('security.worker_src');

        return implode('; ', array_filter($directives, static fn (string $directive): bool => $directive !== ''));
    }
}
