<?php

declare(strict_types=1);

namespace App\Http\Middleware;

use App\Services\Cache\FrontendCacheConfiguration;
use App\Services\Cache\StaticPages;
use App\Services\RememberedLocation;
use App\Services\Sponsorship\Delivery\ImpressionToken;
use App\Services\Sponsorship\SponsorSlots;
use App\Support\Consent;
use App\Support\ContentVersion;
use App\Support\Csp;
use App\Support\CurrentCity;
use App\Support\Sponsorship\ActiveGrants;
use App\View\Components\HomeNextEvent;
use App\View\Components\LiveNow;
use Closure;
use Illuminate\Http\Request;
use Illuminate\Http\Response as IlluminateResponse;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Cache;
use Symfony\Component\HttpFoundation\Response;
use Throwable;

/**
 * La full-page cache di §12.3: **scheletro** della pagina iniziale, di
 * "stasera", del weekend, delle categorie e dei locali attivi, per almeno trenta
 * minuti, invalidata alla pubblicazione di un evento.
 *
 * ## Perché "scheletro" è la parola importante
 *
 * §12.3 avverte del conflitto: una finestra mobile di tre ore ("inizia tra
 * poco") non può stare dentro una pagina in cache — o la pagina è in cache e
 * la sezione mente, o la sezione è giusta e il TTFB crolla. Per questo la
 * copia contiene un segnaposto: "In corso" e "Inizia tra poco" vengono
 * renderizzati di nuovo su ogni risposta, mentre tutto il resto rimane nello
 * scheletro conservato per almeno trenta minuti.
 *
 * ## Le due cose che una pagina in cache non può portarsi dietro
 *
 * 1. **Il token CSRF.** Sta nell'intestazione di ogni pagina e vale per una
 *    sessione sola: servito a un altro visitatore, ogni suo invio sarebbe un
 *    419. Nella copia in cache viene sostituito da un segnaposto e rimesso al
 *    volo su ogni risposta. Il token è una stringa casuale di quaranta
 *    caratteri: non si scambia per niente altro nel documento.
 * 2. **Chi sta guardando.** Una pagina di chi ha una sessione autenticata
 *    parla di lui — i suoi salvataggi, il suo nome. Non entra in cache e non
 *    viene servita dalla cache. Stessa cosa per una pagina che porta un
 *    messaggio di conferma appena lasciato in sessione.
 *
 * Le intestazioni non si conservano: si conserva il corpo. È ciò che evita di
 * riemettere a un visitatore il cookie di sessione di un altro — l'errore che
 * trasforma una cache in una falla.
 *
 * ## Le copie statiche (issue #160)
 *
 * Con `PAGE_CACHE_STATIC` accesa, lo scheletro conservato qui si scrive
 * anche come file HTML che il web server serve senza PHP
 * (`App\Services\Cache\StaticPages`). Questa classe resta la sola a decidere
 * che cosa si conserva e per chi: le copie statiche nascono solo dalle
 * pagine che passano di qui.
 */
final class CachePage
{
    /**
     * Il segnaposto che prende il posto del token CSRF nella copia salvata.
     */
    private const CSRF_PLACEHOLDER = '@@csrf-token@@';

    /**
     * Il segnaposto del nonce della CSP (§16).
     *
     * Stesso problema del token CSRF e stessa soluzione: il numero vale per
     * **una** risposta, e la copia salvata verrà servita ad altre. Congelarlo
     * nella copia significherebbe mandare a tutti una pagina i cui script
     * dichiarano un numero che non è quello dell'intestazione — cioè, in
     * pratica, una pagina senza JavaScript.
     */
    private const NONCE_PLACEHOLDER = '@@csp-nonce@@';

    /** The time-sensitive homepage fragment is rendered afresh on every hit. */
    private const LIVE_NOW_PLACEHOLDER = '@@live-now@@';

    /** Il prossimo evento accanto al calendario: stesso motivo, frammento a parte. */
    private const HOME_NEXT_PLACEHOLDER = '@@home-next@@';

    /** Uno dei quattro segnaposto qui sopra, già presente nella pagina prima che li metta io. */
    private const FORGED_PLACEHOLDER = '/@@(?=(?:csrf-token|csp-nonce|live-now|home-next)@@)/';

    /**
     * L'attributo della richiesta che dice al controller «questa pagina sta
     * per finire in cache»: card della home e cima dell'elenco allora non si
     * scelgono lì ma diventano buchi, riempiti qui a ogni risposta
     * (`SponsorSlots`).
     */
    public const STORING = 'page_cache.storing';

    public function handle(Request $request, Closure $next): Response
    {
        app(FrontendCacheConfiguration::class)->apply();
        if (! $this->isCacheable($request)) {
            return $next($request);
        }

        $key = $this->key($request);
        try {
            $cached = Cache::store(config('page_cache.store') ?: null)->get($key);
        } catch (Throwable $exception) {
            report($exception);

            return $next($request);
        }

        /* La generazione delle copie statiche si legge prima di disegnare:
           se cambia mentre si disegna, la copia non si scrive. */
        $static = $this->staticGeneration($request, is_string($cached));

        if (is_string($cached)) {
            $skeleton = $this->decompress($cached);
            $this->writeStatic($request, $skeleton, $static, overwrite: false);

            return response($this->restore($skeleton), 200)
                ->header('Content-Type', 'text/html; charset=utf-8')
                ->header('X-Page-Cache', 'hit');
        }

        $request->attributes->set(self::STORING, true);
        $response = $next($request);
        $drawn = $response->getContent();

        if ($this->isCacheable($request) && $this->isStorable($response)) {
            $skeleton = null;

            try {
                $skeleton = $this->depersonalise((string) $response->getContent());
                $store = Cache::store(config('page_cache.store') ?: null);
                Cache::lock('page-cache-index-lock', 10)->block(3, function () use ($store, $key, $skeleton): void {
                    $keys = $store->get('page-cache-index', []);
                    $keys = is_array($keys) ? array_values(array_filter($keys, static fn ($item): bool => is_string($item) && $item !== $key)) : [];
                    $keys[] = $key;
                    while (count($keys) > config()->integer('page_cache.max_entries')) {
                        $store->forget(array_shift($keys));
                    }
                    $store->put($key, $this->compress($skeleton), now()->addMinutes(config()->integer('page_cache.ttl_minutes')));
                    $store->forever('page-cache-index', $keys);
                });
            } catch (Throwable $exception) {
                report($exception);
            }

            /* Una pagina appena disegnata sostituisce la copia statica: è il
               giro di `page-cache:warm` che tiene fresche le più viste. */
            if ($skeleton !== null) {
                $this->writeStatic($request, $skeleton, $static, overwrite: true);
            }
        }

        /*
         * Anche la risposta che ha riempito la cache riceve le sponsorizzazioni
         * dal buco, come le successive: la griglia disegnata è intera, e la
         * data promossa la toglie il riempimento. Vale anche quando alla fine
         * la pagina non si è potuta salvare.
         */
        if (is_string($drawn) && SponsorSlots::present($drawn)) {
            /* `setContent()` di Laravel sostituirebbe anche la vista di
               partenza: la si rimette, così chi la ispeziona (i test) vede
               ancora i dati che il controller le ha passato. */
            $view = $response instanceof IlluminateResponse ? $response->original : null;
            $response->setContent(ImpressionToken::fillPlaceholders(app(SponsorSlots::class)->fill(SponsorSlots::extract($drawn))));

            if ($response instanceof IlluminateResponse && $view !== null) {
                $response->original = $view;
            }
        }

        $response->headers->set('X-Page-Cache', 'miss');

        return $response;
    }

    /**
     * La città e la generazione delle copie statiche per questa richiesta, o
     * `null` se la richiesta non avrà copia (`StaticPages::target()`).
     *
     * @return array{city: int, generation: string}|null
     */
    private function staticGeneration(Request $request, bool $hit): ?array
    {
        if (! StaticPages::active()) {
            return null;
        }

        try {
            $target = app(StaticPages::class)->target($request);

            /* Servita dalla cache e con la copia già scritta: niente da fare,
               e niente impronta da calcolare. */
            if ($target === null || ($hit && app(StaticPages::class)->exists($target))) {
                return null;
            }

            $city = app(CurrentCity::class)->get();
            $cityId = $city === null ? 0 : (int) $city->getKey();

            return ['city' => $cityId, 'generation' => app(StaticPages::class)->generation($cityId)];
        } catch (Throwable $exception) {
            report($exception);

            return null;
        }
    }

    /**
     * Scrive la copia statica. Un errore — disco pieno, permessi, una pagina
     * che non si sa rendere statica — non tocca mai la risposta: la pagina
     * resta a PHP come prima.
     *
     * @param  array{city: int, generation: string}|null  $static
     */
    private function writeStatic(Request $request, string $skeleton, ?array $static, bool $overwrite): void
    {
        if ($static === null || $static['city'] < 1) {
            return;
        }

        try {
            app(StaticPages::class)->store($request, $skeleton, $static['city'], $static['generation'], $overwrite);
        } catch (Throwable $exception) {
            report($exception);
        }
    }

    /** Keep file-cache entries small while preserving compatibility with old entries. */
    private function compress(string $content): string
    {
        $compressed = gzencode($content, 6);

        return $compressed === false ? $content : $compressed;
    }

    /** Entries written before compression are plain HTML and remain readable. */
    private function decompress(string $cached): string
    {
        if (! str_starts_with($cached, "\x1f\x8b")) {
            return $cached;
        }

        $content = @gzdecode($cached);

        return $content === false ? $cached : $content;
    }

    /**
     * I soli parametri della query string che entrano nella chiave.
     *
     * Sono i filtri che i controller leggono davvero — quelli di
     * `EventFilterRequest`, quelli di `VenueFilterRequest` e i due nomi di
     * pagina della paginazione. È un elenco di ciò che è **ammesso**, non di
     * ciò che va ignorato, e la differenza non è di stile: un elenco di
     * esclusioni copre `utm_*`, `gclid` e `fbclid` finché qualcuno non inventa
     * il prossimo, mentre un elenco di ammessi copre anche quello.
     *
     * Il motivo è doppio. Il primo è visibile subito: con l'indirizzo intero
     * nella chiave, `/eventi` e `/eventi?utm_source=newsletter` sono due voci
     * distinte, quindi il traffico da newsletter e social — che arriva a
     * ondate, cioè esattamente quando la cache servirebbe — non trova mai
     * niente. Il secondo si vede solo quando è tardi: chiunque può inventare
     * parametri a piacere e generare voci illimitate, e su un disco quasi
     * pieno riempire la cache è un modo per fermare il sito.
     *
     * ## Il guasto che questo elenco ha già avuto una volta
     *
     * Un filtro che cambia i risultati e **non** compare qui produce
     * avvelenamento della cache: `/eventi?budget=0` e `/eventi` diventano la
     * stessa voce, quindi il primo anonimo che passa con quel parametro decide
     * cosa vedono tutti gli altri fino alla scadenza. Era il caso di `budget`,
     * `discovery`, `days` e — aggiunto ieri da un'altra mano — `membership`.
     *
     * L'elenco è pubblico perché `CachePageParametersTest` lo confronta con le
     * regole di `EventFilterRequest` e `VenueFilterRequest`: il prossimo filtro
     * che qualcuno aggiunge senza passare da qui fa fallire un test invece di
     * aprire il buco in silenzio.
     *
     * @var list<string>
     */
    public const QUERY_ALLOWED = [
        'access',
        // La pagina delle recensioni di locali e organizzatori: la leggono i
        // controller e non una FormRequest, ma cambia la pagina quanto un filtro.
        'recensioni',
        'accessible',
        'age',
        'all_dates',
        'stroller',
        'changing_table',
        'kids_area',
        'archivio',
        'nearby_radius',
        'category',
        'date',
        /* Tre valori ammessi (7, 30, 90): la dimensione è limitata. */
        'days',
        'discovery',
        'family',
        'from',
        'lat',
        'lng',
        'membership',
        'municipality',
        'outdoor',
        'page',
        /*
         * L'archivio di un organizzatore (`/organizzatori/{slug}?past=1`).
         * Senza, la scheda e il suo archivio condividerebbero la stessa
         * chiave: chi arriva per secondo riceverebbe l'elenco dell'altro.
         */
        'past',
        'price',
        'radius',
        'sort',
        'tag',
        'time',
        'to',
        'type',
        'venue',
        'zone',
    ];

    /**
     * La chiave. Porta dentro il numero di versione della città
     * (`App\Support\ContentVersion`): alla pubblicazione di un evento tutte le
     * chiavi vecchie diventano irraggiungibili in un colpo solo, senza dover
     * sapere quali pagine quell'evento tocchi — che sono, in generale, tutte.
     *
     * Porta dentro anche la lingua: la stessa pagina in due lingue è due
     * documenti diversi.
     *
     * E porta dentro la scelta sul consenso (§16). Il banner e lo script delle
     * statistiche stanno **dentro** il documento, quindi due persone con scelte
     * diverse non possono ricevere la stessa copia: senza questa parte della
     * chiave, il primo visitatore che accetta riempirebbe la cache di pagine
     * con il contatore acceso e il banner assente, e le servirebbe a chi non ha
     * ancora scelto niente. È un consenso preventivo che diventa un consenso
     * di qualcun altro. Le varianti sono poche — «non ha scelto», «ha
     * accettato», «ha rifiutato» — perché l'identificativo del browser resta
     * fuori di proposito (`Consent::fingerprint()`).
     *
     * Dell'indirizzo prende il percorso e i soli parametri di
     * `QUERY_ALLOWED`, riordinati: due indirizzi che chiedono la stessa cosa
     * scritta in ordine diverso sono la stessa pagina, e devono essere la
     * stessa voce.
     *
     * ## Quanto costa comporla, e perché conta
     *
     * Questo metodo gira **prima** di andare a vedere se la pagina è già
     * pronta, quindi lo pagano anche — soprattutto — le richieste che la
     * trovano. Misurato sul progetto, in locale con il database sulla stessa
     * macchina:
     *
     * ```
     * query delle concessioni attive : 1,59 ms   <- il 90% del totale
     * due hash_file                  : 0,06 ms
     * tre letture di cache           : 0,16 ms
     * ```
     *
     * La `whereHas` sulle concessioni è passata in `App\Support\Sponsorship\ActiveGrants`,
     * che la tiene per la stessa durata della pagina: una interrogazione al
     * periodo di validità per città invece di una per richiesta. Il resto è rimasto dov'era
     * perché costa poco e perché è la parte che deve avere effetto **subito**
     * — la revisione che scrive il pulsante «svuota la cache» del pannello non
     * deve essere recepita senza attendere la scadenza della copia.
     *
     * I due `hash_file` restano: sei centesimi di millisecondo, e l'impronta
     * del contenuto è più solida della data di modifica quando il rilascio
     * avviene per `rsync`, che le date sa preservarle.
     */
    public function key(Request $request): string
    {
        $city = app(CurrentCity::class)->get();
        $cityId = $city === null ? 0 : (int) $city->getKey();
        $appearance = in_array($request->cookie('incitta_appearance'), ['light', 'dark'], true)
            ? $request->cookie('incitta_appearance')
            : 'system';

        return sprintf(
            'pagina:%d:%d:%s:%s:%s:%s',
            $cityId,
            ContentVersion::for($cityId),
            app()->getLocale(),
            app(Consent::class)->fingerprint(),
            $appearance,
            sha1($request->getSchemeAndHttpHost().$this->canonicalUrl($request)
                .now($city->timezone ?? config('app.timezone'))->format('Y-m-d')
                .Cache::get('frontend_cache_revision', '0')
                .(is_file(public_path('build/release.json')) ? hash_file('sha256', public_path('build/release.json')) : '')
                .(is_file(public_path('build/manifest.json')) ? hash_file('sha256', public_path('build/manifest.json')) : '')
                .Cache::get('consent_scripts_revision', '0')
                .ActiveGrants::fingerprint($cityId)),
        );
    }

    /**
     * L'indirizzo ridotto a ciò che cambia davvero la pagina.
     *
     * `access[]=musica&access[]=rampa` e `access=musica,rampa` sono la stessa
     * richiesta scritta in due modi — il primo lo manda il modulo, il secondo
     * lo produce `EventFilters::toQueryString()` — e qui diventano la stessa
     * riga, come già succede più a valle in `EventFilterRequest`.
     */
    private function canonicalUrl(Request $request): string
    {
        $parametri = [];

        foreach (self::QUERY_ALLOWED as $nome) {
            if (! $request->query->has($nome)) {
                continue;
            }

            /* `all_dates` è un interruttore: la mappa guarda solo se è acceso
               (`$request->boolean()`). `?all_dates=1`, `=true`, `=on` sono la
               stessa pagina, e `=zzz` è la pagina senza il parametro: ridotto a
               «1 oppure niente», un valore qualsiasi non apre una voce nuova. */
            if ($nome === 'all_dates') {
                if ($request->boolean('all_dates')) {
                    $parametri[$nome] = '1';
                }

                continue;
            }

            $valore = $request->query->all()[$nome];

            if (is_array($valore)) {
                $valore = implode(',', array_map(
                    static fn (mixed $voce): string => is_scalar($voce) ? (string) $voce : '',
                    $valore,
                ));
            }

            if (! is_scalar($valore)) {
                continue;
            }

            /* Il raggio arriva da un menu con pochi valori, ma nella query
               string è un numero libero: `5`, `5.0` e `5.0000001` sono la
               stessa richiesta e devono essere la stessa voce, altrimenti
               bastano le cifre decimali per moltiplicare le chiavi. */
            $parametri[$nome] = $nome === 'radius' && is_numeric($valore)
                ? (string) round((float) $valore, 1)
                : (string) $valore;
        }

        ksort($parametri);

        return $request->getPathInfo().'?'.http_build_query($parametri);
    }

    /**
     * I valori dei filtri hanno una forma e una dimensione plausibili?
     *
     * Non è una seconda validazione — quella la fanno le FormRequest, più
     * tardi e meglio. È il tetto al numero di **chiavi distinte** che una
     * richiesta può creare: qui non interessa se il valore è giusto, interessa
     * che non sia uno dei miliardi possibili.
     */
    private function hasBoundedFilters(Request $request): bool
    {
        foreach (self::QUERY_ALLOWED as $nome) {
            if (! $request->query->has($nome)) {
                continue;
            }

            $valore = $request->query->all()[$nome];

            if (is_array($valore) && count($valore) > 10) {
                return false;
            }

            foreach (is_array($valore) ? $valore : [$valore] as $singolo) {
                if (! is_scalar($singolo) || mb_strlen((string) $singolo) > 120) {
                    return false;
                }
            }
        }

        /* Cinquanta pagine sono più di quante chiunque ne sfogli, e sono un
           tetto: senza, `?page=` da solo vale un file per ogni intero. */
        $pagina = $request->query->all()['page'] ?? null;

        if ($pagina !== null && (! is_string($pagina) || ! preg_match('/^[1-9][0-9]?$/D', $pagina) || (int) $pagina < 1 || (int) $pagina > 50)) {
            return false;
        }
        $recensioni = $request->query->all()['recensioni'] ?? null;
        if ($recensioni !== null && (! is_string($recensioni) || ! preg_match('/^[1-9][0-9]?$/D', $recensioni))) {
            return false;
        }

        /* Le tre date: se non sono nella forma che il sito produce, la pagina
           si disegna e non si conserva. */
        foreach (['from', 'to'] as $nome) {
            $valore = $request->query->all()[$nome] ?? null;

            if ($valore !== null && (! is_string($valore) || ! $this->isCalendarDay($valore))) {
                return false;
            }
        }

        return true;
    }

    private function isCalendarDay(string $valore): bool
    {
        return preg_match('/^\d{4}-\d{2}-\d{2}$/', $valore) === 1
            && checkdate((int) substr($valore, 5, 2), (int) substr($valore, 8, 2), (int) substr($valore, 0, 4));
    }

    /**
     * Si può leggere dalla cache?
     *
     * @phpstan-impure Session and authentication can change while rendering.
     */
    private function isCacheable(Request $request): bool
    {
        // Booking capacity and sale windows must not be frozen in a full-page cache.
        // Anche con il prefisso della città: `routes/public.php` è montato due
        // volte, la seconda con i nomi `city.*`.
        if ($request->routeIs('events.show', 'events.occurrence', 'city.events.show', 'city.events.occurrence')) {
            return false;
        }
        if (! config()->boolean('page_cache.enabled')) {
            return false;
        }

        if (! $request->isMethod('GET') || $request->ajax() || $request->expectsJson()
            || $request->headers->has('Authorization') || $request->has('signature')) {
            return false;
        }

        if (Auth::check()) {
            return false;
        }

        /*
         * "Vicino a me" (§11.7) mette latitudine e longitudine nella query
         * string: sono indirizzi diversi a ogni metro percorso, quindi chiavi
         * diverse a ogni richiesta. Salvarli riempirebbe la cache di voci che
         * nessuno rileggerà mai — la stessa trappola dell'arrotondamento al
         * quarto d'ora, vista da un'altra parte. Anche il rettangolo `bbox`
         * della mappa cambia a ogni spostamento e resta fuori dalla cache.
         */
        if ($request->hasAny(['near', 'lat', 'lng', 'bbox']) || $request->hasCookie(RememberedLocation::COOKIE)) {
            return false;
        }

        /*
         * La ricerca libera resta fuori per la stessa ragione per cui `/cerca`
         * non ha questo middleware: ogni ricerca è diversa dalla precedente,
         * quindi si scriverebbe sempre e si rileggerebbe quasi mai. E siccome
         * `q` è testo arbitrario, dentro la chiave sarebbe anche il solo
         * parametro ammesso con cui qualcuno potrebbe far crescere la cache a
         * piacere — il buco che l'elenco di `QUERY_ALLOWED` serve a chiudere.
         */
        if ($request->filled('q')) {
            return false;
        }

        /* «Aperti adesso» cambia a ogni fascia oraria: una copia servita per
           mezz'ora mostrerebbe locali che intanto hanno chiuso. */
        if ($request->boolean('aperto')) {
            return false;
        }

        /*
         * `budget` resta fuori dalla cache come la ricerca libera, e per
         * entrambe le sue ragioni.
         *
         * Cambia i risultati — arriva dalla procedura «stasera» e stringe le
         * occorrenze per prezzo — quindi non può mancare dalla chiave: due
         * budget diversi non sono la stessa pagina. Ma è un intero fra 0 e
         * 10.000, cioè diecimila chiavi possibili da un parametro solo: in
         * chiave sarebbe l'unico valore ammesso con cui qualcuno può far
         * crescere la cache a piacere, che è esattamente il buco che
         * `QUERY_ALLOWED` esiste per chiudere. Su uno spazio da 10 GB già
         * esaurito una volta, quel conto va fatto.
         *
         * Le pagine con un budget si disegnano quindi ogni volta. Sono quelle
         * della procedura guidata, che passa già da `PersonalizeDiscovery` e
         * non è traffico di massa.
         */
        if ($request->filled('budget') || $request->query('date') === 'last_hours') {
            return false;
        }

        /*
         * E i valori fuori forma non entrano in cache affatto.
         *
         * `canonicalUrl()` compone la chiave dai valori **grezzi** della query
         * string: gira nel middleware, prima che qualunque FormRequest li
         * abbia validati. Un `?page=99999999`, un `?from=qualunquecosa` o un
         * valore da diecimila caratteri sono chiavi legittime per questo
         * codice, e ognuna è un file in più sul disco.
         */
        if (! $this->hasBoundedFilters($request)) {
            return false;
        }

        /*
         * Un messaggio di conferma appena lasciato in sessione è per una
         * persona sola: la pagina che lo porta non si salva e non si serve
         * salvata.
         */
        if (! $request->hasSession()) {
            return true;
        }

        /*
         * Anche gli errori di validazione appartengono a chi ha appena
         * compilato il modulo: una pagina che li porta non si conserva.
         */
        return ! $request->session()->hasAny(['status', 'errors', '_old_input'])
            && $request->session()->get('_flash.new', []) === []
            && $request->session()->get('_flash.old', []) === [];
    }

    /**
     * Si può scrivere in cache? Solo una pagina intera, riuscita e in HTML:
     * un reindirizzamento, un 404 o un file scaricato non hanno niente da
     * conservare.
     */
    private function isStorable(Response $response): bool
    {
        if ($response->getStatusCode() !== 200) {
            return false;
        }

        if ($response->headers->getCookies() !== [] || $response->headers->hasCacheControlDirective('no-store')) {
            return false;
        }

        if (! str_contains((string) $response->headers->get('Content-Type'), 'text/html')) {
            return false;
        }

        $content = $response->getContent();

        return is_string($content) && $content !== '';
    }

    /**
     * Toglie dalla copia da salvare i due valori che valgono per **una sola**
     * risposta: il token CSRF e il nonce della CSP.
     *
     * Sono entrambi stringhe casuali lunghe, quindi la sostituzione non può
     * colpire nient'altro nel documento.
     */
    private function depersonalise(string $content): string
    {
        /* I segnaposto qui sotto sono testo semplice, e il testo degli utenti
           (il titolo di un evento) arriva nella pagina escapato per l'HTML ma
           non per loro: se la pagina li porta già, li spengo prima di mettere
           i miei, così `restore()` non riempie quelli scritti da altri.
           `&#64;` il browser lo mostra come `@`. Quelli delle
           sponsorizzazioni li spegne `SponsorSlots::extract()`. */
        $content = preg_replace(self::FORGED_PLACEHOLDER, '&#64;@', $content) ?? $content;
        $content = preg_replace(
            '/<!-- page-cache-live-now:start -->.*?<!-- page-cache-live-now:end -->/s',
            self::LIVE_NOW_PLACEHOLDER,
            $content,
        ) ?? $content;
        $content = preg_replace(
            '/<!-- page-cache-home-next:start -->.*?<!-- page-cache-home-next:end -->/s',
            self::HOME_NEXT_PLACEHOLDER,
            $content,
        ) ?? $content;
        /* Card e cima dell'elenco diventano buchi, e i gettoni delle
           visualizzazioni (anche quello dell'apertura) segnaposto: un gettone
           vale per una visita sola. */
        $content = SponsorSlots::extract($content);
        $content = str_replace(csrf_token(), self::CSRF_PLACEHOLDER, $content);
        $nonce = app(Csp::class)->issued();

        return $nonce === null ? $content : str_replace($nonce, self::NONCE_PLACEHOLDER, $content);
    }

    /**
     * Un frammento disegnato adesso, con i titoli degli eventi dentro: i
     * segnaposto che porta già si spengono, come nella copia salvata, prima
     * che il riempimento qui sotto li cerchi nella pagina.
     */
    private static function neutralised(string $fragment): string
    {
        return SponsorSlots::neutralise(preg_replace(self::FORGED_PLACEHOLDER, '&#64;@', $fragment) ?? $fragment);
    }

    /**
     * «In corso» e «Inizia tra poco» disegnati adesso, fra i loro due
     * marcatori. Li usano questa classe a ogni risposta e le pagine statiche
     * (`StaticPageDocument`, `/pagina/frammenti`).
     */
    public static function liveNowFragment(): string
    {
        $component = app(LiveNow::class);

        return '<!-- page-cache-live-now:start -->'.self::neutralised(view('components.live-now', [
            'ongoing' => $component->ongoing,
            'startingSoon' => $component->startingSoon,
        ])->render()).'<!-- page-cache-live-now:end -->';
    }

    /** Il prossimo evento accanto al calendario, come `liveNowFragment()`. */
    public static function homeNextFragment(): string
    {
        $next = app(HomeNextEvent::class);

        return '<!-- page-cache-home-next:start -->'
            .($next->shouldRender() ? self::neutralised($next->render()->with($next->data())->render()) : '')
            .'<!-- page-cache-home-next:end -->';
    }

    /**
     * E li rimette, quelli di **questa** risposta.
     *
     * Il nonce lo ha già generato `SecurityHeaders` all'andata, prima ancora
     * che si arrivasse qui: la pagina servita dalla cache e l'intestazione che
     * la accompagna dichiarano quindi lo stesso numero.
     */
    private function restore(string $content): string
    {
        if (str_contains($content, self::LIVE_NOW_PLACEHOLDER)) {
            $content = str_replace(self::LIVE_NOW_PLACEHOLDER, self::liveNowFragment(), $content);
        }

        if (str_contains($content, self::HOME_NEXT_PLACEHOLDER)) {
            $content = str_replace(self::HOME_NEXT_PLACEHOLDER, self::homeNextFragment(), $content);
        }

        /* Le sponsorizzazioni: un'estrazione dal piano per ogni buco, poi un
           gettone nuovo per ogni segnaposto. Dalla cache, senza query. */
        $content = ImpressionToken::fillPlaceholders(app(SponsorSlots::class)->fill($content));

        $content = str_replace(self::CSRF_PLACEHOLDER, csrf_token(), $content);
        $nonce = app(Csp::class)->issued();

        return $nonce === null ? $content : str_replace(self::NONCE_PLACEHOLDER, $nonce, $content);
    }
}
