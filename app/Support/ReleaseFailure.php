<?php

declare(strict_types=1);

namespace App\Support;

use Carbon\CarbonImmutable;
use Throwable;

/**
 * L'ultimo rilascio che non è andato a buon fine: quale commit, a quale
 * passo, quando, se il sito è aperto (riaperto dopo l'annullamento, o mai
 * chiuso, o aperto sul codice nuovo ma con la home che non risponde) e
 * quante volte di fila quel commit è fallito a sito aperto.
 *
 * Serve a due cose. Il rilascio automatico lo legge per non riprovare ogni
 * cinque minuti lo stesso commit che ha appena fallito (ogni tentativo chiude
 * il sito per qualche decina di secondi), e per smettere del tutto dopo
 * `automaticAttempts()` annullamenti; il controllo di salute sulla
 * manutenzione lo legge per dire a quale passo ci si è fermati, a sito chiuso
 * come a sito riaperto sul codice di prima, perché il rilascio partito dal
 * cron non ha nessuno che ne legga l'output.
 *
 * È un file e non una riga di cache o di database: deve restare leggibile
 * anche quando il guasto è proprio il database o la cache.
 */
final class ReleaseFailure
{
    public static function path(): string
    {
        return storage_path('app/private/release-failed.json');
    }

    /**
     * I tentativi si contano solo a sito aperto e sullo stesso commit: sono
     * quelli che il giro automatico ripeterebbe. Un fallimento a sito chiuso
     * ricomincia il conto, perché da lì il giro automatico non riparte comunque.
     */
    public static function record(string $sha, string $step, bool $reopened, bool $released = false): void
    {
        $prima = self::last();
        $tentativi = $reopened && $prima !== null && $prima['reopened'] && $prima['sha'] === $sha
            ? $prima['attempts'] + 1
            : 1;

        @file_put_contents(self::path(), json_encode([
            'sha' => $sha,
            'step' => $step,
            'reopened' => $reopened,
            'attempts' => $tentativi,
            'released' => $released,
            'failed_at' => CarbonImmutable::now()->toIso8601String(),
        ]));
    }

    /**
     * Dopo quanti fallimenti a sito aperto sullo stesso commit il giro
     * automatico smette di riprovarlo; `0` vuol dire mai. Il valore
     * predefinito sta anche qui per la ragione di `deploy.assets_branch`: una
     * configurazione in cache scritta prima che la chiave esistesse non la
     * contiene.
     */
    public static function automaticAttempts(): int
    {
        $valore = config('deploy.automatic_attempts');

        return is_numeric($valore) ? max(0, (int) $valore) : 2;
    }

    /**
     * Vero se il giro automatico non deve più riprovare il commit di `$ultimo`.
     *
     * @param  array{reopened: bool, attempts: int}  $ultimo
     */
    public static function exhausted(array $ultimo): bool
    {
        $massimo = self::automaticAttempts();

        return $ultimo['reopened'] && $massimo > 0 && $ultimo['attempts'] >= $massimo;
    }

    /**
     * `released` è vero quando il commit è arrivato e il sito è aperto sul
     * codice nuovo, ma la verifica dopo `up` (la home in HTTP) non è passata.
     *
     * @return array{sha: string, step: string, reopened: bool, attempts: int, released: bool, failed_at: CarbonImmutable}|null
     */
    public static function last(): ?array
    {
        if (! is_file(self::path())) {
            return null;
        }

        $dati = json_decode((string) @file_get_contents(self::path()), true);

        if (! is_array($dati) || ! is_string($dati['sha'] ?? null) || ! is_string($dati['failed_at'] ?? null)) {
            return null;
        }

        try {
            $quando = CarbonImmutable::parse($dati['failed_at']);
        } catch (Throwable) {
            return null;
        }

        return [
            'sha' => $dati['sha'],
            'step' => is_string($dati['step'] ?? null) ? $dati['step'] : '',
            'reopened' => ($dati['reopened'] ?? false) === true,
            'attempts' => is_int($dati['attempts'] ?? null) && $dati['attempts'] > 0 ? $dati['attempts'] : 1,
            'released' => ($dati['released'] ?? false) === true,
            'failed_at' => $quando,
        ];
    }

    public static function clear(): void
    {
        if (is_file(self::path())) {
            @unlink(self::path());
        }
    }
}
