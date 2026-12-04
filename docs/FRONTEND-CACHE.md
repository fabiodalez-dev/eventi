# Cache del frontend

La cache HTML passa da Laravel (`CachePage`), mai da LSCache condivisa. Dalla issue #160 le stesse pagine possono anche essere scritte come file HTML statici e servite dal web server senza avviare PHP: è spento finché non lo accendo (`PAGE_CACHE_STATIC`), e funziona solo sopra la cache di Laravel, non al suo posto. Come, e perché è sicuro, sta in «Pagine statiche» qui sotto. Silber/page-cache resta fuori: non sa niente di CSRF, consenso, gettoni delle sponsorizzazioni e sezioni dal vivo, che qui sono la parte difficile.

## In produzione

- Cache Laravel attiva, durata predefinita e minima 30 minuti.
- Home, elenchi, categorie, tag e locali: cache solo per ospiti non personalizzati.
- Dettagli evento: sempre dinamici per disponibilità e finestre di prenotazione.
- Login, pannelli, salvati, biglietti, anteprime, API e ricerche: niente cache HTML.
- Chiavi separate per città, dominio, lingua, consenso, tema, filtri e giorno locale.
- Il tema della chiave è `light`, `dark` o `system` (nessun cookie valido). La copia `system` vale per chiunque non abbia ancora scelto, quindi non porta niente che dipenda dal singolo visitatore: i due caratteri dei titoli vi sono annunciati entrambi, ciascuno con il `media` del sistema a cui serve (`App\Support\Fonts::preloads`).
- Le locandine senza rinvio (`loading="eager"`) sono decise dalla pagina, non dal visitatore: la stessa copia serve telefono e scrivania. Per questo in un elenco è una sola, la prima.
- Pubblicazione/modifica eventi invalida tramite ContentVersion; ogni release
  cambia la chiave attraverso il manifest di rilascio. Non si azzerano sessioni o lock.
- Anche modifiche e rimozioni di locali, categorie e tag invalidano le copie;
  le tassonomie dei filtri si aggiornano immediatamente.
- Salvare o togliere una data dai salvati **non** invalida niente: `ContentVersion` è di tutta la città, e un clic di chiunque rendeva irraggiungibili home, elenchi e categorie. Chi è collegato non riceve mai una pagina dalla cache, quindi vede subito il proprio salvataggio e il conteggio vero; un ospite vede il conteggio degli interessati di quando la pagina è stata disegnata, al più per la durata della cache.
- `ContentVersion::bump()` cambia il numero dopo il commit della transazione in corso (una transazione annullata non invalida niente) e lo scrive sotto un lock, perché sul driver `file` un incremento non è atomico.
- HTML con `Cache-Control: private, no-cache` e `X-LiteSpeed-Cache-Control: no-cache`.
  Le risposte che dichiarano da sé `no-store` — biglietti e prenotazioni via
  `TicketingPrivacy`, anteprime, calendari — lo conservano: `PreventSharedResponseCache`
  riempie i vuoti e non sovrascrive più.
- Asset Vite versionati: cache pubblica di un anno, immutable, anche su LiteSpeed.
- Gli header `X-Page-Cache: miss` e `hit` mostrano il funzionamento sui GET pubblici.
  HEAD non riempie la cache. Per controllare: `curl -sD - URL -o /dev/null` due volte.
- Le voci HTML sono compresse con gzip nello store. Le vecchie voci in chiaro
  restano leggibili fino alla loro naturale scadenza.
- La home estrae dalla copia il frammento “in corso / inizia tra poco” e lo
  reinserisce dalla cache breve, quindi il TTL lungo non congela informazioni live.

## Pagine statiche (issue #160)

Il 30/10 circa metà delle richieste PHP restava ferma due, cinque o otto secondi nello strato PHP dell'hosting, mentre il codice risponde in 10–40 ms e un file statico in circa 50 ms. Una pagina già pronta in `CachePage` pagava comunque quell'attesa. Con `PAGE_CACHE_STATIC=true` la pagina che `CachePage` conserva per un anonimo viene scritta anche come file, e alla visita successiva la serve LiteSpeed.

**Quali pagine.** Esattamente quelle con `CachePage` (home, elenchi, oggi, domani, weekend, gratis, categorie, tag, date, mappa, locali, organizzatori e le loro schede), con l'indirizzo fatto solo di minuscole, cifre e trattini, senza query string oppure con `page=2`…`page=50`. La scheda evento resta esclusa come in `CachePage`. Una query fatta solo di `utm_*`, `fbclid`, `gclid` riceve la copia senza query, come già oggi riceve la stessa voce di `CachePage`; PHP però non scrive mai una copia da una richiesta con quei parametri.

**Dove.** `public/pagine-statiche/{http|https}/{host}/{t-system|t-light|t-dark}/{c-nd|c-<versione>.<scelte>}/{percorso}/{index|pagina-N}.html`. La cartella è ignorata da git, non è toccata da `deploy:pull` (che lavora sui file tracciati e su `public/build`), dal ripristino del rilascio (`git reset --keep` non tocca gli ignorati, `build.tar.gz` riguarda solo `build/`) né da `code.tar`. Ha un `.htaccess` che vieta l'esecuzione di qualunque script e le regole di `public/.htaccess` la chiudono a chi la chiede direttamente (403) e agli elenchi (`Options -Indexes`). Il 403 guarda il percorso già decodificato e normalizzato dal web server (`%70agine-statiche`, `/./`, `/eventi/../`, `//`, maiuscole non lo aggirano) e lascia passare solo la riscrittura interna fatta dalle regole stesse, riconosciuta dalla variabile `INCITTA_STATIC` che lei lascia (`REDIRECT_INCITTA_STATIC` dopo la riscrittura interna di Apache).

**Quando il web server serve un file.** Le regole in `public/.htaccess`, prima del front controller: GET o HEAD; nessuna intestazione `Authorization` o `X-Requested-With`, nessun `Accept` con JSON; nessun cookie `incitta_dinamico`, `remember_*` o `incitta_location`; host fatto di minuscole, cifre, punti e porta; sito non in manutenzione (`artisan down` scrive `storage/framework/down`, che le regole cercano in `%{DOCUMENT_ROOT}/../storage/framework/down`); il file della variante esatta esiste. Qualunque altra cosa va a PHP come prima. A cartella vuota l'ultimo controllo (`-f`) fallisce sempre: le regole sono innocue anche con le copie spente.

**Varianti.** Il web server non vede la sessione e non sa decifrare i cookie, quindi le varianti le legge da due cookie in chiaro che scrive `StaticPageCookies` a ogni risposta di PHP con sessione:

- `incitta_dinamico` c'è finché chi guarda è collegato o ha un messaggio appena lasciato in sessione (conferme, errori di un modulo): è chi `CachePage` non serve dalla cache. Dura quanto la sessione e si rinnova con lei; il «ricordami» ha già il suo cookie. Lo scrive `StaticPageCookies` nel gruppo `web` **e nei tre pannelli Filament**, che da quel gruppo non passano: chi accede da `/admin`, `/gestione` o `/organizza` lo riceve con la prima risposta del pannello. Una sessione aperta prima dell'accensione lo riceve alla prima risposta di PHP; fino ad allora, se apre per prima una pagina già copiata, vede la versione anonima (uguale per tutti, mai i dati di qualcun altro).
- `incitta_consenso_pagina` porta versione dell'informativa e scelta (`2026-08-31.10`), cioè la parte della chiave di `CachePage` che viene dal consenso. Segue il cookie `consenso`: con il cookie vero ma senza questo il web server manda a PHP, che lo rimette.
- il tema è il cookie `incitta_appearance` che c'era già.

I due cookie si scrivono **solo a copie accese**: spente, il sito non manda un cookie in più rispetto a prima. Sono nel registro dei cookie tecnici dell'informativa (`CookieDeclarationSeeder`, che il rilascio esegue a ogni giro).

PHP scrive un file solo se la variante letta dalle intestazioni grezze, come la legge il web server, coincide con quella con cui Laravel ha disegnato la pagina; altrimenti non scrive niente, e la richiesta dopo torna a PHP. Città e lingua sono già nell'indirizzo; l'host è nel percorso e deve essere quello di `APP_URL`.

**CSRF.** Nel file il token è vuoto. Laravel 13 accetta senza token le richieste con `Sec-Fetch-Site: same-origin` (`PreventRequestForgery::hasValidOrigin`), che tutti i browser attuali mandano con moduli e `fetch`. Per gli altri, `resources/js/static-page.js`: un modulo che sta per partire senza token lo chiede a `/sessione/token`, e le chiamate di misure, analitica, posizione e consenso che ricevono 419 si ripetono una volta con il token (`fetchWithCsrf`). Niente richiesta in più per chi non ne ha bisogno.

**CSP.** Il nonce, che vale per una risposta, nel file non può stare. `StaticPageDocument` mette nella pagina una `<meta http-equiv="Content-Security-Policy">` con la `script-src` di quella pagina, che autorizza gli stessi script che il nonce avrebbe autorizzato: solo quelli che nello scheletro di `CachePage` portano `nonce="@@csp-nonce@@"` (le nostre viste con `@cspNonce`, Vite, Livewire), per impronta SHA-256 se in linea e per indirizzo esatto se esterni (la cartella `/build/` per Vite, l'indirizzo dell'analitica). Niente `'unsafe-inline'`, niente `'self'`, niente `'strict-dynamic'`. Uno script eseguibile **senza** il segnaposto del nonce è ciò che il nonce esiste per bloccare (un `<script>` finito in pagina dal testo di un utente): la pagina non diventa statica e resta a PHP, dove la CSP con il nonce lo blocca; un segnaposto scritto nel testo `CachePage` lo spegne già (`&#64;@`). Con `SECURITY_SCRIPT_SRC=false` non c'è nonce da confrontare e la `<meta>` non ha `script-src`, come la risposta di PHP. Le pagine con script che non si sanno descrivere così (gli script del consenso scritti dal pannello, che possono caricare altro da altri domini) non diventano statiche. Le altre direttive (`frame-ancestors` compresa, che una `<meta>` non può portare) e le intestazioni di sicurezza le manda `.htaccess` con gli stessi valori di `config/security.php`: se cambia `SECURITY_CSP`, `SECURITY_REFERRER_POLICY` o `SECURITY_PERMISSIONS_POLICY` nell'ambiente, va cambiato anche lì (`StaticPagesApacheTest` confronta i valori predefiniti).

**Sezioni dal vivo e sponsorizzazioni.** Il file contiene «In corso», «Inizia tra poco» e il prossimo evento come erano alla scrittura, e un'estrazione delle regioni sponsorizzate senza gettoni, così la pagina non salta. Dopo il caricamento `static-page.js` chiede `/pagina/frammenti` con il descrittore firmato che sta nella pagina: le sezioni dal vivo tornano solo se sono cambiate (l'impronta è nel descrittore: la locandina che fa da LCP non si sostituisce per niente), le regioni tornano estratte per questa visita con gettoni nuovi, e i gettoni dell'apertura e degli spazi vuoti arrivano firmati. Le misure partono solo dopo. Un gettone vale una visualizzazione: nel file non c'è, quindi due visitatori non lo condividono e una visualizzazione non si conta due volte; se i frammenti non arrivano non parte nessuna misura. La richiesta non apre una sessione e non scrive cookie, e accetta solo ciò che il descrittore firmato chiede (le collocazioni e le campagne scritte nella pagina, mai altre).

**Invalidazione.** La generazione di una città è l'impronta di tutto ciò che, nella chiave di `CachePage`, non dipende dalla richiesta: versione dei contenuti, giorno, revisione della cache e degli script del consenso, versione dell'informativa, manifesti del rilascio, concessioni attive. Quando `ContentVersion` cambia (dopo il commit), i file della città spariscono subito con una `rename()` nel cestino; la città predefinita vive alla radice di ogni variante, quindi invalidarla svuota tutto. Una pagina che si stava disegnando con i dati di prima confronta la generazione prima e dopo aver scritto e non lascia il file. Svuotare la cache dal pannello, `frontend:cache --clear` e il salvataggio di uno script del consenso svuotano tutto subito; il resto (il giorno nuovo a mezzanotte, un rilascio) lo vede la potatura entro un minuto.

**Potatura e quota.** `php artisan page-cache:static` gira ogni minuto se le copie sono accese o la cartella esiste: generazioni cambiate, cestino, copie più vecchie del TTL della cache di pagina, tetto alla dimensione totale (`PAGE_CACHE_STATIC_MAX_MB`, 100 MB: oltre si tolgono le più vecchie fino all'80%). Oltre il tetto non si scrive più niente fino alla potatura. A copie spente svuota la cartella. Un errore di scrittura non tocca la risposta di PHP: la pagina resta a PHP.

**Intestazioni.** Le manda `.htaccess` sulle copie con le variabili che la riscrittura stessa lascia (`INCITTA_STATIC`, `INCITTA_STATIC_HTTPS`): Apache ripassa le regole dopo la riscrittura interna e la seconda passata le rimette, LiteSpeed (per quanto ne so) no, e le variabili restano col loro nome. L'HSTS, solo sulle copie servite in HTTPS, le cerca con e senza il prefisso `REDIRECT_` di Apache, quindi non dipende dal secondo giro; in locale e in CI, in HTTP, non c'è.

**Rilascio.** Le regole stanno nel `public/.htaccess` versionato, che finisce con lo stesso blocco che cPanel aggiunge per PHP 8.4 (`AddHandler`), identico, accanto all'`AddType` di sempre. Sul server rimasto al file di prima, con il blocco aggiunto da cPanel, `deploy:pull` lo toglie (`git checkout -- public/.htaccess`) solo per allineare: il file nuovo lo riporta, e se l'allineamento fallisce o il rilascio si annulla lo rimette com'era prima di riaprire. Da lì in poi non c'è niente da togliere. Dopo `up` il rilascio chiede la home e fallisce in modo visibile se non risponde 200 (docs/RUNBOOK.md, «La home non risponde dopo un rilascio»).

**Cosa resta servito da PHP.** Chi è collegato o ha un messaggio in sessione, chi ha «ricordami» o la posizione ricordata, la scheda evento, ricerca, filtri, `page=1` e oltre la cinquantesima, le varianti che nessuno ha ancora chiesto, le pagine con script del consenso, tutte le richieste `fetch` dei filtri e dello scorrimento infinito (`X-Requested-With`, `Accept` JSON), e la prima visita a ogni pagina dopo un'invalidazione. Il limite `throttle:search` degli elenchi non si applica alle visite servite dal disco: costano un file, non una ricerca.

Accensione, verifica con `curl` e misura prima/dopo: [RUNBOOK](RUNBOOK.md), «Pagine statiche».

## Comandi

Gli admin e superadmin trovano **Cache e prestazioni** nella sidebar del pannello
(`/admin/cache-performance`). La pulizia confermata invalida HTML, calendari,
sitemap, filtri e viste compilate, preservando impostazioni, sessioni e lock.
Si può abilitare la gestione dal pannello, scegliere file/Redis e il TTL. Il
pannello conserva il controllo del valore e accetta qualunque durata da 30
minuti in su; valori storici inferiori vengono portati a 30 anche a runtime.
Le credenziali Redis sono cifrate con Spatie Laravel Settings; il salvataggio
non attiva Redis se la prova di scrittura e lettura fallisce. Un campo password
vuoto conserva quella precedente. LiteSpeed HTML condiviso resta volutamente
non attivabile; gli asset versionati hanno già cache pubblica lunga.

`php artisan frontend:cache` verifica scrittura/lettura senza stampare credenziali.

`php artisan frontend:cache --clear` invalida soltanto le pagine HTML.

`php artisan page-cache:warm` rigenera le sei pagine pubbliche più visitate. Lo
scheduler lo esegue ogni cinque minuti, senza sovrapporre due esecuzioni. Con le pagine statiche accese riscrive anche le loro copie nella variante più comune (tema di sistema, consenso non ancora espresso).

`php artisan page-cache:static` pota le copie statiche e dice quante sono e quanto pesano; `--purge` le toglie tutte subito.

## Redis opzionale

Il server al 7 settembre 2026 ha PhpRedis, ma nessun servizio risponde su
127.0.0.1:6379. Resta quindi attiva la cache su file; non cambiare SESSION_DRIVER
o CACHE_STORE solo per velocizzare il frontend.

Quando il provider rende disponibile Redis, impostare connessione e credenziali
REDIS_* nell'ambiente server, poi `PAGE_CACHE_STORE=frontend-redis` e
`php artisan config:cache`. Questo store usa il failover nativo Laravel da Redis
a frontend-file. Verificare la connessione Redis direttamente: un probe del
failover riuscito può indicare che sta funzionando il ripiego file, non Redis.
Configurare timeout di connessione brevi e Redis privato, mai esposto a Internet.

`PAGE_CACHE_STORE=frontend-file` isola invece gli HTML sul disco. Lasciarlo vuoto
mantiene lo store attuale. `PAGE_CACHE_TTL_MINUTES` configura il TTL con un
pavimento di 30 minuti; il pannello può impostare valori più alti quando la
gestione applicativa è attiva.

Non attivare regole «cache everything» nel pannello hosting/CDN: annullerebbero
l'isolamento di consenso, sessione e autenticazione assicurato da Laravel.

Fonti: https://laravel.com/docs/13.x/cache e
https://docs.litespeedtech.com/lscache/devguide/controls/.
