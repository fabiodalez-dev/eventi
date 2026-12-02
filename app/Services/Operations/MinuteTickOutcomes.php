<?php

declare(strict_types=1);

namespace App\Services\Operations;

use Carbon\CarbonImmutable;
use Illuminate\Support\Facades\Cache;
use Throwable;

/**
 * L'ultimo esito di ogni lavoro di `scheduler:tick`.
 *
 * `scheduler:tick` è fuori da `schedule-monitor` (due righe di storico al
 * minuto per lavoro, sessanta volte l'ora), quindi senza questo registro un
 * lavoro che fallisce ogni minuto finiva solo nel log: il pannello mostrava
 * per i lavori del giro il record del giro, che non esiste, e nessun
 * controllo di salute se ne accorgeva.
 *
 * Una voce di cache per lavoro, sovrascritta a ogni giro: non cresce. Tiene
 * quando è riuscito l'ultima volta, quando è fallito, quante volte di fila, e
 * un riassunto dell'errore che non porta dati personali: la classe
 * dell'eccezione e il punto del codice, mai il messaggio (quello di una query
 * fallita contiene i valori). Il messaggio intero resta nel registro degli
 * errori, dove lo porta `report()`.
 *
 * Un giro saltato perché il lavoro di prima tiene ancora il blocco non
 * cambia niente, salvo creare la voce se manca: è il punto da cui si misura
 * un lavoro che non riesce mai, anche quando non è mai riuscito.
 */
final class MinuteTickOutcomes
{
    public const DONE = 'riuscito';

    public const FAILED = 'fallito';

    /**
     * @return array{
     *     last_run: CarbonImmutable,
     *     last_status: string,
     *     since: CarbonImmutable,
     *     last_success: ?CarbonImmutable,
     *     last_failure: ?CarbonImmutable,
     *     failure: ?string,
     *     consecutive_failures: int
     * }|null
     */
    public function get(string $job): ?array
    {
        try {
            $dati = Cache::get(self::key($job));
        } catch (Throwable) {
            return null;
        }

        if (! is_array($dati) || ! is_string($dati['since'] ?? null) || ! is_string($dati['last_run'] ?? null)) {
            return null;
        }

        $data = static fn (mixed $valore): ?CarbonImmutable => is_string($valore) ? CarbonImmutable::parse($valore) : null;

        return [
            'last_run' => CarbonImmutable::parse($dati['last_run']),
            'last_status' => is_string($dati['last_status'] ?? null) ? $dati['last_status'] : '',
            'since' => CarbonImmutable::parse($dati['since']),
            'last_success' => $data($dati['last_success'] ?? null),
            'last_failure' => $data($dati['last_failure'] ?? null),
            'failure' => is_string($dati['failure'] ?? null) ? $dati['failure'] : null,
            'consecutive_failures' => is_int($dati['consecutive_failures'] ?? null) ? $dati['consecutive_failures'] : 0,
        ];
    }

    public function done(string $job): void
    {
        $this->write($job, function (array $voce, string $adesso): array {
            $voce['last_status'] = self::DONE;
            $voce['last_success'] = $adesso;
            $voce['consecutive_failures'] = 0;

            return $voce;
        });
    }

    public function failed(string $job, Throwable $error): void
    {
        $this->write($job, function (array $voce, string $adesso) use ($error): array {
            $voce['last_status'] = self::FAILED;
            $voce['last_failure'] = $adesso;
            $voce['failure'] = self::summary($error);
            $voce['consecutive_failures'] = (is_int($voce['consecutive_failures'] ?? null) ? $voce['consecutive_failures'] : 0) + 1;

            return $voce;
        });
    }

    /** Il giro è stato saltato: si crea solo la voce che manca, per avere da quando misurare. */
    public function skipped(string $job): void
    {
        try {
            if (Cache::has(self::key($job))) {
                return;
            }
        } catch (Throwable) {
            return;
        }

        $this->write($job, static fn (array $voce): array => $voce);
    }

    /** Il riassunto dell'errore: classe e punto del codice, niente messaggio salvo quello scritto da `MinuteTick`. */
    public static function summary(Throwable $error): string
    {
        if ($error instanceof MinuteTickJobExited) {
            return $error->getMessage();
        }

        return sprintf('%s (%s:%d)', class_basename($error), basename($error->getFile()), $error->getLine());
    }

    public static function key(string $job): string
    {
        return 'scheduler-tick:esito:'.$job;
    }

    /** @param  \Closure(array<string, mixed>, string): array<string, mixed>  $change */
    private function write(string $job, \Closure $change): void
    {
        /* Il registro non deve mai far fallire il giro: con la cache giù resta solo il log. */
        try {
            $adesso = CarbonImmutable::now()->toIso8601String();
            $voce = Cache::get(self::key($job));
            $voce = is_array($voce) ? $voce : ['since' => $adesso];
            $voce = $change($voce, $adesso);
            $voce['last_run'] = $adesso;
            $voce['last_status'] ??= 'saltato';

            Cache::forever(self::key($job), $voce);
        } catch (Throwable) {
            /* Niente. */
        }
    }
}
