# Packaging Google Play

Kit locale: `/Users/fabio/Documents/GitHub/Android App/inCitta/`.
Leggere `LEGGIMI-PRIMA.md` e `04-console/CHECKLIST.md`: il kit 1.8.4 (19) è preparato per test interno, non rappresenta approvazione alla produzione.

Rigenerare sul Mac con `node "/Users/fabio/Documents/GitHub/Android App/inCitta/strumenti/prepara-aab.cjs"`.
Lo script usa il Portachiavi macOS, servizio `it.fabiodalez.incitta.play-upload`, account `incitta-upload`, e la chiave privata esterna al repository `/Users/fabio/.config/incitta-play/upload-keystore.p12`. Non inserirli in Git, archivi pubblici o log.

La build AAB richiede `-PplayStore=true` e le variabili `INCITTA_UPLOAD_KEYSTORE`, `INCITTA_UPLOAD_PASSWORD`, `INCITTA_UPLOAD_ALIAS`. Il parametro è incompatibile con `deviceTests`. Il percorso APK storico mantiene la propria firma: non cambiarla incidentalmente durante il packaging Play.

La release esclude eccezioni HTTP per emulatori. VersionCode deve aumentare dopo ogni bundle accettato da Play. Il certificato di upload non è quello con cui Google firma l'app distribuita: aggiornare App Links e integrazioni con il certificato finale corretto: l'impronta SHA-256 di «Firma dell'app» va aggiunta a `public/.well-known/assetlinks.json` (D66).

Il kit contiene verifiche statiche, test unitari e screenshot reali. Restano da completare le verifiche runtime 16 KB, privacy, accesso revisori, OAuth pubblico e push reale prima del lancio. Nessun deploy o caricamento è implicito nella generazione del kit.

## Ultimo checkpoint — 10 settembre 2026

APK e AAB **1.9.1 (23)** firmati e verificati, con percorsi e hash in [RELEASE-1.9.1](RELEASE-1.9.1.md). La release interna **1.8.5 (21)** risulta disponibile ai tester. La nuova bozza non contiene ancora il bundle 23: l’upload automatizzato Chrome è stato rifiutato con `Not allowed`. Generare il bundle non equivale a caricarlo o distribuirlo. Ricontrollare Console prima di intervenire: lo stato può essere cambiato dal proprietario.

## Stato storico Console e automazione — 9 settembre 2026

Creata l'app nell'account sviluppatore `8635202959016191699`, ID app `4973265892338217997`. La Console impone test chiuso con almeno 12 tester per 14 giorni; attualmente zero tester. Non è possibile richiedere produzione prima di soddisfare il requisito.

Il caricamento via selettore file automatizzato Chrome è stato rifiutato (`Not allowed`); il bundle non risulta caricato. I dettagli della prima release sono compilati ma il salvataggio resta disabilitato senza bundle. Non confondere la creazione dell'app con una release distribuita.

Preparato localmente `.github/workflows/play-bundle.yml`, validato con actionlint: test/lint, firma privata e artefatti su modifiche Android in main. Non è ancora attivo su GitHub e NON carica su Play. Richiede ambiente `play-internal`, segreti `PLAY_UPLOAD_KEY_BASE64`, `PLAY_UPLOAD_PASSWORD`, `ANDROID_GOOGLE_SERVICES_JSON`. La build si arresta se mancano, per evitare bundle con notifiche non configurate. Prima di attivarlo proteggere l'ambiente limitandolo a main. Il caricamento Play richiede ancora identità di servizio e autorizzazioni specifiche dell'app, non accesso amministrativo globale.

**Aggiornamento del 2 dicembre 2026.** Il workflow era attivo e partiva a ogni push su `main` che toccava `android/`: è fallito 49 volte su 49. In 41 casi test e lint passavano e si fermava al passo «Compila bundle con firma privata», perché i tre segreti `PLAY_UPLOAD_KEY_BASE64`, `PLAY_UPLOAD_PASSWORD` e `ANDROID_GOOGLE_SERVICES_JSON` non sono mai stati caricati, né nel repository né nell'ambiente `play-internal` (che non ha nemmeno regole di protezione). Negli altri 8 si è fermato prima, a «Test e lint senza credenziali»: fra questi ci sono tutti gli ultimi 6, dal 26 novembre, quando è entrato «Proponi un evento» con un errore `NewApi` (il run del 2 dicembre conta 9 errori di lint che nessuna PR vedeva; quello del 26 novembre alle 12:48 è caduto invece per una dipendenza Maven non raggiungibile). Ora parte solo a mano (Actions → Play bundle → Run workflow, da `main`), e test e lint girano in ogni PR nel job Android di `ci.yml`. Gli errori di lint sono corretti e gli avvisi rimasti stanno in `android/app/lint-baseline.xml`, ma finché mancano i segreti il bundle firmato non può riuscire: il primo passo del workflow lo dice subito, con il nome del segreto che manca, invece di arrivarci dopo sei minuti di test.

Non dichiarare terminati privacy/Data Safety, integrazione Firebase, test 16 KB o revisione pubblica: sono ancora aperti. La privacy del PageSeeder contiene affermazioni obsolete su assenza di pubblicità e interessi; non eseguire quel seeder sul remoto come correzione.
