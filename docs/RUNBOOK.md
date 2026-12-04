# Runbook operativo

## Coordinate

| Voce | Valore |
|---|---|
| Sito | https://eventi.fabiodalez.it |
| Server | `fabiodalez.it` (alias SSH) = `185.116.60.3`, cPanel `cpanel10.vhosting-it.com` |
| Path app | `/home/fabiodal/eventi` |
| Document root | `/home/fabiodal/eventi/public` |
| PHP | `ea-php84` → `/opt/cpanel/ea-php84/root/usr/bin/php` |
| Database | MariaDB 10.11.18, `fabiodal_eventi`, utente `fabiodal_eventi` |
| Repo | `fabiodalez-dev/eventi` (privato) |

Le credenziali del database vivono **solo** in `/home/fabiodal/eventi/.env` (chmod 600)
e nei secret GitHub. Non sono nel repository.

## Prima installazione su un server nuovo (D42, D44)

Il wizard sta su `/installazione` e va aperto **a quell'indirizzo**: le altre
pagine, prima dell'installazione, rispondono con un errore — la homepage prova
ad aprire la sessione su un database che ancora non esiste (misurato: `GET /`
→ 500 finché la checklist non è conclusa). Sul server servono soltanto i file
e `vendor/`:

```bash
# sul server, nella cartella dell'applicazione
composer install --no-dev --optimize-autoloader
```

Poi si apre `https://<dominio>/installazione` con un browser. Il `.env` e
`APP_KEY` li crea il punto d'ingresso da sé; i sette passi chiedono database,
nome e indirizzo del sito, posta, città, amministratore, ed eseguono la
checklist. **Senza `vendor/` la pagina spiega quale comando dare** invece di
restare bianca.

Alla fine restano **due cose da fare a mano**, e sono nella schermata finale:

1. le due righe di cron della sezione «Cron attivi» più sotto — senza, non
   partono scheduler, code, notifiche, import e backup;
2. le integrazioni che nascono spente (Turnstile, Sentry, analitica, S3), che
   si accendono riempiendo il `.env` e rieseguendo `php artisan config:cache`.

### Perché l'installer non risponde più

Il marcatore è `storage/app/private/install.lock` (JSON: data, nome
dell'applicazione, migrazione più recente). Finché c'è, `/installazione`
risponde **404**. Il deploy non lo tocca mai: `storage/app/private/` è fuori
dal repository (`.gitignore`) e `deploy:pull` aggiorna solo i file tracciati,
che è anche ciò che protegge i backup.

Due comportamenti che valgono più del file:

- **Marcatore assente, database vivo** → l'installer lo scrive da sé e risponde
  404. È quello che è successo a `eventi.fabiodalez.it`, in produzione da prima
  che l'installer esistesse: il rilascio che lo ha portato non ha mostrato alcun
  wizard.
- **Trappola sulla macchina di sviluppo:** il `.env` creato da `.env.example`
  punta a `eventi_local`; se quel database esiste ed è popolato, il primo
  accesso a `/installazione` lo scambia per un'installazione preesistente,
  scrive il marcatore e risponde 404. Per provare il wizard in locale si punta
  `DB_DATABASE` a un nome inesistente o a un database vuoto **prima** della
  prima richiesta (è ciò che fa il banco di prova di D44 e della verifica
  finale).
- **Marcatore presente, database rotto** → non risponde «già installato»:
  riprova la connessione e mostra una **diagnosi** con `503` — connessione che
  non si apre, database vuoto, oppure tabelle mancanti elencate — e i comandi da
  dare. Il dettaglio tecnico (PDO, codice errore) sta nel log del giorno
  (`storage/logs/laravel-AAAA-MM-GG.log`) e mai in pagina.

### Reinstallare davvero

Non c'è alcun percorso web: reinstallare sopra un sistema vivo cancella dati, ed
è un gesto da SSH fatto da chi sa cosa sta cancellando.

```bash
ssh fabiodalez.it 'rm ~/eventi/storage/app/private/install.lock'
# e, se si vuole davvero ripartire da zero, prima un backup e poi:
# ... artisan db:wipe --force
```

### Dati di base senza faker

`ProductionSeeder` chiama i soli quattro seeder che vivono senza `fakerphp/faker`
— ruoli e permessi, categorie, tag, pagine legali — perché in produzione il
pacchetto non esiste (`composer install --no-dev`). È idempotente:

```bash
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan db:seed --class=ProductionSeeder --force'
```

I dati dimostrativi restano fuori: la demo è `migrate:fresh --seed`, in
sviluppo, dove faker c'è.

## Deploy

Automatico: ogni push su `main` fa partire `.github/workflows/ci.yml`. Quando lint, analisi statica, test, browser, Lighthouse e Android sono verdi, la CI pubblica gli asset compilati sul ramo `assets` insieme a un manifesto con lo SHA del commit, poi chiama `POST /rilascio`. Da fuori non arriva nessun file: è il server a tirare, con `php artisan deploy:pull` (`app/Console/Commands/DeployCommand.php`). Lo stesso comando gira dallo scheduler ogni cinque minuti con `--if-behind`, perché la chiamata della CI non sempre passa il firewall dell'hosting. Garanzie e limiti stanno in [CI-CD](CI-CD.md).

```
quality + tests + browser + lighthouse + android ─→ asset e manifesto sul ramo assets ─→ il server esegue deploy:pull
```

Gli asset sono compilati dal runner e sul server si scaricano soltanto. Il server dispone di Node tramite nvm, ma la build degli asset rimane in CI. L’import Facebook usa HTTP in PHP e il parser Node, senza Chromium: al cambio di server riconfigurare il runtime come descritto in [FACEBOOK-EVENT-IMPORT](FACEBOOK-EVENT-IMPORT.md) e verificare `php artisan facebook:check`.

Cosa fa `deploy:pull`, in ordine, e cosa succede se un passo fallisce:

| Fase | Passi | Se un passo fallisce |
|---|---|---|
| Controlli, a sito aperto | manifesto della CI per quel commit, ramo degli asset con soli file statici, nessuna modifica ai file tracciati, nessun file già presente sul disco (non tracciato o ignorato) nei percorsi che il commit aggiunge, attesa dopo un annullamento, commit discendente da quello in uso (`git merge-base --is-ancestor`) | si ferma: niente è stato toccato |
| Preparazione, a sito aperto | `backup:run --only-db`, `backup:clean`, snapshot in `storage/app/private/releases/<data>-<sha>/` (`code.tar` e `build.tar.gz`), poi `artisan down` | si ferma: sito aperto |
| Codice, a sito chiuso | solo sul server rimasto al `public/.htaccess` di prima della issue #160, con il blocco di cPanel aggiunto in fondo, e se il commit cambia il file: `git checkout -- public/.htaccess` (toglie il blocco, che fermerebbe l'allineamento; il file nuovo lo riporta, identico). Poi `git merge --ff-only`, `composer install --no-dev`, asset estratti in `public/build` | **il rilascio si annulla da sé** e il sito riapre sul codice di prima, con il blocco di cPanel rimesso dove era |
| Database e cache, a sito chiuso | `migrate --force`, seeder di ruoli e cookie, `schedule-monitor:sync`, `filament:assets`, `optimize`, `queue:restart`, `deploy:verify`, `artisan up` | **il sito resta in manutenzione** e dopo dieci minuti arriva l'allarme |
| Verifica, a sito aperto | la home (`APP_URL`, o `DEPLOY_HTTP_CHECK_URL`) deve rispondere 200, fino a tre tentativi | il rilascio è arrivato ma **fallisce in modo visibile**: `release-failed.json`, controllo di salute rosso, procedura «La home non risponde dopo un rilascio» |

L'annullamento rimette le cose nell'ordine inverso: `git reset --keep <commit di prima>`, `composer install` sul lock tornato quello di prima (solo se composer era già partito), `build.tar.gz` dello snapshot estratto in `public` (solo se gli asset erano già stati toccati), poi `deploy:verify`, `optimize` (solo se composer era partito: `composer install` cancella `bootstrap/cache/config.php`) e `artisan up`. Si usa `git reset --keep` e non `code.tar` perché toglie i file che il commit nuovo aveva aggiunto, riallinea l'indice e lascia stare la riga che cPanel aggiunge a `public/.htaccess`; `code.tar` resta per un ripristino a mano. Se il rilascio aveva tolto il blocco di cPanel per allineare, dopo `git reset --keep` (o dopo un allineamento fallito) lo rimette com'era, prima di riaprire: senza `AddHandler` non è provato che il web resti su PHP 8.4. Se uno dei passi dell'annullamento non riesce il sito resta chiuso: vale la procedura qui sotto.

Ogni rilascio che non va a buon fine lascia `storage/app/private/release-failed.json` (commit, passo, ora, se il sito è aperto e quante volte di fila quel commit è fallito a sito aperto) e una riga nel log dell'applicazione. Serve perché il rilascio partito dallo scheduler gira in background e il suo output non lo legge nessuno.

### «La home non risponde dopo un rilascio»

Il rilascio è arrivato (le migrazioni sono passate, il sito è aperto sul codice nuovo) ma subito dopo `up` la home non rispondeva 200: `deploy:pull` esce con errore, scrive `release-failed.json` con il passo «verifica HTTP della home (risposta N)» e il controllo di salute «Sito in manutenzione» diventa rosso. È il caso che `deploy:verify` non vede, perché gira nella riga di comando: il PHP del web server (un `public/.htaccess` senza il blocco di cPanel con `AddHandler` può riportarlo a 8.3, e l'applicazione non parte), le regole di riscrittura, i permessi.

```bash
curl -s -o /dev/null -w '%{http_code}\n' https://eventi.fabiodalez.it/
ssh fabiodalez.it "cd ~/eventi && cat storage/app/private/release-failed.json && tail -3 public/.htaccess && git status --short public/.htaccess"
ssh fabiodalez.it "cd ~/eventi && tail -50 storage/logs/laravel-\$(date +%F).log"
```

Se `public/.htaccess` non finisce con il blocco `# php -- BEGIN cPanel-generated handler` / `AddHandler application/x-httpd-ea-php84` / `# php -- END …`, rimetterlo (o riselezionare PHP 8.4 in MultiPHP Manager, che lo riscrive). Se la home risponde di nuovo 200 e non c'era un guasto vero (un timeout momentaneo), il fallimento si dimentica al rilascio riuscito successivo; per toglierlo prima: `rm storage/app/private/release-failed.json`. La verifica si spegne con `DEPLOY_HTTP_CHECK=false` (per esempio se il server non riuscisse a raggiungere se stesso): in quel caso ogni rilascio la salta in silenzio.

### «Il rilascio non parte: file non tracciati»

Sul server c'è un file copiato a mano nello stesso percorso di un file che il commit porta con sé: `git merge --ff-only` si rifiuterebbe di sovrascriverlo. Vale anche per un file in un percorso ignorato da `.gitignore` che il commit aggiunge con `git add -f`: lì git lo sovrascriverebbe senza dire niente, e un annullamento lo cancellerebbe. Il rilascio si ferma prima di chiudere il sito e li elenca. Si guardano, si tolgono o si spostano, e il giro successivo dello scheduler rilascia da solo.

```bash
ssh fabiodalez.it "cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan deploy:pull"   # mostra l'elenco
ssh fabiodalez.it "cd ~/eventi && git status --short"                                           # tutto ciò che git non conosce
```

### «Rilascio annullato o non avviato»

Il sito è sul commit di prima e funziona. Il job «Deploy» della CI è rosso perché `/release-status` non ha mai mostrato lo SHA nuovo, e il controllo di salute «Sito in manutenzione» è giallo («rilascio annullato»): manda l'email come un rosso, ma `/stato` resta 200 perché il sito risponde. Torna verde al primo rilascio riuscito.

```bash
ssh fabiodalez.it "cd ~/eventi && cat storage/app/private/release-failed.json"
ssh fabiodalez.it "cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan deploy:pull"   # riprova subito, con l'output a video
```

Il giro automatico non riprova lo stesso commit per quindici minuti (`DEPLOY_RETRY_AFTER_MINUTES`), perché ogni tentativo fa un backup e chiude il sito per qualche decina di secondi. **Dopo due fallimenti di fila sullo stesso commit smette del tutto** (`DEPLOY_AUTOMATIC_ATTEMPTS`, `0` toglie il tetto) e scrive a ogni giro «il giro automatico non lo riprova più»: un guasto che si ripete identico (una dipendenza che non si scarica) non passa aspettando, e prima il sito si chiudeva e riapriva ogni quindici minuti senza fine. Un commit nuovo, o il comando lanciato a mano come qui sopra (anche la rotta `POST /rilascio`), non aspettano e non contano il tetto.

**Il commit non discende da quello in uso** («il commit non discende da quello in uso»): main è stato riscritto con un force-push. Il rilascio si ferma prima del backup e di `down`, perché `git merge --ff-only` fallirebbe sempre. Si decide a mano: o si rimette su main una storia che discende dal commit del server, o, se la riscrittura è voluta, si porta il server sul commit nuovo dopo averne verificato il contenuto:

```bash
ssh fabiodalez.it "cd ~/eventi && git log --oneline -3 HEAD && git log --oneline -3 origin/main"
ssh fabiodalez.it "cd ~/eventi && git status --short"   # niente di tracciato modificato, salvo la riga di cPanel in public/.htaccess
```

Se main torna sul commit già in uso, il fallimento registrato si dimentica da solo al giro successivo («Niente di nuovo»). Per toglierlo a mano: `rm storage/app/private/release-failed.json`, solo a sito aperto.

### «Il sito è rimasto in manutenzione dopo un rilascio»

Arriva l'email del controllo di salute «Sito in manutenzione» (`health:check` gira anche a sito chiuso): il sito risponde 503 a tutti da più di dieci minuti. Non riapre da solo, e i giri successivi di `deploy:pull` si rifiutano di toccarlo («Sito già in manutenzione»). Non eseguire `up` alla cieca: prima si capisce dove si è fermato.

```bash
ssh fabiodalez.it
cd ~/eventi && PHP=/opt/cpanel/ea-php84/root/usr/bin/php
cat storage/app/private/release-failed.json   # commit, passo, ora
git log -1 --oneline                          # su quale commit è il codice
$PHP artisan migrate:status | tail -20        # quali migrazioni sono passate
tail -50 storage/logs/laravel-$(date +%F).log
```

**Se il passo è `migrate` o uno successivo**, il codice è quello nuovo e lo schema può essere cambiato in parte. Non si torna indietro: un ripristino del database cancellerebbe le prenotazioni arrivate nel frattempo. Si corregge la causa e si completano a mano i passi rimasti, nell'ordine del rilascio, riaprendo solo se la verifica passa:

```bash
$PHP artisan migrate --force
$PHP artisan db:seed --class=RolesAndPermissionsSeeder --force
$PHP artisan db:seed --class=CookieDeclarationSeeder --force
$PHP artisan schedule-monitor:sync
$PHP artisan filament:assets
$PHP artisan optimize
$PHP artisan queue:restart
$PHP artisan deploy:verify && $PHP artisan up
```

Dopo un completamento a mano `/release-status` mostra ancora lo SHA di prima: si riallinea da solo al rilascio successivo.

**Se il passo dice «ripristino fermo a»**, il rilascio si era fermato prima delle migrazioni e l'annullamento automatico non è riuscito: il database è intatto e va finito a mano il ritorno al commit di prima.

```bash
git status --short                                       # cosa blocca il reset
git reflog -5                                            # il commit di prima è quello precedente al merge
git reset --keep <commit di prima>
$PHP "$(command -v composer)" install --no-dev --no-interaction --prefer-dist --optimize-autoloader
tar -xzf "$(ls -d storage/app/private/releases/*/ | tail -1)build.tar.gz" -C public
$PHP artisan deploy:verify && $PHP artisan up
```

L'ultima risorsa, se git non collabora, è `code.tar` dello stesso snapshot (`tar -xf … -C ~/eventi`): sovrascrive anche `public/.htaccess`, quindi dopo va rimessa la riga di cPanel che forza PHP 8.4 se il commit di quello snapshot non la porta già (dalla issue #160 è nel file versionato: `tail -3 public/.htaccess`), e lascia sul disco i file che il commit nuovo aveva aggiunto.

### Deploy manuale (emergenza)

Non c'è un secondo percorso che copia file: il rilascio a mano è lo stesso comando, lanciato da terminale per leggerne l'output.

```bash
ssh fabiodalez.it "cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan deploy:pull"
```

## Rollback

Un rilascio che fallisce prima delle migrazioni si annulla da solo (vedi «Deploy»). Questo è il caso diverso: il rilascio è riuscito e il codice nuovo ha un difetto.

```bash
# 1. rimetti il codice alla revisione precedente
gh run list --repo fabiodalez-dev/eventi --limit 5
git revert <sha>            # poi push: la CI ridispiega da sola

# 2. se il problema è una migration
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan migrate:rollback --step=1 --force'
```

## Cron attivi

Due voci, aggiunte alle cinque preesistenti dell'account (che non sono state toccate):

```
* * * * * cd ~/eventi && ea-php84 artisan schedule:run
* * * * * cd ~/eventi && ea-php84 artisan queue:work --stop-when-empty --max-time=55 --tries=3
```

Il worker si spegne a coda vuota e viene rilanciato ogni minuto: è il sostituto di un
demone supervisord, non disponibile sulla shared hosting.

Le righe vere, con `flock` e l'output accodato a `storage/logs/schedule.log` e `storage/logs/queue.log`, le mostra il pannello in Operazioni → Attività pianificate (`SchedulerOverview::cron()`). Quei due file non ruotano da soli: li accorcia ogni notte `logs:prune` (vedi «I log non crescono più da soli»).

Il resto passa dallo scheduler (`routes/console.php`), fra cui ogni notte le
pulizie: `model:prune` sulle richieste WhatsApp oltre i trenta giorni e
`community:prune-fingerprints` sulle impronte dei sospesi cancellati oltre i
24 mesi.

Sempre di notte, `activitylog:clean --force` toglie dal registro attività e di sicurezza (`activity_log`, che per ogni accesso porta indirizzo IP e user-agent) le righe oltre i novanta giorni dichiarati nell'informativa sulla privacy (`config/activitylog.php`, `ACTIVITYLOG_CLEAN_AFTER_DAYS`: se cambia, cambia anche l'informativa in `PageSeeder`). Oltre quella soglia la cronologia del pannello e dell'app non mostra più la modifica e «Ripristina» non la raggiunge. `sanctum:prune-expired --hours=24` toglie i token dell'app scaduti da più di un giorno. Lo storico degli import non ha bisogno di una pulizia a parte: `ImportRunner` tiene le ultime 50 esecuzioni per sorgente (`import.history_size`).

**I lavori al minuto.** Dal 2 dicembre 2026 sono sette voci (prima dieci), nessuna sorvegliata da `schedule-monitor`: sette erano sorvegliate e, a due righe per esecuzione, scrivevano da sole circa ventimila righe di storico al giorno. Tre comandi — `ticketing:promote`, `social:publish-due`, `events:publish-due` — e la sincronizzazione delle abilitazioni appena cominciate girano in un processo solo, `scheduler:tick` (`App\Services\Operations\MinuteTick`): ognuno conserva il proprio blocco contro le sovrapposizioni, e un errore di uno viene scritto nel registro degli errori senza fermare gli altri. Per provarne uno a mano: `php artisan scheduler:tick --only=events:publish-due`. L'esito di ogni lavoro (ultimo successo, ultimo errore, fallimenti di fila) sta in una voce di cache per lavoro, `scheduler-tick:esito:<nome>`, ed è quello che la pagina dei cron mostra per le loro righe; vedi «I lavori al minuto» più sotto. Restano voci a sé `health:queue-check-heartbeat`, `health:schedule-check-heartbeat`, il worker `queue:work google_calendar`, `social:daily`, `sponsorships:plan` e `carpool:maintain`. `page-cache:static` (la potatura delle pagine statiche, «Pagine statiche» più sotto) è un'ottava voce che parte solo se le copie sono accese o la cartella `public/pagine-statiche` esiste ancora: a copie spente e cartella vuota non avvia niente. La pagina **Sistema → Cron e programmazioni** elenca ancora i tre comandi, sotto `scheduler:tick`.

**Coda e import.** `retry_after` della coda `database` è 180 secondi (`DB_QUEUE_RETRY_AFTER`, in produzione non impostata): deve restare sopra il lavoro più lungo, l'import di una sorgente (`import.job.timeout`, 120). Una sorgente si legge una volta sola per volta, da qualunque parte parta (coda, `import:run --sync`, «Leggi adesso»): `ImportRunner` tiene un lock per sorgente (`import.lock_seconds`, 300, rinnovato a ogni evento scritto). Un lavoro che trova la sorgente occupata torna in coda e nel log compare `import.skipped`.

**Posta.** Il collegamento di accesso e quello per la password dimenticata (sito e app) partono dopo la risposta (`defer`), così i tempi della pagina non dicono se un indirizzo è registrato; serve che PHP chiuda la risposta prima di finire, cosa che fanno PHP-FPM (`fastcgi_finish_request`) e LiteSpeed (`litespeed_finish_request`); con `artisan serve`, mod_php o CGI la connessione può restare aperta fino all'invio, e il vantaggio sui tempi si perde. Se la spedizione fallisce l'errore è nel registro degli errori, non nella pagina. Vanno in coda, quindi arrivano entro un minuto circa, gli avvisi alla redazione e gli esiti: richiesta di accreditamento ricevuta, approvata, rifiutata, locale moderato, ordini di sponsorizzazione (richiesto, pagato, deciso, rimborso non riuscito), blocco dello sblocco redazione, cambio di email fatto dallo staff. Restano fuori dalla coda le notifiche che portano nel messaggio un collegamento firmato o un gettone preparato prima dell'invio (registrazione, conferma dell'email di contatto, invito del personale d'ingresso, password dimenticata): in coda resterebbero in chiaro nella tabella `jobs`, e in `failed_jobs` se l'invio fallisce. Restano fuori anche la verifica dell'email, che la persona aspetta con la pagina aperta, e gli avvisi di accesso concesso a un locale o a un'organizzazione, che partono dentro la transazione dell'accesso: se la posta fallisce, l'accesso non resta concesso a metà. SMTP ha un tempo massimo di 10 secondi (`MAIL_TIMEOUT`); in produzione la posta parte con sendmail e non lo usa.

Per le sponsorizzazioni (D70), sempre dallo scheduler:

| Comando | Quando | Cosa fa |
|---|---|---|
| `sponsorship-grants:sync` | ogni ora | riconciliazione: crea le righe evento che mancano alle abilitazioni automatiche e riallinea le date, con due query quando è tutto in ordine. Le righe nascono già al salvataggio dell'abilitazione, alla pubblicazione di un evento e, dentro `scheduler:tick`, nel minuto in cui un'abilitazione comincia |
| `sponsorships:plan` | ogni minuto, senza sovrapposizioni | ricostruisce i piani di consegna per città e collocazione |
| `sponsorships:prune` | ogni ora | toglie i numeri casuali dei gettoni scaduti (oltre 6 ore) e gli aggregati orari oltre 70 giorni; `--dry-run` conta senza togliere |
| `sponsorships:pacing-check` | ogni giorno alle 7 ora di Roma | avvisa nella campanella del pannello admin le unità a visualizzazioni in ritardo o a rischio, una volta al giorno; `--dry-run` non scrive |
| `sponsorships:report` | lunedì 8:30 | riepilogo settimanale al committente, con obiettivo, consegnate e stato |

## Quando l'integrazione continua fallisce e in locale è tutto verde

Tre differenze fra le due macchine, e ognuna ha già nascosto un difetto vero.

**1. La CI parte da `.env.example`, lo sviluppo dal proprio `.env`.** Una
variabile che in locale non esiste prende il valore predefinito del file di
configurazione — quello giusto, di solito già del tipo giusto. In CI la stessa
variabile esiste ed è una **stringa**, perché `env()` restituisce sempre
stringhe: `TURNSTILE_TIMEOUT=5` diventa `"5"`, e `config()->integer()` la
rifiuta sollevando. La regola: **ogni valore letto con un accessor tipizzato va
convertito nel file di configurazione**, dove `env()` è l'unica cosa che si usa.
E una riga lasciata vuota vale stringa vuota, non «assente»: `BACKUP_ARCHIVE_PASSWORD=`
faceva cifrare l'archivio con password vuota, e i backup non venivano creati.

Per riprodurre l'ambiente della CI in locale:

```bash
cp .env .env.mio && cp .env.example .env && /opt/cpanel/ea-php84/root/usr/bin/php artisan key:generate
./vendor/bin/pest --ci
mv .env.mio .env && /opt/cpanel/ea-php84/root/usr/bin/php artisan config:clear
```

**2. Il job di analisi statica non ha `.env` affatto.** Larastan avvia
l'applicazione per risolvere i tipi, e senza configurazione risolve alcune cose
in modo più conservativo — per esempio `Password::broker()` come contratto
`PasswordBroker` invece che come implementazione concreta. Per riprodurre:

```bash
mv .env .env.mio
./vendor/bin/phpstan clear-result-cache && ./vendor/bin/phpstan analyse --memory-limit=1G
mv .env.mio .env
```

**3. PHPStan tiene una cache dei risultati.** Un file non toccato di recente non
viene rianalizzato, e un errore introdotto da un aggiornamento di dipendenze
resta invisibile finché non si tocca quel file. Prima di dare per buono un
verde locale su un fallimento in CI: `./vendor/bin/phpstan clear-result-cache`.

## Dopo una modifica ai ruoli o ai permessi

**In produzione ci pensa il rilascio**: dal 2026-09-01 la pipeline riesegue
`RolesAndPermissionsSeeder` subito dopo le migrazioni. Non c'è più niente da
fare a mano, ed è per questo che il passo esiste — il guasto che evitava si è
presentato due volte.

`RolesAndPermissionsSeeder` **non gira con le migrazioni**. Aggiungere un
permesso all'enum non lo crea nel database finché il seeder non viene
rieseguito, e finché non esiste, la sezione che protegge risponde 403 **anche
all'amministratore**. Il sintomo somiglia a un errore di autorizzazione ed è
invece un dato mancante; in locale i test passano, perché ogni test semina i
ruoli da capo.

In sviluppo, dopo aver aggiunto un permesso:

```bash
php artisan db:seed --class=RolesAndPermissionsSeeder --force
```

E se serve rifarlo a mano in produzione, fuori da un rilascio:

```bash
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan db:seed --class=RolesAndPermissionsSeeder --force'
```

Il seeder è idempotente: crea i mancanti con `firstOrCreate` e riporta ogni
ruolo esattamente ai permessi dichiarati in codice. Non esiste un'interfaccia
per personalizzarli, quindi non c'è niente da sovrascrivere.

## Import dei calendari (§14.2)

Le sorgenti si leggono ogni ora, dallo scheduler già attivo. Verifiche utili:

```bash
# stato delle sorgenti
ssh fabiodalez.it "mysql ... -e 'SELECT id, url, is_active, last_status, last_run_at FROM import_sources'"

# storico delle esecuzioni
ssh fabiodalez.it "mysql ... -e 'SELECT source_id, status, created, updated, excluded, errors, created_at FROM import_runs ORDER BY id DESC LIMIT 10'"

# forzare una lettura
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan import:run --source=<id>'
```

Gli eventi importati nascono `published` ma `verification_status = unverified`
(D32): si distinguono in pannello e in API da quelli confermati dal locale.

## Archiviazione degli eventi scaduti (§14.5)

Gira da sola ogni notte alle 04:10. Archiviare **toglie dalle liste, non dal
sito**: la scheda continua a rispondere 200, resta nell'archivio del locale e
nella `sitemap.xml` (D38).

```bash
# quanti sparirebbero dalle liste, senza toccare nulla
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan events:archive --dry-run'

# adesso
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan events:archive'

# con una soglia diversa da quella di EVENTS_ARCHIVE_AFTER_DAYS (90 giorni)
... artisan events:archive --days=180
```

Un evento archiviato per sbaglio si recupera dal pannello rimettendolo a
`published`: nessun dato viene cancellato.

## Turnstile sui moduli pubblici (§14.7)

**Vuoto = spento.** Senza le due chiavi in `.env` il riquadro non viene
disegnato e la validazione non lo chiede: e' cosi' che sviluppo, test e
integrazione continua non dipendono da Cloudflare. Vanno riempite **entrambe**:
con una sola, la protezione resta spenta e non lo dice nessuno.

```bash
ssh fabiodalez.it 'cd ~/eventi && grep TURNSTILE .env'
# TURNSTILE_SITE_KEY=...   (pubblica, finisce nell'HTML)
# TURNSTILE_SECRET_KEY=... (segreta, sta solo qui)
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan config:cache'
```

Le chiavi si generano su dash.cloudflare.com → Turnstile, con il dominio
`eventi.fabiodalez.it`. Verifica che sia acceso: `curl -s https://eventi.fabiodalez.it/proponi-evento | grep cf-turnstile`.

Se Cloudflare e' irraggiungibile o risponde con un errore proprio, **il modulo
resta aperto** e l'episodio finisce nel log del giorno (`storage/logs/laravel-AAAA-MM-GG.log`): campo esca e
limite di frequenza reggono da soli. E' voluto — un guasto di un terzo non deve
diventare un guasto nostro.

## Le chiavi di produzione (Turnstile, Sentry)

Il controllo `Chiavi di produzione` in `health:check` dice quali mancano.
Nessuna di queste, mancando, rompe qualcosa: il sito funziona, i test passano,
la pipeline è verde — si limita a fare qualcosa di meno, e quel meno si scopre
per caso mesi dopo.

### Turnstile — la protezione dei moduli pubblici

**Senza, «proponi evento» e «registra il tuo locale» accettano invii da
qualunque script.** `Turnstile::rules()` restituisce un array vuoto quando non
è configurato: è la scelta giusta — un modulo che rifiuta tutti perché manca
una chiave sarebbe peggio — ma niente lo segnala.

Le chiavi si prendono da **dash.cloudflare.com → Turnstile → Add site**:
dominio `eventi.fabiodalez.it`, widget mode *Managed*.

**Il widget è legato al nome host, e questo dominio è provvisorio** (§20.1: il
nome definitivo non è ancora deciso). Quando si cambierà, Turnstile smetterà di
validare **senza dire perché** — un widget interrogato da un dominio che non
riconosce risponde no e basta. Conviene aggiungere fin d'ora il dominio nuovo
allo stesso widget appena lo si sa, invece di scoprirlo dai moduli che
rifiutano tutti.

Sentry invece non c'entra col dominio: il DSN resta valido comunque. Escono una *Site Key*
(pubblica, finisce nell'HTML) e una *Secret Key* (che non deve uscire dal
server).

```bash
ssh fabiodalez.it "cd ~/eventi
  printf 'TURNSTILE_SITE_KEY=%s\nTURNSTILE_SECRET_KEY=%s\n' '<site>' '<secret>' >> .env
  /opt/cpanel/ea-php84/root/usr/bin/php artisan config:cache"
```

**Verificare che sia servito davvero**, non solo scritto nel file:

```bash
curl -s https://eventi.fabiodalez.it/proponi-evento | grep -c cf-turnstile   # deve dare ≥ 1
```

Per provare l'integrazione **senza un account**, Cloudflare pubblica due coppie
di chiavi di prova — utili anche in locale:

| site key | secret key | effetto |
|---|---|---|
| `1x00000000000000000000AA` | `1x0000000000000000000000000000000AA` | passa sempre |
| `2x00000000000000000000AB` | `2x0000000000000000000000000000000AA` | rifiuta sempre |

La seconda è quella che serve: con la prima **qualunque gettone viene
accettato**, quindi non dimostra che la validazione funzioni. Con la seconda,
se un invio passa, il codice non sta parlando con Cloudflare.

### Sentry — dove finiscono gli errori

Senza il DSN, un errore in produzione non arriva da nessuna parte: si scopre
leggendo `storage/logs` dopo che qualcuno si lamenta. L'integrazione è già
agganciata (`Integration::handles` in `bootstrap/app.php`) e `send_default_pii`
è **false**, così negli eventi non finiscono dati personali.

Il DSN si prende da **sentry.io → Projects → il progetto → Settings → Client
Keys (DSN)**.

```bash
ssh fabiodalez.it "cd ~/eventi
  printf 'SENTRY_LARAVEL_DSN=%s\nSENTRY_ENVIRONMENT=production\nSENTRY_TRACES_SAMPLE_RATE=0.1\n' '<dsn>' >> .env
  /opt/cpanel/ea-php84/root/usr/bin/php artisan config:cache
  /opt/cpanel/ea-php84/root/usr/bin/php artisan sentry:test"
```

`sentry:test` manda un'eccezione finta: se compare nel cruscotto, è collegato.
`TRACES_SAMPLE_RATE` a `0.1` traccia una richiesta su dieci — su hosting
condiviso tracciarle tutte costa più di quanto renda.

## Manutenzione ordinaria: i tre guasti che non si annunciano

Tutti e tre sono successi. Nessuno fa cadere il sito nel momento in cui accade,
e tutti si presentano più tardi come qualcos'altro — che è il motivo per cui
costano un'indagine invece di cinque minuti.

Il primo posto dove guardare è sempre lo stesso:

```bash
php artisan health:check          # in locale
ssh fabiodalez.it "cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan health:check"
```

### «La pagina iniziale dà 500, le altre no»

**Quasi certamente il disco è pieno**, non il codice. Le altre pagine reggono
perché hanno già la loro cache; la home no, e Laravel non riesce a scrivere né
sessioni né log — per questo il log dell'applicazione è muto e inganna.

```bash
ssh fabiodalez.it "uapi --output=simple Quota get_quota_info | grep -E 'megabytes_(used|remain)'"
```

Se `megabytes_remain` è `0.00`, il colpevole più probabile è un backup morto a
metà. Si tolgono i suoi resti — **solo quelli**, dopo aver verificato che il
backup precedente sia integro:

```bash
ssh fabiodalez.it "cd ~/eventi
  unzip -t storage/app/private/eventi/<il-penultimo>.zip | tail -2   # deve dire 'No errors'
  rm -rf storage/app/backup-temp
  rm -f  storage/app/private/eventi/<quello-troncato>.zip"
```

Da settembre 2026 non dovrebbe più capitare: `SpazioSufficiente` impedisce al
backup di partire se non c'è spazio per finirlo — e non lo stima, prova a
scrivere 64 MB, perché su hosting condiviso `disk_free_space()` riporta il
volume di tutti e non la quota dell'account.

**Il contatore di cPanel è in cache**: dopo aver liberato può restare fermo per
un po'. La prova vera è scrivere un file.

Dal dicembre 2026 la quota è anche un controllo di salute, «Quota dell'account»: legge lo stesso `uapi` una volta l'ora, diventa giallo all'85% e rosso al 93% (`OPS_QUOTA_WARNING_PERCENTAGE`, `OPS_QUOTA_FAILURE_PERCENTAGE`) e avvisa per email come gli altri. «Spazio su disco» resta, ma guarda il volume di tutti gli account: sono due guasti diversi. Dopo aver liberato spazio il controllo si aggiorna alla lettura successiva, entro un'ora.

### I log non crescono più da soli

`storage/logs` aveva due cose che crescevano senza limite: `schedule.log` e `queue.log`, su cui il cron accoda una riga al minuto (117 MB e 11 MB il 2 dicembre 2026), e i log giornalieri dell'applicazione, di cui Monolog conta i file e non i giorni. Ogni notte alle 04:35 `logs:prune` accorcia i primi due alla coda recente quando superano 10 MB (ne tiene 1) e cancella i `laravel-AAAA-MM-GG.log` più vecchi di `LOG_DAILY_DAYS` giorni (14). Accorcia sul posto, senza sostituire il file, così il cron che lo tiene aperto con `>>` continua a scriverci.

```bash
php artisan logs:prune --dry-run   # dice cosa farebbe e quanto pesa la cartella
php artisan logs:prune
```

In produzione i log sono `LOG_STACK=daily` e `LOG_LEVEL=warning`: il file da guardare è quello del giorno, non `laravel.log`.

### «Il sito è diventato lento e non ho toccato niente»

Guardare **il peso delle locandine** prima del codice:

```bash
php artisan health:check | grep -A 2 'Peso delle locandine'
php artisan media:compress-oversized --dry-run    # quali e quanto pesano
php artisan media:compress-oversized              # le ricomprime
```

Le conversioni nuove restano nel tetto da sole (`CompressOversizedConversion`);
il comando serve per lo storico, o dopo un import massiccio. Quelle che non
rientrano nemmeno alla qualità minima vengono lasciate com'erano e nominate
nell'esito: lì il problema è l'originale, e va risolto da chi l'ha caricato.

Se le immagini sono a posto, il sospetto successivo è che manchino le varianti
**AVIF**: senza, la stessa locandina pesa da tre a cinque volte tanto.

```bash
find storage/app/public -name '*-card.webp' | wc -l
find storage/app/public -name '*-card-avif.avif' | wc -l   # devono somigliarsi
php artisan tinker --execute="var_dump(App\Support\Media\AvifSupport::available());"
```

### «Nessuno si lamenta, quindi va tutto bene»

È il guasto peggiore perché non ha sintomi: **il calendario si svuota**. Chi
apre il sito non trova niente da fare e non torna, e nessuno scrive per dirlo.

```bash
php artisan health:check | grep -A 2 'Copertura del calendario'
```

Avvisa sotto il 70% dei prossimi quattordici giorni con almeno tre date,
fallisce sotto il 40%. Non è un problema tecnico e non si risolve con il
codice: si risolve chiamando i locali. Il piano lo dice già in §2.2 — *«una
piattaforma di eventi che mostra "non ci sono eventi" è morta»* — ed è
l'indicatore che va guardato per primo, prima di qualunque metrica di velocità.

## Vedere le email in sviluppo

**Non serve una libreria PHP.** Laravel ha già due modi di non spedire davvero,
e per guardare i messaggi c'è Mailpit — che su questa macchina è già installato
(`brew install mailpit`).

| come | cosa fa | quando conviene |
|---|---|---|
| `MAIL_MAILER=log` | scrive il messaggio nel log del giorno in `storage/logs`, a livello `debug` (serve `LOG_LEVEL=debug`) | zero dipendenze, ma leggere un HTML dentro un log è penoso |
| `MAIL_MAILER=array` | tiene i messaggi in memoria e non li scrive | nei test: è quello che usa `Mail::fake()` |
| **Mailpit** | server SMTP finto con una casella nel browser | **il modo normale di lavorare**: si vede il messaggio come lo vedrà chi lo riceve |

Mailpit si avvia così:

```bash
mailpit --smtp 127.0.0.1:1025 --listen 127.0.0.1:8025
# oppure, per averlo sempre: brew services start mailpit
```

e in `.env`:

```
MAIL_MAILER=smtp
MAIL_HOST=127.0.0.1
MAIL_PORT=1025
```

La casella è su **http://127.0.0.1:8025** e ha anche un'API, comoda per
verificare un invio da riga di comando senza aprire il browser:

```bash
curl -s http://127.0.0.1:8025/api/v1/messages | jq '.messages[0].Subject'
```

**Niente cifratura verso Mailpit**: il campo va lasciato vuoto. Con `tls`
selezionato la connessione fallisce, ed è l'errore più facile da fare provando
la pagina di configurazione della posta (D50) contro la casella locale.

**Non spedirà mai a un indirizzo vero**, ed è il punto: qualunque destinatario
si scriva, il messaggio resta lì. È la sola configurazione con cui si può
provare in pace un invio massivo di promemoria.

## Misurare Lighthouse a mano

La pipeline lo fa da sola (lavoro `lighthouse`, D37). Per rifare la stessa
misura in locale servono database popolato, coda smaltita e nginx davanti:

```bash
mysql -h 127.0.0.1 -P 3307 -u root --skip-password -e "CREATE DATABASE IF NOT EXISTS eventi_lh"
DB_DATABASE=eventi_lh php artisan migrate:fresh --seed --force
DB_DATABASE=eventi_lh php artisan queue:work --stop-when-empty   # senza, niente WebP/AVIF

TMP=$(mktemp -d)
sed -e "s|__ROOT__|$PWD/public|g" -e "s|__PORT__|8080|g" -e "s|__APP_PORT__|8000|g"     -e "s|__MIME__|/opt/homebrew/etc/nginx/mime.types|g" -e "s|__TMP__|$TMP|g"     .github/lighthouse/nginx.conf.template > "$TMP/nginx.conf"

( cd public && DB_DATABASE=eventi_lh APP_URL=http://127.0.0.1:8080 APP_DEBUG=false   nohup php -S 127.0.0.1:8000 ../vendor/laravel/framework/src/Illuminate/Foundation/resources/server.php > "$TMP/php.log" 2>&1 & )
nginx -c "$TMP/nginx.conf" -p "$TMP" &

export CHROME_PATH="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
export LHCI_BASE_URL=http://127.0.0.1:8080
export LHCI_EVENT_URL=$(curl -s http://127.0.0.1:8080/feed.rss | grep -oE '<link>[^<]+/eventi/[^<]+</link>' | head -1 | sed -E 's|</?link>||g')
npx lhci autorun --config=lighthouserc.cjs
```

Oltre ai tre punteggi il lavoro si ferma su quattro misure che non dipendono dalla rete simulata: spostamento dell'impaginazione sopra 0,1, tempo di blocco sopra 300 ms, più di 75 kB di script o di 40 kB di fogli di stile trasferiti per pagina. L'LCP resta un avviso (D55). I numeri e le loro ragioni stanno in `lighthouserc.cjs`; `LighthouseBudgetTest` li tiene fermi.

Tre cose che sembrano dettagli e falsano tutto:

- **`php -S` e non `php artisan serve`.** Il secondo legge lo standard output
  del figlio da una pipe; appena la shell che l'ha lanciato esce, ogni risposta
  esce con un `Notice: Broken pipe` prima del `<!doctype>`. Il sintomo e' un
  SEO a 0.83 con `robots.txt` invalido e «pagina senza meta description», e non
  c'entra niente col sito.
- **la coda va smaltita**: senza le varianti WebP/AVIF la Performance perde
  undici punti.
- **il banco resta piu' lento della produzione** di circa un secondo e mezzo di
  LCP, perche' parla HTTP/1.1. La misura che conta e' quella sul sito vero:
  `npx lighthouse https://eventi.fabiodalez.it/ --only-categories=performance,accessibility,seo`.

## Pagine statiche (issue #160)

Le pagine che `CachePage` conserva per gli anonimi possono essere servite da LiteSpeed come file, senza avviare PHP. Come funziona e cosa resta a PHP: [FRONTEND-CACHE](FRONTEND-CACHE.md), «Pagine statiche». Accese il 4 dicembre 2026 dopo la verifica qui sotto (D73). Sul server `php` è la 8.3: i comandi usano il percorso completo della 8.4.

### Prima di accendere: le regole sono arrivate

Il rilascio che porta le regole cambia `public/.htaccess`. Il file versionato finisce ora con lo stesso blocco che cPanel aggiunge (`AddHandler application/x-httpd-ea-php84`), identico: `deploy:pull` toglie quello aggiunto da cPanel sul file vecchio, allinea, e il file nuovo lo riporta. Da lì in poi il file sul server è quello versionato, cPanel non ha niente da aggiungere e i rilasci successivi non hanno niente da togliere. Il rilascio stesso chiede la home dopo `up` e fallisce in modo visibile se non risponde 200. Dopo quel rilascio:

```bash
ssh fabiodalez.it "cd ~/eventi && git status --short public/.htaccess && grep -c pagine-statiche public/.htaccess && grep -c 'AddHandler application/x-httpd-ea-php84' public/.htaccess"
curl -s -o /dev/null -w '%{http_code}\n' https://eventi.fabiodalez.it/
```

Il primo non deve stampare righe di `git status`, deve contare le regole (più di zero) e un solo `AddHandler`; il secondo deve dire 200 (sotto PHP 8.3 l'applicazione non parte). Se dice 500: «La home non risponde dopo un rilascio» qui sopra.

### La misura di prima

Trenta richieste alla stessa pagina, tempo fino al primo byte, mediana e novantesimo percentile. Da lanciare da casa, non dal server, la sera e la mattina:

```bash
for i in $(seq 1 30); do curl -s -o /dev/null -w '%{time_starttransfer}\n' https://eventi.fabiodalez.it/eventi; done | sort -n | awk '{a[NR]=$1} END {print "mediana", a[int(NR/2)+1], "p90", a[int(NR*0.9)]}'
```

Ripeterla per `/` e `/eventi/oggi`, e annotare i numeri.

### Accendere

```bash
ssh fabiodalez.it "cd ~/eventi && grep -q '^PAGE_CACHE_STATIC=' .env || echo 'PAGE_CACHE_STATIC=true' >> .env"
ssh fabiodalez.it "cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan config:cache && /opt/cpanel/ea-php84/root/usr/bin/php artisan page-cache:warm && /opt/cpanel/ea-php84/root/usr/bin/php artisan page-cache:static"
```

`PAGE_CACHE_STATIC_MAX_MB` (predefinito 100) è il tetto della cartella. L'ultimo comando dice quante copie ci sono e quanto pesano: dopo `page-cache:warm` almeno sei.

### Verificare che LiteSpeed rispetti le regole

Ogni comando, la riga da guardare:

```bash
curl -sD - -o /dev/null https://eventi.fabiodalez.it/eventi | grep -iE '^(HTTP|x-page-cache|content-security-policy|cache-control|strict-transport|x-frame-options|set-cookie)'
```

Atteso: `HTTP/2 200`, `x-page-cache: static`, `cache-control: no-cache, private`, la CSP con `frame-ancestors 'self'`, `x-frame-options: SAMEORIGIN`, `strict-transport-security: max-age=31536000; includeSubDomains`, **nessun** `set-cookie`. Se dice `miss` o `hit` la pagina l'ha servita PHP: ripetere una volta (la prima visita scrive il file). L'HSTS non dipende dal secondo giro delle regole (la variabile nasce con la riscrittura stessa): se manca, LiteSpeed non passa le variabili di `RewriteRule [E=]` a `Header env=`, e allora mancano anche le altre intestazioni della copia; spegnere e segnalarlo.

```bash
curl -s https://eventi.fabiodalez.it/eventi | grep -o '<meta http-equiv="Content-Security-Policy"[^>]*>'
curl -sD - -o /dev/null -H 'Cookie: incitta_dinamico=1' https://eventi.fabiodalez.it/eventi | grep -i x-page-cache
curl -sD - -o /dev/null 'https://eventi.fabiodalez.it/eventi?q=jazz' | grep -i x-page-cache
curl -sD - -o /dev/null -H 'Accept: application/json' https://eventi.fabiodalez.it/eventi | grep -i x-page-cache
curl -s -o /dev/null -w '%{http_code}\n' -X POST https://eventi.fabiodalez.it/eventi
curl -s -o /dev/null -w '%{http_code}\n' https://eventi.fabiodalez.it/pagine-statiche/
curl -s -o /dev/null -w '%{http_code}\n' https://eventi.fabiodalez.it/%70agine-statiche/
curl -s -o /dev/null -w '%{http_code}\n' --path-as-is https://eventi.fabiodalez.it/eventi/../pagine-statiche/
curl -sD - -o /dev/null 'https://eventi.fabiodalez.it/eventi?utm_source=prova' | grep -i x-page-cache
```

Attesi, nell'ordine: la `<meta>` con `script-src` fatta di `'sha256-…'` e `https://eventi.fabiodalez.it/build/` (niente `'unsafe-inline'`); `hit` o `miss` (chi è collegato passa da PHP); nessuna riga (la ricerca non è in cache); nessuna riga; `405` (PHP risponde al POST come prima); `403` tre volte (la cartella non si apre da fuori, comunque si scriva l'indirizzo); `static`.

**Con il sito in manutenzione** le regole non servono le copie: `artisan down` scrive `storage/framework/down`, che le regole cercano accanto a `public/` (`%{DOCUMENT_ROOT}/../storage/framework/down`). Da provare una volta, in un momento tranquillo:

```bash
ssh fabiodalez.it "cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan down --retry=60"
curl -sD - -o /dev/null https://eventi.fabiodalez.it/eventi | grep -iE '^HTTP|x-page-cache'
ssh fabiodalez.it "cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan up"
```

Atteso `503` e nessun `x-page-cache: static`. Se LiteSpeed servisse comunque la copia (il controllo `-f` sul percorso con `..` non funziona lì), durante un rilascio gli anonimi vedrebbero le pagine di prima invece della manutenzione: non è un danno, ma da quel momento prima di un `down` a mano va lanciato `php artisan page-cache:static --purge` (il rilascio non lo fa).

**Chi è collegato.** Il cookie `incitta_dinamico` lo scrive PHP, a copie accese, a ogni risposta del sito e dei tre pannelli. Una sessione già aperta prima dell'accensione non lo ha ancora: finché non apre una pagina servita da PHP (la scheda di un evento, una ricerca, un pannello, qualunque pagina non ancora copiata) può ricevere dal disco la pagina anonima, uguale per tutti (in alto «Accedi» al posto del suo nome). Mai i dati di qualcun altro: nel file non c'è niente di una sessione. Dalla prima risposta di PHP in poi passa sempre da PHP.

Poi dal browser, con un account collegato: aprire la home e guardare negli strumenti per sviluppatori, scheda Rete, le intestazioni del documento: `X-Page-Cache` non deve mai essere `static`. Da anonimo, nella stessa scheda, dopo il caricamento deve partire una richiesta a `/pagina/frammenti` sulle pagine con sponsorizzazioni o «In corso», e le card sponsorizzate devono avere `data-sponsorship-token` pieno.

### La misura di dopo

Lo stesso comando di «prima», più lo stesso con il cookie che forza PHP, per avere i due numeri nella stessa ora:

```bash
for i in $(seq 1 30); do curl -s -o /dev/null -w '%{time_starttransfer}\n' https://eventi.fabiodalez.it/eventi; done | sort -n | awk '{a[NR]=$1} END {print "statica: mediana", a[int(NR/2)+1], "p90", a[int(NR*0.9)]}'
for i in $(seq 1 30); do curl -s -o /dev/null -w '%{time_starttransfer}\n' -H 'Cookie: incitta_dinamico=1' https://eventi.fabiodalez.it/eventi; done | sort -n | awk '{a[NR]=$1} END {print "PHP: mediana", a[int(NR/2)+1], "p90", a[int(NR*0.9)]}'
```

### Spegnere

```bash
ssh fabiodalez.it "cd ~/eventi && sed -i 's/^PAGE_CACHE_STATIC=.*/PAGE_CACHE_STATIC=false/' .env && /opt/cpanel/ea-php84/root/usr/bin/php artisan config:cache && /opt/cpanel/ea-php84/root/usr/bin/php artisan page-cache:static --purge"
```

L'ultimo comando svuota la cartella subito; senza, lo fa la potatura entro un minuto. Le regole di `.htaccess` restano e, a cartella vuota, non fanno niente. Se qualcosa va storto con LiteSpeed (403 o pagine bianche dove non dovrebbero esserci) basta questo: non serve un rilascio.

## File che non vanno mai sincronizzati

Alcuni percorsi esistono su entrambe le macchine ma il loro contenuto corretto
dipende da **dove** si trovano. Il deploy li esclude e li rigenera sul server;
copiarli rompe la produzione in modi che non assomigliano alla causa.

| File | Cosa succede se lo si copia |
|---|---|
| `public/storage` | Symlink assoluto: punta a un percorso del Mac. Nessuna immagine si carica, restano i segnaposto sfocati |
| `bootstrap/cache/packages.php` | Elenca i provider delle dipendenze di sviluppo, assenti in produzione: HTTP 500 su tutto, `Class "Laravel\Pail\PailServiceProvider" not found` |
| `public/.htaccess` | Al contrario: questo **deve** essere versionato, perche contiene la direttiva che forza PHP 8.4 (vedi sopra) |
| `storage/app/private/` | E dove vivono i backup (§16), gli snapshot dei rilasci **e il marcatore di installazione** (`install.lock`, D42). Sta fuori dal repository e `deploy:pull` non la tocca: copiarla da un'altra macchina, o cancellarla, toglierebbe ogni copia — proprio il gesto dopo il quale un backup serve di piu — e riaprirebbe il wizard di installazione su un sito vivo |

Se la produzione risponde 500 subito dopo un rilascio, il primo posto da
guardare e questo elenco.

## Verifiche rapide

```bash
# il sito risponde
curl -sS -o /dev/null -w '%{http_code}\n' https://eventi.fabiodalez.it/

# code in attesa e fallite
ssh fabiodalez.it 'cd ~/eventi && ea-php84 artisan queue:monitor default'
ssh fabiodalez.it "mysql -u fabiodal_eventi -p'<pass>' fabiodal_eventi -e 'SELECT COUNT(*) FROM failed_jobs'"

# notifiche programmate in attesa
ssh fabiodalez.it "mysql ... -e \"SELECT status, COUNT(*) FROM scheduled_notifications GROUP BY status\""

# log
ssh fabiodalez.it 'tail -50 ~/eventi/storage/logs/laravel-$(date +%F).log'
ssh fabiodalez.it 'tail -20 ~/eventi/storage/logs/queue.log'
```

## Backup (§16)

Il backup gira **da solo**, dallo scheduler: `backup:run` alle 03:40,
`backup:clean` alle 04:40 (conserva solo la copia più recente, come richiesto il 14 settembre 2026),
`backup:monitor` alle 09:00. Le copie stanno in
`/home/fabiodal/eventi/storage/app/private/eventi/`.

```bash
# copia a mano, adesso
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan backup:run'

# che cosa c'e, e da quanto
ssh fabiodalez.it 'ls -lh ~/eventi/storage/app/private/eventi/'
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan backup:list'
```

**Quando qualcosa non va, l'email arriva a `OPS_ALERT_EMAIL`** — backup
fallito, pulizia fallita, e soprattutto *backup piu vecchio di un giorno*, che
e il caso in cui il comando non e partito affatto e quindi non ha fallito
niente. Se quella variabile e vuota in `.env`, **nessun allarme parte**: e la
prima cosa da controllare quando si sospetta che il sistema stia tacendo.

Portare le copie fuori dal server (un backup che vive solo sulla macchina che
protegge non protegge da un guasto di quella macchina): riempire le credenziali
`AWS_*` in `.env` e mettere `BACKUP_DISKS=local,s3`.

## Stato del sistema (§16)

Endpoint **protetto**, per il monitor di uptime. La chiave e `OPS_HEALTH_TOKEN`
in `.env`; **senza chiave l'endpoint risponde 404 a chiunque**, di proposito.

```bash
# vivo o degradato: 200 oppure 503
curl -sS -o /dev/null -w '%{http_code}\n' \
  -H "X-Secret-Token: <token>" https://eventi.fabiodalez.it/stato

# quale controllo e rosso (stessa chiave, anche in query string)
curl -sS -H "X-Secret-Token: <token>" "https://eventi.fabiodalez.it/stato/completo" | python3 -m json.tool

# rieseguire i controlli adesso invece di leggere l'ultimo esito
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan health:check'
```

I tredici controlli (`OperationsServiceProvider`): database, cache, spazio su disco (il volume condiviso dell'hosting: giallo al 95%, rosso al 98%), quota dell'account (letta con `uapi` una volta l'ora: giallo all'85%, rosso al 93%; saltato dove `uapi` non esiste), sito in manutenzione (rosso oltre i dieci minuti), coda dei lavori, ultima esecuzione dello scheduler, sorgenti di import (§14.2: rosso se sono **tutte** in errore, giallo se ne e caduta qualcuna), comandi schedulati, copertura del calendario, backup recente, peso delle locandine, chiavi di produzione. Lo stato si **rilegge**: lo salva `health:check` ogni cinque minuti, l'endpoint non lo ricalcola.

`health:check` gira anche a sito in manutenzione, ed e l'unico modo di sapere che un rilascio ha lasciato il sito chiuso. In quel frangente coda e comandi schedulati risultano saltati, non rossi: a sito chiuso sono fermi per costruzione. Un controllo saltato non fa rispondere 503 a `/stato` (`treat_skipped_as_failure` in `config/health.php`).

## I lavori al minuto

`ticketing:promote`, `social:publish-due`, `events:publish-due` e le abilitazioni appena cominciate girano dentro `scheduler:tick`, fuori da `schedule-monitor`. Il controllo di salute «Lavori al minuto» diventa rosso quando lo stesso lavoro fallisce cinque volte di fila (`OPS_MINUTE_TICK_ALERT_FAILURES`) o quando un lavoro non riesce da più di trenta minuti (`OPS_MINUTE_TICK_ALERT_MINUTES`), anche senza errori: è il caso di un lavoro saltato giro dopo giro perché il suo blocco è rimasto preso. A sito chiuso tace. L'email nomina il lavoro, quante volte è fallito e un riassunto dell'errore (classe e punto del codice, senza il messaggio, che può contenere dati personali); il messaggio intero è nel log dell'applicazione.

```bash
ssh fabiodalez.it 'cd ~/eventi && tail -50 storage/logs/laravel-$(date +%F).log'                              # l'errore intero
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan scheduler:tick --only=ticketing:promote'   # prova con l'output a video
```

Ogni lavoro ha un blocco contro le sovrapposizioni di al massimo quindici minuti (`MinuteTick::JOBS`). Un errore fatale lo rilascia alla chiusura del processo; un processo ucciso dall'hosting no, e il lavoro resta fermo fino alla scadenza del blocco: al massimo un quarto d'ora, non più un giorno come con i 1440 minuti predefiniti che aveva la lista d'attesa. Se il controllo dice «ultimo successo N minuti fa» senza errori, il blocco è preso: aspettare la scadenza, oppure toglierlo con `php artisan cache:forget scheduler-tick:<nome>`, solo se nessun `scheduler:tick` è in corso (`ps aux | grep scheduler:tick`).

## Comandi schedulati: accorgersi che uno ha smesso di girare

`spatie/laravel-schedule-monitor` tiene il registro, il controllo di stato
"Comandi schedulati" lo traduce in un allarme via email.

```bash
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan schedule-monitor:list'
```

**Dopo ogni modifica a `routes/console.php`** il registro va riallineato, o il
comando nuovo resta fuori dalla sorveglianza:

```bash
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan schedule-monitor:sync'
```

Lo fa gia il deploy a ogni rilascio, e lo scheduler alle 03:05: questa riga
serve per una modifica applicata a mano. Se il controllo di stato dice
«fuori sorveglianza», e questo il comando da dare.

## Sponsorizzazioni

Le campagne si aprono da `/admin/sponsorships`, e le vede solo chi ha il
permesso `sponsorships.manage`: amministratore e amministratore di sistema. Il
moderatore no — decidere cosa compare a pagamento è una scelta commerciale, non
editoriale — e nemmeno il referente del locale, che però le trova in sola
lettura sui propri eventi in `/gestione/sponsorizzazioni`.

**Per aprirne una** servono cinque cose: l'evento, la collocazione, la finestra,
il nome del committente e lo stato `Attiva`. La città non si chiede: viene
dall'evento. Il committente compare al pubblico accanto alla scritta
«Sponsorizzato», quindi va scritto come deve leggersi.

**Se una campagna non compare**, si controlla in quest'ordine:

1. lo stato è `Attiva` (una bozza non compare mai, qualunque cosa dica la finestra);
2. `adesso` sta dentro la finestra — le date sono in UTC nel database e nel fuso
   della città nel modulo;
3. **l'evento è ancora pubblicato**: è la condizione che si dimentica. Una
   campagna viva su un evento annullato o ritirato non compare, di proposito;
4. l'evento ha ancora almeno una data futura: una campagna su una serata già
   passata non si disegna;
5. per il foglio della mappa soltanto, la campagna dev'essere su un evento **di
   quel locale**.

**Se ce ne sono più d'una per la stessa collocazione**, ne compare comunque una
sola: le altre si dividono lo spazio secondo il piano di consegna (D70). Chi ha
la priorità più alta sta davanti; a pari priorità le campagne a visualizzazioni
prendono la quota che serve a finire in tempo, quelle a periodo il resto in
proporzione al peso. L'apertura della home cambia ogni mezz'ora (la durata della
cache), card e cima dell'elenco a ogni visita, il banner a ogni richiesta.
Un'abilitazione con molti eventi è un posto solo. Il tetto è nel codice
(`SponsorshipPlacement::limit()`), non in configurazione: alzarlo è una
decisione di prodotto e si prende leggendo quel metodo, dove è spiegata.

**Le misure sono una stima al ribasso.** Si contano dal browser — le pagine
stanno in cache almeno trenta minuti, e un contatore lato server direbbe una
visualizzazione per copia salvata invece di una per visitatore — quindi chi
blocca gli script non viene contato. Va detto nel contratto, non lasciato
intendere. Una visualizzazione si conta quando metà della card resta nello
schermo per un secondo di fila, con un gettone usa e getta che il server ha
messo nella card: lo stesso gettone conta una volta sola. Non contano i
programmi automatici, la redazione e i membri del committente collegati.

**Se una campagna a visualizzazioni non avanza**, si controlla: che il piano sia
recente (`php artisan sponsorships:plan --city=<id>` lo ricostruisce e dice
quante unità ha trovato); che `sponsorship_impression_nonces` riceva righe nuove
quando si guarda una card da anonimi, in una finestra senza estensioni che
bloccano gli script; che lo stato nella scheda non sia «a rischio», cioè che
l'obiettivo ci stia nel traffico previsto. Le stime restano «provvisorie» finché
`sponsorship_slot_hourly` non ha 14 giorni di dati.

**Dopo il deploy di D70** si controlla che il cron esegua `sponsorships:plan`
(il piano in cache deve avere meno di 120 secondi) e che una visita anonima alla
home produca una visualizzazione sola.

**Cosa non si può spegnere**, e non per scelta di stile: la fascia
«Sponsorizzato» col nome del committente, il `rel="sponsored"` sul collegamento
e il campo `sponsored` nell'API. La pubblicità dev'essere riconoscibile come
tale (Codice del Consumo, art. 22-23) e un link pagato va marcato per i motori
di ricerca. Se qualcuno chiede di toglierla, la risposta è no.

### Acquisto dal pannello e Stripe (D59)

Locali (`/gestione/sponsorizzazioni`) e organizzatori (`/organizza/sponsorizzazioni`)
comprano un periodo scegliendo da `/admin/sponsorship-prices` (il listino:
posizione × mesi × prezzo, IVA inclusa) e pagano con carta su Stripe Checkout.
L'ordine arriva in `/admin/sponsorship-orders` con lo stato «Pagato, da
approvare» e una email alla redazione; **Approva** crea l'abilitazione pagata
con il periodo che parte da quel momento, **Rifiuta** rimborsa su Stripe e manda
la motivazione a chi ha ordinato. Le abilitazioni manuali e gratuite si creano
come prima da `/admin/sponsorship-grants`, ora anche per un organizzatore.

**Chiavi, nel `.env` del server** (poi `php artisan config:cache`):

```
STRIPE_KEY=pk_live_…
STRIPE_SECRET=sk_live_…
STRIPE_WEBHOOK_SECRET=whsec_…
```

Senza `STRIPE_SECRET` il pulsante «Acquista una sponsorizzazione» non compare
e il resto del sito non cambia. Il `STRIPE_WEBHOOK_SECRET` si ottiene creando
nel pannello Stripe (Developers → Webhooks) un endpoint su
`https://<dominio>/webhooks/stripe` con gli eventi `checkout.session.completed`
e `checkout.session.async_payment_succeeded`. Senza, ogni webhook risponde 400
e gli ordini restano «in attesa di pagamento» finché la persona non torna sul
pannello dopo il checkout (la pagina rilegge la sessione da Stripe e, se è
pagata, segna l'ordine pagata lo stesso).

**Se un ordine pagato non risulta pagato:** controllare in Stripe che il
webhook sia arrivato con 200; se è 400, il segreto nel `.env` non è quello
dell'endpoint. Basta che la persona riapra `/gestione/sponsorizzazioni` dal
collegamento di ritorno (`?order=ID&session_id=…`) per riconciliare.

**Se un rimborso fallisce**, l'ordine resta rifiutato e la nota della
decisione riporta l'errore: il rimborso si fa a mano dalla dashboard di Stripe
sul `payment_intent` indicato nella colonna «Riferimento».

## Interruttori di funzione (Pennant)

```bash
PHP=/opt/cpanel/ea-php84/root/usr/bin/php

# spegnere l'import dei calendari di una citta (§14.2)
ssh fabiodalez.it "cd ~/eventi && $PHP artisan feature:set city-import --city=padova --off"
ssh fabiodalez.it "cd ~/eventi && $PHP artisan feature:set city-import --city=padova"

# spegnere la newsletter del weekend per tutti (§15.9)
ssh fabiodalez.it "cd ~/eventi && $PHP artisan feature:set newsletter --off"
```

La decisione e una riga nella tabella `features`, e **vince sui valori di
`config/pennant.php`**: quelli valgono solo per un ambito su cui nessuno ha
ancora deciso — una citta appena creata. Per rimettere tutto ai valori
predefiniti: `php artisan pennant:purge`.

Spegnere la newsletter toglie il consenso dai moduli e svuota la
programmazione del giovedi, ma **non revoca i consensi gia dati**: sono un atto
delle persone, non una funzione del sistema.

## Community e verifica WhatsApp

`COMMUNITY_ENABLED=false` spegne la community: le pagine rispondono 404 e i
collegamenti spariscono da menu e area personale. La verifica WhatsApp ha un
interruttore suo, `WHATSAPP_VERIFICATION_ENABLED`, e **si accende per ultimo**.

Checklist, nell'ordine:

1. **`WHATSAPP_PHONE_HASH_KEY` prima di tutto.** Senza, la verifica risulta
   «non disponibile» anche con l'interruttore acceso. L'installer la genera
   sulle installazioni nuove; altrimenti:
   `php -r 'echo base64_encode(random_bytes(32)), PHP_EOL;'`.
   **Attenzione ai server con verifiche già fatte** prima di questa chiave: le
   impronte sono state calcolate con `APP_KEY`. Per non riaprire quei numeri la
   chiave dedicata va impostata al valore esatto di `APP_KEY` (prefisso
   `base64:` compreso), oppure quegli utenti vanno fatti riverificare.
2. **Mai cambiarla a mano**: ogni impronta cambierebbe e i numeri già usati
   tornerebbero liberi. Per ruotarla c'è la procedura qui sotto.
3. `KAPSO_API_KEY`, `KAPSO_PHONE_NUMBER_ID` e i nomi dei template approvati.
4. `WHATSAPP_VERIFICATION_ENABLED=true`, poi `php artisan config:cache`.
5. Una prova con un numero di test autorizzato, controllando che nei log non
   compaiano chiave, destinatario o codice.

**Leggere lo storico dei tentativi** (pannello, utente → Storico tentativi
WhatsApp): *Inviato* vuol dire che Kapso ha accettato il messaggio oppure che
la connessione è caduta dopo la partenza — in quel caso l'app ha ricevuto
`delivery: "uncertain"` e il codice resta valido. *Invio fallito* vuol dire che
il messaggio non è partito: il codice precedente dell'utente resta valido e il
tentativo non consuma i limiti orari e giornalieri.

**Limiti d'invio.** Ogni account ha i suoi (tre codici l'ora, cinque al giorno)
e le richieste fatte da un altro account sul suo numero non li consumano: un
estraneo non può più chiudere fuori il titolare. Il numero ha un tetto proprio,
`number_foreign_daily_limit` in `config/community.php` (3): nelle ultime 24 ore
ne ricevono il codice al massimo tre account, ciascuno entro i propri limiti.
Se un utente segnala «troppi codici» senza averne chiesti, nello storico dei
tentativi di quel numero compaiono gli altri account.

**Impronte dei sospesi cancellati.** Chi è sospeso e cancella l'account lascia
l'impronta del numero e la data della sospensione, per non reiscriversi con lo
stesso numero. Dopo 24 mesi dalla sospensione
(`suspended_fingerprint_retention_months`) le elimina
`community:prune-fingerprints`, ogni notte; l'informativa lo dichiara. Per
vedere quante se ne andrebbero adesso, senza toccare nulla:

```bash
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan community:prune-fingerprints --dry-run'
```

### Ruotare WHATSAPP_PHONE_HASH_KEY

Le impronte si ricalcolano dai numeri cifrati con `community:rehash-phones`.
La chiave nuova è quella già in configurazione; la vecchia il comando la legge
**solo** dall'ambiente del processo, mai da un'opzione (finirebbe in `ps`) né
da `.env` (dove `config:cache` la congelerebbe e resterebbe lì dimenticata).

Tutti i passi si eseguono **sul server**, in una sessione `ssh fabiodalez.it`,
dentro `~/eventi`, con lo stesso `PHP` del resto del runbook:

```bash
cd ~/eventi
PHP=/opt/cpanel/ea-php84/root/usr/bin/php
```

1. **Backup del database**, come nella sezione «Backup».
2. `$PHP artisan down`: pochi secondi, ma fra la chiave nuova in configurazione
   e il ricalcolo lo stesso numero potrebbe finire su un secondo account.
3. Scrivi la chiave **nuova** in `.env` al posto di `WHATSAPP_PHONE_HASH_KEY`
   e tieni la vecchia a portata di mano.
4. `$PHP artisan config:cache`.
5. Fai leggere la chiave vecchia alla shell, senza che compaia a schermo né
   nella cronologia (vale qualunque sia la configurazione della shell: la
   chiave non sta mai sulla riga di comando):

   ```bash
   read -rs OLDKEY
   ```

   Incolla la chiave vecchia e premi Invio; non si vede nulla, è normale.
6. La prova, che classifica e non scrive:

   ```bash
   WHATSAPP_PHONE_HASH_PREVIOUS_KEY="$OLDKEY" $PHP artisan community:rehash-phones --dry-run
   ```

7. Lo stesso comando senza `--dry-run`:

   ```bash
   WHATSAPP_PHONE_HASH_PREVIOUS_KEY="$OLDKEY" $PHP artisan community:rehash-phones
   ```

8. Togli la chiave vecchia dalla shell e riapri il sito:

   ```bash
   unset OLDKEY
   $PHP artisan up
   ```

**Come leggere il resoconto.** *Già con la chiave nuova*: niente da fare, ed è
ciò che mostra una seconda esecuzione. *Da ricalcolare*: impronte della chiave
vecchia, riscritte con la nuova. *Non riconosciute*: non tornano con nessuna
delle due chiavi; quasi sempre la chiave vecchia passata è sbagliata, e il
comando esce con errore **senza aver scritto nulla** (elenca gli id delle
righe, mai numeri o impronte). *Orfane*: impronte di account sospesi e
cancellati, che per scelta non conservano il numero e quindi non si possono
ricalcolare; il comando si ferma finché non lo si rilancia con
`--release-orphans`, che le elimina — **quei numeri banditi tornano
utilizzabili**, e il resoconto dice quanti sono. La data della sospensione
resta. Finita la rotazione la chiave vecchia non serve più da nessuna parte.

## Tracciamento degli errori (Sentry)

`SENTRY_LARAVEL_DSN` vuoto in `.env` significa **spento**: il pacchetto non si
avvia, non apre connessioni e non rallenta niente. Per accenderlo basta il DSN
(vale anche per GlitchTip, che parla lo stesso protocollo). Dopo averlo scritto:
`php artisan config:cache`.

Non escono dati personali: `send_default_pii` e `false` e i parametri delle
interrogazioni SQL sono esclusi (§16).

## Restore del database

Un backup non è valido finché non è stato testato un restore reale (§16 del piano).

```bash
# dump
ssh fabiodalez.it "mysqldump -u fabiodal_eventi -p'<pass>' fabiodal_eventi | gzip > ~/backup-eventi-\$(date +%F).sql.gz"

# restore su un database di prova, MAI direttamente su quello vivo
ssh fabiodalez.it "uapi Mysql create_database name=fabiodal_evtest"
ssh fabiodalez.it "zcat ~/backup-eventi-<data>.sql.gz | mysql -u fabiodal_eventi -p'<pass>' fabiodal_evtest"
# verifica i conteggi, poi elimina il database di prova
```

Il dump prodotto da `backup:run` si ripristina allo stesso modo: dentro lo zip
di `storage/app/private/eventi/` c'è `db-dumps/mariadb-<db>.sql.gz`, che va
passato a `gunzip -c | mysql` su un database di prova, confrontando poi i
conteggi (tabelle, locali, eventi, occorrenze, utenti) con l'originale.

**Restore provato davvero il 2026-09-01** (verifica finale F10, in locale):
archivio di `backup:run --only-db` estratto e ripristinato su un database di
prova → 47 tabelle su 47, conteggi identici all'originale (locali 25, eventi
138, occorrenze 145, utenti 5, pagine 5), database di prova poi eliminato.
Da ripetere sul server dopo il primo `backup:run` di produzione.

## Rotazione dei segreti

```bash
# password del database
ssh fabiodalez.it "uapi Mysql set_password user=fabiodal_eventi password='<nuova>'"
ssh fabiodalez.it "sed -i 's|^DB_PASSWORD=.*|DB_PASSWORD=<nuova>|' ~/eventi/.env"
gh secret set PROD_DB_PASSWORD --repo fabiodalez-dev/eventi --body '<nuova>'
ssh fabiodalez.it 'cd ~/eventi && ea-php84 artisan config:cache'

# chiave di deploy: rigenerala, sostituiscila in ~/.ssh/authorized_keys sul server
# e aggiorna il secret DEPLOY_SSH_KEY
```

## Ambiente di sviluppo

```bash
cd ~/Documents/GitHub/eventi
php artisan migrate:fresh --seed     # MariaDB locale su 127.0.0.1:3307
php artisan serve
npm run dev
./vendor/bin/pest
```

Il database di sviluppo è **MariaDB sulla porta 3307**, non MySQL sulla 3306:
vedi la decisione D4 in `docs/DECISIONS.md`.

## Pagine legali, consenso e analitica (§16)

### I testi si cambiano dal pannello, non con un rilascio

Privacy, cookie policy, termini, chi siamo e contatti vivono nella tabella
`pages` e si modificano da **`/admin` → Pagine informative**. Il corpo e
Markdown: qualunque marcatura HTML scritta nel campo viene scartata alla
lettura, quindi non c'e modo di rompere la pagina (ne di iniettarci qualcosa).

`PageSeeder` scrive i testi iniziali ed e **idempotente in senso stretto**: usa
`firstOrCreate` sullo slug, quindi rieseguirlo **non tocca** le correzioni fatte
dalla redazione. Per far ripartire una pagina dai testi di serie va prima
cancellata la riga.

```bash
# prima installazione (o pagina nuova aggiunta al seeder)
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan db:seed --class=PageSeeder --force'
```

**Il permesso `pages.manage` e nuovo**: al primo rilascio di questa funzione va
rieseguito anche `RolesAndPermissionsSeeder` (vedi la sezione «Dopo una modifica
ai ruoli o ai permessi»), altrimenti `/admin/pages` risponde **403** a un
amministratore che dovrebbe vederla.

### Consenso

`CONSENT_VERSION` in `.env` e la versione dell'informativa a cui si riferisce
ogni scelta registrata. **Cambiarla fa ricomparire il banner a tutti**: e il
gesto da fare quando cambiano le finalita, e l'unico modo perche le scelte
vecchie non valgano per un trattamento nuovo. Non va cambiata per una correzione
di refuso.

```bash
# quante scelte, e quali
ssh fabiodalez.it "mysql ... -e \"SELECT policy_version, action, COUNT(*) FROM consent_logs GROUP BY policy_version, action\""
```

Le righe non si aggiornano mai: chi cambia idea ne aggiunge una con lo stesso
`consent_id`. Nessun indirizzo IP viene conservato.

### Analitica

Tre variabili, **tutte e tre obbligatorie** perche qualcosa parta:

```
ANALYTICS_PROVIDER=plausible   # oppure umami; qualunque altro valore = spento
ANALYTICS_DOMAIN=eventi.fabiodalez.it
ANALYTICS_SRC=https://statistiche.esempio.it/script.js
```

Vuote (**stato predefinito**) il sito non emette alcuno script e non contatta
alcun dominio esterno. Riempite, lo script viene servito **solo** a chi ha
acconsentito alle statistiche: chi non ha ancora scelto vale come chi ha
rifiutato.

Dopo aver riempito le variabili:

```bash
ssh fabiodalez.it 'cd ~/eventi && /opt/cpanel/ea-php84/root/usr/bin/php artisan config:cache'
# verifica: da anonimo senza consenso lo script NON deve comparire
curl -s https://eventi.fabiodalez.it/ | grep -c 'ANALYTICS_SRC-host'
```

`ANALYTICS_SRC` deve essere `https`: uno script in chiaro dentro una pagina
cifrata verrebbe bloccato dal browser, e l'unico segnale sarebbe una riga in
console che nessuno guarda. Per questo, se non lo e, la funzione resta spenta
invece di emettere un tag che non funziona.

**La Cookie Policy legge la configurazione, non un testo fisso**: accendendo o
spegnendo l'analitica, la pagina dice comunque la verita su cosa e attivo.
