<?php

declare(strict_types=1);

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

    $this->collisioni = fn (): array => ReleaseCollisions::between(
        nelRepository($this->progetto, ReleaseCollisions::untrackedCommand())->mustRun()->getOutput(),
        nelRepository($this->progetto, ReleaseCollisions::incomingCommand($this->dopo))->mustRun()->getOutput(),
    );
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
    expect(ReleaseCollisions::between("così com'è.txt\0altro.txt\0", "docs/x.md\0così com'è.txt\0"))
        ->toBe(["così com'è.txt"]);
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
