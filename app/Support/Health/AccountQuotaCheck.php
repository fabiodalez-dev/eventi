<?php

declare(strict_types=1);

namespace App\Support\Health;

use Carbon\CarbonImmutable;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\Process;
use Spatie\Health\Checks\Check;
use Spatie\Health\Checks\Result;
use Spatie\Health\Enums\Status;
use Symfony\Component\Process\ExecutableFinder;
use Throwable;

/**
 * Quanta della quota dell'account è occupata?
 *
 * **Perché non basta il controllo sul disco.** `UsedDiskSpaceCheck` misura il
 * volume, che su questa shared hosting è di tutti gli account insieme: dice
 * quanto sono pieni i vicini. Il tetto che ferma QUESTO sito è la quota
 * dell'account (10 GB), ed è già finita una volta — il 2 settembre 2026, con
 * il volume ancora mezzo vuoto e il sito a terra. La quota la conosce solo
 * cPanel, e la dice con `uapi --output=json Quota get_quota_info`: fino a
 * oggi quel comando stava nel RUNBOOK, da lanciare a mano dopo il guasto.
 *
 * **Dove `uapi` non esiste** — sviluppo, integrazione continua, un server che
 * non è cPanel — il controllo risulta saltato: non c'è niente da misurare, e
 * un controllo che lì non può che fallire insegnerebbe a ignorare la pagina.
 *
 * **Una lettura l'ora.** `health:check` gira ogni cinque minuti, ma la quota
 * non cambia a quella velocità e `uapi` è un processo esterno: si interroga
 * una volta l'ora e nel mezzo si ripete l'ultima lettura, così ogni esito
 * salvato porta la percentuale. Dichiarare il controllo `hourly()` lo
 * farebbe risultare saltato undici volte su dodici, e `/stato` mostrerebbe
 * il rosso per cinque minuti l'ora.
 */
final class AccountQuotaCheck extends Check
{
    private const CACHE_KEY = 'ops:account-quota:reading';

    public function run(): Result
    {
        $binary = $this->binary();

        if ($binary === null) {
            return (new Result(Status::skipped()))->shortSummary('uapi non disponibile');
        }

        $lettura = $this->lettura($binary);

        if (is_string($lettura)) {
            return Result::make()
                ->shortSummary('non leggibile')
                ->warning('Non riesco a leggere la quota dell account con uapi: '.$lettura);
        }

        ['usati' => $usati, 'limite' => $limite, 'letta_alle' => $lettaAlle] = $lettura;

        if ($limite <= 0.0) {
            return Result::make()
                ->shortSummary('senza limite')
                ->meta(['megabyte_usati' => (int) round($usati), 'letta_alle' => $lettaAlle])
                ->ok(sprintf('L account occupa %d MB e non ha un limite di quota.', (int) round($usati)));
        }

        $percentuale = round($usati / $limite * 100, 1);
        $liberi = (int) round($limite - $usati);

        $risultato = Result::make()
            ->shortSummary(sprintf('%s%% (%d MB su %d)', $this->numero($percentuale), (int) round($usati), (int) round($limite)))
            ->meta([
                'percentuale' => $percentuale,
                'megabyte_usati' => (int) round($usati),
                'megabyte_limite' => (int) round($limite),
                'megabyte_liberi' => $liberi,
                'letta_alle' => $lettaAlle,
            ]);

        $messaggio = sprintf(
            'La quota dell account e al %s%%: %d MB occupati su %d, ne restano %d.',
            $this->numero($percentuale),
            (int) round($usati),
            (int) round($limite),
            $liberi,
        );

        if ($percentuale >= $this->soglia('failure_percentage', 93)) {
            return $risultato->failed($messaggio.' Quando finisce nessun processo riesce piu a scrivere: liberare spazio adesso (RUNBOOK, «La pagina iniziale da 500»).');
        }

        if ($percentuale >= $this->soglia('warning_percentage', 85)) {
            return $risultato->warning($messaggio.' Conviene fare pulizia prima che un backup non ci stia piu.');
        }

        return $risultato->ok($messaggio);
    }

    /**
     * Dove sta `uapi`, o `null` se su questa macchina non c'è.
     *
     * La configurazione vince su tutto ed è anche il modo in cui i test lo
     * sostituiscono con un eseguibile di prova. Un percorso configurato che
     * non esiste vale «non c'è»: non si ripiega su quello di sistema, perché
     * chi lo ha scritto voleva quello.
     */
    private function binary(): ?string
    {
        $configurato = config('operations.quota.binary');

        if (is_string($configurato) && $configurato !== '') {
            return is_file($configurato) && is_executable($configurato)
                ? $configurato
                : (new ExecutableFinder)->find($configurato);
        }

        foreach (['/usr/bin/uapi', '/usr/local/cpanel/bin/uapi'] as $percorso) {
            if (is_executable($percorso)) {
                return $percorso;
            }
        }

        return (new ExecutableFinder)->find('uapi');
    }

    /**
     * L'ultima lettura buona se è abbastanza recente, altrimenti una nuova.
     * Una stringa è il motivo per cui non si è riusciti a leggere.
     *
     * La cache è avvolta in un `try`: quando la quota è finita la cache su
     * file non si scrive più, ed è proprio il momento in cui questo controllo
     * deve continuare a rispondere.
     *
     * @return array{usati: float, limite: float, letta_alle: string}|string
     */
    private function lettura(string $binary): array|string
    {
        $minuti = $this->soglia('refresh_minutes', 60);

        try {
            $salvata = $minuti > 0 ? Cache::get(self::CACHE_KEY) : null;
        } catch (Throwable) {
            $salvata = null;
        }

        if (is_array($salvata) && isset($salvata['usati'], $salvata['limite'], $salvata['letta_alle'])) {
            return [
                'usati' => (float) $salvata['usati'],
                'limite' => (float) $salvata['limite'],
                'letta_alle' => (string) $salvata['letta_alle'],
            ];
        }

        try {
            $processo = Process::timeout(20)->run([$binary, '--output=json', 'Quota', 'get_quota_info']);
        } catch (Throwable $errore) {
            return $errore->getMessage();
        }

        if (! $processo->successful()) {
            return trim($processo->errorOutput() ?: $processo->output()) ?: 'uscita '.$processo->exitCode();
        }

        $dati = json_decode($processo->output(), true);
        $quota = is_array($dati) ? ($dati['result']['data'] ?? $dati['data'] ?? $dati) : null;

        if (! is_array($quota) || ! is_numeric($quota['megabytes_used'] ?? null)) {
            return 'risposta senza megabytes_used';
        }

        $lettura = [
            'usati' => (float) $quota['megabytes_used'],
            /* Un account senza tetto risponde con un limite vuoto o a zero. */
            'limite' => is_numeric($quota['megabyte_limit'] ?? null) ? (float) $quota['megabyte_limit'] : 0.0,
            'letta_alle' => CarbonImmutable::now()->toIso8601String(),
        ];

        if ($minuti > 0) {
            try {
                Cache::put(self::CACHE_KEY, $lettura, CarbonImmutable::now()->addMinutes($minuti));
            } catch (Throwable) {
                /* Si rilegge al prossimo giro. */
            }
        }

        return $lettura;
    }

    private function soglia(string $chiave, int $predefinita): int
    {
        $valore = config('operations.quota.'.$chiave);

        return is_numeric($valore) ? (int) $valore : $predefinita;
    }

    private function numero(float $percentuale): string
    {
        return rtrim(rtrim(number_format($percentuale, 1, ',', ''), '0'), ',');
    }
}
