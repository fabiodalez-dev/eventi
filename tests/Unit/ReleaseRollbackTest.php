<?php

declare(strict_types=1);

use App\Support\HostingHtaccess;
use App\Support\ReleaseCollisions;
use App\Support\ReleaseSnapshots;
use Illuminate\Filesystem\Filesystem;
use Symfony\Component\Process\Process;

/*
 * Le due cose che il rilascio chiede a git quando qualcosa va storto, provate
 * su un repository vero: riconoscere prima di chiudere il sito i file che
 * fermerebbero `git merge --ff-only`, e tornare al commit di prima senza
 * perdere ciò che sul server è stato messo a mano.
 *
 * I comandi sono gli stessi array che usa `deploy:pull`
 * (`ReleaseCollisions`, `ReleaseSnapshots`): se cambiano lì, qui si vede.
 */

/**
 * @param  list<string>  $comando
 */
function nelRepository(string $cartella, array $comando): Process
{
    /* Non ancora eseguito: chi lo riceve decide se pretendere che riesca. */
    $processo = new Process($comando, $cartella, [
        /* Né la configurazione né gli hook di chi lancia i test. */
        'HOME' => $cartella.'/.casa',
        'GIT_CONFIG_GLOBAL' => '/dev/null',
        'GIT_CONFIG_NOSYSTEM' => '1',
        'GIT_AUTHOR_NAME' => 'Prova',
        'GIT_AUTHOR_EMAIL' => 'prova@example.test',
        'GIT_COMMITTER_NAME' => 'Prova',
        'GIT_COMMITTER_EMAIL' => 'prova@example.test',
    ]);

    return $processo;
}

beforeEach(function (): void {
    $this->cartella = sys_get_temp_dir().'/eventi-rollback-test-'.bin2hex(random_bytes(8));
    mkdir($this->cartella.'/progetto/public', 0700, true);
    $this->progetto = $this->cartella.'/progetto';

    $git = fn (string ...$argomenti): string => trim(nelRepository($this->progetto, ['git', '-c', 'commit.gpgsign=false', ...$argomenti])->mustRun()->getOutput());

    $git('init', '-q');
    $git('checkout', '-q', '-b', 'main');

    /* Il commit in uso sul server. */
    file_put_contents($this->progetto.'/.gitignore', "vendor/\n");
    file_put_contents($this->progetto.'/public/.htaccess', "RewriteEngine On\n");
    file_put_contents($this->progetto.'/codice.txt', "di prima\n");
    file_put_contents($this->progetto.'/da-togliere.txt', "c'era\n");
    $git('add', '--all');
    $git('commit', '-q', '-m', 'prima');
    $this->prima = $git('rev-parse', 'HEAD');

    /* Il commit da rilasciare: cambia un file, ne aggiunge due, ne toglie uno. */
    mkdir($this->progetto.'/note');
    file_put_contents($this->progetto.'/codice.txt', "di dopo\n");
    file_put_contents($this->progetto.'/Nuovo.php', "<?php // arrivato col rilascio\n");
    file_put_contents($this->progetto.'/note/oggi.md', "nuove\n");
    unlink($this->progetto.'/da-togliere.txt');
    $git('add', '--all');
    $git('commit', '-q', '-m', 'dopo');
    $this->dopo = $git('rev-parse', 'HEAD');

    /* Il server è ancora sul primo, come dopo un `git fetch`. */
    $git('reset', '-q', '--hard', $this->prima);

    /* Ciò che sul server c'è e nel repository no. */
    file_put_contents($this->progetto.'/public/.htaccess', "RewriteEngine On\n# riga aggiunta da cPanel\n");
    mkdir($this->progetto.'/vendor');
    file_put_contents($this->progetto.'/vendor/autoload.php', "<?php\n");
    file_put_contents($this->progetto.'/appunti.txt', "miei\n");

    $this->collisioni = fn (?string $commit = null): array => ReleaseCollisions::between(
        nelRepository($this->progetto, ReleaseCollisions::untrackedCommand())->mustRun()->getOutput(),
        nelRepository($this->progetto, ReleaseCollisions::incomingCommand($commit ?? $this->dopo))->mustRun()->getOutput(),
        $this->progetto,
    );
    $this->git = $git;
    $this->allinea = fn (): bool => nelRepository($this->progetto, ['git', 'merge', '--ff-only', $this->dopo])->run() === 0;
    $this->head = fn (): string => $git('rev-parse', 'HEAD');
    $this->stato = fn (): string => $git('status', '--porcelain', '--untracked-files=no');
});

afterEach(function (): void {
    (new Filesystem)->deleteDirectory($this->cartella);
});

it('trova il file copiato a mano che ferma git, e solo quello', function (): void {
    /* Senza collisioni non segnala niente: `appunti.txt` e `vendor` non c'entrano. */
    expect(($this->collisioni)())->toBe([]);

    file_put_contents($this->progetto.'/Nuovo.php', "<?php // copiato a mano per provare\n");

    expect(($this->collisioni)())->toBe(['Nuovo.php']);

    /* Ed è proprio il caso in cui git si rifiuta, lasciando tutto com'era. */
    expect(($this->allinea)())->toBeFalse()
        ->and(($this->head)())->toBe($this->prima)
        ->and(file_get_contents($this->progetto.'/Nuovo.php'))->toContain('copiato a mano');

    /* Tolto il file, il controllo tace e git passa. */
    unlink($this->progetto.'/Nuovo.php');

    expect(($this->collisioni)())->toBe([])
        ->and(($this->allinea)())->toBeTrue();
});

it('vede anche un file che sta dove il commit porta una cartella', function (): void {
    file_put_contents($this->progetto.'/note', "un file, non una cartella\n");

    expect(($this->collisioni)())->toBe(['note'])
        ->and(($this->allinea)())->toBeFalse();
});

it('confronta nomi con spazi e accenti senza farsi ingannare dalle virgolette di git', function (): void {
    expect(ReleaseCollisions::between("così com'è.txt\0altro.txt\0", "M\0docs/x.md\0A\0così com'è.txt\0"))
        ->toBe(["così com'è.txt"]);
});

it('vede il file del server in un percorso ignorato che il commit aggiunge con add -f', function (): void {
    /* Il commit da rilasciare porta `vendor/configurazione.php`, che `.gitignore` esclude. */
    ($this->git)('checkout', '-q', '-b', 'forzato');
    file_put_contents($this->progetto.'/vendor/configurazione.php', "<?php // dal repository\n");
    ($this->git)('add', '-f', 'vendor/configurazione.php');
    ($this->git)('commit', '-q', '-m', 'forzato');
    $forzato = ($this->git)('rev-parse', 'HEAD');
    ($this->git)('checkout', '-q', 'main');

    /* Sul server, nello stesso posto, un file che c'era già: ignorato, quindi invisibile a `ls-files --others --exclude-standard`. */
    file_put_contents($this->progetto.'/vendor/configurazione.php', "<?php // del server\n");

    expect(($this->collisioni)($forzato))->toBe(['vendor/configurazione.php']);

    /* Il guaio che il controllo evita: guardando solo i non ignorati non si vedeva niente, e git sovrascrive senza fermarsi. */
    expect(ReleaseCollisions::between(
        nelRepository($this->progetto, ReleaseCollisions::untrackedCommand())->mustRun()->getOutput(),
        nelRepository($this->progetto, ReleaseCollisions::incomingCommand($forzato))->mustRun()->getOutput(),
    ))->toBe([])
        ->and(nelRepository($this->progetto, ['git', 'merge', '--ff-only', $forzato])->run())->toBe(0)
        ->and(file_get_contents($this->progetto.'/vendor/configurazione.php'))->toContain('dal repository');

    /* E l'annullamento lo cancella: del file del server non resta niente. */
    nelRepository($this->progetto, ReleaseSnapshots::restoreCodeCommand($this->prima))->mustRun();

    expect(file_exists($this->progetto.'/vendor/configurazione.php'))->toBeFalse();
});

it('vede un file ignorato che sta dove il commit porta una cartella', function (): void {
    /* `appunti` è ignorato, file o cartella che sia; il commit da rilasciare porta `appunti/oggi.md` con `add -f`. */
    file_put_contents($this->progetto.'/.gitignore', "vendor/\nappunti\n");
    ($this->git)('add', '.gitignore');
    ($this->git)('commit', '-q', '-m', 'ignora gli appunti');
    ($this->git)('checkout', '-q', '-b', 'cartella');
    mkdir($this->progetto.'/appunti');
    file_put_contents($this->progetto.'/appunti/oggi.md', "dal repository\n");
    ($this->git)('add', '-f', 'appunti/oggi.md');
    ($this->git)('commit', '-q', '-m', 'cartella');
    $cartella = ($this->git)('rev-parse', 'HEAD');
    ($this->git)('checkout', '-q', 'main');

    expect(is_dir($this->progetto.'/appunti'))->toBeFalse()
        ->and(($this->collisioni)($cartella))->toBe([]);

    /* Sul server `appunti` è un file: ignorato, quindi fuori dall'elenco dei non tracciati. */
    file_put_contents($this->progetto.'/appunti', "miei\n");

    expect(($this->collisioni)($cartella))->toBe(['appunti']);

    /* Lo stesso per un file del server dentro una cartella ignorata, e per un file non tracciato al posto di una cartella. */
    expect(ReleaseCollisions::between('', "A\0vendor/autoload.php\0", $this->progetto))->toBe(['vendor/autoload.php'])
        ->and(ReleaseCollisions::between('', "A\0appunti.txt/nuovo.md\0", $this->progetto))->toBe(['appunti.txt']);
});

it('non scambia per collisione un file tracciato che il commit stesso toglie per metterci una cartella', function (): void {
    /* `codice.txt` è tracciato: se il commit lo toglie e porta `codice.txt/leggimi.md`, git sa cosa fare. */
    expect(ReleaseCollisions::between('', "D\0codice.txt\0A\0codice.txt/leggimi.md\0", $this->progetto))->toBe([])
        ->and(ReleaseCollisions::between('', "A\0codice.txt/leggimi.md\0", $this->progetto))->toBe(['codice.txt']);
});

it('torna al commit di prima tenendo ciò che sul server è stato messo a mano', function (): void {
    expect(($this->allinea)())->toBeTrue()
        ->and(($this->head)())->toBe($this->dopo)
        ->and(is_file($this->progetto.'/Nuovo.php'))->toBeTrue();

    nelRepository($this->progetto, ReleaseSnapshots::restoreCodeCommand($this->prima))->mustRun();

    expect(($this->head)())->toBe($this->prima)
        ->and(file_get_contents($this->progetto.'/codice.txt'))->toBe("di prima\n")
        /* I file arrivati col rilascio annullato spariscono: un archivio estratto sopra li lascerebbe. */
        ->and(is_file($this->progetto.'/Nuovo.php'))->toBeFalse()
        ->and(is_file($this->progetto.'/note/oggi.md'))->toBeFalse()
        ->and(is_file($this->progetto.'/da-togliere.txt'))->toBeTrue()
        /* La riga di cPanel resta, ed è l'unica differenza dal commit. */
        ->and(file_get_contents($this->progetto.'/public/.htaccess'))->toContain('riga aggiunta da cPanel')
        ->and(($this->stato)())->toBe('M public/.htaccess')
        ->and(is_file($this->progetto.'/vendor/autoload.php'))->toBeTrue()
        ->and(is_file($this->progetto.'/appunti.txt'))->toBeTrue();
});

it('rimette gli asset dello snapshot sopra quelli del rilascio annullato', function (): void {
    $snapshot = $this->cartella.'/snapshot';
    mkdir($snapshot);
    mkdir($this->progetto.'/public/build/assets', 0700, true);
    file_put_contents($this->progetto.'/public/build/manifest.json', '{"di":"prima"}');
    file_put_contents($this->progetto.'/public/build/assets/app-prima.css', 'prima');

    /* Lo snapshot come lo crea `deploy:pull`. */
    (new Process(['tar', '-czf', $snapshot.'/build.tar.gz', '-C', $this->progetto.'/public', 'build']))->mustRun();

    /* Un'estrazione a metà: manifesto nuovo, un file vecchio sparito. */
    file_put_contents($this->progetto.'/public/build/manifest.json', '{"di":"dopo"}');
    unlink($this->progetto.'/public/build/assets/app-prima.css');

    (new Process(ReleaseSnapshots::restoreBuildCommand($snapshot, $this->progetto.'/public')))->mustRun();

    expect(file_get_contents($this->progetto.'/public/build/manifest.json'))->toBe('{"di":"prima"}')
        ->and(file_get_contents($this->progetto.'/public/build/assets/app-prima.css'))->toBe('prima');
});

it('con la riga di cPanel un commit che cambia public/.htaccess si allinea solo dopo averla tolta', function (): void {
    $git = fn (string ...$argomenti): Process => nelRepository($this->progetto, ['git', '-c', 'commit.gpgsign=false', ...$argomenti]);

    /* Un terzo commit, sopra «dopo», che cambia le regole del web server
       (le pagine statiche, issue #160). Il server resta su «prima», con la
       riga di cPanel. */
    $sulServer = (string) file_get_contents($this->progetto.'/public/.htaccess');
    $git('checkout', '--', 'public/.htaccess')->mustRun();
    $git('checkout', '-q', $this->dopo)->mustRun();
    file_put_contents($this->progetto.'/public/.htaccess', "RewriteEngine On\nRewriteRule ^pagine-statiche/ - [F]\n");
    $git('commit', '-q', '-am', 'regole nuove')->mustRun();
    $regole = trim($git('rev-parse', 'HEAD')->mustRun()->getOutput());
    $git('checkout', '-q', 'main')->mustRun();
    file_put_contents($this->progetto.'/public/.htaccess', $sulServer);
    expect(trim($git('status', '--porcelain', '--untracked-files=no')->mustRun()->getOutput()))->toBe('M public/.htaccess');

    /* È il guasto che `deploy:pull` evita: git si rifiuta di sovrascrivere. */
    expect($git('merge', '--ff-only', $regole)->run())->not->toBe(0);

    /* Il passo che `deploy:pull` aggiunge prima dell'allineamento. */
    $git('checkout', '--', 'public/.htaccess')->mustRun();
    $git('merge', '--ff-only', $regole)->mustRun();

    expect(file_get_contents($this->progetto.'/public/.htaccess'))->toContain('pagine-statiche')
        ->and(trim($git('status', '--porcelain', '--untracked-files=no')->mustRun()->getOutput()))->toBe('');
});

it('con il blocco di cPanel già nel file versionato un commit che cambia public/.htaccess si allinea senza togliere niente', function (): void {
    $git = fn (string ...$argomenti): Process => nelRepository($this->progetto, ['git', '-c', 'commit.gpgsign=false', ...$argomenti]);
    $htaccess = $this->progetto.'/public/.htaccess';

    /* Il primo rilascio dopo la issue #160 ha portato il blocco nel file
       versionato; quello dopo cambia di nuovo le regole. */
    $git('checkout', '--', 'public/.htaccess')->mustRun();
    $git('checkout', '-q', $this->dopo)->mustRun();
    file_put_contents($htaccess, "RewriteEngine On\n\n".HostingHtaccess::BLOCK."\n");
    $git('commit', '-q', '-am', 'blocco di cPanel versionato')->mustRun();
    $conBlocco = trim($git('rev-parse', 'HEAD')->mustRun()->getOutput());
    file_put_contents($htaccess, "RewriteEngine On\nRewriteRule ^pagine-statiche(/|$) - [F]\n\n".HostingHtaccess::BLOCK."\n");
    $git('commit', '-q', '-am', 'regole nuove')->mustRun();
    $regole = trim($git('rev-parse', 'HEAD')->mustRun()->getOutput());
    $git('checkout', '-q', 'main')->mustRun();
    $git('reset', '-q', '--hard', $conBlocco)->mustRun();

    /* Sul server il file è quello versionato: niente da togliere. */
    expect(trim($git('status', '--porcelain', '--untracked-files=no')->mustRun()->getOutput()))->toBe('')
        ->and(HostingHtaccess::isOnlyPhp84Handler((string) file_get_contents($htaccess), (string) file_get_contents($htaccess)))->toBeFalse();

    $git('merge', '--ff-only', $regole)->mustRun();

    expect(file_get_contents($htaccess))->toContain('pagine-statiche')
        ->and(HostingHtaccess::endsWithPhp84Handler((string) file_get_contents($htaccess)))->toBeTrue()
        ->and(trim($git('status', '--porcelain', '--untracked-files=no')->mustRun()->getOutput()))->toBe('');
});
