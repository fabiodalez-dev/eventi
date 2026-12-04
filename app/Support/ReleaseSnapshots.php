<?php

declare(strict_types=1);

namespace App\Support;

use RuntimeException;

final class ReleaseSnapshots
{
    /**
     * Il comando che riporta il codice al commit di prima, quando il rilascio
     * si ferma dopo `git merge --ff-only` e prima delle migrazioni.
     *
     * **`git reset --keep` e non l'estrazione di `code.tar`.** È l'inverso
     * esatto dell'avanzamento: tocca solo i file che differiscono fra i due
     * commit, toglie quelli che il commit nuovo aveva aggiunto (un archivio
     * estratto sopra non cancella niente: resterebbero migrazioni e classi
     * del rilascio annullato), riallinea l'indice, e lascia stare le modifiche
     * locali agli altri file — cioè la riga che cPanel aggiunge a
     * `public/.htaccess`, che l'archivio sovrascriverebbe. Se non può farlo
     * senza perdere qualcosa si rifiuta e non tocca niente. `code.tar` resta
     * l'ultima risorsa per un ripristino a mano.
     *
     * @return list<string>
     */
    public static function restoreCodeCommand(string $previousCommit): array
    {
        return ['git', 'reset', '--keep', $previousCommit];
    }

    /**
     * Il comando che rimette gli asset compilati di prima: `build.tar.gz` è
     * stato creato con `-C public build`, quindi si estrae nella stessa
     * cartella. Sovrascrive il manifesto e i file con lo stesso nome; quelli
     * in più del rilascio annullato restano, e non fanno danno perché nessun
     * manifesto li nomina.
     *
     * @return list<string>
     */
    public static function restoreBuildCommand(string $snapshot, string $publicPath): array
    {
        return ['tar', '-xzf', $snapshot.'/build.tar.gz', '-C', $publicPath];
    }

    /** Remove only recognized code/build archives; never traverse links or other data. */
    public function prune(string $root, int $keep = 1): int
    {
        if (! is_dir($root) || is_link($root)) {
            return 0;
        }

        $snapshots = [];
        foreach (glob($root.'/*', GLOB_ONLYDIR) ?: [] as $directory) {
            if (is_link($directory) || ! preg_match('/^\d{8}-\d{6}-[a-f0-9]{12}$/D', basename($directory))) {
                continue;
            }
            $files = array_values(array_diff(scandir($directory) ?: [], ['.', '..']));
            sort($files);
            if ($files !== ['build.tar.gz', 'code.tar']) {
                continue;
            }
            foreach ($files as $file) {
                if (is_link($directory.'/'.$file) || ! is_file($directory.'/'.$file)) {
                    continue 2;
                }
            }
            $snapshots[] = $directory;
        }
        rsort($snapshots, SORT_STRING);

        $removed = 0;
        foreach (array_slice($snapshots, max(1, $keep)) as $directory) {
            foreach (['build.tar.gz', 'code.tar'] as $file) {
                if (! unlink($directory.'/'.$file)) {
                    throw new RuntimeException('Impossibile eliminare un vecchio archivio di rilascio: '.$directory);
                }
            }
            if (! rmdir($directory)) {
                throw new RuntimeException('Impossibile rimuovere la cartella del vecchio rilascio: '.$directory);
            }
            $removed++;
        }

        return $removed;
    }
}
