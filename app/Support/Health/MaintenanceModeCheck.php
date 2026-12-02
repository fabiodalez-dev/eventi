<?php

declare(strict_types=1);

namespace App\Support\Health;

use App\Support\ReleaseFailure;
use Carbon\CarbonImmutable;
use Illuminate\Support\Facades\Cache;
use Spatie\Health\Checks\Check;
use Spatie\Health\Checks\Result;
use Throwable;

/**
 * Il sito è in manutenzione da troppo tempo?
 *
 * **Il guasto che copre.** Un rilascio chiude il sito per un minuto o due. Se
 * si ferma prima delle migrazioni si annulla da sé e riapre; se si ferma
 * dalle migrazioni in poi il sito resta chiuso di proposito
 * (`docs/CI-CD.md`: non si espone uno schema aggiornato a metà), e i giri
 * successivi del rilascio si rifiutano di toccarlo. È una scelta giusta che
 * aveva un difetto: nessuno veniva avvisato, perché in manutenzione lo
 * scheduler non esegue niente — nemmeno `health:check`.
 *
 * Per questo `health:check` gira anche a sito chiuso
 * (`evenInMaintenanceMode()` in `routes/console.php`) e questo controllo
 * diventa rosso oltre la soglia: dieci minuti, cioè parecchie volte un
 * rilascio normale.
 *
 * **Da quando**: con la manutenzione su file — quella di questo impianto — è
 * la data del file `storage/framework/down`, scritto da `artisan down`. Con
 * un altro driver non c'è una data da leggere, e si ricorda la prima volta
 * che il controllo ha trovato il sito chiuso.
 */
final class MaintenanceModeCheck extends Check
{
    private const CACHE_KEY = 'ops:maintenance:first-seen';

    public function run(): Result
    {
        if (! app()->isDownForMaintenance()) {
            $this->dimentica();

            return Result::make()->shortSummary('sito aperto')->ok('Il sito e aperto.');
        }

        $da = $this->chiusoDa();
        $minuti = (int) $da->diffInMinutes(CarbonImmutable::now());
        $soglia = $this->soglia();

        $risultato = Result::make()
            ->shortSummary(sprintf('chiuso da %d min', $minuti))
            ->meta(['minuti' => $minuti, 'chiuso_dalle' => $da->toIso8601String(), 'soglia_minuti' => $soglia]);

        if ($minuti <= $soglia) {
            return $risultato->ok(sprintf('Il sito e in manutenzione da %d minuti: e la durata di un rilascio.', $minuti));
        }

        return $risultato->failed(sprintf(
            'Il sito e in manutenzione da %d minuti e risponde 503 a tutti.%s Non riapre da solo: procedura in docs/RUNBOOK.md, «Il sito e rimasto in manutenzione dopo un rilascio».',
            $minuti,
            $this->ultimoRilascio(),
        ));
    }

    private function chiusoDa(): CarbonImmutable
    {
        $file = storage_path('framework/down');

        clearstatcache(true, $file);
        $scritto = is_file($file) ? filemtime($file) : false;

        if ($scritto !== false) {
            return CarbonImmutable::createFromTimestamp($scritto);
        }

        try {
            $visto = Cache::get(self::CACHE_KEY);

            if (! is_int($visto)) {
                $visto = CarbonImmutable::now()->getTimestamp();
                Cache::forever(self::CACHE_KEY, $visto);
            }

            return CarbonImmutable::createFromTimestamp($visto);
        } catch (Throwable) {
            return CarbonImmutable::now();
        }
    }

    private function dimentica(): void
    {
        try {
            Cache::forget(self::CACHE_KEY);
        } catch (Throwable) {
            /* Niente da dimenticare se la cache non risponde. */
        }
    }

    /** A quale passo si è fermato l'ultimo rilascio, se è quello che ha chiuso il sito. */
    private function ultimoRilascio(): string
    {
        $ultimo = ReleaseFailure::last();

        if ($ultimo === null || $ultimo['reopened']) {
            return '';
        }

        return sprintf(
            ' L ultimo rilascio (%s) si e fermato a «%s» alle %s UTC.',
            mb_substr($ultimo['sha'], 0, 7),
            $ultimo['step'],
            $ultimo['failed_at']->utc()->format('H:i'),
        );
    }

    private function soglia(): int
    {
        $valore = config('operations.maintenance.alert_after_minutes');

        return is_numeric($valore) ? (int) $valore : 10;
    }
}
