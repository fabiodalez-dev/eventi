<?php

declare(strict_types=1);

namespace App\Support\Health;

use App\Services\Operations\MinuteTick;
use App\Services\Operations\MinuteTickOutcomes;
use Carbon\CarbonImmutable;
use Spatie\Health\Checks\Check;
use Spatie\Health\Checks\Result;

/**
 * I lavori di `scheduler:tick` riescono?
 *
 * Il giro è fuori da `schedule-monitor`, quindi `ScheduledTasksCheck` non lo
 * vede, e un lavoro che fallisce dentro il giro non fa fallire lo scheduler:
 * il battito resta verde. Questo controllo legge `MinuteTickOutcomes` e
 * diventa rosso in due casi:
 *
 * - **lo stesso lavoro fallisce più volte di fila** (cinque: un errore
 *   isolato, un database che non ha risposto per un minuto, non è un guasto);
 * - **un lavoro non riesce da troppo tempo** (trenta minuti), anche senza
 *   errori: è il lavoro che viene saltato giro dopo giro perché un processo
 *   ucciso dall'hosting ha lasciato preso il suo blocco, o che non è mai
 *   riuscito da quando il registro esiste.
 *
 * A sito chiuso lo scheduler non esegue il giro per costruzione: come per la
 * coda, il controllo tace e lascia l'avviso a quello sulla manutenzione. Un
 * lavoro che il registro non conosce ancora (cache appena svuotata) non è un
 * guasto: si misura dal primo giro in cui compare.
 */
final class MinuteJobsCheck extends Check
{
    public function run(): Result
    {
        $esiti = app(MinuteTickOutcomes::class);
        $soglia = $this->numero('operations.minute_tick.alert_after_failures', 5);
        $minuti = $this->numero('operations.minute_tick.alert_after_minutes', 30);
        $adesso = CarbonImmutable::now();

        $falliti = [];
        $fermi = [];
        $conosciuti = 0;

        foreach (array_keys(MinuteTick::JOBS) as $lavoro) {
            $esito = $esiti->get($lavoro);

            if ($esito === null) {
                continue;
            }

            $conosciuti++;

            if ($esito['consecutive_failures'] >= $soglia) {
                $falliti[] = sprintf('%s (%d volte di fila, ultimo errore: %s)', $lavoro, $esito['consecutive_failures'], $esito['failure'] ?? 'sconosciuto');

                continue;
            }

            $riferimento = $esito['last_success'] ?? $esito['since'];
            $daQuanto = (int) $riferimento->diffInMinutes($adesso);

            if ($daQuanto > $minuti) {
                $fermi[] = $esito['last_success'] === null
                    ? sprintf('%s (mai riuscito in %d minuti)', $lavoro, $daQuanto)
                    : sprintf('%s (ultimo successo %d minuti fa)', $lavoro, $daQuanto);
            }
        }

        $risultato = Result::make()->meta(['falliti' => count($falliti), 'fermi' => count($fermi), 'registrati' => $conosciuti]);

        if ($falliti === [] && $fermi === []) {
            return $risultato
                ->shortSummary($conosciuti === 0 ? 'nessun esito' : 'tutti riusciti')
                ->ok($conosciuti === 0 ? 'Nessun esito registrato ancora per i lavori al minuto.' : 'I lavori al minuto riescono.');
        }

        return $risultato
            ->shortSummary(sprintf('%d in errore', count($falliti) + count($fermi)))
            ->failed(sprintf(
                'Lavori al minuto (scheduler:tick) che non riescono: %s. Il dettaglio dell errore e nel log; procedura in docs/RUNBOOK.md, «I lavori al minuto».',
                implode('; ', [...$falliti, ...$fermi]),
            ));
    }

    private function numero(string $chiave, int $predefinito): int
    {
        $valore = config($chiave);

        return is_numeric($valore) && (int) $valore > 0 ? (int) $valore : $predefinito;
    }
}
