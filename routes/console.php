<?php

// Daily publishing is opt-in; the command uses each city's configured timezone.

declare(strict_types=1);

use App\Jobs\SyncGoogleCalendar;
use App\Models\CheckinStaffInvitation;
use App\Models\GoogleCalendarConnection;
use App\Models\MobileAuthChallenge;
use App\Models\SearchMiss;
use App\Models\SocialBatch;
use App\Models\SponsorshipGrant;
use App\Models\User;
use App\Models\WhatsappChallenge;
use App\Services\Calendar\GoogleCalendarClient;
use App\Services\Events\EditionAlerts;
use App\Services\Search\SavedSearchMatcher;
use App\Services\Sponsorship\GrantCampaigns;
use App\Services\Ticketing\BookingOpeningAlerts;
use App\Services\Ticketing\TicketingService;
use App\Support\Backup\SpazioSufficiente;
use App\Support\OncePerHour;
use Database\Seeders\TicketingDemoSeeder;
use Illuminate\Foundation\Inspiring;
use Illuminate\Support\Facades\Artisan;
use Illuminate\Support\Facades\Schedule;
use Laravel\Telescope\Telescope;
use Spatie\Health\Models\HealthCheckResultHistoryItem;
use Spatie\ScheduleMonitor\Models\MonitoredScheduledTaskLogItem;

Artisan::command('ticketing:promote', function (): void {
    // Prima si liberano i posti promossi e mai confermati, poi si promuove:
    // nell'ordine inverso la coda avanzerebbe un minuto dopo, e per niente.
    app(TicketingService::class)->expirePromotions();
    app(TicketingService::class)->promoteWaitingLists();
})->purpose('Promote waiting bookings when their reservation window is open');

Schedule::command('ticketing:promote')->everyMinute()->withoutOverlapping();

Artisan::command('ticketing:no-shows', function (): void {
    $this->info((string) app(TicketingService::class)->markNoShows());
})->purpose('Mark valid tickets as no-show once a checked-in date has ended');

Schedule::command('ticketing:no-shows')->hourly()->withoutOverlapping();

Artisan::command('ticketing:announce-openings', function (): void {
    $this->info((string) app(BookingOpeningAlerts::class)->announce());
})->purpose('Tell people who asked when the bookings of a date open');

Schedule::command('ticketing:announce-openings')->everyFiveMinutes()->withoutOverlapping();

Artisan::command('editions:notify', function (): void {
    $this->info((string) app(EditionAlerts::class)->announce());
})->purpose('Tell people who asked when a past event comes back with a new edition');

Schedule::command('editions:notify')->hourly()->withoutOverlapping();

Artisan::command('ticketing:prune-answers', function (): void {
    $this->info((string) app(TicketingService::class)->pruneAnswers());
})->purpose('Erase the answers to booking questions thirty days after the date');

Schedule::command('ticketing:prune-answers')->dailyAt('04:20')->withoutOverlapping();

Artisan::command('searches:notify', function (): void {
    $this->info((string) app(SavedSearchMatcher::class)->run());
})->purpose('Queue a notification for saved searches that match newly published dates');

Schedule::command('searches:notify')->hourly()->withoutOverlapping();

Schedule::call(function (): void {
    if (! app(GoogleCalendarClient::class)->configured()) {
        return;
    }
    GoogleCalendarConnection::where('enabled', true)->chunkById(100, function ($connections): void {
        foreach ($connections as $connection) {
            SyncGoogleCalendar::dispatch($connection->user_id);
        }
    });
})->name('google-calendar:sync')->everyFifteenMinutes()->withoutOverlapping();

Schedule::command('queue:work google_calendar --queue=google-calendar --stop-when-empty --max-time=50 --timeout=540')
    ->everyMinute()->withoutOverlapping(12)->runInBackground()->doNotMonitor();
Schedule::command('social:publish-due')->everyMinute()->withoutOverlapping(5);
Schedule::command('social:daily')->everyMinute()->withoutOverlapping(30);

/*
 * I pacchetti del Social Studio oltre i dodici più recenti di ogni locale (e
 * della redazione di ogni città), con le loro immagini: la regola, e quali
 * pacchetti una pubblicazione tiene in vita, sta in `SocialBatch::prunable()`.
 */
Schedule::command('model:prune', ['--model' => SocialBatch::class])
    ->dailyAt('04:40')->doNotMonitor();

/* Rinnova le pagine calde ben prima del TTL minimo di trenta minuti. */
Schedule::command('page-cache:warm')
    ->everyFiveMinutes()
    ->withoutOverlapping(10)
    ->runInBackground();

Artisan::command('ticketing:demo {--force : Explicitly permit demonstration accounts on the public site}', function (): int {
    if (! app()->environment(['local', 'testing']) && ! $this->option('force')) {
        $this->error('Public demo accounts require explicit --force authorization.');

        return 1;
    }
    $seeder = app(TicketingDemoSeeder::class);
    $seeder->run((bool) $this->option('force'));
    $this->info('Ticketing demo ready. No existing accounts or real events were reset.');
    // Le password nuove si vedono solo qui, una volta; gli account esistenti tengono la loro.
    foreach ($seeder->credentials as $email => $password) {
        $this->warn($email.' · '.$password);
    }

    return 0;
})->purpose('Create clearly labelled demonstration tickets without running the general seeder');

Artisan::command('inspire', function () {
    $this->comment(Inspiring::quote());
})->purpose('Display an inspiring quote');

// L'orizzonte delle ricorrenze si estende una volta al mese: ogni esecuzione
// riporta a dodici mesi le date materializzate (§7.8).
Schedule::command('occurrences:generate')
    ->monthlyOn(1, '03:15')
    ->withoutOverlapping();

/*
 * L'import dei calendari (§14.2), **ogni ora**. Il comando non esegue: accoda
 * un lavoro per sorgente, così che un calendario irraggiungibile consumi i
 * propri tentativi senza ritardare gli altri.
 *
 * `withoutOverlapping()` vale per l'accodamento; la sovrapposizione che conta
 * davvero — due esecuzioni della stessa sorgente — la impedisce
 * `ShouldBeUnique` sul lavoro.
 */
Schedule::command('import:run')
    ->everyFiveMinutes()
    ->when(OncePerHour::for('import:run'))
    ->withoutOverlapping();

/*
 * Il motore delle notifiche (§15.5). Il worker gira **ogni cinque minuti**:
 * è la cadenza che lo scenario J di §18 rende verificabile — quaranta avvisi
 * di annullamento devono partire entro cinque minuti dal momento in cui la
 * serata viene annullata.
 *
 * `withoutOverlapping()` non sostituisce il blocco di riga: le righe si
 * prendono comunque con `FOR UPDATE SKIP LOCKED`, perché un lock di scheduler
 * scade e un'esecuzione lanciata a mano non lo rispetta affatto.
 */
Schedule::command('notifications:send')
    ->everyFiveMinutes()
    ->withoutOverlapping();

// I riepiloghi si programmano in anticipo, non si scoprono al momento
// dell'invio: la stessa esecuzione purga l'archivio oltre i dodici mesi (§15.9).
Schedule::command('notifications:plan')
    ->everyFiveMinutes()
    ->when(OncePerHour::for('notifications:plan'))
    ->withoutOverlapping();

/*
 * L'archiviazione degli scaduti (§14.5), di notte presto: un evento le cui
 * date sono tutte passate da più di `eventi.archive_after_days` esce dalle
 * liste senza che nessuno debba accorgersene.
 *
 * Alle 04:10 e non alle 03:15 per non stare addosso alla generazione mensile
 * delle occorrenze: quella estende l'orizzonte, questa guarda il passato, e
 * farle girare insieme una volta al mese significherebbe archiviare mentre si
 * scrivono date nuove.
 */
Schedule::command('events:archive')
    ->dailyAt('04:10')
    ->withoutOverlapping();

/*
 * La cache su file non si pulisce da sola: le chiavi scadute che nessuno
 * rilegge restano sul disco, e su hosting condiviso il tetto sul numero di
 * file arriva prima di quello sullo spazio.
 */
Schedule::command('cache:prune-file-store')
    ->dailyAt('04:25')
    ->withoutOverlapping();

/*
 * ─────────────────────────────────────────────────────────────────────────
 * Esercizio (§16)
 * ─────────────────────────────────────────────────────────────────────────
 */

/*
 * Il backup giornaliero di §16: database più storage, alle 03:40, prima che
 * l'estensione mensile delle ricorrenze cominci a scrivere.
 *
 * `withoutOverlapping(120)` e non il valore predefinito: il blocco dello
 * scheduler scade da solo, e con un'ora di margine un backup lento
 * troverebbe la propria esecuzione successiva già partita.
 *
 * `runInBackground()` è deliberatamente **assente**: in background lo
 * scheduler non conosce il codice di uscita del comando, e
 * `spatie/laravel-schedule-monitor` registrerebbe come riuscita ogni
 * esecuzione, fallimenti compresi. Un backup che fallisce in silenzio è
 * esattamente ciò che §16 vuole impedire.
 */
Schedule::command('backup:run')
    ->dailyAt('03:40')
    /*
     * **Il backup non parte se non c'e' spazio per finirlo.**
     *
     * Il 2 settembre 2026 e' partito, ha esaurito la quota dell'account
     * mentre scriveva ed e' morto a meta'. Da quel momento nessun processo e'
     * riuscito a scrivere un byte: la home ha risposto 500 mentre le altre
     * pagine, che avevano gia' la propria cache, continuavano a funzionare —
     * e i 128 MB di resti sono rimasti li' a tenere tutto a terra fino
     * all'intervento a mano.
     *
     * Che un backup fallisca e' previsto e `backup:monitor` se ne accorge.
     * Che si porti dietro l'applicazione no.
     */
    /*
     * L'interruttore generale, spento il 15 settembre 2026 (vedi
     * `config/backup.php`). Sta PRIMA della prova di spazio perche' quando il
     * backup e' spento non ha senso nemmeno provare a scrivere un file di
     * prova da centinaia di megabyte per poi non usarlo.
     */
    ->when(fn (): bool => config()->boolean('backup.scheduled'))
    ->when(SpazioSufficiente::perIlBackup())
    ->withoutOverlapping(120)
    ->graceTimeInMinutes(120);

/*
 * La pulizia conserva solo il backup più recente (`config/backup.php`).
 * Gira **dopo** il backup del giorno: al contrario, la copia più recente
 * sarebbe quella di ieri e la politica scivolerebbe di un giorno.
 */
Schedule::command('backup:clean')
    ->dailyAt('04:40')
    ->when(fn (): bool => config()->boolean('backup.scheduled'))
    ->withoutOverlapping()
    ->graceTimeInMinutes(60);

/*
 * `backup:monitor` è ciò che si accorge del **silenzio**: verifica che il
 * backup più recente non sia più vecchio di un giorno e che l'insieme stia
 * nello spazio dichiarato. Un comando che non parte affatto non fallisce, e
 * senza questo controllo non avviserebbe nessuno.
 */
/*
 * Con il backup programmato spento, questo controllo avviserebbe ogni mattina
 * che l'ultimo archivio e' vecchio — cioe' esattamente cio' che sappiamo gia'
 * e abbiamo deciso noi. Un allarme che segnala una scelta consapevole insegna
 * a ignorare gli allarmi.
 */
Schedule::command('backup:monitor')
    ->dailyAt('09:00')
    ->when(fn (): bool => config()->boolean('backup.scheduled'))
    ->graceTimeInMinutes(60);

/*
 * I controlli di stato di §16 girano ogni cinque minuti e **salvano** il
 * risultato: l'endpoint `/stato` rilegge l'ultimo esito invece di rieseguire
 * tutto a ogni interrogazione del monitor di uptime.
 *
 * È anche il comando che invia gli allarmi via email, con il freno di un'ora
 * dichiarato in `config/health.php`.
 */
Schedule::command('health:check')
    ->everyFiveMinutes()
    ->withoutOverlapping()
    /*
     * Anche a sito chiuso: un rilascio che si ferma dopo le migrazioni lascia
     * il sito in manutenzione, e in manutenzione lo scheduler salta tutto ciò
     * che non lo chiede esplicitamente. Senza questa riga il guasto che tiene
     * il sito in 503 era anche l'unico di cui nessuno veniva avvisato
     * (`App\Support\Health\MaintenanceModeCheck`).
     */
    ->evenInMaintenanceMode();

/*
 * `storage/logs` non cresce più da sola: di notte si accorciano i due file su
 * cui il cron accoda con `>>` e si cancellano i log giornalieri scaduti. Le
 * soglie stanno in `config/operations.php`.
 */
Schedule::command('logs:prune')
    ->dailyAt('04:35')
    ->withoutOverlapping();

/*
 * Il battito della coda: un lavoro che scrive l'ora in cui il worker lo ha
 * raccolto. È ciò che permette a `QueueCheck` di distinguere una coda vuota da
 * un worker morto — con il solo conteggio delle righe in attesa, una giornata
 * tranquilla e un worker spento si somigliano (§16, «alert su queue bloccata»).
 */
Schedule::command('health:queue-check-heartbeat')
    ->everyMinute()
    ->withoutOverlapping()
    ->doNotMonitor();

/*
 * Il battito dello scheduler stesso, per il controllo «ultima esecuzione dello
 * scheduler». Se il cron di sistema si ferma, questo battito non viene più
 * scritto e invecchia: è il solo modo che ha un sistema di accorgersi che il
 * suo orologio si è fermato, perché ogni altro controllo dipende dallo stesso
 * cron e tacerebbe insieme a lui.
 *
 * I due battiti sono gli unici comandi **fuori** dalla sorveglianza di
 * `schedule-monitor`: girano ogni minuto e scriverebbero da soli due terzi
 * dello storico, per dire una cosa che `ScheduleCheck` e `QueueCheck` già
 * dicono meglio. Sorvegliare il sorvegliante costa e non aggiunge nulla.
 */
Schedule::command('health:schedule-check-heartbeat')
    ->everyMinute()
    /* Il cron è vivo anche a sito chiuso, e ora che `health:check` gira in
       manutenzione il battito deve continuare: fermo, farebbe dire al
       controllo «lo scheduler si è fermato» tre minuti dopo ogni `down`. */
    ->evenInMaintenanceMode()
    ->doNotMonitor();

/*
 * `spatie/laravel-schedule-monitor` allinea il registro allo scheduler: senza,
 * un comando aggiunto qui sopra resta fuori dalla sorveglianza fino al
 * rilascio successivo, ed è invisibile proprio nei giorni in cui è più
 * probabile che non funzioni.
 *
 * `docs/RUNBOOK.md` lo fa girare anche a ogni rilascio; qui è la rete di
 * sicurezza per il caso in cui quel passaggio venga saltato.
 */
Schedule::command('schedule-monitor:sync')
    ->dailyAt('03:05');

/*
 * Lo storico del monitor (`monitored_scheduled_task_log_items`) cresce di una
 * riga per ogni avvio e per ogni fine di ogni comando: con un comando ogni
 * minuto sono tre milioni di righe l'anno. La conservazione è dichiarata in
 * `config/schedule-monitor.php`.
 */
Schedule::command('model:prune', [
    '--model' => MonitoredScheduledTaskLogItem::class,
])->daily();

Schedule::command('model:prune', [
    '--model' => MobileAuthChallenge::class,
])->daily()->doNotMonitor();

// Gli inviti al personale di ingresso rimasti senza risposta (D67).
Schedule::command('model:prune', [
    '--model' => CheckinStaffInvitation::class,
])->daily()->doNotMonitor();

/*
 * Lo storico dei controlli di salute dichiara cinque giorni
 * (`config/health.php`, `keep_history_for_days`), ma la conservazione la
 * applica solo `model:prune`: senza questa riga la tabella è cresciuta di un
 * milione e mezzo di byte al giorno dal 31 agosto 2026, sulla quota già piena.
 */
Schedule::command('model:prune', [
    '--model' => HealthCheckResultHistoryItem::class,
])->daily()->doNotMonitor();

// I job falliti servono per capire un guasto, non come archivio: dopo trenta giorni non dicono più niente.
Schedule::command('queue:prune-failed', ['--hours' => 24 * 30])->daily()->doNotMonitor();

Schedule::command('model:prune', ['--model' => WhatsappChallenge::class])
    ->daily()->doNotMonitor();

// Le ricerche senza risultati cercate una volta o due e poi dimenticate: la soglia sta in `SearchMiss::prunable()`.
Schedule::command('model:prune', ['--model' => SearchMiss::class])
    ->daily()->doNotMonitor();

// Le impronte trattenute per i sospesi cancellati scadono dopo il periodo dell'informativa (issue #104).
Schedule::command('community:prune-fingerprints')->daily();

if (class_exists(Telescope::class)) {
    Schedule::command('telescope:prune --hours=48')->daily()->doNotMonitor();
}

/*
 * **Il rilascio si controlla da se'.**
 *
 * L'integrazione continua chiama anche `POST /rilascio`, che quando arriva da'
 * l'aggiornamento immediato — ma non e' garantito che arrivi: questo host non
 * accetta connessioni dal runner ne' sulla 22 ne' sulla 443, e il firewall e'
 * dell'hosting, non nostro. Un rilascio che dipende da una porta in entrata su
 * una macchina condivisa e' un rilascio che un giorno smette senza preavviso.
 *
 * Qui invece e' il server a chiedere, e non serve che nessuno lo raggiunga.
 * `--if-behind` fa il lavoro solo quando c'e' davvero qualcosa di nuovo E gli
 * asset di quel commit sono gia' stati pubblicati: negli altri casi costa un
 * `git fetch` e finisce li.
 *
 * Cinque minuti sono il ritardo massimo fra un push e il sito aggiornato.
 */
Schedule::command('deploy:pull --if-behind')
    ->everyFiveMinutes()
    ->withoutOverlapping(30)
    ->runInBackground();

/*
 * Il riepilogo settimanale ai committenti delle campagne.
 *
 * **Lunedi' mattina e non domenica sera.** Copre la settimana appena chiusa, e
 * chi lo riceve deve poterci fare qualcosa: un messaggio che arriva di
 * domenica alle 22 viene letto lunedi' in mezzo a tutto il resto, e quel
 * «come sta andando» diventa una riga fra cinquanta.
 *
 * `advertiser_email` veniva raccolta e non usata da nessuna parte: ogni
 * rapporto era un lavoro a mano, e con cinque clienti sarebbe diventato il
 * motivo per non prenderne altri.
 */
Schedule::command('sponsorships:report')
    ->weeklyOn(1, '08:30')
    ->withoutOverlapping()
    ->graceTimeInMinutes(120);

Schedule::call(function (): void {
    SponsorshipGrant::active()->each(function ($grant): void {
        app(GrantCampaigns::class)->sync($grant);
    });
})->name('sponsorship-grants:sync')->everyMinute()->withoutOverlapping(10);

/*
 * Il piano di consegna delle sponsorizzazioni, subito dopo la sincronizzazione
 * delle abilitazioni: chi può comparire adesso e con quale quota, per città e
 * collocazione. Le pagine lo leggono dalla cache; se il cron salta, un piano
 * più vecchio di due minuti lo ricostruisce chi serve la pagina.
 */
Schedule::command('sponsorships:plan')
    ->everyMinute()
    ->withoutOverlapping(5);

/* I numeri casuali dei gettoni oltre sei ore e gli aggregati orari oltre
   settanta giorni (D70): servono solo alla deduplica e alla previsione. */
Schedule::command('sponsorships:prune')
    ->hourly()
    ->withoutOverlapping(30);

/* Ogni mattina alle 7 ora di Roma la redazione vede nel pannello le unità in
   ritardo o a rischio (D70), una volta al giorno e non di più: il comando
   controlla da sé se l'avviso di oggi è già partito. */
Schedule::command('sponsorships:pacing-check')
    ->dailyAt('07:00')
    ->timezone('Europe/Rome')
    ->withoutOverlapping(30);

/*
 * Il rapporto del mese arriva il primo del mese, di mattina: chi gestisce un
 * locale legge la posta prima di aprire, e un rapporto che arriva la sera di
 * domenica viene letto lunedì comunque, ma con un giorno di ritardo.
 */
Schedule::command('venues:monthly-report')
    ->monthlyOn(1, '08:00')
    ->withoutOverlapping()
    ->graceTimeInMinutes(120);

Schedule::command('events:publish-due')->everyMinute()->withoutOverlapping(10);

Schedule::call(function (): void {
    User::withTrashed()->where('location_expires_at', '<=', now())
        ->update(['remembered_location' => null, 'location_expires_at' => null, 'location_lat' => null, 'location_lng' => null]);
})->name('locations:expire')->daily()->withoutOverlapping();

Schedule::command('carpool:maintain')->everyMinute()->withoutOverlapping(5);

Schedule::command('carpool:purge')->dailyAt('03:40')->withoutOverlapping(60);
