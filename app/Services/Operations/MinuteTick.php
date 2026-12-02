<?php

declare(strict_types=1);

namespace App\Services\Operations;

use App\Services\Sponsorship\GrantCampaigns;
use App\Support\RequestMemo;
use Closure;
use Illuminate\Contracts\Cache\Lock;
use Illuminate\Support\Facades\Artisan;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Log;
use Illuminate\Support\Once;
use Throwable;

/**
 * I lavori al minuto che possono stare in un processo solo (`scheduler:tick`).
 *
 * Ogni voce `everyMinute` di `routes/console.php` è un avvio completo di
 * Laravel, sessanta volte l'ora, su hosting condiviso. Questi tre comandi (più
 * la sincronizzazione delle abilitazioni appena cominciate, che era già una
 * funzione dentro lo scheduler) nella quasi totalità dei minuti fanno una
 * query, non trovano niente e finiscono: qui girano uno dopo l'altro nello
 * stesso processo, nell'ordine in cui giravano prima.
 *
 * Ognuno conserva quello che aveva nello scheduler:
 *
 * - **il suo `withoutOverlapping`**, con la stessa durata: un lock per lavoro,
 *   preso prima e rilasciato dopo. Il giro nel suo insieme non ne ha uno,
 *   altrimenti un lavoro lento fermerebbe anche gli altri per i minuti dopo;
 * - **il suo errore**: un'eccezione viene segnalata (`report`) e i lavori
 *   seguenti girano lo stesso, come quando erano processi separati. L'esito
 *   di ogni lavoro resta in `MinuteTickOutcomes`, che il pannello dei cron e
 *   il controllo di salute sui lavori al minuto leggono;
 * - **uno stato pulito**: fra un lavoro e l'altro si svuotano le memorie di
 *   processo (`RequestMemo`, `once()`, le istanze `scoped`), si rimette la
 *   lingua e si annulla una transazione rimasta aperta.
 *
 * La differenza che resta è l'errore fatale (memoria esaurita): prima moriva
 * un processo solo, qui muore il giro. Due difese: il lock del lavoro in corso
 * si rilascia alla chiusura del processo, e il giro successivo mette in fondo
 * il lavoro che ha fatto cadere quello prima, così non toglie il turno agli
 * altri.
 *
 * Restano fuori, in `routes/console.php`: i due battiti della salute (chi
 * sorveglia lo scheduler non deve dipendere da questo giro), il worker di
 * Google Calendar (un processo lungo, in background), `social:daily` (disegna
 * immagini: memoria e tempi suoi), `carpool:maintain` (consegna notifiche in
 * rete) e `sponsorships:plan` (potrebbe stare qui, ma due test ne fissano la
 * voce nello scheduler).
 */
final class MinuteTick
{
    /** Il solo lavoro che non è un comando: `GrantCampaigns::syncStarted()`. */
    public const GRANTS_STARTED = 'sponsorship-grants:started';

    /**
     * I lavori, nell'ordine in cui stavano in `routes/console.php`, con i
     * minuti del loro blocco contro le sovrapposizioni.
     *
     * **Il blocco è anche il tempo per cui un processo morto ferma il
     * lavoro.** Un errore fatale passa da `register_shutdown_function` e
     * rilascia il blocco; un processo ucciso dall'hosting (SIGKILL, tempo o
     * memoria) no, e il blocco resta fino alla scadenza. Con i 1440 minuti
     * predefiniti di `withoutOverlapping` la lista d'attesa dei biglietti
     * poteva restare ferma un giorno. Quindici minuti bastano: i lavori del
     * giro fanno solo query e accodano notifiche, un giro normale dura
     * secondi, e la promozione blocca comunque ogni data con `lockForUpdate`,
     * quindi un giro che si sovrapponesse a uno lento non promuoverebbe due
     * volte.
     *
     * @var array<string, int>
     */
    public const JOBS = [
        'ticketing:promote' => 15,
        'social:publish-due' => 5,
        self::GRANTS_STARTED => 10,
        'events:publish-due' => 10,
    ];

    public const DONE = 'fatto';

    public const SKIPPED = 'saltato';

    public const FAILED = 'fallito';

    /** Dove resta scritto il lavoro in corso: se il processo muore, il giro dopo lo trova. */
    private const RUNNING_KEY = 'scheduler-tick:in-corso';

    private ?Lock $held = null;

    private bool $guarded = false;

    /**
     * Esegue i lavori (o solo quello indicato) e dice com'è andato ognuno.
     *
     * @return array<string, self::DONE|self::SKIPPED|self::FAILED>
     */
    public function run(?string $only = null): array
    {
        $this->releaseOnShutdown();
        $outcomes = [];

        foreach ($this->order($only === null ? array_keys(self::JOBS) : [$only]) as $name) {
            $outcomes[$name] = $this->runJob($name, self::JOBS[$name]);
        }

        return $outcomes;
    }

    public static function lockName(string $job): string
    {
        return 'scheduler-tick:'.$job;
    }

    /** Un errore fatale non passa da `finally`: il lock del lavoro in corso si rilascia alla chiusura del processo. */
    private function releaseOnShutdown(): void
    {
        if ($this->guarded) {
            return;
        }

        $this->guarded = true;
        register_shutdown_function(function (): void {
            $this->held?->release();
        });
    }

    /**
     * L'ordine di sempre, salvo un caso: il lavoro durante il quale il giro
     * precedente è morto va in fondo.
     *
     * @param  list<string>  $names
     * @return list<string>
     */
    private function order(array $names): array
    {
        $crashed = Cache::get(self::RUNNING_KEY);

        if (! is_string($crashed) || ! in_array($crashed, $names, true)) {
            return $names;
        }

        /* Il segno c'è anche mentre un giro precedente sta ancora lavorando:
           in quel caso il lock del lavoro è preso, e non è morto nessuno. */
        $probe = Cache::lock(self::lockName($crashed), 1);
        if (! $probe->get()) {
            return $names;
        }
        $probe->release();

        Cache::forget(self::RUNNING_KEY);
        Log::warning('scheduler.tick.interrotto', ['lavoro' => $crashed]);

        return [...array_values(array_diff($names, [$crashed])), $crashed];
    }

    /** @return self::DONE|self::SKIPPED|self::FAILED */
    private function runJob(string $name, int $minutes): string
    {
        $lock = Cache::lock(self::lockName($name), $minutes * 60);

        if (! $lock->get()) {
            app(MinuteTickOutcomes::class)->skipped($name);

            return self::SKIPPED;
        }

        $this->held = $lock;
        $locale = app()->getLocale();
        $level = DB::transactionLevel();
        Cache::put(self::RUNNING_KEY, $name, 600);

        try {
            $this->job($name)();
            app(MinuteTickOutcomes::class)->done($name);

            return self::DONE;
        } catch (Throwable $exception) {
            report($exception);
            app(MinuteTickOutcomes::class)->failed($name, $exception);

            return self::FAILED;
        } finally {
            while (DB::transactionLevel() > $level) {
                DB::rollBack();
            }
            app()->setLocale($locale);
            app()->forgetScopedInstances();
            Once::flush();
            RequestMemo::flush();
            Cache::forget(self::RUNNING_KEY);
            $lock->release();
            $this->held = null;
        }
    }

    /** @return Closure(): mixed */
    private function job(string $name): Closure
    {
        if ($name === self::GRANTS_STARTED) {
            return static fn (): int => app(GrantCampaigns::class)->syncStarted();
        }

        return static function () use ($name): void {
            $exit = Artisan::call($name);

            if ($exit !== 0) {
                throw new MinuteTickJobExited("Il comando {$name} è uscito con il codice {$exit}.");
            }
        };
    }
}
