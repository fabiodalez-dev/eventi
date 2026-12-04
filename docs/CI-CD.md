# Sviluppo locale e rilascio continuo

Il repository principale è `fabiodalez-dev/eventi`: sito Laravel e sorgenti
Android restano insieme, così le modifiche API e client si verificano nello stesso
commit. Il proprietario ha autorizzato la visibilità pubblica il 7 settembre 2026.
La CI torna sui runner standard GitHub, gratuiti per repository pubblici;
il mirror GitLab rimane privato. Vedere `docs/PUBLIC-REPOSITORY.md`.

## Flusso quotidiano

1. Crea un ramo `fix/nome-intervento` (o un ramo per la nuova funzionalità).
2. Sviluppa e verifica in locale; non committare `.env`, password, backup,
   `vendor`, `public/build` o chiavi Android.
3. Apri una pull request verso `main`: GitHub esegue Pint, PHPStan, tutta la
   suite Pest con MariaDB, build Vite, Lighthouse, test unitari e compilazione
   Android, lint Android, il controllo che `ACCESS_LOCAL_NETWORK` stia solo nel
   manifest di debug (`verifyReleaseLocalNetworkPermission`, da cui dipende anche
   `assembleRelease`) e build di rilascio minificata (firmata con la chiave di
   debug, non pubblicata).
   Pest è suddiviso in tre runner con database indipendenti: nessun test viene
   saltato e le tre parti devono riuscire tutte. Ogni runner esegue la sua
   parte con quattro processi in parallelo (`--parallel --processes=4`), ognuno
   con un database suo creato da Laravel. Degli audit delle dipendenze
   PHP e JavaScript, strumenti di sviluppo inclusi, qui è bloccante solo la
   severità critica: il resto lo segnala il giro notturno (vedi sotto).
   Le PR che toccano biglietti, check-in, sponsorizzazioni, passaggi o
   migrazioni eseguono anche le prove di concorrenza e di migrazione.
4. Unisci solo con controlli verdi. Il push su `main` esegue nuovamente i
   controlli e pubblica automaticamente. Puoi anche usare Actions → CI → Run workflow.
5. Il job Deploy deve essere verde: verifica il commit effettivamente online e
   home, eventi, locali, sitemap, API e login amministrativo.

## Garanzie e limiti

- Action fissate a SHA, permessi in sola lettura tranne pubblicazione degli asset.
- L'ambiente `production` accetta esclusivamente il ramo `main`.
- Nessun segreto viene esposto alle pull request; niente `pull_request_target`.
- Il deploy usa gli stessi asset compilati e conservati dal job dei test,
   senza ricompilare una seconda versione dopo i controlli.
- Manifesto con SHA sorgente e ID della CI; server e asset sono vincolati allo
   stesso commit. Il server acquisisce una revisione precisa, non un ramo mobile.
- Il lucchetto server serializza sia richieste HTTP sia cron/CLI; GitHub non
   cancella un rilascio già in esecuzione per un nuovo push.
- Backup database obbligatorio più copie private di codice e asset prima di
   aggiornare; modifiche tracciate sul server fanno fermare il rilascio, e così
   i file già presenti sul disco (non tracciati o ignorati) in un percorso che
   il commit aggiunge, e un commit che non discende da quello in uso: sempre
   prima di chiudere il sito e senza toccare niente.
- Breve manutenzione durante installazione dipendenze, migrazioni e cache.
   Dopo verifica di database, migrazioni, rotte e asset, il sito riapre.
- Un rilascio che fallisce prima delle migrazioni si annulla da sé e riapre il
   sito sul codice di prima; dalle migrazioni in poi il sito resta chiuso e un
   controllo di salute avvisa (vedi «Migrazioni e recupero»).
- Le immagini social di anteprima hanno un URL versionato sul renderer e sui
   dati: un aggiornamento non riusa il vecchio file nella cache del browser.
- I pacchetti ZIP già generati sono documenti storici: per un nuovo layout usa
   “Prepara le grafiche selezionate”; non si modificano file già pubblicati.

L'hosting non è raggiungibile in modo affidabile dai runner GitHub: il webhook
è un acceleratore, il cron Laravel controlla ogni cinque minuti. Il job non
dichiara successo finché `/release-status` non conferma lo SHA e le pagine
pubbliche non rispondono correttamente. Un timeout è un fallimento visibile.
Le richieste del runner usano IPv4 esplicito, verificato con un controllo TLS
separato: il percorso IPv6 non è disponibile su tutti i runner. La verifica
del certificato non viene mai disabilitata. Se l'hosting restituisce ancora
timeout o un certificato di un altro dominio, serve verificare il percorso
di rete e la configurazione TLS con il provider; non usare `curl -k`.

La protezione dei rami è disponibile sui repository pubblici del piano Free.
Verificare la configurazione effettiva su GitHub: la sola visibilità pubblica
non attiva automaticamente regole di protezione. Il gate di deploy continua
a richiedere tutti i controlli previsti, anche per i push diretti su `main`.

## Audit delle dipendenze: critico subito, il resto di notte

Decisione del 2 dicembre 2026, che sostituisce «tutti gli audit sono bloccanti». Un avviso su un pacchetto di terzi fermava rilasci che non c'entravano: due degli otto fallimenti di `main` negli ultimi sessanta run. Ora in PR e su `main` ferma il lavoro solo un avviso di severità **critica**; tutti gli altri, e i pacchetti abbandonati, li segnala il workflow notturno.

- **PHP.** `composer audit --ignore-severity=…` non basta: gli avvisi che Packagist pubblica senza severità (`severity: null`, per esempio quelli di Filament) non rientrano in nessun livello da ignorare e fermano comunque il comando. Il job «Lint e analisi statica» salva il referto JSON e lo fa leggere a `.github/scripts/composer-audit-gate.cjs`: blocca ciò che è dichiarato `critical`, elenca il resto come avviso nel riepilogo della run. Un referto illeggibile (rete, formato) ferma il job: un audit che non si è potuto fare non è un audit passato.
- **JavaScript.** `npm audit --audit-level=critical`: il referto completo resta nel log, il codice d'uscita dipende solo dagli avvisi critici.
- **Conseguenza da conoscere.** Un avviso senza severità dichiarata non ferma più un rilascio anche se è grave: lo si viene a sapere dalla segnalazione notturna, entro ventiquattro ore.

## Controlli notturni

`.github/workflows/nightly.yml` gira ogni notte alle 03:17 UTC e a mano (Actions → Controlli notturni → Run workflow). Non è un controllo richiesto e non tocca i rilasci. Esegue:

- gli audit completi, `composer audit --locked` e `npm audit`, a tutte le severità e con i pacchetti abbandonati;
- la mutazione, `composer mutation`;
- la suite Pest nei tre shard con una base del seme di Faker diversa ogni notte (il numero della run), per trovare le collisioni che i dati fissi di PR e `main` non incontrano; per rifare un fallimento, `TEST_FAKER_SEED=<base> vendor/bin/pest <file>` in locale, oppure il workflow a mano con la base nel campo «seed»;
- PHPStan al livello massimo, `composer analyse:max`, **come misura e non come allarme**: oggi conta migliaia di errori, e un controllo rosso ogni notte per un motivo noto nasconderebbe gli altri. Il numero è nel riepilogo della run e il referto fra gli allegati; il job è l'unico con `continue-on-error`.

Quando audit, mutazione o suite a seme casuale falliscono, il job «Segnala l'esito» apre la segnalazione «Controlli notturni falliti» con l'elenco e il collegamento alla run; se è già aperta ci aggiunge un commento, e la chiude da sé alla prima notte verde. È l'unico job con `issues: write`; il resto del workflow è in sola lettura. Considera solo le segnalazioni aperte dal workflow stesso: in un repository pubblico il titolo da solo non basta. GitHub disattiva i workflow pianificati dopo sessanta giorni senza attività nel repository: basta un commit per riattivarli.

Il vecchio workflow manuale «Qualità approfondita» è stato assorbito qui: faceva le stesse due cose (livello massimo e mutazione) e non aveva mai girato.

## Prove di concorrenza e di migrazione

`tests/Concurrency` e `tests/Integration` lanciano processi veri, ognuno con la sua connessione al database, oppure cambiano lo schema: non possono stare nella transazione per test degli shard, quindi non sono in nessuna suite di `phpunit.xml`. Le esegue il job «Concorrenza e migrazioni», con un MariaDB e un database suoi (`eventi_test_concorrenza`): sempre su `main` e a mano, e nelle PR che toccano migrazioni, biglietti, check-in, sponsorizzazioni, passaggi, le prove stesse o le dipendenze PHP (l'elenco è in `.github/scripts/ci-scope.cjs`). Quando gira è un controllo richiesto come gli altri. In locale: `DB_DATABASE=eventi_test_concorrenza vendor/bin/pest tests/Concurrency tests/Integration`, su un database dedicato che le prove svuotano e ricreano.

## Migrazioni e recupero

Usare migrazioni additive compatibili con la versione precedente: aggiungere
prima le nuove colonne, distribuire il codice, rimuovere le vecchie in un
rilascio successivo. La suite prova installazione, rollback e nuova migrazione.
Non usare `migrate:fresh`, il seeder generale o rollback automatici in produzione.

Cosa succede quando un passo del rilascio fallisce dipende da dove:

| Dove si ferma | Stato del sito | Cosa fare |
|---|---|---|
| Controlli e backup, prima di `artisan down` (manifesto, asset, modifiche tracciate, file non tracciati o ignorati in collisione, commit che non discende da quello in uso) | aperto, niente toccato | togliere la causa: il giro successivo riparte da solo; per il commit che non discende, RUNBOOK «Rilascio annullato o non avviato» |
| `git merge --ff-only` | riaperto subito, se commit e file tracciati sono quelli di prima | come sopra |
| `composer install`, recupero o estrazione degli asset | riaperto sul codice di prima: `git reset --keep`, `composer install` sul lock di prima, `build.tar.gz` dello snapshot, `deploy:verify`, `optimize` se composer era partito; controllo «Sito in manutenzione» giallo | leggere `storage/app/private/release-failed.json`; il giro automatico riprova lo stesso commit dopo 15 minuti, e dopo due fallimenti di fila non lo riprova più fino a un commit nuovo o a un `deploy:pull` a mano |
| `migrate` e passi successivi, oppure un annullamento che non riesce | **resta in manutenzione** | intervento a mano, vedi RUNBOOK |

Dalle migrazioni in poi il sito **resta in manutenzione** per scelta: non viene esposto uno schema parzialmente aggiornato, e un ritorno automatico al database di prima cancellerebbe le prenotazioni arrivate nel frattempo. Il cron non riprova a modificare un sito già in manutenzione. A sito chiuso lo scheduler esegue comunque `health:check` (`evenInMaintenanceMode()`), e il controllo «Sito in manutenzione» diventa rosso dopo dieci minuti: l'allarme parte per email, senza passare dalla coda, e dice a quale passo si è fermato il rilascio. Coda e comandi schedulati in quel frangente non vengono giudicati, perché a sito chiuso sono fermi per costruzione. Esaminare prima `release-failed.json`, i log di GitHub e `storage/logs`, poi `artisan migrate:status`; non eseguire `up` alla cieca. La procedura passo per passo è in [RUNBOOK](RUNBOOK.md), «Il sito è rimasto in manutenzione dopo un rilascio».

Un limite da conoscere: gli allarmi di salute hanno un freno di un'ora fra un'email e la successiva (`config/health.php`). Se un altro controllo ha già avvisato da meno di un'ora, quello sulla manutenzione arriva allo scadere del freno, non al decimo minuto.

Backup di codice/asset: `storage/app/private/releases/<data>-<sha>/`.
Il database usa il backup Spatie configurato per l'installazione. Questi archivi
non sono pubblici e non viaggiano su GitHub. Verificare e gestire periodicamente
spazio e conservazione dei backup.

Per un difetto applicativo con schema compatibile: creare un commit `git revert`
in un nuovo ramo, testarlo e rilasciarlo tramite la stessa pipeline. Non riscrivere
la storia di produzione. Se il sito è in manutenzione dopo una migrazione fallita,
serve prima una verifica operativa via SSH e una correzione guidata: ripristinare
automaticamente il database potrebbe cancellare prenotazioni arrivate nel frattempo.

Comandi sul server (PHP 8.4):

```sh
cd /home/fabiodal/eventi
/opt/cpanel/ea-php84/root/usr/bin/php artisan migrate:status
/opt/cpanel/ea-php84/root/usr/bin/php artisan deploy:verify
```

Solo dopo avere riallineato e verificato codice, dipendenze, schema e asset,
riaprire con `artisan up`. Conservare il backup e documentare l'incidente.

## Segreti

Il job di deploy usa `ubuntu-24.04-arm`: il 7 settembre 2026 il runner x86 del
rilascio riceveva certificati estranei e timeout dall'hosting, mentre una prova
indipendente ARM verificava hostname, certificato e SHA corretti. Test e build
restano sui runner originali, gli asset vengono sempre dallo stesso commit.
La verifica TLS resta obbligatoria: mai usare `curl -k`. Se il problema ricompare,
confrontare DNS, certificato e raggiungibilità da un secondo runner prima di
intervenire. Il controllo SHA finale non viene saltato.

### Verifica del rilascio su runner nuovi

Il 7 settembre 2026 la diagnosi comparativa ha confermato che DNS di sistema
e DNS pubblico restituiscono entrambi `185.116.60.3`. Un runner riceveva
timeout o il certificato predefinito `*.vhosting-it.com`, mentre un altro
otteneva HTTP 200 e il certificato corretto di `eventi.fabiodalez.it`.
Forzare lo stesso IP con `--resolve` non correggeva il percorso guasto:
non è quindi giustificato fissare l'IP o disabilitare TLS.

La pubblicazione degli asset avviene una sola volta. La verifica pubblica
usa un job separato e, solo se non riesce, riprova fino a due volte su nuovi
runner GitHub ARM. Ogni tentativo deve verificare **insieme** certificato,
SHA atteso, tutte e sei le pagine pubbliche e di nuovo lo SHA. Non si sommano
successi parziali fra tentativi. Il gate finale «Deploy su eventi.fabiodalez.it»
fallisce se nessun tentativo ha completato la verifica o se la pubblicazione
è fallita. I tentativi non riusciti rimangono visibili nei log e nel riepilogo.
`PUBLIC_SITE_URL` è una variabile repository facoltativa per il futuro cambio
dominio (solo origine HTTPS, nessuna credenziale); il webhook conserva la sua
configurazione separata nei Secrets.

Il primo tentativo ha la condizione scritta per esteso (`!cancelled()` e pubblicazione riuscita). Con la sola dipendenza da `deploy` valeva `success()`, che guarda tutta la catena dei job: con Lighthouse in pausa, cioè saltato, il primo tentativo risultava sempre saltato a sua volta e ne restavano due invece di tre.

La risposta dell'innesco non si stampa mai: porta l'output completo del rilascio (comandi, percorsi del server) e i log di questo repository sono pubblici. Resta in un file temporaneo del runner, e `.github/scripts/deploy-trigger.cjs` ne ricava un'annotazione con codice HTTP, stato e nome del passo fallito, cioè una delle etichette scritte in `deploy:pull` (per esempio «migrate»). Il dettaglio dell'errore si legge sul server, in `storage/logs`. Il passo non fallisce mai da solo: l'esito del rilascio lo decide la verifica.

Il workflow manuale «Hosting network diagnostics» confronta i percorsi x86 e
ARM, senza segreti né modifiche al server. È una raccolta diagnostica, non
un gate di rilascio: i risultati delle singole connessioni sono nei log.
Questa mitigazione non ripara il percorso dell'hosting: se ricorre, fornire
al provider i log di DNS e certificato per verificare routing/vhost/filtri.

`DEPLOY_HOOK_URL` e `DEPLOY_HOOK_SECRET` sono GitHub Secrets già configurati.
Il database e `.env` rimangono sul server, mai copiati nei runner. I vecchi
segreti SSH/database non sono usati da questa pipeline. Rotazione dei segreti
e upgrade del piano GitHub sono operazioni dell'account, non nuovi pacchetti Laravel.

Le dipendenze transitive di Lighthouse (`tmp`, `uuid`, `qs`, `puppeteer-core`)
sono vincolate tramite `overrides` alle versioni corrette per gli avvisi noti.
Non rimuovere questi vincoli senza ripetere `npm audit` e una raccolta Lighthouse
reale. Non usare `npm audit fix --force`: propone anche downgrade incompatibili.
# Pausa temporanea Lighthouse

Su richiesta esplicita del proprietario (8 settembre 2026), `CI_LIGHTHOUSE_PAUSED=true` nelle variabili del repository salta temporaneamente **solo Lighthouse**. Per riattivarlo, eliminare la variabile o impostarla a `false`. Analisi statica, vulnerabilità critiche, test PHP/Android e verifica del deploy restano obbligatori. Il gate accetta soltanto lo stato `skipped` intenzionale di Lighthouse, mai un fallimento o una cancellazione. Le esecuzioni già avviate con il vecchio workflow non cambiano retroattivamente.

## Passaggio al dominio definitivo — reCAPTCHA

Prima dello spostamento, aggiungere il nuovo dominio alla configurazione Google reCAPTCHA del sito e aggiornare `RECAPTCHA_HOSTNAME` sul server. Conservare il dominio attuale durante la transizione. Le chiavi rimangono esclusivamente nella configurazione privata del server. Verificare il modulo contatti da ospite dopo il cambio, quindi rimuovere il vecchio dominio quando non è più utilizzato.
