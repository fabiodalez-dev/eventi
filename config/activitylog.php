<?php

declare(strict_types=1);

use Spatie\Activitylog\Actions\CleanActivityLogAction;
use Spatie\Activitylog\Actions\LogActivityAction;
use Spatie\Activitylog\Models\Activity;

/*
 * La configurazione di `spatie/laravel-activitylog`, pubblicata per una voce
 * sola: quanto dura il registro. Le altre sono i valori del pacchetto.
 */
return [

    'enabled' => env('ACTIVITYLOG_ENABLED', true),

    /*
     * Quanti giorni restano le righe di `activity_log`, tutte: cronologia di
     * eventi, locali e abilitazioni, biglietteria, community e registro di
     * sicurezza (che porta indirizzo IP e user-agent di ogni accesso).
     *
     * Novanta giorni è la durata che l'informativa sulla privacy dichiara per
     * il «registro delle azioni di redazione» (`PageSeeder`, «Per quanto li
     * conserviamo»): se cambia qui deve cambiare anche lì. La applica
     * `activitylog:clean`, ogni notte, da `routes/console.php`.
     *
     * Chi legge il registro — la cronologia con «Ripristina» nel pannello e
     * nell'app — mostra quello che c'è: oltre i novanta giorni una modifica
     * non si vede più e non si può più annullare da lì.
     */
    'clean_after_days' => (int) env('ACTIVITYLOG_CLEAN_AFTER_DAYS', 90),

    'default_log_name' => 'default',

    'default_auth_driver' => null,

    'include_soft_deleted_subjects' => false,

    'activity_model' => Activity::class,

    'default_except_attributes' => [],

    'buffer' => [
        'enabled' => env('ACTIVITYLOG_BUFFER_ENABLED', false),
    ],

    'actions' => [
        'log_activity' => LogActivityAction::class,
        'clean_log' => CleanActivityLogAction::class,
    ],

];
