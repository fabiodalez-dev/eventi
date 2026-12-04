<?php

declare(strict_types=1);

namespace App\Services\Cache;

use Carbon\CarbonImmutable;

/**
 * Ciò che una pagina statica chiede al server dopo il caricamento: le due
 * sezioni dal vivo, le sponsorizzazioni da estrarre e i gettoni da firmare.
 *
 * Sta nella pagina (`<meta name="pagina-statica-frammenti">`) e torna
 * indietro così com'è a `/pagina/frammenti`. È **firmato** con la chiave
 * dell'applicazione: il carico di una regione sponsorizzata e le coppie
 * campagna/collocazione dei gettoni li ha scritti il server quando ha
 * prodotto la copia, e nessuno deve poterne chiedere altri — un gettone per
 * la campagna di qualcun altro, o un'estrazione con filtri inventati. Scade
 * poco dopo la copia stessa.
 *
 * @phpstan-type Descriptor array{c: int, x: int, l: array<string, string>, s: list<string>, t: list<string>, o: list<string>}
 */
final class StaticPageDescriptor
{
    /** Le sezioni dal vivo che una pagina statica può chiedere. */
    public const LIVE = ['live-now', 'home-next'];

    /** @param Descriptor $data */
    public static function sign(array $data): string
    {
        $json = (string) json_encode($data, JSON_UNESCAPED_SLASHES);

        return self::encode($json).'.'.self::encode(hash_hmac('sha256', $json, self::key(), true));
    }

    /** @return Descriptor|null */
    public static function verify(string $signed, ?CarbonImmutable $now = null): ?array
    {
        if (strlen($signed) > 8000 || preg_match('/\A([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]{43})\z/', $signed, $parts) !== 1) {
            return null;
        }

        $json = self::decode($parts[1]);
        $mac = self::decode($parts[2]);

        if ($json === null || $mac === null || ! hash_equals(hash_hmac('sha256', $json, self::key(), true), $mac)) {
            return null;
        }

        $data = json_decode($json, true);

        if (! is_array($data) || ! is_int($data['c'] ?? null) || $data['c'] < 1 || ! is_int($data['x'] ?? null)
            || $data['x'] < ($now ?? CarbonImmutable::now())->getTimestamp()) {
            return null;
        }

        $live = [];
        foreach (is_array($data['l'] ?? null) ? $data['l'] : [] as $name => $hash) {
            if (in_array($name, self::LIVE, true) && is_string($hash) && preg_match('/\A[0-9a-f]{40}\z/', $hash) === 1) {
                $live[$name] = $hash;
            }
        }

        return [
            'c' => $data['c'],
            'x' => $data['x'],
            'l' => $live,
            's' => self::strings($data['s'] ?? null, '/\A[A-Za-z0-9_-]{1,2000}\z/', 10),
            't' => self::strings($data['t'] ?? null, '/\A[1-9]\d{0,18}:[a-z_]{1,32}\z/', 20),
            'o' => self::strings($data['o'] ?? null, '/\A[1-9]\d{0,9}:[a-z_]{1,32}\z/', 20),
        ];
    }

    /** @return list<string> */
    private static function strings(mixed $values, string $pattern, int $limit): array
    {
        if (! is_array($values) || count($values) > $limit) {
            return [];
        }

        /* Tutto o niente: la pagina abbina le risposte agli elementi per
           posizione, e una voce scartata le sposterebbe tutte. */
        foreach ($values as $value) {
            if (! is_string($value) || preg_match($pattern, $value) !== 1) {
                return [];
            }
        }

        return array_values($values);
    }

    private static function key(): string
    {
        return 'pagine-statiche|'.config()->string('app.key');
    }

    private static function encode(string $bytes): string
    {
        return rtrim(strtr(base64_encode($bytes), '+/', '-_'), '=');
    }

    private static function decode(string $encoded): ?string
    {
        $bytes = base64_decode(strtr($encoded, '-_', '+/'), true);

        return $bytes === false ? null : $bytes;
    }
}
