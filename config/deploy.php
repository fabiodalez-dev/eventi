<?php

declare(strict_types=1);

/*
 * Dove stanno gli strumenti che il rilascio usa (`deploy:pull`).
 *
 * **Perché non basta il PATH.** Il rilascio parte da un processo PHP — dal web
 * o da un comando — e quel processo non legge il profilo della shell. Sulla
 * shared hosting node sta nella home dell'utente e ci finisce nel PATH solo
 * per le sessioni interattive: `npm` esiste, si vede scrivendolo a mano, e il
 * rilascio non lo trova. Stessa storia per PHP, che in shell è 8.3 e per
 * l'applicazione è 8.4.
 *
 * Vuoto significa «cercalo nei posti soliti»: questi valori servono a
 * un'installazione fuori dall'ordinario, per dichiararlo una volta invece di
 * far indovinare il codice.
 */
return [

    'php_binary' => env('DEPLOY_PHP_BINARY'),

    'npm_binary' => env('DEPLOY_NPM_BINARY'),

    'composer_binary' => env('DEPLOY_COMPOSER_BINARY'),

    /*
     * Il ramo su cui l'integrazione continua pubblica CSS e JavaScript gia'
     * compilati.
     *
     * E' un artefatto, non una storia: ogni pubblicazione lo sostituisce con
     * un commit orfano. Non va unito da nessuna parte. Esiste perche' su
     * questa shared hosting Node cade all'avvio di Vite, e la compilazione
     * deve stare dove c'e' una macchina vera.
     */
    'assets_branch' => env('DEPLOY_ASSETS_BRANCH', 'assets'),

    /*
     * Dopo un rilascio annullato (sito riaperto sul codice di prima), per
     * quanti minuti il giro automatico dello scheduler lascia stare lo stesso
     * commit. Ogni tentativo fa un backup e chiude il sito per qualche decina
     * di secondi: senza questa attesa un guasto che non passa da solo
     * diventerebbe un sito che lampeggia ogni cinque minuti. Un commit nuovo e
     * `deploy:pull` lanciato a mano non aspettano. `0` toglie l'attesa.
     */
    'retry_after_minutes' => (int) env('DEPLOY_RETRY_AFTER_MINUTES', 15),

    /*
     * Dopo quanti rilasci annullati di fila sullo stesso commit il giro
     * automatico smette di riprovarlo. Un guasto che si ripete identico (una
     * dipendenza che non si scarica) non passa da solo: senza questo tetto il
     * sito si chiuderebbe e riaprirebbe ogni quindici minuti, all'infinito.
     * Riparte con un commit nuovo o con `deploy:pull` lanciato a mano; il
     * controllo di salute sulla manutenzione resta giallo finché un rilascio
     * non riesce. `0` toglie il tetto.
     */
    'automatic_attempts' => (int) env('DEPLOY_AUTOMATIC_ATTEMPTS', 2),

    /*
     * Dopo `artisan up` il rilascio chiede la home (`url`, se vuoto
     * `APP_URL`) e pretende 200: è l'unico passo che vede il sito come lo
     * vede un visitatore, con il PHP del web server e non quello della riga
     * di comando. Se non risponde il rilascio fallisce in modo visibile
     * (`release-failed.json`, controllo di salute rosso), ma il sito resta
     * aperto sul codice nuovo: le migrazioni sono già passate. Spenta nei
     * test (`phpunit.xml`), dove un web server non c'è.
     */
    'http_check' => [
        'enabled' => filter_var(env('DEPLOY_HTTP_CHECK', true), FILTER_VALIDATE_BOOLEAN),
        'url' => env('DEPLOY_HTTP_CHECK_URL'),
    ],

];
