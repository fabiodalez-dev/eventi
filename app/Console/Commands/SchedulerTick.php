<?php

declare(strict_types=1);

namespace App\Console\Commands;

use App\Services\Operations\MinuteTick;
use Illuminate\Console\Command;

/**
 * Il giro al minuto: i lavori di `MinuteTick` in un processo solo, invece di
 * un avvio di Laravel per ciascuno. Che cosa conserva di ognuno, e che cosa
 * resta fuori, è scritto lì.
 *
 * `--only` esegue un lavoro solo, con il suo blocco: serve a provarlo a mano.
 */
final class SchedulerTick extends Command
{
    protected $signature = 'scheduler:tick {--only= : Esegue solo il lavoro con questo nome}';

    protected $description = 'Esegue in un processo solo i lavori al minuto: lista d’attesa, post social programmati, abilitazioni appena cominciate, eventi programmati';

    public function handle(MinuteTick $tick): int
    {
        $only = $this->option('only');

        if (is_string($only) && ! array_key_exists($only, MinuteTick::JOBS)) {
            $this->error("Lavoro sconosciuto: {$only}. Quelli che conosco: ".implode(', ', array_keys(MinuteTick::JOBS)).'.');

            return self::FAILURE;
        }

        $outcomes = $tick->run(is_string($only) ? $only : null);

        foreach ($outcomes as $name => $outcome) {
            $this->line("{$name}: {$outcome}");
        }

        return in_array(MinuteTick::FAILED, $outcomes, true) ? self::FAILURE : self::SUCCESS;
    }
}
