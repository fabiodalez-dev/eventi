<?php

declare(strict_types=1);

/*
 * Le soglie dell'esercizio quotidiano (§16) che non appartengono a un
 * pacchetto: quanta quota dell'account è troppa, da quanto tempo il sito può
 * restare in manutenzione prima che qualcuno debba saperlo, quanto possono
 * crescere i log.
 *
 * Chi legge questi valori tiene un valore predefinito anche nel codice: nei
 * minuti di un rilascio il codice nuovo gira con la configurazione in cache di
 * quello vecchio, e una chiave appena aggiunta lì non c'è ancora.
 */
return [

    /*
     * La quota dell'account di hosting, letta con `uapi` di cPanel.
     *
     * Non è lo spazio sul disco: quello è il volume condiviso fra tutti gli
     * account (lo guarda `UsedDiskSpaceCheck`, con soglie alte di proposito).
     * È il tetto che l'hosting mette a QUESTO account, ed è quello che il
     * 2 settembre 2026 è finito mentre il volume aveva ancora 52 GB liberi.
     */
    'quota' => [
        /* Vuoto = cerca `uapi` nei posti soliti. Dove non c'è (sviluppo,
           integrazione continua) il controllo risulta saltato. */
        'binary' => env('OPS_QUOTA_BINARY'),

        /* Giallo all'85%, rosso al 93%: su 10 GB sono 1,5 GB e 700 MB liberi,
           cioè il tempo di fare pulizia prima che un backup non ci stia più. */
        'warning_percentage' => (int) env('OPS_QUOTA_WARNING_PERCENTAGE', 85),
        'failure_percentage' => (int) env('OPS_QUOTA_FAILURE_PERCENTAGE', 93),

        /* `health:check` gira ogni cinque minuti; `uapi` si interroga una
           volta l'ora e nel mezzo vale l'ultima lettura. */
        'refresh_minutes' => (int) env('OPS_QUOTA_REFRESH_MINUTES', 60),
    ],

    /*
     * Un rilascio normale tiene il sito in manutenzione per un minuto o due.
     * Oltre questa soglia non è più un rilascio: è un rilascio che si è
     * fermato dopo le migrazioni, e il sito non riapre da solo.
     */
    'maintenance' => [
        'alert_after_minutes' => (int) env('OPS_MAINTENANCE_ALERT_MINUTES', 10),
    ],

    /*
     * I lavori di `scheduler:tick` (`App\Support\Health\MinuteJobsCheck`):
     * rosso dopo tanti fallimenti di fila dello stesso lavoro, o quando un
     * lavoro non riesce da tanti minuti. Trenta minuti sono il doppio del
     * blocco più lungo del giro: un processo ucciso che lascia preso un blocco
     * si risolve da solo prima.
     */
    'minute_tick' => [
        'alert_after_failures' => (int) env('OPS_MINUTE_TICK_ALERT_FAILURES', 5),
        'alert_after_minutes' => (int) env('OPS_MINUTE_TICK_ALERT_MINUTES', 30),
    ],

    /*
     * `storage/logs`, tenuta sotto controllo ogni notte da `logs:prune`.
     */
    'logs' => [
        /*
         * I file su cui il cron accoda con `>>` (le righe sono quelle di
         * `SchedulerOverview::cron()`): non ruotano da soli, e in produzione
         * `schedule.log` era arrivato a 117 MB. Sopra `max_megabytes` si tiene
         * la coda recente di `keep_megabytes` e si butta il resto.
         */
        'cron_files' => array_values(array_filter(array_map(
            trim(...),
            explode(',', (string) env('OPS_LOGS_CRON_FILES', 'schedule.log,queue.log')),
        ))),
        'max_megabytes' => (float) env('OPS_LOGS_MAX_MEGABYTES', 10),
        'keep_megabytes' => (float) env('OPS_LOGS_KEEP_MEGABYTES', 1),

        /*
         * I log giornalieri dell'applicazione (`laravel-AAAA-MM-GG.log`) più
         * vecchi di tanti giorni si cancellano. È la stessa variabile del
         * canale `daily` in `config/logging.php`, perché da sola non basta:
         * Monolog conta i FILE, non i giorni, e con `LOG_LEVEL=warning` un
         * file nasce solo nei giorni in cui succede qualcosa — quattordici
         * file possono coprire tre mesi.
         */
        'daily_days' => (int) env('LOG_DAILY_DAYS', 14),
    ],

];
