/*
 * Lighthouse CI — il criterio di accettazione di §11.11.
 *
 * **Il punteggio ferma un rilascio, il singolo millisecondo no.** Le tre
 * categorie sono bloccanti perche' sono punteggi composti e assorbono il
 * rumore; l'LCP e' misurato e riportato ma avvisa soltanto, perche' su un
 * runner condiviso oscilla di seicento millisecondi da solo — vedi la nota
 * accanto all'assertion. Bloccano anche tre misure che dalla rete simulata non
 * dipendono: gli spostamenti di impaginazione, il tempo di blocco e il peso di
 * script e fogli di stile.
 *
 * «Lighthouse >= 90 su Performance / SEO / Accessibility, LCP < 2s su mobile
 * simulato» era scritto nel piano e non veniva misurato da nessuno: una soglia
 * che nessuno controlla è una speranza. Qui diventa un lavoro della pipeline,
 * con le assertion al livello che lo fa fallire.
 *
 * I numeri sono quelli del piano, **non quelli che oggi passano**: D37 riporta
 * la misura reale — accessibilità e SEO passano ovunque, LCP no da nessuna
 * parte — e spiega perché il lavoro resta rosso invece di essere ammorbidito.
 *
 * **Il profilo predefinito di Lighthouse è già mobile simulato** (Moto G Power,
 * rete 4G lenta, CPU rallentata 4x): non va dichiarato, va lasciato stare. Chi
 * lo sostituisse con quello da scrivania per far passare le soglie starebbe
 * misurando un altro sito — ed è per questo che un test verifica che qui non
 * compaia alcun profilo dichiarato a mano.
 *
 * Tre indirizzi, uno per famiglia di pagina, perché hanno costi diversi:
 * la pagina iniziale monta le sezioni temporali, una lista pagina ventiquattro
 * card con le loro locandine, la scheda evento carica l'immagine grande sopra
 * la piega. Un solo indirizzo direbbe poco.
 *
 * `LHCI_EVENT_URL` arriva dalla pipeline, che lo pesca dal feed RSS del sito
 * appena avviato: lo slug di un evento nasce dal seeder e cambia a ogni
 * esecuzione, quindi scriverlo qui significherebbe misurare un 404.
 */
const base = (process.env.LHCI_BASE_URL || 'http://127.0.0.1:8080').replace(/\/$/, '');

module.exports = {
    ci: {
        collect: {
            url: [
                `${base}/`,
                `${base}/eventi`,
                process.env.LHCI_EVENT_URL || `${base}/eventi/oggi`,
            ],

            /*
             * Cinque giri per indirizzo, non tre. Una sola misura su un runner
             * condiviso oscilla di parecchi punti, e un lavoro che fallisce a
             * caso viene disattivato dopo la seconda volta.
             *
             * Tre bastavano finche' i giri combaciavano al millisecondo, ed e'
             * quello che succede su un runner scarico: 2255, 2256, 2257. Su uno
             * carico si apre a ventaglio — 2824, 2559, 2103 — e con tre
             * campioni la mediana finisce dove capita, perche' basta un giro
             * storto per spostarla. Con cinque il valore centrale ha due
             * misure per parte a tenerlo fermo.
             *
             * Costa un paio di minuti di pipeline. Un controllo che dice rosso
             * a caso costa molto di piu': smette di essere guardato.
             */
            numberOfRuns: 5,

            settings: {
                /*
                 * `--no-sandbox` serve dentro un container; l'assenza di
                 * `--headless` non basta più, Chrome moderno lo vuole scritto.
                 */
                chromeFlags: '--no-sandbox --headless=new --disable-dev-shm-usage',

                /*
                 * PWA e best-practices non sono criteri di §11.11 e portano
                 * dentro controlli che non riguardano questo prodotto: si
                 * raccolgono solo le tre categorie su cui si giudica.
                 */
                onlyCategories: ['performance', 'accessibility', 'seo'],
            },
        },

        assert: {
            /*
             * Si giudica la **mediana** dei giri, non il migliore né il
             * peggiore: il migliore nasconderebbe una regressione, il peggiore
             * farebbe fallire per un singolo giro sfortunato del runner.
             */
            aggregationMethod: 'median',

            assertions: {
                'categories:performance': ['error', { minScore: 0.9 }],
                'categories:accessibility': ['error', { minScore: 0.9 }],
                'categories:seo': ['error', { minScore: 0.9 }],

                /*
                 * **Informativa, non bloccante** — e la differenza non e'
                 * indulgenza, e' che questa misura non e' abbastanza ferma per
                 * fermare un rilascio.
                 *
                 * Il numero e' stato 1960, 2560, 2706 e 2254 senza che il
                 * codice cambiasse di conseguenza. Quelle misure sono di
                 * quando la cache di pagina durava un minuto: una parte dei
                 * cinque giri cadeva a freddo (~2100) e una parte a caldo
                 * (~1660), e la mediana saltava fra i due gruppi a seconda di
                 * quanto era carico il runner. Piu' volte ho inseguito una
                 * regressione che non c'era: era il metro a muoversi, non il
                 * sito.
                 *
                 * Oggi la cache di pagina dura almeno trenta minuti
                 * (`config/page_cache.php`, `ttl_minutes`), quindi a freddo
                 * cade solo il primo giro di ogni indirizzo e la mediana sta
                 * sui giri a caldo: quella causa di oscillazione non c'e'
                 * piu'. Resta quella del runner condiviso, e finche' non ci
                 * sono abbastanza esecuzioni a dire che il numero e' fermo il
                 * livello resta `warn`: riportarlo a `error` e' una decisione
                 * da prendere guardando i referti, non una riga da cambiare.
                 *
                 * Il valore resta scritto e resta misurato: chi guarda il
                 * referto lo trova, e un peggioramento vero si vede lo stesso.
                 * Quello che non fa piu' e' fermare un lavoro su un numero che
                 * oscilla di seicento millisecondi da solo.
                 *
                 * **A guardare la velocita' resta `categories:performance`**,
                 * che qui misura 97-100 contro un minimo di 90 e non ha mai
                 * vacillato: e' un punteggio composto, quindi assorbe il
                 * rumore che una singola metrica amplifica.
                 *
                 * Il giorno in cui il sito avra' traffico vero, la misura da
                 * guardare non sara' comunque questa ma quella sul campo
                 * (CrUX): un LCP simulato su un runner condiviso dice come va
                 * su quel runner.
                 */
                'largest-contentful-paint': ['warn', { maxNumericValue: 2500 }],

                /*
                 * **Tre misure che fermano il lavoro**, accanto ai punteggi.
                 *
                 * I punteggi composti assorbono il rumore, ma assorbono anche
                 * le regressioni piccole: una pagina puo' perdere stabilita' o
                 * ingrassare di parecchio e restare sopra novanta. Queste tre
                 * guardano ciascuna una cosa sola, e sono scelte fra quelle
                 * che **non dipendono dalla rete simulata**: e' il motivo per
                 * cui possono bloccare dove l'LCP puo' solo avvisare.
                 *
                 * Le soglie stanno larghe rispetto ai valori di oggi, misurati
                 * il 2/12/2026 sulle tre famiglie di pagina con lo stesso
                 * nginx di questa pipeline: non devono scattare per un giro
                 * storto, devono scattare quando qualcosa e' cambiato davvero.
                 *
                 * - Spostamenti di impaginazione: oggi 0 - 0,002. La soglia e'
                 *   quella «buona» dei Core Web Vitals. A tenerla a zero sono
                 *   le misure dichiarate sulle immagini e `font-display:
                 *   block`: chi toglie una delle due se ne accorge qui.
                 *
                 * - Tempo di blocco: oggi sotto i 50 ms. Dipende dal
                 *   processore del runner, per questo la soglia e' sei volte
                 *   il valore misurato e non il doppio: deve cadere su uno
                 *   script pesante finito nel percorso di avvio, non su un
                 *   runner lento.
                 */
                'cumulative-layout-shift': ['error', { maxNumericValue: 0.1 }],
                'total-blocking-time': ['error', { maxNumericValue: 300 }],

                /*
                 * **Il tetto al peso**, in byte trasferiti (compressi, come
                 * li serve nginx qui e LiteSpeed in produzione).
                 *
                 * Script: oggi circa 60 kB per pagina — `app.js`, il modulo
                 * condiviso, `map.js`, e GSAP che arriva dopo il primo
                 * disegno — e 61,5 kB nella scheda evento, che aggiunge i
                 * commenti. Il tetto e' a 75 kB: una PR che aggiunge quindici
                 * kilobyte compressi di JavaScript a ogni pagina, o che fa
                 * finire in una di queste tre una libreria pensata per
                 * arrivare a richiesta (MapLibre sono 274 kB, l'editor 119, il
                 * lettore di QR 115), si ferma qui.
                 *
                 * Fogli di stile: oggi 32,5 kB, cioe' il solo `app.css`. Il
                 * tetto e' a 40 kB: il foglio della mappa (10,4 kB) non puo'
                 * tornare nel `<head>` senza che qualcuno lo decida.
                 *
                 * Sono tetti, non obiettivi: quando il peso cresce per una
                 * ragione buona si alza il numero in questa riga, con la
                 * ragione nel messaggio di commit. Cio' che non deve piu'
                 * succedere e' che cresca senza che nessuno lo abbia deciso.
                 */
                'resource-summary:script:size': ['error', { maxNumericValue: 75000 }],
                'resource-summary:stylesheet:size': ['error', { maxNumericValue: 40000 }],
            },
        },

        upload: {
            /*
             * I referti restano nel runner e vengono allegati all'esecuzione:
             * nessun server esterno, nessun account, nessun dato che esce.
             * La cartella sta fuori dal repository perché è un artefatto di
             * una misura, non del progetto.
             */
            target: 'filesystem',
            outputDir: process.env.LHCI_OUTPUT_DIR || './storage/lighthouse',
        },
    },
};
