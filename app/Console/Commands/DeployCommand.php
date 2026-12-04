<?php

declare(strict_types=1);

namespace App\Console\Commands;

use App\Support\BuildHtaccess;
use App\Support\HostingHtaccess;
use App\Support\ReleaseCollisions;
use App\Support\ReleaseFailure;
use App\Support\ReleaseManifest;
use App\Support\ReleaseSnapshots;
use Illuminate\Console\Command;
use Illuminate\Contracts\Process\ProcessResult;
use Illuminate\Support\Facades\Artisan;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\Http;
use Illuminate\Support\Facades\Log;
use Illuminate\Support\Facades\Process;
use Throwable;

/**
 * Il rilascio, eseguito **dal server su se stesso**.
 *
 * **Perché al contrario.** Il verso naturale sarebbe che l'integrazione
 * continua spinga i file sul server via SSH: è ciò che il workflow faceva, e
 * non ha mai funzionato — la porta 22 di questo host non accetta connessioni
 * da fuori, e ogni tentativo moriva in `Connection timed out`. Le connessioni
 * in USCITA invece passano: il server raggiunge GitHub sia in HTTPS sia in
 * SSH. Quindi è il server a tirare, e l'unica cosa che arriva da fuori è un
 * segnale — una richiesta HTTPS su una rotta protetta da segreto.
 *
 * **Cosa fa, in ordine, e perché quest'ordine.** Prima porta il codice, poi le
 * dipendenze (il `composer.lock` appena arrivato può chiederne di nuove), poi
 * le migrazioni (il codice nuovo può pretendere colonne che non esistono
 * ancora), poi ruoli e permessi (un permesso nuovo non esiste finché non lo si
 * semina, e la sezione che protegge risponde 403 anche all'amministratore),
 * e per ultime le cache — che vanno rifatte quando tutto il resto è già a
 * posto, altrimenti congelano lo stato di mezzo.
 *
 * **Cosa non tocca**: `.env`, `vendor` prima di aggiornarlo, `storage`, i
 * media caricati. Sono di questa installazione, non del repository.
 *
 * **Se un passo fallisce**, dipende da dove. Prima di chiudere il sito non è
 * cambiato niente e il sito resta aperto. Fra la chiusura e le migrazioni
 * (allineamento del codice, dipendenze, asset) il rilascio si annulla da sé:
 * codice, dipendenze e asset tornano quelli di prima e il sito riapre. Dalle
 * migrazioni in poi lo schema può essere già cambiato e non c'è un ritorno
 * automatico che non rischi di perdere dati: il sito resta chiuso, e ad
 * avvisare è il controllo di salute sulla manutenzione, che gira anche a sito
 * chiuso (`docs/RUNBOOK.md`, «Il sito è rimasto in manutenzione»).
 */
class DeployCommand extends Command
{
    protected $signature = 'deploy:pull
        {--branch=main : Il ramo da rilasciare}
        {--skip-composer : Salta le dipendenze PHP, se si sa che il lock non è cambiato}
        {--skip-assets : Salta il recupero di CSS e JavaScript compilati}
        {--if-behind : Rilascia solo se il ramo ha commit nuovi E gli asset sono pronti}';

    protected $description = 'Porta il server all\'ultimo commit del ramo e riallinea database, permessi e cache.';

    /**
     * `public/.htaccess` com'era sul server, quando il rilascio ne ha tolto
     * il blocco di cPanel per allineare (vedi `release()`); `null` se non
     * l'ha toccato.
     */
    private ?string $bloccoDiCpanelTolto = null;

    /**
     * Il PHP con cui gira l'applicazione, che sulla shared hosting **non è**
     * quello della shell: `composer` invocato senza dirglielo usa il PHP
     * predefinito (8.3) e rifiuta un lock che pretende 8.4.
     */
    private function php(): string
    {
        return $this->eseguibile('deploy.php_binary', [
            '/opt/cpanel/ea-php84/root/usr/bin/php',
            PHP_BINARY,
        ], 'php');
    }

    /**
     * Il primo eseguibile che esiste davvero, con la configurazione che vince
     * su tutto: un'installazione fuori dall'ordinario si dichiara una volta in
     * `.env` invece di far indovinare il codice.
     *
     * @param  list<string>  $candidati
     */
    /**
     * L'ambiente da dare ai processi.
     *
     * **Il rilascio parte da una richiesta HTTPS**, quindi da un processo del
     * server web — e quel processo non ha `HOME`. Composer lo pretende per
     * sapere dove tenere la cache e si RIFIUTA di partire senza:
     * «The HOME or COMPOSER_HOME environment variable must be set». Da
     * terminale non si vede, perché lì `HOME` c'è sempre; ed è proprio il
     * verso da cui il rilascio deve funzionare che ne è privo.
     *
     * Il `PATH` serve per la ragione gemella: un processo avviato da PHP non
     * legge il profilo della shell, e su questa shared hosting il PHP
     * dell'applicazione sta fuori dai percorsi standard.
     *
     * @return array<string, string>
     */
    private function ambiente(): array
    {
        $cartella = dirname($this->php());

        $percorsi = array_filter([
            $cartella !== '.' && is_dir($cartella) ? $cartella : null,
            (string) (getenv('PATH') ?: '/usr/local/bin:/usr/bin:/bin'),
        ]);

        $home = $this->home();

        return array_filter([
            'PATH' => implode(PATH_SEPARATOR, $percorsi),
            'HOME' => $home,
            /* Esplicito oltre a `HOME`: se un giorno la home fosse in sola
               lettura, composer avrebbe comunque dove scrivere. */
            'COMPOSER_HOME' => $home === null ? null : $home.'/.composer',
        ]);
    }

    /**
     * Se ci sia davvero qualcosa di nuovo da rilasciare.
     *
     * **Due condizioni, non una.** Che il ramo sia avanti, e che gli asset di
     * QUEL commit siano già stati pubblicati: l'integrazione continua li
     * compila dopo i test, e un rilascio che partisse in mezzo porterebbe il
     * codice nuovo con i fogli di stile vecchi — il markup cambia, la pagina
     * resta com'era, e sembra che il rilascio non sia arrivato.
     *
     * Il legame fra i due lo dà il messaggio del commit sul ramo degli asset,
     * che porta lo SHA per cui sono stati compilati.
     */
    private function cEDaRilasciare(string $branch): bool
    {
        $ramoAsset = config('deploy.assets_branch');
        $ramoAsset = is_string($ramoAsset) && $ramoAsset !== '' ? $ramoAsset : 'assets';

        $fetch = $this->esegui(['git', 'fetch', '--deepen=100', 'origin', $branch, $ramoAsset], 120);

        if (! $fetch->successful()) {
            $this->error('Non riesco a interrogare il repository:');
            $this->line(trim($fetch->errorOutput()) ?: '  (nessun output)');

            return false;
        }

        $qui = $this->gitOutput(['git', 'rev-parse', 'HEAD']);
        $la = $this->gitOutput(['git', 'rev-parse', 'origin/'.$branch]);

        if ($qui === $la) {
            $this->line('Niente di nuovo: il server è già su '.mb_substr($qui ?? '', 0, 7).'.');

            /* Un fallimento a sito aperto su un commit che il ramo non porta
               più (main riportato indietro) non ha più niente da dire: senza
               toglierlo, il controllo di salute resterebbe giallo per sempre.
               Quello a sito chiuso resta, perché spiega la manutenzione. */
            $ultimo = ReleaseFailure::last();
            if ($ultimo !== null && $ultimo['reopened']) {
                ReleaseFailure::clear();
            }

            return false;
        }

        /* Gli asset per il commit che stiamo per rilasciare. */
        $messaggio = $this->gitOutput(['git', 'log', '-1', '--format=%s', 'origin/'.$ramoAsset]);

        if ($la !== null && ! str_contains((string) $messaggio, $la)) {
            $this->line('Gli asset per '.mb_substr($la, 0, 7).' non sono ancora pronti: riprovo al prossimo giro.');

            return false;
        }

        return true;
    }

    /**
     * L'output di un comando git, o `null` se non è andato a buon fine.
     *
     * @param  list<string>  $comando
     */
    private function gitOutput(array $comando): ?string
    {
        $processo = $this->esegui($comando, 60);

        return $processo->successful() ? trim($processo->output()) : null;
    }

    /**
     * Un comando esterno, nella cartella del progetto e con l'ambiente giusto.
     *
     * Passa dalla facciata `Process` di Laravel e non da un `new Process`:
     * il comportamento è lo stesso, ma così i test possono sostituire git,
     * composer e artisan e far fallire un passo alla volta — che è l'unico
     * modo di provare cosa succede quando un rilascio si ferma a metà.
     *
     * @param  list<string>  $comando
     */
    private function esegui(array $comando, int $timeout = 600): ProcessResult
    {
        return Process::path(base_path())->env($this->ambiente())->timeout($timeout)->run($comando);
    }

    /**
     * `composer install` come lo vuole la produzione. Serve due volte: per
     * installare le dipendenze del commit nuovo e, se il rilascio si annulla,
     * per rimettere quelle del commit di prima.
     *
     * @return list<string>
     */
    private function composerInstall(): array
    {
        return [
            $this->php(), $this->eseguibile('deploy.composer_binary', ['/usr/local/bin/composer', '/usr/bin/composer'], 'composer'), 'install',
            '--no-dev', '--no-interaction', '--prefer-dist', '--optimize-autoloader',
        ];
    }

    /**
     * La home dell'utente che sta eseguendo, anche quando l'ambiente non la
     * dichiara.
     *
     * Si chiede al sistema chi siamo invece di dedurlo dai percorsi: un
     * progetto può stare ovunque, e risalire da `base_path()` indovinerebbe.
     */
    private function home(): ?string
    {
        $ambiente = getenv('HOME');

        if (is_string($ambiente) && $ambiente !== '' && is_dir($ambiente)) {
            return $ambiente;
        }

        if (function_exists('posix_getpwuid') && function_exists('posix_geteuid')) {
            $utente = posix_getpwuid(posix_geteuid());

            /* `dir` c'è sempre quando la ricerca riesce: si verifica che la
               cartella esista davvero, non che il campo sia presente. */
            if (is_array($utente) && is_dir($utente['dir'])) {
                return $utente['dir'];
            }
        }

        return null;
    }

    /**
     * Il primo eseguibile che esiste davvero, con la configurazione che vince
     * su tutto: un'installazione fuori dall'ordinario si dichiara una volta in
     * `.env` invece di far indovinare il codice.
     *
     * @param  list<string>  $candidati
     */
    private function eseguibile(string $chiave, array $candidati, string $ripiego): string
    {
        $configurato = config($chiave);

        if (is_string($configurato) && $configurato !== '') {
            return $configurato;
        }

        foreach ($candidati as $percorso) {
            if (is_executable($percorso)) {
                return $percorso;
            }
        }

        return $ripiego;
    }

    public function handle(): int
    {
        $lock = Cache::lock('deploy:execution', 3600);
        if (! $lock->get()) {
            $this->error('Un rilascio è già in corso.');

            return self::FAILURE;
        }
        try {
            return $this->release();
        } finally {
            $lock->release();
        }
    }

    private function release(): int
    {
        $branch = (string) $this->option('branch');

        /*
         * **Il nome del ramo arriva da una rotta HTTP**, quindi va trattato
         * come ostile.
         *
         * La whitelist di caratteri non basta da sola: `--upload-pack` è fatto
         * di sole lettere e trattini e la passerebbe, ma `git` lo leggerebbe
         * come OPZIONE invece che come ramo — ed è l'opzione con cui si fa
         * eseguire un comando arbitrario dall'altra parte. Lo stesso vale per
         * qualunque `-x`: un argomento che comincia con un trattino non è un
         * argomento, è una direttiva.
         *
         * Quindi tre condizioni, non una: caratteri consentiti, **niente
         * trattino iniziale**, e niente `..` — che nei riferimenti git è un
         * intervallo e nei percorsi una risalita.
         */
        $valido = preg_match('/^[A-Za-z0-9._\/-]+$/', $branch) === 1
            && ! str_starts_with($branch, '-')
            && ! str_contains($branch, '..');

        if (! $valido) {
            $this->error('Nome di ramo non valido.');

            return self::FAILURE;
        }

        if (! app()->environment('production')) {
            $this->line('Il deploy remoto è abilitato solo in produzione.');

            return $this->option('if-behind') ? self::SUCCESS : self::FAILURE;
        }
        if ($branch !== 'main' || $this->option('skip-assets')) {
            $this->error('Sono consentiti solo main e gli asset certificati dalla CI.');

            return self::FAILURE;
        }
        if (! $this->cEDaRilasciare($branch)) {
            return self::SUCCESS;
        }

        $sha = $this->gitOutput(['git', 'rev-parse', 'origin/main']);
        $assetSha = $this->gitOutput(['git', 'rev-parse', 'origin/'.config('deploy.assets_branch', 'assets')]);
        $manifest = json_decode($this->gitOutput(['git', 'show', $assetSha.':release.json']) ?? '', true);
        if (! is_string($sha) || ! is_string($assetSha) || ! ReleaseManifest::matches($manifest, $sha)) {
            $this->error('Manca il manifesto del rilascio verificato dalla CI. Nessun file modificato.');

            return self::FAILURE;
        }
        /*
         * Il ramo degli asset finisce in `public/build`, dentro la radice del
         * sito, dove `.htaccess` passa i `.php` all'interprete. Il manifesto lo
         * scrive chi può scrivere su quel ramo: qualunque cosa ci sia dentro,
         * qui si accettano solo file statici. Niente script, niente `.htaccess`,
         * niente collegamenti simbolici o sottomoduli.
         */
        $nonStatico = ReleaseManifest::firstNonStaticEntry($this->gitOutput(['git', 'ls-tree', '-r', '--full-tree', $assetSha]));
        if ($nonStatico !== null) {
            $this->error('Il ramo degli asset contiene un file non statico ('.$nonStatico.'): deploy interrotto, nessun file modificato.');

            return self::FAILURE;
        }
        $dirty = $this->gitOutput(['git', 'status', '--porcelain', '--untracked-files=no']);
        $hostingOnly = $dirty === 'M public/.htaccess' && HostingHtaccess::isOnlyPhp84Handler(
            $this->gitOutput(['git', 'show', 'HEAD:public/.htaccess']) ?? '',
            (string) file_get_contents(public_path('.htaccess')),
        );
        // merge --ff-only leaves this hosting-generated addition untouched;
        // if upstream changes the same file, Git still refuses any overwrite.
        if ($dirty !== '' && ! $hostingOnly) {
            $this->error('Il server contiene modifiche tracciate: deploy interrotto per conservarle.');

            return self::FAILURE;
        }
        /*
         * **I file copiati a mano**, che il controllo qui sopra non vede
         * perché guarda solo i tracciati. Se il commit in arrivo ne contiene
         * uno, `git merge --ff-only` si rifiuta di sovrascriverlo: saperlo
         * adesso, a sito aperto e senza aver toccato niente, invece che dopo
         * `artisan down`. Quelli in un percorso ignorato git invece li
         * sovrascrive senza dire niente, e un annullamento li cancella: per
         * questo i percorsi aggiunti si cercano anche sul disco.
         */
        $nonTracciati = $this->gitOutput(ReleaseCollisions::untrackedCommand());
        $inArrivo = $this->gitOutput(ReleaseCollisions::incomingCommand($sha));
        if ($nonTracciati === null || $inArrivo === null) {
            $this->error('Non riesco a confrontare i file non tracciati con il commit in arrivo: deploy interrotto, nessun file modificato.');

            return self::FAILURE;
        }
        $collisioni = ReleaseCollisions::between($nonTracciati, $inArrivo, base_path());
        if ($collisioni !== []) {
            $this->error('Sul server ci sono file non tracciati (o ignorati) che questo rilascio porta con sé: deploy interrotto, nessun file modificato e sito aperto. Vanno tolti o spostati a mano, poi il rilascio riparte da solo.');
            foreach (array_slice($collisioni, 0, 30) as $file) {
                $this->line('  '.$file);
            }
            if (count($collisioni) > 30) {
                $this->line('  … e altri '.(count($collisioni) - 30).'.');
            }

            return self::FAILURE;
        }
        if (app()->isDownForMaintenance()) {
            $this->error('Sito già in manutenzione: serve verificare il precedente rilascio.');

            return self::FAILURE;
        }
        /*
         * Il giro automatico non riprova subito il commit che ha appena
         * fallito: ogni tentativo fa un backup, chiude il sito e lo riapre, e
         * un guasto che non passa da solo (un pacchetto che non si installa)
         * diventerebbe un sito che lampeggia ogni cinque minuti. Dopo
         * `ReleaseFailure::automaticAttempts()` annullamenti smette del tutto:
         * aspettare quindici minuti non cambia un guasto che si ripete
         * identico. Un commit nuovo, o `deploy:pull` lanciato a mano (anche
         * dalla rotta del rilascio), non aspettano.
         */
        $attesa = $this->option('if-behind') ? $this->attesaDelGiroAutomatico($sha) : null;
        if ($attesa !== null) {
            $this->line($attesa);

            return self::SUCCESS;
        }
        /*
         * **Il commit deve discendere da quello in uso.** Se non è così (main
         * riscritto con un force-push) `git merge --ff-only` fallisce sempre,
         * e saperlo dopo `artisan down` voleva dire un backup e qualche
         * minuto di 503 a ogni giro, per niente. Qui il sito è ancora aperto
         * e niente è stato toccato. Il fallimento si registra come quelli a
         * sito aperto: il controllo di salute lo segnala, e il giro
         * automatico smette di riprovarlo come per un annullamento.
         */
        $discende = $this->esegui(['git', 'merge-base', '--is-ancestor', 'HEAD', $sha], 60);
        if (! $discende->successful()) {
            $passo = $discende->exitCode() === 1
                ? 'il commit non discende da quello in uso'
                : 'confronto con il commit in uso';
            ReleaseFailure::record($sha, $passo, reopened: true);
            Log::error('Rilascio non avviato: il commit non si può allineare a quello in uso.', [
                'commit' => $sha,
                'passo' => $passo,
            ]);
            $this->error(sprintf(
                'Rilascio di %s non avviato (%s): nessun file modificato e sito aperto. Se main è stato riscritto, procedura in docs/RUNBOOK.md, «Rilascio annullato o non avviato».',
                mb_substr($sha, 0, 7),
                $passo,
            ));

            return self::FAILURE;
        }
        $precedente = $this->gitOutput(['git', 'rev-parse', 'HEAD']);
        if (! is_string($precedente) || $precedente === '') {
            $this->error('Non riesco a leggere il commit in uso: deploy interrotto, nessun file modificato.');

            return self::FAILURE;
        }
        // Keep one prior release until the new deployment is verified.
        app(ReleaseSnapshots::class)->prune(storage_path('app/private/releases'), 1);
        $snapshot = storage_path('app/private/releases/'.now()->utc()->format('Ymd-His').'-'.substr($sha, 0, 12));
        if (! mkdir($snapshot, 0700, true)) {
            return self::FAILURE;
        }
        // Backups are taken before changing code or schema. Failure stops deployment.
        foreach ([
            [$this->php(), 'artisan', 'backup:run', '--only-db', '--disable-notifications'],
            [$this->php(), 'artisan', 'backup:clean', '--disable-notifications'],
            ['git', 'archive', '--format=tar', '--output='.$snapshot.'/code.tar', 'HEAD'],
            ['tar', '-czf', $snapshot.'/build.tar.gz', '-C', public_path(), 'build'],
            [$this->php(), 'artisan', 'down', '--retry=60'],
        ] as $command) {
            $process = $this->esegui($command);
            if (! $process->successful()) {
                $this->error('Preparazione/backup fallito: '.$process->errorOutput().$process->output());

                return self::FAILURE;
            }
        }

        $allineamento = 'allinea il commit verificato';
        $passi = [];

        /*
         * **Il blocco di cPanel e un `.htaccess` che cambia.** cPanel
         * aggiunge in fondo a `public/.htaccess` il proprio blocco per PHP
         * 8.4 (`HostingHtaccess::BLOCK`); finché il commit non tocca il file,
         * `merge --ff-only` lo lascia stare. Se lo tocca, git si rifiuta di
         * sovrascriverlo e il rilascio si ferma ogni volta. Succede una volta
         * sola: dalla issue #160 il blocco è nel file versionato, identico,
         * quindi su un server già allineato non c'è niente da togliere.
         *
         * Sul server con il file di prima il blocco si toglie per allineare,
         * e il file che arriva lo riporta. Il contenuto di prima si tiene da
         * parte: se l'allineamento fallisce, o il rilascio si annulla dopo,
         * il blocco torna al suo posto prima di riaprire. Non è provato che
         * `AddType` da sola basti, e senza `AddHandler` il sito potrebbe
         * riaprire su PHP 8.3, cioè in 500.
         */
        $this->bloccoDiCpanelTolto = null;

        if ($hostingOnly && str_contains("\0".$inArrivo."\0", "\0public/.htaccess\0")) {
            $this->bloccoDiCpanelTolto = (string) file_get_contents(public_path('.htaccess'));
            $passi['togli il blocco di cPanel da public/.htaccess'] = ['git', 'checkout', '--', 'public/.htaccess'];
        }

        $passi[$allineamento] = ['git', 'merge', '--ff-only', $sha];

        if (! $this->option('skip-composer')) {
            $passi['dipendenze PHP'] = $this->composerInstall();
        }

        /*
         * **Gli asset si SCARICANO, non si compilano.**
         *
         * `public/build` non sta nel ramo principale — è generato, e
         * versionarlo significherebbe un conflitto a ogni ramo — quindi il
         * codice appena arrivato porta le classi nuove nei template ma non il
         * CSS che le definisce. Senza questo passo il markup cambia e la
         * pagina resta identica: sembra che il rilascio non sia arrivato,
         * mentre è arrivato a metà.
         *
         * Compilarli qui non si può: su questa macchina Node cade all'avvio di
         * Vite — `Aborted (core dumped)` dentro `V8Platform::Initialize`, un
         * limite della shared hosting — e quando non cade impiega più di dieci
         * minuti. Li compila l'integrazione continua, che ha una macchina
         * vera, e li pubblica sul ramo `assets`: qui si scaricano e basta,
         * qualche centinaio di chilobyte.
         */
        /*
         * Il valore predefinito sta QUI e non solo in `config/deploy.php`.
         *
         * `config()->string()` solleva se la chiave manca — e manca ogni
         * volta che si aggiunge un file di configurazione a un'installazione
         * che ha la configurazione in cache: la cache e' stata scritta
         * quando quel file non esisteva, e il rilascio la rigenera solo
         * DOPO aver usato questo valore. Il primo rilascio dopo
         * l'aggiunta falliva percio' con un 500 muto, prima ancora che il
         * controller potesse registrare il motivo.
         */
        $ramoAsset = config('deploy.assets_branch');
        $ramoAsset = is_string($ramoAsset) && $ramoAsset !== '' ? $ramoAsset : 'assets';
        $archivio = storage_path('app/asset-rilascio.tar');

        /*
         * `git archive` e non `git checkout`: il ramo degli asset ha i
         * file alla propria radice — è nato da un `git init` dentro
         * `public/build` — e un checkout li scriverebbe nella radice del
         * progetto, sparpagliando CSS e JavaScript accanto ad `artisan`.
         * L'archivio si estrae dove si vuole.
         */
        $passi['prepara gli asset'] = ['git', 'archive', '--format=tar', '--output='.$archivio, $assetSha];
        $passi['installa gli asset'] = ['tar', '-xf', $archivio, '-C', public_path('build')];

        /* La cartella deve esistere prima che `tar` ci estragga dentro: al
           primo rilascio su una macchina nuova non c'è. */
        if (! is_dir(public_path('build'))) {
            mkdir(public_path('build'), 0o755, recursive: true);
        }

        /*
         * **Fin qui il sito è chiuso ma niente è cambiato; da qui alle
         * migrazioni si può ancora tornare indietro.** Ogni passo che
         * fallisce in questo tratto annulla il rilascio e riapre il sito sul
         * codice di prima: lasciarlo in manutenzione per un pacchetto che non
         * si è scaricato significava un 503 fino a un intervento a mano.
         */
        $avviati = [];

        foreach ($passi as $nome => $comando) {
            $this->line("→ {$nome}");

            /* Si segna PRIMA di eseguire: un passo che fallisce a metà ha già
               scritto qualcosa, ed è proprio quello il caso da ripristinare. */
            $avviati[] = $nome;

            $processo = $this->esegui($comando);

            if (! $processo->successful()) {
                $this->error("«{$nome}» è fallito:");
                /* Il comando per esteso: senza, un fallimento con output vuoto
                   — un eseguibile non trovato — non dice niente su cosa si sia
                   provato a eseguire. */
                $this->line('  comando: '.implode(' ', $comando));
                $this->line(trim($processo->errorOutput() ?: $processo->output()) ?: '  (nessun output)');

                /* Fino all'allineamento compreso (anche `git checkout` del
                   blocco di cPanel) git non ha cambiato commit: si riapre se
                   tutto è com'era. */
                return $nome === $allineamento || ! in_array($allineamento, $avviati, true)
                    ? $this->riapriSeIntatto($precedente, (string) $dirty, $sha, $nome)
                    : $this->annulla(
                        $precedente,
                        $snapshot,
                        $sha,
                        $nome,
                        vendor: in_array('dipendenze PHP', $avviati, true),
                        asset: in_array('installa gli asset', $avviati, true),
                    );
            }
        }

        // Seconda difesa dopo il controllo del ramo: in `public/build` niente PHP (vedi la classe).
        if (! BuildHtaccess::write(public_path('build'))) {
            $this->error('Non riesco a scrivere public/build/.htaccess: deploy interrotto.');

            return $this->annulla($precedente, $snapshot, $sha, 'public/build/.htaccess', vendor: isset($passi['dipendenze PHP']), asset: true);
        }

        /*
         * **Ognuno in un processo PHP nuovo, e non e' uno spreco.**
         *
         * Prima erano `Artisan::call`, per non ripagare l'avvio del framework
         * sette volte. Il risparmio costava caro: questi comandi giravano
         * dentro il processo avviato PRIMA del `git reset`, con l'autoloader
         * di Composer gia' caricato in memoria — quello di prima. Le classi
         * arrivate con questo stesso rilascio non esistevano per lui, quindi
         * la scoperta delle pagine di Filament non le trovava e `route:cache`
         * congelava una mappa senza di esse.
         *
         * Il risultato era che **ogni classe nuova non veniva applicata dal
         * rilascio che la portava**: compariva al giro successivo, o dopo un
         * intervento a mano. Visto succedere con la pagina di configurazione
         * della posta, che rispondeva 404 mentre il suo file era li' sul
         * disco.
         *
         * Sette avvii di Laravel sono un paio di secondi. Un rilascio che non
         * applica cio' che porta e' un rilascio che va rifatto a mano.
         *
         * L'ordine conta — vedi la nota in testa alla classe.
         */
        /*
         * **Una lista di coppie e non una mappa comando => argomenti.**
         *
         * Le chiavi di un array sono uniche, e `db:seed` va eseguito due volte
         * con classi diverse: con la mappa la seconda voce avrebbe sovrascritto
         * la prima in silenzio, e i ruoli non sarebbero piu' stati seminati.
         *
         * L'ordine conta — vedi la nota in testa alla classe.
         *
         * @var list<array{string, list<string>}> $artisan
         */
        $artisan = [
            ['migrate', ['--force']],
            ['db:seed', ['--class=RolesAndPermissionsSeeder', '--force']],
            /*
             * Il registro dei cookie: e' il contenuto di un'informativa
             * legale, e nasce vuoto se nessuno lo semina. Il seeder e'
             * idempotente — `updateOrCreate` sulla coppia finalita'/nome — e
             * non tocca le righe aggiunte dal pannello, che nel suo elenco non
             * compaiono.
             */
            ['db:seed', ['--class=CookieDeclarationSeeder', '--force']],
            /*
             * I comandi schedulati cambiano coi rilasci — e non solo per mano
             * nostra: un pacchetto nuovo puo' registrarne uno dal proprio
             * ServiceProvider, come fa `pxlrbt/filament-excel` con
             * `filament-excel:prune`. Senza questa sincronizzazione quel
             * comando gira senza che nessuno lo sorvegli, ed e' proprio il
             * caso in cui `schedule-monitor` non serve a niente: la coda
             * potrebbe morire in silenzio e il controllo di salute resterebbe
             * verde.
             */
            ['schedule-monitor:sync', []],
            ['filament:assets', []],
            /* `optimize` copre configurazione, rotte, viste, eventi e — tramite
               Filament — componenti e icone dei pannelli: le ultime due cache
               mancavano, e a ogni richiesta i pannelli ricostruivano l'elenco. */
            ['optimize', []],
            ['queue:restart', []],
            ['deploy:verify', []],
        ];

        foreach ($artisan as [$comando, $argomenti]) {
            $this->line("→ {$comando}");

            $processo = $this->esegui([$this->php(), 'artisan', $comando, ...$argomenti]);

            if (! $processo->successful()) {
                $this->error("«{$comando}» è fallito:");
                $this->line(trim($processo->errorOutput() ?: $processo->output()) ?: '  (nessun output)');

                return $this->restaChiuso($sha, $comando);
            }
        }

        /* L'archivio degli asset ha fatto il suo lavoro. */
        if (is_file(storage_path('app/asset-rilascio.tar'))) {
            @unlink(storage_path('app/asset-rilascio.tar'));
        }

        /* Il collegamento a `storage` è assoluto: quello creato altrove punta
           a un percorso che qui non esiste. Si ricrea solo se manca. */
        if (! is_link(public_path('storage'))) {
            Artisan::call('storage:link');
        }

        $status = ['sha' => $sha, 'deployed_at' => gmdate(DATE_ATOM)];
        $statusFile = storage_path('app/private/release-status.json');
        if (file_put_contents($statusFile.'.tmp', json_encode($status, JSON_THROW_ON_ERROR)) === false || ! rename($statusFile.'.tmp', $statusFile)) {
            $this->error('Impossibile registrare il rilascio.');

            return $this->restaChiuso($sha, 'registrazione del rilascio');
        }
        $up = $this->esegui([$this->php(), 'artisan', 'up'], 60);
        if (! $up->successful()) {
            $this->error('«up» è fallito: '.trim($up->errorOutput() ?: $up->output()));

            return $this->restaChiuso($sha, 'up');
        }

        $home = $this->verificaLaHome();
        if ($home !== null) {
            return $this->apertoMaGuasto($sha, $home);
        }

        ReleaseFailure::clear();

        $this->info('Rilasciato '.($this->gitOutput(['git', 'log', '-1', '--format=%h %s']) ?? mb_substr($sha, 0, 7)));

        app(ReleaseSnapshots::class)->prune(storage_path('app/private/releases'), 1);

        return self::SUCCESS;
    }

    /**
     * Perché il giro automatico lascia stare questo commit, o `null` se può
     * provarci adesso.
     */
    private function attesaDelGiroAutomatico(string $sha): ?string
    {
        $ultimo = ReleaseFailure::last();

        if ($ultimo === null || ! $ultimo['reopened'] || $ultimo['sha'] !== $sha) {
            return null;
        }

        if (ReleaseFailure::exhausted($ultimo)) {
            return sprintf(
                'Il rilascio di %s è fallito %d volte di fila (ultimo passo: «%s»): il giro automatico non lo riprova più. Riparte con un commit nuovo o con deploy:pull lanciato a mano.',
                mb_substr($sha, 0, 7),
                $ultimo['attempts'],
                $ultimo['step'],
            );
        }

        /* Il valore predefinito sta anche qui, per la stessa ragione di
           `deploy.assets_branch`: una configurazione in cache scritta prima
           che la chiave esistesse non la contiene. */
        $minuti = config('deploy.retry_after_minutes');
        $minuti = is_numeric($minuti) ? (int) $minuti : 15;

        $quando = $ultimo['failed_at']->addMinutes($minuti);

        if ($minuti <= 0 || ! $quando->isFuture()) {
            return null;
        }

        return 'L\'ultimo tentativo su '.mb_substr($sha, 0, 7).' è fallito: il giro automatico riprova dopo le '.$quando->utc()->format('H:i').' UTC.';
    }

    /**
     * `git merge --ff-only` è fallito: git controlla prima di scrivere, quindi
     * di norma non ha toccato niente e il sito può riaprire subito.
     *
     * «Di norma» si verifica invece di darlo per buono: se il commit in uso e
     * lo stato dei file tracciati non sono quelli di un attimo prima (un disco
     * pieno a metà scrittura), riaprire mostrerebbe un codice misto.
     */
    private function riapriSeIntatto(string $precedente, string $dirty, string $sha, string $passo): int
    {
        /* Il blocco di cPanel tolto prima di allineare torna al suo posto: è
           lo stato di prima, e il confronto qui sotto lo pretende. */
        if ($this->bloccoDiCpanelTolto !== null
            && $this->gitOutput(['git', 'rev-parse', 'HEAD']) === $precedente
            && $this->gitOutput(['git', 'status', '--porcelain', '--untracked-files=no']) === '') {
            $this->rimettiIlBloccoDiCpanel();
        }

        $intatto = $this->gitOutput(['git', 'rev-parse', 'HEAD']) === $precedente
            && $this->gitOutput(['git', 'status', '--porcelain', '--untracked-files=no']) === $dirty;

        if (! $intatto) {
            $this->error('Dopo l\'allineamento fallito il codice non è più quello di prima.');

            return $this->restaChiuso($sha, $passo);
        }

        return $this->riapri($precedente, $sha, $passo);
    }

    /**
     * `public/.htaccess` torna com'era sul server prima del rilascio: il file
     * versionato di prima con, in fondo, il blocco di cPanel con `AddHandler`.
     * Si chiama solo con il codice di prima già al suo posto.
     */
    private function rimettiIlBloccoDiCpanel(): void
    {
        if ($this->bloccoDiCpanelTolto === null) {
            return;
        }

        $this->line('← blocco di cPanel in public/.htaccess');

        if (@file_put_contents(public_path('.htaccess'), $this->bloccoDiCpanelTolto) === false) {
            $this->error('Non riesco a rimettere il blocco di cPanel in public/.htaccess.');
        }

        $this->bloccoDiCpanelTolto = null;
    }

    /**
     * La home risponde 200 dopo `up`? `null` se sì (o se la verifica è
     * spenta), altrimenti il passo da registrare.
     *
     * È l'ultima difesa contro ciò che `deploy:verify` non vede perché gira
     * nella riga di comando: il PHP del web (un `.htaccess` senza
     * `AddHandler` lo riporta a 8.3), le regole di riscrittura, i permessi.
     * Spenta dove non c'è un web server (`DEPLOY_HTTP_CHECK=false` nei test);
     * il valore predefinito sta anche qui per la ragione di
     * `deploy.assets_branch`.
     */
    private function verificaLaHome(): ?string
    {
        $attiva = config('deploy.http_check.enabled');

        if ($attiva === false || $attiva === 'false' || $attiva === '0' || $attiva === 0) {
            return null;
        }

        $indirizzo = config('deploy.http_check.url');
        $indirizzo = is_string($indirizzo) && $indirizzo !== '' ? $indirizzo : config('app.url');

        if (! is_string($indirizzo) || ! str_starts_with($indirizzo, 'http')) {
            return 'verifica HTTP della home (indirizzo mancante: APP_URL)';
        }

        $this->line('→ verifica HTTP di '.$indirizzo);

        try {
            $risposta = Http::withoutRedirecting()
                ->withUserAgent('inCitta-deploy')
                ->timeout(20)
                ->retry(3, 2000, throw: false)
                ->get($indirizzo);
        } catch (Throwable $errore) {
            return 'verifica HTTP della home ('.mb_substr($errore->getMessage(), 0, 120).')';
        }

        return $risposta->status() === 200 ? null : 'verifica HTTP della home (risposta '.$risposta->status().')';
    }

    /**
     * Il rilascio è arrivato e il sito è aperto, ma la home non risponde:
     * non si annulla da sé (le migrazioni sono già passate), si dice forte.
     * Lo legge il controllo di salute sulla manutenzione, che lo segnala
     * rosso finché un rilascio non riesce.
     */
    private function apertoMaGuasto(string $sha, string $passo): int
    {
        ReleaseFailure::record($sha, $passo, reopened: true, released: true);

        Log::critical('Rilascio arrivato, ma la home non risponde 200.', [
            'commit' => $sha,
            'passo' => $passo,
        ]);

        $this->error(sprintf(
            'Il rilascio di %s è arrivato ma la home NON RISPONDE: %s. Il sito è aperto sul codice nuovo. Procedura in docs/RUNBOOK.md, «La home non risponde dopo un rilascio».',
            mb_substr($sha, 0, 7),
            $passo,
        ));

        return self::FAILURE;
    }

    /**
     * Annulla un rilascio che si è fermato fra l'allineamento del codice e le
     * migrazioni: il database non è stato toccato, quindi basta rimettere al
     * loro posto i file.
     *
     * Tre cose, ciascuna solo se il rilascio l'aveva toccata: il codice
     * (`git reset --keep`, vedi `ReleaseSnapshots::restoreCodeCommand`), le
     * dipendenze (`composer install` sul lock tornato quello di prima: git
     * non conosce `vendor`), gli asset (`build.tar.gz` dello snapshot). Poi la
     * stessa verifica che precede ogni riapertura e, se `composer install` è
     * passato, le cache che ha cancellato. Se uno di questi passi non
     * riesce il sito **resta chiuso**: meglio un 503 dichiarato di un sito
     * riaperto su un codice a metà.
     */
    private function annulla(string $precedente, string $snapshot, string $sha, string $passo, bool $vendor, bool $asset): int
    {
        $this->warn('Annullo il rilascio e riporto il sito a '.mb_substr($precedente, 0, 7).'.');

        $ripristino = ['codice di prima' => ReleaseSnapshots::restoreCodeCommand($precedente)];

        if ($vendor) {
            $ripristino['dipendenze PHP di prima'] = $this->composerInstall();
        }

        if ($asset) {
            $ripristino['asset di prima'] = ReleaseSnapshots::restoreBuildCommand($snapshot, public_path());
        }

        $ripristino['verifica del sito ripristinato'] = [$this->php(), 'artisan', 'deploy:verify'];

        /*
         * **Le cache, se `composer install` le ha tolte.** Lo script
         * `post-autoload-dump` di Laravel cancella `bootstrap/cache/config.php`
         * (e i manifesti dei pacchetti) a ogni installazione: senza questo
         * passo il sito riapriva sul codice di prima ma rileggendo a ogni
         * richiesta configurazione, rotte e componenti dei pannelli. È lo
         * stesso `optimize` del rilascio normale, dopo la verifica come lì.
         * Senza dipendenze toccate le cache sono ancora quelle del rilascio
         * precedente, che il tentativo annullato non ha mai rifatto.
         */
        if ($vendor) {
            $ripristino['cache del sito ripristinato'] = [$this->php(), 'artisan', 'optimize'];
        }

        foreach ($ripristino as $nome => $comando) {
            $this->line("← {$nome}");

            $processo = $this->esegui($comando);

            /* Il codice di prima è tornato con il suo `.htaccess`, senza il
               blocco di cPanel tolto per allineare: torna anche lui. */
            if ($nome === 'codice di prima' && $processo->successful()) {
                $this->rimettiIlBloccoDiCpanel();
            }

            if (! $processo->successful()) {
                $this->error("Il ripristino si è fermato a «{$nome}»:");
                $this->line('  comando: '.implode(' ', $comando));
                $this->line(trim($processo->errorOutput() ?: $processo->output()) ?: '  (nessun output)');

                return $this->restaChiuso($sha, $passo.' (ripristino fermo a: '.$nome.')');
            }
        }

        if ($this->gitOutput(['git', 'rev-parse', 'HEAD']) !== $precedente) {
            $this->error('Dopo il ripristino il commit in uso non è quello di prima.');

            return $this->restaChiuso($sha, $passo.' (ripristino non verificato)');
        }

        /* L'archivio degli asset del rilascio annullato non serve più. */
        if (is_file(storage_path('app/asset-rilascio.tar'))) {
            @unlink(storage_path('app/asset-rilascio.tar'));
        }

        return $this->riapri($precedente, $sha, $passo);
    }

    /** Riapre il sito sul codice di prima e lascia scritto cosa è successo. */
    private function riapri(string $precedente, string $sha, string $passo): int
    {
        $up = $this->esegui([$this->php(), 'artisan', 'up'], 60);

        if (! $up->successful()) {
            $this->error('Non riesco a riaprire il sito: '.trim($up->errorOutput() ?: $up->output()));

            return $this->restaChiuso($sha, $passo.' (riapertura fallita)');
        }

        ReleaseFailure::record($sha, $passo, reopened: true);

        /* Nel registro, perché il rilascio partito dal cron gira in
           background e il suo output non lo legge nessuno. */
        Log::error('Rilascio annullato: il sito è aperto sul codice di prima.', [
            'commit' => $sha,
            'passo' => $passo,
            'in_uso' => $precedente,
        ]);

        $this->error(sprintf(
            'Rilascio di %s annullato a «%s»: il sito è di nuovo aperto su %s.',
            mb_substr($sha, 0, 7),
            $passo,
            mb_substr($precedente, 0, 7),
        ));

        return self::FAILURE;
    }

    /**
     * Il sito resta in manutenzione, e lo si dice chiaramente.
     *
     * Succede dalle migrazioni in poi — lo schema può essere già cambiato, e
     * tornare indietro da soli rischierebbe di cancellare prenotazioni
     * arrivate nel frattempo — oppure quando un ripristino non è riuscito.
     * L'avviso lo manda il controllo di salute sulla manutenzione, che legge
     * anche il passo scritto qui.
     */
    private function restaChiuso(string $sha, string $passo): int
    {
        ReleaseFailure::record($sha, $passo, reopened: false);

        Log::critical('Rilascio interrotto: il sito resta in manutenzione.', [
            'commit' => $sha,
            'passo' => $passo,
        ]);

        $this->error(sprintf(
            'Il sito RESTA IN MANUTENZIONE: il rilascio di %s si è fermato a «%s». Procedura in docs/RUNBOOK.md, «Il sito è rimasto in manutenzione dopo un rilascio».',
            mb_substr($sha, 0, 7),
            $passo,
        ));

        return self::FAILURE;
    }
}
