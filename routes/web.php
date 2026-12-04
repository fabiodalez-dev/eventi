<?php

declare(strict_types=1);

use App\Http\Controllers\RememberedLocationController;
use App\Http\Controllers\Web\ConsentController;
use App\Http\Controllers\Web\ContactEmailConfirmationController;
use App\Http\Controllers\Web\ContentMetricController;
use App\Http\Controllers\Web\DeployController;
use App\Http\Controllers\Web\EventController;
use App\Http\Controllers\Web\EventShareController;
use App\Http\Controllers\Web\ImpersonationController;
use App\Http\Controllers\Web\MetaOAuthController;
use App\Http\Controllers\Web\PageController;
use App\Http\Controllers\Web\ReleaseStatusController;
use App\Http\Controllers\Web\SeoController;
use App\Http\Controllers\Web\SocialDownloadController;
use App\Http\Controllers\Web\SponsorshipMetricController;
use App\Http\Controllers\Web\SponsorshipOpportunityController;
use App\Http\Controllers\Web\StaticPageController;
use App\Http\Controllers\Web\StripeWebhookController;
use App\Http\Controllers\Web\WebManifestController;
use App\Http\Controllers\Web\WidgetController;
use App\Http\Middleware\AuthenticateWebSession;
use App\Http\Middleware\PersonalizeDiscovery;
use App\Http\Middleware\RequiresOpsToken;
use App\Http\Middleware\ResolveCity;
use App\Models\EventOccurrence;
use Illuminate\Cookie\Middleware\AddQueuedCookiesToResponse;
use Illuminate\Cookie\Middleware\EncryptCookies;
use Illuminate\Foundation\Http\Middleware\PreventRequestForgery;
use Illuminate\Http\Request;
use Illuminate\Session\Middleware\StartSession;
use Illuminate\Support\Facades\Route;
use Illuminate\View\Middleware\ShareErrorsFromSession;
use Spatie\Health\Http\Controllers\HealthCheckJsonResultsController;
use Spatie\Health\Http\Controllers\SimpleHealthCheckController;

/*
 * Il wizard di installazione (D42). Sta **in testa** a tutto: il gruppo
 * `/{city}` più sotto accetta qualunque segmento minuscolo, `installazione`
 * compreso, e registrato dopo verrebbe risolto come una città inesistente.
 */
Route::group([], base_path('routes/installer.php'));

Route::get('/posizione-ricordata', [RememberedLocationController::class, 'show'])->name('location.show');
Route::post('/posizione-ricordata', [RememberedLocationController::class, 'store'])->middleware('throttle:30,1,remembered-location')->name('location.store');
Route::delete('/posizione-ricordata', [RememberedLocationController::class, 'destroy'])->name('location.destroy');

Route::get('/app/auth/magic', function () {
    return response()->view('account.mobile-magic-link')
        ->header('Cache-Control', 'no-store, private')
        ->header('Referrer-Policy', 'no-referrer')
        ->header('X-Robots-Tag', 'noindex, nofollow');
})->name('app.magic-link');

/*
 * Il ritorno da Stripe per le sponsorizzazioni pagate dall'app (P6): un App
 * Link che riapre l'app sulla schermata delle sponsorizzazioni; se il browser
 * lo mostra lo stesso, la pagina ha il pulsante «Torna all'app». Non tocca
 * l'ordine: lo riconcilia l'app con il suo token.
 */
Route::get('/app/sponsorizzazioni/ritorno', function (Request $request) {
    $subject = $request->query('subject');
    $id = $request->query('id');
    $order = $request->query('order');
    $valid = in_array($subject, ['venue', 'organizer'], true)
        && is_string($id) && preg_match('/^[1-9][0-9]{0,17}$/', $id) === 1
        && is_string($order) && preg_match('/^[1-9][0-9]{0,17}$/', $order) === 1;
    $cancelled = $request->boolean('cancelled');
    $intent = null;
    if ($valid) {
        $base = parse_url((string) config('app.url'));
        $query = http_build_query(array_filter(['subject' => $subject, 'id' => $id, 'order' => $order, 'cancelled' => $cancelled ? '1' : null]));
        $intent = 'intent://'.($base['host'] ?? 'localhost').(isset($base['port']) ? ':'.$base['port'] : '').'/app/sponsorizzazioni/ritorno?'.$query
            .'#Intent;scheme='.($base['scheme'] ?? 'https').';package='.config('account.android_package')
            .';S.browser_fallback_url='.rawurlencode(url('/')).';end';
    }

    return response()->view('sponsorships.app-return', ['intent' => $intent, 'cancelled' => $cancelled])
        ->header('Cache-Control', 'no-store, private')
        ->header('Referrer-Policy', 'no-referrer')
        ->header('X-Robots-Tag', 'noindex, nofollow');
})->name('app.sponsorship-return');

/*
 * La conferma del recapito del modulo contatti (doppio opt-in). Sta prima del
 * gruppo `/{city}`, come il resto delle rotte senza città. La GET mostra solo
 * il pulsante; conferma il POST verso lo stesso indirizzo firmato.
 */
Route::get('/conferma-recapito/{type}/{id}', [ContactEmailConfirmationController::class, 'show'])
    ->whereIn('type', ['venues', 'organizers'])->whereNumber('id')->middleware(['signed', 'throttle:30,1,contact-email-confirm'])->name('contact-email.confirm');
Route::post('/conferma-recapito/{type}/{id}', [ContactEmailConfirmationController::class, 'store'])
    ->whereIn('type', ['venues', 'organizers'])->whereNumber('id')->middleware(['signed', 'throttle:30,1,contact-email-confirm'])->name('contact-email.confirm.store');

Route::get('/release-status', ReleaseStatusController::class)->name('ops.release');

/*
 * La pagina campione delle pagine di servizio: tutti i componenti in una
 * pagina. Esiste solo in sviluppo e nei test — in produzione la rotta non è
 * nemmeno registrata, quindi risponde 404 come qualunque indirizzo inventato.
 */
if (app()->environment('local', 'testing')) {
    Route::get('/_design/servizio', function () {
        $upcoming = EventOccurrence::query()
            ->with(['event.media', 'event.venue', 'venue'])
            ->where('starts_at', '>=', now())
            ->orderBy('starts_at');

        return view('design.servizio', [
            'occurrences' => (clone $upcoming)->limit(3)->get(),
            'withoutPoster' => (clone $upcoming)->whereDoesntHave('event.media')->whereHas('event', fn ($event) => $event->whereNull('poster'))->first(),
        ]);
    })->name('design.service');
}

/*
 * Il webhook di Stripe (§sponsorizzazioni): nessuna sessione, nessun CSRF —
 * la firma nell'intestazione e' l'unica autenticazione, e la verifica
 * `StripeWebhookSignature`.
 */
Route::post('/webhooks/stripe', StripeWebhookController::class)
    ->withoutMiddleware([StartSession::class, AddQueuedCookiesToResponse::class, ShareErrorsFromSession::class, PreventRequestForgery::class,
        AuthenticateWebSession::class])
    ->name('webhooks.stripe');

Route::get('/s/{code}', [EventShareController::class, 'open'])
    ->where('code', '[A-Za-z0-9]{7}')
    ->withoutMiddleware([StartSession::class, AddQueuedCookiesToResponse::class, ShareErrorsFromSession::class, PreventRequestForgery::class,
        AuthenticateWebSession::class])
    ->name('event-shares.open');
Route::get('/s/{code}/qr.svg', [EventShareController::class, 'qr'])
    ->where('code', '[A-Za-z0-9]{7}')
    ->withoutMiddleware([StartSession::class, AddQueuedCookiesToResponse::class, ShareErrorsFromSession::class, PreventRequestForgery::class,
        AuthenticateWebSession::class])
    ->name('event-shares.qr');

/*
 * Le due richieste leggere delle pagine statiche (issue #160,
 * `StaticPageController`). I frammenti senza sessione e senza cookie, come
 * `/s/{code}`: chi li chiede è una pagina servita a tutti, e ogni chiamata
 * scriverebbe altrimenti una sessione per niente. Il token, al contrario,
 * vale solo con la sessione.
 */
Route::get('/pagina/frammenti', [StaticPageController::class, 'fragments'])
    ->middleware('throttle:240,1,static-page-fragments')
    ->withoutMiddleware([StartSession::class, AddQueuedCookiesToResponse::class, ShareErrorsFromSession::class, PreventRequestForgery::class,
        AuthenticateWebSession::class])
    ->name('static-pages.fragments');
Route::get('/sessione/token', [StaticPageController::class, 'token'])
    ->middleware('throttle:60,1,static-page-token')
    ->name('static-pages.token');
Route::post('/s/{code}/share', [EventShareController::class, 'share'])
    ->where('code', '[A-Za-z0-9]{7}')->middleware('throttle:60,1,event-share-actions')->name('event-shares.share');

/*
 * Le rotte del sito pubblico stanno in routes/public.php e sono registrate due
 * volte: senza prefisso per la città predefinita e sotto `/{city}` per tutte le
 * altre (§11.1). Il secondo gruppo arriva per ultimo, così `/eventi` resta la
 * rotta della città predefinita e non viene letto come "città eventi".
 */
Route::middleware(PersonalizeDiscovery::class)->group(base_path('routes/public.php'));

/*
 * Account, salvataggi e feed (§15). Stanno fuori dai gruppi del sito pubblico
 * perché non appartengono a una città, e prima del gruppo con il prefisso
 * `/{city}` perché `/accedi` è un indirizzo, non una città che si chiama
 * "accedi".
 */
Route::group([], base_path('routes/account.php'));
Route::group([], base_path('routes/community.php'));
Route::group([], base_path('routes/carpool.php'));
Route::post('/misure/{type}/{id}', ContentMetricController::class)
    ->whereIn('type', ['event', 'venue', 'organizer'])->whereNumber('id')
    ->middleware(['signed:relative', 'throttle:60,1,content-metrics'])->name('content.metrics');
Route::get('/anteprima-evento/{event}', [EventController::class, 'preview'])->middleware('auth')->name('events.preview');
Route::group([], base_path('routes/ticketing.php'));
Route::get('/social/grafiche/{batch}/{index}.jpg', [SocialDownloadController::class, 'image'])->middleware('signed')->whereNumber('index')->name('social.image');
Route::get('/social/download/{batch}', [SocialDownloadController::class, 'zip'])->middleware('auth')->name('social.zip');
Route::get('/social/anteprima/{occurrence}', [SocialDownloadController::class, 'preview'])->middleware(['auth', 'throttle:120,1,social-preview'])->name('social.preview');

/*
 * Lo stato del sistema (§16: monitoring su endpoint **protetto** per l'uptime
 * monitor). Fuori dai gruppi del sito pubblico: non appartiene a una città, e
 * non deve passare da `ResolveCity` — un controllo di stato che dipende dallo
 * stato del database sarebbe cieco proprio quando serve.
 *
 * `/stato` risponde JSON, con 503 quando un controllo è rosso: è ciò che un
 * monitor di uptime capisce senza leggere il corpo. `/stato/completo` porta
 * l'esito di ciascun controllo, per chi sta cercando quale.
 *
 * Sessione, cookie e protezione CSRF sono tolti di proposito: chi interroga
 * questo indirizzo è un programma con una chiave, non un browser con una
 * sessione, e ogni chiamata scriverebbe altrimenti un file di sessione.
 */
Route::middleware(RequiresOpsToken::class)
    ->withoutMiddleware([
        EncryptCookies::class,
        AddQueuedCookiesToResponse::class,
        StartSession::class,
        ShareErrorsFromSession::class,
        PreventRequestForgery::class,
    ])
    ->group(function (): void {
        Route::get('/stato', SimpleHealthCheckController::class)->name('ops.health');

        Route::get('/stato/completo', HealthCheckJsonResultsController::class)->name('ops.health.details');

        /*
         * Il segnale di rilascio (vedi `DeployController`).
         *
         * Sta con le rotte operative perche' condivide il segreto di `/stato`
         * e la stessa regola: senza segreto configurato non esiste. Il limite
         * di frequenza e' stretto — un rilascio al minuto e' gia' piu' di
         * quanto abbia senso — e serve a contenere il costo di chi provasse a
         * indovinare il segreto: ogni tentativo sbagliato riceve comunque 404,
         * ma senza tetto potrebbe provarne molti.
         */
        Route::post('/rilascio', DeployController::class)
            ->middleware('throttle:6,1,ops-deploy')
            ->name('ops.deploy');
    });

Route::prefix('{city}')
    ->where(['city' => '[a-z][a-z0-9-]*'])
    ->middleware([ResolveCity::class, PersonalizeDiscovery::class])
    ->name('city.')
    ->group(base_path('routes/public.php'));

/*
 * Mappa del sito e robots (§12.2). Stanno fuori dai gruppi del sito pubblico
 * perché un motore di ricerca cerca `/sitemap.xml` e `/robots.txt` alla radice
 * del dominio e in nessun altro posto: `/padova/robots.txt` non lo leggerebbe
 * nessuno.
 *
 * `robots.txt` è una rotta e non il file statico che stava in `public/`:
 * la riga `Sitemap:` vuole un indirizzo assoluto, e un file scritto a mano lo
 * congelerebbe al dominio di quando è stato scritto.
 */
Route::get('/sitemap.xml', [SeoController::class, 'index'])->name('sitemap.index');

Route::get('/sitemap-{section}-{page}.xml', [SeoController::class, 'section'])
    ->where('section', '[a-z]+')
    ->whereNumber('page')
    ->name('sitemap.section');

Route::get('/robots.txt', [SeoController::class, 'robots'])->name('robots');

/*
 * `llms.txt` (proposta llmstxt.org): lo stesso indirizzo fisso alla radice,
 * cercato dagli assistenti che leggono il web. Dice cosa c'è nel sito con
 * parole, dove la mappa dice solo dove sono le pagine.
 */
Route::get('/llms.txt', [SeoController::class, 'llms'])->name('llms');

/*
 * Il manifesto dell'applicazione web (§15.6). Sta con la mappa del sito e il
 * `robots.txt`, e per la stessa ragione: appartiene al dominio, non a una
 * città, e vuole indirizzi assoluti che dipendono da dove gira il sito.
 */
Route::get('/site.webmanifest', WebManifestController::class)->name('webmanifest');

/*
 * Il widget incorporabile (§11.10) sta fuori dai gruppi del sito pubblico:
 * lo slug del locale è unico in tutto il sistema (D12) e il riquadro parla
 * della città di quel locale, non di quella che sta guardando chi incorpora.
 * Un solo indirizzo, così il codice da incollare resta valido per sempre.
 *
 * Sessione e cookie sono tolti di proposito: il riquadro non ha niente da
 * ricordare, e chi lo incorpora non deve ritrovarsi cookie di terze parti sulla
 * propria pagina per aver mostrato le date del proprio locale.
 */
Route::get('/widget/{venue}', WidgetController::class)
    ->withoutMiddleware([
        EncryptCookies::class,
        AddQueuedCookiesToResponse::class,
        StartSession::class,
        ShareErrorsFromSession::class,
        PreventRequestForgery::class,
    ])
    ->name('widget.show');

/*
 * Impersonificazione (§9.2). Autenticazione e permesso li verifica il
 * controller, che rimanda all'accesso del pannello di redazione: il sito
 * pubblico non ha ancora una rotta `login`, e il middleware `auth` la darebbe
 * per scontata.
 *
 * L'uscita è dichiarata prima dell'ingresso, altrimenti "interrompi" finirebbe
 * nel segnaposto `{user}`. Entrambe stanno fuori dai gruppi del sito pubblico:
 * non appartengono a una città.
 */
/*
 * L'ingresso accetta solo collegamenti firmati: è un GET, e un GET lo apre
 * anche un link in una pagina qualunque, con il cookie `SameSite=Lax` al
 * seguito. Senza firma, un collegamento confezionato ad arte avrebbe cambiato
 * identita' a chi lo clicca.
 *
 * L'uscita è un POST con il token CSRF, dal pulsante della fascia. Da GET
 * firmato valeva per sempre e per chiunque, con lo stesso indirizzo: una
 * pagina esterna, o uno script nella pagina, poteva chiudere
 * l'impersonificazione e riportare la sessione all'amministratore.
 */
Route::post('/impersona/interrompi', [ImpersonationController::class, 'stop'])
    ->name('impersonate.stop');

Route::get('/impersona/{user}', [ImpersonationController::class, 'start'])
    ->whereNumber('user')
    ->middleware('signed')
    ->name('impersonate.start');

/*
 * Le pagine redazionali di §11.1 e §16: informativa privacy, cookie policy,
 * termini, chi siamo, contatti.
 *
 * Stanno fuori dai due gruppi del sito pubblico per la stessa ragione della
 * mappa del sito: appartengono al dominio, non a una città. Un'informativa
 * privacy per provincia non esiste, e `/padova/pagine/privacy` sarebbe lo
 * stesso testo a un secondo indirizzo — cioè un doppione offerto all'indice.
 */
Route::get('/pagine/{slug}', [PageController::class, 'show'])
    ->where('slug', '[a-z0-9][a-z0-9-]*')
    ->name('pages.show');

/*
 * Il consenso (§16). Fuori dalle città come le pagine legali: la scelta vale
 * per il sito intero.
 *
 * Il limite di frequenza c'è perché questa rotta scrive una riga di registro a
 * ogni chiamata, e una rotta che scrive senza autenticazione è una rotta che
 * qualcuno prima o poi prova a riempire.
 */
Route::post('/consenso', [ConsentController::class, 'store'])
    ->middleware('throttle:consent')
    ->name('consent.store');

Route::delete('/consenso', [ConsentController::class, 'destroy'])
    ->middleware('throttle:consent')
    ->name('consent.destroy');

/*
 * Le misure di una campagna sponsorizzata (§sponsorizzazioni).
 *
 * Sta fra le rotte web e non sotto `/api/v1` di proposito: l'API pubblica e'
 * di sola lettura per decisione del committente, e un test lo verifica
 * enumerando le rotte registrate. Questa scrive — un contatore — e quindi il
 * suo posto e' qui, dove c'e' gia' la sessione e la protezione contro le
 * richieste da altri siti.
 *
 * Ogni misura porta il gettone usa e getta della card (`X-Impression-Token`):
 * senza, la rotta risponde 204 e non conta (il controller spiega perché).
 */
Route::post('/sponsorizzazioni/{sponsorship}/{metric}', SponsorshipMetricController::class)
    ->whereIn('metric', ['impressions', 'clicks'])
    /*
     * Un limitatore suo, e non quello del consenso: questa rotta scatta a ogni
     * card sponsorizzata che entra nello schermo, mentre il consenso si da'
     * una volta. Sono due tetti diversi perche' proteggono da due cose diverse
     * — questo dagli abusi grossolani, quello dentro il controller
     * dall'ingrossare UNA campagna, che e' il gesto che finisce in fattura.
     */
    ->middleware('throttle:sponsorship-metrics')
    ->name('sponsorships.metric');

/*
 * Il segnale di occasione: uno spazio sponsorizzabile visto mentre mostrava il
 * contenuto redazionale. Conta solo il traffico dello spazio, per sapere quante
 * visualizzazioni si possono vendere; nessuna campagna e nessun dato sulla
 * persona. Stesso limitatore delle misure, più il tetto suo nel controller.
 */
Route::post('/sponsorizzazioni/occasione', SponsorshipOpportunityController::class)
    ->middleware('throttle:sponsorship-metrics')
    ->name('sponsorships.opportunity');

Route::middleware(['auth', 'throttle:20,1,social-meta'])->prefix('social/meta')->name('social.meta.')->group(function (): void {
    Route::get('/collega', [MetaOAuthController::class, 'connect'])->name('connect');
    Route::get('/callback', [MetaOAuthController::class, 'callback'])->name('callback');
    Route::get('/pagine', [MetaOAuthController::class, 'pages'])->name('pages');
    Route::post('/pagine', [MetaOAuthController::class, 'select'])->name('select');
});
