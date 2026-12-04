<?php

declare(strict_types=1);

namespace App\Console\Commands;

use Carbon\CarbonImmutable;
use Illuminate\Console\Command;

/**
 * Tiene `storage/logs` entro una dimensione nota.
 *
 * **Due cose crescono senza che nessuno le fermi.** I file su cui il cron
 * accoda l'output di `schedule:run` e `queue:work` (`>> schedule.log`, le
 * righe sono quelle di `SchedulerOverview::cron()`): una riga al minuto per
 * sempre, e in produzione `schedule.log` era arrivato a 117 MB su una quota di
 * 10 GB. E i log giornalieri dell'applicazione: Monolog ne tiene un certo
 * numero di FILE, non di giorni, e con `LOG_LEVEL=warning` un file nasce solo
 * nei giorni in cui succede qualcosa — a dicembre c'erano ancora quelli di
 * settembre.
 *
 * **Si accorcia sul posto, non si sostituisce.** Rinominare il file e crearne
 * uno nuovo lascerebbe il processo del cron, che lo tiene aperto, a scrivere
 * in un file che non ha più nome. Qui il file resta lo stesso: si legge la
 * coda recente, si azzera, si riscrive la coda. Chi lo ha aperto con `>>`
 * scrive sempre in fondo, quindi continua dal punto giusto e non lascia buchi.
 * Anche questo comando lo apre in accodamento, così una riga arrivata nel
 * mezzo non viene sovrascritta.
 */
final class PruneLogsCommand extends Command
{
    protected $signature = 'logs:prune {--dry-run : Dice cosa farebbe, senza toccare niente}';

    protected $description = 'Accorcia i log del cron troppo cresciuti e cancella i log giornalieri scaduti';

    public function handle(): int
    {
        $cartella = storage_path('logs');

        if (! is_dir($cartella)) {
            $this->info('Nessuna cartella dei log.');

            return self::SUCCESS;
        }

        $prova = (bool) $this->option('dry-run');
        $riuscito = true;

        $massimo = $this->megabyte('max_megabytes', 10.0);
        $daTenere = min($this->megabyte('keep_megabytes', 1.0), $massimo);

        foreach ($this->fileDelCron() as $nome) {
            $file = $cartella.'/'.$nome;

            /* Solo file veri dentro la cartella dei log: niente collegamenti,
               che porterebbero ad accorciare qualcosa che sta altrove. */
            if (! is_file($file) || is_link($file)) {
                continue;
            }

            $liberati = $this->accorcia($file, $massimo, $daTenere, $prova);

            if ($liberati === null) {
                $this->error("Non riesco ad accorciare {$nome}.");
                $riuscito = false;
            } elseif ($liberati > 0) {
                $this->line(sprintf('%s: %s %s MB.', $nome, $prova ? 'da liberare' : 'liberati', $this->inMegabyte($liberati)));
            }
        }

        $giorni = $this->giorni();
        $cancellati = 0;

        if ($giorni > 0) {
            $limite = CarbonImmutable::now()->startOfDay()->subDays($giorni);

            foreach (glob($cartella.'/laravel-*.log') ?: [] as $file) {
                /* La data è quella nel nome, che è il giorno a cui il log si
                   riferisce: quella del file cambia con una copia o un
                   ripristino. */
                if (is_link($file) || preg_match('/^laravel-(\d{4}-\d{2}-\d{2})\.log$/D', basename($file), $trovato) !== 1) {
                    continue;
                }

                $giorno = CarbonImmutable::createFromFormat('!Y-m-d', $trovato[1]);

                if (! $giorno instanceof CarbonImmutable || ! $giorno->lessThan($limite)) {
                    continue;
                }

                if ($prova || @unlink($file)) {
                    $cancellati++;
                } else {
                    $this->error('Non riesco a cancellare '.basename($file).'.');
                    $riuscito = false;
                }
            }
        }

        if ($cancellati > 0) {
            $this->line(sprintf('Log giornalieri oltre i %d giorni: %d %s.', $giorni, $cancellati, $prova ? 'da cancellare' : 'cancellati'));
        }

        $this->info(sprintf('storage/logs pesa %s MB.', $this->inMegabyte($this->peso($cartella))));

        return $riuscito ? self::SUCCESS : self::FAILURE;
    }

    /**
     * Lascia nel file solo la coda recente. Risponde con i byte liberati,
     * `0` se il file sta sotto la soglia, `null` se non ci è riuscito.
     */
    private function accorcia(string $file, int $massimo, int $daTenere, bool $prova): ?int
    {
        clearstatcache(true, $file);
        $peso = filesize($file);

        if ($peso === false) {
            return null;
        }

        if ($peso <= $massimo) {
            return 0;
        }

        if ($prova) {
            return $peso - $daTenere;
        }

        $handle = @fopen($file, 'a+b');

        if ($handle === false) {
            return null;
        }

        try {
            $coda = '';

            if ($daTenere > 0) {
                fseek($handle, -$daTenere, SEEK_END);
                $coda = (string) stream_get_contents($handle);

                /* Il taglio cade a metà di una riga: quella monca si butta. */
                $aCapo = strpos($coda, "\n");
                $coda = $aCapo === false ? '' : substr($coda, $aCapo + 1);
            }

            $intestazione = sprintf(
                "[%s] logs:prune: file accorciato, restano le ultime righe (prima pesava %s MB).\n",
                CarbonImmutable::now()->toDateTimeString(),
                $this->inMegabyte($peso),
            );

            if (! ftruncate($handle, 0) || fwrite($handle, $intestazione.$coda) === false) {
                return null;
            }
        } finally {
            fclose($handle);
        }

        return max(0, $peso - strlen($intestazione) - strlen($coda));
    }

    /**
     * I nomi dei file del cron. Solo nomi semplici: un percorso con una
     * barra uscirebbe dalla cartella dei log.
     *
     * @return list<string>
     */
    private function fileDelCron(): array
    {
        $configurati = config('operations.logs.cron_files');
        $configurati = is_array($configurati) ? $configurati : ['schedule.log', 'queue.log'];

        return array_values(array_filter(
            $configurati,
            static fn (mixed $nome): bool => is_string($nome) && $nome !== '' && basename($nome) === $nome && ! str_starts_with($nome, '.'),
        ));
    }

    private function megabyte(string $chiave, float $predefinito): int
    {
        $valore = config('operations.logs.'.$chiave);
        $valore = is_numeric($valore) ? (float) $valore : $predefinito;

        return (int) round(max(0.0, $valore) * 1024 * 1024);
    }

    private function giorni(): int
    {
        $valore = config('operations.logs.daily_days');

        return is_numeric($valore) ? (int) $valore : 14;
    }

    private function peso(string $cartella): int
    {
        clearstatcache();
        $totale = 0;

        foreach (glob($cartella.'/*') ?: [] as $file) {
            if (is_file($file) && ! is_link($file)) {
                $totale += (int) filesize($file);
            }
        }

        return $totale;
    }

    private function inMegabyte(int $byte): string
    {
        return number_format($byte / 1024 / 1024, 1, ',', '.');
    }
}
