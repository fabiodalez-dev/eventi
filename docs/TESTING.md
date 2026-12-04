# Architettura dei test

Configurazione verificata il 10 settembre 2026. Larastan livello 6, Deptrac,
56 test JavaScript e i 3 flussi browser desktop/mobile passano. Il profilo
Larastan massimo rileva 1.413 errori di tipizzazione preesistenti: resta un
controllo separato esplicito, senza baseline che nasconda il debito.
Il risultato di ogni rilascio è conservato nei referti della relativa CI.

## Controlli ordinari

| Comando | Scopo |
| --- | --- |
| `composer test:unit` | Logica isolata, senza database Laravel |
| `composer test:feature` | HTTP, autorizzazioni, query e integrazioni Laravel |
| `composer test:arch` | Modelli Eloquent e indipendenza del nucleo dai controller/pannelli |
| `composer architecture` | Dipendenze tra livelli con Deptrac |
| `composer analyse` | Larastan, livello 6 attualmente adottato |
| `composer test:browser` | Chromium reale: tema desktop/mobile, proposta evento ed errori server |

Pest Arch è già incluso dalle dipendenze di Pest. Faker e Mockery erano già
installati. Per API esterne usare fake di HTTP, notifiche e code nei test,
verificando anche errori, timeout e richieste inviate: mai credenziali reali.

Pest Browser usa Playwright, già previsto dal progetto. Non viene aggiunto
Dusk: mantenere un solo motore E2E evita due installazioni e due suite sovrapposte.
Il test mobile emula un browser; non sostituisce i test nativi Android/APK.

Prima esecuzione browser: `npm ci`, `npx playwright install --with-deps chromium`,
`npm run build`, quindi `composer test:browser`. Servono PHP 8.4 con sockets e
MariaDB 10.11. Pest avvia il proprio server: non puntare il test al sito pubblico.
Il database deve essere dedicato, per esempio `eventi_test`; Tests\TestCase
rifiuta ambienti non testing e nomi database senza segmento test. RefreshDatabase
ricrea lo schema e isola i dati; non usare mai un database con contenuti da conservare.
Le variabili DB_* possono sovrascrivere i valori locali di phpunit.xml.

La suite Browser usa phpunit.browser.xml separato, con le stesse protezioni.
La CI esegue Arch con Unit/Feature, Deptrac nel job qualità e Browser in un job
separato. Il gate di deploy richiede anche Browser; fallimenti o salti imprevisti
bloccano il rilascio. Nessun workflow viene avviato dalla sola modifica locale.

## Regole architetturali

Deptrac distingue Core (DTO, enum, modelli e query), Services, Delivery
(controller, Filament, console) e Support (restanti namespace applicativi).
Core e Services non possono dipendere da Delivery. Support resta permissivo:
questa configurazione impedisce accoppiamenti diretti, non prova l'assenza di
accoppiamenti transitivi né introduce un'architettura DDD che il progetto non ha.

Due eccezioni esistenti sono nominate in deptrac.yaml: SponsorshipReport usa
CurrentVenue e MessageFactory usa EventResource per collegamenti al pannello.
Non sono autorizzazioni generali e vanno eliminate spostando contesto e URL fuori
dall'interfaccia. I controller esistenti interrogano anche Eloquent: il divieto
globale di query richiederebbe una rifattorizzazione, non è dichiarato già rispettato.

## Analisi massima e mutation testing

`composer analyse:max` analizza app e database al livello massimo senza baseline.
È un profilo separato: prima di sostituire il livello 6 obbligatorio occorre
eseguirlo, correggere i risultati e verificare il costo in CI. Non vengono
nascosti errori per ottenere un risultato verde.

`XDEBUG_MODE=coverage composer mutation` usa Infection con Pest come eseguibile
PHPUnit. Il piccolo adattatore tools/testing/pest-infection.php comunica a
Infection la versione del motore PHPUnit, poi delega i test a Pest. Il perimetro iniziale esplicito è **SafeUrl**, una difesa per i link
provenienti dai contenuti. Esegue la suite Unit, senza database né browser;
non misura ancora l'efficacia di tutta la suite Feature. Il filtro è nello script
Composer: usare quel comando per mantenere il perimetro iniziale.

Soglie: MSI 80%, covered MSI 90%. La prima esecuzione su SafeUrl ha raggiunto
100% in entrambe le misure. I mutanti non coperti restano nel conteggio con
`--with-uncovered`; il risultato non si estende al resto dell’applicazione. Leggere i mutanti sopravvissuti
in storage/logs/infection.html, distinguere mutazioni equivalenti da test mancanti
e migliorare le asserzioni prima di estendere il perimetro alle regole di business.
Non abbassare le soglie automaticamente per far passare il workflow.

Livello massimo e mutazione girano ogni notte nel workflow **Controlli notturni** (`docs/CI-CD.md`), che ha assorbito il vecchio workflow manuale «Qualità approfondita», e si possono avviare a mano da lì. La mutazione apre una segnalazione quando fallisce. Il livello massimo no: il 2 dicembre 2026 conta 4.319 errori in locale, quindi per ora è una misura (numero nel riepilogo della run, referto allegato) e il suo job è l'unico con `continue-on-error`. Nessuno dei due è un gate di deploy.

## Dati casuali ripetibili

Ogni test che avvia l'applicazione (`Tests\TestCase`) semina il generatore dei dati casuali con un numero ricavato dal proprio nome, prima di ogni altra preparazione: factory, `fake()`, `shuffle()`, `array_rand()` e `mt_rand()` danno gli stessi valori a ogni esecuzione, in locale come in CI. Una collisione fra due valori di Faker quindi o succede sempre, e si corregge nel test, o non succede mai: non ferma più un rilascio a caso. `Str::random()`, gli UUID e `random_int()` restano casuali, perché usano il generatore sicuro del sistema.

Quando un test fallisce, sotto l'errore compaiono il seme e il comando per rifarlo con gli stessi dati. Con `--parallel` l'uscita dei processi non arriva al terminale: se `TEST_FAKER_SEED_LOG` indica un file le stesse righe finiscono lì, ed è così che la CI le stampa nel passo «Semi dei test falliti». La variabile `TEST_FAKER_SEED` cambia la base da cui nascono i semi: assente vale la base fissa; un numero rifà un'esecuzione che ha usato quella base (il giro notturno ne usa una diversa ogni notte e la scrive nel riepilogo); `random` ne sceglie una nuova per processo. Un valore diverso ferma la suite.

Due cose da sapere scrivendo test. Dentro un test i valori dipendono dall'ordine in cui si chiedono: aggiungere una factory prima di un'altra cambia i dati di quella dopo. E `Faker\Generator` risemina a caso quando viene distrutto: per questo `Tests\Support\FakerSeed` tiene in vita per tutto il processo i generatori di `fake()`; chi crea un generatore a mano con `Faker\Factory::create()` deve tenerne il riferimento fino alla fine del test.

## Prove di concorrenza e di migrazione

`tests/Concurrency` e `tests/Integration` non stanno in nessuna suite di `phpunit.xml`: lanciano processi veri con connessioni separate (doppia vendita dell'ultimo posto, doppio check-in, misure delle sponsorizzazioni, passaggi) oppure portano lo schema avanti e indietro (tre migrazioni di dati), e per questo non possono usare la transazione per test. Si lanciano da sole, su un database dedicato che svuotano e ricreano:

```sh
DB_DATABASE=eventi_test_concorrenza vendor/bin/pest tests/Concurrency tests/Integration
```

Il nome deve essere `eventi_test_<qualcosa>`: su quello condiviso della suite si fermano. Le prove di concorrenza usano `DatabaseTruncation`; quelle di migrazione ricostruiscono lo schema fino alla migrazione sotto prova con `migrateSchemaTo()` (`tests/Support/DedicatedDatabase.php`), perché «indietro di N passi» da uno schema completo annullerebbe le migrazioni arrivate dopo. In CI le esegue il job «Concorrenza e migrazioni» (`docs/CI-CD.md`).

Riferimenti: [Pest Arch](https://pestphp.com/docs/arch-testing),
[Pest Browser](https://pestphp.com/docs/browser-testing),
[Deptrac](https://deptrac.github.io/deptrac/configuration/),
[Infection](https://infection.github.io/guide/usage.html).

## Commenti, accesso e scanner biglietti

`php artisan test --parallel` esegue Unit, Feature e Architecture: **non esegue
Browser né Android**. Riportare separatamente gli esiti dei diversi comandi.
Non avviare due suite PHP contemporaneamente sullo stesso database di test.

- Backend: `./vendor/bin/pest tests/Feature/Api/EventCommentsTest.php tests/Feature/Web/EventCommentsTest.php tests/Feature/Web/EventCommentsRegressionTest.php tests/Feature/Web/EventCommentSecurityTest.php tests/Feature/Web/CommentContentFilterTest.php tests/Feature/Account/CommentLoginReturnTest.php tests/Feature/Security/UnverifiedAccountTest.php`.
  Copre autorizzazioni, isolamento dei pannelli, moderazione, contatori,
  paginazione, dati personali/spam, verifica email e destinazione dopo l'accesso.
- Browser: dopo `npm run build`, eseguire `./vendor/bin/pest --configuration=phpunit.browser.xml`.
  I casi dedicati sono `EventCommentXssTest`, `EventCommentsInteractionTest` e
  `ProfileTicketingTest`: XSS anche senza CSP, login dai commenti e ordinario,
  isolamento del dialogo, reazioni e scanner su desktop/mobile.
- JavaScript: `node --test tests/js/integration/ticket-qr-reader.test.js tests/js/ticket-search.test.js`.
  Verifica decodifica reale, rotazione e rifiuto di immagini vuote/danneggiate.
- Android, dalla directory `android`: `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=it.fabiodalez.incitta.EventCommentsUiTest`.
  Richiede un dispositivo/emulatore e verifica testo letterale, accesso ospite,
  conferma email, pubblicazione/eliminazione, reazioni e conservazione della
  risposta rifiutata. `testDebugUnitTest` **non comprende** questi test UI.
  La CI compila anche i test strumentali con `compileDebugAndroidTestKotlin`;
  la loro esecuzione richiede il comando su dispositivo indicato sopra.

Lo scanner usa QR con contenuti fissi, compreso quello che ha causato il
fallimento CI: la decodifica resta quella reale di ZXing su un flusso video
simulato. Non sostituirla con un risultato del decoder simulato, né tornare a
un solo codice casuale che potrebbe non riprodurre il difetto.

Per azioni non idempotenti (toggle dei preferiti, chiusura di un dialogo), usare
`$page->page()->locator($selector)->click(['timeout' => 5000])` e poi un'asserzione
sullo stato risultante. Il wrapper `$page->click()` di Pest può ripetere l'azione
con finestre di un secondo: se il primo clic ha già avuto effetto ma termina
lentamente, il secondo può annullarlo o cercare un controllo ormai chiuso.
`ManagementAnalyticsTest` verifica anche il completamento rallentato del clic.
